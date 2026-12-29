package io.github.lumiagg.gestureevo.pointer

import android.app.KeyguardManager
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.os.Build
import android.view.View
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityEvent
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.floating.BaseFloatingWindow
import io.github.lumiagg.gestureevo.floating.awaitOverlayDetach
import io.github.lumiagg.gestureevo.gesture.GestureService
import io.github.lumiagg.gestureevo.pointer.ui.PointerColorPickerView
import io.github.lumiagg.gestureevo.utils.AccessibilityBlacklist
import io.github.lumiagg.gestureevo.utils.ClipboardUtils
import io.github.lumiagg.gestureevo.utils.Point
import io.github.lumiagg.gestureevo.utils.ToastHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The picker owns one frame until the overlay closes. All session changes run on Main. */
internal class PointerColorPicker(private val service: GestureService) :
    BaseFloatingWindow(service, service, "PointerColorPicker") {
    private var session: Job? = null
    private var target: PointerWindow? = null
    private var overlay: PointerColorPickerView? = null
    val active: Boolean get() = session != null

    fun show(pointer: View, anchor: Point? = null) {
        cancel()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            unavailable()
            return
        }
        val window = PointerWindow.capture(service)
        if (window == null || !allowed(window)) {
            unavailable()
            return
        }
        target = window
        val job = service.launch(Dispatchers.Main, start = CoroutineStart.LAZY) {
            try {
                if (!pointer.awaitOverlayDetach() || !window.matches(service) || !allowed(window)) {
                    unavailable()
                    return@launch
                }
                val frame = service.takeManagedScreenshot() ?: return@launch unavailable()
                val hex = frame.use {
                    if (!window.matches(service) || !allowed(window)) return@launch
                    pick(it.requireBitmap(), anchor)
                }
                if (hex != null && window.matches(service) && allowed(window)) {
                    copyColor(hex)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                unavailable()
            } catch (_: IllegalStateException) {
                unavailable()
            } finally {
                if (session === coroutineContext[Job]) {
                    session = null
                    target = null
                }
            }
        }
        session = job
        job.start()
    }

    private fun allowed(window: PointerWindow): Boolean =
        !AccessibilityBlacklist.isBlocked(window.packageName) &&
            !service.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private suspend fun pick(bitmap: Bitmap, anchor: Point?): String? {
        val result = CompletableDeferred<String?>()
        val view = PointerColorPickerView(service, bitmap, anchor) { result.complete(it) }
        val params = LayoutParams().apply {
            configureAccessibilityOverlay(
                LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_SECURE or LayoutParams.FLAG_HARDWARE_ACCELERATED,
                title = "GestureEVO:PointerColorPicker",
            )
        }
        overlay = view
        try {
            if (!attachViewSafely(view, params)) {
                unavailable()
                return null
            }
            return result.await()
        } finally {
            if (overlay === view) overlay = null
            view.clearFrame()
            detachViewSafely(view)
        }
    }

    fun cancel() {
        session?.cancel()
        session = null
        target = null
    }

    fun refreshTheme() = overlay?.refreshTheme()

    fun onWindowEvent(event: AccessibilityEvent) {
        val window = target ?: return
        val changed = when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> event.windowId == window.id
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> event.packageName?.toString() != service.packageName
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> !window.matches(service)
            else -> false
        }
        if (changed) cancel()
    }

    private fun unavailable() = ToastHelper.showInUIThread(service, R.string.pointer_color_unavailable)

    private fun copyColor(hex: String) {
        try {
            checkNotNull(service.getSystemService(ClipboardManager::class.java))
            ClipboardUtils.copyText(service, hex)
            ToastHelper.showInUIThread(service, R.string.pointer_color_copied)
        } catch (_: RuntimeException) {
            ToastHelper.showInUIThread(service, R.string.pointer_color_copy_failed)
        }
    }
}
