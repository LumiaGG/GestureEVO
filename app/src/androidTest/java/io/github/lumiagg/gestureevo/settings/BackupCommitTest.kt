package io.github.lumiagg.gestureevo.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lumiagg.gestureevo.db.DataBase
import io.github.lumiagg.gestureevo.db.PinPoolModel
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class BackupCommitTest {
    @Test fun failedRoomTransactionRestoresDataStoreAndOriginalImages() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, UUID.randomUUID().toString()).apply { check(mkdir()) }
        val db = Room.inMemoryDatabaseBuilder(context, DataBase::class.java).build()
        val job = SupervisorJob()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) {
                root.resolve("test.preferences_pb")
            }
            val key = stringPreferencesKey("mode")
            store.updateData { preferencesOf(key to "original") }
            val live = root.resolve("pins").apply { check(mkdir()) }
            val image = live.resolve("sample.png").apply { writeText("before") }
            val staged = root.resolve("staged").apply { check(mkdir()) }
            staged.resolve(image.name).writeText("after")
            val previous = root.resolve("rollback").apply { check(mkdir()) }
            val row = PinPoolModel("one", "IMAGE", null, image.path, 1, 0, 0, "general")
            db.pinPoolDao.insert(row)
            try {
                commitBackupRestore(mapOf(store to preferencesOf(key to "new")), mapOf(live to staged), previous) {
                    db.withTransaction {
                        db.pinPoolDao.deleteAll()
                        assertEquals("after", image.readText())
                        throw IOException("rollback test")
                    }
                }
                fail("Expected restore failure")
            } catch (failure: IOException) {
                assertEquals("rollback test", failure.message)
            }
            assertEquals(row, db.pinPoolDao.findById("one"))
            assertEquals("before", image.readText())
            assertEquals("original", store.data.first()[key])
        } finally {
            job.cancelAndJoin()
            db.close()
            root.deleteRecursively()
        }
    }
}
