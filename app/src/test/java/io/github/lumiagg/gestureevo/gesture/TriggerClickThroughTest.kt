package io.github.lumiagg.gestureevo.gesture

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggerClickThroughTest {
    @Test
    fun injectionWaitsForTheWindowAndRestoresAfterTheResult() = runBlocking {
        val click = TriggerClickThrough()
        val hidden = CompletableDeferred<Boolean>()
        val result = CompletableDeferred<Boolean>()
        val pressed = CompletableDeferred<Long>()
        var restored = false
        val request = async(start = CoroutineStart.UNDISPATCHED) {
            click.perform(
                "edge", longPressTimeoutMs = null,
                hideAndAwait = { hidden.await() },
                dispatch = { duration ->
                    pressed.complete(duration)
                    result.await()
                },
                restore = { restored = true },
            )
        }
        assertTrue(click.isHidden("edge"))
        assertFalse(pressed.isCompleted)
        hidden.complete(true)
        assertEquals(40L, pressed.await())
        assertFalse(restored)
        result.complete(false)
        assertFalse(request.await())
        assertTrue(restored)
        assertFalse(click.isHidden("edge"))
    }

    @Test
    fun cancellationReleasesOnlyTheActiveWindowAndAllowsLongPress() = runBlocking {
        val click = TriggerClickThrough()
        val restored = mutableListOf<String>()
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            click.perform(
                "left", null,
                hideAndAwait = { true },
                dispatch = { awaitCancellation() },
                restore = { restored += "left" },
            )
        }
        assertFalse(click.perform(
            "right", null,
            hideAndAwait = { error("Concurrent injection") },
            dispatch = { error("Concurrent injection") },
            restore = { restored += "right" },
        ))
        assertTrue(click.isHidden("left"))
        assertFalse(click.isHidden("right"))
        first.cancelAndJoin()
        assertEquals(listOf("left"), restored)
        assertTrue(click.perform(
            "right", longPressTimeoutMs = 800L,
            hideAndAwait = { true },
            dispatch = { duration -> duration == 900L },
            restore = { restored += "right" },
        ))
        assertEquals(listOf("left", "right"), restored)
    }

    @Test
    fun missingWindowConfirmationCannotDispatchOrLeaveTheTriggerHidden() = runBlocking {
        val click = TriggerClickThrough()
        var restored = false
        assertFalse(click.perform(
            "edge", null,
            hideAndAwait = { awaitCancellation() },
            dispatch = { error("Window still visible") },
            restore = { restored = true },
        ))
        assertTrue(restored)
        assertFalse(click.isHidden("edge"))
    }

    @Test
    fun aLostGestureCallbackRestoresWithoutReplayingTheClick() = runBlocking {
        val click = TriggerClickThrough()
        var attempts = 0
        var restores = 0
        assertFalse(click.perform(
            "edge", null,
            hideAndAwait = { true },
            dispatch = {
                attempts++
                awaitCancellation()
            },
            restore = { restores++ },
        ))
        assertEquals(1, attempts)
        assertEquals(1, restores)
        assertFalse(click.isHidden("edge"))
    }
}
