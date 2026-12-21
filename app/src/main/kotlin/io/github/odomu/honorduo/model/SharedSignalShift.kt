package io.github.odomu.honorduo.model

/**
 * The right-hand icon group is drawn by more than one status-bar host during
 * a MagicOS panel handoff. These hosts must not advance their OLED offset
 * independently: the difference between phases is a visible horizontal jump.
 */
internal class SharedSignalShift(private val intervalMs: Long) {
    private val offsets = intArrayOf(1, 1, 0, -1, -1, -1, 0, 1, 0)
    private var index = 0
    private var nextStepMs = 0L
    var offset = 0
        private set

    /** The existing row timers can all call this; at most one advances a phase. */
    fun advance(nowMs: Long): Boolean {
        if (nowMs < nextStepMs) return false
        nextStepMs = nowMs + intervalMs
        val old = offset
        offset = offsets[index]
        index = (index + 1) % offsets.size
        return old != offset
    }

    fun reset() {
        index = 0
        nextStepMs = 0L
        offset = 0
    }
}

/** Add only our offset, preserving a translation owned by the host/its animator. */
internal class GroupHorizontalShift {
    private var base = 0f
    private var applied: Float? = null

    fun update(current: Float, offset: Float): Float {
        if (applied == null || current != applied) base = current
        val target = base + offset
        applied = if (offset != 0f) target else null
        return target
    }
}
