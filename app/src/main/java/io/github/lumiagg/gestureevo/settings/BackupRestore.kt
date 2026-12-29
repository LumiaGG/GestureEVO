package io.github.lumiagg.gestureevo.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.withTransaction
import io.github.lumiagg.gestureevo.db.DatabaseManager
import io.github.lumiagg.gestureevo.db.ExternalActionPermissionModel
import io.github.lumiagg.gestureevo.gesture.config.FreeTriggerDataManager
import io.github.lumiagg.gestureevo.gesture.config.gestureConfigurationWriteMutex
import io.github.lumiagg.gestureevo.pin.PinPoolItem
import io.github.lumiagg.gestureevo.pin.PinPoolStore
import io.github.lumiagg.gestureevo.pin.validatePinImagePaths
import io.github.lumiagg.gestureevo.search.ContactSearchHelper
import io.github.lumiagg.gestureevo.settings.DataBackActivity.Companion.APP_ALIASES_FILE
import io.github.lumiagg.gestureevo.settings.DataBackActivity.Companion.BACKUP_DB_STATES_DIR
import io.github.lumiagg.gestureevo.settings.DataBackActivity.Companion.BACKUP_ICONS_DIR
import io.github.lumiagg.gestureevo.settings.DataBackActivity.Companion.BACKUP_PIN_POOL_DIR
import io.github.lumiagg.gestureevo.settings.DataBackActivity.Companion.BACKUP_SETTINGS_DIR
import io.github.lumiagg.gestureevo.settings.DataBackActivity.Companion.EXTERNAL_ACTION_PERMISSIONS_FILE
import io.github.lumiagg.gestureevo.settings.DataBackActivity.Companion.PIN_POOL_ITEMS_FILE
import io.github.lumiagg.gestureevo.utils.BackupAppStates
import io.github.lumiagg.gestureevo.utils.ExternalActionPermissionStore
import io.github.lumiagg.gestureevo.utils.MoshiUtils
import io.github.lumiagg.gestureevo.utils.app.restoreAppCatalog
import io.github.lumiagg.gestureevo.utils.backupStores
import io.github.lumiagg.gestureevo.utils.readBackupPreferences
import io.github.lumiagg.gestureevo.utils.rebaseBackupFilePaths
import io.github.lumiagg.gestureevo.utils.settingsStore
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

internal const val GESTURE_BLACKLIST_FILE = "gesture_black.txt"
internal const val RECENT_BLACKLIST_FILE = "recent_black.txt"
internal const val NOTIFICATION_ICON_BLACKLIST_FILE = "notification_icon_black.txt"
internal const val NOTIFICATION_LISTENER_WHITELIST_FILE = "notification_listener_white.txt"
internal const val ACCESSIBILITY_BLACKLIST_FILE = "accessibility_blacklist.txt"
internal const val SIDE_APP_INDEX_BLACKLIST_FILE = "side_app_index_blacklist.txt"

internal data class AppAliasEntry(val pkgName: String, val alias: String)

private fun readAppStates(directory: File): BackupAppStates {
    fun packages(name: String, optional: Boolean = false): Set<String> {
        val file = directory.resolve(name)
        if (optional && !file.exists()) return emptySet()
        return file.readLines().filter { it.isNotBlank() }.toSet()
    }
    return BackupAppStates(
        gestureDisabled = packages(GESTURE_BLACKLIST_FILE),
        recentDisabled = packages(RECENT_BLACKLIST_FILE),
        notificationIconDisabled = packages(NOTIFICATION_ICON_BLACKLIST_FILE),
        notificationEnabled = packages(NOTIFICATION_LISTENER_WHITELIST_FILE),
        accessibilityDisabled = packages(ACCESSIBILITY_BLACKLIST_FILE, optional = true),
        sideAppIndexDisabled = packages(SIDE_APP_INDEX_BLACKLIST_FILE, optional = true).map { entry ->
            val userId = entry.substringBefore(':').toInt()
            val pkg = entry.substringAfter(':', "")
            require(userId >= 0 && pkg.isNotBlank()) { "Invalid side app index entry" }
            pkg to userId
        }.toSet()
    )
}

internal fun readBackupPins(json: String, filesDir: File, images: File): List<PinPoolItem> {
    val parsed = requireNotNull(MoshiUtils.toModel<List<PinPoolItem>>(json)) { "Invalid Pin index in backup" }
    val items = validatePinImagePaths(filesDir.resolve(BACKUP_PIN_POOL_DIR), parsed.map { item ->
        item.copy(imagePath = item.imagePath?.let { rebaseBackupFilePaths(it, filesDir.absolutePath) })
    })
    val ids = HashSet<String>()
    items.forEach { item ->
        require(item.id.isNotBlank() && ids.add(item.id)) { "Invalid Pin identifier" }
        item.imagePath?.let { path ->
            val image = images.resolve(File(path).name)
            require(image.isFile && image.length() > 0) { "Missing Pin image in backup" }
        }
    }
    return items
}

internal suspend fun Context.restoreBackupContents(extracted: File, rollbackDir: File) {
    val preferences = backupStores().entries.associate { (name, store) ->
        store to readBackupPreferences(extracted.resolve(BACKUP_SETTINGS_DIR).resolve(name), filesDir.absolutePath)
    }.toMutableMap()
    val settings = preferences.getValue(settingsStore).toMutablePreferences()
    settings.remove(longPreferencesKey(ContactSearchHelper.KEY_LAST_SYNC_CONTACT_TIME))
    val legacyKey = stringPreferencesKey(PinPoolStore.KEY_PIN_POOL_ITEMS)
    val legacyPins = settings[legacyKey]
    settings.remove(legacyKey)
    preferences[settingsStore] = settings.toPreferences()

    val db = extracted.resolve(BACKUP_DB_STATES_DIR)
    val states = readAppStates(db)
    val aliases = requireNotNull(MoshiUtils.toModel<List<AppAliasEntry>>(db.resolve(APP_ALIASES_FILE).readText()))
        .associate { it.pkgName to it.alias }
    val permissions = requireNotNull(
        MoshiUtils.toModel<List<ExternalActionPermissionModel>>(db.resolve(EXTERNAL_ACTION_PERMISSIONS_FILE).readText())
    )
    require(permissions.all { it.callerPackage.isNotBlank() && it.link.isNotBlank() })
    val images = extracted.resolve(BACKUP_PIN_POOL_DIR)
    val index = db.resolve(PIN_POOL_ITEMS_FILE)
    val pinJson = if (!index.exists() && legacyPins != null) legacyPins else index.readText()
    val pins = readBackupPins(pinJson, filesDir, images)
    val icons = extracted.resolve(BACKUP_ICONS_DIR)
    // The writer omits empty folders. An empty Pin index must also clear the previous image set.
    require(images.isDirectory || images.mkdir())
    val directories = mutableMapOf(PinPoolStore.pinImageDir(this) to images)
    if (icons.exists()) {
        require(icons.listFiles()?.all { it.isFile && it.name.startsWith("saveIcon-") } == true)
        directories[filesDir.resolve("icon")] = icons
    }

    restoreAppCatalog(this) { apps ->
        for (app in apps) {
            aliases[app.pkgName]?.let { app.name = it }
            states.applyTo(app)
        }
        gestureConfigurationWriteMutex.withLock {
            PinPoolStore.withPinFiles {
                try {
                    commitBackupRestore(preferences, directories, rollbackDir) {
                        val database = DatabaseManager.db
                        database.withTransaction {
                            database.appDao.deleteAll()
                            database.appDao.insert(*apps.toTypedArray())
                            ExternalActionPermissionStore.replaceAllPermissions(permissions)
                            PinPoolStore.replaceFromBackup(pins)
                        }
                    }
                } finally {
                    withContext(NonCancellable) { FreeTriggerDataManager.invalidateCache() }
                }
            }
        }
    }
}

private fun Preferences.rollbackChanges(original: Preferences, replacement: Preferences): Preferences {
    if (this == replacement) return original
    val saved = original.asMap()
    val restored = replacement.asMap()
    val current = asMap()
    val result = toMutablePreferences()
    for (key in saved.keys + restored.keys) {
        if (current[key] != restored[key]) continue
        val previous = saved[key]
        if (previous == null) {
            result.remove(key)
        } else {
            // The key and value came from the same typed Preferences entry.
            @Suppress("UNCHECKED_CAST")
            result[key as Preferences.Key<Any>] = previous
        }
    }
    return result.toPreferences()
}

private fun File.moveTo(target: File) {
    if (!renameTo(target)) throw IOException("Cannot move backup directory")
}

/** Room commits last. Before that point every external change has a compensating operation. */
internal suspend fun commitBackupRestore(
    preferences: Map<DataStore<Preferences>, Preferences>,
    directories: Map<File, File>,
    rollbackDir: File,
    commitDatabase: suspend () -> Unit
) {
    coroutineContext.ensureActive()
    withContext(NonCancellable) {
        val undo = mutableListOf<suspend () -> Unit>()
        try {
            for ((live, staged) in directories) {
                if (live.exists()) {
                    val previous = rollbackDir.resolve(live.name)
                    live.moveTo(previous)
                    undo.add { previous.moveTo(live) }
                }
                staged.moveTo(live)
                undo.add { live.moveTo(staged) }
            }
            for ((store, replacement) in preferences) {
                var previous: Preferences? = null
                undo.add {
                    previous?.let { original ->
                        store.updateData { current -> current.rollbackChanges(original, replacement) }
                    }
                }
                store.updateData { current ->
                    previous = current
                    replacement
                }
            }
            commitDatabase()
        } catch (failure: Throwable) {
            for (revert in undo.asReversed()) {
                try {
                    revert()
                } catch (rollbackFailure: Throwable) {
                    failure.addSuppressed(rollbackFailure)
                }
            }
            throw failure
        }
    }
}
