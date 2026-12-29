package io.github.lumiagg.gestureevo.inspire

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.diagnostics.AppLogger
import io.github.lumiagg.gestureevo.diagnostics.LogLevel
import io.github.lumiagg.gestureevo.diagnostics.LogModule
import io.github.lumiagg.gestureevo.gesture.GestureService
import io.github.lumiagg.gestureevo.utils.AccessibilityBlacklist
import io.github.lumiagg.gestureevo.utils.ClipboardUtils
import io.github.lumiagg.gestureevo.utils.ToastHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val MENU_INPUT_ID = "$XIAOMI_TRANSLATION_PACKAGE:id/word_query_hint_view"
private const val MENU_MIC_ID = "$XIAOMI_TRANSLATION_PACKAGE:id/menu_mic"
private const val PANEL_BODY_ID = "$XIAOMI_TRANSLATION_PACKAGE:id/outer_constraint_layout"
internal const val XIAOMI_PANEL_EDITOR_ID = "$XIAOMI_TRANSLATION_PACKAGE:id/editText_view"
private const val PANEL_TIMEOUT_MS = 7_000L
private const val WINDOW_CHECK_MS = 300L
private const val EDITOR_CHECK_MS = 80L

internal fun eligibleTranslationWindow(type: Int, active: Boolean, focused: Boolean): Boolean =
    type == AccessibilityWindowInfo.TYPE_SYSTEM ||
        (type == AccessibilityWindowInfo.TYPE_APPLICATION && (active || focused))

internal fun isXiaomiPanelEditor(
    packageName: CharSequence?,
    viewId: String?,
    windowId: Int,
    expectedWindowId: Int,
): Boolean = packageName?.toString() == XIAOMI_TRANSLATION_PACKAGE && viewId == XIAOMI_PANEL_EDITOR_ID &&
    windowId >= 0 && windowId == expectedWindowId

internal fun canSubmitXiaomiPanelTranslation(
    original: String,
    entered: CharSequence?,
    focused: Boolean,
    offersEnter: Boolean,
): Boolean = focused && offersEnter && original.isNotBlank() && entered?.toString() == original

@MainThread
internal fun offerXiaomiTranslationPaste(context: Context, text: String) {
    val copied = try {
        ClipboardUtils.copyText(context, text, sensitive = true)
    } catch (e: CancellationException) {
        throw e
    } catch (_: RuntimeException) {
        false
    }
    ToastHelper.showInUIThread(
        context,
        if (copied) R.string.inspire_translation_paste_text else R.string.inspire_translation_copy_failed,
    )
}

internal class XiaomiTranslationAutomation(private val service: GestureService) {
    private var job: Job? = null
    private var wake: Channel<Unit>? = null

    @MainThread
    fun onWindowEvent(event: AccessibilityEvent) {
        val updates = wake ?: return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                event.packageName?.toString() == XIAOMI_TRANSLATION_PACKAGE)
        ) updates.trySend(Unit)
    }

    @MainThread
    fun translate(text: String): Boolean {
        cancel()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || text.isBlank() ||
            AccessibilityBlacklist.isBlocked(XIAOMI_TRANSLATION_PACKAGE)
        ) return false

        val updates = Channel<Unit>(Channel.CONFLATED)
        wake = updates
        job = service.launch(Dispatchers.Main) {
            try {
                var textVerified = false
                val submitted = try {
                    withContext(Dispatchers.IO) {
                        withTimeoutOrNull(PANEL_TIMEOUT_MS) {
                            fillAndSubmit(text, updates) { textVerified = true }
                        }
                    } == true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RuntimeException) {
                    AppLogger.event(
                        LogModule.SERVICE, "translation_panel_failed", LogLevel.WARN,
                        fields = mapOf("type" to e.javaClass.simpleName),
                    )
                    false
                }
                if (submitted || wake !== updates) return@launch
                if (textVerified) {
                    ToastHelper.showInUIThread(service, R.string.inspire_translation_submit_manually)
                } else {
                    offerXiaomiTranslationPaste(service, text)
                }
            } finally {
                if (wake === updates) {
                    wake = null
                    job = null
                }
                updates.cancel()
            }
        }
        return true
    }

    @MainThread
    fun cancel() {
        wake = null
        job?.cancel()
        job = null
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun fillAndSubmit(text: String, updates: Channel<Unit>, onTextVerified: () -> Unit): Boolean {
        val windowId = openPanelEditor(updates) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val enter = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER
        var filled = false

        while (true) {
            currentCoroutineContext().ensureActive()
            val wasFilled = filled
            withXiaomiRoot(windowId) { root ->
                root.withPanelEditor { editor ->
                    if (!filled) {
                        if (!editor.isFocused) editor.performIfAllowed(AccessibilityNodeInfo.ACTION_FOCUS)
                        if (!editor.performIfAllowed(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
                        filled = true
                    } else {
                        val entered = editor.text?.toString()
                        if (entered == text) onTextVerified()
                        if (canSubmitXiaomiPanelTranslation(text, entered, editor.isFocused, enter in editor.actionList)) {
                            return editor.performIfAllowed(enter.id)
                        }
                    }
                }
                true
            } ?: return false
            // Editor updates need not send a window event. Check once promptly after SET_TEXT.
            withTimeoutOrNull(if (filled && !wasFilled) EDITOR_CHECK_MS else WINDOW_CHECK_MS) { updates.receive() }
        }
    }

    private suspend fun AccessibilityNodeInfo.performIfAllowed(action: Int, args: Bundle? = null): Boolean {
        currentCoroutineContext().ensureActive()
        if (AccessibilityBlacklist.isBlocked(XIAOMI_TRANSLATION_PACKAGE)) return false
        return performAction(action, args)
    }

    private suspend fun openPanelEditor(updates: Channel<Unit>): Int? {
        while (true) {
            currentCoroutineContext().ensureActive()
            if (AccessibilityBlacklist.isBlocked(XIAOMI_TRANSLATION_PACKAGE)) return null
            withXiaomiRoot<Int>(null) { root ->
                if (root.withPanelEditor { true } == true) return root.windowId
                root.withVisibleNode(MENU_INPUT_ID) { opener ->
                    if (opener.isEnabled && opener.isClickable && root.hasVisibleNode(MENU_MIC_ID)) {
                        return root.windowId.takeIf { opener.performIfAllowed(AccessibilityNodeInfo.ACTION_CLICK) }
                    }
                }
                null
            }
            withTimeoutOrNull(WINDOW_CHECK_MS) { updates.receive() }
        }
    }

    private inline fun <T> AccessibilityNodeInfo.withPanelEditor(use: (AccessibilityNodeInfo) -> T): T? {
        if (!hasVisibleNode(PANEL_BODY_ID)) return null
        return withVisibleNode(XIAOMI_PANEL_EDITOR_ID) { node ->
            if (isXiaomiPanelEditor(node.packageName, node.viewIdResourceName, node.windowId, windowId) &&
                node.isEditable && node.isEnabled && !node.isPassword
            ) use(node) else null
        }
    }

    @Suppress("DEPRECATION")
    private inline fun <T> withXiaomiRoot(expectedId: Int?, use: (AccessibilityNodeInfo) -> T?): T? {
        if (AccessibilityBlacklist.isBlocked(XIAOMI_TRANSLATION_PACKAGE)) return null
        val windows = service.windows
        // During a window transition some devices only expose the active root.
        if (windows.isEmpty()) {
            val root = service.rootInActiveWindow ?: return null
            return try {
                if (root.windowId >= 0 && (expectedId == null || root.windowId == expectedId) &&
                    root.packageName?.toString() == XIAOMI_TRANSLATION_PACKAGE
                ) use(root) else null
            } finally {
                root.recycle()
            }
        }
        try {
            for (window in windows) {
                if (window.id < 0 || (expectedId != null && window.id != expectedId)) continue
                if (!eligibleTranslationWindow(window.type, window.isActive, window.isFocused)) continue
                val root = window.root ?: continue
                try {
                    if (root.windowId == window.id && root.packageName?.toString() == XIAOMI_TRANSLATION_PACKAGE) {
                        use(root)?.let { return it }
                    }
                } finally {
                    root.recycle()
                }
            }
        } finally {
            windows.forEach { it.recycle() }
        }
        return null
    }

    private fun AccessibilityNodeInfo.hasVisibleNode(id: String): Boolean = withVisibleNode(id) { true } == true

    @Suppress("DEPRECATION")
    private inline fun <T> AccessibilityNodeInfo.withVisibleNode(id: String, use: (AccessibilityNodeInfo) -> T): T? {
        val nodes = findAccessibilityNodeInfosByViewId(id)
        return try {
            nodes.singleOrNull {
                it.isVisibleToUser && it.viewIdResourceName == id &&
                    it.packageName?.toString() == XIAOMI_TRANSLATION_PACKAGE && it.windowId == windowId
            }?.let(use)
        } finally {
            nodes.forEach { if (it !== this) it.recycle() }
        }
    }
}
