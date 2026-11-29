package io.github.lumiagg.gestureevo.settings

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.utils.DynamicColorUtils

internal enum class AppNightMode(
    val key: String,
    @StringRes val label: Int,
    private val compatMode: Int,
    private val platformMode: Int,
) {
    SYSTEM("system", R.string.appearance_settings_dark_theme_system,
        AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, UiModeManager.MODE_NIGHT_AUTO),
    ON("on", R.string.appearance_settings_dark_theme_on,
        AppCompatDelegate.MODE_NIGHT_YES, UiModeManager.MODE_NIGHT_YES),
    OFF("off", R.string.appearance_settings_dark_theme_off,
        AppCompatDelegate.MODE_NIGHT_NO, UiModeManager.MODE_NIGHT_NO);

    fun apply(context: Context) {
        AppCompatDelegate.setDefaultNightMode(compatMode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // AUTO clears the package override so Android supplies the system configuration.
            context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(platformMode)
        }
        DynamicColorUtils.notifySystemThemeChanged(context)
    }

    companion object {
        const val KEY = "key_app_night_mode"

        fun fromKey(key: String): AppNightMode = entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}
