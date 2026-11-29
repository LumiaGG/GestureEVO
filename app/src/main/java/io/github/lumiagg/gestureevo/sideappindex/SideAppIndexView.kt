package io.github.lumiagg.gestureevo.sideappindex

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.animation.doOnEnd
import androidx.core.graphics.Insets
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.core.widget.TextViewCompat
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.gesture.ui.RoundImageTextView
import io.github.lumiagg.gestureevo.utils.DynamicColorUtils
import io.github.lumiagg.gestureevo.utils.GlassEffectUtils
import io.github.lumiagg.gestureevo.utils.ScreenTouch
import io.github.lumiagg.gestureevo.utils.dp2px
import io.github.lumiagg.gestureevo.utils.icon.bindAppIcon
import kotlinx.coroutines.CoroutineScope
import kotlin.math.abs

internal class SideAppIndexView(
    context: Context,
    private val left: Boolean,
    private val anchorY: Float?,
    private val iconScope: CoroutineScope,
    private val onOpen: (APPModel, Boolean) -> Unit,
    private val onDismiss: () -> Unit,
) : FrameLayout(context) {
    private val card = MaterialCardView(ContextThemeWrapper(context, R.style.Theme_GestureEVO)).apply {
        radius = 24.dp2px
        isClickable = true
        rippleColor = ColorStateList.valueOf(Color.TRANSPARENT)
        useCompatPadding = false
    }
    private var appearance = SideAppIndexAppearance()
    private val backdrop = GradientDrawable().apply {
        gradientType = GradientDrawable.RADIAL_GRADIENT
        gradientRadius = 1f
        alpha = 0
    }
    private var transition: AnimatorSet? = null
    private var closing = false
    private val edgeOffset = (if (left) -14 else 14).dp2px
    private var safeInsets = Insets.NONE
    val backgroundBlurEnabled: Boolean get() = appearance.backgroundBlur
    private val cardLayout = LayoutParams(224.dp2px.toInt(), LayoutParams.MATCH_PARENT,
        (if (left) Gravity.LEFT else Gravity.RIGHT) or Gravity.TOP)
    private val railBackground = GradientDrawable().apply { cornerRadius = 18.dp2px }
    private val panel = LinearLayout(context)
    private val index = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(4.dp2px.toInt(), 4.dp2px.toInt(), 4.dp2px.toInt(), 4.dp2px.toInt())
        background = railBackground
    }
    private val section = TextView(context).apply {
        textSize = 20f
        gravity = Gravity.CENTER
        minWidth = 34.dp2px.toInt()
        visibility = GONE
    }
    private val layout = LinearLayoutManager(context)
    private val rows = AppRows()
    private val list = RecyclerView(context).apply {
        layoutManager = layout
        adapter = rows
        itemAnimator = null
    }
    private val status = TextView(context).apply {
        gravity = Gravity.CENTER
        setText(R.string.side_app_index_loading)
    }
    private var groups: Map<Char, List<APPModel>> = emptyMap()
    private var availableSections = ""
    private val indexLabels = mutableMapOf<Char, TextView>()
    private val origin = IntArray(2)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val edgePull = AppIndexEdgePull()
    private var listTouchY: Float? = null
    private var letter: Char? = null
    private var tracking: SideAppIndexDrag? = null
    private var directIndexTouch = false
    private var outsideTap: ScreenTouch? = null
    private var directAppDown: ScreenTouch? = null
    private var heldApp: APPModel? = null
    private var holdConfirmed = false
    private val confirmHold = Runnable {
        if (heldApp != null && !closing) {
            holdConfirmed = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }
    private var edgeScroll = 0
    private var trackedAppPoint: ScreenTouch? = null
    private var pendingHighlight: OneShotPreDrawListener? = null
    private val edgeScrollFrame = object : Runnable {
        override fun run() {
            val point = trackedAppPoint
            if (point == null || !list.canScrollVertically(edgeScroll)) {
                stopEdgeScroll()
                return
            }
            list.scrollBy(0, edgeScroll)
            highlightAppAt(point)
            postOnAnimation(this)
        }
    }

    init {
        isFocusableInTouchMode = true
        background = backdrop
        card.alpha = 0f
        card.translationX = edgeOffset
        ViewCompat.replaceAccessibilityAction(this, AccessibilityActionCompat.ACTION_DISMISS, null) { _, _ ->
            if (!closing) onDismiss()
            true
        }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val safe = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            if (safeInsets != safe) {
                safeInsets = safe
                requestLayout()
            }
            insets
        }
        panel.setPadding(6.dp2px.toInt(), 6.dp2px.toInt(), 6.dp2px.toInt(), 6.dp2px.toInt())
        val content = FrameLayout(context).apply {
            addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
                topMargin = 40.dp2px.toInt()
            })
            addView(section, LayoutParams(LayoutParams.WRAP_CONTENT, 30.dp2px.toInt(), Gravity.TOP or Gravity.START).apply {
                marginStart = 8.dp2px.toInt()
                topMargin = 4.dp2px.toInt()
            })
            addView(status, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        val indexParams = LinearLayout.LayoutParams(36.dp2px.toInt(), LayoutParams.MATCH_PARENT)
        val contentParams = LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
        if (left) {
            panel.addView(index, indexParams)
            panel.addView(content, contentParams)
        } else {
            panel.addView(content, contentParams)
            panel.addView(index, indexParams)
        }
        card.addView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(card, cardLayout)
        for (key in APP_INDEX_LETTERS) {
            val label = TextView(context).apply {
                text = key.toString()
                textSize = 12f
                gravity = Gravity.CENTER
                TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, 7, 12, 1, TypedValue.COMPLEX_UNIT_SP)
                setOnClickListener { selectSection(key) }
                updateIndexLabel(key, this)
            }
            indexLabels[key] = label
            index.addView(label, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
        refreshTheme()
    }

    fun showApps(result: Result<Map<Char, List<APPModel>>>) {
        groups = result.getOrNull().orEmpty()
        availableSections = APP_INDEX_LETTERS.filter { it in groups }
        indexLabels.forEach { (key, label) -> updateIndexLabel(key, label) }
        status.visibility = if (groups.isEmpty()) VISIBLE else GONE
        status.setText(if (result.isFailure) R.string.side_app_index_load_failed else R.string.side_app_index_empty)
        availableSections.firstOrNull()?.let(::selectSection)
    }

    fun applyAppearance(value: SideAppIndexAppearance) {
        if (appearance == value) return
        appearance = value
        refreshTheme()
    }

    fun playEnter() {
        if (!closing && isAttachedToWindow) animatePanel(entering = true).start()
    }

    fun playExit(onProgress: (Float) -> Unit, onClosed: () -> Unit) {
        closing = true
        finishTracking()
        if (!isLaidOut || card.alpha == 0f) {
            onProgress(0f)
            onClosed()
            return
        }
        animatePanel(entering = false, onProgress = onProgress).apply {
            doOnEnd {
                transition = null
                onClosed()
            }
            start()
        }
    }

    fun finishExit() {
        if (closing) transition?.end()
    }

    private fun animatePanel(
        entering: Boolean,
        onProgress: (Float) -> Unit = {},
    ): AnimatorSet {
        transition?.cancel()
        val fade = ValueAnimator.ofFloat(card.alpha, if (entering) 1f else 0f).apply {
            addUpdateListener {
                val alpha = it.animatedValue as Float
                card.alpha = alpha
                backdrop.alpha = (255 * alpha).toInt()
                onProgress(1f - it.animatedFraction)
            }
        }
        val slide = ObjectAnimator.ofFloat(card, View.TRANSLATION_X, if (entering) 0f else edgeOffset).apply {
            interpolator = if (entering) OvershootInterpolator(1.3f) else FastOutSlowInInterpolator()
        }
        return AnimatorSet().apply {
            duration = if (entering) 250L else 220L
            playTogether(fade, slide)
        }.also { transition = it }
    }

    fun refreshTheme() {
        GlassEffectUtils.applyCardStyle(
            card, DynamicColorUtils.surfaceContainerHighColor, appearance.cardBlur,
            blurRegion = GlassEffectUtils.usesCardRegionBlur(appearance.backgroundBlur, appearance.cardBlur),
            backgroundBlurEnabled = appearance.backgroundBlur,
            overlayOnContent = true,
            glassAlpha = 0.86f,
        )
        GlassEffectUtils.applyGlassEdge(card, alpha = 48)
        if (!appearance.cardBlur) card.cardElevation = 6.dp2px
        backdrop.colors = intArrayOf(
            appearance.resolveBackgroundColor(DynamicColorUtils.surfaceContainerHighestColor),
            Color.TRANSPARENT,
        )
        railBackground.setColor(DynamicColorUtils.surfaceContainerColor)
        styleIndexLabel(section, true)
        status.setTextColor(DynamicColorUtils.onSurfaceColor)
        indexLabels.forEach { (key, label) -> styleIndexLabel(label, key == letter) }
        for (index in 0 until list.childCount) {
            val row = list.getChildViewHolder(list.getChildAt(index)) as? AppRow ?: continue
            styleAppRow(row, row.bindingAdapterPosition == rows.highlighted)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val safeHeight = (height - safeInsets.top - safeInsets.bottom).coerceAtLeast(0)
        val topMargin = safeInsets.top.coerceAtMost(height) + minOf(8.dp2px.toInt(), safeHeight / 20)
        val bottomMargin = safeInsets.bottom.coerceAtMost(height - topMargin) + minOf(64.dp2px.toInt(), safeHeight / 6)
        val availableHeight = height - topMargin - bottomMargin
        val minimumHeight = minOf(360.dp2px.toInt(), availableHeight)
        val maximumHeight = minOf(456.dp2px.toInt(), availableHeight)
        val panelHeight = (safeHeight * 4 / 5).coerceIn(minimumHeight, maximumHeight)
        getLocationOnScreen(origin)
        val anchor = anchorY?.minus(origin[1])?.toInt() ?: (height * 0.74f).toInt()
        cardLayout.apply {
            val safeWidth = (MeasureSpec.getSize(widthMeasureSpec) - safeInsets.left - safeInsets.right)
                .coerceAtLeast(0)
            width = minOf(224.dp2px.toInt(), safeWidth * 4 / 5)
            leftMargin = safeInsets.left
            rightMargin = safeInsets.right
            this.height = panelHeight
            this.topMargin = (anchor - panelHeight * 2 / 3)
                .coerceIn(topMargin, height - panelHeight - bottomMargin)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onDetachedFromWindow() {
        transition?.cancel()
        transition = null
        finishTracking()
        super.onDetachedFromWindow()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (width == 0 || height == 0) return
        backdrop.gradientRadius = maxOf(width, height).toFloat()
        backdrop.setGradientCenter(
            (card.left + card.right) / (2f * width),
            (card.top + card.bottom) / (2f * height),
        )
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (!closing && event.action == KeyEvent.ACTION_UP && !event.isCanceled) onDismiss()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (closing) return true
        if (tracking != null && !directIndexTouch) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN && containsScreenPoint(index, event.rawX, event.rawY)) {
            directIndexTouch = true
            beginTracking(ScreenTouch.from(event))
            updateIndex(event.rawY)
            return true
        }
        if (!directIndexTouch) {
            return dispatchPanelTouch(event)
        }
        if (handleTracking(event)) directIndexTouch = false
        return true
    }

    private fun dispatchPanelTouch(event: MotionEvent): Boolean {
        val point = ScreenTouch.from(event)
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_UP) {
            val dismiss = listTouchY != null && isOutsideCard(point.x, point.y)
            val openFreeform = heldApp?.takeIf { holdConfirmed && directHoldMatches(point) }
            clearDirectHold()
            if (dismiss || openFreeform != null) {
                cancelChildTouch(event)
                if (dismiss) onDismiss() else openFreeform?.let { onOpen(it, true) }
                return true
            }
        } else {
            updateDirectHold(action, point)
        }
        observeListSwipe(event)
        return super.dispatchTouchEvent(event)
    }

    private fun cancelChildTouch(event: MotionEvent) {
        val cancel = MotionEvent.obtain(event)
        try {
            cancel.action = MotionEvent.ACTION_CANCEL
            observeListSwipe(cancel)
            super.dispatchTouchEvent(cancel)
        } finally {
            cancel.recycle()
        }
    }

    private fun updateDirectHold(action: Int, point: ScreenTouch) {
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                val app = appAt(point)
                directAppDown = point.takeIf { app != null }
                armHold(app)
            }
            MotionEvent.ACTION_MOVE -> if (!directHoldMatches(point)) clearDirectHold()
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> clearDirectHold()
        }
    }

    private fun directHoldMatches(point: ScreenTouch): Boolean {
        val start = directAppDown ?: return false
        return point.pointerId == start.pointerId && appAt(point) === heldApp &&
            abs(point.x - start.x) <= slop && abs(point.y - start.y) <= slop
    }

    private fun clearDirectHold() {
        directAppDown = null
        armHold(null)
    }

    private fun appAt(point: ScreenTouch): APPModel? = rows.apps.getOrNull(appPositionAt(point.x, point.y))

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Empty backdrop space handles dismissal without a pressed drawable.
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> outsideTap = ScreenTouch.from(event)
            MotionEvent.ACTION_MOVE -> {
                val start = outsideTap ?: return true
                if (!isOutsideTap(event, start)) outsideTap = null
            }
            MotionEvent.ACTION_UP -> {
                val start = outsideTap
                outsideTap = null
                if (start != null && isOutsideTap(event, start)) onDismiss()
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> outsideTap = null
        }
        return true
    }

    private fun isOutsideTap(event: MotionEvent, start: ScreenTouch): Boolean =
        event.getPointerId(0) == start.pointerId &&
            abs(event.rawX - start.x) <= slop && abs(event.rawY - start.y) <= slop &&
            !containsScreenPoint(card, event.rawX, event.rawY)

    private fun isOutsideCard(x: Float, y: Float): Boolean =
        card.isLaidOut && !containsScreenPoint(card, x, y)

    fun beginTracking(touch: ScreenTouch) {
        finishTracking()
        tracking = SideAppIndexDrag(touch.pointerId, touch.x, touch.y, left, slop)
    }

    /** Returns true when the original finger has released or tracking was cancelled. */
    fun handleTracking(event: MotionEvent): Boolean {
        val drag = tracking ?: return true
        val pointerIndex = event.findPointerIndex(drag.pointerId)
        if (event.actionMasked == MotionEvent.ACTION_CANCEL || pointerIndex < 0 ||
            (event.actionMasked == MotionEvent.ACTION_POINTER_UP && pointerIndex == event.actionIndex)
        ) {
            finishTracking()
            onDismiss()
            return true
        }
        if (event.actionMasked != MotionEvent.ACTION_MOVE && event.actionMasked != MotionEvent.ACTION_UP) return false
        val point = ScreenTouch.from(event, pointerIndex)
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val dismiss = drag.dismissesOnRelease(point.x, point.y, isOutsideCard(point.x, point.y))
            val selected = rows.apps.getOrNull(rows.highlighted)
                ?.takeIf { drag.confirms(rows.highlighted, appPositionAt(point.x, point.y)) }
            val freeform = holdConfirmed && selected === heldApp
            finishTracking()
            when {
                dismiss -> onDismiss()
                selected != null -> onOpen(selected, freeform)
            }
            return true
        }
        val overIndex = containsScreenPoint(index, point.x, point.y)
        if (!drag.move(point.x, point.y, overIndex)) return false
        if (drag.selectingApps) trackApp(point) else trackIndex(point.y)
        return false
    }

    private fun trackApp(point: ScreenTouch) {
        checkDragEdge(point)
        trackedAppPoint = point
        highlightAppAt(point)
        if (list.isLayoutRequested && pendingHighlight == null) {
            pendingHighlight = list.doOnPreDraw {
                pendingHighlight = null
                trackedAppPoint?.let(::highlightAppAt)
            }
        }
        updateEdgeScroll(point)
    }

    private fun highlightAppAt(point: ScreenTouch) {
        val position = appPositionAt(point.x, point.y)
        if (position == rows.highlighted) return
        rows.highlight(position)
        val app = rows.apps.getOrNull(position)
        if (app != null) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        armHold(app)
    }

    private fun armHold(app: APPModel?) {
        if (heldApp === app) return
        removeCallbacks(confirmHold)
        heldApp = app
        holdConfirmed = false
        if (app != null) postDelayed(confirmHold, ViewConfiguration.getLongPressTimeout().toLong())
    }

    private fun trackIndex(y: Float) {
        clearTrackedApp()
        updateIndex(y)
    }

    private fun finishTracking() {
        tracking = null
        clearDirectHold()
        clearTrackedApp()
    }

    private fun clearTrackedApp() {
        edgePull.reset()
        armHold(null)
        trackedAppPoint = null
        pendingHighlight?.removeListener()
        pendingHighlight = null
        stopEdgeScroll()
        rows.highlight(RecyclerView.NO_POSITION)
    }

    private fun observeListSwipe(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                edgePull.reset()
                listTouchY = event.rawY.takeIf { containsScreenPoint(list, event.rawX, it) }
            }
            MotionEvent.ACTION_MOVE -> {
                val previous = listTouchY ?: return
                val y = event.rawY
                listTouchY = y
                if (y != previous) pullAtGroupEdge(-y, if (y > previous) -1 else 1, 72.dp2px)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                listTouchY = null
                edgePull.reset()
            }
        }
    }

    private fun checkDragEdge(point: ScreenTouch) {
        list.getLocationOnScreen(origin)
        val localY = point.y - origin[1]
        val edge = minOf(60.dp2px, list.height / 4f)
        val isOverListColumn = list.isLaidOut && point.x >= origin[0] && point.x < origin[0] + list.width
        val direction = if (isOverListColumn) listEdgeDirection(localY, edge) else 0
        // The held pointer moves toward the edge. A normal list swipe moves opposite the content.
        pullAtGroupEdge(point.y, direction, minOf(42.dp2px, edge * 0.7f))
    }

    private fun pullAtGroupEdge(y: Float, direction: Int, threshold: Float) {
        val current = letter
        if (current == null || direction == 0 || list.isLayoutRequested || list.canScrollVertically(direction)) {
            edgePull.reset()
            return
        }
        val next = availableSections.getOrNull(availableSections.indexOf(current) + direction) ?: return
        if (edgePull.update(y, direction, threshold)) {
            selectSection(next, fromEnd = direction < 0)
        }
    }

    private fun updateIndex(y: Float) {
        if (!index.isLaidOut) return
        index.getLocationOnScreen(origin)
        val localY = y - origin[1]
        val position = APP_INDEX_LETTERS.indices.firstOrNull {
            val label = index.getChildAt(it)
            label.visibility == VISIBLE && localY >= label.top && localY < label.bottom
        } ?: return
        selectSection(APP_INDEX_LETTERS[position])
    }

    private fun appPositionAt(x: Float, y: Float): Int {
        if (list.isLayoutRequested) return RecyclerView.NO_POSITION
        val row = if (containsScreenPoint(list, x, y)) {
            list.findChildViewUnder(x - origin[0], y - origin[1])
        } else {
            null
        }
        return row?.let(list::getChildAdapterPosition) ?: RecyclerView.NO_POSITION
    }

    private fun updateEdgeScroll(point: ScreenTouch) {
        if (!containsScreenPoint(list, point.x, point.y)) {
            stopEdgeScroll()
            return
        }
        val localY = point.y - origin[1]
        val edge = minOf(36.dp2px, list.height / 4f)
        val speed = 5.dp2px.toInt().coerceAtLeast(1)
        val nextScroll = listEdgeDirection(localY, edge) * speed
        if (nextScroll == 0) {
            stopEdgeScroll()
        } else {
            if (edgeScroll == 0) postOnAnimation(edgeScrollFrame)
            edgeScroll = nextScroll
        }
    }

    private fun stopEdgeScroll() {
        if (edgeScroll == 0) return
        removeCallbacks(edgeScrollFrame)
        edgeScroll = 0
    }

    private fun listEdgeDirection(y: Float, edge: Float): Int = when {
        y < edge -> -1
        y > list.height - edge -> 1
        else -> 0
    }

    private fun containsScreenPoint(view: View, x: Float, y: Float): Boolean {
        if (!view.isLaidOut || !view.isShown) return false
        view.getLocationOnScreen(origin)
        return x >= origin[0] && x < origin[0] + view.width && y >= origin[1] && y < origin[1] + view.height
    }

    private fun selectSection(key: Char, fromEnd: Boolean = false) {
        val apps = groups[key] ?: return
        if (letter == key) return
        if (tracking != null) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        indexLabels[letter]?.let { styleIndexLabel(it, false) }
        letter = key
        indexLabels[key]?.let { styleIndexLabel(it, true) }
        section.text = key.toString()
        section.visibility = VISIBLE
        clearDirectHold()
        rows.highlight(RecyclerView.NO_POSITION)
        rows.apps = apps
        rows.notifyDataSetChanged()
        if (fromEnd) layout.scrollToPosition(apps.lastIndex)
        else layout.scrollToPositionWithOffset(0, 0)
    }

    private fun updateIndexLabel(key: Char, label: TextView) {
        val enabled = key in groups
        label.isEnabled = enabled
        label.visibility = if (key == '#' || enabled) VISIBLE else GONE
        label.alpha = if (enabled) 1f else 0.45f
    }

    private inner class AppRows : RecyclerView.Adapter<AppRow>() {
        var apps: List<APPModel> = emptyList()
        var highlighted = RecyclerView.NO_POSITION
            private set

        fun highlight(position: Int) {
            if (highlighted == position) return
            val previous = highlighted
            highlighted = position
            (list.findViewHolderForAdapterPosition(previous) as? AppRow)?.let { styleAppRow(it, false) }
            (list.findViewHolderForAdapterPosition(position) as? AppRow)?.let { styleAppRow(it, true) }
        }

        override fun getItemCount(): Int = apps.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppRow {
            val row = LinearLayout(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = 46.dp2px.toInt()
                setPadding(8.dp2px.toInt(), 4.dp2px.toInt(), 8.dp2px.toInt(), 4.dp2px.toInt())
                isFocusable = true
            }
            val icon = RoundImageTextView(parent.context).apply {
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            row.addView(icon, LinearLayout.LayoutParams(28.dp2px.toInt(), 28.dp2px.toInt()).apply {
                marginEnd = 8.dp2px.toInt()
            })
            val label = TextView(parent.context).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                textSize = 14f
            }
            row.addView(label, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            val holder = AppRow(row, icon, label)
            row.setOnClickListener {
                apps.getOrNull(holder.bindingAdapterPosition)?.let { onOpen(it, false) }
            }
            return holder
        }

        override fun onBindViewHolder(holder: AppRow, position: Int) {
            val app = apps[position]
            holder.icon.bindAppIcon(iconScope, app.pkgName)
            holder.label.text = if (app.userId == 0) app.name else
                context.getString(R.string.side_app_index_profile_app, app.name, app.userId)
            styleAppRow(holder, position == highlighted)
        }
    }

    private class AppRow(row: View, val icon: RoundImageTextView, val label: TextView) : RecyclerView.ViewHolder(row)

    private fun styleAppRow(row: AppRow, selected: Boolean) {
        row.label.setTextColor(rowTextColor(selected))
        paintRow(row.itemView, selected)
    }

    private fun styleIndexLabel(label: TextView, selected: Boolean) {
        label.setTextColor(rowTextColor(selected))
        paintRow(label, selected)
    }

    private fun rowTextColor(selected: Boolean): Int =
        if (selected) DynamicColorUtils.onSecondaryContainerColor else DynamicColorUtils.onSurfaceColor

    private fun paintRow(view: View, selected: Boolean) {
        view.background = if (selected) GradientDrawable().apply {
            cornerRadius = 12.dp2px
            setColor(DynamicColorUtils.secondaryContainerColor)
        } else null
    }
}
