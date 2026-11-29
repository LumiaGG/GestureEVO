package io.github.lumiagg.gestureevo.sideappindex

import android.os.Build
import android.view.MotionEvent
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.core.view.doOnPreDraw
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.db.getAPPDao
import io.github.lumiagg.gestureevo.floating.BaseFloatingWindow
import io.github.lumiagg.gestureevo.gesture.GestureService
import io.github.lumiagg.gestureevo.gesture.TriggerSide
import io.github.lumiagg.gestureevo.gesture.config.GestureActionType
import io.github.lumiagg.gestureevo.utils.ActionProxy
import io.github.lumiagg.gestureevo.utils.OverlaySurfaceBlur
import io.github.lumiagg.gestureevo.utils.Rom
import io.github.lumiagg.gestureevo.utils.ScreenTouch
import io.github.lumiagg.gestureevo.utils.ioResult
import io.github.lumiagg.gestureevo.utils.settingsStore
import io.github.lumiagg.gestureevo.utils.uriBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal class SideAppIndexFloating(private val service: GestureService) :
    BaseFloatingWindow(service, service, "SideAppIndex") {
    private var panel: SideAppIndexView? = null
    private var exitingPanel: SideAppIndexView? = null
    private var sessionJob: Job? = null
    private val originOs = Rom.isOriginOS()
    private var backgroundBlurRadius = 0

    fun show(side: String, touch: ScreenTouch?, anchorY: Float? = null) {
        hide()
        val job = Job(service.coroutineContext[Job])
        sessionJob = job
        val scope = CoroutineScope(service.coroutineContext + job)
        val view = SideAppIndexView(
            service, side == TriggerSide.LEFT, touch?.y ?: anchorY, scope,
            onOpen = { app, freeform -> openApp(app, side, freeform) },
            onDismiss = { dismiss() },
        )
        panel = view
        touch?.let(view::beginTracking)
        val params = WindowManager.LayoutParams().apply {
            configureAccessibilityOverlay(
                flags = WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                title = "GestureEVO:SideAppIndex",
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setFitInsetsTypes(0)
        }
        if (!attachViewSafely(view, params, onAttached = {
                view.requestFocus()
                view.doOnPreDraw { if (panel === view) view.playEnter() }
            })
        ) {
            hide()
            return
        }
        observeAppearance(scope, view, params)
        scope.launch(Dispatchers.Main.immediate) {
            val apps = ioResult { loadAppsBySection() }
            if (panel === view) view.showApps(apps)
        }
    }

    private fun observeAppearance(
        scope: CoroutineScope,
        view: SideAppIndexView,
        params: WindowManager.LayoutParams,
    ) = scope.launch(Dispatchers.Main.immediate) {
        service.settingsStore.data.map { SideAppIndexAppearance.from(it) }.distinctUntilChanged()
            .collect { appearance ->
                val blurChanged = view.backgroundBlurEnabled != appearance.backgroundBlur
                view.applyAppearance(appearance)
                if (blurChanged) applyBackgroundBlur(view, params, appearance.backgroundBlur)
            }
    }

    private fun applyBackgroundBlur(
        view: SideAppIndexView,
        params: WindowManager.LayoutParams,
        enabled: Boolean,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val radius = if (enabled) 72 else 0
        if (!view.isAttachedToWindow || (originOs && !view.isLaidOut)) {
            view.doOnPreDraw {
                if (panel !== view || view.backgroundBlurEnabled != enabled) return@doOnPreDraw
                updateBackgroundBlurRadius(view, params, radius)
            }
            return
        }
        updateBackgroundBlurRadius(view, params, radius)
    }

    private fun updateBackgroundBlurRadius(view: SideAppIndexView, params: WindowManager.LayoutParams, radius: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || backgroundBlurRadius == radius) return
        backgroundBlurRadius = radius
        val useSurfaceBlur = originOs && OverlaySurfaceBlur.apply(view, radius)
        applyWindowBlur(view, params, if (useSurfaceBlur) 0 else radius)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun applyWindowBlur(view: SideAppIndexView, params: WindowManager.LayoutParams, radius: Int) {
        if (params.blurBehindRadius == radius) return
        val flag = WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        params.flags = if (radius > 0) params.flags or flag else params.flags and flag.inv()
        params.blurBehindRadius = radius
        updateViewLayoutSafely(view, params)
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

    private fun openApp(app: APPModel, side: String, freeform: Boolean) {
        dismiss {
            service.launch {
                val link = uriBuilder(GestureActionType.OPEN_APP)
                    .appendQueryParameter("pkg", app.pkgName)
                    .appendQueryParameter("userId", app.userId.toString())
                    .appendQueryParameter("freeform", freeform.toString())
                    .build()
                ActionProxy(service, link.toString()).execute(side = side)
            }
        }
    }

    fun handleForwardedTouch(event: MotionEvent) {
        panel?.handleTracking(event)
    }

    fun refreshTheme() {
        panel?.refreshTheme()
    }

    fun hide() {
        exitingPanel?.finishExit()
        takeActivePanel()?.let { detachViewSafely(it) }
        backgroundBlurRadius = 0
    }

    private fun dismiss(onClosed: () -> Unit = {}) {
        val view = takeActivePanel() ?: return
        exitingPanel = view
        val params = view.layoutParams as? WindowManager.LayoutParams
        val startRadius = backgroundBlurRadius
        view.playExit(onProgress = { remaining ->
            if (params != null) updateBackgroundBlurRadius(view, params, (startRadius * remaining).toInt())
        }) {
            if (exitingPanel !== view) return@playExit
            exitingPanel = null
            backgroundBlurRadius = 0
            detachViewSafely(view)
            onClosed()
        }
    }

    private fun takeActivePanel(): SideAppIndexView? {
        sessionJob?.cancel()
        sessionJob = null
        return panel.also { panel = null }
    }
}
