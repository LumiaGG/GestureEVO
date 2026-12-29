package io.github.lumiagg.gestureevo.gesture

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Main-thread owner for the trigger temporarily hidden during an accessibility gesture. */
internal class TriggerClickThrough {
    private var activeTag: String? = null

    fun isHidden(tag: String): Boolean = tag == activeTag

    suspend fun perform(
        tag: String,
        longPressTimeoutMs: Long?,
        hideAndAwait: suspend () -> Boolean,
        dispatch: suspend (durationMs: Long) -> Boolean,
        restore: suspend () -> Unit,
    ): Boolean {
        // Android cancels the previous gesture when another one is dispatched.
        if (activeTag != null) return false
        activeTag = tag
        val duration = longPressTimeoutMs?.plus(LONG_PRESS_MARGIN_MS) ?: TAP_DURATION_MS
        return try {
            if (withTimeoutOrNull(WINDOW_TIMEOUT_MS) { hideAndAwait() } != true) return false
            withTimeoutOrNull(duration + CALLBACK_TIMEOUT_MS) { dispatch(duration) } ?: false
        } finally {
            activeTag = null
            withContext(NonCancellable) { restore() }
        }
    }

    private companion object {
        const val TAP_DURATION_MS = 40L
        const val LONG_PRESS_MARGIN_MS = 100L
        const val WINDOW_TIMEOUT_MS = 250L
        const val CALLBACK_TIMEOUT_MS = 1_000L
    }
}
