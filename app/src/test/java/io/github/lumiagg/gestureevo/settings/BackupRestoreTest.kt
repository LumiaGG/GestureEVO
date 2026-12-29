package io.github.lumiagg.gestureevo.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import io.github.lumiagg.gestureevo.utils.readBackupPreferences
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupRestoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val key = intPreferencesKey("value")
    private val old = preferencesOf(key to 1)
    private val restored = preferencesOf(key to 2)

    private class Store(initial: Preferences) : DataStore<Preferences> {
        override val data = MutableStateFlow(initial)
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    @Test fun invalidSettingsAreRejectedBeforeCommit() {
        val file = temp.newFile()
        for ((type, value) in listOf("Boolean" to "no", "Integer" to "a", "Float" to "NaN", "unknown" to "x")) {
            file.writeText("""{"entries":[{"key":"x","type":"$type","value":"$value"}]}""")
            assertThrows(IllegalArgumentException::class.java) { readBackupPreferences(file, "/files") }
        }
        file.writeText("""{"entries":[{"key":"value","type":"Integer","value":"2"}]}""")
        assertEquals(restored, readBackupPreferences(file, "/files"))
    }

    @Test fun databaseFailureRestoresAllStoresAndImageDirectories() {
        val store = Store(old)
        val second = Store(old)
        val live = temp.newFolder()
        val staged = temp.newFolder()
        live.resolve("pin.png").writeText("before")
        staged.resolve("pin.png").writeText("after")
        val rollback = temp.newFolder()
        assertThrows(IOException::class.java) {
            runBlocking {
                commitBackupRestore(mapOf(store to restored, second to restored), mapOf(live to staged), rollback) {
                    assertEquals(restored, second.data.value)
                    assertEquals("after", live.resolve("pin.png").readText())
                    throw IOException("database full")
                }
            }
        }
        assertEquals(old, store.data.value)
        assertEquals(old, second.data.value)
        assertEquals("before", live.resolve("pin.png").readText())
    }

    @Test fun failedDirectorySwapPutsOriginalBack() {
        val live = temp.newFolder()
        val original = live.resolve("icon")
        original.writeText("original")
        val rollback = temp.newFolder()
        assertThrows(IOException::class.java) {
            runBlocking {
                commitBackupRestore(emptyMap(), mapOf(live to temp.root.resolve("missing")), rollback) {
                    fail("Database must not be updated")
                }
            }
        }
        assertEquals("original", original.readText())
    }

    @Test fun concurrentChangesSurviveRollbackWithoutKeepingUnrelatedRestoredKeys() {
        val changed = intPreferencesKey("changed")
        val added = intPreferencesKey("new")
        val removed = intPreferencesKey("removed")
        val store = Store(preferencesOf(key to 1, changed to 1, removed to 1))
        val backup = preferencesOf(key to 2, changed to 2, added to 2)
        assertThrows(IOException::class.java) {
            runBlocking {
                commitBackupRestore(mapOf(store to backup), emptyMap(), temp.newFolder()) {
                    store.updateData { preferencesOf(key to 2, changed to 3, added to 2) }
                    throw IOException("commit failed")
                }
            }
        }
        assertEquals(preferencesOf(key to 1, changed to 3, removed to 1), store.data.value)
    }

    @Test fun missingImageCannotSilentlyDropAPin() {
        val files = temp.newFolder()
        val images = temp.newFolder()
        val json = """[{"id":"one","type":"IMAGE","imagePath":"/data/data/io.github.lumiagg.gestureevo/files/pin_pool/pin_one.png"}]"""
        assertThrows(IllegalArgumentException::class.java) { readBackupPins(json, files, images) }
        images.resolve("pin_one.png").writeText("image")
        val item = readBackupPins(json, files, images).single()
        assertEquals(files.resolve("pin_pool/pin_one.png").canonicalPath, item.imagePath)
    }

    @Test fun successfulRestoreKeepsNewData() = runBlocking {
        val store = Store(old)
        val live = temp.newFolder()
        val staged = temp.newFolder()
        staged.resolve("pin").writeText("restored")
        commitBackupRestore(mapOf(store to restored), mapOf(live to staged), temp.newFolder()) {}
        assertEquals(restored, store.data.value)
        assertEquals("restored", live.resolve("pin").readText())
    }
}
