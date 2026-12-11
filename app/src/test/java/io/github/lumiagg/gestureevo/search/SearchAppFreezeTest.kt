package io.github.lumiagg.gestureevo.search

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchAppFreezeTest {
    @Test
    fun togglesInTheOppositeDirectionOfTheCurrentPackageState() = runBlocking {
        var enabled = true
        val setEnabled: suspend (Boolean) -> Boolean = {
            enabled = it
            true
        }

        assertEquals(SearchAppFreezeChange.FROZEN, toggleSearchAppFreeze({ enabled }, setEnabled))
        assertEquals(false, enabled)
        assertEquals(SearchAppFreezeChange.UNFROZEN, toggleSearchAppFreeze({ enabled }, setEnabled))
        assertEquals(true, enabled)
    }

    @Test
    fun leavesUnknownPackagesAloneAndReportsUnsuccessfulCommands() = runBlocking {
        assertEquals(
            SearchAppFreezeChange.FAILED,
            toggleSearchAppFreeze({ null }) { error("No command expected for an unavailable package") }
        )
        assertEquals(SearchAppFreezeChange.FAILED, toggleSearchAppFreeze({ true }) { false })
    }
}
