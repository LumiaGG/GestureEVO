package io.github.lumiagg.gestureevo.gesture.adjustment

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.roundToInt

internal enum class AdjustmentTarget { MEDIA_VOLUME, BRIGHTNESS }

internal data class AdjustmentLevel(val value: Int, val minimum: Int, val maximum: Int) {
    init {
        require(maximum > minimum && value in minimum..maximum)
    }

    fun fraction(level: Int): Double = (level - minimum).toDouble() / (maximum - minimum)
    fun level(fraction: Double): Int = minimum + (fraction * (maximum - minimum)).roundToInt()
}

internal class BrightnessRange {
    private var maximum = 255

    fun maximumFor(current: Int, systemLimit: () -> Int): Int? {
        if (current < 0) return null
        // A vendor backlight limit alone does not establish the units of SCREEN_BRIGHTNESS.
        if (current > maximum) {
            val limit = systemLimit()
            if (limit < current) return null
            maximum = limit
        }
        return maximum
    }
}

/** Motion and callbacks stay on the main thread while system reads and writes can suspend. */
internal class SlideAdjustment(startY: Float, private val travelPx: Float) {
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private var lastY = startY
    private var shift = 0.0
    private var lower = 0.0
    private var upper = 1.0
    var finished = false
        private set

    fun move(screenY: Float) {
        if (finished || !screenY.isFinite() || screenY == lastY) return
        val delta = (lastY.toDouble() - screenY) / travelPx
        lastY = screenY
        // Compose clamped movement while I/O is in flight. Tracking both ends keeps
        // a reversal at either limit even when several moves share one system write.
        shift += delta
        lower = (lower + delta).coerceIn(0.0, 1.0)
        upper = (upper + delta).coerceIn(0.0, 1.0)
        changes.trySend(Unit)
    }

    fun finish() {
        finished = true
        changes.close()
    }

    suspend fun run(
        read: suspend () -> AdjustmentLevel,
        write: suspend (Int) -> Int,
        display: (Int) -> Unit,
    ) {
        val range = read()
        var applied = range.value
        var position = range.fraction(applied)
        var percent = (position * 100).roundToInt()
        if (!finished) display(percent)
        for (change in changes) {
            currentCoroutineContext().ensureActive()
            position = (position + shift).coerceIn(lower, upper)
            shift = 0.0
            lower = 0.0
            upper = 1.0
            val requested = range.level(position)
            if (requested == applied) continue
            applied = write(requested).coerceIn(range.minimum, range.maximum)
            val actual = range.fraction(applied)
            if (applied != requested) position = actual
            val nextPercent = (actual * 100).roundToInt()
            if (!finished && percent != nextPercent) display(nextPercent)
            percent = nextPercent
        }
    }
}
