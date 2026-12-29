package io.github.lumiagg.gestureevo.search

import io.github.lumiagg.gestureevo.db.ContactPhoneRow
import org.junit.Assert.assertEquals
import org.junit.Test

class ContactPhoneIndexTest {
    @Test
    fun matchesAcrossFormattingAndKeepsDifferentNumbersAndDifferentOwnersInPinyinOrder() {
        val numbers = ContactPhoneIndex(listOf(
            ContactPhoneRow(4, 11, "+86 (123) 456-7890"),
            ContactPhoneRow(5, 11, "861234567890"),
            ContactPhoneRow(1, 11, "321…456 7890"),
            ContactPhoneRow(2, 12, "3214567890"),
            ContactPhoneRow(6, 12, "0000")
        ))
        assertEquals(listOf(4, 1, 2), numbers.matchingIds("67890"))
        assertEquals(listOf(4), numbers.matchingIds("86123"))
        assertEquals(listOf(1, 2), numbers.matchingIds("21456"))
        assertEquals(emptyList<Int>(), numbers.matchingIds("791"))
    }

    @Test
    fun commonDigitOnlyLoadsTheLeadingUniqueCandidates() {
        val numbers = ContactPhoneIndex((1..5_000).map { ContactPhoneRow(it, it.toLong(), "5-$it") })
        assertEquals((1..10).toList(), numbers.matchingIds("5"))
        assertEquals(listOf(5_000), numbers.matchingIds("5000"))
    }
}
