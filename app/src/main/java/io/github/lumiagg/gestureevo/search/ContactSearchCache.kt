package io.github.lumiagg.gestureevo.search

import io.github.lumiagg.gestureevo.db.ContactModel
import io.github.lumiagg.gestureevo.db.ContactPhoneRow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal interface ContactSearchData {
    suspend fun canRead(): Boolean
    suspend fun lastSync(): Long
    suspend fun markSync(time: Long)
    fun hasChangesSince(time: Long): Boolean
    suspend fun contacts(): List<ContactModel>
    suspend fun replace(contacts: List<ContactModel>)
    suspend fun phoneRows(): List<ContactPhoneRow>
    suspend fun find(query: String, phoneIds: List<Int>): List<ContactModel>
}

internal class ContactSearchCache {
    private val mutex = Mutex()
    private var cleared = false
    private var phoneIndex: ContactPhoneIndex? = null
    @Volatile private var initialSync: CompletableDeferred<Unit>? = null

    fun observe(changes: Flow<Unit>, refresh: suspend (force: Boolean) -> Boolean): Flow<Unit> = flow {
        val ready = CompletableDeferred<Unit>()
        mutex.withLock { initialSync = ready }
        try {
            changes.collect {
                val updated = refresh(ready.isCompleted)
                ready.complete(Unit)
                if (updated) emit(Unit)
            }
        } finally {
            ready.complete(Unit)
            withContext(NonCancellable) {
                mutex.withLock {
                    if (initialSync === ready) {
                        initialSync = null
                        phoneIndex = null
                    }
                }
            }
        }
    }

    suspend fun search(source: ContactSearchData, query: String): List<ContactModel> {
        if (query.isBlank()) return emptyList()
        // Typing may cancel a query, but must not cancel the page's initial contact sync.
        initialSync?.await()
        return mutex.withLock {
            if (!checkAccess(source) || source.lastSync() == 0L) return@withLock emptyList()
            val phoneIds = if (query.all(Char::isDigit)) {
                val index = phoneIndex ?: ContactPhoneIndex(source.phoneRows()).also {
                    if (initialSync != null) phoneIndex = it
                }
                index.matchingIds(query)
            } else emptyList()
            val matches = source.find(query, phoneIds)
            if (checkAccess(source)) matches else emptyList()
        }
    }

    suspend fun sync(source: ContactSearchData, force: Boolean) = mutex.withLock {
        refresh(source, force)
    }

    suspend fun clearIfUnavailable(source: ContactSearchData) = mutex.withLock {
        if (!source.canRead()) clear(source)
    }

    private suspend fun refresh(source: ContactSearchData, force: Boolean): Boolean {
        if (!checkAccess(source)) return false
        val lastSync = source.lastSync()
        val startedAt = System.currentTimeMillis()
        val contacts = try {
            if (!force && lastSync != 0L && !source.hasChangesSince(lastSync)) {
                checkAccess(source)
                return false
            }
            source.contacts()
        } catch (_: SecurityException) {
            clear(source)
            return false
        }
        if (!checkAccess(source)) return false
        currentCoroutineContext().ensureActive()
        cleared = false
        phoneIndex = null
        val allowed: Boolean
        try {
            source.replace(contacts)
            source.markSync(startedAt)
        } finally {
            // Cancellation can arrive after Room commits but before the caller observes success.
            allowed = withContext(NonCancellable) { checkAccess(source) }
        }
        return allowed
    }

    private suspend fun checkAccess(source: ContactSearchData): Boolean {
        if (source.canRead()) return true
        clear(source)
        return false
    }

    private suspend fun clear(source: ContactSearchData) = withContext(NonCancellable) {
        phoneIndex = null
        if (cleared) return@withContext
        // Invalidate the marker first so an interrupted purge cannot leave a trusted snapshot.
        if (source.lastSync() != 0L) source.markSync(0L)
        source.replace(emptyList())
        cleared = true
    }
}
