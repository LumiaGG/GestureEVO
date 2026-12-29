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
    private val state = SearchAppFreezeState()

    fun start() {
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        val pkg = intent.data?.schemeSpecificPart ?: return
                        state.invalidate(pkg)
                    }
                }
                val filter = IntentFilter(Intent.ACTION_PACKAGE_CHANGED).apply {
                    addAction(Intent.ACTION_PACKAGE_ADDED)
                    addAction(Intent.ACTION_PACKAGE_REMOVED)
                    addDataScheme("package")
                }
                ContextCompat.registerReceiver(activity, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                try {
                    state.observe(::readEnabledState, showFrozenApps)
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
        state.track(bottomBarPackages + resultPackages)
    }

    fun trackResults(results: List<SearchResult>) {
        val packages = results.asSequence().appPackages()
        if (packages == resultPackages) return
        resultPackages = packages
        state.track(bottomBarPackages + resultPackages)
    }

    fun isChanging(pkg: String): Boolean = state.isChanging(pkg)

    suspend fun toggle(app: APPModel) {
        val pkg = app.pkgName
        if (pkg == activity.packageName || !state.beginChange(pkg)) return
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
            state.finishChange(pkg)
        }
    }

    private fun readEnabledState(pkg: String): Boolean? =
        activity.packageManager.applicationInfoOrNull(pkg)
            ?.takeIf { it.flags and ApplicationInfo.FLAG_INSTALLED != 0 }
            ?.enabled

    private fun Sequence<SearchResult>.appPackages(): Set<String> =
        filterIsInstance<SearchResult.AppResult>().map { it.app.pkgName }.toSet()
}

/** The bottom bar and result list share a package snapshot for one visible search session. */
internal class SearchAppFreezeState {
    private var tracked = emptySet<String>()
    private val dirty = mutableSetOf<String>()
    private val frozen = mutableSetOf<String>()
    private val changing = mutableSetOf<String>()
    private val revision = MutableStateFlow(0L)

    fun track(packages: Set<String>) {
        if (tracked == packages) return
        dirty.retainAll(packages)
        frozen.retainAll(packages)
        dirty.addAll(packages - tracked)
        tracked = packages
        revision.value++
    }

    fun invalidate(pkg: String) {
        if (pkg !in tracked || isChanging(pkg)) return
        dirty.add(pkg)
        revision.value++
    }

    fun isChanging(pkg: String): Boolean = pkg in changing

    fun beginChange(pkg: String): Boolean = changing.add(pkg)

    fun finishChange(pkg: String) {
        changing.remove(pkg)
        invalidate(pkg)
    }

    suspend fun observe(readEnabled: (String) -> Boolean?, display: (Set<String>) -> Unit) {
        // Package broadcasts are only observed while the Activity is started.
        dirty.addAll(tracked)
        revision.collectLatest { requested ->
            val packages = dirty - changing
            if (packages.isNotEmpty()) {
                val disabled = withContext(Dispatchers.IO) {
                    packages.filterTo(mutableSetOf()) {
                        ensureActive()
                        readEnabled(it) == false
                    }
                }
                if (revision.value != requested) return@collectLatest
                dirty.removeAll(packages)
                frozen.removeAll(packages)
                frozen.addAll(disabled)
            }
            display(frozen.toSet())
        }
    }
}

internal enum class SearchAppFreezeChange { FROZEN, UNFROZEN, FAILED }

internal fun RoundImageTextView.setSearchAppIconFrozen(frozen: Boolean) {
    val target = if (frozen) 0.55f else 1f
    if (imageFilterView.brightness == target) return
    setFilterBrightness(target)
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
