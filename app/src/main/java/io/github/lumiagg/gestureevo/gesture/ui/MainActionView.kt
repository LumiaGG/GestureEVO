package io.github.lumiagg.gestureevo.gesture.ui

import io.github.lumiagg.gestureevo.utils.ScreenTouch

import io.github.lumiagg.gestureevo.databinding.GestureActionConfigPromptViewBinding
import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.util.Log
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import androidx.constraintlayout.utils.widget.ImageFilterView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.animation.doOnEnd
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import io.github.lumiagg.gestureevo.utils.RadialOverlayBackground
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.gesture.config.ActionConfig
import io.github.lumiagg.gestureevo.gesture.config.GestureActionItem
import io.github.lumiagg.gestureevo.ui.ActionTextMenuItem
import io.github.lumiagg.gestureevo.gesture.config.IconType
import io.github.lumiagg.gestureevo.settings.AppearanceSettingsActivity.Companion.KEY_WHEEL_BACKGROUND_COLOR
import io.github.lumiagg.gestureevo.utils.DynamicColorUtils
import io.github.lumiagg.gestureevo.utils.VibratorUtils
import io.github.lumiagg.gestureevo.utils.dp2px
import io.github.lumiagg.gestureevo.utils.postOnMain
import io.github.lumiagg.gestureevo.utils.readKey
import io.github.lumiagg.gestureevo.utils.settingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max


class MainActionView : ActionView {
    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet) : super(context, attrs)
    constructor(context: Context, attrs: AttributeSet, defStyleAttr: Int) : super(
        context,
        attrs,
        defStyleAttr
    )

    companion object {
        const val TAG = "MainActionView"
    }

    private enum class ConfigTarget {
        MAIN, SUB
    }

    private val configPromptView = ConfigPromptView()
    val subActionView = SubActionView(context)
    private val itemMenuOverlay = ActionItemMenuOverlay(this)
    private val selectedIconManager = SelectedIconManager()
    private val dragItemAction = DragItemAction()
    private val selectItemAction = SelectItemAction()
    internal var wheelTouch = WheelTouch()
        private set
    private var pendingLayout: CompletableDeferred<Boolean>? = null
    private val moveItemAction = MoveItemAction()
    var statusCallback = object : StatusCallback {}
    var backgroundBlurCallback: (Boolean) -> Unit = {}
    var onHideRequestedCallback: () -> Unit = {}
    var onHiddenCallback: () -> Unit = {}
    var keepBackgroundBlurOnNextHide = false
    internal var keepGuidePreviewVisible = false
    private var wheelBackgroundColor = DynamicColorUtils.surfaceContainerHighestColor
    private var wheelBackgroundFollowsTheme = true
    private var latestShowAnimEnabled = true
    private var itemVisibilityAnimator: ValueAnimator? = null
    private val dragTouchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val dragLongPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private var configTarget = ConfigTarget.MAIN
    private var guideSourceConfig: ActionConfig? = null
    private var guideFittedConfig: ActionConfig? = null

    private val isConfigMode: Boolean
        get() = workMode.isConfig

    private val isSubConfigMode: Boolean
        get() = isConfigMode && configTarget == ConfigTarget.SUB

    override var workMode = WorkMode.ACTIVE
        set(value) {
            configTarget = if (value.targetsSubConfig) ConfigTarget.SUB else ConfigTarget.MAIN
            field = if (value.isActive) WorkMode.ACTIVE else WorkMode.CONFIG_MAIN
            resetModeDependentUi()
            refreshItemState()
        }

    init {
        visibility = GONE
        selectedIconManager.initSelectedHintIcon()
        initSubActionView()
    }

    private fun resetModeDependentUi() {
        itemMenuOverlay.hide()
        subActionView.hideItemMenu()
        syncSubActionWorkMode()
        updateConfigPromptVisibility()
    }

    private fun syncSubActionWorkMode(isSubVisible: Boolean = subActionView.isShowing) {
        subActionView.workMode = when {
            !isConfigMode -> WorkMode.ACTIVE
            isSubVisible -> WorkMode.CONFIG_SUB
            else -> WorkMode.CONFIG_MAIN
        }
    }

    private fun updateConfigPromptVisibility() {
        if (isConfigMode) {
            configPromptView.showMovePrompt()
        } else {
            configPromptView.hidePrompt()
        }
    }

    fun prepareSubActionViewForDisplay() {
        syncSubActionWorkMode(isSubVisible = true)
    }

    private fun buildItemView(): RoundImageTextView {
        val item = obtainView()
        val layoutParams = LayoutParams(
            config.itemDiameter.toInt(),
            config.itemDiameter.toInt()
        )
        item.elevation = 10F
        item.applyWheelStyle(config)
        item.layoutParams = layoutParams
        item.setText(context.getString(R.string.action_icon_placeholder))
        return item
    }

    fun setModeList(itemList: List<GestureActionItem>) {
        modelList = ArrayList<ModelItem>().apply {
            itemList.forEach {
                val view = buildItemView()
                val modelItem = ModelItem(
                    view = view,
                    model = it,
                    type = if (it.iconType == IconType.INVISIBLE) ItemType.INVISIBLE else ItemType.NORMAL
                )
                setIcon(modelItem)
                add(modelItem)
            }
            val item = buildItemView()
            item.setOnClickListener {
                statusCallback.onAddItem(ActionViewType.MAIN, state.itemsTag)
            }
            item.setImage(R.drawable.baseline_add_24)
            val modelItem = ModelItem(
                view = item,
                model = GestureActionItem(),
                type = ItemType.WHITEBOARD
            )
            add(modelItem)
        }
    }

    private fun initSubActionView() {
        subActionView.configPromptView = configPromptView
        subActionView.menuLayerCallback = object : SubActionView.MenuLayerCallback {
            override fun onMenuShown() {
                bringChildToFront(subActionView)
                subActionView.elevation = 1000f
                subActionView.translationZ = 1000f
            }

            override fun onMenuHidden() {
                subActionView.elevation = 30f
                subActionView.translationZ = 0f
                configPromptView.bringToFront()
            }
        }
        val layoutParams = LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.MATCH_PARENT
        )
        subActionView.elevation = 30F
        subActionView.visibility = GONE
        subActionView.statusCallback = object : SubActionView.StatusCallback {
            override fun onShow(attachView: View?) {
                itemMenuOverlay.hide()
                itemVisibility(false, attachView)
                if (isSubConfigMode) {
                    configPromptView.showMovePrompt()
                }
            }

            override fun onHide() {
                if (isSubConfigMode) {
                    configTarget = ConfigTarget.MAIN
                }
                syncSubActionWorkMode(isSubVisible = false)
                updateConfigPromptVisibility()
                itemVisibility(true)
            }

            override fun onDragCompleted(tag: String, itemList: ArrayList<ModelItem>) {
                statusCallback.onDragCompleted(tag, itemList)
            }

            override fun onRemovedItem(tag: String, itemList: ArrayList<ModelItem>) {
                statusCallback.onRemovedItem(tag, itemList)
            }

            override fun onAddItem(tag: String) {
                statusCallback.onAddItem(ActionViewType.SUB, tag)
            }

            override fun onEditItem(source: ActionViewType, tag: String, item: GestureActionItem) {
                statusCallback.onEditItem(ActionViewType.SUB, tag, item)
            }

            override fun executeAction(
                modelItem: ModelItem,
                isPress: Boolean,
                isUp: Boolean
            ): Boolean {
                val consumed = statusCallback.executeAction(modelItem, isPress, isUp)
                if (consumed) {
                    selectItemAction.actionExecuted = true
                    hide()
                }
                return consumed
            }

            override fun onSelectChanged(modelItem: ModelItem?) {
                selectedIconManager.updateSelectedIconView(modelItem)
            }
        }
        addView(subActionView, layoutParams)
    }

    private fun distributeItemsInRing(animate: Boolean = false) {
        if (config.rectangleLayoutEnabled) {
            ringsFlatten.clear()
            ringsFlatten.addAll(buildGridPositions(modelList.size))
            applyRingItemPosition(animate)
            return
        }
        val rings: ArrayList<Ring> = ArrayList()
        var ringRadius = config.initRadius
        var remainItem = modelList.size - 1
        var reverse = false
        for (i in 0 until 10) {
            if (remainItem <= 0) {
                break
            }
            val ring = Ring(
                state.startAngle,
                state.sweepAngle,
                radius = ringRadius,
                itemDiameter = config.itemDiameter,
                reverse = reverse,
                itemWarpOffset = config.itemWarpOffset
            )
            rings.add(ring)
            reverse = !reverse
            remainItem -= ring.items.size
            ringRadius += (config.itemDiameter * 1.3).toFloat()
        }

        ringsFlatten.clear()
        ringsFlatten.add(
            RingItem(
                state.centerX - (if (config.rectangleLayoutEnabled) config.itemDiameter else config.initRadius) / 2,
                state.centerY - (if (config.rectangleLayoutEnabled) config.itemDiameter else config.initRadius) / 2
            )
        )

        rings.forEach {
            if (state.mirror) {
                it.items.reverse()
            }
            it.items.forEach { item ->
                item.x += state.centerX - config.itemDiameter / 2
                item.y += state.centerY - config.itemDiameter / 2
                ringsFlatten.add(item)
            }
        }

        applyRingItemPosition(animate)
    }

    fun calculateMaxOuterRadius(): Pair<Float, Int> {
        if (config.rectangleLayoutEnabled) {
            val columns = config.rectangleColumns.coerceAtLeast(1)
            val rows = ((modelList.size + columns - 1) / columns).coerceAtLeast(1)
            val cellSize = config.itemDiameter + config.itemWarpOffset
            val gridWidth =
                if (columns == 1) config.itemDiameter else config.itemDiameter + (columns - 1) * cellSize
            val gridHeight =
                if (rows == 1) config.itemDiameter else config.itemDiameter + (rows - 1) * cellSize
            val maxDimension = max(gridWidth, gridHeight)
            return Pair(maxDimension, rows)
        }
        return quarterWheelOuterRadius(modelList.size, config.initRadius, config.itemDiameter, config.itemWarpOffset)
    }

    fun touchInMinRadius(touchX: Float, touchY: Float): Boolean {
        if (config.rectangleLayoutEnabled) return false
        val centerX = state.centerX.toFloat()
        val centerY = state.centerY.toFloat()
        val distance = twoPointDis(touchX, touchY, centerX, centerY)
        val innerRingRadius = config.initRadius
        return distance <= (innerRingRadius)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val handoff = nativeTouchHandoff
        if (handoff != null) {
            nativeTouch = nativeTouch?.update(event)
            handoff(event)
            if (nativeTouch == null) cancelNativeTouchHandoff()
            return true
        }
        if (!capturesNativeWheelTouch || workMode != WorkMode.ACTIVE || isConfigMode) {
            return super.dispatchTouchEvent(event)
        }
        nativeTouch = if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            ScreenTouch.from(event)
        } else {
            nativeTouch?.update(event)
        }
        isCancellingNativeTouch = event.actionMasked == MotionEvent.ACTION_CANCEL
        try {
            return super.dispatchTouchEvent(event) || event.actionMasked == MotionEvent.ACTION_DOWN
        } finally {
            isCancellingNativeTouch = false
        }
    }

    internal var capturesNativeWheelTouch = false
    internal var nativeTouch: ScreenTouch? = null
        private set
    internal var isCancellingNativeTouch = false
        private set
    private var nativeTouchHandoff: ((MotionEvent) -> Unit)? = null

    internal fun holdNativeTouch(forward: (MotionEvent) -> Unit) {
        nativeTouchHandoff = forward
    }

    internal fun cancelNativeTouchHandoff() {
        nativeTouch = null
        if (nativeTouchHandoff == null) return
        nativeTouchHandoff = null
        hide()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Only DOWN event is dispatched to child views
        when {
            !isConfigMode -> {
                subActionView.onTouchEvent(event)
                selectItemAction.onTouchEvent(event)
            }

            isSubConfigMode -> {
                subActionView.onTouchEvent(event)
                selectItemAction.onTouchEvent(event)
                moveItemAction.onTouchEvent(event)
            }

            subActionView.isShowing -> {
                subActionView.onTouchEvent(event)
            }

            else -> {
                dragItemAction.onTouchEvent(event)
                moveItemAction.onTouchEvent(event)
            }
        }
        return false
    }

    private fun refreshItemState() {
        val hideCenterItem = !isConfigMode && !config.rectangleLayoutEnabled
        modelList.firstOrNull()?.view?.visibility =
            if (hideCenterItem) INVISIBLE else VISIBLE
        modelList.forEachIndexed { index, it ->
            if (index == 0) {
                val targetSize = if (config.rectangleLayoutEnabled) {
                    config.itemDiameter
                } else {
                    config.initRadius
                }
                dragItemAction.updateItemSize(it, targetSize, showAnim = false)
            }

            it.view.setIsSelected(false)

            if (it.type == ItemType.WHITEBOARD)
                it.view.visibility = if (isConfigMode) VISIBLE else GONE

            if (it.type == ItemType.INVISIBLE)
                it.view.visibility = if (isConfigMode) VISIBLE else GONE
        }
    }

    fun relayoutConfigView() {
        configPromptView.relayout()
        dragItemAction.updateRingItemsSize(false)
    }

    internal fun layoutGuidePreview() {
        cancelWheelAnimation()
        visibility = VISIBLE
        alpha = 1f
        distributeItemsInRing()
        refreshItemState()
        background = null
        configPromptView.hidePrompt()
        clearViewBoundsCache()
    }

    internal fun fitGuideWheelToScreen(screenBounds: Rect) {
        val viewWidth = screenBounds.width()
        val viewHeight = screenBounds.height()
        if (viewWidth <= 2 || viewHeight <= 2 || modelList.isEmpty()) return
        val source = if (config === guideFittedConfig) guideSourceConfig ?: config else config
        config = source
        guideSourceConfig = source
        updateGuideWheelItemSizes()
        distributeItemsInRing()
        val sizes = { modelList.map { it.view.layoutParams.width } }
        var bounds = guideWheelBounds(ringsFlatten, sizes())
        val scale = guideWheelScale(bounds, viewWidth, viewHeight)
        if (scale < 1f) {
            // Keep the persisted configuration intact; only the display geometry is fitted.
            config = source.copy().apply {
                itemDiameter = source.itemDiameter * scale
                initRadius = source.initRadius * scale
                itemWarpOffset = source.itemWarpOffset * scale
                iconPadding = source.iconPadding * scale
                iconCornerRadius = source.iconCornerRadius * scale
            }
            updateGuideWheelItemSizes()
            distributeItemsInRing()
            bounds = guideWheelBounds(ringsFlatten, sizes())
        }
        guideFittedConfig = config
        val (centerX, centerY) = guideWheelCenter(
            bounds.relativeTo(state.centerX, state.centerY), viewWidth, viewHeight,
            state.centerX - screenBounds.left, state.centerY - screenBounds.top
        )
        state.centerX = centerX + screenBounds.left
        state.centerY = centerY + screenBounds.top
        distributeItemsInRing()
        clearViewBoundsCache()
    }

    internal fun restoreGuideWheelScreenFit() {
        if (config === guideFittedConfig) {
            guideSourceConfig?.let { config = it }
            updateGuideWheelItemSizes()
        }
        guideSourceConfig = null
        guideFittedConfig = null
    }

    private fun updateGuideWheelItemSizes() {
        dragItemAction.updateRingItemsSize(showAnim = false)
        modelList.forEach {
            it.view.applyWheelStyle(config)
        }
    }

    internal suspend fun show(
        showAnim: Boolean = true,
        gestureType: GestureTypeEvent? = null,
        touch: WheelTouch? = null,
        onLayoutComplete: (() -> Unit)? = null
    ) = withContext(Dispatchers.Main.immediate) {
        try {
            val interrupted = prepareWheelShow()
            cancelPositionAnimation()
            itemMenuOverlay.hide()
            subActionView.hideItemMenu()
            // A preloaded wheel may have been hidden when the palette changed.
            refreshTheme()
            latestShowAnimEnabled = showAnim
            subActionView.motionEnabled = showAnim || isConfigMode
            visibility = VISIBLE
            Log.d(TAG, "show: ")
            if (!awaitWheelLayout()) return@withContext
            onLayoutComplete?.invoke()
            distributeItemsInRing()
            playShowAnim(showAnim, interrupted)
            val color = resolveWheelBackgroundColor()
            if (touch != null && !touch.canShow(wheelTouch)) return@withContext
            applyWheelBackgroundColor(color)
            if (gestureType != null && selectItemAction.finishEarlyRelease(gestureType)) {
                return@withContext
            }
            refreshItemState()
            backgroundBlurCallback.invoke(true)
            clearViewBoundsCache()
        } catch (e: CancellationException) {
            // Avoid leaving a transparent, visible view if show() is cancelled.
            cancelWheelAnimation()
            visibility = GONE
            alpha = 1F
            backgroundBlurCallback.invoke(false)
            clearViewBoundsCache()
            throw e
        }
    }

    private suspend fun awaitWheelLayout(): Boolean {
        pendingLayout?.complete(false)
        val ready = CompletableDeferred<Boolean>()
        pendingLayout = ready
        val listener = OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> ready.complete(true) }
        addOnLayoutChangeListener(listener)
        requestLayout()
        return try {
            ready.await()
        } finally {
            removeOnLayoutChangeListener(listener)
            if (pendingLayout === ready) pendingLayout = null
        }
    }

    fun hide(force: Boolean = false) {
        postOnMain {
            if (keepGuidePreviewVisible) return@postOnMain
            if (!force && isConfigMode) return@postOnMain
            val hadPendingLayout = pendingLayout != null
            pendingLayout?.complete(false)
            onHideRequestedCallback.invoke()
            val keepBackgroundBlur = keepBackgroundBlurOnNextHide
            keepBackgroundBlurOnNextHide = false
            cancelPositionAnimation()
            itemMenuOverlay.hide()
            subActionView.hideItemMenu()
            subActionView.hideShrink()
            if (nativeTouchHandoff != null) {
                // Keep the window attached until Android finishes the stream it owns.
                cancelWheelAnimation()
                animate().cancel()
                alpha = 0f
                backgroundBlurCallback.invoke(false)
                return@postOnMain
            }
            nativeTouch = null
            if (isVisible) {
                if (!keepBackgroundBlur) {
                    backgroundBlurCallback.invoke(false)
                }
                playHideAnim(enabled = latestShowAnimEnabled && !hadPendingLayout)
            } else {
                onHiddenCallback.invoke()
            }
        }
    }

    fun release() {
        pendingLayout?.complete(false)
        nativeTouch = null
        nativeTouchHandoff = null
        cancelWheelAnimation()
        cancelPositionAnimation()
        animate().cancel()
        itemMenuOverlay.hide()
        subActionView.hideItemMenu()
        subActionView.hideShrink()
        resetItemAnimations()
        keepBackgroundBlurOnNextHide = false
        visibility = GONE
        alpha = 1F
        clearViewBoundsCache()
    }

    override fun onHideAnimationCompleted() {
        resetItemAnimations()
        super.onHideAnimationCompleted()
        onHiddenCallback.invoke()
    }

    override fun onDetachedFromWindow() {
        pendingLayout?.complete(false)
        resetItemAnimations()
        super.onDetachedFromWindow()
    }

    private fun resetItemAnimations() {
        itemVisibilityAnimator?.cancel()
        itemVisibilityAnimator = null
        selectedIconManager.reset()
    }

    private fun itemVisibility(isVisible: Boolean, skipView: View? = null) {
        itemVisibilityAnimator?.cancel()
        val target = if (isVisible) 1f else 0.3f
        if (!subActionView.motionEnabled) {
            modelList.forEach { it.view.alpha = if (it.view === skipView) 1f else target }
            return
        }
        val views = Array(modelList.size) { modelList[it].view }
        val start = FloatArray(views.size) { views[it].alpha }
        val animator = ValueAnimator.ofFloat(0f, 1f)
        itemVisibilityAnimator = animator
        animator.duration = 150
        animator.interpolator = LinearInterpolator()
        animator.addUpdateListener {
            val progress = it.animatedFraction
            for (index in views.indices) {
                val view = views[index]
                val end = if (view === skipView) 1f else target
                view.alpha = start[index] + (end - start[index]) * progress
            }
        }
        animator.doOnEnd { if (itemVisibilityAnimator === it) itemVisibilityAnimator = null }
        animator.start()
    }

    override fun refreshTheme() {
        super.refreshTheme()
        itemMenuOverlay.refreshTheme()
        selectedIconManager.selectedIconView.refreshTheme()
        subActionView.refreshTheme()
    }

    fun applyWheelBackgroundColor(color: Int, followsTheme: Boolean = wheelBackgroundFollowsTheme) {
        wheelBackgroundFollowsTheme = followsTheme
        wheelBackgroundColor = color
        updateBackgroundGradient()
    }

    fun refreshWheelBackgroundForTheme() {
        if (!wheelBackgroundFollowsTheme) return
        applyWheelBackgroundColor(DynamicColorUtils.surfaceContainerHighestColor, followsTheme = true)
    }

    fun updateBackgroundGradient() {
        val center = state
        background = RadialOverlayBackground().apply {
            setTintColor(wheelBackgroundColor)
            position(width, height, center.centerX.toFloat(), center.centerY.toFloat())
        }
    }

    private suspend fun resolveWheelBackgroundColor(): Int = withContext(Dispatchers.IO) {
        val savedColor = context.settingsStore.readKey(KEY_WHEEL_BACKGROUND_COLOR, 0)
        wheelBackgroundFollowsTheme = savedColor == 0
        if (savedColor != 0) savedColor else DynamicColorUtils.surfaceContainerHighestColor
    }

    fun relayoutSelectedIcon(downY: Float = height.toFloat(), enable: Boolean = true) {
        selectedIconManager.relayoutSelectedIcon(downY, enable)
    }

    private fun showMainItemMenu(modelItem: ModelItem) {
        if (modelItem.type == ItemType.WHITEBOARD) return
        itemMenuOverlay.show(
            modelItem.view,
            listOf(
                ActionTextMenuItem(context.getString(R.string.action_view_item_menu_edit)) {
                    statusCallback.onEditItem(ActionViewType.MAIN, state.itemsTag, modelItem.model)
                },
                ActionTextMenuItem(
                    context.getString(R.string.action_view_item_menu_delete),
                    destructive = true
                ) {
                    removeMainItem(modelItem)
                },
                ActionTextMenuItem(context.getString(R.string.action_view_item_menu_submenu)) {
                    openSubMenuConfig(modelItem)
                }
            )
        )
    }

    private fun removeMainItem(modelItem: ModelItem) {
        removeView(modelItem.view)
        modelList.remove(modelItem)
        distributeItemsInRing(animate = true)
        refreshItemState()
        clearViewBoundsCache()
        statusCallback.onRemovedItem(state.itemsTag, modelList)
    }

    private fun openSubMenuConfig(modelItem: ModelItem) {
        if (!isConfigMode) return
        configTarget = ConfigTarget.SUB
        prepareSubActionViewForDisplay()
        statusCallback.onShowSubView(modelItem)
    }

    inner class DragItemAction {
        private var draggedModelItem: ModelItem? = null
        private var dragOuted = false
        private var draggedIndex = -1
        private var draggedCenterItemChangedSize = false
        private var longPressTriggered = false
        private var longPressRunnable: Runnable? = null
        private var lastX = 0f
        private var lastY = 0f
        private var firstX = 0f
        private var firstY = 0f
        private var downTime = 0L

        fun onTouchEvent(event: MotionEvent) {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> handleActionDown(event)
                MotionEvent.ACTION_MOVE -> handleActionMove(event)
                MotionEvent.ACTION_UP -> handleActionUp(event)
                MotionEvent.ACTION_CANCEL -> handleActionCancel()
            }
        }

        private fun handleActionDown(event: MotionEvent) {
            if (itemMenuOverlay.dismissIfOutside(event.x, event.y)) {
                return
            }
            if (configPromptView.withinCenterView(event.x, event.y)) {
                return
            }

            draggedModelItem = findChildViewUnder(event.x, event.y)
            if (draggedModelItem != null) {
                draggedIndex = modelList.indexOf(draggedModelItem)
                lastX = event.x
                lastY = event.y
                firstX = lastX
                firstY = lastY
                downTime = System.currentTimeMillis()
                longPressTriggered = false
                scheduleLongPress()
            }
        }

        private fun handleActionMove(event: MotionEvent) {
            if (draggedModelItem?.type == ItemType.WHITEBOARD) return

            val deltaX = event.x - lastX
            val deltaY = event.y - lastY
            lastX = event.x
            lastY = event.y

            if (!dragOuted) {
                if (!longPressTriggered) {
                    return
                }
                startDragging()
            }

            draggedModelItem?.view?.let { it.translationX += deltaX }
            draggedModelItem?.view?.let { it.translationY += deltaY }
            clearViewBoundsCache()
            invalidate()
        }

        private fun handleActionUp(event: MotionEvent) {
            cancelLongPress()
            val shouldAnimate = dragOuted
            Log.d(TAG, "handleActionUp: draggedModelItem:${draggedModelItem?.type}")
            if (draggedModelItem?.type == ItemType.WHITEBOARD) {
                findChildViewUnder(event.x, event.y).let {
                    if (it?.type == ItemType.WHITEBOARD)
                        it.view.performClick()
                }
            } else if (draggedModelItem != null && draggedModelItem?.type != ItemType.WHITEBOARD) {
                if (!dragOuted && isTap(event)) {
                    draggedModelItem?.let { showMainItemMenu(it) }
                } else if (dragOuted) {
                    val targetIndex = findDragInsertionIndex(event.x, event.y)
                    dragInItem(draggedModelItem, if (targetIndex >= 0) targetIndex else draggedIndex)
                }
            }
            restoreDraggedItemIfMissing(draggedModelItem, dragOuted, draggedIndex)
            configPromptView.showMovePrompt()
            dragOuted = false
            draggedModelItem = null
            draggedCenterItemChangedSize = false
            draggedIndex = -1
            longPressTriggered = false

            updateRingItemsSize()
            distributeItemsInRing(animate = shouldAnimate)
            clearViewBoundsCache()

            statusCallback.onDragCompleted(state.itemsTag, modelList)
        }

        private fun handleActionCancel() {
            cancelLongPress()
            val shouldAnimate = dragOuted
            if (draggedModelItem != null && dragOuted) {
                dragInItem(draggedModelItem, draggedIndex)
            }
            restoreDraggedItemIfMissing(draggedModelItem, dragOuted, draggedIndex)
            dragOuted = false
            draggedModelItem = null
            draggedCenterItemChangedSize = false
            draggedIndex = -1
            longPressTriggered = false
            updateRingItemsSize()
            distributeItemsInRing(animate = shouldAnimate)
            clearViewBoundsCache()
        }

        private fun scheduleLongPress() {
            val modelItem = draggedModelItem ?: return
            if (modelItem.type == ItemType.WHITEBOARD) return
            cancelLongPress()
            longPressRunnable = Runnable {
                if (draggedModelItem == modelItem && !dragOuted) {
                    longPressTriggered = true
                    startDragging()
                }
            }.also {
                postDelayed(it, dragLongPressTimeout)
            }
        }

        private fun cancelLongPress() {
            longPressRunnable?.let { removeCallbacks(it) }
            longPressRunnable = null
        }

        private fun startDragging() {
            if (dragOuted || draggedModelItem == null) return
            cancelPositionAnimation()
            itemMenuOverlay.hide()
            dragOuted = true
            VibratorUtils.vibrator(context, false)
            configPromptView.showMovePrompt()
            if (!config.rectangleLayoutEnabled &&
                draggedIndex == 0 &&
                !draggedCenterItemChangedSize
            ) {
                draggedCenterItemChangedSize = true
                draggedModelItem?.view?.let { it.translationX += config.initRadius / 2 }
                draggedModelItem?.view?.let { it.translationY += config.initRadius / 2 }
            }
            dragOutItem(draggedModelItem)
            updateRingItemsSize()
            distributeItemsInRing(animate = true)
        }

        private fun findDragInsertionIndex(x: Float, y: Float): Int {
            findChildViewUnder(x, y)?.let { targetItem ->
                if (targetItem in modelList) {
                    return modelList.indexOf(targetItem)
                }
            }

            val whiteboardIndex = modelList.indexOfFirst { it.type == ItemType.WHITEBOARD }
            val maxInsertIndex = if (whiteboardIndex >= 0) whiteboardIndex else modelList.lastIndex
            return findNearestInsertionIndex(
                x = x,
                y = y,
                positions = ringsFlatten,
                maxInsertIndex = maxInsertIndex
            ) { index ->
                if (!config.rectangleLayoutEnabled && index == 0) config.initRadius else config.itemDiameter
            }
        }

        private fun isTap(event: MotionEvent): Boolean {
            val tapThreshold = max(dragTouchSlop * 2, config.itemDiameter * 0.2f)
            return twoPointDis(firstX, firstY, event.x, event.y) <= tapThreshold &&
                    System.currentTimeMillis() - downTime < dragLongPressTimeout
        }

        fun updateItemSize(modelItem: ModelItem, newSize: Float, showAnim: Boolean) {
            val view = modelItem.view
            val target = newSize.toInt()
            val oldSize = view.layoutParams.width
            if (target == oldSize && (showAnim || view.scaleX == 1f)) return
            val displayedSize = oldSize * view.scaleX
            view.animate().cancel()
            if (target != oldSize) {
                view.updateLayoutParams {
                    width = target
                    height = target
                }
            }
            // Keep the final hit box stable while the center item changes size during a drag.
            val scale = if (showAnim && target > 0) displayedSize / target else 1f
            view.scaleX = scale
            view.scaleY = scale
            if (scale != 1f) {
                view.animate().scaleX(1f).scaleY(1f).setInterpolator(LinearInterpolator()).setDuration(150).start()
            }
        }

        fun updateRingItemsSize(showAnim: Boolean = true) {
            if (draggedModelItem != null) {
                updateItemSize(draggedModelItem!!, config.itemDiameter, showAnim)
            }
            for ((index, modelItem) in modelList.withIndex()) {
                val newSize = if (config.rectangleLayoutEnabled) {
                    config.itemDiameter
                } else if (index == 0) {
                    config.initRadius
                } else {
                    config.itemDiameter
                }
                updateItemSize(modelItem, newSize, showAnim)
            }
        }

    }

    /*
    // Note: SelectItemAction touch events usually come from trigger area; do not rely directly on event.x/y
     */
    inner class SelectItemAction {
        private var selectedModelItem: ModelItem? = null
        private var isPress = false
        var actionExecuted = false
        private val longPress = Runnable {
            val item = selectedModelItem ?: return@Runnable
            if (!wheelTouch.isActive || actionExecuted || !isShown) return@Runnable
            isPress = true
            if (!disableAllWheelVibrate) VibratorUtils.vibrator(context, true)
            if (executeAction(isPress, isUp = false)) {
                hideView()
            } else {
                statusCallback.onShowSubView(item)
            }
        }

        fun onTouchEvent(event: MotionEvent) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> handleActionDown(event)
                MotionEvent.ACTION_MOVE -> handleActionMove(event)
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                    removeCallbacks(longPress)
                    wheelTouch.finish(event.actionMasked, ScreenTouch.from(event))
                    if (wheelTouch.isCancelled) {
                        clearSelection()
                        if (isVisible) hide()
                    } else if (isShown && !isHiding && !actionExecuted && pendingLayout == null) {
                        wheelTouch.takeRelease()?.let(::handleActionUp)
                    }
                }
            }
        }

        fun startNewTouch() {
            removeCallbacks(longPress)
            wheelTouch = WheelTouch()
            actionExecuted = false
            isPress = false
            selectedModelItem?.view?.setIsSelected(false)
            selectedModelItem = null
            subActionView.startNewTouch()
        }

        private fun handleActionDown(event: MotionEvent) {
            if (itemMenuOverlay.dismissIfOutside(event.rawX, event.rawY)) {
                return
            }
            startNewTouch()
            handleActionMove(event)
        }

        private fun handleActionMove(event: MotionEvent) {
            if (!wheelTouch.isActive || !isShown || isHiding || subActionView.isShown || actionExecuted) return

            val modelItem = findChildViewUnder(event.rawX, event.rawY)?.let {
                if (!isConfigMode && it.type == ItemType.INVISIBLE) null else it
            }
            if (modelItem === selectedModelItem) return
            if (modelItem?.type == ItemType.WHITEBOARD) return

            removeCallbacks(longPress)
            selectedModelItem?.view?.setIsSelected(false)
            selectedModelItem = modelItem
            isPress = false

            selectedIconManager.updateSelectedIconView(selectedModelItem)

            if (!isConfigMode && selectedModelItem != null) {
                postDelayed(longPress, 500)
            }

            selectedModelItem?.let {
                it.view.setIsSelected(true)
                if (!disableAllWheelVibrate &&
                    (config.rectangleLayoutEnabled || modelItem != modelList.first())
                ) {
                    VibratorUtils.vibrator(context, false)
                }
                if (executeAction(isPress, isUp = false)) {
                    hideView()
                }
            }
        }

        private fun handleActionUp(point: ScreenTouch) {
            if (isSubConfigMode && !subActionView.isShown) {
                selectedModelItem?.let {
                    showMainItemMenu(it)
                }
                clearSelection()
                return
            }
            statusCallback.onSelectedCompleted(selectedModelItem, point.x, point.y, isPress)
            executeAction(isPress, isUp = true)
            hideView()
        }

        private fun hideView() {
            clearSelection()
            hide()
        }

        private fun clearSelection() {
            removeCallbacks(longPress)
            selectedModelItem?.view?.setIsSelected(false)
            selectedIconManager.updateSelectedIconView(null)
            selectedModelItem = null
            isPress = false
        }

        private fun executeAction(isPress: Boolean, isUp: Boolean): Boolean {
            if (!isConfigMode && !subActionView.hasSelectAction()) {
                selectedModelItem?.let {
                    return statusCallback.executeAction(it, isPress, isUp).also {
                        actionExecuted = it
                    }
                }
            }
            return false
        }

        fun finishEarlyRelease(gestureType: GestureTypeEvent): Boolean {
            if (wheelTouch.isActive ||
                gestureType.type == GestureType.SINGLE_CLICK ||
                gestureType.type == GestureType.DOUBLE_CLICK ||
                gestureType.phase != GesturePhase.TD
            ) return false
            if (!actionExecuted) {
                wheelTouch.takeRelease()?.let(::handleActionUp)
            }
            return true
        }
    }

    inner class MoveItemAction {
        private var lastX = 0
        private var lastY = 0
        fun onTouchEvent(event: MotionEvent) {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> handleActionDown(event)
                MotionEvent.ACTION_MOVE -> handleActionMove(event)
                MotionEvent.ACTION_UP -> handleActionUp(event)
            }
        }

        private fun handleActionDown(event: MotionEvent) {
            if (configPromptView.withinCenterView(event.x, event.y)) {
                lastX = event.x.toInt()
                lastY = event.y.toInt()
            } else {
                lastX = -1
                lastY = -1
            }
        }

        private fun handleActionMove(event: MotionEvent) {
            if (lastX == -1) return
            val nowX = event.x.toInt()
            val nowY = event.y.toInt()
            val movedX = nowX - lastX
            val movedY = nowY - lastY
            lastX = nowX
            lastY = nowY
            state.centerX += movedX
            state.centerY += movedY
            distributeItemsInRing()

            configPromptView.showMovePrompt()
        }

        private fun handleActionUp(event: MotionEvent) {
        }

    }

    inner class ConfigPromptView {
        private val configPrompt = GestureActionConfigPromptViewBinding.inflate(LayoutInflater.from(context)).root
        private val centerPrompt = configPrompt.findViewById<ImageFilterView>(R.id.centerPrompt)

        init {
            val layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT
            )

            layoutParams.startToStart = LayoutParams.PARENT_ID
            layoutParams.endToEnd = LayoutParams.PARENT_ID

            configPrompt.findViewById<ImageFilterView>(R.id.checkPrompt).setOnClickListener {
                configPrompt.visibility = GONE
                this@MainActionView.hide(true)
                workMode = WorkMode.ACTIVE
            }

            configPrompt.visibility = GONE
            configPrompt.translationY = 100.dp2px
            addView(configPrompt, layoutParams)
        }

        fun showMovePrompt() {
            configPrompt.isEnabled = true
            centerPrompt.setBackgroundColor(ContextCompat.getColor(context, R.color.white))
            centerPrompt.setImageResource(R.drawable.baseline_unfold_more_24)
            configPrompt.elevation = 30F
            relayout()
            if (configPrompt.visibility != VISIBLE) {
                configPrompt.visibility = VISIBLE
            }
        }

        fun hidePrompt() {
            if (configPrompt.isVisible) {
                configPrompt.visibility = GONE
            }
        }

        fun bringToFront() {
            configPrompt.bringToFront()
            configPrompt.elevation = 100f
            configPrompt.translationZ = 100f
        }

        fun relayout() {
            var maxY = Float.MAX_VALUE
            ringsFlatten.forEach {
                if (it.y < maxY) maxY = it.y
            }

            if (isSubConfigMode && subActionView.isShowing) {
                subActionView.ringsFlatten.forEach {
                    if (it.y < maxY) maxY = it.y
                }
            }

            var targetY = maxY - 100.dp2px
            if (targetY < 0) {
                targetY = 0F
            } else if (targetY + configPrompt.height > this@MainActionView.height) {
                targetY = (this@MainActionView.height - configPrompt.height).toFloat()
            }
            configPrompt.translationY = targetY

        }

        fun withinCenterView(x: Float, y: Float): Boolean {
            val rect = Rect()
            val selectRect = Rect(x.toInt(), y.toInt(), x.toInt() + 1, y.toInt() + 1)
            rect.apply {
                left = (configPrompt.x + centerPrompt.x).toInt()
                top = (configPrompt.y + centerPrompt.y).toInt()
                right = left + centerPrompt.width
                bottom = top + centerPrompt.height
            }

            return rect.intersect(selectRect)
        }
    }

    inner class SelectedIconManager {
        val selectedIconView = RoundImageTextView(context)
        private var currentSelectedItem: ModelItem? = null

        fun initSelectedHintIcon() {
            selectedIconView.apply {
                alpha = 0f
                layoutParams = LayoutParams(
                    100f.dp2px.toInt(), 100f.dp2px.toInt()
                ).apply {
                    startToStart = LayoutParams.PARENT_ID
                    endToEnd = LayoutParams.PARENT_ID
                }
                applyGlobalImageRoundPercent = false
                setCornerRadius(config.iconCornerRadius)
                setImageRoundPercent(config.iconImageRoundPercent)
                setTransparentBackground(true)
            }
            addView(selectedIconView)
        }

        fun relayoutSelectedIcon(downY: Float = height.toFloat(), enable: Boolean = true) {
            reset()
            if (downY > height / 2) {
                selectedIconView.y = height / 3f
            } else {
                selectedIconView.y = 2 * height / 3f
            }
            selectedIconView.isEnabled = enable
        }

        fun reset() {
            selectedIconView.animate().cancel()
            selectedIconView.alpha = 0f
            currentSelectedItem = null
        }

        fun updateSelectedIconView(modelItem: ModelItem?) {
            if (isConfigMode || !selectedIconView.isEnabled) {
                reset()
                return
            }
            if (modelItem === currentSelectedItem) return
            val wasVisible = currentSelectedItem != null
            currentSelectedItem = modelItem
            if (modelItem != null) {
                if (modelItem.model.iconType == IconType.TEXT) {
                    selectedIconView.setText(modelItem.view.textView.text)
                } else {
                    selectedIconView.copyImagePresentationFrom(modelItem.view)
                }
                // Moving between items replaces the icon without restarting its fade-in.
                if (wasVisible) return
            }
            selectedIconView.animate().alpha(if (modelItem == null) 0f else 1f).setDuration(150).start()
        }
    }

    interface StatusCallback {
        fun onRemovedItem(tag: String, itemList: ArrayList<ModelItem>) {
            println("onRemoveItem")
        }

        fun onSelectedCompleted(
            modelItem: ModelItem?,
            touchX: Float,
            touchY: Float,
            isPress: Boolean
        ) {
        }

        fun onDragCompleted(tag: String, itemList: ArrayList<ModelItem>) {}

        fun onAddItem(source: ActionViewType, tag: String) {}

        fun onEditItem(source: ActionViewType, tag: String, item: GestureActionItem) {}

        fun onShowSubView(modelItem: ModelItem) {}

        fun executeAction(modelItem: ModelItem, isPress: Boolean, isUp: Boolean): Boolean {
            return true
        }
    }
}
