package io.github.lumiagg.gestureevo.utils.shortcuts

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo

internal fun queryLegacyShortcutProviders(context: Context, packageName: String? = null): List<ResolveInfo> {
    val intent = Intent(Intent.ACTION_CREATE_SHORTCUT).setPackage(packageName)
    // Some creators advertise the action without CATEGORY_DEFAULT and need an explicit launch.
    return context.packageManager.queryIntentActivities(intent, 0).filter { provider ->
        val activity = provider.activityInfo
        val permission = activity?.permission
        activity?.exported == true &&
            (permission.isNullOrEmpty() || context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED)
    }
}

internal fun ResolveInfo.shortcutCreationIntent(): Intent =
    Intent(Intent.ACTION_CREATE_SHORTCUT).setClassName(activityInfo.packageName, activityInfo.name)
