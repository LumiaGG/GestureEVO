package io.github.lumiagg.gestureevo.sideappindex

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import org.junit.Assert.assertEquals
import org.junit.Test

class SideAppIndexAppearanceTest {
    @Test
    fun blurDefaultsToOff() {
        val appearance = SideAppIndexAppearance.from(emptyPreferences(), blurSupported = true)
        assertEquals(SideAppIndexAppearance(), appearance)
    }

    @Test
    fun blurSettingsApplyOnlyWhenSupported() {
        val preferences = preferencesOf(
            booleanPreferencesKey(SideAppIndexAppearance.BACKGROUND_BLUR) to true,
            booleanPreferencesKey(SideAppIndexAppearance.CARD_BLUR) to true,
        )
        assertEquals(SideAppIndexAppearance(backgroundBlur = true, cardBlur = true), SideAppIndexAppearance.from(preferences, true))
        assertEquals(SideAppIndexAppearance(), SideAppIndexAppearance.from(preferences, false))
    }
}
