package io.github.lumiagg.gestureevo.sideappindex

import android.view.MotionEvent
import android.view.WindowManager
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.db.getAPPDao
import io.github.lumiagg.gestureevo.floating.BaseFloatingWindow
import io.github.lumiagg.gestureevo.gesture.GestureService
import io.github.lumiagg.gestureevo.gesture.TriggerSide
import io.github.lumiagg.gestureevo.gesture.config.GestureActionType
import io.github.lumiagg.gestureevo.utils.ActionProxy
import io.github.lumiagg.gestureevo.utils.ioResult
import io.github.lumiagg.gestureevo.utils.uriBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class SideAppIndexTouch(val pointerId: Int, val x: Float, val y: Float) {
    companion object {
        fun from(event: MotionEvent, index: Int) = SideAppIndexTouch(
            event.getPointerId(index),
            event.rawX + event.getX(index) - event.x,
            event.rawY + event.getY(index) - event.y,
        )
    }
}

internal class SideAppIndexFloating(private val service: GestureService) :
    BaseFloatingWindow(service, service, "SideAppIndex") {
    private var panel: SideAppIndexView? = null
    private var loadJob: Job? = null
    private var iconJob: Job? = null

    fun show(side: String, touch: SideAppIndexTouch?, anchorY: Float? = null) {
        hide()
        val icons = Job(service.coroutineContext[Job])
        iconJob = icons
        val view = SideAppIndexView(service, side == TriggerSide.LEFT, touch?.y ?: anchorY,
            CoroutineScope(service.coroutineContext + icons), { app ->
            hide()
            service.launch {
                val link = uriBuilder(GestureActionType.OPEN_APP)
                    .appendQueryParameter("pkg", app.pkgName)
                    .appendQueryParameter("userId", app.userId.toString())
                    .build()
                ActionProxy(service, link.toString()).execute(side = side)
            }
        }, ::hide)
        panel = view
        touch?.let { view.beginTracking(it.pointerId, it.x, it.y) }
        val params = WindowManager.LayoutParams().apply {
            configureAccessibilityOverlay(
                flags = WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                allowDisplayCutout = false,
                title = "GestureEVO:SideAppIndex",
            )
        }
        if (!attachViewSafely(view, params, onAttached = { view.requestFocus() })) {
            hide()
            return
        }
        loadJob = service.launch(Dispatchers.Main.immediate) {
            val apps = ioResult {
                getAPPDao().getAll(APPModel.FLAG_LAUNCHER)
                    .asSequence()
                    .filterNot { it.isRemove || it.pkgName.isBlank() }
                    .distinctBy { it.pkgName to it.userId }
                    .sortedWith(compareBy<APPModel> {
                        APP_INDEX_LETTERS.indexOf(appIndexLetter(it.name, it.pinyinFK))
                    }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.pinyinFK }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                        .thenBy { it.pkgName }
                        .thenBy { it.userId })
                    .toList()
            }.getOrNull()
            if (panel === view) view.showApps(apps, loadFailed = apps == null)
        }
    }

    fun handleForwardedTouch(event: MotionEvent) {
        panel?.handleTracking(event)
    }

    fun refreshTheme() {
        panel?.refreshTheme()
    }

    fun hide() {
        iconJob?.cancel()
        iconJob = null
        loadJob?.cancel()
        loadJob = null
        val view = panel ?: return
        panel = null
        detachViewSafely(view)
    }
}
