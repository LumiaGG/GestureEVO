package io.github.lumiagg.gestureevo.utils

import android.view.MotionEvent

/** A pointer snapshot that can outlive the event and cross window coordinate spaces. */
internal data class ScreenTouch(val pointerId: Int, val x: Float, val y: Float) {
    fun update(event: MotionEvent): ScreenTouch? {
        if (event.endsTouchStream) return null
        val index = event.findPointerIndex(pointerId)
        if (index < 0 || (event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.actionIndex == index)) {
            return null
        }
        return from(event, index)
    }

    companion object {
        fun from(event: MotionEvent, index: Int = 0) = ScreenTouch(
            event.getPointerId(index),
            event.rawX + event.getX(index) - event.x,
            event.rawY + event.getY(index) - event.y,
        )
    }
}

internal val MotionEvent.endsTouchStream: Boolean
    get() = actionMasked == MotionEvent.ACTION_UP || actionMasked == MotionEvent.ACTION_CANCEL
