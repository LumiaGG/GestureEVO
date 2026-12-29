package io.github.lumiagg.gestureevo.settings.ui

import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.db.ContactModel
import io.github.lumiagg.gestureevo.search.config.SearchResult
import io.github.lumiagg.gestureevo.search.pinKey
import io.github.lumiagg.gestureevo.settings.ui.SearchBottomBarPinPicker.PinChoice
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchBottomBarSelectionTest {
    @Test fun candidateKeepsTheDisplayedNumberAndMatchesPinyinAndFormattedDigits() {
        val contact = ContactModel().apply {
            pinyinFK = "wangyi"
            initialsFK = "wy"
            phoneNumber = "+86 123-456"
        }
        val choice = PinChoice("contact:1:+86 123-456", contact, contact.phoneNumber)
        assertEquals("+86 123-456", choice.detail)
        assertTrue(choice.matches("WANG"))
        assertTrue(choice.matches("WY"))
        assertTrue(choice.matches("3-45"))
        assertTrue(choice.matches("3456"))
        assertFalse(choice.matches("3546"))
    }

    @Test fun appPackageRemainsSearchableWithoutPhoneMatching() {
        val app = APPModel().apply { pkgName = "example.app123" }
        val choice = PinChoice("app:0:example.app123", app, app.pkgName)
        assertTrue(choice.matches("APP123"))
        assertFalse(choice.matches("132"))
    }

    @Test fun movingOrRemovingPinsReusesResolvedItemsInTheSavedOrder() = runBlocking {
        val first = SearchResult.AppResult(APPModel().apply { pkgName = "first" })
        val second = SearchResult.AppResult(APPModel().apply { pkgName = "second" })
        val one = BottomBarPreviewPin(requireNotNull(first.pinKey()), first)
        val two = BottomBarPreviewPin(requireNotNull(second.pinKey()), second)
        val moved = resolvePreviewPins(listOf(two.key, one.key), listOf(one, two)) { error("No new pins") }
        assertEquals(listOf(two, one), moved)
        val remaining = resolvePreviewPins(listOf(one.key), moved) { error("No new pins") }
        assertEquals(listOf(one), remaining)
    }

    @Test fun aMissingPinSurvivesAndCanResolveAgainAfterPermissionIsGranted() = runBlocking {
        val contact = SearchResult.ContactResult(ContactModel().apply { contactId = 1L; phoneNumber = "123" })
        val key = requireNotNull(contact.pinKey())
        val missing = resolvePreviewPins(listOf(key), emptyList()) { emptyList() }
        assertEquals(listOf(BottomBarPreviewPin(key, null)), missing)
        val granted = resolvePreviewPins(listOf(key), missing) { listOf(contact) }
        assertEquals(listOf(BottomBarPreviewPin(key, contact)), granted)
    }
}
