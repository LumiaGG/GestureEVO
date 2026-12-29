package io.github.lumiagg.gestureevo.pointer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.pointer.ui.PointerColorPickerView
import io.github.lumiagg.gestureevo.utils.Point
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test

class PointerColorPickerViewTest {
    @Test fun samplesTheFinalPixelAndHandlesCancellationWithoutReadingTheDisplay() = runBlocking {
        withContext(Dispatchers.Main) {
            val context = ContextThemeWrapper(
                InstrumentationRegistry.getInstrumentation().targetContext,
                com.google.android.material.R.style.Theme_Material3_DayNight,
            )
            val frame = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            val preview = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888)
            val result = mutableListOf<String?>()
            fun create(): PointerColorPickerView = PointerColorPickerView(context, frame, Point(63f, 0f)) {
                result.add(it)
            }.apply {
                measure(
                    View.MeasureSpec.makeMeasureSpec(preview.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(preview.height, View.MeasureSpec.EXACTLY),
                )
                layout(0, 0, preview.width, preview.height)
                draw(Canvas(preview))
            }
            try {
                frame.setPixel(63, 0, 0xff0a93ef.toInt())
                frame.setPixel(0, 63, 0xff0040fa.toInt())
                val direct = create()
                direct.touch(MotionEvent.ACTION_DOWN, 10f, 30f)
                direct.touch(MotionEvent.ACTION_UP, 0f, 63f)
                direct.clearFrame()
                val fine = create()
                val control = fine.findViewById<View>(R.id.fine)
                control.touch(MotionEvent.ACTION_DOWN, 0f, 0f)
                control.touch(MotionEvent.ACTION_UP, 0f, 0f)
                fine.clearFrame()
                val cancelled = create()
                cancelled.touch(MotionEvent.ACTION_DOWN, 0f, 30f)
                cancelled.touch(MotionEvent.ACTION_CANCEL, 0f, 30f)
                cancelled.clearFrame()
                assertEquals(listOf("#0040FA", "#0A93EF", null), result)
            } finally {
                frame.recycle()
                preview.recycle()
            }
        }
    }

    private fun View.touch(action: Int, x: Float, y: Float) {
        val time = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(time, time, action, x, y, 0)
        try {
            dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }
}
