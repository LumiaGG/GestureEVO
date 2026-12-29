package io.github.lumiagg.gestureevo.settings.ui

import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.gesture.config.GestureActionType
import io.github.lumiagg.gestureevo.gesture.config.supportsSlideAdjustment
import io.github.lumiagg.gestureevo.gesture.ui.GesturePhase
import io.github.lumiagg.gestureevo.gesture.ui.GestureType
import io.github.lumiagg.gestureevo.gesture.ui.GestureTypeEvent
import io.github.lumiagg.gestureevo.settings.canBindSlideAdjustment
import org.junit.Assert.*
import org.junit.Test

class ActionCatalogTest {
    @Test fun featuredCategoriesComeBeforeSystemNavigation() {
        val categories = actionCategories(36).map { it.first }
        assertEquals(R.string.quick_setup_category_tools, categories[0])
        assertEquals(R.string.quick_setup_category_apps, categories[1])
        assertEquals(R.string.quick_setup_category_system, categories.last())
    }

    @Test fun unifiedCatalogIncludesEveryExistingActionType() {
        val choices = actionCategories(36, allowSlideAdjustment = true).flatMap { it.second }
        assertEquals(GestureActionType.entries.toSet(), choices.map { it.type }.toSet())
        assertEquals(choices.size, choices.distinctBy { it.type to it.parameters }.size)
    }

    @Test fun externalActionsExcludeUnsupportedChoicesBeforeSearching() {
        val choices = actionCategories(36, externalAction = true)
            .flatMap { it.second }
        val excluded = setOf(
            GestureActionType.SHOW_ACTION_VIEW, GestureActionType.NONE, GestureActionType.CLICK_THROUGH,
            GestureActionType.VOLUME_SLIDE, GestureActionType.BRIGHTNESS_SLIDE, GestureActionType.COLOR_PICKER
        )
        assertEquals(GestureActionType.entries.toSet() - excluded, choices.map { it.type }.toSet())
    }

    @Test fun onlyContinuousTouchPhasesCanStartAdjustment() {
        val swipes = setOf(
            GestureType.SWIPE_LEFT, GestureType.SWIPE_RIGHT, GestureType.SWIPE_UP, GestureType.SWIPE_DOWN,
            GestureType.SWIPE_OBLIQUE_UP, GestureType.SWIPE_OBLIQUE_DOWN
        )
        for (type in GestureType.entries) {
            val expected = when (type) {
                in swipes -> setOf(GesturePhase.TD, GesturePhase.SP)
                GestureType.LONG_PRESS -> setOf(GesturePhase.TD)
                else -> emptySet()
            }
            assertEquals(type.name, expected, GesturePhase.entries.filter {
                GestureTypeEvent(type, it).supportsSlideAdjustment()
            }.toSet())
        }
    }

    @Test fun pauseBindingsRequireAnUnusedTriggerAndEveryBatchTargetMustQualify() {
        val press = GestureTypeEvent(GestureType.LONG_PRESS, GesturePhase.TD)
        val swipe = GestureTypeEvent(GestureType.SWIPE_LEFT, GesturePhase.TD)
        val pause = swipe.copy(phase = GesturePhase.SP)
        assertTrue(canBindSlideAdjustment(listOf(press, swipe)) { GestureActionType.SEARCH })
        assertTrue(canBindSlideAdjustment(listOf(pause)) { GestureActionType.NONE })
        assertFalse(canBindSlideAdjustment(listOf(pause)) { GestureActionType.SHOW_ACTION_VIEW })
        assertFalse(canBindSlideAdjustment(listOf(pause)) { null })
        assertFalse(canBindSlideAdjustment(listOf(swipe, pause)) { GestureActionType.NONE })
        assertFalse(canBindSlideAdjustment(listOf(swipe, swipe.copy(phase = GesturePhase.RD))) { GestureActionType.NONE })
    }

    @Test fun wheelAndQuickSearchExcludeAdjustmentsAndThePickerRequiresAndroidEleven() {
        val wheel = actionCategories(30).flatMap { it.second }.map { it.type }
        assertFalse(wheel.any { it.isSlideAdjustment() })
        assertTrue(GestureActionType.COLOR_PICKER in wheel)
        assertFalse(actionCategories(29).flatMap { it.second }.any { it.type == GestureActionType.COLOR_PICKER })
        for (type in listOf(GestureActionType.VOLUME_SLIDE, GestureActionType.BRIGHTNESS_SLIDE)) {
            assertFalse(type.isQuickSearchWhitelisted())
            assertFalse(type.canBindTool(36, externalAction = true, allowSlideAdjustment = true))
            assertTrue(type.canBindTool(24, externalAction = false, allowSlideAdjustment = true))
        }
    }

    @Test fun navigationPreservesAndroidActionIdsAndVersionRequirements() {
        val modern = actionCategories(36).flatMap { it.second }.filter { it.type == GestureActionType.ACC_ACTION }
        assertEquals("8", modern.single { it.title == R.string.acc_action_select_lock_screen }.parameters?.get("accAction"))
        assertEquals("6", modern.single { it.title == R.string.acc_action_select_power_dialog }.parameters?.get("accAction"))
        val legacy = actionCategories(24).flatMap { it.second }
        assertFalse(legacy.any { it.title == R.string.acc_action_select_lock_screen || it.title == R.string.acc_action_select_screenshot })
        assertTrue(legacy.any { it.title == R.string.acc_action_select_home })
    }

    @Test fun parameterizedChoicesRequireConfirmationBeforeCommitting() {
        val choices = actionCategories(36).flatMap { it.second }
        for (type in listOf(GestureActionType.OPEN_APP, GestureActionType.OPEN_ACTIVITY,
            GestureActionType.OTHER_SHORTCUT, GestureActionType.OPEN_SHELL, GestureActionType.TEMP_DND,
            GestureActionType.PAUSE_GESTURE, GestureActionType.OTHER_LINK)) {
            assertNull(choices.single { it.type == type }.parameters)
        }
        assertNotNull(choices.single { it.type == GestureActionType.SEARCH }.parameters)
    }
}
