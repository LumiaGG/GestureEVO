package io.github.lumiagg.gestureevo.utils

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Tracks window changes even when an accessibility event has no usable package or class. */
internal class ForegroundPackageTracker(
    private val scope: CoroutineScope,
    private val resolvePackage: () -> String?,
    private val confirmationDelayMs: Long = 500L,
    private val onResolution: (source: String, reason: String, current: String?, previous: String?) -> Unit =
        { _, _, _, _ -> },
) {
    private val current = MutableStateFlow<String?>(null)
    val currentPackage: StateFlow<String?> = current.asStateFlow()
    private var confirmationJob: Job? = null
    private var previousPackageAwaitingConfirmation: String? = null

    @Synchronized
    fun onWindowStateChanged(trustedPackage: String?) {
        // Activity events can arrive before the application window tree catches up.
        if (trustedPackage == null) {
            onWindowsChanged()
            return
        }
        if (trustedPackage == current.value && previousPackageAwaitingConfirmation != null) return
        previousPackageAwaitingConfirmation = current.value?.takeIf { it != trustedPackage }
        publish(trustedPackage, "window_state_event")
        scheduleConfirmation()
    }

    @Synchronized
    fun onWindowsChanged() {
        // Window-list events often have neither packageName nor className.
        refresh("window_list_event")
        if (previousPackageAwaitingConfirmation == null) scheduleConfirmation()
    }

    @Synchronized
    fun refresh(): String? = refresh("explicit_refresh")

    private fun refresh(source: String): String? {
        val resolved = resolvePackage()
        if (resolved == null) {
            if (source == "confirmation") onResolution(source, "window_unresolved", current.value, null)
        } else if (resolved == previousPackageAwaitingConfirmation) {
            onResolution(source, "stale_window_ignored", current.value, resolved)
        } else {
            previousPackageAwaitingConfirmation = null
            publish(resolved, source)
        }
        return current.value
    }

    private fun publish(packageName: String, source: String) {
        val previous = current.value
        if (packageName == previous) return
        current.value = packageName
        onResolution(source, "package_changed", packageName, previous)
    }

    @Synchronized
    fun clear() {
        confirmationJob?.cancel()
        confirmationJob = null
        previousPackageAwaitingConfirmation = null
        current.value = null
    }

    private fun scheduleConfirmation() {
        confirmationJob?.cancel()
        confirmationJob = scope.launch {
            delay(confirmationDelayMs)
            synchronized(this@ForegroundPackageTracker) {
                ensureActive()
                previousPackageAwaitingConfirmation = null
                refresh("confirmation")
            }
        }
    }
}
