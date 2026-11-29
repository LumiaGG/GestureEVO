package io.github.lumiagg.gestureevo.sideappindex

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import org.junit.Assert.assertEquals
import org.junit.Test

class SideAppIndexAppearanceTest {
    @Test
    fun existingSettingsUseDefaultBackdropAndStartWithBlurOff() {
        val appearance = SideAppIndexAppearance.from(emptyPreferences(), blurSupported = true)
        assertEquals(SideAppIndexAppearance(), appearance)
        assertEquals(-0x123456, appearance.resolveBackgroundColor(-0x123456))
    }

    @Test
    fun transparentBlackRemainsAnExplicitBackdropChoice() {
        val preferences = preferencesOf(intPreferencesKey(SideAppIndexAppearance.BACKGROUND_COLOR) to 0)
        assertEquals(0, SideAppIndexAppearance.from(preferences, true).resolveBackgroundColor(-0x123456))
    }

    @Test
    fun unsupportedBlurKeepsTheCustomBackgroundColor() {
        val preferences = preferencesOf(
            booleanPreferencesKey(SideAppIndexAppearance.BACKGROUND_BLUR) to true,
            booleanPreferencesKey(SideAppIndexAppearance.CARD_BLUR) to true,
            intPreferencesKey(SideAppIndexAppearance.BACKGROUND_COLOR) to -0x112234,
        )
        assertEquals(SideAppIndexAppearance(true, true, -0x112234), SideAppIndexAppearance.from(preferences, true))
        assertEquals(SideAppIndexAppearance(backgroundColor = -0x112234), SideAppIndexAppearance.from(preferences, false))
        assertEquals(-0x112234, SideAppIndexAppearance.from(preferences, false).resolveBackgroundColor(-0x123456))
    }
}
