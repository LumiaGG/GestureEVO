package io.github.lumiagg.gestureevo.gesture.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors
import io.github.lumiagg.gestureevo.utils.DynamicColorUtils

internal enum class TriggerIndicatorEdges(val left: Boolean, val right: Boolean) {
    NONE(false, false),
    LEFT(true, false),
    RIGHT(false, true),
    BOTH(true, true);

    companion object {
        fun fromBounds(left: Int, right: Int, screenWidth: Int): TriggerIndicatorEdges {
            if (screenWidth <= 0 || left >= right) return NONE
            return when {
                left == 0 && right == screenWidth -> BOTH
                left == 0 -> LEFT
                right == screenWidth -> RIGHT
                else -> NONE
            }
        }
    }
}

internal fun defaultTriggerIndicatorColor(context: Context): Int {
    val primary = DynamicColorUtils.primaryColor.takeIf { it != 0 }
        ?: MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, 0)
    return ColorUtils.setAlphaComponent(primary, 140)
}

internal fun triggerAreaPreviewColor(isMirror: Boolean): Int {
    val color = if (isMirror) DynamicColorUtils.inversePrimaryColor else DynamicColorUtils.primaryColor
    return ColorUtils.setAlphaComponent(color, 72)
}

internal class TriggerEdgeIndicatorDrawable : Drawable() {
    private val paint = Paint()
    private var lineWidthPx = 0f
    private var edges = TriggerIndicatorEdges.NONE

    fun update(color: Int, widthPx: Float, edges: TriggerIndicatorEdges) {
        if (paint.color == color && lineWidthPx == widthPx && this.edges == edges) return
        paint.color = color
        lineWidthPx = widthPx
        this.edges = edges
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val area = bounds
        val width = lineWidthPx.coerceAtMost(area.width().toFloat())
        if (width <= 0f || area.isEmpty || paint.alpha == 0) return
        val left = area.left.toFloat()
        val right = area.right.toFloat()
        val top = area.top.toFloat()
        val bottom = area.bottom.toFloat()
        if (edges == TriggerIndicatorEdges.BOTH && width * 2 >= area.width()) {
            canvas.drawRect(left, top, right, bottom, paint)
            return
        }
        if (edges.left) canvas.drawRect(left, top, left + width, bottom, paint)
        if (edges.right) canvas.drawRect(right - width, top, right, bottom, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Android")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
