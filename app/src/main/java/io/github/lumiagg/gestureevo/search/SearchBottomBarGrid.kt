package io.github.lumiagg.gestureevo.search

import io.github.lumiagg.gestureevo.databinding.SearchBottomBarItemBinding
import kotlin.math.roundToInt

internal data class SearchBottomBarGridSize(val rows: Int = 1, val columns: Int = 5) {
    companion object {
        val ROWS = 1..8
        val COLUMNS = 1..8
    }
}

internal data class SearchBottomBarGridMetrics(
    val rows: Int,
    val columns: Int,
    val iconSize: Int,
    val horizontalPadding: Int,
    val verticalPadding: Int,
    private val width: Int,
) {
    private val pageSize: Int
        get() = rows * columns

    fun columnWidth(column: Int): Int =
        width / columns + if (column < width % columns) 1 else 0

    fun horizontalSlotCount(itemCount: Int): Int =
        if (itemCount == 0 || pageSize == 0) 0 else (1 + (itemCount - 1) / pageSize) * pageSize

    // A horizontal GridLayoutManager fills columns first. Keep the saved order across each row.
    fun itemIndexForHorizontalSlot(slot: Int): Int {
        val pageStart = slot / pageSize * pageSize
        val slotInPage = slot % pageSize
        val column = slotInPage / rows
        val row = slotInPage % rows
        return pageStart + row * columns + column
    }
}

internal fun measureSearchBottomBarGrid(
    availableWidth: Int,
    itemCount: Int,
    gridSize: SearchBottomBarGridSize,
    density: Float,
): SearchBottomBarGridMetrics {
    fun dp(value: Int): Int = (value * density).roundToInt()

    val columns = gridSize.columns
    val width = availableWidth.coerceAtLeast(columns)
    val cellWidth = width / columns
    val rows = if (itemCount == 0) 0 else (1 + (itemCount - 1) / columns).coerceAtMost(gridSize.rows)
    val rowIconBudget = (dp(180) / gridSize.rows).coerceAtLeast(dp(48))
    val iconBudget = minOf(cellWidth, rowIconBudget)
    val iconSize = (iconBudget * 0.6f).roundToInt().coerceIn(1, dp(48).coerceAtLeast(1))
    return SearchBottomBarGridMetrics(
        rows = rows,
        columns = columns,
        iconSize = iconSize,
        horizontalPadding = minOf(dp(4), (cellWidth - iconSize) / 2),
        verticalPadding = dp((10 - 2 * gridSize.rows).coerceAtLeast(4)),
        width = width,
    )
}

internal fun SearchBottomBarItemBinding.applyGridMetrics(metrics: SearchBottomBarGridMetrics) {
    val paddingX = metrics.horizontalPadding
    val paddingY = metrics.verticalPadding
    if (root.paddingStart != paddingX || root.paddingEnd != paddingX ||
        root.paddingTop != paddingY || root.paddingBottom != paddingY
    ) {
        root.setPaddingRelative(paddingX, paddingY, paddingX, paddingY)
    }
    val iconParams = icon.layoutParams
    if (iconParams.width != metrics.iconSize || iconParams.height != metrics.iconSize) {
        iconParams.width = metrics.iconSize
        iconParams.height = metrics.iconSize
        icon.layoutParams = iconParams
    }
    icon.updateBackplateIconInset(metrics.iconSize / 6)
}
