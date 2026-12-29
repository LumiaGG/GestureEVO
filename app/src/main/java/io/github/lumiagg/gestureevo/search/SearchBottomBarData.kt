package io.github.lumiagg.gestureevo.search

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.squareup.moshi.JsonDataException
import io.github.lumiagg.gestureevo.EvoApplication
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.db.getAPPDao
import io.github.lumiagg.gestureevo.db.getShortcutDao
import io.github.lumiagg.gestureevo.search.config.SearchResult
import io.github.lumiagg.gestureevo.utils.MoshiUtils
import io.github.lumiagg.gestureevo.utils.RecentAppsRecorder
import io.github.lumiagg.gestureevo.utils.readKey
import io.github.lumiagg.gestureevo.utils.settingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal enum class SearchBottomBarGroup(
    key: String,
    val defaultLabels: Boolean,
    val defaultVisible: Boolean = true,
) {
    CONTACTS("contacts", defaultLabels = true),
    SHORTCUTS("shortcuts", defaultLabels = true),
    RECENT_APPS("recent_apps", defaultLabels = false, defaultVisible = false),
    PINNED_APPS("pinned_apps", defaultLabels = false);

    val visibilityKey = "search_bar_${key}_visible"
    val labelsKey = "search_bar_${key}_labels"
    val rowsKey = "search_bar_${key}_rows"
    val columnsKey = "search_bar_${key}_columns"
    val pinsKey = stringPreferencesKey("search_bar_${key}_pins")
}

internal fun SearchBottomBarGroup.gridSize(preferences: Preferences): SearchBottomBarGridSize =
    SearchBottomBarGridSize(
        rows = preferences.readKey(rowsKey, 1).coerceIn(SearchBottomBarGridSize.ROWS),
        columns = preferences.readKey(columnsKey, 5).coerceIn(SearchBottomBarGridSize.COLUMNS),
    )

internal data class SearchBottomBarConfig(
    val group: SearchBottomBarGroup,
    val keys: List<String>,
    val gridSize: SearchBottomBarGridSize,
    val showLabels: Boolean,
)

internal data class SearchBottomBarSection(
    val items: List<SearchResult>,
    val gridSize: SearchBottomBarGridSize,
    val showLabels: Boolean,
)

internal object SearchBottomBarPreferences {
    private val contactPinsStore by lazy {
        PreferenceDataStoreFactory.create {
            File(EvoApplication.application.noBackupFilesDir, "search_bottom_bar_contacts.preferences_pb")
        }
    }

    fun observeConfig(context: Context) =
        context.settingsStore.data.combine(observeContactPins(), ::config)
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    fun observeKeys(context: Context, group: SearchBottomBarGroup) =
        (if (group == SearchBottomBarGroup.CONTACTS) observeContactPins() else context.settingsStore.data)
            .map { it[group.pinsKey] }
            .distinctUntilChanged()
            .map(::decodeKeys)
            .flowOn(Dispatchers.Default)

    private fun observeContactPins() = contactPinsStore.data.catch { error ->
        if (error !is IOException) throw error
        Log.w("SearchBottomBar", "Failed to read contact pins", error)
        emit(emptyPreferences())
    }

    private fun pinsStore(context: Context, group: SearchBottomBarGroup) =
        if (group == SearchBottomBarGroup.CONTACTS) contactPinsStore else context.settingsStore

    private fun config(preferences: Preferences, contactPins: Preferences): List<SearchBottomBarConfig> =
        SearchBottomBarGroup.entries.mapNotNull { group ->
            if (!preferences.readKey(group.visibilityKey, group.defaultVisible)) return@mapNotNull null
            val keys = keys(if (group == SearchBottomBarGroup.CONTACTS) contactPins else preferences, group)
            if (keys.isEmpty() && group != SearchBottomBarGroup.RECENT_APPS) return@mapNotNull null
            SearchBottomBarConfig(
                group = group,
                keys = keys,
                gridSize = group.gridSize(preferences),
                showLabels = preferences.readKey(group.labelsKey, group.defaultLabels),
            )
        }

    private fun keys(preferences: Preferences, group: SearchBottomBarGroup): List<String> =
        decodeKeys(preferences[group.pinsKey])

    private fun decodeKeys(json: String?): List<String> {
        if (json == null) return emptyList()
        return try {
            MoshiUtils.listStringAdapter.fromJson(json).orEmpty().distinct()
        } catch (_: JsonDataException) {
            emptyList()
        } catch (_: IOException) {
            emptyList()
        }
    }

    suspend fun setPinned(context: Context, group: SearchBottomBarGroup, key: String, pinned: Boolean) {
        editPins(context, group) { keys -> if (pinned) (keys + key).distinct() else keys - key }
    }

    suspend fun reorderPins(
        context: Context,
        group: SearchBottomBarGroup,
        original: List<String>,
        reordered: List<String>,
    ) {
        editPins(context, group) { applyBottomBarPinOrder(it, original, reordered) }
    }

    private suspend fun editPins(
        context: Context,
        group: SearchBottomBarGroup,
        update: (List<String>) -> List<String>,
    ) {
        pinsStore(context, group).edit { preferences ->
            val keys = keys(preferences, group)
            val updated = update(keys)
            if (updated != keys) preferences[group.pinsKey] = MoshiUtils.listStringAdapter.toJson(updated)
        }
    }
}

internal object SearchBottomBarData {
    private const val RECENT_APP_LIMIT = 20
    // Bound SQLite parameters, including on devices with a 999-variable limit.
    private const val PIN_QUERY_BATCH = 500

    suspend fun loadPinned(
        context: Context,
        group: SearchBottomBarGroup,
        keys: List<String>,
    ): List<SearchResult> = withContext(Dispatchers.IO) {
        if (keys.isEmpty()) return@withContext emptyList()
        val candidates = when (group) {
            SearchBottomBarGroup.CONTACTS -> {
                val ids = keys.mapNotNullTo(mutableSetOf()) { key ->
                    key.removePrefix("contact:").substringBefore(':').toLongOrNull()
                }
                ContactSearchHelper.loadContacts(context, ids).map { SearchResult.ContactResult(it) }
            }
            SearchBottomBarGroup.SHORTCUTS -> {
                val dao = getShortcutDao()
                keys.map { it.removePrefix("shortcut:") }.chunked(PIN_QUERY_BATCH)
                    .flatMap { dao.findPinnedShortcuts(it) }
                    .map { SearchResult.ShortcutResult(it.name, it.uri, settingsRowId = it.id) }
            }
            SearchBottomBarGroup.PINNED_APPS -> {
                val dao = getAPPDao()
                // The exact pin key below selects the requested user profile.
                keys.map { it.substringAfterLast(':') }.distinct().chunked(PIN_QUERY_BATCH)
                    .flatMap { dao.findPinnedApps(it, APPModel.FLAG_LAUNCHER) }
                    .map { SearchResult.AppResult(it) }
            }
            SearchBottomBarGroup.RECENT_APPS -> return@withContext emptyList()
        }
        resolveBottomBarPins(keys, candidates)
    }

    suspend fun loadSections(
        context: Context,
        config: List<SearchBottomBarConfig>,
    ): List<SearchBottomBarSection> = withContext(Dispatchers.IO) {
        config.map { spec ->
            async {
                val items = if (spec.group == SearchBottomBarGroup.RECENT_APPS) {
                    RecentAppsRecorder.getRecentApps(RECENT_APP_LIMIT, onlyUsedAndInstalled = true)
                        .map { SearchResult.AppResult(it) }
                } else {
                    loadPinned(context, spec.group, spec.keys)
                }
                items.takeIf { it.isNotEmpty() }?.let {
                    SearchBottomBarSection(it, spec.gridSize, spec.showLabels)
                }
            }
        }.awaitAll().filterNotNull()
    }
}

internal fun resolveBottomBarPins(keys: List<String>, candidates: List<SearchResult>): List<SearchResult> {
    val byKey = candidates.associateBy { it.pinKey() }
    return keys.mapNotNull(byKey::get)
}

internal fun applyBottomBarPinOrder(
    current: List<String>,
    original: List<String>,
    reordered: List<String>,
): List<String> {
    val originalKeys = original.toSet()
    if (originalKeys.size != reordered.size || originalKeys != reordered.toSet()) return current
    val currentKeys = current.toSet()
    // Only rearrange surviving drag items in their existing slots.
    val remaining = reordered.filter(currentKeys::contains).iterator()
    return current.map { if (it in originalKeys) remaining.next() else it }
}

internal fun bottomBarHeightLimit(available: Int, resultRow: Int, hasResults: Boolean): Int {
    val reserved = if (hasResults && available >= resultRow * 2) resultRow else 0
    return (available - reserved).coerceAtLeast(0)
}

internal fun SearchResult.bottomBarGroup(): SearchBottomBarGroup? = when (this) {
    is SearchResult.AppResult -> SearchBottomBarGroup.PINNED_APPS
    is SearchResult.ContactResult -> SearchBottomBarGroup.CONTACTS
    is SearchResult.ShortcutResult -> SearchBottomBarGroup.SHORTCUTS.takeIf { settingsRowId != null }
    else -> null
}
