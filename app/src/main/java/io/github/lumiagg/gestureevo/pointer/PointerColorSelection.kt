package io.github.lumiagg.gestureevo.pointer

import android.view.MotionEvent
import io.github.lumiagg.gestureevo.utils.Point
import kotlin.math.roundToInt

internal class PointerColor(val argb: Int) {
    val hex = "#" + (argb and 0xffffff).toString(16).padStart(6, '0').uppercase()
    val rgb = "RGB(${argb ushr 16 and 255}, ${argb ushr 8 and 255}, ${argb and 255})"
}

internal enum class ColorPickResult { PREVIEW, COPY, CANCEL, IGNORE }

internal class PointerColorSelection(private val width: Int, private val height: Int, anchor: Point?) {
    var x = (anchor?.x?.toInt() ?: (width / 2)).coerceIn(0, width - 1)
        private set
    var y = (anchor?.y?.toInt() ?: (height / 2)).coerceIn(0, height - 1)
        private set
    private var tracking = false
    private var finished = false
    private var fineOrigin: Point? = null
    private val startX = x
    private val startY = y

    fun touch(action: Int, rawX: Float, rawY: Float, fine: Boolean = false): ColorPickResult {
        if (finished) return ColorPickResult.IGNORE
        when (action) {
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                finished = true
                return ColorPickResult.CANCEL
            }
            MotionEvent.ACTION_DOWN -> {
                tracking = true
                if (fine) fineOrigin = Point(rawX, rawY)
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> if (!tracking) return ColorPickResult.IGNORE
            else -> return ColorPickResult.IGNORE
        }
        val origin = fineOrigin
        if (origin == null) {
            x = rawX.toInt().coerceIn(0, width - 1)
            y = rawY.toInt().coerceIn(0, height - 1)
        } else {
            x = rebasePointerPosition(startX.toFloat(), (rawX - origin.x) / FINE_SCALE, width - 1).roundToInt()
            y = rebasePointerPosition(startY.toFloat(), (rawY - origin.y) / FINE_SCALE, height - 1).roundToInt()
        }
        finished = action == MotionEvent.ACTION_UP
        return if (finished) ColorPickResult.COPY else ColorPickResult.PREVIEW
    }

    private companion object {
        const val FINE_SCALE = 4f
    }
}
