package io.github.lumiagg.gestureevo.floating

import android.view.View
import androidx.annotation.MainThread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Screenshot callers must wait for the overlay to leave the window, including animated exits. */
@MainThread
internal suspend fun View.awaitOverlayDetach(requestHide: () -> Unit = {}): Boolean {
    if (!isAttachedToWindow) return true
    val detached = CompletableDeferred<Unit>()
    val listener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) { detached.complete(Unit) }
    }
    addOnAttachStateChangeListener(listener)
    return try {
        requestHide()
        withTimeoutOrNull(2_000L) { detached.await() } != null
    } finally {
        removeOnAttachStateChangeListener(listener)
    }
}
