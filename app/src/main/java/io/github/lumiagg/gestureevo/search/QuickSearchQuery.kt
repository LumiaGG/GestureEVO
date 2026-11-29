package io.github.lumiagg.gestureevo.search

internal fun normalizeQuickSearchQuery(query: String): String = query.replace("'", "").trim()
