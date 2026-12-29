package io.github.lumiagg.gestureevo.search

import io.github.lumiagg.gestureevo.db.ContactModel
import io.github.lumiagg.gestureevo.search.config.SearchResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchResultDeliveryTest {
    private val primary = SearchResult.AppSettingsResult
    private val shortcut = SearchResult.ShortcutResult("Wi-Fi", "settings:wifi")
    private val history = SearchResult.HistoryResult("wifi")

    @Test fun firstResultArrivesBeforeSlowGroupsAndNeverMoves() = runBlocking {
        val slow = CompletableDeferred<List<SearchResult>>()
        val frames = mutableListOf<List<SearchResult>>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            deliverSearchResults(
                listOf(CompletableDeferred(listOf(primary)), slow, CompletableDeferred(listOf(history))),
                emptyMap(), emptySet(), allowPartial = true, canReadContacts = { true }
            ) { frames.add(it) }
        }
        assertEquals(listOf(listOf(primary)), frames)
        slow.complete(listOf(shortcut))
        job.join()
        assertEquals(listOf(primary, shortcut, history), frames.last())
        assertEquals(2, frames.size)
    }

    @Test fun latePinOwnsFirstPlaceAndHiddenMatchesNeverAppear() = runBlocking {
        val slow = CompletableDeferred<List<SearchResult>>()
        val frames = mutableListOf<List<SearchResult>>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            deliverSearchResults(
                listOf(CompletableDeferred(listOf(primary, shortcut)), slow),
                mapOf("history:wifi" to 0), setOf("shortcut:settings:wifi"), allowPartial = true, canReadContacts = { true }
            ) { frames.add(it) }
        }
        assertTrue(frames.isEmpty())
        slow.complete(listOf(history))
        job.join()
        assertEquals(listOf(listOf(history, primary)), frames)
    }

    @Test fun cancellationDiscardsLateResultsEvenIfProviderStillCompletes() = runBlocking {
        val slow = CompletableDeferred<List<SearchResult>>()
        val frames = mutableListOf<List<SearchResult>>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            deliverSearchResults(listOf(CompletableDeferred(listOf(primary)), slow), emptyMap(), emptySet(), true, { true }) {
                frames.add(it)
            }
        }
        job.cancelAndJoin()
        slow.complete(listOf(history))
        assertEquals(listOf(listOf(primary)), frames)
    }

    @Test fun refreshingAnExistingQueryDoesNotTemporarilyRemoveItsTail() = runBlocking {
        val slow = CompletableDeferred<List<SearchResult>>()
        val frames = mutableListOf<List<SearchResult>>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            deliverSearchResults(listOf(CompletableDeferred(listOf(primary)), slow), emptyMap(), emptySet(), false, { true }) {
                frames.add(it)
            }
        }
        assertTrue(frames.isEmpty())
        slow.complete(emptyList())
        job.join()
        assertEquals(listOf(listOf(primary)), frames)
    }

    @Test fun emptyPrefixesDoNotSignalCompletionBeforeTheFinalSource() = runBlocking {
        val slow = CompletableDeferred<List<SearchResult>>()
        val frames = mutableListOf<List<SearchResult>>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            deliverSearchResults(listOf(CompletableDeferred(emptyList()), slow), emptyMap(), emptySet(), true, { true }) {
                frames.add(it)
            }
        }
        assertTrue(frames.isEmpty())
        slow.complete(emptyList())
        job.join()
        assertEquals(listOf(emptyList<SearchResult>()), frames)
    }

    @Test fun revokedContactDoesNotSignalAnEmptyFirstResultWhileHistoryIsPending() = runBlocking {
        val contact = SearchResult.ContactResult(ContactModel())
        val historySource = CompletableDeferred<List<SearchResult>>()
        val frames = mutableListOf<List<SearchResult>>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            deliverSearchResults(
                listOf(CompletableDeferred(listOf(contact)), historySource),
                emptyMap(), emptySet(), allowPartial = true, canReadContacts = { false }
            ) { frames.add(it) }
        }
        assertTrue(frames.isEmpty())
        historySource.complete(listOf(history))
        job.join()
        assertEquals(listOf(listOf(history)), frames)
    }
}
