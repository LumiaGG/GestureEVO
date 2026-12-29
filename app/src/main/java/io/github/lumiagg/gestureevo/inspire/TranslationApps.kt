package io.github.lumiagg.gestureevo.inspire

import android.content.Context
import android.content.Intent
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.annotation.MainThread
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.utils.app.appDisplayName
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job

internal const val XIAOMI_TRANSLATION_PACKAGE = "com.xiaomi.aiasst.vision"
internal const val XIAOMI_TRANSLATION_ACTIVITY =
    "com.xiaomi.aiasst.vision.intent.IntentAiTranslateServiceActivity"
internal const val XIAOMI_TRANSLATION_ACTION = "miui.intent.action.IntentAiTranslateServiceActivity"

internal enum class TranslationAppRoute { PROCESS_TEXT, XIAOMI_PANEL }

internal class TranslationRequests {
    private var resolving: Job? = null

    @MainThread
    suspend fun runLatest(launchTranslation: suspend () -> Unit) = coroutineScope {
        resolving?.cancel()
        val request = coroutineContext.job
        resolving = request
        try {
            launchTranslation()
        } finally {
            if (resolving === request) resolving = null
        }
    }
}

internal fun prioritizeXiaomiTranslation(apps: List<APPModel>, panel: APPModel, group: Int): List<APPModel> {
    fun matches(app: APPModel) = app.pkgName == panel.pkgName && app.userId == panel.userId
    return buildList {
        if (panel.getState(group)) add(apps.firstOrNull(::matches) ?: panel)
        apps.filterNotTo(this, ::matches)
    }
}

internal fun selectTranslationAppRoute(
    packageName: String,
    processText: Boolean,
    xiaomiPanel: Boolean,
): TranslationAppRoute? = when {
    packageName == XIAOMI_TRANSLATION_PACKAGE && xiaomiPanel -> TranslationAppRoute.XIAOMI_PANEL
    processText -> TranslationAppRoute.PROCESS_TEXT
    else -> null
}

internal object TranslationApps {
    fun xiaomiApp(context: Context): APPModel? {
        val launcher = xiaomiLauncher(context) ?: return null
        val appInfo = launcher.applicationInfo
        val label = appDisplayName(context, appInfo) ?: XIAOMI_TRANSLATION_PACKAGE
        val system = appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0
        return APPModel(label, XIAOMI_TRANSLATION_PACKAGE).apply {
            setState(APPModel.FLAG_SYSTEM, system)
            setState(APPModel.FLAG_USER, !system)
        }
    }

    fun route(context: Context, packageName: String): TranslationAppRoute? {
        val xiaomiPanel = packageName == XIAOMI_TRANSLATION_PACKAGE && xiaomiLauncher(context) != null
        val processText = !xiaomiPanel && context.packageManager
            .queryIntentActivities(processTextIntent(packageName), PackageManager.MATCH_DEFAULT_ONLY)
            .any { it.activityInfo?.let { info -> context.canLaunch(info) } == true }
        return selectTranslationAppRoute(packageName, processText, xiaomiPanel)
    }

    fun createIntent(route: TranslationAppRoute, packageName: String, text: String): Intent = when (route) {
        TranslationAppRoute.PROCESS_TEXT -> processTextIntent(packageName)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(Intent.EXTRA_PROCESS_TEXT, text)
        TranslationAppRoute.XIAOMI_PANEL -> xiaomiPanelIntent()
    }

    private fun processTextIntent(packageName: String): Intent =
        Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain").setPackage(packageName)

    private fun xiaomiPanelIntent(): Intent =
        Intent(XIAOMI_TRANSLATION_ACTION)
            .setComponent(ComponentName(XIAOMI_TRANSLATION_PACKAGE, XIAOMI_TRANSLATION_ACTIVITY))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun xiaomiLauncher(context: Context): ActivityInfo? =
        context.packageManager.resolveActivity(xiaomiPanelIntent(), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.takeIf {
                it.packageName == XIAOMI_TRANSLATION_PACKAGE && it.name == XIAOMI_TRANSLATION_ACTIVITY &&
                    context.canLaunch(it)
            }

    private fun Context.canLaunch(activity: ActivityInfo): Boolean =
        activity.exported && (activity.permission.isNullOrEmpty() ||
            checkSelfPermission(activity.permission) == PackageManager.PERMISSION_GRANTED)
}
