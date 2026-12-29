package io.github.lumiagg.gestureevo.gesture.adjustment

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SlideAdjustmentTest {
    @Test
    fun smallMovementsAccumulateAndReversalDoesNotPayBackOvershoot() = runBlocking {
        val drag = SlideAdjustment(startY = 300f, travelPx = 200f)
        val writes = mutableListOf<Int>()
        val feedback = mutableListOf<Int>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            drag.run(
                read = { AdjustmentLevel(7, 2, 12) },
                write = { value -> value.also { writes.add(it) } },
                display = feedback::add,
            )
        }
        for (y in listOf(297f, 294f, 291f, 287f, 50f, 70f, 360f, 340f)) {
            drag.move(y)
            yield()
        }
        drag.finish()
        job.join()
        assertEquals(listOf(8, 12, 11, 2, 3), writes)
        assertEquals(listOf(50, 60, 100, 90, 0, 10), feedback)
    }

    @Test
    fun releaseWhileReadingCompletesOnlyTheFinalLevelWithoutLateFeedback() = runBlocking {
        val drag = SlideAdjustment(300f, 200f)
        val initial = CompletableDeferred<AdjustmentLevel>()
        val writes = mutableListOf<Int>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            drag.run(
                read = { initial.await() },
                write = { value -> value.also { writes.add(it) } },
                display = { error("Feedback shown after release") },
            )
        }
        drag.move(0f)
        drag.move(20f)
        drag.finish()
        initial.complete(AdjustmentLevel(4, 0, 10))
        job.join()
        assertEquals(listOf(9), writes)
    }

    @Test
    fun cancellationDropsQueuedMovementAndDiscardsLateResults() = runBlocking {
        val drag = SlideAdjustment(300f, 200f)
        val writes = mutableListOf<Int>()
        val feedback = mutableListOf<Int>()
        val started = CompletableDeferred<Unit>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            drag.run(
                read = { AdjustmentLevel(5, 0, 10) },
                write = {
                    writes += it
                    started.complete(Unit)
                    awaitCancellation()
                },
                display = feedback::add,
            )
        }
        drag.move(260f)
        started.await()
        drag.move(220f)
        job.cancelAndJoin()
        assertEquals(listOf(7), writes)
        assertEquals(listOf(50), feedback)
    }

    @Test
    fun movementDuringAWriteReversesFromTheLevelAcceptedByTheDevice() = runBlocking {
        val drag = SlideAdjustment(300f, 200f)
        val writes = mutableListOf<Int>()
        val feedback = mutableListOf<Int>()
        val firstWrite = CompletableDeferred<Int>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            drag.run(
                read = { AdjustmentLevel(5, 0, 10) },
                write = {
                    writes += it
                    if (writes.size == 1) firstWrite.await() else it
                },
                display = feedback::add,
            )
        }
        drag.move(200f)
        yield()
        drag.move(210f)
        drag.move(220f)
        firstWrite.complete(7)
        yield()
        drag.finish()
        job.join()
        assertEquals(listOf(10, 6), writes)
        assertEquals(listOf(50, 70, 60), feedback)
    }

    @Test
    fun noMovementDoesNotWriteOrFlashFeedbackAfterRelease() = runBlocking {
        val drag = SlideAdjustment(300f, 200f)
        drag.finish()
        drag.run(
            read = { AdjustmentLevel(5, 0, 10) },
            write = { error("Unexpected write") },
            display = { error("Unexpected feedback") },
        )
    }

    @Test
    fun extendedBrightnessNeedsBothARealReadingAndAMatchingSystemLimit() {
        val range = BrightnessRange()
        assertEquals(255, range.maximumFor(100) { 2047 })
        assertNull(range.maximumFor(700) { 255 })
        assertNull(range.maximumFor(2100) { 2047 })
        assertEquals(2047, range.maximumFor(700) { 2047 })
        assertEquals(2047, range.maximumFor(50) { error("Already confirmed") })
        assertNull(range.maximumFor(-1) { 255 })
    }
}
