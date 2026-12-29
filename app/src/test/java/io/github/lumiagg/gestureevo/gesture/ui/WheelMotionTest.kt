package io.github.lumiagg.gestureevo.gesture.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelMotionTest {
    @Test fun openingStaggersOutwardsAndSettlesAfterTheLastIcon() {
        val motion = WheelMotion(opening = true, itemCount = 24)
        assertTrue(motion.progress(0, 60f) > 0f)
        assertEquals(0f, motion.progress(23, 60f), 0f)
        assertTrue(motion.progress(0, 200f) > 1f)
        assertEquals(350L, motion.durationMs)
        for (index in 0 until 24) {
            assertEquals(1f, motion.progress(index, 350f), 0f)
        }
    }

    @Test fun closingStartsWithTheOuterItemsAndCompletesEvenWithoutSlots() {
        val motion = WheelMotion(opening = false, itemCount = 12)
        assertEquals(0f, motion.progress(0, 50f), 0f)
        assertTrue(motion.progress(11, 50f) < 0f)
        assertEquals(280L, motion.durationMs)
        assertEquals(1f, motion.progress(0, 280f), 0f)
        assertEquals(250L, WheelMotion(opening = false, itemCount = 0).durationMs)
    }
}
