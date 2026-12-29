package io.github.lumiagg.gestureevo.gesture.ui

import android.view.MotionEvent
import io.github.lumiagg.gestureevo.utils.ScreenTouch

/** A wheel can finish laying out after the finger has already left the trigger. */
internal class WheelTouch {
    private enum class State { ACTIVE, RELEASED, CANCELLED }

    private var state = State.ACTIVE
    private var release: ScreenTouch? = null

    val isActive get() = state == State.ACTIVE
    val isCancelled get() = state == State.CANCELLED

    fun canShow(current: WheelTouch): Boolean = this === current && !isCancelled

    fun finish(action: Int, point: ScreenTouch) {
        if (!isActive) return
        when (action) {
            MotionEvent.ACTION_CANCEL -> state = State.CANCELLED
            MotionEvent.ACTION_UP -> {
                state = State.RELEASED
                release = point
            }
        }
    }

    fun takeRelease(): ScreenTouch? = release.also { release = null }
}
