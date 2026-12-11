package io.github.lumiagg.gestureevo.search

import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.search.config.SearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchBottomBarTest {
    @Test
    fun readsRowsAndColumnsIndependentlyForEachGroup() {
        val apps = SearchBottomBarGroup.PINNED_APPS
        val shortcuts = SearchBottomBarGroup.SHORTCUTS
        val preferences = preferencesOf(
            intPreferencesKey(apps.rowsKey) to 2,
            intPreferencesKey(shortcuts.columnsKey) to 20,
        )

        assertEquals(SearchBottomBarGridSize(rows = 2, columns = 5), apps.gridSize(preferences))
        assertEquals(SearchBottomBarGridSize(rows = 1, columns = 8), shortcuts.gridSize(preferences))
    }

    @Test
    fun measuresEightSavedRowsAndKeepsIconsUsable() {
        val apps = SearchBottomBarGroup.PINNED_APPS
        val preferences = preferencesOf(intPreferencesKey(apps.rowsKey) to 8)
        val size = apps.gridSize(preferences)
        val metrics = measureSearchBottomBarGrid(360, 43, size, 1f)
        val itemIndices = (0 until metrics.horizontalSlotCount(43))
            .map(metrics::itemIndexForHorizontalSlot)

        assertEquals(8, size.rows)
        assertEquals(8, metrics.rows)
        assertTrue(metrics.verticalPadding >= 4)
        assertTrue(metrics.iconSize >= 28)
        assertEquals(40, itemIndices[40])
        assertEquals((0 until 43).toSet(), itemIndices.filter { it < 43 }.toSet())
    }

    @Test
    fun spreadsColumnsAcrossAvailableWidthAndShrinksIconsForDenserGrids() {
        val sparse = measureSearchBottomBarGrid(317, 18, SearchBottomBarGridSize(1, 4), 1f)
        val moreColumns = measureSearchBottomBarGrid(317, 18, SearchBottomBarGridSize(1, 8), 1f)
        val moreRows = measureSearchBottomBarGrid(317, 18, SearchBottomBarGridSize(3, 4), 1f)
        val narrow = measureSearchBottomBarGrid(220, 18, SearchBottomBarGridSize(1, 8), 1f)

        assertEquals(317, (0 until moreColumns.columns).sumOf(moreColumns::columnWidth))
        assertTrue(moreColumns.iconSize < sparse.iconSize)
        assertTrue(moreRows.iconSize < sparse.iconSize)
        assertTrue(moreRows.verticalPadding < sparse.verticalPadding)
        assertTrue(narrow.iconSize < moreColumns.iconSize)
        assertEquals(8, narrow.columns)
    }

    @Test
    fun mapsHorizontalSlotsToTheSameOrderingAsThePreview() {
        val grid = measureSearchBottomBarGrid(320, 8, SearchBottomBarGridSize(2, 3), 1f)
        val rendered = (0 until grid.horizontalSlotCount(8)).map(grid::itemIndexForHorizontalSlot)
        val sparse = measureSearchBottomBarGrid(320, 2, SearchBottomBarGridSize(3, 3), 1f)

        assertEquals(listOf(0, 3, 1, 4, 2, 5, 6, 9, 7, 10, 8, 11), rendered)
        assertEquals(1, sparse.rows)
        assertEquals(listOf(0, 1, 2), (0 until sparse.horizontalSlotCount(2)).map(sparse::itemIndexForHorizontalSlot))
    }
    @Test
    fun resolvesPinsInSavedOrderAndSkipsMissingEntries() {
        val app = SearchResult.AppResult(APPModel("Maps", "example.maps"))
        val shortcut = SearchResult.ShortcutResult("Directions", "example://directions", settingsRowId = 1)
        val keys = listOf(requireNotNull(shortcut.pinKey()), "app:0:missing", requireNotNull(app.pinKey()))

        assertEquals(listOf(shortcut, app), resolveBottomBarPins(keys, listOf(app, shortcut)))
    }

    @Test
    fun dragOrderPreservesNewPinsAndDoesNotRestoreRemovedPins() {
        val original = listOf("a", "b", "c", "d")
        val reordered = listOf("d", "a", "b", "c")
        val current = listOf("a", "added", "c", "d")

        assertEquals(listOf("d", "added", "a", "c"), applyBottomBarPinOrder(current, original, reordered))
        assertEquals(reordered, applyBottomBarPinOrder(original, original, reordered))
    }

    @Test
    fun rejectsAnOrderThatChangesWhichPinsAreBeingSorted() {
        val current = listOf("a", "b")

        assertEquals(current, applyBottomBarPinOrder(current, current, listOf("b", "b")))
        assertEquals(current, applyBottomBarPinOrder(current, current, listOf("b", "c")))
    }

    @Test
    fun reservesRoomForAResultOnlyWhenBothAreasFit() {
        assertEquals(100, bottomBarHeightLimit(150, 50, hasResults = true))
        assertEquals(150, bottomBarHeightLimit(150, 50, hasResults = false))
        assertEquals(55, bottomBarHeightLimit(55, 50, hasResults = true))
        assertEquals(0, bottomBarHeightLimit(-10, 50, hasResults = true))
    }
}
