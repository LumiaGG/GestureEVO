package io.github.lumiagg.gestureevo.search

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.SearchBottomBarItemBinding
import io.github.lumiagg.gestureevo.search.config.SearchResult
import io.github.lumiagg.gestureevo.utils.dp2px
import io.github.lumiagg.gestureevo.utils.icon.IconHelper
import io.github.lumiagg.gestureevo.utils.icon.IconImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SearchBottomBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {
    private val sectionGap = 4.dp2px.toInt()
    private val sectionList = LinearLayout(context).apply {
        orientation = VERTICAL
        setPaddingRelative(8.dp2px.toInt(), sectionGap, 8.dp2px.toInt(), 8.dp2px.toInt())
    }
    private val tileSample by lazy {
        SearchBottomBarItemBinding.inflate(LayoutInflater.from(context), sectionList, false)
    }
    private var sections = emptyList<SearchBottomBarSection>()
    private var frozenApps = emptySet<String>()
    private var onOpen: ((SearchResult, Boolean) -> Unit)? = null
    private val iconDispatcher = Dispatchers.IO.limitedParallelism(3)

    internal var preferredHeight = 0
        private set

    internal var heightLimit = Int.MAX_VALUE
        set(value) {
            if (field == value) return
            field = value
            if (isVisible) requestLayout()
        }

    init {
        orientation = VERTICAL
        addView(ScrollView(context).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            addView(sectionList, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    internal fun render(groups: List<SearchBottomBarSection>, open: (SearchResult, Boolean) -> Unit) {
        onOpen = open
        val visibleGroups = groups.filter { it.items.isNotEmpty() }
        if (sections == visibleGroups) return

        val availableWidth = sectionWidth(width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels)
        visibleGroups.forEachIndexed { index, group ->
            if (sections.getOrNull(index) != group) {
                if (index < sectionList.childCount) sectionList.removeViewAt(index)
                sectionList.addView(SectionView(group, index, availableWidth), index)
            }
        }
        while (sectionList.childCount > visibleGroups.size) {
            sectionList.removeViewAt(sectionList.childCount - 1)
        }
        sections = visibleGroups
        updateSectionSizes(availableWidth)
        isVisible = visibleGroups.isNotEmpty()
    }

    internal fun setFrozenApps(packages: Set<String>) {
        val previous = frozenApps
        if (packages == previous) return
        frozenApps = packages
        for (index in 0 until sectionList.childCount) {
            (sectionList.getChildAt(index) as SectionView).updateFrozenApps(previous)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            resources.displayMetrics.widthPixels
        } else {
            MeasureSpec.getSize(widthMeasureSpec)
        }
        updateSectionSizes(sectionWidth(width))
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val height = if (mode == MeasureSpec.EXACTLY) {
            heightMeasureSpec
        } else {
            val available = if (mode == MeasureSpec.UNSPECIFIED) {
                Int.MAX_VALUE
            } else {
                MeasureSpec.getSize(heightMeasureSpec)
            }
            MeasureSpec.makeMeasureSpec(minOf(available, heightLimit, preferredHeight), MeasureSpec.AT_MOST)
        }
        super.onMeasure(widthMeasureSpec, height)
    }

    private fun sectionWidth(width: Int): Int =
        (width - paddingLeft - paddingRight - sectionList.paddingLeft - sectionList.paddingRight).coerceAtLeast(1)

    private fun updateSectionSizes(availableWidth: Int) {
        if (sections.isEmpty()) {
            preferredHeight = 0
            return
        }
        var height = sectionList.paddingTop + sectionList.paddingBottom + (sections.size - 1) * sectionGap
        for (index in sections.indices) {
            val sectionView = sectionList.getChildAt(index) as SectionView
            sectionView.updateSize(availableWidth)
            height += sectionView.layoutParams.height
        }
        preferredHeight = height
    }

    private inner class SectionView(
        private val section: SearchBottomBarSection,
        index: Int,
        initialWidth: Int,
    ) : RecyclerView(this@SearchBottomBarView.context) {
        private val items = SectionAdapter(section, measureGrid(initialWidth))
        private var measuredWidthPx = 0

        init {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0).apply {
                if (index > 0) topMargin = sectionGap
            }
            layoutManager = GridLayoutManager(context, items.metrics.rows, RecyclerView.HORIZONTAL, false).apply {
                setRecycleChildrenOnDetach(true)
            }
            adapter = items
            itemAnimator = null
            overScrollMode = OVER_SCROLL_NEVER
        }

        private fun measureGrid(availableWidth: Int): SearchBottomBarGridMetrics =
            measureSearchBottomBarGrid(
                availableWidth, section.items.size, section.gridSize, resources.displayMetrics.density
            )

        fun updateFrozenApps(previous: Set<String>) {
            for (index in 0 until childCount) {
                val holder = getChildViewHolder(getChildAt(index)) as ItemHolder
                items.updateAppState(holder, previous)
            }
        }

        fun updateSize(availableWidth: Int) {
            // Sections are immutable. Keyboard animation can remeasure them every frame.
            if (availableWidth == measuredWidthPx) return
            val metrics = if (measuredWidthPx == 0) items.metrics else measureGrid(availableWidth)
            measuredWidthPx = availableWidth
            items.metrics = metrics
            for (index in 0 until childCount) {
                val holder = getChildViewHolder(getChildAt(index)) as ItemHolder
                val position = holder.bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) items.resize(holder, position)
            }

            tileSample.applyGridMetrics(metrics)
            tileSample.label.isVisible = section.showLabels
            tileSample.root.measure(
                MeasureSpec.makeMeasureSpec(metrics.columnWidth(0), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            )
            val height = tileSample.root.measuredHeight * metrics.rows
            if (layoutParams.height != height) {
                layoutParams.height = height
                requestLayout()
            }
        }
    }

    private inner class SectionAdapter(
        private val section: SearchBottomBarSection,
        var metrics: SearchBottomBarGridMetrics,
    ) : RecyclerView.Adapter<ItemHolder>() {
        override fun getItemCount(): Int = metrics.horizontalSlotCount(section.items.size)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ItemHolder =
            ItemHolder(SearchBottomBarItemBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onViewAttachedToWindow(holder: ItemHolder) {
            val position = holder.bindingAdapterPosition
            if (position != RecyclerView.NO_POSITION) resize(holder, position)
            updateAppState(holder)
        }

        fun updateAppState(holder: ItemHolder, previous: Set<String>? = null) {
            val position = holder.bindingAdapterPosition
            if (position == RecyclerView.NO_POSITION) return
            val result = resultAt(position) as? SearchResult.AppResult ?: return
            val packageName = result.app.pkgName
            if (previous == null || (packageName in previous) != (packageName in frozenApps)) {
                bindAppState(holder.binding, result)
            }
        }

        private fun resultAt(position: Int): SearchResult? =
            section.items.getOrNull(metrics.itemIndexForHorizontalSlot(position))

        private fun bindAppState(binding: SearchBottomBarItemBinding, result: SearchResult.AppResult) {
            val frozen = result.app.pkgName in frozenApps
            binding.icon.setSearchAppIconFrozen(frozen)
            binding.root.contentDescription = if (frozen) {
                context.getString(R.string.search_app_frozen_description, result.app.name)
            } else {
                result.app.name
            }
        }

        fun resize(holder: ItemHolder, position: Int) {
            val column = position / metrics.rows % metrics.columns
            val width = metrics.columnWidth(column)
            val root = holder.itemView
            if (root.layoutParams.width != width) {
                root.layoutParams.width = width
                root.requestLayout()
            }
            holder.binding.applyGridMetrics(metrics)
        }

        override fun onBindViewHolder(holder: ItemHolder, position: Int) {
            resize(holder, position)
            holder.iconJob?.cancel()
            holder.iconJob = null
            val result = resultAt(position)
            val binding = holder.binding
            val tile = binding.root
            tile.visibility = if (result == null) View.INVISIBLE else View.VISIBLE
            tile.isFocusable = result != null
            tile.importantForAccessibility = if (result == null) {
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            } else {
                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            }
            binding.label.isVisible = section.showLabels
            if (result !is SearchResult.AppResult) binding.icon.setSearchAppIconFrozen(false)
            if (result == null) {
                binding.label.text = ""
                binding.icon.setImage(null)
                tile.contentDescription = null
                tile.setOnClickListener(null)
                tile.setOnLongClickListener(null)
                tile.isClickable = false
                tile.isLongClickable = false
                return
            }
            val (label, placeholder) = when (result) {
                is SearchResult.AppResult -> result.app.name to R.drawable.baseline_image_24
                is SearchResult.ContactResult -> result.contact.name to R.drawable.person_24px
                is SearchResult.ShortcutResult -> result.title to R.drawable.baseline_settings_24
                else -> error("Unsupported search bottom bar result")
            }
            binding.label.text = label
            when (result) {
                is SearchResult.AppResult -> bindAppState(binding, result)
                is SearchResult.ContactResult -> {
                    tile.contentDescription = context.getString(
                        R.string.contact_result_label, label, result.contact.phoneNumber
                    )
                }
                else -> tile.contentDescription = label
            }
            tile.setOnClickListener { onOpen?.invoke(result, false) }
            val opensInFreeform = result is SearchResult.AppResult || result is SearchResult.ShortcutResult
            tile.setOnLongClickListener(if (opensInFreeform) View.OnLongClickListener {
                onOpen?.invoke(result, true)
                true
            } else null)
            tile.isLongClickable = opensInFreeform
            binding.icon.applyGlobalImageRoundPercent = false
            binding.icon.setImageWithBackplate(placeholder, iconInset = metrics.iconSize / 6)

            val appContext = context.applicationContext
            holder.iconJob = this@SearchBottomBarView.findViewTreeLifecycleOwner()?.lifecycleScope?.launch {
                val image = withContext(iconDispatcher) {
                    when (result) {
                        is SearchResult.AppResult -> IconHelper.getIcon(appContext, result.app.pkgName)
                        is SearchResult.ContactResult ->
                            IconImageIO.read(appContext, result.contact.photoUri?.toUri(), 128, 128)
                        is SearchResult.ShortcutResult -> IconHelper.getIcon(appContext, "com.android.settings")
                        else -> null
                    }
                }
                if (image != null && (result !is SearchResult.ContactResult ||
                        ContactSearchHelper.hasContactPermission(appContext))) {
                    binding.icon.applyGlobalImageRoundPercent = true
                    binding.icon.setImage(image)
                    binding.icon.clearTint()
                }
            }
        }

        override fun onViewRecycled(holder: ItemHolder) {
            holder.iconJob?.cancel()
            holder.iconJob = null
            holder.binding.icon.setImage(null)
            holder.binding.label.text = ""
            holder.itemView.contentDescription = null
            holder.itemView.setOnClickListener(null)
            holder.itemView.setOnLongClickListener(null)
        }
    }

    private class ItemHolder(val binding: SearchBottomBarItemBinding) : RecyclerView.ViewHolder(binding.root) {
        var iconJob: Job? = null
    }
}
