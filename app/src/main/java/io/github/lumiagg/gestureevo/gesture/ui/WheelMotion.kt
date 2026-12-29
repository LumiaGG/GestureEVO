package io.github.lumiagg.gestureevo.gesture.ui

/** All wheel items share one clock, including the stagger before each item moves. */
internal class WheelMotion(private val opening: Boolean, private val itemCount: Int) {
    private val travelMs = if (opening) 250L else 200L
    private val lastDelay = if (itemCount == 0) 0L else delay(if (opening) itemCount - 1 else 0)
    val durationMs = maxOf(FADE_MS, travelMs + lastDelay)

    private fun delay(index: Int): Long = if (opening) {
        (index * 15L).coerceAtMost(100L)
    } else {
        ((itemCount - index) * 10L).coerceAtMost(80L)
    }

    fun progress(index: Int, elapsedMs: Float): Float {
        val fraction = (elapsedMs - delay(index)) / travelMs
        if (fraction <= 0f) return 0f
        if (fraction >= 1f) return 1f
        // Overshoot on spread, anticipate on collapse, with the same tension in both directions.
        val t = if (opening) fraction - 1f else fraction
        return if (opening) t * t * ((TENSION + 1f) * t + TENSION) + 1f
        else t * t * ((TENSION + 1f) * t - TENSION)
    }

    companion object {
        const val FADE_MS = 250L
        private const val TENSION = 1.3f
    }
}
