package io.github.lumiagg.gestureevo.search

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.db.DataBase
import io.github.lumiagg.gestureevo.db.ShortcutModel
import io.github.lumiagg.gestureevo.search.config.SearchResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchBottomBarDataTest {
    @Test fun pinnedItemsKeepProfileOrderAndCompleteShortcutUris() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, DataBase::class.java).build()
        try {
            fun app(pkg: String, user: Int = 0) = APPModel(pkg, pkg).apply {
                userId = user
                state = APPModel.FLAG_LAUNCHER
            }
            db.appDao.insert(
                app("sample.maps"), app("sample.maps", 10), app("sample.clock"),
                app("sample.removed").apply { isRemove = true },
                app("sample.service").apply { state = APPModel.FLAG_NO_LAUNCHER },
                app("sample.unpinned")
            )
            val keys = listOf("app:10:sample.maps", "app:0:sample.clock", "app:0:sample.removed", "app:0:sample.service")
            val candidates = db.appDao.findPinnedApps(keys.map { it.substringAfterLast(':') }, APPModel.FLAG_LAUNCHER)
            assertEquals(3, candidates.size)
            val results = resolveBottomBarPins(keys, candidates.map { SearchResult.AppResult(it) })
            assertEquals(keys.take(2), results.map { it.pinKey() })

            val uri = "intent:#Intent;component=com.android.settings/.Settings;end"
            db.shortcutDao.insert(
                ShortcutModel().apply { name = "Settings"; this.uri = uri },
                ShortcutModel().apply { name = "Other"; this.uri = "settings:other" }
            )
            assertEquals(uri, db.shortcutDao.findPinnedShortcuts(listOf(uri)).single().uri)
        } finally {
            db.close()
        }
    }
}
