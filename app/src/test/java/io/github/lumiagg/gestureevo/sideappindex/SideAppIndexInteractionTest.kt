package io.github.lumiagg.gestureevo.sideappindex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SideAppIndexInteractionTest {
    @Test
    fun changingRowsRequiresAnotherHoldAndFreeformIsConsumedOnRelease() {
        val hold = AppSelectionHold<Any>()
        val first = Any()
        val second = Any()
        hold.select(first)
        assertTrue(hold.confirm(first))
        assertFalse(hold.confirm(first))

        hold.select(second)
        assertFalse(hold.confirm(first))
        assertFalse(hold.release(second))

        hold.select(second)
        assertTrue(hold.confirm(second))
        assertTrue(hold.release(second))
        assertFalse(hold.release(second))
    }

    @Test
    fun clearingAConfirmedHoldPreventsFreeformLaunch() {
        val hold = AppSelectionHold<Any>()
        val app = Any()
        hold.select(app)
        hold.confirm(app)
        hold.select(null)
        assertFalse(hold.confirm(app))
        assertFalse(hold.release(app))
    }

    @Test
    fun anotherPointerDisarmsFreeformUntilANewTouchStream() {
        val hold = AppSelectionHold<Any>()
        val app = Any()
        hold.select(app)
        hold.confirm(app)

        hold.block()
        assertFalse(hold.select(app))
        assertFalse(hold.release(app))

        hold.restart()
        assertTrue(hold.select(app))
        assertTrue(hold.confirm(app))
        assertTrue(hold.release(app))
    }

    @Test
    fun forcedCloseInvalidatesPendingLaunchAndStaleAnimationCannotConsumeNewLaunch() {
        val exit = SideAppIndexExit<Any>()
        val first = Any()
        val second = Any()
        var launches = 0
        exit.begin(first) { launches++ }
        assertSame(first, exit.cancel())

        exit.begin(second) { launches++ }
        assertNull(exit.complete(first))
        exit.complete(second)?.invoke()
        assertNull(exit.complete(second))
        assertEquals(1, launches)
    }
}
