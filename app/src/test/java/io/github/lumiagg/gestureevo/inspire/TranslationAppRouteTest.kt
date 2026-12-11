package io.github.lumiagg.gestureevo.inspire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationAppRouteTest {
    @Test
    fun panelEditorIsBoundToTheSameXiaomiWindow() {
        assertTrue(isXiaomiPanelEditor(XIAOMI_TRANSLATION_PACKAGE, XIAOMI_PANEL_EDITOR_ID, 42, 42))
        assertFalse(isXiaomiPanelEditor("example.other", XIAOMI_PANEL_EDITOR_ID, 42, 42))
        assertFalse(isXiaomiPanelEditor(XIAOMI_TRANSLATION_PACKAGE, "example:id/search", 42, 42))
        assertFalse(isXiaomiPanelEditor(XIAOMI_TRANSLATION_PACKAGE, XIAOMI_PANEL_EDITOR_ID, 42, 43))
    }

    @Test
    fun panelOnlySubmitsFocusedUntruncatedTextWhenTheEditorOffersEnter() {
        assertTrue(canSubmitXiaomiPanelTranslation("test", "test", focused = true, offersEnter = true))
        assertFalse(canSubmitXiaomiPanelTranslation("test", "tes", focused = true, offersEnter = true))
        assertFalse(canSubmitXiaomiPanelTranslation("test", "test", focused = false, offersEnter = true))
        assertFalse(canSubmitXiaomiPanelTranslation("test", "test", focused = true, offersEnter = false))
    }

    @Test
    fun xiaomiUsesThePanelWhenStandardTextProcessingIsUnavailable() {
        assertEquals(
            TranslationAppRoute.XIAOMI_PANEL,
            selectTranslationAppRoute(XIAOMI_TRANSLATION_PACKAGE, processText = false, xiaomiPanel = true),
        )
        assertNull(
            selectTranslationAppRoute(XIAOMI_TRANSLATION_PACKAGE, processText = false, xiaomiPanel = false),
        )
        assertNull(selectTranslationAppRoute("example.other", processText = false, xiaomiPanel = true))
    }

    @Test
    fun xiaomiPanelTakesPriorityAndOtherAppsUseStandardTextProcessing() {
        assertEquals(
            TranslationAppRoute.XIAOMI_PANEL,
            selectTranslationAppRoute(XIAOMI_TRANSLATION_PACKAGE, processText = true, xiaomiPanel = true),
        )
        assertEquals(
            TranslationAppRoute.PROCESS_TEXT,
            selectTranslationAppRoute("example.other", processText = true, xiaomiPanel = false),
        )
    }
}
