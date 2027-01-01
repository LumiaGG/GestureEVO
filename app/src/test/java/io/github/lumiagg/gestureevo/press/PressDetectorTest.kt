package io.github.lumiagg.gestureevo.press

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the measured contract: light taps stay below pressure 24 / major 18, deliberate
 * presses start above 53 / 24, so the default 38 / 24 threshold never fires on a tap.
 */
class PressDetectorTest {

    private fun PressDetector.feed(
        pressure: Int,
        major: Int,
        count: Int,
        startAt: Long = 0L,
        stepMs: Long = 8L,
        x: Float = 500f,
        y: Float = 1000f,
    ): PressOutcome {
        var outcome: PressOutcome = PressOutcome.Idle
        repeat(count) { index ->
            val result = onEvent(
                action = if (index == 0) android.view.MotionEvent.ACTION_DOWN else android.view.MotionEvent.ACTION_MOVE,
                x = x, y = y, pressure = pressure, touchMajor = major,
                pointerCount = 1, timeUptimeMs = startAt + index * stepMs,
            )
            if (result != PressOutcome.Idle) outcome = result
        }
        return outcome
    }

    @Test
    fun `deliberate press fires while finger is still down`() {
        val detector = PressDetector()
        detector.onEvent(android.view.MotionEvent.ACTION_DOWN, 500f, 1000f, 11, 12, 1, 0)
        val outcome = detector.feed(pressure = 62, major = 30, count = 4, startAt = 8)

        assertTrue("expected Fired, got $outcome", outcome is PressOutcome.Fired)
        val fired = outcome as PressOutcome.Fired
        assertEquals(62, fired.pressure)
        assertEquals(500, fired.x)
        assertEquals(1000, fired.y)
        // 4 frames at 8 ms, measured from the initial DOWN.
        assertEquals(32L, fired.latencyMs)
    }

    @Test
    fun `light tap never fires`() {
        val detector = PressDetector()
        val outcome = detector.feed(pressure = 23, major = 18, count = 20)
        assertEquals(PressOutcome.Idle, outcome)
    }

    @Test
    fun `pressure alone without area does not fire`() {
        val detector = PressDetector()
        val outcome = detector.feed(pressure = 60, major = 10, count = 10)
        assertEquals(PressOutcome.Idle, outcome)
    }

    @Test
    fun `area alone without pressure does not fire`() {
        val detector = PressDetector()
        val outcome = detector.feed(pressure = 15, major = 40, count = 10)
        assertEquals(PressOutcome.Idle, outcome)
    }

    @Test
    fun `fires only once per gesture`() {
        val detector = PressDetector()
        val first = detector.feed(pressure = 62, major = 30, count = 4)
        assertTrue(first is PressOutcome.Fired)
        val second = detector.feed(pressure = 62, major = 30, count = 10, startAt = 40)
        assertEquals(PressOutcome.Idle, second)
    }

    @Test
    fun `rearms after the finger lifts`() {
        val detector = PressDetector()
        detector.feed(pressure = 62, major = 30, count = 4)
        detector.onEvent(android.view.MotionEvent.ACTION_UP, 500f, 1000f, 0, 0, 0, 40)
        val outcome = detector.feed(pressure = 60, major = 29, count = 4, startAt = 48)
        assertTrue("second gesture should fire, got $outcome", outcome is PressOutcome.Fired)
    }

    @Test
    fun `palm is rejected even though it looks like a strong press`() {
        val detector = PressDetector()
        val outcome = detector.onEvent(android.view.MotionEvent.ACTION_DOWN, 500f, 1000f, 93, 50, 7, 0)
        assertEquals(PressOutcome.Rejected(RejectReason.PALM), outcome)
    }

    @Test
    fun `vertical scroll is rejected`() {
        val detector = PressDetector()
        detector.onEvent(android.view.MotionEvent.ACTION_DOWN, 500f, 1000f, 30, 20, 1, 0)
        var outcome: PressOutcome = PressOutcome.Idle
        for (index in 1..6) {
            val result = detector.onEvent(
                android.view.MotionEvent.ACTION_MOVE, 500f, 1000f + index * 20, 12, 12, 1, index * 8L,
            )
            if (result != PressOutcome.Idle) outcome = result
        }
        assertEquals(PressOutcome.Rejected(RejectReason.MOVED), outcome)
    }

    @Test
    fun `early release before enough frames is reported`() {
        val detector = PressDetector()
        detector.feed(pressure = 62, major = 30, count = 2)
        val outcome = detector.onEvent(android.view.MotionEvent.ACTION_UP, 500f, 1000f, 0, 0, 0, 16)
        assertEquals(PressOutcome.Rejected(RejectReason.RELEASED_EARLY), outcome)
    }

    @Test
    fun `custom confirm frames shortens latency`() {
        val detector = PressDetector(PressConfig(confirmFrames = 2))
        val outcome = detector.feed(pressure = 62, major = 30, count = 2)
        assertTrue(outcome is PressOutcome.Fired)
        assertEquals(8L, (outcome as PressOutcome.Fired).latencyMs)
    }
}