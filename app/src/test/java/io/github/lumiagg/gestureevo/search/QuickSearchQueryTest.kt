package io.github.lumiagg.gestureevo.search

import org.junit.Assert.assertEquals
import org.junit.Test

class QuickSearchQueryTest {
    @Test fun joinsPinyinSyllablesSeparatedByApostrophes() {
        assertEquals("xian", normalizeQuickSearchQuery(" xi'an "))
        assertEquals("changan", normalizeQuickSearchQuery("chang''an'"))
    }

    @Test fun leavesOtherSeparatorsAndPunctuationInPlace() {
        assertEquals("xi an-test", normalizeQuickSearchQuery("xi an-test"))
    }

    @Test fun separatorsAloneProduceAnEmptyLookup() {
        assertEquals("", normalizeQuickSearchQuery("' '"))
    }
}
