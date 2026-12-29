package io.github.lumiagg.gestureevo.pointer.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.lumiagg.gestureevo.databinding.ViewPointerColorControlsBinding
import io.github.lumiagg.gestureevo.pointer.ColorPickResult
import io.github.lumiagg.gestureevo.pointer.PointerColor
import io.github.lumiagg.gestureevo.pointer.PointerColorSelection
import io.github.lumiagg.gestureevo.utils.DynamicColorUtils
import io.github.lumiagg.gestureevo.utils.Point

/** Borrows the captured frame. Sampling and rendering use the same physical screen pixels. */
@SuppressLint("ClickableViewAccessibility")
internal class PointerColorPickerView(
    context: Context,
    image: Bitmap,
    anchor: Point?,
    private val finish: (String?) -> Unit,
) : FrameLayout(context) {
    private val controls = ViewPointerColorControlsBinding.inflate(LayoutInflater.from(context), this, false)
    private var frame: Bitmap? = image
    private val selection = PointerColorSelection(image.width, image.height, anchor)
    private val origin = IntArray(2)
    private val bounds = Rect()
    private val pixels = IntArray(GRID * GRID)
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pixelPaint = Paint()
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
    }
    private var color = PointerColor(image.getPixel(selection.x, selection.y))

    init {
        setWillNotDraw(false)
        addView(controls.root)
        refreshTheme()
        controls.cancel.setOnClickListener { finish(null) }
        controls.fine.setOnClickListener { finish(color.hex) }
        controls.fine.setOnTouchListener { _, event -> sample(event, fine = true) }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
    }

    fun refreshTheme() {
        controls.root.setCardBackgroundColor(DynamicColorUtils.surfaceContainerHighestColor)
        controls.instructions.setTextColor(DynamicColorUtils.onSurfaceColor)
        controls.cancel.setTextColor(DynamicColorUtils.primaryColor)
    }

    fun clearFrame() {
        frame = null
        pixels.fill(0)
        visibility = GONE
    }

    override fun onDetachedFromWindow() {
        if (frame != null) finish(null)
        super.onDetachedFromWindow()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        getLocationOnScreen(origin)
        val bitmap = frame ?: return
        bounds.set(-origin[0], -origin[1], bitmap.width - origin[0], bitmap.height - origin[1])
        controls.root.translationY = if (selection.y - origin[1] > height / 2) {
            paddingTop + 12f * density - controls.root.top
        } else 0f
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        when (event.actionMasked) {
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> sample(event)
            else -> super.dispatchTouchEvent(event)
        }

    override fun onTouchEvent(event: MotionEvent): Boolean = sample(event)

    private fun sample(event: MotionEvent, fine: Boolean = false): Boolean {
        val bitmap = frame ?: return false
        when (selection.touch(event.actionMasked, event.rawX, event.rawY, fine)) {
            ColorPickResult.PREVIEW -> {
                controls.root.alpha = 0f
                postInvalidateOnAnimation()
            }
            ColorPickResult.COPY -> {
                updateColor(bitmap)
                finish(color.hex)
            }
            ColorPickResult.CANCEL -> finish(null)
            ColorPickResult.IGNORE -> Unit
        }
        return true
    }

    private fun updateColor(bitmap: Bitmap) {
        val value = bitmap.getPixel(selection.x, selection.y)
        if (value != color.argb) color = PointerColor(value)
    }

    override fun onDraw(canvas: Canvas) {
        val bitmap = frame ?: return
        canvas.drawBitmap(bitmap, null, bounds, null)
        updateColor(bitmap)
        val x = selection.x - origin[0] + 0.5f
        val y = selection.y - origin[1] + 0.5f
        paint.style = Paint.Style.STROKE
        paint.color = Color.BLACK
        paint.strokeWidth = 3f * density
        canvas.drawCircle(x, y, 9f * density, paint)
        paint.color = Color.WHITE
        paint.strokeWidth = 1.5f * density
        canvas.drawCircle(x, y, 9f * density, paint)
        drawLens(canvas, bitmap, x, y)
    }

    private fun drawLens(canvas: Canvas, bitmap: Bitmap, x: Float, y: Float) {
        val gap = 8f * density
        val left = paddingLeft + gap
        val right = width - paddingRight - gap
        var top = paddingTop + gap
        var bottom = height - paddingBottom - gap
        if (controls.root.alpha > 0f) {
            if (controls.root.translationY < 0f) top = controls.root.y + controls.root.height + gap
            else bottom = controls.root.y - gap
        }
        val scale = minOf(density, (right - left) / LENS_WIDTH, (bottom - top) / LENS_HEIGHT)
        if (scale <= 0f) return
        val w = LENS_WIDTH * scale
        val h = LENS_HEIGHT * scale
        val clearance = 44f * density
        var lensX = x - w / 2
        val lensY = when {
            y - h - clearance >= top -> y - h - clearance
            y + h + clearance <= bottom -> y + clearance
            else -> {
                lensX = if (x < width / 2) x + clearance else x - w - clearance
                y - h / 2
            }
        }
        canvas.save()
        canvas.translate(lensX.coerceIn(left, maxOf(left, right - w)), lensY.coerceIn(top, maxOf(top, bottom - h)))
        canvas.scale(scale, scale)
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(25, 25, 28)
        canvas.drawRoundRect(0f, 0f, LENS_WIDTH, LENS_HEIGHT, 18f, 18f, paint)
        paint.color = color.argb
        canvas.drawCircle(24f, 120f, 8f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = Color.WHITE
        canvas.drawCircle(24f, 120f, 8f, paint)
        label.textSize = 17f
        canvas.drawText(color.hex, 87f, 126f, label)
        label.textSize = 12f
        canvas.drawText(color.rgb, LENS_WIDTH / 2, 146f, label)
        drawPixels(canvas, bitmap)
        canvas.restore()
    }

    private fun drawPixels(canvas: Canvas, bitmap: Bitmap) {
        val left = selection.x - GRID / 2
        val top = selection.y - GRID / 2
        val sourceLeft = left.coerceAtLeast(0)
        val sourceTop = top.coerceAtLeast(0)
        val cols = minOf(bitmap.width, left + GRID) - sourceLeft
        val rows = minOf(bitmap.height, top + GRID) - sourceTop
        bitmap.getPixels(pixels, 0, GRID, sourceLeft, sourceTop, cols, rows)
        // Replicate edge pixels so that the sampled pixel always occupies the middle cell.
        for (row in 0 until GRID) {
            val sourceY = (top + row - sourceTop).coerceIn(0, rows - 1)
            for (column in 0 until GRID) {
                val sourceX = (left + column - sourceLeft).coerceIn(0, cols - 1)
                pixelPaint.color = pixels[sourceY * GRID + sourceX]
                val x = 31f + column * 10f
                val y = 12f + row * 10f
                canvas.drawRect(x, y, x + 10f, y + 10f, pixelPaint)
            }
        }
        paint.color = Color.BLACK
        paint.strokeWidth = 3f
        canvas.drawRect(70f, 51f, 82f, 63f, paint)
        paint.color = Color.WHITE
        paint.strokeWidth = 1.5f
        canvas.drawRect(70f, 51f, 82f, 63f, paint)
    }

    private companion object {
        const val GRID = 9
        const val LENS_WIDTH = 152f
        const val LENS_HEIGHT = 158f
    }
}
