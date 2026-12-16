package com.wisdomose.journalbuddy.data.sync

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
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
 * - **Up** ([kick]): a unique WorkManager chain, `outbox`, that waits for a network and backs off
 *   exponentially: trades → screenshots → reviews → sync down. Each write appends a chain; a run finds
 *   the whole outbox, so a chain behind another has little left to do.
 */
class Syncer(private val context: Context, private val dao: JournalDao, private val gateway: Gateway, private val store: com.wisdomose.journalbuddy.data.db.RoomStore) {
    private val mutex = Mutex()
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status

    suspend fun syncNow(): SyncResult {
        val asked = System.nanoTime()
        if (BuildConfig.DEBUG) Log.i(LOG_TAG, "sync asked (lock ${if (mutex.isLocked) "held" else "free"})")
        return mutex.withLock {
            val started = System.nanoTime()
            if (BuildConfig.DEBUG) Log.i(LOG_TAG, "sync started after ${(started - asked) / 1_000_000}ms waiting")
            _status.value = _status.value.copy(running = true, failed = false)
            val result = try {
                SyncDown(gateway, store).run { received, first ->
                    _status.value = _status.value.copy(firstSyncReceived = if (first) received else null)
                }
            } finally {
                if (BuildConfig.DEBUG) Log.i(LOG_TAG, "sync ended after ${(System.nanoTime() - started) / 1_000_000}ms")
            }
            if (BuildConfig.DEBUG) Log.i(LOG_TAG, "sync result $result")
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

    fun kick() {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        fun <W : CoroutineWorker> step(cls: Class<W>): OneTimeWorkRequest = OneTimeWorkRequest.Builder(cls)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context)
            .beginUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, step(TradesWorker::class.java))
            .then(step(ScreenshotsWorker::class.java))
            .then(step(ReviewsWorker::class.java))
            .then(step(SyncDownWorker::class.java))
            .enqueue()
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

/** The outbox's steps. Each maps the run's end to WorkManager's: retry with backoff, or stop. */
abstract class OutboxStep(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    protected val container get() = (applicationContext as JournalBuddyApp).container

    abstract suspend fun step(outbox: Outbox): Drain

    override suspend fun doWork(): Result {
        val c = container
        if (!c.session.hasToken()) return Result.failure()
        val outbox = Outbox(c.gateway, c.store)
        return when (step(outbox)) {
            Drain.Done -> Result.success()
            Drain.Retry -> Result.retry()
            // The next sign-in kicks the outbox again.
            Drain.SignedOut -> Result.failure()
        }
    }
}

class TradesWorker(context: Context, params: WorkerParameters) : OutboxStep(context, params) {
    override suspend fun step(outbox: Outbox): Drain {
        if (!container.syncer.checkOwner { container.wipeJournal() }) return Drain.Retry
        return outbox.sendTrades()
    }
}

class ScreenshotsWorker(context: Context, params: WorkerParameters) : OutboxStep(context, params) {
    override suspend fun step(outbox: Outbox) = outbox.sendScreenshots()
}

class ReviewsWorker(context: Context, params: WorkerParameters) : OutboxStep(context, params) {
    override suspend fun step(outbox: Outbox) = outbox.sendReviews()
}

class SyncDownWorker(context: Context, params: WorkerParameters) : OutboxStep(context, params) {
    override suspend fun step(outbox: Outbox): Drain = when (val r = container.syncer.syncNow()) {
        is SyncResult.Done -> Drain.Done
        is SyncResult.Failed -> Drain.Retry
        SyncResult.SignedOut -> Drain.SignedOut
    }
}
