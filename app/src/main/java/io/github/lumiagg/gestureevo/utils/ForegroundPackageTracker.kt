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
    private var currentConfirmedByWindows = false
    private var pendingWindowConfirmation: String? = null

    @Synchronized
    fun onWindowStateChanged(trustedPackage: String?, requiresWindowConfirmation: Boolean = false) {
        // Activity events can arrive before the application window tree catches up.
        if (trustedPackage == null) {
            onWindowsChanged()
            return
        }
        if (trustedPackage == current.value && previousPackageAwaitingConfirmation != null) return
        if (requiresWindowConfirmation && currentConfirmedByWindows && trustedPackage != current.value) {
            if (pendingWindowConfirmation == trustedPackage) return
            // A launcher event can arrive while a different application still owns the window.
            previousPackageAwaitingConfirmation = null
            pendingWindowConfirmation = trustedPackage
            onResolution("window_state_event", "launcher_awaiting_confirmation", trustedPackage, current.value)
            refresh("window_state_event")
            scheduleConfirmation()
            return
        }
        pendingWindowConfirmation = null
        previousPackageAwaitingConfirmation = current.value?.takeIf { it != trustedPackage }
        if (trustedPackage != current.value) currentConfirmedByWindows = false
        publish(trustedPackage, "window_state_event")
        scheduleConfirmation()
    }

    @Synchronized
    fun onWindowsChanged() {
        // Window-list events often have neither packageName nor className.
        refresh("window_list_event")
        if (previousPackageAwaitingConfirmation == null && pendingWindowConfirmation == null) scheduleConfirmation()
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
            if (resolved != current.value) pendingWindowConfirmation = null
            currentConfirmedByWindows = true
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
        pendingWindowConfirmation = null
        currentConfirmedByWindows = false
        current.value = null
    }

    private fun scheduleConfirmation() {
        confirmationJob?.cancel()
        confirmationJob = scope.launch {
            delay(confirmationDelayMs)
            synchronized(this@ForegroundPackageTracker) {
                ensureActive()
                previousPackageAwaitingConfirmation = null
                pendingWindowConfirmation = null
                refresh("confirmation")
            }
        }
    }
}
