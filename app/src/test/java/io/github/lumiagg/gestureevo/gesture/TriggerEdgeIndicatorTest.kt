package io.github.lumiagg.gestureevo.gesture

import io.github.lumiagg.gestureevo.gesture.config.FreeTriggerConfig
import io.github.lumiagg.gestureevo.gesture.ui.TriggerIndicatorEdges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggerEdgeIndicatorTest {
    @Test
    fun oldTriggerLoadsWithIndicatorDisabled() {
        val trigger = requireNotNull(FreeTriggerConfig.toModel("""{"tag":"legacy","width":25}"""))

        assertEquals("legacy", trigger.tag)
        assertEquals(25, trigger.width)
        assertFalse(trigger.showEdgeIndicator)
        assertEquals(3, trigger.resolvedEdgeIndicatorWidthDp())
        assertNull(trigger.edgeIndicatorColor)
    }

    @Test
    fun transparentBlackSurvivesGestureBackupRoundTrip() {
        val trigger = FreeTriggerConfig().apply {
            showEdgeIndicator = true
            edgeIndicatorWidthDp = 7
            edgeIndicatorColor = 0
        }

        val backup = FreeTriggerConfig.toJsonList(listOf(trigger))
        val restored = requireNotNull(FreeTriggerConfig.toModelList(backup)).single()

        assertTrue(restored.showEdgeIndicator)
        assertEquals(7, restored.resolvedEdgeIndicatorWidthDp())
        assertEquals(0, restored.edgeIndicatorColor)
    }

    @Test
    fun widthFromBackupIsClampedForDisplay() {
        val trigger = FreeTriggerConfig()

        trigger.edgeIndicatorWidthDp = -2
        assertEquals(1, trigger.resolvedEdgeIndicatorWidthDp())
        trigger.edgeIndicatorWidthDp = 80
        assertEquals(8, trigger.resolvedEdgeIndicatorWidthDp())
    }

    @Test
    fun onlyTouchingScreenEdgesAreMarked() {
        assertEquals(TriggerIndicatorEdges.LEFT, TriggerIndicatorEdges.fromBounds(0, 25, 400))
        assertEquals(TriggerIndicatorEdges.RIGHT, TriggerIndicatorEdges.fromBounds(375, 400, 400))
        assertEquals(TriggerIndicatorEdges.NONE, TriggerIndicatorEdges.fromBounds(1, 399, 400))
        assertEquals(TriggerIndicatorEdges.BOTH, TriggerIndicatorEdges.fromBounds(0, 400, 400))
        assertEquals(TriggerIndicatorEdges.NONE, TriggerIndicatorEdges.fromBounds(400, 400, 400))
    }
}
