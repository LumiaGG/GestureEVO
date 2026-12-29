package io.github.lumiagg.gestureevo.search

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.provider.ContactsContract
import android.widget.Toast
import androidx.core.net.toUri
import androidx.room.withTransaction
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.db.ContactDao
import io.github.lumiagg.gestureevo.db.ContactModel
import io.github.lumiagg.gestureevo.db.DatabaseManager
import io.github.lumiagg.gestureevo.db.getContactDao
import io.github.lumiagg.gestureevo.diagnostics.AppLogger
import io.github.lumiagg.gestureevo.diagnostics.LogLevel
import io.github.lumiagg.gestureevo.diagnostics.LogModule
import io.github.lumiagg.gestureevo.settings.SearchEngineSettingsActivity.Companion.KEY_SEARCH_CONTACT
import io.github.lumiagg.gestureevo.utils.ClipboardUtils
import io.github.lumiagg.gestureevo.utils.SettingsSnapshotCache
import io.github.lumiagg.gestureevo.utils.readKey
import io.github.lumiagg.gestureevo.utils.saveKey
import io.github.lumiagg.gestureevo.utils.settingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

object ContactSearchHelper {
    internal const val KEY_LAST_SYNC_CONTACT_TIME = "last_sync_contact_time_v2"
    private val cache = ContactSearchCache()

    internal fun observeContacts(context: Context): Flow<Unit> {
        val app = context.applicationContext
        val changes = callbackFlow<Unit> {
            val resolver = app.contentResolver
            val observer = object : ContentObserver(null) {
                override fun onChange(selfChange: Boolean) {
                    trySend(Unit)
                }
            }
            resolver.registerContentObserver(ContactsContract.AUTHORITY_URI, true, observer)
            trySend(Unit)
            awaitClose { resolver.unregisterContentObserver(observer) }
        }.conflate().flowOn(Dispatchers.IO).catch { error ->
            if (error !is Exception || error is CancellationException) throw error
            AppLogger.event(LogModule.SYSTEM, "contact_observer_failed", LogLevel.WARN, error = error)
            emit(Unit)
        }
        return cache.observe(changes) { force -> syncContactsToDatabase(app, force) }
    }

    suspend fun syncContactsToDatabase(context: Context, force: Boolean = false): Boolean =
        withContacts(context, false) { cache.sync(it, force) }

    suspend fun clearUnavailableContacts(context: Context) = withContext(NonCancellable) {
        withContacts(context, Unit) { cache.clearIfUnavailable(it) }
    }

    suspend fun searchContacts(context: Context, query: String): List<ContactModel> =
        withContacts(context, emptyList()) { cache.search(it, query) }

    // Bottom bar pins use the device permission independently of the search index setting.
    internal suspend fun loadContacts(context: Context, ids: Set<Long>? = null): List<ContactModel> =
        withContacts(context, emptyList()) { source ->
            if (!hasContactPermission(context)) return@withContacts emptyList()
            val contacts = ids?.chunked(500)?.flatMap { source.readContacts(it) } ?: source.contacts()
            if (hasContactPermission(context)) contacts else emptyList()
        }

    private suspend fun <T> withContacts(context: Context, failure: T, block: suspend (AndroidContacts) -> T): T =
        withContext(Dispatchers.IO) {
            try {
                block(AndroidContacts(context.applicationContext))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppLogger.event(LogModule.SYSTEM, "contact_cache_failed", LogLevel.WARN, error = error)
                failure
            }
        }

    private class AndroidContacts(private val context: Context) : ContactSearchData {
        override suspend fun canRead(): Boolean = hasContactPermission(context) &&
                (SettingsSnapshotCache.current?.readKey(KEY_SEARCH_CONTACT, false)
                    ?: context.settingsStore.readKey(KEY_SEARCH_CONTACT, false))

        override suspend fun lastSync() = SettingsSnapshotCache.current?.readKey(KEY_LAST_SYNC_CONTACT_TIME, 0L)
            ?: context.settingsStore.readKey(KEY_LAST_SYNC_CONTACT_TIME, 0L)

        override suspend fun markSync(time: Long) = context.settingsStore.saveKey(KEY_LAST_SYNC_CONTACT_TIME, time)

        override fun hasChangesSince(time: Long): Boolean {
            if (System.currentTimeMillis() - time !in 0L until ContactsContract.DeletedContacts.DAYS_KEPT_MILLISECONDS) {
                return true
            }
            return changed(
                ContactsContract.Contacts.CONTENT_URI,
                ContactsContract.Contacts.CONTACT_LAST_UPDATED_TIMESTAMP,
                time
            ) || changed(
                ContactsContract.DeletedContacts.CONTENT_URI,
                ContactsContract.DeletedContacts.CONTACT_DELETED_TIMESTAMP,
                time
            )
        }

        private fun changed(uri: Uri, timestamp: String, time: Long): Boolean {
            val cursor = context.contentResolver.query(
                uri,
                arrayOf(timestamp),
                "$timestamp >= ?",
                arrayOf(time.toString()),
                null
            )
            return checkNotNull(cursor).use { it.moveToFirst() }
        }

        override suspend fun contacts(): List<ContactModel> = readContacts(null)

        suspend fun readContacts(ids: List<Long>?): List<ContactModel> {
            val contactId = ContactsContract.CommonDataKinds.Phone.CONTACT_ID
            val selection = ids?.joinToString(prefix = "$contactId IN (", postfix = ")", separator = ",") { "?" }
            val contactsMap = linkedMapOf<Pair<Long, String>, ContactModel>()
            val projection = arrayOf(
                contactId,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.PHOTO_URI
            )
            val cursor = context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                selection,
                ids?.map(Long::toString)?.toTypedArray(),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )
            checkNotNull(cursor).use {
                val idColumn = it.getColumnIndexOrThrow(contactId)
                val nameColumn =
                    it.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberColumn =
                    it.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val photoColumn =
                    it.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.PHOTO_URI)

                while (it.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    val id = it.getLong(idColumn)
                    val name = it.getString(nameColumn) ?: continue
                    val number = it.getString(numberColumn) ?: ""
                    val photoUri = it.getString(photoColumn)

                    val normalizedNumber = normalizePhoneNumber(number)
                    val contactNumberKey = id to normalizedNumber.ifEmpty { number }
                    if (!contactsMap.containsKey(contactNumberKey)) {
                        val contact = ContactModel().apply {
                            this.contactId = id
                            this.name = name
                            this.phoneNumber = number
                            this.photoUri = photoUri
                        }
                        contactsMap[contactNumberKey] = contact
                    }
                }
            }
            return contactsMap.values.toList()
        }

        override suspend fun replace(contacts: List<ContactModel>) {
            val dao = getContactDao()
            if (contacts.isEmpty() && dao.total() == 0L) return
            DatabaseManager.db.withTransaction<Unit> {
                dao.deleteAll()
                if (contacts.isNotEmpty()) dao.insert(*contacts.toTypedArray())
            }
        }

        override suspend fun phoneRows() = getContactDao().phoneRows()

        override suspend fun find(query: String, phoneIds: List<Int>) = searchCache(getContactDao(), query, phoneIds)
    }

    internal suspend fun searchCache(dao: ContactDao, query: String, phoneIds: List<Int>): List<ContactModel> {
        val q = query.lowercase()

        // Select search strategy based on query content
        val contacts = mutableListOf<ContactModel>()

        // 1. Match by name
        contacts.addAll(dao.findByName(query))

        // 2. Match by full pinyin
        contacts.addAll(dao.findByPinYinFK(q))

        // 3. Match by pinyin initials
        contacts.addAll(dao.findByInitialsFK(q))

        if (phoneIds.isNotEmpty()) contacts.addAll(dao.findByPhoneRowIds(phoneIds))

        // A contact may have multiple phone numbers; deduplicate identical records only.
        return contacts.distinctBy {
            it.contactId to normalizePhoneNumber(it.phoneNumber)
        }
            .sortedWith(compareByDescending { calculateMatchScore(query, it) })
    }

    /**
     * Computes relevance match score for contact ranking.
     */
    private fun calculateMatchScore(query: String, contact: ContactModel): Double {
        val q = query.lowercase()
        val name = contact.name.lowercase()
        val pinyin = contact.pinyinFK.lowercase()
        val initials = contact.initialsFK.lowercase()
        val phone = normalizePhoneNumber(contact.phoneNumber)
        val normalizedQuery = normalizePhoneNumber(query)

        return when {
            // Exact name match
            name == q -> 100.0
            // Name prefix match
            name.startsWith(q) -> 90.0
            // Full pinyin exact match
            pinyin == q -> 85.0
            // Full pinyin prefix match
            pinyin.startsWith(q) -> 80.0
            // Initials exact match
            initials == q -> 75.0
            // Initials prefix match
            initials.startsWith(q) -> 70.0
            // Phone number match
            normalizedQuery.isNotEmpty() && phone.contains(normalizedQuery) -> 60.0
            // Name contains query
            name.contains(q) -> 50.0
            // Pinyin contains query
            pinyin.contains(q) -> 40.0
            // Initials contains query
            initials.contains(q) -> 30.0
            else -> 0.0
        }
    }

    /**
     * Checks whether READ_CONTACTS permission is granted.
     */
    fun hasContactPermission(context: Context): Boolean {
        return context.checkSelfPermission(Manifest.permission.READ_CONTACTS) ==
                PackageManager.PERMISSION_GRANTED
    }
}

/**
 * Initiates phone call action for the selected contact.
 */
fun callContact(activity: QuickSearchActivity, contact: ContactModel) {
    try {
        val intent = Intent(Intent.ACTION_DIAL).apply {
            data = "tel:${contact.phoneNumber}".toUri()
        }
        activity.startActivity(intent)
        activity.finishWithAnimation()
    } catch (e: Exception) {
        e.printStackTrace()
        Toast.makeText(activity, activity.getString(R.string.contact_call_failed), Toast.LENGTH_SHORT)
            .show()
    }
}

fun copyContactNumber(activity: QuickSearchActivity, contact: ContactModel) {
    ClipboardUtils.copyText(activity, contact.phoneNumber)
    activity.finishWithAnimation()
}

/**
 * Initiates SMS compose action for the selected contact.
 */
fun sendSmsToContact(activity: QuickSearchActivity, contact: ContactModel) {
    try {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = "smsto:${contact.phoneNumber}".toUri()
        }
        activity.startActivity(intent)
        activity.finishWithAnimation()
    } catch (e: Exception) {
        e.printStackTrace()
        Toast.makeText(activity, activity.getString(R.string.contact_sms_failed), Toast.LENGTH_SHORT)
            .show()
    }
}
