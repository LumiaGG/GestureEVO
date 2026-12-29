package io.github.lumiagg.gestureevo.gesture.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.constraintlayout.widget.ConstraintLayout
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.gesture.config.ActionConfig
import io.github.lumiagg.gestureevo.gesture.config.ActionViewState
import io.github.lumiagg.gestureevo.gesture.config.GestureActionItem
import io.github.lumiagg.gestureevo.gesture.config.GestureActionType
import io.github.lumiagg.gestureevo.gesture.config.IconType
import io.github.lumiagg.gestureevo.utils.dp2px
import io.github.lumiagg.gestureevo.utils.icon.IconHelper
import io.github.lumiagg.gestureevo.utils.icon.setAppIcon
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class RingItem(var x: Float, var y: Float)
class Ring(
    val startAngle: Float,
    val sweepAngle: Float,
    val radius: Float,
    reverse: Boolean,
    itemDiameter: Float,
    itemWarpOffset: Float = 10.dp2px,
) {
    val items: ArrayList<RingItem> = ArrayList()

    init {
        calculateItemPosition(itemDiameter + itemWarpOffset)
        if (reverse) {
            items.reverse()
        }
    }

    private fun calculateItemPosition(itemDiameter: Float) {
        // Calculate radians
        val radians = 2 * asin(itemDiameter / (2 * radius))
        // Convert radians to degrees
        val itemAngle = Math.toDegrees(radians.toDouble())
        // Calculate maximum capacity of items
        val maxItemCount = (abs(sweepAngle) / itemAngle).toInt()
        // Recalculate item angle span for uniform distribution
        val radiansPerItem = abs(sweepAngle) / maxItemCount
        // Center item within each radiansPerItem angle
        val offsetRadiansPerItem = radiansPerItem / 2

        for (i in 0 until maxItemCount) {
            val currentAngle = if (sweepAngle > 0) {
                (startAngle + (offsetRadiansPerItem + i * radiansPerItem)).toDouble()
            } else {
                (startAngle - (offsetRadiansPerItem + i * radiansPerItem)).toDouble()
            }
            val x = radius * cos(Math.toRadians(currentAngle))
            val y = radius * sin(Math.toRadians(currentAngle))
            items.add(RingItem(x.toFloat(), -y.toFloat()))
        }
    }
}

open class ActionView : ConstraintLayout {
    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet) : super(context, attrs)
    constructor(context: Context, attrs: AttributeSet, defStyleAttr: Int) : super(
        context, attrs, defStyleAttr
    )

    var config = ActionConfig()
    var state = ActionViewState()
    var disableAllWheelVibrate = false

    var modelList: ArrayList<ModelItem> = ArrayList()
        set(value) {
            // Recycle current view back into pool
            for (item in field) {
                removeView(item.view)
            }

            // Update fields
            field = value
            clearViewBoundsCache()

            // Add new view
            for (item in field) {
                addView(item.view)
            }
        }

    var ringsFlatten: ArrayList<RingItem> = ArrayList()
    private var positionAnimator: AnimatorSet? = null
    private var wheelAnimator: ValueAnimator? = null
    private val fade = AccelerateDecelerateInterpolator()
    protected var isHiding = false
        private set

    open var workMode = WorkMode.ACTIVE

    enum class ItemType {
        NORMAL, WHITEBOARD, INVISIBLE
    }

    enum class WorkMode {
        CONFIG_MAIN, CONFIG_SUB, ACTIVE;

        val isActive: Boolean
            get() = this == ACTIVE

        val isConfig: Boolean
            get() = !isActive

        val targetsSubConfig: Boolean
            get() = this == CONFIG_SUB
    }

    enum class ActionViewType {
        MAIN, SUB,
    }

    data class ModelItem(
        val view: RoundImageTextView,
        val model: GestureActionItem,
        val type: ItemType = ItemType.NORMAL
    )

    protected fun obtainView(): RoundImageTextView = RoundImageTextView(context)

    open fun refreshTheme() {
        modelList.forEach { it.view.refreshTheme() }
    }

    fun updateRingItemPosition() {
        if (ringsFlatten.size < modelList.size) return
        modelList.forEachIndexed { index, modelItem ->
            val ringItem = ringsFlatten[index]
            modelItem.view.x = ringItem.x
            modelItem.view.y = ringItem.y
        }
    }

    protected fun applyRingItemPosition(animate: Boolean) {
        if (ringsFlatten.size < modelList.size) return
        cancelPositionAnimation()
        if (!animate) {
            updateRingItemPosition()
            return
        }

        val animators = ArrayList<Animator>()
        modelList.forEachIndexed { index, modelItem ->
            val ringItem = ringsFlatten[index]
            if (modelItem.view.x != ringItem.x) {
                animators.add(
                    ObjectAnimator.ofFloat(
                        modelItem.view,
                        X,
                        modelItem.view.x,
                        ringItem.x
                    )
                )
            }
            if (modelItem.view.y != ringItem.y) {
                animators.add(
                    ObjectAnimator.ofFloat(
                        modelItem.view,
                        Y,
                        modelItem.view.y,
                        ringItem.y
                    )
                )
            }
        }

        if (animators.isEmpty()) {
            updateRingItemPosition()
            return
        }

        positionAnimator = AnimatorSet().apply {
            playTogether(animators)
            duration = 150L
            start()
        }
    }

    protected fun cancelPositionAnimation() {
        positionAnimator?.cancel()
        positionAnimator = null
    }

    protected fun dragOutItem(draggedModelItem: ModelItem?) {
        if (draggedModelItem == null) return
        modelList.remove(draggedModelItem)
        clearViewBoundsCache()
    }

    protected fun dragInItem(draggedModelItem: ModelItem?, targetIndex: Int) {
        if (draggedModelItem == null) return
        if (targetIndex < 0) return

        modelList.remove(draggedModelItem)
        modelList.add(targetIndex.coerceIn(0, modelList.size), draggedModelItem)
        clearViewBoundsCache()
    }

    protected fun restoreDraggedItemIfMissing(
        draggedModelItem: ModelItem?,
        dragOuted: Boolean,
        draggedIndex: Int
    ) {
        if (!dragOuted || draggedModelItem == null || draggedModelItem in modelList) return
        val safeIndex = draggedIndex.coerceIn(0, modelList.size)
        modelList.add(safeIndex, draggedModelItem)
        clearViewBoundsCache()
    }

    fun twoPointDis(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val deltaX = x2 - x1
        val deltaY = y2 - y1
        return sqrt((deltaX * deltaX + deltaY * deltaY).toDouble()).toFloat()
    }

    private var lastHitIndex = -1

    fun findChildViewUnder(x: Float, y: Float): ModelItem? {
        if (ringsFlatten.size < modelList.size) return null
        val px = x.toInt()
        val py = y.toInt()
        if (lastHitIndex in modelList.indices && containsPoint(lastHitIndex, px, py)) {
            return modelList[lastHitIndex]
        }
        for (index in modelList.indices) {
            if (containsPoint(index, px, py)) {
                lastHitIndex = index
                return modelList[index]
            }
        }
        lastHitIndex = -1
        return null
    }

    private fun containsPoint(index: Int, x: Int, y: Int): Boolean {
        val view = modelList[index].view
        // Hit the final slot during a gesture, but the moving view while editing.
        val slot = if (workMode.isActive) ringsFlatten[index] else null
        val left = (slot?.x ?: view.x).toInt()
        val top = (slot?.y ?: view.y).toInt()
        return x >= left && x < left + view.width && y >= top && y < top + view.height
    }

    fun clearViewBoundsCache() {
        lastHitIndex = -1
    }

    protected fun findNearestInsertionIndex(
        x: Float,
        y: Float,
        positions: List<RingItem>,
        maxInsertIndex: Int = positions.lastIndex,
        slotSizeAt: (Int) -> Float = { config.itemDiameter }
    ): Int {
        if (positions.isEmpty() || maxInsertIndex < 0) return -1

        val lastIndex = maxInsertIndex.coerceAtMost(positions.lastIndex)
        var nearestIndex = -1
        var nearestDistance = Float.MAX_VALUE
        var nearestThreshold = 0f

        for (index in 0..lastIndex) {
            val position = positions[index]
            val slotSize = slotSizeAt(index)
            val centerX = position.x + slotSize / 2
            val centerY = position.y + slotSize / 2
            val distance = twoPointDis(x, y, centerX, centerY)
            if (distance < nearestDistance) {
                nearestIndex = index
                nearestDistance = distance
                nearestThreshold = max(
                    max(config.itemDiameter + config.itemWarpOffset, config.itemDiameter * 1.35f),
                    slotSize
                )
            }
        }

        return if (nearestDistance <= nearestThreshold) nearestIndex else -1
    }

    protected fun buildGridPositions(itemCount: Int): ArrayList<RingItem> = wheelGridPositions(
        itemCount, config.rectangleColumns, config.itemDiameter, config.itemWarpOffset,
        state.centerX.toFloat(), state.centerY.toFloat(), width.toFloat(), height.toFloat(), state.mirror
    )

    /** Stop a previous close before waiting for the new layout. */
    protected fun prepareWheelShow(): FloatArray? {
        val interrupted = wheelAnimator != null && alpha > 0f && modelList.firstOrNull()?.view?.isLaidOut == true
        cancelWheelAnimation()
        if (!interrupted) {
            alpha = 0f
            return null
        }
        return currentPositions()
    }

    private fun currentPositions(): FloatArray {
        val positions = FloatArray(modelList.size * 2)
        for (index in modelList.indices) {
            val view = modelList[index].view
            positions[index * 2] = view.x
            positions[index * 2 + 1] = view.y
        }
        return positions
    }

    protected fun playShowAnim(enabled: Boolean, interrupted: FloatArray?) {
        visibility = VISIBLE
        if (!enabled) {
            alpha = 1f
            return
        }
        animateWheel(opening = true, positions = interrupted)
    }

    protected fun playHideAnim(enabled: Boolean) {
        if (isHiding) return
        cancelWheelAnimation()
        if (!enabled || alpha == 0f) {
            alpha = 0f
            onHideAnimationCompleted()
            return
        }
        animateWheel(opening = false, positions = currentPositions())
    }

    private fun animateWheel(opening: Boolean, positions: FloatArray?) {
        val count = if (ringsFlatten.size >= modelList.size) modelList.size else 0
        val views = Array(count) { modelList[it].view }
        val motion = WheelMotion(opening, count)
        val centerX = state.centerX - config.itemDiameter / 2
        val centerY = state.centerY - config.itemDiameter / 2
        val start = positions?.takeIf { it.size == count * 2 }
        val sourceAlpha = alpha
        val targetAlpha = if (opening) 1f else 0f
        val end = if (opening) Array(count) { ringsFlatten[it] } else null
        val animator = ValueAnimator.ofFloat(0f, 1f)
        wheelAnimator = animator
        isHiding = !opening
        animator.duration = motion.durationMs
        animator.interpolator = null
        animator.addUpdateListener {
            val elapsed = it.animatedFraction * motion.durationMs
            val opacity = fade.getInterpolation((elapsed / WheelMotion.FADE_MS).coerceAtMost(1f))
            alpha = sourceAlpha + (targetAlpha - sourceAlpha) * opacity
            for (index in views.indices) {
                val progress = motion.progress(index, elapsed)
                val fromX = start?.get(index * 2) ?: centerX
                val fromY = start?.get(index * 2 + 1) ?: centerY
                val toX = end?.get(index)?.x ?: centerX
                val toY = end?.get(index)?.y ?: centerY
                val view = views[index]
                view.x = fromX + (toX - fromX) * progress
                view.y = fromY + (toY - fromY) * progress
            }
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (wheelAnimator !== animation) return
                wheelAnimator = null
                isHiding = false
                if (!opening) onHideAnimationCompleted()
            }
        })
        animator.start()
    }

    protected fun cancelWheelAnimation() {
        val previous = wheelAnimator
        wheelAnimator = null
        isHiding = false
        previous?.cancel()
    }

    override fun onDetachedFromWindow() {
        if (isHiding) visibility = GONE
        cancelWheelAnimation()
        cancelPositionAnimation()
        super.onDetachedFromWindow()
    }

    protected open fun onHideAnimationCompleted() {
        visibility = GONE
        modelList.forEach { modelItem ->
            modelItem.view.scaleY = 1f
            modelItem.view.scaleX = 1f
            modelItem.view.alpha = 1f
        }
    }

    fun setIcon(item: ModelItem) {
        gestureActionIcon(context, item.view, item.model)
    }
}

fun gestureActionIcon(context: Context, view: RoundImageTextView, item: GestureActionItem) {
    val action = item.firstStageAction
    when (item.iconType) {
        IconType.INVISIBLE -> {
            view.setText(context.getString(R.string.action_icon_invisible))
        }

        IconType.URI -> {
            val icon = item.icon?.let { IconHelper.getIconBitmap(it) }
            if (icon != null) {
                view.setImage(icon)
            } else {
                view.setText(item.name ?: "")
            }
        }

        IconType.TEXT -> view.setText(item.name ?: "")

        IconType.OTHER -> {
            when (action) {
                GestureActionType.OPEN_APP, GestureActionType.RECENT_APP, GestureActionType.OPEN_ACTIVITY, GestureActionType.FREEZE_APP -> view.setImage(
                    IconHelper.getIcon(
                        context, item.firstStagePkg ?: context.packageName
                    )
                )

                GestureActionType.OTHER_SHORTCUT -> view.setAppIcon(
                    item.firstStagePkg?.takeIf { it.isNotBlank() }?.let { IconHelper.getIcon(context, it) },
                    R.drawable.ic_baseline_insert_link_24,
                )

                GestureActionType.ACC_ACTION -> {
                    val actionId = item.firstStageUri?.getQueryParameter("accAction")?.toIntOrNull()
                    val iconRes = actionId?.let { getAccActionIconRes(it) }
                    if (iconRes != null) {
                        view.setImageWithBackplate(iconRes)
                    }
                }

                GestureActionType.CLIPBOARD_ACTION -> {
                    val actionId = item.firstStageUri?.getQueryParameter("clipAction")
                    val iconRes = actionId?.let { getClipboardActionIconRes(it) }
                    if (iconRes != null) {
                        view.setImageWithBackplate(iconRes)
                    }
                }

                GestureActionType.SCREEN_CONTENT -> view.setImageWithBackplate(R.drawable.outline_center_focus_weak_24)
                GestureActionType.SCREEN_CONTENT_FULLSCREEN -> view.setImageWithBackplate(R.drawable.ic_screen_content_fullscreen_text_24)
                GestureActionType.SCREEN_SEARCH -> view.setImageWithBackplate(R.drawable.search_24px)
                GestureActionType.FREEFORM_FOREGROUND -> view.setImageWithBackplate(R.drawable.ic_little_window)
                GestureActionType.KEYBOARD -> view.setImageWithBackplate(R.drawable.baseline_keyboard_24)
                GestureActionType.SEARCH -> view.setImageWithBackplate(R.drawable.search_24px)
                GestureActionType.POINTER -> view.setImageWithBackplate(R.drawable.baseline_control_point_24)
                GestureActionType.SIDE_APP_INDEX -> view.setImageWithBackplate(R.drawable.ic_side_app_index_24)
                GestureActionType.VOLUME_SLIDE -> view.setImageWithBackplate(R.drawable.ic_volume_slide_24)
                GestureActionType.BRIGHTNESS_SLIDE -> view.setImageWithBackplate(R.drawable.ic_brightness_slide_24)
                GestureActionType.COLOR_PICKER -> view.setImageWithBackplate(R.drawable.ic_color_picker_24)
                GestureActionType.PIN_POOL -> view.setImageWithBackplate(R.drawable.pinboard_24px)
                GestureActionType.TEMP_DND -> view.setImageWithBackplate(R.drawable.do_not_disturb_on_24px)
                GestureActionType.PAUSE_GESTURE -> view.setImageWithBackplate(R.drawable.baseline_gesture_24)
                else -> {}
            }
        }
    }
}

private fun getAccActionIconRes(actionId: Int): Int? {
    return when (actionId) {
        1 -> R.drawable.baseline_arrow_back_24
        2 -> R.drawable.baseline_home_24
        3 -> R.drawable.baseline_menu_24
        4 -> R.drawable.baseline_circle_notifications_24
        5 -> R.drawable.baseline_settings_24
        6 -> R.drawable.baseline_settings_24
        8 -> R.drawable.icon_lock
        9 -> R.drawable.baseline_screenshot_24
        else -> null
    }
}

private fun getClipboardActionIconRes(actionId: String): Int? {
    return when (actionId) {
        "pin" -> R.drawable.baseline_push_pin_24
        "search" -> R.drawable.search_24px
        "translate" -> R.drawable.ic_baseline_g_translate_24
        "inspire" -> R.drawable.outline_center_focus_weak_24
        "saveImage" -> R.drawable.baseline_save_24
        else -> null
    }
}
