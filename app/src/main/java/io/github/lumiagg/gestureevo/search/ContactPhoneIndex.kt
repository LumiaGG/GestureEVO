package io.github.lumiagg.gestureevo.search

import io.github.lumiagg.gestureevo.db.ContactPhoneRow

internal const val CONTACT_RESULT_LIMIT = 10

internal fun normalizePhoneNumber(number: String): String = number.filter(Char::isDigit)

internal class ContactPhoneIndex(rows: List<ContactPhoneRow>) {
    private class Entry(val id: Int, val digits: String)

    private val entries = buildList {
        val seen = HashSet<Pair<Long, String>>()
        for (row in rows) {
            val digits = normalizePhoneNumber(row.phoneNumber)
            if (digits.isNotEmpty() && seen.add(row.contactId to digits)) add(Entry(row.id, digits))
        }
    }

    // Phone-only matches share a score. Higher-ranked name and pinyin matches are queried independently.
    fun matchingIds(query: String): List<Int> = entries.asSequence()
        .filter { query in it.digits }
        .take(CONTACT_RESULT_LIMIT)
        .map { it.id }
        .toList()
}
