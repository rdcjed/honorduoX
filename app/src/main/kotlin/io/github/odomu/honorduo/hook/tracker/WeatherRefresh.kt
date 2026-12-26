package io.github.odomu.honorduo.hook.tracker

/** Elapsed time only. A failed request never extends the life of a prior reading. */
internal class WeatherRefresh {
    private var lastSuccess: Long? = null
    private var nextFetch = 0L
    private var failures = 0
    private var inFlight = false
    private var dirty = false
    private var replay = false
    private var replayPending = false
    private var forceAfter = 0L

    fun expiresIn(now: Long): Long? = lastSuccess?.let { it + 60 * 60_000L - now }
    fun expired(now: Long): Boolean = expiresIn(now)?.let { it <= 0L } ?: false

    fun invalidate() {
        // Some providers notify their observers as a side effect of reading.
        // Permit a single coalesced follow-up, never a self-sustaining loop.
        if (inFlight && replay) return
        dirty = true
        if (inFlight) replayPending = true else nextFetch = forceAfter
    }

    fun needsRecovery() = failures > 0 && !inFlight

    fun begin(now: Long): Boolean {
        if (inFlight || now < nextFetch) return false
        replay = replayPending
        replayPending = false
        dirty = false
        inFlight = true
        forceAfter = now + 5_000L
        return true
    }

    fun cancel() {
        inFlight = false
        replayPending = false
        nextFetch = 0L
    }

    fun finish(now: Long, success: Boolean) {
        inFlight = false
        if (success) {
            lastSuccess = now
            failures = 0
        } else {
            failures = (failures + 1).coerceAtMost(3)
        }
        nextFetch = now + when {
            dirty && failures < 3 -> 5_000L // Coalesce provider events during a read.
            success -> 30 * 60_000L
            failures == 1 -> 60_000L
            failures == 2 -> 5 * 60_000L
            else -> 15 * 60_000L
        }
    }

    // After two automatic retries, wait for a visible event or provider change.
    fun retryDelay(now: Long): Long? =
        if (!inFlight && (dirty || failures in 1..2)) (nextFetch - now).coerceAtLeast(0L) else null
}
