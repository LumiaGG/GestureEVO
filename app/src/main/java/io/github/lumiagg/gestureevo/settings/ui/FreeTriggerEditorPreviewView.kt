package io.github.lumiagg.gestureevo.settings.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import io.github.lumiagg.gestureevo.gesture.config.FreeTriggerConfig
import io.github.lumiagg.gestureevo.gesture.freeTriggerBounds
import io.github.lumiagg.gestureevo.gesture.ui.TriggerEdgeIndicatorDrawable
import io.github.lumiagg.gestureevo.gesture.ui.TriggerIndicatorEdges
import io.github.lumiagg.gestureevo.gesture.ui.triggerAreaPreviewColor
import io.github.lumiagg.gestureevo.utils.ScreenUtil

internal class FreeTriggerEditorPreviewView(context: Context) : View(context) {
    private val screenLocation = IntArray(2)
    private val highlight = Paint()
    private val indicator = TriggerEdgeIndicatorDrawable()
    private var originalBounds = Rect()
    private var mirrorBounds: Rect? = null
    private var screenWidth = 0
    private var indicatorWidthPx = 0f
    private var indicatorColor = 0

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun update(config: FreeTriggerConfig, widthDp: Int, heightDp: Int, color: Int) {
        val screen = ScreenUtil.getScreenDimensions(context)
        screenWidth = screen.width
        originalBounds = freeTriggerBounds(screen, config, isMirror = false, widthDp, heightDp)
        mirrorBounds = if (config.getState(FreeTriggerConfig.FLAG_MIRROR)) {
            freeTriggerBounds(screen, config, isMirror = true, widthDp, heightDp)
        } else {
            null
        }
        indicatorWidthPx = if (config.showEdgeIndicator) {
            config.resolvedEdgeIndicatorWidthDp() * resources.displayMetrics.density
        } else {
            0f
        }
        indicatorColor = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        getLocationOnScreen(screenLocation)
        val save = canvas.save()
        canvas.translate(-screenLocation[0].toFloat(), -screenLocation[1].toFloat())
        drawTrigger(canvas, originalBounds, isMirror = false)
        mirrorBounds?.let { drawTrigger(canvas, it, isMirror = true) }
        canvas.restoreToCount(save)
    }

    private fun drawTrigger(canvas: Canvas, bounds: Rect, isMirror: Boolean) {
        highlight.color = triggerAreaPreviewColor(isMirror)
        canvas.drawRect(bounds, highlight)

        val edges = TriggerIndicatorEdges.fromBounds(bounds.left, bounds.right, screenWidth)
        if (indicatorWidthPx > 0f && edges != TriggerIndicatorEdges.NONE) {
            indicator.bounds = bounds
            indicator.update(indicatorColor, indicatorWidthPx, edges)
            indicator.draw(canvas)
        }
    }
}
