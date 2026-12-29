package io.github.lumiagg.gestureevo.gesture.ui

import android.view.MotionEvent
import io.github.lumiagg.gestureevo.utils.ScreenTouch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelTouchTest {
    private val center = ScreenTouch(0, 28f, 504f)

    @Test fun cancellationNeverReleasesAnItemOrTheCenterOnLateLayout() {
        val touch = WheelTouch()
        touch.finish(MotionEvent.ACTION_CANCEL, center)

        assertFalse(touch.isActive)
        assertTrue(touch.isCancelled)
        assertFalse(touch.canShow(touch))
        assertNull(touch.takeRelease())
        touch.finish(MotionEvent.ACTION_UP, center)
        assertNull(touch.takeRelease())
    }

    @Test fun aReleaseBeforeLayoutCanBeDeliveredOnlyOnce() {
        val touch = WheelTouch()
        assertNull(touch.takeRelease())
        touch.finish(MotionEvent.ACTION_UP, center)

        assertFalse(touch.isActive)
        assertTrue(touch.canShow(touch))
        assertEquals(center, touch.takeRelease())
        assertNull(touch.takeRelease())
    }

    @Test fun layoutFromAPreviousTouchCannotReuseTheNextSelection() {
        val first = WheelTouch()
        first.finish(MotionEvent.ACTION_UP, center)
        val next = WheelTouch()
        val item = ScreenTouch(0, 112f, 470f)

        assertFalse(first.canShow(next))
        assertTrue(next.isActive)
        next.finish(MotionEvent.ACTION_UP, item)
        assertEquals(item, next.takeRelease())
    }
}
