package io.github.lumiagg.gestureevo.sideappindex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SideAppIndexTest {
    @Test
    fun reversingLetterOrderMovesTheNonLetterGroupToTheEnd() {
        assertEquals("#ABCDEFGHIJKLMNOPQRSTUVWXYZ", appIndexLetters(reverseLetters = false))
        assertEquals("ZYXWVUTSRQPONMLKJIHGFEDCBA#", appIndexLetters(reverseLetters = true))
    }

    @Test
    fun releaseOutsideDismissesOnlyAfterDragging() {
        val drag = SideAppIndexDrag(0, 20f, 100f, left = true, slop = 8)
        assertFalse(drag.dismissesOnRelease(20f, 103f, outsideCard = true))
        drag.move(20f, 140f, overIndex = false)
        assertFalse(drag.dismissesOnRelease(20f, 140f, outsideCard = false))
        assertTrue(drag.dismissesOnRelease(20f, 103f, outsideCard = true))
    }

    @Test
    fun groupEdgeRequiresAnAdditionalPullInTheSameDirection() {
        val pull = AppIndexEdgePull()
        assertFalse(pull.update(100f, 1, 42f))
        assertFalse(pull.update(139f, 1, 42f))
        assertTrue(pull.update(142f, 1, 42f))
        assertFalse(pull.update(145f, 1, 42f))
        assertFalse(pull.update(145f, -1, 42f))
        assertTrue(pull.update(103f, -1, 42f))
    }

    @Test
    fun groupsHanByPinyinAndLatinNamesByTheirFirstLetter() {
        assertEquals('W', appIndexLetter("微信", "weixin"))
        assertEquals('G', appIndexLetter(" gmail", "g"))
        assertEquals('#', appIndexLetter("123 应用", "yingyong"))
        assertEquals('#', appIndexLetter("🎵 Music", "music"))
        assertEquals('#', appIndexLetter("", ""))
    }

    @Test
    fun verticalMotionOnlySelectsTheIndexUntilTheFingerMovesInward() {
        val drag = SideAppIndexDrag(4, 32f, 100f, left = true, slop = 8)
        assertFalse(drag.move(35f, 103f, overIndex = false))
        assertTrue(drag.move(36f, 140f, overIndex = false))
        assertFalse(drag.selectingApps)
        assertFalse(drag.confirms(3, 3))

        assertTrue(drag.move(62f, 140f, overIndex = false))
        assertTrue(drag.selectingApps)
        assertTrue(drag.confirms(3, 3))
        assertFalse(drag.confirms(3, 4))
        assertFalse(drag.confirms(-1, -1))
    }

    @Test
    fun rightSideMirrorsInwardMotionAndReturningToTheIndexDisarmsLaunch() {
        val drag = SideAppIndexDrag(2, 340f, 100f, left = false, slop = 8)
        drag.move(350f, 100f, overIndex = false)
        assertFalse(drag.selectingApps)
        drag.move(318f, 100f, overIndex = false)
        assertTrue(drag.selectingApps)
        drag.move(342f, 100f, overIndex = true)
        assertFalse(drag.confirms(3, 3))
    }
}
