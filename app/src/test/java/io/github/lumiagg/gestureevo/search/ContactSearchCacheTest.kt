package io.github.lumiagg.gestureevo.search

import io.github.lumiagg.gestureevo.db.ContactModel
import io.github.lumiagg.gestureevo.db.ContactPhoneRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactSearchCacheTest {
    private val cache = ContactSearchCache()
    private val old = ContactModel().apply { phoneNumber = "1234" }
    private val fresh = ContactModel().apply { phoneNumber = "5234" }
    private var allowed = true
    private var marker = 100L
    private var rows = listOf(old)
    private var readPhoneBook: suspend () -> List<ContactModel> = { listOf(fresh) }
    private var afterLookup: () -> Unit = {}
    private var afterReplace: () -> Unit = {}
    private var changed = false
    private var versionChecks = 0
    private var numberReads = 0
    private val source = object : ContactSearchData {
        override suspend fun canRead() = allowed
        override suspend fun lastSync() = marker
        override suspend fun markSync(time: Long) { marker = time }
        override fun hasChangesSince(time: Long): Boolean {
            versionChecks++
            return changed
        }
        override suspend fun contacts() = readPhoneBook()
        override suspend fun replace(contacts: List<ContactModel>) {
            rows = contacts
            afterReplace()
        }
        override suspend fun phoneRows(): List<ContactPhoneRow> {
            numberReads++
            return rows.mapIndexed { index, row -> ContactPhoneRow(index, row.contactId, row.phoneNumber) }
        }
        override suspend fun find(query: String, phoneIds: List<Int>) = phoneIds.map(rows::get).also { afterLookup() }
    }

    private fun observe(changes: Flow<Unit>) =
        cache.observe(changes) { force -> cache.sync(source, force) }

    @Test
    fun revocationHidesAndClearsCachedNumbersAndRegrantRefreshesUnchangedContacts() = runBlocking {
        assertEquals(listOf(old), cache.search(source, "234"))
        allowed = false
        assertTrue(cache.search(source, "234").isEmpty())
        assertTrue(rows.isEmpty())
        assertEquals(0L, marker)

        allowed = true
        cache.sync(source, force = false)
        assertEquals(listOf(fresh), cache.search(source, "234"))
    }

    @Test
    fun typingAndBackspacingReuseTheNumberIndexUntilThePageCloses() = runBlocking {
        val session = launch(start = CoroutineStart.UNDISPATCHED) {
            observe(flow { emit(Unit); awaitCancellation() }).collect {}
        }
        assertEquals(listOf(old), cache.search(source, "2"))
        assertEquals(listOf(old), cache.search(source, "23"))
        assertEquals(listOf(old), cache.search(source, "2"))
        assertEquals(1, versionChecks)
        assertEquals(1, numberReads)
        session.cancelAndJoin()

        rows = listOf(fresh)
        observe(flowOf(Unit)).toList()
        assertTrue(cache.search(source, "1").isEmpty())
        assertEquals(2, versionChecks)
        assertEquals(2, numberReads)
    }

    @Test
    fun deletingTheLastNumberTriggersARefreshEvenWhenNoRemainingContactWasUpdated() = runBlocking {
        readPhoneBook = { emptyList() }
        val updates = observe(flow {
            emit(Unit)
            assertEquals(listOf(old), cache.search(source, "234"))
            emit(Unit)
        }).toList()
        assertEquals(listOf(Unit), updates)
        assertTrue(cache.search(source, "234").isEmpty())
        assertTrue(rows.isEmpty())
    }

    @Test
    fun firstQueryWaitsForObserverRegistrationAndOnlyOneInitialSync() = runBlocking {
        marker = 0L
        var reads = 0
        readPhoneBook = {
            reads++
            listOf(fresh)
        }
        val registered = CompletableDeferred<Unit>()
        val session = launch(start = CoroutineStart.UNDISPATCHED) {
            observe(flow {
                registered.await()
                emit(Unit)
                awaitCancellation()
            }).collect {}
        }
        val first = async(start = CoroutineStart.UNDISPATCHED) { cache.search(source, "234") }
        assertFalse(first.isCompleted)
        first.cancelAndJoin()
        val latest = async(start = CoroutineStart.UNDISPATCHED) { cache.search(source, "523") }
        registered.complete(Unit)
        assertEquals(listOf(fresh), latest.await())
        assertEquals(1, reads)
        session.cancelAndJoin()
    }

    @Test
    fun aChangeWhileSearchWasClosedIsAppliedOnReentry() = runBlocking {
        changed = true
        assertEquals(listOf(Unit), observe(flowOf(Unit)).toList())
        assertEquals(listOf(fresh), cache.search(source, "234"))
    }

    @Test
    fun replacingNumbersWhileThePageIsOpenInvalidatesPreviouslyMatchedRowIds() = runBlocking {
        observe(flow {
            emit(Unit)
            assertEquals(listOf(old), cache.search(source, "1"))
            emit(Unit)
            assertTrue(cache.search(source, "1").isEmpty())
            assertEquals(listOf(fresh), cache.search(source, "5"))
        }).toList()
        assertEquals(2, numberReads)
    }

    @Test
    fun closingBeforeInitialSyncUnblocksTheWaitingQueryWithoutServingAnUntrustedCache() = runBlocking {
        marker = 0L
        val session = launch(start = CoroutineStart.UNDISPATCHED) {
            observe(flow { awaitCancellation() }).collect {}
        }
        val pending = async(start = CoroutineStart.UNDISPATCHED) { cache.search(source, "234") }
        session.cancelAndJoin()
        assertTrue(pending.await().isEmpty())
        assertEquals(0, numberReads)
    }

    @Test
    fun forcedRebuildCannotReadThePhoneBookWhenAccessIsDenied() = runBlocking {
        allowed = false
        readPhoneBook = { error("Denied access must not query the provider") }
        assertFalse(cache.sync(source, force = true))
        assertTrue(rows.isEmpty())
        assertEquals(0L, marker)
    }

    @Test
    fun revocationWhileTheProviderIsReadingDiscardsTheSnapshotAndBlocksWaitingSearches() = runBlocking {
        val reading = CompletableDeferred<Unit>()
        val finishRead = CompletableDeferred<Unit>()
        readPhoneBook = {
            reading.complete(Unit)
            finishRead.await()
            listOf(fresh)
        }
        val rebuild = async { cache.sync(source, force = true) }
        reading.await()
        val search = async { cache.search(source, "234") }
        allowed = false
        val purge = launch { cache.clearIfUnavailable(source) }
        finishRead.complete(Unit)
        assertFalse(rebuild.await())
        assertTrue(search.await().isEmpty())
        purge.join()
        assertTrue(rows.isEmpty())
        assertEquals(0L, marker)
    }

    @Test
    fun revocationDuringLookupDropsResultsBeforeTheyAreReturned() = runBlocking {
        afterLookup = { allowed = false }
        assertTrue(cache.search(source, "234").isEmpty())
        assertTrue(rows.isEmpty())
    }

    @Test
    fun revocationAtCommitInvalidatesTheNewSnapshotBeforeTheNextReader() = runBlocking {
        afterReplace = { allowed = false }
        assertFalse(cache.sync(source, force = true))
        assertEquals(0L, marker)
        assertTrue(rows.isEmpty())
    }

    @Test
    fun interruptedSyncAfterRevocationStillClearsTheSnapshotAndPropagatesCancellation() = runBlocking {
        afterReplace = {
            if (rows.isNotEmpty()) {
                allowed = false
                throw CancellationException()
            }
        }
        val failure = runCatching { cache.sync(source, force = true) }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertTrue(rows.isEmpty())
        assertEquals(0L, marker)
    }

    @Test
    fun permissionFailureFromTheProviderPurgesTheCacheEvenWhenThePrecheckPassed() = runBlocking {
        readPhoneBook = { throw SecurityException() }
        assertFalse(cache.sync(source, force = true))
        assertTrue(rows.isEmpty())
        assertEquals(0L, marker)
    }

    @Test
    fun providerFailurePreservesThePreviousSnapshotAndDoesNotAdvanceItsMarker() = runBlocking {
        readPhoneBook = { error("Provider unavailable") }
        val failure = runCatching { cache.sync(source, force = true) }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals(listOf(old), rows)
        assertEquals(100L, marker)
    }
}
