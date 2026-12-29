package io.github.lumiagg.gestureevo.search

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchAppFreezeTest {
    @Test
    fun searchesReadOnlyNewAndChangedPackagesAndRecheckAfterRestart() = runBlocking {
        val state = SearchAppFreezeState()
        val reads = mutableListOf<String>()
        val displays = Channel<Set<String>>(Channel.UNLIMITED)
        fun observe() = launch {
            state.observe({ pkg ->
                reads.add(pkg)
                pkg != "frozen"
            }) { displays.trySend(it) }
        }
        suspend fun displayed() = withTimeout(5_000L) { displays.receive() }
        state.track(setOf("pinned", "frozen"))
        val first = observe()
        assertEquals(setOf("frozen"), displayed())
        assertEquals(listOf("pinned", "frozen"), reads)
        reads.clear()
        state.track(setOf("pinned", "frozen", "new"))
        assertEquals(setOf("frozen"), displayed())
        assertEquals(listOf("new"), reads)
        reads.clear()
        state.invalidate("other")
        state.invalidate("pinned")
        assertEquals(setOf("frozen"), displayed())
        assertEquals(listOf("pinned"), reads)
        state.track(setOf("pinned", "new"))
        assertEquals(emptySet<String>(), displayed())
        first.cancelAndJoin()

        reads.clear()
        val second = observe()
        assertEquals(emptySet<String>(), displayed())
        assertEquals(listOf("pinned", "new"), reads)
        second.cancelAndJoin()
    }

    @Test
    fun simultaneousLongPressesHaveOneOwnerPerPackage() {
        val state = SearchAppFreezeState()
        assertTrue(state.beginChange("one"))
        assertTrue(state.isChanging("one"))
        assertFalse(state.beginChange("one"))
        assertTrue(state.beginChange("two"))
        state.finishChange("one")
        assertFalse(state.isChanging("one"))
        assertTrue(state.isChanging("two"))
        assertTrue(state.beginChange("one"))
    }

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
