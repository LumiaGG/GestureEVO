package io.github.lumiagg.gestureevo.inspire

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator

/**
 * Smartisan's press-in animation: a fingerprint ripple expands from the touch point so the
 * OCR pass has something to play under. It deliberately paints no dim layer — see onDraw.
 */
class HammerActivationView(context: Context) : View(context) {

    private val dimPaint = Paint()
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var progress = 0f
    private var originX = 0f
    private var originY = 0f
    private var animator: ValueAnimator? = null

    /** Marker mode skips the dim and rings: just the fingerprint, fading out. */
    private var markerOnly = false

    /** While true the rings loop and the dim stays put: this is the loading state. */
    private var repeating = false

    init {
        visibility = GONE
        isClickable = false
        isFocusable = false
    }

    /** Loops the ripple until the OCR pass is done, acting as the progress indicator. */
    fun startRepeating(x: Float, y: Float) {
        markerOnly = false
        repeating = true
        originX = x
        originY = y
        progress = 0f
        alpha = 1f
        visibility = VISIBLE
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = CYCLE_MS
            // The loops exist to cover a slow read, not to run forever: a session that
            // never reports ready would otherwise keep a full-screen overlay animating
            // until the next press. 14 cycles is longer than any read we allow.
            repeatCount = MAX_CYCLES
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidateRingArea()
            }
            start()
        }
    }

    fun fadeOutAndStop(onEnd: () -> Unit) {
        animator?.cancel()
        animator = null
        animate()
            .alpha(0f)
            .setDuration(FADE_OUT_MS)
            .withEndAction {
                visibility = GONE
                onEnd()
            }
            .start()
    }

    fun start(x: Float, y: Float, onEnd: () -> Unit) {
        markerOnly = false
        originX = x
        originY = y
        progress = 0f
        visibility = VISIBLE
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DURATION_MS
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidateRingArea()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    // Keep the last dimmed frame; the activity fades in over it and the
                    // overlay is dropped afterwards, so there is no visible flash.
                    onEnd()
                }
            })
            start()
        }
    }

    /** Leaves a fingerprint at the press point after the chips have exploded. */
    fun showMarker(x: Float, y: Float, onEnd: () -> Unit) {
        markerOnly = true
        originX = x
        originY = y
        progress = 0f
        visibility = VISIBLE
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MARKER_DURATION_MS
            interpolator = DecelerateInterpolator(1.2f)
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidateRingArea()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    visibility = GONE
                    onEnd()
                }
            })
            start()
        }
    }

    fun cancel() {
        animator?.cancel()
        animator = null
        visibility = GONE
    }

    /**
     * Repaints just the circles' bounding box.
     *
     * This view fills the whole screen because it lives in a full-screen overlay window, and
     * [invalidate] would dirty the entire surface. While the ripple is the progress indicator
     * for a slow accessibility read that meant a full-screen GPU pass at 60 fps for seconds;
     * nothing outside the rings can change, so only their box is marked dirty.
     */
    private fun invalidateRingArea() {
        val density = resources.displayMetrics.density
        // baseRadius + the largest growth + the widest stroke, plus a pixel of slack.
        val reach = (26f + 96f) * density + 3f * density
        invalidate(
            (originX - reach).toInt(),
            (originY - reach).toInt(),
            (originX + reach).toInt(),
            (originY + reach).toInt(),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        // No full-screen black fill here on purpose. This view lives in a
        // TYPE_ACCESSIBILITY_OVERLAY window that spans the whole screen, so painting
        // `canvas.drawColor(black)` turned it into exactly what ColorOS's phone manager
        // classifies as a "black floating window" (riskType 1) and responds to by silently
        // removing this app from enabled_accessibility_services. The expanding rings below
        // carry the feedback on their own.

        val baseRadius = 26f * density
        if (!markerOnly) for (index in 0 until 4) {
            val delay = index * 0.09f
            val p = ((progress - delay) / (1f - delay)).coerceIn(0f, 1f)
            if (p <= 0f) continue
            val radius = baseRadius + p * 96f * density
            val alpha = ((1f - p) * 130f).toInt().coerceIn(0, 255)
            ringPaint.strokeWidth = (0.8f + p * 1.1f) * density
            ringPaint.color = Color.argb(alpha, 208, 213, 220)
            canvas.drawCircle(originX, originY, radius, ringPaint)
        }

    }

    companion object {
        const val DURATION_MS = 560L
        const val MARKER_DURATION_MS = 1200L
        const val CYCLE_MS = 760L
        const val FADE_OUT_MS = 220L
        /** Upper bound for the loading loop; ~10.6 s of cycles. */
        const val MAX_CYCLES = 14
        /** Just enough to register the press; never a blocking wait for slow OCR. */
        const val MIN_VISIBLE_MS = 0L
    }
}
