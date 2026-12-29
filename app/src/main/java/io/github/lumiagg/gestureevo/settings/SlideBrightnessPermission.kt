package io.github.lumiagg.gestureevo.settings

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.utils.ToastHelper

internal fun Activity.configureSlideBrightness(onSelected: () -> Unit) {
    val needsPermission = !Settings.System.canWrite(this)
    if (!needsPermission && Settings.System.getInt(
            contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        ) == Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
    ) {
        onSelected()
        return
    }

    val title = if (needsPermission) R.string.slide_brightness_permission_title else R.string.slide_brightness_manual_title
    val message = if (needsPermission) R.string.slide_brightness_permission_message else R.string.slide_brightness_manual_message
    MaterialAlertDialogBuilder(this)
        .setTitle(title)
        .setMessage(message)
        .setPositiveButton(R.string.slide_brightness_settings) { _, _ ->
            onSelected()
            val intent = if (needsPermission) {
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.fromParts("package", packageName, null))
            } else Intent(Settings.ACTION_DISPLAY_SETTINGS)
            try {
                startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                ToastHelper.showInUIThread(applicationContext, R.string.slide_brightness_no_settings)
            } catch (_: SecurityException) {
                ToastHelper.showInUIThread(applicationContext, R.string.slide_brightness_no_settings)
            }
        }
        .setNegativeButton(R.string.slide_brightness_select_only) { _, _ -> onSelected() }
        .setNeutralButton(android.R.string.cancel, null)
        .show()
}
