package io.github.lumiagg.gestureevo.search

import io.github.lumiagg.gestureevo.search.config.SearchResult
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Only expose a prefix when later groups cannot change the default Enter action. */
internal suspend fun deliverSearchResults(
    groups: List<Deferred<List<SearchResult>>>,
    pinOrder: Map<String, Int>,
    hiddenKeys: Set<String>,
    allowPartial: Boolean,
    canReadContacts: () -> Boolean,
    publish: (List<SearchResult>) -> Unit
) {
    val collected = ArrayList<SearchResult>()
    var delivered: List<SearchResult>? = null
    for ((index, group) in groups.withIndex()) {
        collected.addAll(group.await())
        currentCoroutineContext().ensureActive()
        val complete = index == groups.lastIndex
        if (!complete && (!allowPartial || groups[index + 1].isCompleted || collected.isEmpty())) continue
        if (collected.any { it is SearchResult.ContactResult } && !canReadContacts()) {
            collected.removeAll { it is SearchResult.ContactResult }
        }
        val visible = filterHiddenResults(collected, hiddenKeys)
        if (delivered == visible || (!complete && visible.isEmpty())) continue
        if (!complete && pinOrder.isNotEmpty()) {
            val matched = visible.mapNotNullTo(HashSet()) { it.pinKey() }
            if (pinOrder.keys.any { it !in hiddenKeys && it !in matched }) continue
        }
        // The adapter and the next batch must not share the mutable accumulator.
        val snapshot = if (!complete && visible === collected) visible.toList() else visible
        delivered = snapshot
        publish(applyResultPins(snapshot, pinOrder))
    }
}
