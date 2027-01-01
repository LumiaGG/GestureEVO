package io.github.lumiagg.gestureevo.inspire.hammer

import android.content.Context
import android.view.View
import android.view.WindowManager
import io.github.lumiagg.gestureevo.floating.BaseFloatingWindow
import io.github.lumiagg.gestureevo.inspire.HammerActivationView
import kotlinx.coroutines.CoroutineScope

/** Full-screen, non-touchable overlay that shows the press ripple above the target app. */
internal class HammerRippleOverlay(
    context: Context,
    scope: CoroutineScope,
) : BaseFloatingWindow(context, scope, TAG) {
    private val ripple = HammerActivationView(context)

    private val params = WindowManager.LayoutParams().apply {
        configureAccessibilityOverlay(
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            title = "hammer-press-ripple",
        )
    }

    fun showRipple(x: Int, y: Int) {
        if (!ripple.isAttachedToWindow) addViewSafely(ripple, params)
        ripple.startRepeating(x.toFloat(), y.toFloat())
    }

    /** Hides the ripple before a screenshot so its rings are not baked into the OCR crop. */
    fun hideForCapture() {
        ripple.visibility = View.GONE
    }

    fun showAfterCapture() {
        ripple.visibility = View.VISIBLE
    }

    fun fadeOut() {
        ripple.fadeOutAndStop { detachViewSafely(ripple) }
    }

    /** Cancels immediately, without the fade, e.g. when the attempt is dropped. */
    fun cancelNow() {
        ripple.cancel()
        detachViewSafely(ripple)
    }

    private companion object {
        const val TAG = "HammerRipple"
    }
}