package io.github.lumiagg.gestureevo.search

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lumiagg.gestureevo.db.ContactModel
import io.github.lumiagg.gestureevo.db.DataBase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ContactSearchTest {
    @Test
    fun numericNamesRankBeforePhoneMatchesAndPinyinStillFindsEveryNumber() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, DataBase::class.java).build()
        try {
            val dao = db.contactDao
            dao.insert(
                row(1, "王一", "123-458", "wangyi", "wy"),
                row(1, "王一", "765-458", "wangyi", "wy"),
                row(2, "安安", "123-458", "anan", "aa"),
                row(3, "458车队", "0000", "458chedui", "458cd")
            )
            val numbers = ContactPhoneIndex(dao.phoneRows())
            val matches = ContactSearchHelper.searchCache(dao, "458", numbers.matchingIds("458"))
            assertEquals(
                listOf(3L to "0000", 2L to "123-458", 1L to "123-458", 1L to "765-458"),
                matches.map { it.contactId to it.phoneNumber }
            )
            for (query in listOf("王一", "wangyi", "wy")) {
                assertEquals(
                    listOf("123-458", "765-458"),
                    ContactSearchHelper.searchCache(dao, query, emptyList()).map { it.phoneNumber }
                )
            }
        } finally {
            db.close()
        }
    }

    private fun row(id: Long, name: String, number: String, pinyin: String, initials: String) =
        ContactModel().apply {
            contactId = id
            this.name = name
            phoneNumber = number
            pinyinFK = pinyin
            initialsFK = initials
        }
}
