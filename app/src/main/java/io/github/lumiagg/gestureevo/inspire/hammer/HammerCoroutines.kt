package io.github.lumiagg.gestureevo.inspire.hammer

import kotlinx.coroutines.CancellationException

/**
 * Like [runCatching], but lets coroutine cancellation propagate instead of turning it into a
 * failed result. GestureEVO treats swallowed cancellation as a defect for async work.
 */
internal suspend fun <T> runSuspendCatching(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Throwable) {
    Result.failure(error)
}
