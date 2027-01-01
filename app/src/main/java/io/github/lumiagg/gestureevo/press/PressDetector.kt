package io.github.lumiagg.gestureevo.press

import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.max

/**
 * Press-detection thresholds.
 *
 * Defaults come from measurement on a OnePlus PKG110 (Android 16): light taps stay below
 * pressure 24 / major 18, deliberate presses start above 53 / 24. 38 and 24 sit in the gap,
 * and both axes must agree so a firm tap or a slow scroll cannot fire on its own.
 */
data class PressConfig(
    val pressureThreshold: Int = 38,
    val majorThreshold: Int = 24,
    /** Consecutive qualifying frames required before firing; 4 frames is about 32 ms at 125 Hz. */
    val confirmFrames: Int = 4,
    /** Maximum travel (px) allowed while a press is being confirmed. */
    val maxMovePx: Int = 32,
    /** Pointer count at or above this is treated as a palm. */
    val palmPointerCount: Int = 3,
    /** Vertical travel (px) beyond which the gesture is a scroll, not a press. */
    val scrollCancelPx: Int = 48,
) {
    fun qualifies(pressure: Int, touchMajor: Int): Boolean =
        pressure >= pressureThreshold && touchMajor >= majorThreshold
}

sealed interface PressOutcome {
    data object Idle : PressOutcome
    data class Fired(val x: Int, val y: Int, val pressure: Int, val latencyMs: Long) : PressOutcome
    data class Rejected(val reason: RejectReason) : PressOutcome
}

enum class RejectReason { PALM, MOVED, RELEASED_EARLY }

/** Turns primary-pointer frames into at most one [PressOutcome.Fired] per physical touch. */
class PressDetector(private var config: PressConfig = PressConfig()) {

    private enum class State { Idle, Tracking, Done }

    private var state = State.Idle
    private var qualifyingFrames = 0
    private var startX = 0f
    private var startY = 0f
    private var downUptimeMs = 0L

    fun updateConfig(config: PressConfig) {
        this.config = config
    }

    fun reset() {
        state = State.Idle
        qualifyingFrames = 0
    }

    /**
     * Feeds one primary-pointer frame. [action] is a [MotionEvent] action, [pressure] and
     * [touchMajor] are raw driver units, [pointerCount] includes ignored secondary fingers.
     */
    fun onEvent(
        action: Int,
        x: Float,
        y: Float,
        pressure: Int,
        touchMajor: Int,
        pointerCount: Int,
        timeUptimeMs: Long,
    ): PressOutcome {
        if (pointerCount >= config.palmPointerCount) {
            if (state != State.Done) {
                state = State.Done
                qualifyingFrames = 0
                return PressOutcome.Rejected(RejectReason.PALM)
            }
            return PressOutcome.Idle
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || pointerCount == 0) {
            val wasTracking = state == State.Tracking
            val hadQualifyingFrames = qualifyingFrames > 0
            reset()
            return if (wasTracking && hadQualifyingFrames) {
                PressOutcome.Rejected(RejectReason.RELEASED_EARLY)
            } else {
                PressOutcome.Idle
            }
        }
        if (state == State.Done) return PressOutcome.Idle
        if (state == State.Idle) {
            if (action != MotionEvent.ACTION_DOWN) return PressOutcome.Idle
            state = State.Tracking
            startX = x
            startY = y
            downUptimeMs = timeUptimeMs
            qualifyingFrames = 0
        }

        val dx = abs(x - startX)
        val dy = abs(y - startY)
        // A decisive vertical travel means scrolling, not pressing.
        if (dy > config.scrollCancelPx && dy > dx) {
            state = State.Done
            qualifyingFrames = 0
            return PressOutcome.Rejected(RejectReason.MOVED)
        }
        if (config.qualifies(pressure, touchMajor)) {
            qualifyingFrames += 1
            if (qualifyingFrames >= config.confirmFrames) {
                state = State.Done
                return PressOutcome.Fired(
                    x = x.toInt(),
                    y = y.toInt(),
                    pressure = pressure,
                    latencyMs = (timeUptimeMs - downUptimeMs).coerceAtLeast(0L),
                )
            }
        } else {
            qualifyingFrames = 0
            if (max(dx, dy) > config.maxMovePx) {
                state = State.Done
                return PressOutcome.Rejected(RejectReason.MOVED)
            }
        }
        return PressOutcome.Idle
    }
}