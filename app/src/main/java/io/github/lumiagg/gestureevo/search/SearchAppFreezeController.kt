package io.github.lumiagg.gestureevo.search

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.gesture.ui.RoundImageTextView
import io.github.lumiagg.gestureevo.search.config.SearchResult
import io.github.lumiagg.gestureevo.utils.ToastHelper
import io.github.lumiagg.gestureevo.utils.app.AShizuku
import io.github.lumiagg.gestureevo.utils.app.applicationInfoOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SearchAppFreezeController(
    private val activity: QuickSearchActivity,
    private val showFrozenApps: (Set<String>) -> Unit,
) {
    private var bottomBarPackages = emptySet<String>()
    private var resultPackages = emptySet<String>()
    private val stateRefresh = MutableStateFlow(0)
    private val pendingChanges = mutableSetOf<String>()

    fun start() {
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        val pkg = intent.data?.schemeSpecificPart ?: return
                        if (pkg in bottomBarPackages || pkg in resultPackages) refresh()
                    }
                }
                val filter = IntentFilter(Intent.ACTION_PACKAGE_CHANGED).apply {
                    addAction(Intent.ACTION_PACKAGE_ADDED)
                    addAction(Intent.ACTION_PACKAGE_REMOVED)
                    addDataScheme("package")
                }
                ContextCompat.registerReceiver(activity, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                try {
                    stateRefresh.collectLatest {
                        val packages = bottomBarPackages + resultPackages
                        val frozen = withContext(Dispatchers.IO) {
                            packages.filterTo(mutableSetOf()) {
                                ensureActive()
                                readEnabledState(it) == false
                            }
                        }
                        showFrozenApps(frozen)
                    }
                } finally {
                    activity.unregisterReceiver(receiver)
                }
            }
        }
    }

    fun trackBottomBar(sections: List<SearchBottomBarSection>) {
        val packages = sections.asSequence().flatMap { it.items.asSequence() }.appPackages()
        if (packages == bottomBarPackages) return
        bottomBarPackages = packages
        refresh()
    }

    fun trackResults(results: List<SearchResult>) {
        val packages = results.asSequence().appPackages()
        if (packages == resultPackages) return
        resultPackages = packages
        refresh()
    }

    suspend fun toggle(app: APPModel) {
        val pkg = app.pkgName
        if (pkg == activity.packageName || !pendingChanges.add(pkg)) return
        try {
            val context = activity.applicationContext
            val change = toggleSearchAppFreeze(
                readEnabled = { withContext(Dispatchers.IO) { readEnabledState(pkg) } },
                setEnabled = { enabled -> AShizuku.operate(pkg, enabled, context) },
            )
            val message = when (change) {
                SearchAppFreezeChange.FROZEN -> R.string.search_app_frozen_feedback
                SearchAppFreezeChange.UNFROZEN -> R.string.search_app_unfrozen_feedback
                SearchAppFreezeChange.FAILED -> R.string.search_app_freeze_update_failed
            }
            ToastHelper.showInUIThread(context, activity.getString(message, app.name))
        } finally {
            pendingChanges.remove(pkg)
            refresh()
        }
    }

    private fun refresh() {
        stateRefresh.value++
    }

    private fun readEnabledState(pkg: String): Boolean? =
        activity.packageManager.applicationInfoOrNull(pkg)
            ?.takeIf { it.flags and ApplicationInfo.FLAG_INSTALLED != 0 }
            ?.enabled

    private fun Sequence<SearchResult>.appPackages(): Set<String> =
        filterIsInstance<SearchResult.AppResult>().map { it.app.pkgName }.toSet()
}

internal enum class SearchAppFreezeChange { FROZEN, UNFROZEN, FAILED }

internal fun RoundImageTextView.setSearchAppIconFrozen(frozen: Boolean) {
    setFilterBrightness(if (frozen) 0.55f else 1f)
    // Adaptive icons may cache pixels when their layers do not invalidate after a filter change.
    imageFilterView.drawable?.invalidateSelf()
}

internal suspend fun toggleSearchAppFreeze(
    readEnabled: suspend () -> Boolean?,
    setEnabled: suspend (Boolean) -> Boolean,
): SearchAppFreezeChange {
    val enabled = readEnabled() ?: return SearchAppFreezeChange.FAILED
    if (!setEnabled(!enabled)) return SearchAppFreezeChange.FAILED
    return if (enabled) SearchAppFreezeChange.FROZEN else SearchAppFreezeChange.UNFROZEN
}
