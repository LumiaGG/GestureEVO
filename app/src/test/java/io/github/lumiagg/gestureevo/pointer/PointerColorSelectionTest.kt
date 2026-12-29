package io.github.lumiagg.gestureevo.pointer

import android.view.MotionEvent
import io.github.lumiagg.gestureevo.utils.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PointerColorSelectionTest {
    @Test fun menuColorChoiceOwnsTheReleaseAndDoesNotEnterTextSelection() {
        val state = PointerHoverState()
        state.show()
        state.highlight(PointerHoverAction.SELECT)
        state.highlight(PointerHoverAction.COLOR_PICKER)
        assertFalse(state.enterSelection())
        assertEquals(PointerHoverAction.COLOR_PICKER, state.release())
        assertNull(state.release())
    }

    @Test fun colorLabelsKeepLeadingZerosAndIgnoreTheAlphaChannel() {
        val sample = PointerColor(0x4f00af03)
        assertEquals("#00AF03", sample.hex)
        assertEquals("RGB(0, 175, 3)", sample.rgb)
        assertEquals("#FFFFFF", PointerColor(-1).hex)
    }

    @Test fun directTouchUsesTheReleasePixelAndStaysInBounds() {
        val picker = PointerColorSelection(100, 200, null)
        assertEquals(50, picker.x)
        assertEquals(100, picker.y)
        picker.touch(MotionEvent.ACTION_DOWN, 9f, 18f)
        assertEquals(9, picker.x)
        assertEquals(18, picker.y)
        assertEquals(ColorPickResult.COPY, picker.touch(MotionEvent.ACTION_UP, 103f, -1f))
        assertEquals(99, picker.x)
        assertEquals(0, picker.y)
        assertEquals(ColorPickResult.IGNORE, picker.touch(MotionEvent.ACTION_UP, 0f, 0f))
    }

    @Test fun fineAdjustmentStartsAtThePointerAndKeepsFractionalMotion() {
        val picker = PointerColorSelection(100, 200, Point(28f, 314f))
        picker.touch(MotionEvent.ACTION_DOWN, 600f, 700f, fine = true)
        assertEquals(28, picker.x)
        assertEquals(199, picker.y)
        for (i in 1..4) picker.touch(MotionEvent.ACTION_MOVE, 600f + i, 700f - i)
        assertEquals(29, picker.x)
        assertEquals(198, picker.y)
        assertEquals(ColorPickResult.COPY, picker.touch(MotionEvent.ACTION_UP, 604f, 696f))
    }

    @Test fun cancellationAndSecondFingerNeverCommitTheSample() {
        for (action in listOf(MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN)) {
            val picker = PointerColorSelection(100, 200, null)
            assertEquals(ColorPickResult.IGNORE, picker.touch(MotionEvent.ACTION_UP, 5f, 5f))
            picker.touch(MotionEvent.ACTION_DOWN, 12f, 23f)
            assertEquals(ColorPickResult.CANCEL, picker.touch(action, 66f, 66f))
            assertEquals(ColorPickResult.IGNORE, picker.touch(MotionEvent.ACTION_UP, 66f, 66f))
        }
    }
}
