package io.github.lumiagg.gestureevo.gesture

import android.os.SystemClock
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.GestureActionViewBinding
import io.github.lumiagg.gestureevo.gesture.config.GestureActionItem
import io.github.lumiagg.gestureevo.gesture.config.GestureActionType
import io.github.lumiagg.gestureevo.sideappindex.opensSideAppIndex
import io.github.lumiagg.gestureevo.utils.uriBuilder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelTouchHandoffTest {
    @Test
    fun nativeWheelTouchUsesExistingDispatchUntilAnIndexActionNeedsHandoff() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_GestureEVO)
        instrumentation.runOnMainSync {
            val wheel = GestureActionViewBinding.inflate(LayoutInflater.from(context)).root
            wheel.visibility = View.VISIBLE
            val time = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, 20f, 20f, 0)
            val cancel = MotionEvent.obtain(time, time + 1, MotionEvent.ACTION_CANCEL, 20f, 20f, 0)
            try {
                val item = GestureActionItem()
                wheel.capturesNativeWheelTouch = item.opensSideAppIndex()
                assertFalse(wheel.dispatchTouchEvent(down))
                assertNull(wheel.nativeTouch)

                item.secondStageLink = uriBuilder(GestureActionType.SIDE_APP_INDEX).build().toString()
                wheel.capturesNativeWheelTouch = item.opensSideAppIndex()
                assertTrue(wheel.dispatchTouchEvent(down))
                val forwarded = mutableListOf<Int>()
                wheel.holdNativeTouch { forwarded.add(it.actionMasked) }
                assertTrue(wheel.dispatchTouchEvent(cancel))
                assertEquals(listOf(MotionEvent.ACTION_CANCEL), forwarded)
                assertNull(wheel.nativeTouch)
            } finally {
                down.recycle()
                cancel.recycle()
                wheel.release()
            }
        }
    }
}
