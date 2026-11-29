package io.github.lumiagg.gestureevo.sideappindex

import android.os.Build
import androidx.datastore.preferences.core.Preferences
import io.github.lumiagg.gestureevo.utils.getPreferencesKey
import io.github.lumiagg.gestureevo.utils.readKey

internal data class SideAppIndexAppearance(
    val backgroundBlur: Boolean = false,
    val cardBlur: Boolean = false,
    val backgroundColor: Int? = null,
) {
    fun resolveBackgroundColor(themeColor: Int): Int = backgroundColor ?: themeColor

    companion object {
        const val BACKGROUND_BLUR = "key_side_app_index_background_blur"
        const val CARD_BLUR = "key_side_app_index_card_background_blur"
        const val BACKGROUND_COLOR = "key_side_app_index_background_color"

        fun from(
            preferences: Preferences,
            blurSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
        ): SideAppIndexAppearance =
            SideAppIndexAppearance(
                backgroundBlur = blurSupported && preferences.readKey(BACKGROUND_BLUR, false),
                cardBlur = blurSupported && preferences.readKey(CARD_BLUR, false),
                backgroundColor = preferences[getPreferencesKey<Int>(BACKGROUND_COLOR)],
            )
    }
}
