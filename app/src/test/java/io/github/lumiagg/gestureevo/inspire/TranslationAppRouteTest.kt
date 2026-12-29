package io.github.lumiagg.gestureevo.inspire

import android.view.accessibility.AccessibilityWindowInfo
import io.github.lumiagg.gestureevo.db.APPModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationAppRouteTest {
    @Test
    fun replacingAnUnresolvedTranslationOnlyLaunchesTheNewRequest() = runBlocking {
        val requests = TranslationRequests()
        val firstRoute = CompletableDeferred<String>()
        val launches = mutableListOf<String>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            requests.runLatest { launches += firstRoute.await() }
        }
        requests.runLatest { launches += "new" }
        firstRoute.complete("old")
        first.join()
        assertTrue(first.isCancelled)
        assertEquals(listOf("new"), launches)
    }

    @Test
    fun xiaomiIsFirstInItsOwnGroupWithoutReplacingOtherProfiles() {
        val system = APPModel.FLAG_SYSTEM
        val user = APPModel.FLAG_USER
        val panel = APPModel().apply {
            pkgName = XIAOMI_TRANSLATION_PACKAGE
            setState(system, true)
        }
        val listed = APPModel().apply { pkgName = XIAOMI_TRANSLATION_PACKAGE }
        val work = APPModel().apply {
            pkgName = XIAOMI_TRANSLATION_PACKAGE
            userId = 10
        }
        val other = APPModel().apply { pkgName = "other" }
        val apps = listOf(other, listed, work, panel)
        assertEquals(listOf(listed, other, work), prioritizeXiaomiTranslation(apps, panel, system))
        assertEquals(listOf(other, work), prioritizeXiaomiTranslation(apps, panel, user))
        assertEquals(listOf(panel, other), prioritizeXiaomiTranslation(listOf(other), panel, system))
    }

    @Test
    fun floatingPanelsRemainEligibleButInactiveAppsAndKeyboardsAreExcluded() {
        assertTrue(eligibleTranslationWindow(AccessibilityWindowInfo.TYPE_SYSTEM, active = false, focused = false))
        assertTrue(eligibleTranslationWindow(AccessibilityWindowInfo.TYPE_APPLICATION, active = true, focused = false))
        assertFalse(eligibleTranslationWindow(AccessibilityWindowInfo.TYPE_APPLICATION, active = false, focused = false))
        assertFalse(eligibleTranslationWindow(AccessibilityWindowInfo.TYPE_INPUT_METHOD, active = true, focused = true))
    }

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
