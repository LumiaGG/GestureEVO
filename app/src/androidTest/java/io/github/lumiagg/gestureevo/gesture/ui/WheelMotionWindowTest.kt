package io.github.lumiagg.gestureevo.gesture.ui

import android.animation.ValueAnimator
import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams
import androidx.core.animation.doOnEnd
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lumiagg.gestureevo.gesture.config.GestureActionItem
import io.github.lumiagg.gestureevo.settings.ExternalActionSettingsActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelMotionWindowTest {
    @Test fun reopeningDuringCollapseKeepsTheNewWheelVisibleAndCancellable() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, ExternalActionSettingsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        withContext(Dispatchers.Main) {
            val wheel = MainActionView(activity)
            try {
                activity.addContentView(wheel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                wheel.disableAllWheelVibrate = true
                wheel.config.rectangleLayoutEnabled = true
                wheel.setModeList(listOf(GestureActionItem(), GestureActionItem()))
                var hidden = 0
                var releases = 0
                wheel.onHiddenCallback = { hidden++ }
                wheel.statusCallback = object : MainActionView.StatusCallback {
                    override fun executeAction(modelItem: ActionView.ModelItem, isPress: Boolean, isUp: Boolean): Boolean {
                        if (isUp) releases++
                        return isUp
                    }
                }

                withTimeout(15_000L) {
                    wheel.show(showAnim = true)
                    awaitTransition()
                    wheel.hide()
                    val completedBeforeReopen = hidden
                    wheel.show(showAnim = false)
                    assertEquals(1f, wheel.alpha, 0f)
                    awaitTransition()
                    assertEquals(completedBeforeReopen, hidden)
                    assertEquals(View.VISIBLE, wheel.visibility)
                    val first = wheel.ringsFlatten.first()
                    val time = SystemClock.uptimeMillis()
                    fun touch(action: Int) {
                        val event = MotionEvent.obtain(time, time, action, first.x + 4f, first.y + 4f, 0)
                        try {
                            wheel.onTouchEvent(event)
                        } finally {
                            event.recycle()
                        }
                    }
                    touch(MotionEvent.ACTION_DOWN)
                    assertTrue(wheel.modelList.first().view.isSelected)
                    touch(MotionEvent.ACTION_CANCEL)
                    assertEquals(0, releases)
                    assertEquals(View.GONE, wheel.visibility)
                }
            } finally {
                wheel.release()
                activity.finish()
            }
        }
    }

    private suspend fun awaitTransition() {
        // Use the same system animator scale as the wheel, including disabled animations.
        val complete = CompletableDeferred<Unit>()
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 400
            doOnEnd { complete.complete(Unit) }
            start()
        }
        try {
            complete.await()
        } finally {
            animator.cancel()
        }
    }
}
