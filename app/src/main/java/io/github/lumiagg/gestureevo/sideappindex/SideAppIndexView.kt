package io.github.lumiagg.gestureevo.sideappindex

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.text.TextUtils
import androidx.core.view.doOnPreDraw
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.gesture.ui.RoundImageTextView
import io.github.lumiagg.gestureevo.utils.DynamicColorUtils
import io.github.lumiagg.gestureevo.utils.ScreenTouch
import io.github.lumiagg.gestureevo.utils.dp2px
import io.github.lumiagg.gestureevo.utils.icon.bindAppIcon
import kotlinx.coroutines.CoroutineScope

internal class SideAppIndexView(
    context: Context,
    private val left: Boolean,
    private val anchorY: Float?,
    private val iconScope: CoroutineScope,
    private val onOpen: (APPModel) -> Unit,
    private val onDismiss: () -> Unit,
) : FrameLayout(context) {
    private val panelBackground = GradientDrawable().apply { cornerRadius = 24.dp2px }
    private val panel = LinearLayout(context)
    private val index = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(4.dp2px.toInt(), 4.dp2px.toInt(), 4.dp2px.toInt(), 4.dp2px.toInt())
        background = GradientDrawable().apply { cornerRadius = 18.dp2px }
    }
    private val section = TextView(context).apply {
        textSize = 20f
        gravity = Gravity.CENTER_VERTICAL
        setPadding(12.dp2px.toInt(), 0, 12.dp2px.toInt(), 0)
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
        setTextColor(DynamicColorUtils.onSurfaceColor)
        setText(R.string.side_app_index_loading)
    }
    private var groups: Map<Char, List<APPModel>> = emptyMap()
    private var availableSections: List<Char> = emptyList()
    private val indexLabels = mutableMapOf<Char, TextView>()
    private val origin = IntArray(2)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val edgePull = AppIndexEdgePull()
    private var listTouchY: Float? = null
    private var letter: Char? = null
    private var tracking: SideAppIndexDrag? = null
    private var directIndexTouch = false
    private var edgeScroll = 0
    private var scrollPoint: ScreenTouch? = null
    private var pendingPoint: ScreenTouch? = null
    private val edgeScrollFrame = object : Runnable {
        override fun run() {
            val point = scrollPoint ?: return
            if (tracking == null || !list.canScrollVertically(edgeScroll)) {
                stopEdgeScroll()
                return
            }
            list.scrollBy(0, edgeScroll)
            rows.highlight(appPositionAt(point.x, point.y))
            postOnAnimation(this)
        }
    }

    init {
        setBackgroundColor(0x26000000)
        isFocusableInTouchMode = true
        setOnClickListener { onDismiss() }
        panel.isClickable = true
        panelBackground.setColor(DynamicColorUtils.surfaceContainerHighColor)
        panel.background = panelBackground
        panel.elevation = 10.dp2px
        panel.setPadding(6.dp2px.toInt(), 6.dp2px.toInt(), 6.dp2px.toInt(), 6.dp2px.toInt())
        val content = FrameLayout(context).apply {
            addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
                topMargin = 36.dp2px.toInt()
            })
            addView(section, LayoutParams(LayoutParams.MATCH_PARENT, 36.dp2px.toInt()))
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
        addView(panel, LayoutParams(240.dp2px.toInt(), LayoutParams.MATCH_PARENT,
            (if (left) Gravity.LEFT else Gravity.RIGHT) or Gravity.TOP))
        for (key in APP_INDEX_LETTERS) {
            val label = TextView(context).apply {
                text = key.toString()
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(DynamicColorUtils.onSurfaceColor)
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
        availableSections = APP_INDEX_LETTERS.filter { it in groups }.toList()
        indexLabels.forEach { (key, label) -> updateIndexLabel(key, label) }
        status.visibility = if (groups.isEmpty()) VISIBLE else GONE
        status.setText(if (result.isFailure) R.string.side_app_index_load_failed else R.string.side_app_index_empty)
        availableSections.firstOrNull()?.let(::selectSection)
    }

    fun refreshTheme() {
        panelBackground.setColor(DynamicColorUtils.surfaceContainerHighColor)
        (index.background as? GradientDrawable)?.setColor(DynamicColorUtils.surfaceContainerColor)
        section.setTextColor(DynamicColorUtils.primaryColor)
        status.setTextColor(DynamicColorUtils.onSurfaceColor)
        indexLabels.values.forEach { it.setTextColor(DynamicColorUtils.onSurfaceColor) }
        indexLabels[letter]?.let { paintRow(it, true) }
        for (index in 0 until list.childCount) {
            val row = list.getChildViewHolder(list.getChildAt(index)) as? AppRow ?: continue
            row.label.setTextColor(DynamicColorUtils.onSurfaceColor)
            paintRow(row.itemView, row.bindingAdapterPosition == rows.highlighted)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val topMargin = minOf(8.dp2px.toInt(), height / 20)
        val bottomMargin = minOf(64.dp2px.toInt(), height / 6)
        val availableHeight = height - topMargin - bottomMargin
        val minimumHeight = minOf(360.dp2px.toInt(), availableHeight)
        val maximumHeight = minOf(456.dp2px.toInt(), availableHeight)
        val panelHeight = (height * 4 / 5).coerceIn(minimumHeight, maximumHeight)
        getLocationOnScreen(origin)
        val anchor = anchorY?.minus(origin[1])?.toInt() ?: (height * 0.74f).toInt()
        (panel.layoutParams as LayoutParams).apply {
            width = minOf(224.dp2px.toInt(), MeasureSpec.getSize(widthMeasureSpec) * 4 / 5)
            this.height = panelHeight
            this.topMargin = (anchor - panelHeight * 2 / 3)
                .coerceIn(topMargin, height - panelHeight - bottomMargin)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onDetachedFromWindow() {
        finishTracking()
        super.onDetachedFromWindow()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) onDismiss()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (tracking != null && !directIndexTouch) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN && containsScreenPoint(index, event.rawX, event.rawY)) {
            directIndexTouch = true
            beginTracking(ScreenTouch.from(event))
            updateIndex(event.rawY)
            return true
        }
        if (!directIndexTouch) {
            observeListSwipe(event)
            return super.dispatchTouchEvent(event)
        }
        if (handleTracking(event)) directIndexTouch = false
        return true
    }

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
            val selected = rows.apps.getOrNull(rows.highlighted)
                ?.takeIf { drag.confirms(rows.highlighted, appPositionAt(point.x, point.y)) }
            finishTracking()
            if (selected != null) onOpen(selected)
            return true
        }
        val overIndex = containsScreenPoint(index, point.x, point.y)
        if (!drag.move(point.x, point.y, overIndex)) return false
        if (drag.selectingApps) trackApp(point) else trackIndex(point.y)
        return false
    }

    private fun trackApp(point: ScreenTouch) {
        checkDragEdge(point)
        pendingPoint = point
        rows.highlight(appPositionAt(point.x, point.y))
        if (list.isLayoutRequested) {
            list.doOnPreDraw {
                if (pendingPoint === point) rows.highlight(appPositionAt(point.x, point.y))
            }
        }
        updateEdgeScroll(point)
    }

    private fun trackIndex(y: Float) {
        clearTrackedApp()
        updateIndex(y)
    }

    private fun finishTracking() {
        tracking = null
        clearTrackedApp()
    }

    private fun clearTrackedApp() {
        edgePull.reset()
        pendingPoint = null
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
        val direction = when {
            !list.isLaidOut || point.x < origin[0] || point.x >= origin[0] + list.width -> 0
            localY < edge -> -1
            localY > list.height - edge -> 1
            else -> 0
        }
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
        val nextScroll = when {
            localY < edge -> -speed
            localY > list.height - edge -> speed
            else -> 0
        }
        if (nextScroll == 0) {
            stopEdgeScroll()
        } else {
            scrollPoint = point
            if (edgeScroll == 0) postOnAnimation(edgeScrollFrame)
            edgeScroll = nextScroll
        }
    }

    private fun stopEdgeScroll() {
        if (edgeScroll == 0) return
        removeCallbacks(edgeScrollFrame)
        edgeScroll = 0
        scrollPoint = null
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
        indexLabels[letter]?.background = null
        letter = key
        indexLabels[key]?.let { paintRow(it, true) }
        section.text = key.toString()
        section.visibility = VISIBLE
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
            list.findViewHolderForAdapterPosition(previous)?.itemView?.let { paintRow(it, false) }
            list.findViewHolderForAdapterPosition(position)?.itemView?.let { paintRow(it, true) }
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
                apps.getOrNull(holder.bindingAdapterPosition)?.let(onOpen)
            }
            return holder
        }

        override fun onBindViewHolder(holder: AppRow, position: Int) {
            val app = apps[position]
            holder.icon.bindAppIcon(iconScope, app.pkgName)
            holder.label.setTextColor(DynamicColorUtils.onSurfaceColor)
            holder.label.text = if (app.userId == 0) app.name else
                context.getString(R.string.side_app_index_profile_app, app.name, app.userId)
            paintRow(holder.itemView, position == highlighted)
        }
    }

    private class AppRow(row: View, val icon: RoundImageTextView, val label: TextView) : RecyclerView.ViewHolder(row)

    private fun paintRow(view: View, selected: Boolean) {
        view.background = if (selected) GradientDrawable().apply {
            cornerRadius = 12.dp2px
            setColor(DynamicColorUtils.secondaryContainerColor)
        } else null
    }
}
