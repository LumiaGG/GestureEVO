package io.github.lumiagg.gestureevo.gesture

import android.content.Intent
import android.graphics.PixelFormat
import android.view.View
import android.view.WindowManager.LayoutParams
import androidx.core.view.doOnPreDraw
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lumiagg.gestureevo.gesture.ui.TriggerView
import io.github.lumiagg.gestureevo.settings.ExternalActionSettingsActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggerClickThroughWindowTest {
    @Test
    fun dispatchSeesAHiddenPanelAndCompletionRestoresIt() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, ExternalActionSettingsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        withContext(Dispatchers.Main) {
            try {
                val trigger = TriggerView(activity)
                val params = LayoutParams(
                    48, 96, LayoutParams.TYPE_APPLICATION_PANEL,
                    LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT,
                ).apply { token = activity.window.decorView.windowToken }
                activity.windowManager.addView(trigger, params)
                try {
                    trigger.awaitVisibleFrame()
                    val completed = TriggerClickThrough().perform(
                        "edge", longPressTimeoutMs = null,
                        hideAndAwait = {
                            trigger.visibility = View.GONE
                            trigger.awaitWindowHidden()
                            true
                        },
                        dispatch = {
                            assertTrue(trigger.isAttachedToWindow)
                            assertEquals(View.GONE, trigger.windowVisibility)
                            true
                        },
                        restore = { trigger.visibility = View.VISIBLE },
                    )
                    assertTrue(completed)
                    trigger.awaitVisibleFrame()
                } finally {
                    activity.windowManager.removeViewImmediate(trigger)
                }
            } finally {
                activity.finish()
            }
        }
    }

    private suspend fun TriggerView.awaitVisibleFrame() {
        val drawing = CompletableDeferred<Unit>()
        doOnPreDraw { drawing.complete(Unit) }
        withTimeout(5_000L) { drawing.await() }
        assertEquals(View.VISIBLE, windowVisibility)
    }
}
