package com.aksonocr.receipt.capture

/**
 * Auto capture: the gate must stay ready for [holdMillis] without a single rejected frame
 * before the shutter fires. Holding a phone still is hard, but a single lucky frame (a hand,
 * a passing shadow) must never take the picture on its own.
 *
 * Pure logic with an injected clock so the countdown is unit-tested on the JVM.
 */
class AutoCaptureTimer(
    private val holdMillis: Long = DEFAULT_HOLD_MILLIS,
    private val clock: () -> Long,
) {

    data class State(
        val ready: Boolean,
        val remainingMillis: Long,
        val progress: Float,
        val triggered: Boolean,
    )

    private var readySince: Long = -1L

    fun onFrame(passed: Boolean): State {
        val now = clock()
        if (!passed) {
            readySince = -1L
            return State(ready = false, remainingMillis = holdMillis, progress = 0f, triggered = false)
        }
        if (readySince < 0L) readySince = now
        val elapsed = (now - readySince).coerceAtLeast(0L)
        val remaining = (holdMillis - elapsed).coerceAtLeast(0L)
        val progress = if (holdMillis <= 0L) 1f else (elapsed.toFloat() / holdMillis.toFloat()).coerceIn(0f, 1f)
        return State(
            ready = true,
            remainingMillis = remaining,
            progress = progress,
            triggered = elapsed >= holdMillis,
        )
    }

    fun reset() {
        readySince = -1L
    }

    companion object {
        const val DEFAULT_HOLD_MILLIS = 3000L
        const val MIN_HOLD_MILLIS = 1000L

        fun off(): State = State(ready = false, remainingMillis = 0L, progress = 0f, triggered = false)
    }
}
