package io.github.lumiagg.gestureevo.utils

import androidx.room.Room
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.db.DataBase
import io.github.lumiagg.gestureevo.db.DynamicShortcutModel
import io.github.lumiagg.gestureevo.db.MIGRATION_1_2
import io.github.lumiagg.gestureevo.db.MIGRATION_2_3
import io.github.lumiagg.gestureevo.search.DynamicShortcutSearch
import io.github.lumiagg.gestureevo.search.pinKey
import io.github.lumiagg.gestureevo.utils.shortcuts.DynamicShortcuts
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class DynamicShortcutStorageTest {
    @Test fun quickSearchMatchesOnlyImportedShortcutsAndKeepsProfileIdentity() = runBlocking {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 25)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, DataBase::class.java).build()
        try {
            val dao = db.dynamicShortcutDao()
            val shortcut = DynamicShortcutModel("example.music", "payment", 1, "付款", "音乐")
            val otherProfile = shortcut.copy(userSerial = 2)
            dao.stage(shortcut)
            dao.stage(otherProfile)
            dao.stage(shortcut.copy(shortcutId = "draft", label = "草稿"))
            dao.confirm(shortcut.packageName, shortcut.shortcutId, shortcut.userSerial)
            dao.confirm(otherProfile.packageName, otherProfile.shortcutId, otherProfile.userSerial)

            val search = DynamicShortcutSearch(context, dao)
            val byLabel = search.search("付款")
            assertEquals(listOf(DynamicShortcuts.uri(shortcut), DynamicShortcuts.uri(otherProfile)), byLabel.map { it.uri })
            assertEquals(2, byLabel.map { it.pinKey() }.distinct().size)
            assertEquals(byLabel, search.search("fukuan"))
            assertEquals(byLabel, search.search("fk"))
            assertEquals(byLabel, search.search("音乐"))
            assertEquals(byLabel, search.search("yinyue"))
            assertTrue(search.search("草稿").isEmpty())
            assertTrue(search.search(" ").isEmpty())
        } finally {
            db.close()
        }
    }

    @Test fun migrateV1DatabaseAndKeepUserData() = verifyMigrationFrom(1)

    @Test fun migrateV2DatabaseAndKeepUserData() = verifyMigrationFrom(2)

    private fun verifyMigrationFrom(version: Int) = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val name = "database-migration-v$version-test.db"
        val accessibilityFlag = APPModel.FLAG_ACCESSIBILITY_DISABLED
        val otherFlag = APPModel.FLAG_GESTURE_DISABLE
        context.deleteDatabase(name)
        val schema = JSONObject(instrumentation.context.assets.open("io.github.lumiagg.gestureevo.db.DataBase/$version.json")
            .bufferedReader().use { it.readText() }).getJSONObject("database")
        val helper = FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name).callback(object : SupportSQLiteOpenHelper.Callback(version) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    val entities = schema.getJSONArray("entities")
                    repeat(entities.length()) { index ->
                        val entity = entities.getJSONObject(index)
                        db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                        val indices = entity.optJSONArray("indices")
                        repeat(indices?.length() ?: 0) { i ->
                            requireNotNull(indices)
                            db.execSQL(indices.getJSONObject(i).getString("createSql")
                                .replace("\${TABLE_NAME}", entity.getString("tableName")))
                        }
                    }
                    val setup = schema.getJSONArray("setupQueries")
                    repeat(setup.length()) { db.execSQL(setup.getString(it)) }
                    db.execSQL("INSERT INTO ShortcutModel (id, uri, state, isRemove, name, pinyinFK, initialsFK, pinyinDK, initialsDK, pinyinT9, initialsT9) VALUES (1, 'test:old', 7, 0, 'Existing', '', '', '', '', '', '')")
                    db.execSQL(
                        """
                        INSERT INTO APPModel (id, pkgName, userId, openCount, lastUsageTime, state,
                            isRemove, name, pinyinFK, initialsFK, pinyinDK, initialsDK, pinyinT9, initialsT9)
                        VALUES (1, 'com.tencent.mm', 0, 7, 8, ?, 0, 'WeChat', '', '', '', '', '', ''),
                               (2, 'com.tencent.mm', 10, 0, 0, ?, 1, 'WeChat', '', '', '', '', '', ''),
                               (3, 'com.tencent.mm.test', 0, 0, 0, ?, 0, 'Other', '', '', '', '', '', '')
                        """.trimIndent(),
                        arrayOf(otherFlag, accessibilityFlag, otherFlag),
                    )
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build())
        helper.writableDatabase
        helper.close()
        val builder = Room.databaseBuilder(context, DataBase::class.java, name)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
        var db = builder.build()
        try {
            assertEquals(7, db.shortcutDao.findById(1)?.state)
            val apps = db.appDao.getAll().associateBy { it.id }
            assertEquals(otherFlag or accessibilityFlag, apps.getValue(1).state)
            assertEquals(7L, apps.getValue(1).openCount)
            assertEquals(accessibilityFlag, apps.getValue(2).state)
            assertTrue(apps.getValue(2).isRemove)
            assertEquals(otherFlag, apps.getValue(3).state)
            val dao = db.dynamicShortcutDao()
            val first = DynamicShortcutModel("app", "id/with?symbols", 1, "First", "App")
            val otherUser = first.copy(userSerial = 2)
            dao.stage(first)
            dao.stage(otherUser)
            assertTrue(dao.getImported().isEmpty())
            dao.confirm(first.packageName, first.shortcutId, first.userSerial)
            dao.stage(first.copy(label = "Retry"))
            assertTrue(dao.isImported(first.packageName, first.shortcutId, 1))
            assertFalse(dao.isImported(first.packageName, first.shortcutId, 2))
            assertEquals(1, dao.getImported().size)
            val uri = android.net.Uri.parse(DynamicShortcuts.uri(first))
            assertEquals(first.shortcutId, uri.getQueryParameter("id"))

            db.appDao.setPackageSelectionFlag(listOf("com.tencent.mm"), accessibilityFlag, false)
            db.close()
            db = builder.build()
            assertEquals(otherFlag, db.appDao.findById(1)?.state)
            assertEquals(0, db.appDao.findById(2)?.state)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
