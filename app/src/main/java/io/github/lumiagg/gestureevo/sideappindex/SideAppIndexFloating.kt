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
import io.github.lumiagg.gestureevo.utils.ScreenTouch
import io.github.lumiagg.gestureevo.utils.ioResult
import io.github.lumiagg.gestureevo.utils.uriBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class SideAppIndexFloating(private val service: GestureService) :
    BaseFloatingWindow(service, service, "SideAppIndex") {
    private var panel: SideAppIndexView? = null
    private var sessionJob: Job? = null

    fun show(side: String, touch: ScreenTouch?, anchorY: Float? = null) {
        hide()
        val job = Job(service.coroutineContext[Job])
        sessionJob = job
        val scope = CoroutineScope(service.coroutineContext + job)
        val view = SideAppIndexView(
            service, side == TriggerSide.LEFT, touch?.y ?: anchorY, scope,
            onOpen = { openApp(it, side) },
            onDismiss = ::hide,
        )
        panel = view
        touch?.let(view::beginTracking)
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
        scope.launch(Dispatchers.Main.immediate) {
            val apps = ioResult { loadAppsBySection() }
            if (panel === view) view.showApps(apps)
        }
    }

    private suspend fun loadAppsBySection(): Map<Char, List<APPModel>> =
        getAPPDao().getAll(APPModel.FLAG_LAUNCHER)
            .asSequence()
            .filterNot { it.isRemove || it.pkgName.isBlank() }
            .distinctBy { it.pkgName to it.userId }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { app: APPModel -> app.pinyinFK }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                .thenBy { it.pkgName }
                .thenBy { it.userId })
            .groupBy { appIndexLetter(it.name, it.pinyinFK) }

    private fun openApp(app: APPModel, side: String) {
        hide()
        service.launch {
            val link = uriBuilder(GestureActionType.OPEN_APP)
                .appendQueryParameter("pkg", app.pkgName)
                .appendQueryParameter("userId", app.userId.toString())
                .build()
            ActionProxy(service, link.toString()).execute(side = side)
        }
    }

    fun handleForwardedTouch(event: MotionEvent) {
        panel?.handleTracking(event)
    }

    fun refreshTheme() {
        panel?.refreshTheme()
    }

    fun hide() {
        sessionJob?.cancel()
        sessionJob = null
        val view = panel ?: return
        panel = null
        detachViewSafely(view)
    }
}
