package io.github.lumiagg.gestureevo.settings.ui

import android.content.Context
import android.os.SystemClock
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.SearchBottomBarItemBinding
import io.github.lumiagg.gestureevo.databinding.SearchBottomBarPinsPreviewBinding
import io.github.lumiagg.gestureevo.search.SearchBottomBarGridMetrics
import io.github.lumiagg.gestureevo.search.SearchBottomBarGridSize
import io.github.lumiagg.gestureevo.search.SearchBottomBarGroup
import io.github.lumiagg.gestureevo.search.applyGridMetrics
import io.github.lumiagg.gestureevo.search.config.SearchResult
import io.github.lumiagg.gestureevo.search.measureSearchBottomBarGrid
import io.github.lumiagg.gestureevo.search.pinKey
import io.github.lumiagg.gestureevo.utils.dp2px
import io.github.lumiagg.gestureevo.utils.icon.IconHelper
import io.github.lumiagg.gestureevo.utils.icon.IconImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class BottomBarPreviewPin(val key: String, val result: SearchResult?)

internal suspend fun resolvePreviewPins(
    keys: List<String>,
    previous: List<BottomBarPreviewPin>,
    load: suspend (List<String>) -> List<SearchResult>
): List<BottomBarPreviewPin> {
    val known = previous.filter { it.result != null }.associateBy { it.key }
    val missing = keys.filterNot(known::containsKey)
    val resolved = if (missing.isEmpty()) emptyMap() else load(missing).associateBy { it.pinKey() }
    return keys.map { known[it] ?: BottomBarPreviewPin(it, resolved[it]) }
}

class SearchBottomBarPinsPreview @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {
    private val inflater = LayoutInflater.from(context)
    private val binding = SearchBottomBarPinsPreviewBinding.inflate(inflater, this, true)
    private val grid = GridLayoutManager(context, 1)
    private val adapter = PinsAdapter()
    private val measureTile by lazy { SearchBottomBarItemBinding.inflate(inflater, binding.pinsGrid, false) }
    private var gridSize = SearchBottomBarGridSize(rows = 1, columns = 5)
    private var gridMetrics: SearchBottomBarGridMetrics? = null
    private var group: SearchBottomBarGroup? = null
    private var snapshot = emptyList<BottomBarPreviewPin>()
    // An earlier save can emit while a later drag is waiting for its own save.
    private val pendingOrders = ArrayDeque<List<String>>()
    private var dragStart: List<String>? = null
    private var showLabels = false
    private var removing = false
    private var addPin: () -> Unit = {}
    private var removePin: (String) -> Unit = {}
    private var reorder: (List<String>, List<String>) -> Unit = { _, _ -> }

    private val dragHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT, 0,
    ) {
        override fun isLongPressDragEnabled(): Boolean = !removing && adapter.itemCount > 1

        override fun onMove(
            recyclerView: RecyclerView,
            viewHolder: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder,
        ): Boolean = dragStart != null && adapter.move(
            viewHolder.bindingAdapterPosition, target.bindingAdapterPosition,
        )

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
            super.onSelectedChanged(viewHolder, actionState)
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                dragStart = adapter.keys()
            } else if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) {
                val before = dragStart ?: return
                dragStart = null
                submitOrder(before)
                displaySnapshot()
            }
        }
    })

    init {
        binding.pinsGrid.layoutManager = grid
        binding.pinsGrid.adapter = adapter
        dragHelper.attachToRecyclerView(binding.pinsGrid)
        binding.addPin.setOnClickListener {
            setRemoving(false)
            addPin()
        }
        binding.removePins.setOnClickListener { setRemoving(!removing) }
    }

    internal fun render(
        group: SearchBottomBarGroup,
        pins: List<BottomBarPreviewPin>,
        showLabels: Boolean,
        onAdd: () -> Unit,
        onRemove: (String) -> Unit,
        onReorder: (List<String>, List<String>) -> Unit,
        gridSize: SearchBottomBarGridSize,
    ) {
        val groupChanged = this.group != group
        val gridChanged = this.gridSize != gridSize
        val keys = pins.map { it.key }
        if (groupChanged) {
            if (binding.pinsGrid.adapter == null) binding.pinsGrid.adapter = adapter
            cancelDrag()
            pendingOrders.clear()
            removing = false
        } else if (keys != snapshot.map { it.key }) {
            val confirmed = pendingOrders.indexOf(keys)
            if (confirmed == -1) pendingOrders.clear()
            else repeat(confirmed + 1) { pendingOrders.removeFirst() }

            // A concurrent add/remove invalidates the drag's positions.
            if (dragStart?.let { it.toSet() != keys.toSet() } == true) cancelDrag()
        }
        this.group = group
        this.snapshot = pins
        this.showLabels = showLabels
        this.gridSize = gridSize
        addPin = onAdd
        removePin = onRemove
        reorder = onReorder

        if (dragStart == null) {
            displaySnapshot()
        } else if (gridChanged) {
            requestLayout()
        }
        if (groupChanged) binding.pinsGrid.scrollToPosition(0)
    }

    internal fun clear() {
        cancelDrag()
        isVisible = false
        binding.pinsGrid.adapter = null
        adapter.display(emptyList(), showLabels = false, removing = false)
        pendingOrders.clear()
        snapshot = emptyList()
        group = null
        addPin = {}
        removePin = {}
        reorder = { _, _ -> }
    }

    internal fun resetPendingOrder(group: SearchBottomBarGroup? = this.group) {
        if (group != this.group) return
        pendingOrders.clear()
        if (dragStart == null) displaySnapshot()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked != MotionEvent.ACTION_CANCEL || dragStart == null) return super.dispatchTouchEvent(ev)
        dragStart = null
        val handled = super.dispatchTouchEvent(ev)
        displaySnapshot()
        return handled
    }

    override fun onDetachedFromWindow() {
        if (dragStart != null) {
            cancelDrag()
            displaySnapshot()
        }
        super.onDetachedFromWindow()
    }

    private fun cancelDrag() {
        if (dragStart == null) return
        dragStart = null
        // Deliver cancellation while the helper can clear its selection and stop auto-scrolling.
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        try {
            binding.pinsGrid.onTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    private fun submitOrder(before: List<String>) {
        val after = adapter.keys()
        if (before == after) return
        pendingOrders.addLast(after)
        reorder(before, after)
    }

    private fun setRemoving(active: Boolean) {
        if (removing == active) return
        cancelDrag()
        removing = active
        displaySnapshot()
    }

    private fun displaySnapshot() {
        val pins = pendingOrders.lastOrNull()?.let { pending ->
            val byKey = snapshot.associateBy { it.key }
            pending.mapNotNull(byKey::get)
        } ?: snapshot
        if (pins.isEmpty()) removing = false
        binding.emptyPins.isVisible = pins.isEmpty()
        binding.pinsGrid.isVisible = pins.isNotEmpty()
        binding.pinPreviewHint.isInvisible = pins.isEmpty()
        binding.removePins.isEnabled = pins.isNotEmpty()
        binding.removePins.isChecked = removing
        binding.removePins.contentDescription = context.getString(
            if (removing) R.string.search_bottom_bar_finish_removing else R.string.menu_search_bottom_bar_unpin,
        )
        binding.pinPreviewHint.setText(
            if (removing) R.string.search_bottom_bar_remove_mode else R.string.search_bottom_bar_drag_to_sort,
        )

        adapter.display(pins, showLabels, removing)
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (adapter.itemCount > 0) {
            val gridView = binding.pinsGrid
            val contentWidth = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight -
                binding.root.paddingLeft - binding.root.paddingRight - gridView.paddingLeft - gridView.paddingRight
            val metrics = measureSearchBottomBarGrid(
                contentWidth, adapter.itemCount, gridSize, resources.displayMetrics.density,
            )
            if (grid.spanCount != metrics.columns) grid.spanCount = metrics.columns
            if (gridMetrics != metrics) {
                gridMetrics = metrics
                for (index in 0 until gridView.childCount) {
                    val holder = gridView.getChildViewHolder(gridView.getChildAt(index)) as PinHolder
                    holder.binding.applyGridMetrics(metrics)
                }
            }
            val sample = measureTile
            sample.applyGridMetrics(metrics)
            sample.label.isVisible = adapter.showsLabels
            sample.root.measure(
                MeasureSpec.makeMeasureSpec(metrics.columnWidth(0), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            )
            gridView.layoutParams.height = sample.root.measuredHeight * metrics.rows +
                gridView.paddingTop + gridView.paddingBottom
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private inner class PinsAdapter : RecyclerView.Adapter<PinHolder>() {
        private val pins = mutableListOf<BottomBarPreviewPin>()
        var showsLabels = false
            private set
        private var removalsEnabled = false

        override fun getItemCount(): Int = pins.size

        fun keys(): List<String> = pins.map { it.key }

        fun move(from: Int, to: Int): Boolean {
            if (from == to || from !in pins.indices || to !in pins.indices) return false
            pins.add(to, pins.removeAt(from))
            notifyItemMoved(from, to)
            return true
        }

        fun display(items: List<BottomBarPreviewPin>, showLabels: Boolean, removing: Boolean) {
            if (items == pins && showsLabels == showLabels && removalsEnabled == removing) return
            pins.clear()
            pins.addAll(items)
            showsLabels = showLabels
            removalsEnabled = removing
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PinHolder {
            val tile = SearchBottomBarItemBinding.inflate(inflater, parent, false)
            tile.root.layoutParams.width = ViewGroup.LayoutParams.MATCH_PARENT
            return PinHolder(tile)
        }

        override fun onBindViewHolder(holder: PinHolder, position: Int) {
            val pin = pins[position]
            val result = pin.result
            val (label, placeholder) = when (result) {
                is SearchResult.AppResult -> result.app.name to R.drawable.baseline_image_24
                is SearchResult.ContactResult -> result.contact.name to R.drawable.person_24px
                is SearchResult.ShortcutResult -> result.title to R.drawable.baseline_settings_24
                else -> context.getString(R.string.search_bottom_bar_unavailable_item) to R.drawable.baseline_image_24
            }
            with(holder.binding) {
                gridMetrics?.let { applyGridMetrics(it) }
                this.label.text = label
                this.label.isVisible = showsLabels
                val description = if (result is SearchResult.ContactResult) {
                    context.getString(R.string.contact_result_label, label, result.contact.phoneNumber)
                } else {
                    label
                }
                root.contentDescription = if (removalsEnabled) {
                    context.getString(
                        R.string.search_bottom_bar_pin_action_description,
                        context.getString(R.string.menu_search_bottom_bar_unpin),
                        description,
                    )
                } else {
                    description
                }
                root.setOnLongClickListener(if (removalsEnabled) View.OnLongClickListener {
                    removePin(pin.key)
                    true
                } else null)
                root.isLongClickable = removalsEnabled
                root.isClickable = false
                icon.applyGlobalImageRoundPercent = false
                val iconInset = gridMetrics?.iconSize?.div(6) ?: 6.dp2px.toInt()
                icon.setImageWithBackplate(placeholder, iconInset = iconInset)
                icon.setBadge(if (removalsEnabled) R.drawable.remove_24px else null)
                holder.moveActions.forEach { ViewCompat.removeAccessibilityAction(root, it) }
                holder.moveActions = if (!removalsEnabled && itemCount > 1) {
                    listOf(
                        ViewCompat.addAccessibilityAction(root, context.getString(R.string.quick_setup_move_up)) { _, _ ->
                            moveForAccessibility(holder, -1)
                        },
                        ViewCompat.addAccessibilityAction(root, context.getString(R.string.quick_setup_move_down)) { _, _ ->
                            moveForAccessibility(holder, 1)
                        },
                    )
                } else {
                    emptyList()
                }
            }

            val appContext = context.applicationContext
            holder.iconJob?.cancel()
            if (result == null || result is SearchResult.ContactResult && result.contact.photoUri == null) {
                holder.iconJob = null
                return
            }
            holder.iconJob = this@SearchBottomBarPinsPreview.findViewTreeLifecycleOwner()?.lifecycleScope?.launch {
                val image = withContext(Dispatchers.IO) {
                    when (result) {
                        is SearchResult.AppResult -> IconHelper.getIcon(appContext, result.app.pkgName)
                        is SearchResult.ContactResult ->
                            IconImageIO.read(appContext, result.contact.photoUri?.toUri(), 128, 128)
                        is SearchResult.ShortcutResult -> IconHelper.getIcon(appContext, "com.android.settings")
                        else -> null
                    }
                }
                if (image != null) {
                    holder.binding.icon.applyGlobalImageRoundPercent = true
                    holder.binding.icon.setImage(image)
                    holder.binding.icon.clearTint()
                }
            }
        }

        override fun onViewAttachedToWindow(holder: PinHolder) {
            // A cached holder can reattach without being rebound after a width change.
            gridMetrics?.let { holder.binding.applyGridMetrics(it) }
        }

        private fun moveForAccessibility(holder: PinHolder, offset: Int): Boolean {
            if (removalsEnabled || dragStart != null) return false
            val before = keys()
            val from = holder.bindingAdapterPosition
            if (!move(from, from + offset)) return false
            submitOrder(before)
            return true
        }

        override fun onViewRecycled(holder: PinHolder) {
            holder.iconJob?.cancel()
            holder.iconJob = null
            holder.binding.root.setOnLongClickListener(null)
            holder.binding.root.contentDescription = null
            holder.binding.label.text = null
        }
    }

    private class PinHolder(val binding: SearchBottomBarItemBinding) : RecyclerView.ViewHolder(binding.root) {
        var iconJob: Job? = null
        var moveActions = emptyList<Int>()
    }
}
