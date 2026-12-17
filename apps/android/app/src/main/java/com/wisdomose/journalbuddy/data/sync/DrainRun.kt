package com.wisdomose.journalbuddy.data.sync

/**
 * The phone's side of the outbox worker (PLAN.md §9): whether a drain is running, whether a write was
 * made since it last looked, and how long a 429 asked the phone to wait. One per app process, in
 * [Syncer]; the worker and [Syncer.kick] meet here.
 *
 * A kick while a drain is running only marks it dirty: the drain looks again before it ends, and one
 * that stops early (offline, 429, 401) enqueues a fresh drain in [end] if it was kicked. Once the drain
 * has looked for the last time ([again] said no), or when none is running, a kick enqueues a fresh drain
 * at once, replacing whatever was there: no write waits for a run that has already decided to stop, and
 * a drain waiting in backoff is replaced by one that starts now.
 *
 * [enqueue] is "enqueue a drain after this delay, replacing any other"; it runs under the gate's lock,
 * so a drain can't start or end between the decision and the enqueue.
 */
class DrainGate(private val now: () -> Long = System::currentTimeMillis, private val enqueue: (delayMillis: Long) -> Unit) {
    private var run = 0L
    private var running = false
    private var finishing = false
    private var dirty = false
    private var notBefore = 0L

    /** A write was made: the running drain picks it up, or a drain is enqueued (after a 429's wait, if any). */
    fun kick() = synchronized(this) {
        if (running && !finishing) dirty = true else enqueue(waitMillis())
    }

    /** A drain starts; it sends everything there is, so earlier kicks are covered. Returns its id for [end]. */
    fun start(): Long = synchronized(this) {
        run++
        running = true
        finishing = false
        dirty = false
        run
    }

    /** Takes the dirty flag: true when a write was made since the last look. */
    fun takeDirty(): Boolean = synchronized(this) { dirty.also { dirty = false } }

    /** The drain's last look: true to go round again, false when it ends (later kicks enqueue a new drain). */
    fun again(): Boolean = synchronized(this) {
        if (dirty) {
            dirty = false
            true
        } else {
            finishing = true
            false
        }
    }

    /**
     * The drain [id] ended (or was cancelled). A kick it didn't look at (it stopped early) gets a fresh
     * drain. A drain that replaced it is left alone.
     */
    fun end(id: Long) = synchronized(this) {
        if (id != run) return@synchronized
        running = false
        finishing = false
        if (dirty) {
            dirty = false
            enqueue(waitMillis())
        }
    }

    /** A 429: no call to the server before [millis] from now. */
    fun slowDown(millis: Long) = synchronized(this) { notBefore = maxOf(notBefore, now() + millis) }

    /** How long until the server may be called again; 0 when it may be now. */
    fun waitMillis(): Long = synchronized(this) { (notBefore - now()).coerceAtLeast(0) }
}

/** How a drain ended, for the worker to map to WorkManager's results. */
sealed interface DrainEnd {
    data object Done : DrainEnd
    /** Something is to be tried again: WorkManager's exponential backoff. */
    data object Retry : DrainEnd
    /** The session ended; the next sign-in kicks the outbox again. */
    data object SignedOut : DrainEnd
    /** The server answered 429: the next drain starts after [millis], not on the backoff's clock. */
    data class Later(val millis: Long) : DrainEnd
}

/**
 * One run of the outbox worker: send everything (trades → screenshots → reviews), again while writes
 * keep coming in, then a sync down as the last step, then one more look for writes made meanwhile.
 *
 * A write that has to wait (a 5xx, no FX rate yet, a refusal) never stops the others or the sync down
 * (PLAN.md §9). Only no connection, a 429 or a 401 cut the run short. [outbox] is one instance for the
 * whole run, so a write is tried once per run and a write made meanwhile is still picked up.
 */
class DrainRun(
    private val gate: DrainGate,
    private val outbox: Outbox,
    /** False when the signed-in user can't be checked yet (offline): try later. */
    private val checkOwner: suspend () -> Boolean,
    private val syncDown: suspend () -> SyncResult,
) {
    suspend fun run(): DrainEnd {
        val id = gate.start()
        try {
            gate.waitMillis().takeIf { it > 0 }?.let { return DrainEnd.Later(it) }
            if (!checkOwner()) return DrainEnd.Retry
            while (true) {
                var sent: Drain
                do {
                    sent = outbox.sendAll()
                    if (sent == Drain.SignedOut) return DrainEnd.SignedOut
                    outbox.retryAfterMillis?.let { return later(it) }
                    // Offline: the sync down won't get through either.
                    if (outbox.halt != null) return DrainEnd.Retry
                } while (gate.takeDirty())
                val down = syncDown()
                if (down == SyncResult.SignedOut) return DrainEnd.SignedOut
                (down as? SyncResult.Failed)?.retryAfterMillis?.let { return later(it) }
                if (gate.again()) continue
                return if (sent == Drain.Done && down is SyncResult.Done) DrainEnd.Done else DrainEnd.Retry
            }
        } finally {
            gate.end(id)
        }
    }

    private fun later(millis: Long): DrainEnd {
        gate.slowDown(millis)
        return DrainEnd.Later(gate.waitMillis())
    }
}
