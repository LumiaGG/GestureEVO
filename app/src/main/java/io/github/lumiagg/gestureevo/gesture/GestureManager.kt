package io.github.lumiagg.gestureevo.gesture

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.util.Log
import android.view.View
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.db.getAPPDao
import io.github.lumiagg.gestureevo.floating.awaitOverlayDetach
import io.github.lumiagg.gestureevo.gesture.EventBusManager.accessibilityActionEventBus
import io.github.lumiagg.gestureevo.gesture.EventBusManager.actionViewEventBus
import io.github.lumiagg.gestureevo.gesture.EventBusManager.freeTriggerEventBus
import io.github.lumiagg.gestureevo.gesture.EventBusManager.inspireEventBus
import io.github.lumiagg.gestureevo.gesture.EventBusManager.keyboardEventBus
import io.github.lumiagg.gestureevo.gesture.EventBusManager.notificationActionEventBus
import io.github.lumiagg.gestureevo.gesture.EventBusManager.pinPoolEventBus
import io.github.lumiagg.gestureevo.gesture.EventBusManager.pointerEventBus
import io.github.lumiagg.gestureevo.gesture.EventBusManager.screenSearchEventBus
import io.github.lumiagg.gestureevo.gesture.EventBusManager.searchEventBus
import io.github.lumiagg.gestureevo.gesture.EventBusManager.sideAppIndexEventBus
import io.github.lumiagg.gestureevo.gesture.adjustment.AdjustmentTarget
import io.github.lumiagg.gestureevo.gesture.adjustment.SlideAdjustmentController
import io.github.lumiagg.gestureevo.gesture.config.ActionConfig
import io.github.lumiagg.gestureevo.gesture.config.FreeTriggerConfig
import io.github.lumiagg.gestureevo.gesture.config.GestureActionItem
import io.github.lumiagg.gestureevo.gesture.config.GestureActionType
import io.github.lumiagg.gestureevo.gesture.config.supportsSlideAdjustment
import io.github.lumiagg.gestureevo.gesture.ui.ActionView
import io.github.lumiagg.gestureevo.gesture.ui.GestureFluidAppearance
import io.github.lumiagg.gestureevo.gesture.ui.GesturePhase
import io.github.lumiagg.gestureevo.gesture.ui.GestureType
import io.github.lumiagg.gestureevo.gesture.ui.GestureTypeEvent
import io.github.lumiagg.gestureevo.gesture.ui.TriggerCallBack
import io.github.lumiagg.gestureevo.gesture.ui.TriggerView
import io.github.lumiagg.gestureevo.inspire.InspireFloating
import io.github.lumiagg.gestureevo.inspire.PictureFloating
import io.github.lumiagg.gestureevo.pointer.radar.LinkRadarOverlay
import io.github.lumiagg.gestureevo.pointer.radar.PointerLinkCapture
import io.github.lumiagg.gestureevo.notification.NotificationFloating
import io.github.lumiagg.gestureevo.notification.NotificationService
import io.github.lumiagg.gestureevo.pin.PinPoolFloating
import io.github.lumiagg.gestureevo.pointer.PointerFloating
import io.github.lumiagg.gestureevo.quick.QuickStartActivity
import io.github.lumiagg.gestureevo.screen_search.ScreenSearchFloating
import io.github.lumiagg.gestureevo.search.AutomatePerformer
import io.github.lumiagg.gestureevo.settings.ActionViewSettingsActivity.Companion.KEY_DISABLE_ALL_WHEEL_VIBRATE
import io.github.lumiagg.gestureevo.settings.ActionViewSettingsActivity.Companion.KEY_MAIN_SHOW_VIBRATE
import io.github.lumiagg.gestureevo.pointer.radar.LinkRadarPreferences
import io.github.lumiagg.gestureevo.settings.guide.GuidePreviewSession
import io.github.lumiagg.gestureevo.sideappindex.SideAppIndexFloating
import io.github.lumiagg.gestureevo.utils.ScreenTouch
import io.github.lumiagg.gestureevo.utils.endsTouchStream
import io.github.lumiagg.gestureevo.sideappindex.sideAppIndexOpensImmediately
import io.github.lumiagg.gestureevo.utils.ACTION_DELAY_PARAMETER
import io.github.lumiagg.gestureevo.utils.ActionProxy
import io.github.lumiagg.gestureevo.utils.CurrentPackageProvider
import io.github.lumiagg.gestureevo.utils.RecentAppsRecorder
import io.github.lumiagg.gestureevo.utils.ToastHelper
import io.github.lumiagg.gestureevo.utils.VibratorUtils
import io.github.lumiagg.gestureevo.utils.parseActionDelayMs
import io.github.lumiagg.gestureevo.utils.readKey
import io.github.lumiagg.gestureevo.utils.settingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class GestureManager(
    private val gestureService: GestureService, private val lifecycleScope: CoroutineScope
) {
    enum class InteractionMode {
        NORMAL,
        POINTER_DRAG_SELECT,
        INSPIRE_SELECT
    }

    private val context = gestureService.applicationContext
    private val sideAppIndex = lazy { SideAppIndexFloating(gestureService) }
    private data class TriggerTouch(
        val view: TriggerView,
        val downTime: Long,
        val side: String,
        val point: ScreenTouch,
        val singlePointer: Boolean = true,
    ) {
        fun matches(source: TriggerView, event: MotionEvent): Boolean =
            view === source && downTime == event.downTime
    }
    private var triggerTouch: TriggerTouch? = null
    private val adjustment = lazy { SlideAdjustmentController(gestureService) }
    private var adjustmentTouch: TriggerTouch? = null
    private val adjustmentDetach = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) {
            if (adjustmentTouch?.view === view) endAdjustment()
        }
    }
    private var pickerRequest: Job? = null
    private var sideIndexTouch: TriggerTouch? = null
    private var wheelOpenedSideIndex = false
    private val actionViewFloatingLazy = lazy {
        GestureMainFloating(
            gestureService,
            GestureMainFloating.SideAppIndexHandoff(::openSideAppIndexFromWheel) {
                sideAppIndex.value.handleForwardedTouch(it)
            },
        )
    }
    private val actionViewFloating: GestureMainFloating
        get() = actionViewFloatingLazy.value
    private val freeTriggerFloating =
        FreeTriggerFloating(gestureService, initTriggerTouchProxyCallBack())
    private val guidePreviewFloatingLazy = lazy { GuidePreviewFloating(gestureService) }
    private val guidePreviewFloating: GuidePreviewFloating
        get() = guidePreviewFloatingLazy.value
    private val gestureFeedbackFloatingLazy = lazy { GestureFeedbackFloating(gestureService) }
    private val gestureFeedbackFloating: GestureFeedbackFloating
        get() = gestureFeedbackFloatingLazy.value
    private val inspireFloatingLazy = lazy { InspireFloating(gestureService) }
    private val inspireFloating: InspireFloating
        get() = inspireFloatingLazy.value
    private val pointerFloatingLazy = lazy { PointerFloating(gestureService) }
    private val pointerFloating: PointerFloating
        get() = pointerFloatingLazy.value
    private val pointerLinks = PointerLinkCapture(gestureService, lifecycleScope)
    private val notificationFloatingLazy = lazy { NotificationFloating(gestureService) }
    private val notificationFloating: NotificationFloating
        get() = notificationFloatingLazy.value
    private val screenSearchFloatingLazy = lazy { ScreenSearchFloating(gestureService) }
    private val screenSearchFloating: ScreenSearchFloating
        get() = screenSearchFloatingLazy.value
    private val linkRadarFloatingLazy = lazy {
        LinkRadarOverlay(
            gestureService,
            pointerStateProvider = {
                // The radar yields throughout drag selection and hover menu interaction.
                if (pointerFloatingLazy.isInitialized() && !pointerFloating.isPointerDragMode &&
                    !pointerFloating.isHoverInteractionActive) {
                    pointerFloating.currentPointerSnapshot()
                } else null
            },
            triggerSideProvider = {
                if (pointerFloatingLazy.isInitialized()) pointerFloating.triggerSide else null
            },
            captureLinks = { pointerLinks.get() },
        )
    }
    private val linkRadarFloating: LinkRadarOverlay
        get() = linkRadarFloatingLazy.value
    private val automatePerformer = AutomatePerformer(gestureService)
    private var lastConfig: Configuration = Configuration(context.resources.configuration)

    @Volatile
    private var interactionMode: InteractionMode = InteractionMode.NORMAL

    init {
        actionViewFloating.preload()
        initSharedFlow()
        lifecycleScope.launch {
            GestureFluidAppearance.refresh(context)
        }
    }

    private fun initSharedFlow() {
        lifecycleScope.launch(Dispatchers.Main) {
            GuidePreviewSession.current.collect { request ->
                if (request != null) {
                    endAdjustment()
                    cancelPointerHoverInteraction()
                    hideSideAppIndex()
                    freeTriggerFloating.setGuidePreviewActive(true)
                    if (actionViewFloatingLazy.isInitialized()) actionViewFloating.hide()
                    if (gestureFeedbackFloatingLazy.isInitialized()) gestureFeedbackFloating.forceHide()
                    guidePreviewFloating.show(request)
                } else {
                    if (guidePreviewFloatingLazy.isInitialized()) guidePreviewFloating.hide()
                    freeTriggerFloating.setGuidePreviewActive(false)
                }
            }
        }
        // Wheel / Gesture action view
        lifecycleScope.launch(Dispatchers.Main) {
            actionViewEventBus.collect {
                if (it.show && GuidePreviewSession.current.value != null) return@collect
                if (!it.show && !actionViewFloatingLazy.isInitialized()) return@collect
                with(actionViewFloating) {
                    it.workMode?.let {
                        actionView.workMode = it
                    }
                    if (it.show) {
                        val mainItemListTag =
                            it.mainItemListTag ?: actionView.state.itemsTag
                        if (it.triggerConfig != null && it.workMode == ActionView.WorkMode.ACTIVE) {
                            showActionView(mainItemListTag, it.triggerConfig, it.isMirror)
                        } else {
                            showConfigActionView(
                                tag = mainItemListTag,
                                triggerConfig = it.triggerConfig,
                                isMirror = it.isMirror,
                                subItemListTag = if (it.workMode == ActionView.WorkMode.CONFIG_SUB) {
                                    it.subItemListTag
                                } else {
                                    null
                                },
                            )
                        }
                    } else {
                        actionView.hide(true)
                    }
                }
            }
        }
        // Free trigger gesture
        lifecycleScope.launch(Dispatchers.Main) {
            freeTriggerEventBus.collect {
                endAdjustment()
                Log.d(TAG, "initSharedFlow: $it")
                it.isConfig?.let { enabled ->
                    freeTriggerFloating.setConfigurationPreview(enabled, it.configTrigger?.tag)
                }
                it.reloadWheelTag?.let { tag ->
                    if (actionViewFloatingLazy.isInitialized() && actionViewFloating.actionView.state.itemsTag == tag) {
                        actionViewFloating.reloadItemData(tag, force = true)
                    }
                }
                freeTriggerFloating.reloadTriggers()
                if (it.isEnable != null) {
                    if (it.isEnable) {
                        freeTriggerFloating.resetAllTriggerEnable()
                    } else {
                        freeTriggerFloating.disableAllTrigger()
                    }
                }
            }
        }
        // Keyboard
        lifecycleScope.launch(Dispatchers.Main) {
            keyboardEventBus.collect {
                if (it.show) {
                    QuickStartActivity.start(context, side = it.side)
                }
            }
        }
        // Accessibility event
        lifecycleScope.launch(Dispatchers.Main) {
            accessibilityActionEventBus.collect {
                gestureService.performGlobalAction(it.action)
            }
        }
        // Text grab / Inspire
        lifecycleScope.launch(Dispatchers.Main) {
            inspireEventBus.collect {
                Log.d(TAG, "inspireEventBus: ${it.rect}")
                when {
                    it.image != null -> PictureFloating.build(
                        gestureService,
                        it.image,
                        side = it.side
                    )

                    it.text != null -> PictureFloating.build(
                        gestureService,
                        it.text,
                        side = it.side
                    )

                    else -> {
                        if (it.rect != null) {
                            if (it.reSelect == true) {
                                inspireFloating.showByReselect(
                                    rect = it.rect,
                                    forceImageTextSelection = it.forceImageTextSelection,
                                    side = it.side
                                )
                            } else {
                                inspireFloating.show(
                                    rect = it.rect,
                                    forceImageTextSelection = it.forceImageTextSelection,
                                    side = it.side
                                )
                            }
                        } else if (it.fullscreen) {
                            inspireFloating.showFullscreen(
                                forceImageTextSelection = it.forceImageTextSelection,
                                side = it.side
                            )
                        } else {
                            inspireFloating.show(
                                forceImageTextSelection = it.forceImageTextSelection,
                                side = it.side
                            )
                        }
                    }
                }
            }
        }
        // Pointer
        lifecycleScope.launch(Dispatchers.Main) {
            pointerEventBus.collect {
                pickerRequest?.cancel()
                if (it.enable && it.colorPicker) {
                    if (isTriggerActionAllowed()) startColorPicker()
                    return@collect
                }
                if (it.enable || pointerFloatingLazy.isInitialized()) {
                    pointerFloating.onPointerHidden = {
                        pointerLinks.stop()
                        if (linkRadarFloatingLazy.isInitialized()) linkRadarFloating.stopSession()
                    }
                    pointerFloating.captureLinks = { pointerLinks.get() }
                    pointerFloating.onPointerPositionChanged = { snapshot ->
                        if (linkRadarFloatingLazy.isInitialized()) linkRadarFloating.onPointerPositionChanged(snapshot)
                    }
                    pointerFloating.onPointerLinkTargeted = {
                        linkRadarFloatingLazy.isInitialized() && linkRadarFloating.hasTarget()
                    }
                    pointerFloating.onPointerTapInterceptor = {
                        linkRadarFloatingLazy.isInitialized() &&
                            linkRadarFloating.onPointerTapRequested()
                    }
                    pointerFloating.enable = it.enable
                    pointerFloating.needShowTouchView = it.needShowTouchView
                    if (it.enable && it.side != null) {
                        pointerFloating.triggerSide = it.side
                    }
                }
                // 链接雷达跟随指针会话，开关位于链接分发设置。
                if (it.enable) {
                    pointerLinks.start()
                    val radarEnabled = context.settingsStore.readKey(
                        LinkRadarPreferences.KEY_ENABLED,
                        LinkRadarPreferences.DEFAULT_ENABLED
                    )
                    if (radarEnabled && pointerFloating.enable) {
                        linkRadarFloating.startSession()
                    } else if (linkRadarFloatingLazy.isInitialized()) {
                        linkRadarFloating.stopSession()
                    }
                } else if (linkRadarFloatingLazy.isInitialized()) {
                    linkRadarFloating.stopSession()
                }
                if (!it.enable) pointerLinks.stop()
            }
        }
        // Notification
        lifecycleScope.launch(Dispatchers.Main) {
            notificationActionEventBus.collect {
                val notifications = NotificationService.getSortedNotifications()
                if (it.isAdd) {
                    if (notifications.isNotEmpty() || notificationFloatingLazy.isInitialized()) {
                        notificationFloating.show(notifications)
                    }
                } else if (notificationFloatingLazy.isInitialized()) {
                    notificationFloating.update(notifications)
                }
            }
        }
        // Search
        lifecycleScope.launch(Dispatchers.Default) {
            searchEventBus.collect {
                automatePerformer.startInjection(it.task)
            }
        }
        // Pin pool
        lifecycleScope.launch(Dispatchers.Main) {
            pinPoolEventBus.collect {
                if (it.show) {
                    PinPoolFloating.start(gestureService, side = it.side)
                } else {
                    PinPoolFloating.finishIfShowing()
                }
            }
        }
        // Screen search
        lifecycleScope.launch(Dispatchers.Main) {
            screenSearchEventBus.collect {
                if (it.show) {
                    screenSearchFloating.show()
                } else if (screenSearchFloatingLazy.isInitialized()) {
                    screenSearchFloating.hide()
                }
            }
        }
        lifecycleScope.launch(Dispatchers.Main) {
            sideAppIndexEventBus.collect { side ->
                if (isTriggerActionAllowed()) openSideAppIndex(side, null)
            }
        }
        // Foreground app
        lifecycleScope.launch(Dispatchers.IO) {
            CurrentPackageProvider.currentPackageFlow.collect { foregroundPackage ->
                val packageName = foregroundPackage ?: return@collect
                Log.d(TAG, "Foreground application changed")
                freeTriggerFloating.checkTriggerPackage(packageName)
                if (packageName == context.packageName) return@collect
                val model = getAPPDao().findByPkg(pkg = packageName) ?: return@collect
                RecentAppsRecorder.recordApp(context, model)
                val notificationEnabled = !model.getState(APPModel.FLAG_NOTIFICATION_ICON_DISABLE)
                if (notificationEnabled || notificationFloatingLazy.isInitialized()) {
                    notificationFloating.enable = notificationEnabled
                }
            }
        }
    }

    private fun startColorPicker() {
        endAdjustment()
        if (gestureFeedbackFloatingLazy.isInitialized()) gestureFeedbackFloating.forceHide()
        val source = CurrentPackageProvider.currentPackageFlow.value
        pickerRequest = lifecycleScope.launch(Dispatchers.Main) {
            if (actionViewFloatingLazy.isInitialized()) {
                val wheel = actionViewFloating.actionView
                if (wheel.isAttachedToWindow && wheel.visibility == View.VISIBLE) {
                    if (!wheel.awaitOverlayDetach { actionViewFloating.hide() }) {
                        ToastHelper.showInUIThread(context, R.string.color_picker_window_busy)
                        return@launch
                    }
                    if (wheel.isAttachedToWindow) return@launch
                }
            }
            if (source == CurrentPackageProvider.currentPackageFlow.value && isTriggerActionAllowed()) {
                pointerFloating.showColorPicker()
            }
        }
    }

    private fun beginAdjustment(view: TriggerView, action: GestureActionType, event: MotionEvent) {
        // A pause or long press is synthesized by TriggerView. Its downTime is not the live stream's.
        val touch = triggerTouch?.takeIf { it.singlePointer && it.view === view && view.isShown } ?: return
        val pointerActive = pointerFloatingLazy.isInitialized() && pointerFloating.enable
        val wheelActive = actionViewFloatingLazy.isInitialized() &&
            actionViewFloating.actionView.workMode == ActionView.WorkMode.ACTIVE
        if (pointerActive || wheelActive) {
            val cancel = MotionEvent.obtain(event)
            try {
                cancel.action = MotionEvent.ACTION_CANCEL
                if (pointerActive) pointerFloating.pointerManger.onTouchEvent(cancel)
                if (wheelActive) actionViewFloating.forwardTriggerTouch(cancel)
            } finally {
                cancel.recycle()
            }
        }
        adjustmentTouch = touch
        view.addOnAttachStateChangeListener(adjustmentDetach)
        if (gestureFeedbackFloatingLazy.isInitialized()) gestureFeedbackFloating.forceHide()
        val target = if (action == GestureActionType.VOLUME_SLIDE) {
            AdjustmentTarget.MEDIA_VOLUME
        } else AdjustmentTarget.BRIGHTNESS
        adjustment.value.begin(target, touch.point.y)
        lifecycleScope.launch(Dispatchers.Main.immediate) {
            val disabled = context.settingsStore.readKey(KEY_DISABLE_ALL_WHEEL_VIBRATE, false)
            if (!disabled && adjustmentTouch === touch) VibratorUtils.vibrator(context, true)
        }
    }

    private fun forwardAdjustment(touch: TriggerTouch, view: TriggerView, event: MotionEvent) {
        if (!touch.matches(view, event)) return
        if (!isTriggerActionAllowed() || !view.isShown || event.pointerCount != 1 ||
            event.getPointerId(0) != touch.point.pointerId
        ) {
            endAdjustment()
            return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> adjustment.value.move(event.rawY)
            MotionEvent.ACTION_UP -> {
                adjustment.value.move(event.rawY)
                endAdjustment(commit = true)
            }
            MotionEvent.ACTION_CANCEL -> endAdjustment()
        }
    }

    private fun endAdjustment(commit: Boolean = false) {
        val touch = adjustmentTouch ?: return
        adjustmentTouch = null
        triggerTouch = null
        touch.view.removeOnAttachStateChangeListener(adjustmentDetach)
        if (commit) adjustment.value.finish() else adjustment.value.cancel()
    }

    private fun initTriggerTouchProxyCallBack(): TriggerCallBack =
        object : TriggerCallBack {
            private var actionExecuted = false

            suspend fun gestureIsEnable(
                gestureTypeEvent: GestureTypeEvent,
                triggerConfig: FreeTriggerConfig,
                currentActionType: GestureActionType
            ): Boolean {
                if (currentActionType != GestureActionType.NONE) return true

                gestureTypeEvent.let {
                    val rdAction =
                        triggerConfig.getGestureAction(it.toActionKey(GesturePhase.RD))
                    if (rdAction?.firstStageAction != GestureActionType.NONE) {
                        return true
                    }

                    val backAction =
                        triggerConfig.getGestureAction(it.toActionKey(GesturePhase.BACK))
                    if (backAction?.firstStageAction != GestureActionType.NONE) {
                        return true
                    }
                }
                return false
            }

            fun executeAction(
                triggerView: TriggerView,
                gestureType: GestureTypeEvent,
                event: MotionEvent,
                action: GestureActionItem?,
            ) {
                val triggerConfig = triggerView.triggerConfig
                val actionType = action?.firstStageAction ?: GestureActionType.SHOW_ACTION_VIEW
                val anchor = triggerView.screenAnchor(event)
                if (actionType == GestureActionType.CLICK_THROUGH) {
                    val target = CurrentPackageProvider.currentPackageFlow.value
                    val longPressTimeout = if (gestureType.type == GestureType.LONG_PRESS) {
                        ViewConfiguration.getLongPressTimeout().toLong()
                    } else null
                    lifecycleScope.launch(Dispatchers.Main.immediate) {
                        freeTriggerFloating.performClickThrough(triggerView, longPressTimeout) { duration ->
                            isTriggerActionAllowed() && CurrentPackageProvider.currentPackageFlow.value == target &&
                                gestureService.performClickAsync(anchor.x, anchor.y, duration)
                        }
                    }
                    return
                }

                val isShowActionView = actionType == GestureActionType.SHOW_ACTION_VIEW
                val wheelTouch = if (isShowActionView) actionViewFloating.actionView.wheelTouch else null
                val isMirror = triggerView.isMirror
                val startPoint = when {
                    !isShowActionView -> null
                    triggerConfig.getState(FreeTriggerConfig.FLAG_WHEEL_FOLLOW_TRIGGER_POINT) ->
                        triggerView.getTouchPointOnScreen(event)
                    else -> triggerView.getViewCenterPoint()
                }
                lifecycleScope.launch {
                    if (!isTriggerActionAllowed()) {
                        return@launch
                    }

                    context.settingsStore.readKey(KEY_MAIN_SHOW_VIBRATE, true)
                    val disableAllWheelVibrate =
                        context.settingsStore.readKey(KEY_DISABLE_ALL_WHEEL_VIBRATE, false)
                    val allowTriggerVibration = if (isShowActionView) {
                        false
                    } else {
                        !disableAllWheelVibrate
                    }
                    if (gestureType.type != GestureType.TOUCH &&
                        gestureType.phase == GesturePhase.TD &&
                        gestureIsEnable(gestureType, triggerConfig, actionType) &&
                        allowTriggerVibration
                    ) {
                        VibratorUtils.vibrator(context, true)
                    }

                    when (actionType) {
                        GestureActionType.NONE -> Unit

                        GestureActionType.SHOW_ACTION_VIEW -> {
                            val tag = action?.firstStageUri?.getQueryParameter("actionItemsTag")
                                ?: ActionConfig.DEFAULT_TAG
                            if (startPoint == null || wheelTouch == null) return@launch
                            actionViewFloating.showActionView(
                                tag,
                                startPoint.x,
                                startPoint.y,
                                triggerConfig,
                                isMirror,
                                gestureType,
                                wheelTouch,
                            )
                        }

                        GestureActionType.PAUSE_GESTURE -> {
                            ActionProxy(context, action?.firstStageLink ?: "")
                                .execute(sourceTriggerTag = triggerConfig.tag)
                        }

                        else -> {
                            ActionProxy(context, action?.firstStageLink ?: "")
                                .execute(anchor)
                        }
                    }
                }
            }

            private fun forwardPointerTouchIfNeeded(
                gestureTypeEvent: GestureTypeEvent,
                event: MotionEvent
            ) {
                if (gestureTypeEvent.type == GestureType.TOUCH) {
                    pointerFloating.pointerManger.onTouchEvent(event)
                }
            }

            private fun handleTouchGesture(
                triggerView: TriggerView,
                gestureTypeEvent: GestureTypeEvent,
                currentDirection: GestureType,
                event: MotionEvent
            ) {
                if (pointerFloatingLazy.isInitialized() && pointerFloating.enable) {
                    if (pointerFloating.triggerSide == null) {
                        val sw = triggerView.resources.displayMetrics.widthPixels
                        pointerFloating.triggerSide = if (event.rawX < sw / 2f) TriggerSide.LEFT else TriggerSide.RIGHT
                    }
                }
                pointerFloating.pointerManger.onTouchEvent(event)
                if (actionViewFloatingLazy.isInitialized() &&
                    actionViewFloating.actionView.workMode == ActionView.WorkMode.ACTIVE
                ) {
                    wheelOpenedSideIndex = false
                    actionViewFloating.forwardTriggerTouch(event)
                    if (wheelOpenedSideIndex) {
                        actionExecuted = true
                        return
                    }
                }
                if (triggerView.triggerConfig.getState(FreeTriggerConfig.FLAG_FEEDBACK)) {
                    gestureFeedbackFloating.onTouchEvent(event, triggerView.triggerConfig)
                    gestureFeedbackFloating.updatePredictedActions(
                        triggerView.triggerConfig,
                        gestureTypeEvent,
                        currentDirection
                    )
                }
            }

            private fun handleActionGesture(
                triggerView: TriggerView,
                gestureTypeEvent: GestureTypeEvent,
                currentDirection: GestureType,
                event: MotionEvent
            ) {
                if (triggerView.triggerConfig.getState(FreeTriggerConfig.FLAG_FEEDBACK)) {
                    gestureFeedbackFloating.updatePredictedActions(
                        triggerView.triggerConfig,
                        gestureTypeEvent,
                        currentDirection
                    )
                }
                if (!actionExecuted) {
                    val action = triggerView.triggerConfig.getGestureAction(gestureTypeEvent.toActionKey())
                    // A disabled press phase must leave a configured release phase eligible.
                    actionExecuted = action?.firstStageAction != GestureActionType.NONE
                    if (action != null && action.firstStageAction.isSlideAdjustment()) {
                        val delay = action.firstStageUri?.getQueryParameter(ACTION_DELAY_PARAMETER)
                        if (gestureTypeEvent.supportsSlideAdjustment() && parseActionDelayMs(delay) == 0L) {
                            beginAdjustment(triggerView, action.firstStageAction, event)
                        }
                        return
                    }
                    if (action?.firstStageAction == GestureActionType.SIDE_APP_INDEX) {
                        val anchor = triggerView.screenAnchor()
                        val link = action.firstStageLink ?: return
                        if (sideAppIndexOpensImmediately(link)) {
                            val touch = triggerTouch
                                ?.takeIf { it.view === triggerView && event.actionMasked != MotionEvent.ACTION_UP }
                            openSideAppIndex(anchor.side(), touch, anchorY = event.rawY)
                            if (actionViewFloatingLazy.isInitialized()) actionViewFloating.hide()
                        } else {
                            lifecycleScope.launch { ActionProxy(context, link).execute(anchor) }
                        }
                        return
                    }
                    executeAction(triggerView, gestureTypeEvent, event, action)
                }
            }

            override fun onGesture(
                triggerView: TriggerView,
                gestureTypeEvent: GestureTypeEvent,
                currentDirection: GestureType,
                event: MotionEvent
            ) {
                val isRawTouch = gestureTypeEvent.type == GestureType.TOUCH
                if (isRawTouch && event.actionMasked == MotionEvent.ACTION_DOWN) {
                    endAdjustment()
                    actionExecuted = false
                    if (sideIndexTouch?.view === triggerView) sideIndexTouch = null
                }
                adjustmentTouch?.let { touch ->
                    if (isRawTouch) forwardAdjustment(touch, triggerView, event)
                    return
                }
                if (sideIndexTouch?.view?.isAttachedToWindow == false) sideIndexTouch = null
                val owned = sideIndexTouch
                if (owned != null) {
                    if (isRawTouch) forwardSideIndexTouch(owned, triggerView, event)
                    return
                }
                if (isRawTouch) updateTriggerTouch(triggerView, event)
                if (!isTriggerActionAllowed()) {
                    forwardPointerTouchIfNeeded(gestureTypeEvent, event)
                    return
                }
                when (gestureTypeEvent.type) {
                    GestureType.TOUCH -> handleTouchGesture(
                        triggerView,
                        gestureTypeEvent,
                        currentDirection,
                        event
                    )

                    else -> handleActionGesture(
                        triggerView,
                        gestureTypeEvent,
                        currentDirection,
                        event
                    )
                }
            }

            private fun forwardSideIndexTouch(owned: TriggerTouch, view: TriggerView, event: MotionEvent) {
                if (!owned.matches(view, event)) return
                actionExecuted = true
                sideAppIndex.value.handleForwardedTouch(event)
                if (event.endsTouchStream) {
                    sideIndexTouch = null
                    triggerTouch = null
                }
            }
        }

    private fun updateTriggerTouch(view: TriggerView, event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            triggerTouch = TriggerTouch(
                view, event.downTime, view.screenAnchor().side(),
                ScreenTouch.from(event),
            )
            return
        }
        val touch = triggerTouch?.takeIf { it.matches(view, event) } ?: return
        triggerTouch = touch.point.update(event)?.let {
            touch.copy(point = it, singlePointer = touch.singlePointer && event.pointerCount == 1)
        }
    }

    private fun openSideAppIndex(
        side: String,
        touch: TriggerTouch?,
        nativeTouch: ScreenTouch? = null,
        anchorY: Float? = null,
    ) {
        sideIndexTouch = touch
        if (gestureFeedbackFloatingLazy.isInitialized()) gestureFeedbackFloating.forceHide()
        sideAppIndex.value.show(touch?.side ?: side, touch?.point ?: nativeTouch, anchorY)
    }

    private fun openSideAppIndexFromWheel(anchor: TriggerSide.Point, isUp: Boolean, nativeTouch: ScreenTouch?) {
        wheelOpenedSideIndex = true
        val touch = triggerTouch.takeIf { !isUp && nativeTouch == null }
        openSideAppIndex(anchor.side(), touch, nativeTouch, anchor.y)
    }

    private fun hideSideAppIndex() {
        sideIndexTouch = null
        if (sideAppIndex.isInitialized()) sideAppIndex.value.hide()
        if (actionViewFloatingLazy.isInitialized()) actionViewFloating.actionView.cancelNativeTouchHandoff()
    }

    fun onConfigurationChanged(newConfig: Configuration) {
        val diff = lastConfig.diff(newConfig)
        val nightChanged =
            (lastConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK) !=
                (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK)
        val orientationChanged =
            (diff and (ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE)) != 0 ||
                    lastConfig.orientation != newConfig.orientation
        lastConfig = Configuration(newConfig)

        if (orientationChanged) {
            endAdjustment()
            hideSideAppIndex()
            cancelPointerHoverInteraction()
            Log.d(TAG, "Screen orientation changed")
            PictureFloating.onOrientationChanged()
            if (notificationFloatingLazy.isInitialized()) {
                notificationFloating.onConfigurationChanged(newConfig)
            }
            lifecycleScope.launch {
                freeTriggerFloating.reloadTriggers()
                delay(100)
                freeTriggerFloating.checkTriggerOrientation(newConfig.orientation)
            }
            if (guidePreviewFloatingLazy.isInitialized()) guidePreviewFloating.refresh()
        }
        if (nightChanged) {
            Log.d(TAG, "UI mode changed")
            refreshOverlayThemes()
        }
    }

    fun refreshOverlayThemes() {
        freeTriggerFloating.refreshTriggerAppearance()
        if (sideAppIndex.isInitialized()) sideAppIndex.value.refreshTheme()
        if (guidePreviewFloatingLazy.isInitialized()) guidePreviewFloating.refresh()
        if (actionViewFloatingLazy.isInitialized()) actionViewFloating.refreshTheme()
        if (notificationFloatingLazy.isInitialized()) notificationFloating.refreshTheme()
        if (inspireFloatingLazy.isInitialized()) inspireFloating.refreshTheme()
        if (screenSearchFloatingLazy.isInitialized()) screenSearchFloating.refreshTheme()
        if (pointerFloatingLazy.isInitialized()) pointerFloating.refreshTheme()
        if (gestureFeedbackFloatingLazy.isInitialized()) gestureFeedbackFloating.refreshTheme()
        if (linkRadarFloatingLazy.isInitialized()) linkRadarFloating.refreshTheme()
        PictureFloating.refreshAllThemes()
    }

    fun onWindowStateChanged(event: AccessibilityEvent) {
        if (inspireFloatingLazy.isInitialized()) inspireFloating.onWindowEvent(event)
        if (pointerFloatingLazy.isInitialized()) pointerFloating.onWindowEvent(event)
        if (pointerLinks.active && (
                event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
                    (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                        event.packageName?.toString() != gestureService.packageName)
            )) {
            pointerLinks.invalidate()
            // Old screen coordinates must not consume a release after the page moves.
            if (linkRadarFloatingLazy.isInitialized()) linkRadarFloating.stopSession()
        }
        if (!automatePerformer.isTaskActive()) return
        val trustedWindowContext = CurrentPackageProvider.getTrustedWindowContext(event) ?: return
        val (packageName, className) = trustedWindowContext

        // Prevent missed detections
        automatePerformer.checkAndInject(
            currentPackage = packageName,
            currentActivity = className
        )
    }

    fun onAccessibilityInterrupted() {
        endAdjustment()
        hideSideAppIndex()
        cancelPointerHoverInteraction()
        if (inspireFloatingLazy.isInitialized()) inspireFloating.cancelLinkRadar()
    }

    fun cancelPointerHoverInteraction() {
        pickerRequest?.cancel()
        if (pointerFloatingLazy.isInitialized()) pointerFloating.cancelHoverInteraction()
        pointerLinks.invalidate()
        if (linkRadarFloatingLazy.isInitialized()) linkRadarFloating.stopSession()
    }

    fun inactiveAllFloating() = lifecycleScope.launch(Dispatchers.Main) {
        Log.d(TAG, "inactiveAllFloating: ")
        endAdjustment()
        cancelPointerHoverInteraction()
        freeTriggerFloating.disableAllTrigger()
        hideSideAppIndex()
        if (actionViewFloatingLazy.isInitialized()) actionViewFloating.hide()
        if (inspireFloatingLazy.isInitialized()) inspireFloating.hide()
        if (pointerFloatingLazy.isInitialized()) pointerFloating.hide()
        if (screenSearchFloatingLazy.isInitialized()) screenSearchFloating.hide()
        if (notificationFloatingLazy.isInitialized()) notificationFloating.enable = false
        if (linkRadarFloatingLazy.isInitialized()) linkRadarFloating.stopSession()
    }

    fun activeSomeFloating() = lifecycleScope.launch(Dispatchers.Main) {
        Log.d(TAG, "activeSomeFloating: ")
        if (notificationFloatingLazy.isInitialized()) notificationFloating.enable = true
        freeTriggerFloating.resetAllTriggerEnable()
    }

    fun inactiveTriggerFloating() = lifecycleScope.launch(Dispatchers.Main) {
        endAdjustment()
        freeTriggerFloating.disableAllTrigger()
    }

    fun activeTriggerFloating() = lifecycleScope.launch(Dispatchers.Main) {
        freeTriggerFloating.resetAllTriggerEnable()
    }

    fun setActionViewTouchEnabled(enabled: Boolean) {
        if (actionViewFloatingLazy.isInitialized()) actionViewFloating.setTouchEnabled(enabled)
    }

    fun setInteractionMode(mode: InteractionMode) {
        interactionMode = mode
        if (mode != InteractionMode.NORMAL) endAdjustment()
        if (mode != InteractionMode.NORMAL && gestureFeedbackFloatingLazy.isInitialized()) {
            gestureFeedbackFloating.forceHide()
        }
    }

    fun destroy() {
        pickerRequest?.cancel()
        endAdjustment()
        if (adjustment.isInitialized()) adjustment.value.destroy()
        hideSideAppIndex()
        pointerLinks.stop()
        interactionMode = InteractionMode.NORMAL
        freeTriggerFloating.destroy()
        if (guidePreviewFloatingLazy.isInitialized()) guidePreviewFloating.destroy()
        if (actionViewFloatingLazy.isInitialized()) actionViewFloating.destroy()
        if (gestureFeedbackFloatingLazy.isInitialized()) gestureFeedbackFloating.destroy()
        if (inspireFloatingLazy.isInitialized()) inspireFloating.destroy()
        if (pointerFloatingLazy.isInitialized()) pointerFloating.destroy()
        if (notificationFloatingLazy.isInitialized()) notificationFloating.destroy()
        if (screenSearchFloatingLazy.isInitialized()) screenSearchFloating.destroy()
        if (linkRadarFloatingLazy.isInitialized()) linkRadarFloating.destroy()
        PictureFloating.destroyAll()
        PinPoolFloating.finishIfShowing()
    }

    private fun isTriggerActionAllowed(): Boolean {
        return interactionMode == InteractionMode.NORMAL && GuidePreviewSession.current.value == null
    }

    companion object {
        const val TAG = "GestureManager"
        const val DEFAULT_PAUSE_GESTURE_SECONDS = 3
        const val MAX_PAUSE_GESTURE_SECONDS = 24 * 60 * 60
    }
}

private fun TriggerSide.Point.side(): String =
    if (x < width / 2f) TriggerSide.LEFT else TriggerSide.RIGHT

private fun TriggerView.screenAnchor(event: MotionEvent? = null): TriggerSide.Point {
    val displayMetrics = resources.displayMetrics
    val sw = displayMetrics.widthPixels
    val sh = displayMetrics.heightPixels
    return if (event != null) {
        TriggerSide.Point(event.rawX, sw, event.rawY, sh)
    } else {
        val center = getViewCenterPoint()
        TriggerSide.Point(center.x, sw, center.y, sh)
    }
}
