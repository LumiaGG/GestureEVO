package io.github.lumiagg.gestureevo.gesture.adjustment

import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager.LayoutParams
import androidx.annotation.MainThread
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.AdjustmentFeedbackBinding
import io.github.lumiagg.gestureevo.diagnostics.AppLogger
import io.github.lumiagg.gestureevo.diagnostics.LogLevel
import io.github.lumiagg.gestureevo.diagnostics.LogModule
import io.github.lumiagg.gestureevo.floating.BaseFloatingWindow
import io.github.lumiagg.gestureevo.gesture.GestureService
import io.github.lumiagg.gestureevo.utils.DynamicColorUtils
import io.github.lumiagg.gestureevo.utils.GlassEffectUtils
import io.github.lumiagg.gestureevo.utils.ToastHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@MainThread
internal class SlideAdjustmentController(private val service: GestureService) :
    BaseFloatingWindow(service, service, "SlideAdjustment") {
    private val scope = CoroutineScope(Dispatchers.Main.immediate + Job(service.job))
    private val levels = SystemLevels(service)
    private val serial = Mutex()
    private var current: SlideAdjustment? = null
    private var tracking: Job? = null
    private var feedback: AdjustmentFeedbackBinding? = null

    fun begin(target: AdjustmentTarget, screenY: Float) {
        if (current?.finished == false) cancel()
        if (!scope.isActive || !screenY.isFinite()) return
        val metrics = service.resources.displayMetrics
        val travel = minOf(metrics.heightPixels * 0.4f, metrics.density * 280f).coerceAtLeast(1f)
        val drag = SlideAdjustment(screenY, travel)
        current = drag
        tracking = scope.launch {
            try {
                // A new drag must read the level after the previous release's final write.
                serial.withLock {
                    drag.run(
                        read = { withContext(Dispatchers.IO) { levels.read(target) } },
                        write = { level -> withContext(Dispatchers.IO) { levels.write(target, level) } },
                        display = { percent -> show(target, percent) },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AdjustmentUnavailable) {
                if (current === drag) ToastHelper.showInUIThread(service, e.messageId)
            } catch (e: Exception) {
                AppLogger.event(
                    LogModule.ACTION, "slide_adjustment_failed", LogLevel.WARN,
                    fields = mapOf("target" to target.name), error = e,
                )
                if (current === drag) {
                    val message = when {
                        target == AdjustmentTarget.MEDIA_VOLUME -> R.string.adjustment_volume_failed
                        e is SecurityException -> R.string.adjustment_brightness_permission
                        else -> R.string.adjustment_brightness_failed
                    }
                    ToastHelper.showInUIThread(service, message)
                }
            } finally {
                if (current === drag) {
                    current = null
                    tracking = null
                    hide()
                }
            }
        }
    }

    fun move(screenY: Float) {
        current?.move(screenY)
    }

    fun finish() {
        current?.finish()
        hide()
    }

    fun cancel() {
        current = null
        tracking?.cancel()
        tracking = null
        hide()
    }

    fun destroy() {
        cancel()
        scope.cancel()
    }

    private fun show(target: AdjustmentTarget, percent: Int) {
        val binding = feedback ?: AdjustmentFeedbackBinding.inflate(
            LayoutInflater.from(DynamicColorUtils.dynamicThemedContext(service))
        ).also { panel ->
            val volume = target == AdjustmentTarget.MEDIA_VOLUME
            panel.icon.setImageResource(if (volume) R.drawable.ic_volume_slide_24 else R.drawable.ic_brightness_slide_24)
            panel.icon.contentDescription = service.getString(
                if (volume) R.string.gesture_action_volume_slide else R.string.gesture_action_brightness_slide
            )
            GlassEffectUtils.applyGlassEdge(panel.root)
            feedback = panel
            attachViewSafely(panel.root, LayoutParams().apply {
                configureAccessibilityOverlay(
                    flags = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE,
                    width = LayoutParams.WRAP_CONTENT,
                    height = LayoutParams.WRAP_CONTENT,
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL,
                    y = (service.resources.displayMetrics.density * 32).toInt(),
                    allowDisplayCutout = false,
                    title = "GestureEVO:SlideAdjustment",
                )
            })
        }
        binding.progress.setProgressCompat(percent, false)
        binding.percent.text = service.getString(R.string.display_percent, percent)
    }

    private fun hide() {
        val panel = feedback ?: return
        feedback = null
        panel.root.visibility = View.GONE
        detachViewSafely(panel.root)
    }
}
