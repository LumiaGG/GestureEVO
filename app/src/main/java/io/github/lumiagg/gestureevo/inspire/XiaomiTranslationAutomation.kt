package io.github.lumiagg.gestureevo.inspire

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.gesture.GestureService
import io.github.lumiagg.gestureevo.utils.AccessibilityBlacklist
import io.github.lumiagg.gestureevo.utils.ClipboardUtils
import io.github.lumiagg.gestureevo.utils.ToastHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val MENU_INPUT_ID = "$XIAOMI_TRANSLATION_PACKAGE:id/word_query_hint_view"
private const val MENU_MIC_ID = "$XIAOMI_TRANSLATION_PACKAGE:id/menu_mic"
private const val PANEL_BODY_ID = "$XIAOMI_TRANSLATION_PACKAGE:id/outer_constraint_layout"
internal const val XIAOMI_PANEL_EDITOR_ID = "$XIAOMI_TRANSLATION_PACKAGE:id/editText_view"
private const val PANEL_TIMEOUT_MS = 7_000L
private const val POLL_INTERVAL_MS = 80L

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
    } catch (_: SecurityException) {
        false
    }
    ToastHelper.showInUIThread(
        context,
        if (copied) R.string.inspire_translation_paste_text else R.string.inspire_translation_copy_failed,
    )
}

internal class XiaomiTranslationAutomation(private val service: GestureService) {
    private var job: Job? = null

    @MainThread
    fun translate(text: String): Boolean {
        cancel()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || text.isBlank() ||
            AccessibilityBlacklist.isBlocked(XIAOMI_TRANSLATION_PACKAGE)
        ) return false

        job = service.launch(Dispatchers.Main) {
            var textVerified = false
            val submitted = withTimeoutOrNull(PANEL_TIMEOUT_MS) {
                fillAndSubmit(text) { textVerified = true }
            } == true
            if (submitted) return@launch
            if (textVerified) {
                ToastHelper.showInUIThread(service, R.string.inspire_translation_submit_manually)
            } else {
                offerXiaomiTranslationPaste(service, text)
            }
        }
        return true
    }

    @MainThread
    fun cancel() {
        job?.cancel()
        job = null
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun fillAndSubmit(text: String, onTextVerified: () -> Unit): Boolean {
        val windowId = openPanelEditor() ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val enter = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER
        var filled = false

        while (true) {
            val root = xiaomiRoots()?.firstOrNull { it.windowId == windowId } ?: return false
            val editor = panelEditor(root)
            if (editor != null) {
                if (!filled) {
                    if (!editor.isFocused) editor.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    if (!editor.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
                    filled = true
                } else {
                    val entered = editor.text
                    if (entered?.toString() == text) onTextVerified()
                    if (canSubmitXiaomiPanelTranslation(text, entered, editor.isFocused, enter in editor.actionList)) {
                        return editor.performAction(enter.id)
                    }
                }
            }
            delay(POLL_INTERVAL_MS)
        }
    }

    private suspend fun openPanelEditor(): Int? {
        while (true) {
            for (root in xiaomiRoots() ?: return null) {
                if (panelEditor(root) != null) return root.windowId
                val opener = root.visibleNode(MENU_INPUT_ID)
                if (opener?.isClickable == true && root.visibleNode(MENU_MIC_ID) != null) {
                    return root.windowId.takeIf { opener.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                }
            }
            delay(POLL_INTERVAL_MS)
        }
    }

    private fun panelEditor(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (root.visibleNode(PANEL_BODY_ID) == null) return null
        return root.visibleNode(XIAOMI_PANEL_EDITOR_ID)?.takeIf { node ->
            isXiaomiPanelEditor(node.packageName, node.viewIdResourceName, node.windowId, root.windowId) &&
                node.isEditable && node.isEnabled && !node.isPassword
        }
    }

    private fun xiaomiRoots(): Sequence<AccessibilityNodeInfo>? {
        if (AccessibilityBlacklist.isBlocked(XIAOMI_TRANSLATION_PACKAGE)) return null
        return (sequenceOf(service.rootInActiveWindow) + service.windows.asSequence()
            .filter { it.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD }.map { it.root })
            .filterNotNull()
            .filter { it.windowId >= 0 && it.packageName?.toString() == XIAOMI_TRANSLATION_PACKAGE }
            .distinctBy { it.windowId }
    }

    private fun AccessibilityNodeInfo.visibleNode(id: String): AccessibilityNodeInfo? {
        val rootWindow = windowId
        return findAccessibilityNodeInfosByViewId(id).singleOrNull {
            it.isVisibleToUser && it.packageName?.toString() == XIAOMI_TRANSLATION_PACKAGE && it.windowId == rootWindow
        }
    }
}
