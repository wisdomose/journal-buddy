package com.wisdomose.journalbuddy.data.sync

import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wisdomose.journalbuddy.BuildConfig
import com.wisdomose.journalbuddy.JournalBuddyApp
import com.wisdomose.journalbuddy.data.db.JournalDao
import com.wisdomose.journalbuddy.data.db.Meta
import com.wisdomose.journalbuddy.data.db.MetaEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/** What the screens show about syncing. */
data class SyncStatus(
    val running: Boolean = false,
    /** Rows received so far by a first sync (no cursor yet); null otherwise. */
    val firstSyncReceived: Int? = null,
    val failed: Boolean = false,
)

/**
 * Runs the sync down and the outbox (PLAN.md §9).
 *
 * - **Down** ([syncNow]): on app start, pull-to-refresh, every [FOREGROUND_INTERVAL_MILLIS] while the
 *   app is in front, when the connection comes back, and as the last step of every outbox run (so a
 *   successful upload is followed by the server's numbers). One at a time.
 * - **Up** ([kick]): one unique WorkManager work, `outbox`, running a [DrainWorker] that waits for a
 *   network and backs off exponentially. It sends trades → screenshots → reviews until nothing new is
 *   left, then syncs down ([DrainRun]). A write made while it runs is picked up by that run; otherwise a
 *   kick replaces the work with one that starts now ([DrainGate]), so writes never queue workers and a
 *   drain in backoff doesn't hold up a new write.
 * - A 429 is honoured: nothing calls the server again before its Retry-After.
 */
class Syncer(private val context: Context, private val dao: JournalDao, private val gateway: Gateway, private val store: com.wisdomose.journalbuddy.data.db.RoomStore) {
    private val mutex = Mutex()
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status

    val gate = DrainGate { delay -> enqueue(ExistingWorkPolicy.REPLACE, delay) }

    suspend fun syncNow(): SyncResult {
        val asked = System.nanoTime()
        if (BuildConfig.DEBUG) Log.i(LOG_TAG, "sync asked (lock ${if (mutex.isLocked) "held" else "free"})")
        return mutex.withLock {
            val started = System.nanoTime()
            if (BuildConfig.DEBUG) Log.i(LOG_TAG, "sync started after ${(started - asked) / 1_000_000}ms waiting")
            _status.value = _status.value.copy(running = true, failed = false)
            val result = try {
                val wait = gate.waitMillis()
                if (wait > 0) {
                    SyncResult.Failed("too_many_requests", offline = false, retryAfterMillis = wait)
                } else {
                    SyncDown(gateway, store).run { received, first ->
                        _status.value = _status.value.copy(firstSyncReceived = if (first) received else null)
                    }
                }
            } finally {
                if (BuildConfig.DEBUG) Log.i(LOG_TAG, "sync ended after ${(System.nanoTime() - started) / 1_000_000}ms")
            }
            if (BuildConfig.DEBUG) Log.i(LOG_TAG, "sync result $result")
            (result as? SyncResult.Failed)?.retryAfterMillis?.let(gate::slowDown)
            _status.value = SyncStatus(running = false, firstSyncReceived = null, failed = result is SyncResult.Failed && !result.offline)
            result
        }
    }

    /**
     * The outbox belongs to one user. When another user signs in on this phone, what was here is not
     * theirs to send: the journal is cleared before anything is synced or sent. Returns false when the
     * user can't be told (offline, signed out).
     */
    suspend fun checkOwner(wipe: suspend () -> Unit): Boolean {
        val me = (gateway.me() as? Outcome.Ok)?.value ?: return dao.meta(Meta.USER_ID) != null
        val known = dao.meta(Meta.USER_ID)
        if (known != null && known != me.id) wipe()
        dao.putMeta(MetaEntity(Meta.USER_ID, me.id))
        dao.putMeta(MetaEntity(Meta.ME, com.wisdomose.journalbuddy.data.api.JbJson.encodeToString(com.wisdomose.journalbuddy.api.models.MeDto.serializer(), me)))
        return true
    }

    /** Something was written to the outbox (or may be waiting in it): make sure a drain will send it. */
    fun kick() = gate.kick()

    /** After a 429: the next drain, queued behind the one ending, starts once the wait is over. */
    fun later(delayMillis: Long) = enqueue(ExistingWorkPolicy.APPEND_OR_REPLACE, delayMillis)

    private fun enqueue(policy: ExistingWorkPolicy, delayMillis: Long) {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val request = OneTimeWorkRequestBuilder<DrainWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .addTag(TAG)
            .build()
        if (BuildConfig.DEBUG) Log.i(LOG_TAG, "outbox enqueued ($policy, in ${delayMillis}ms)")
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, policy, request)
    }

    fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    companion object {
        const val WORK_NAME = "outbox"
        /** Debug and test builds log each sync's wait for the lock, run time and result under this tag. */
        const val LOG_TAG = "JbSync"
        const val TAG = "outbox"
        const val BACKOFF_SECONDS = 15L
        /** Pulled every five minutes while the app is open; changes come from this phone only, so not more. */
        const val FOREGROUND_INTERVAL_MILLIS = 5 * 60 * 1000L
    }
}

/**
 * The outbox worker: one [DrainRun], mapped to WorkManager's results. Created by name by WorkManager,
 * so kept whole in the minified build.
 */
@Keep
class DrainWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as JournalBuddyApp).container
        if (!c.session.hasToken()) return Result.failure()
        val run = DrainRun(
            gate = c.syncer.gate,
            outbox = Outbox(c.gateway, c.store),
            checkOwner = { c.syncer.checkOwner { c.wipeJournal() } },
            syncDown = { c.syncer.syncNow() },
        )
        val end = run.run()
        if (BuildConfig.DEBUG) Log.i(Syncer.LOG_TAG, "outbox run ended: $end")
        return when (end) {
            DrainEnd.Done -> Result.success()
            DrainEnd.Retry -> Result.retry()
            // The next sign-in kicks the outbox again.
            DrainEnd.SignedOut -> Result.failure()
            is DrainEnd.Later -> {
                c.syncer.later(end.millis)
                Result.success()
            }
        }
    }
}
