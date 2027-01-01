package io.github.lumiagg.gestureevo.inspire.hammer

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.graphics.toRect
import io.github.lumiagg.gestureevo.gesture.GestureService
import io.github.lumiagg.gestureevo.inspire.AccessibilityTextEntry
import io.github.lumiagg.gestureevo.inspire.accessibilityNodeText
import io.github.lumiagg.gestureevo.inspire.preferredAccessibilityTextIndices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** Innermost node under a screen point, plus the smallest text-bearing node around it. */
internal data class PointHit(
    val bound: Rect,
    val className: String,
    val seedText: String? = null,
    val seedBound: Rect? = null,
) {
    val area: Int get() = bound.width().coerceAtLeast(0) * bound.height().coerceAtLeast(0)
}

/**
 * Accessibility-side text extraction for press-to-BigBang.
 *
 * The walk is deliberately separate from [io.github.lumiagg.gestureevo.inspire]'s selection
 * reader, but uses its text policy and hierarchy preference: image/button spoken labels are
 * dropped, and a container summary that its descendants reproduce is replaced by them.
 * One deliberate exception: a message bubble more often than not is marked invisible and
 * carries its text in contentDescription, so an invisible node without native text is still
 * read. Per-character boxes are kept only for the pressed node.
 */
internal object HammerTextExtractor {
    private const val TAG = "HammerText"
    private const val MAX_DEPTH = 60
    private const val MAX_CHILDREN = 6000

    private val SKIPPED_WINDOW_PACKAGES = setOf("com.android.systemui", "com.miui.systemui")
    private val ROLE_SUFFIXES = listOf("，按钮", ",按钮", "，开关", ",开关", "，已选中", "，未选中")
    private val ROLE_PREFIXES = listOf("未选中，", "已选中，")

    /** Smallest node containing the point; descends only into branches that can still contain it. */
    suspend fun hitTest(service: GestureService, x: Int, y: Int, marginPx: Int = 24): PointHit? =
        withContext(Dispatchers.Default) {
            val roots = windowRoots(service)
            val strict = walkHit(roots, x, y, marginPx, descendBroken = false)
            strict ?: walkHit(roots, x, y, marginPx, descendBroken = true)
        }

    private suspend fun walkHit(
        roots: List<AccessibilityNodeInfo>,
        x: Int,
        y: Int,
        marginPx: Int,
        descendBroken: Boolean,
    ): PointHit? {
        var bestBound: Rect? = null
        var bestClass = ""
        var bestArea = Int.MAX_VALUE
        var seedText: String? = null
        var seedBound: Rect? = null
        var seedArea = Int.MAX_VALUE
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        roots.forEach(queue::addLast)
        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val node = queue.removeFirst()
            val bounds = Rect().also(node::getBoundsInScreen)
            val usable = bounds.width() > 0 && bounds.height() > 0
            val contains = usable && bounds.contains(x, y)
            if (contains) {
                val area = bounds.width() * bounds.height()
                if (area < bestArea) {
                    bestArea = area
                    bestBound = Rect(bounds)
                    bestClass = node.className?.toString().orEmpty()
                }
                val text = readableText(node)?.let { stripA11yRole(it, stripPrefix = true) }
                if (!text.isNullOrEmpty() && area < seedArea) {
                    seedArea = area
                    seedText = text
                    seedBound = Rect(bounds)
                }
            }
            val descend = when {
                contains -> true
                !usable -> descendBroken
                else -> bounds.intersects(x - marginPx, y - marginPx, x + marginPx, y + marginPx)
            }
            if (!descend) continue
            for (i in 0 until node.childCount) {
                currentCoroutineContext().ensureActive()
                node.getChild(i)?.let(queue::addLast)
            }
        }
        val bound = bestBound ?: return null
        return PointHit(bound, bestClass, seedText, seedBound)
    }

    /**
     * Reads the accessibility tree around [rect].
     *
     * Nodes inside [rect] keep their text; nodes outside only feed pull-to-extend when
     * [includeOutside] is set. [walkBounds] limits descent to branches that touch it. A node
     * counts as inside when its bounds intersect [rect] (the caller applies the stricter
     * overlap rule it needs).
     */
    suspend fun collect(
        service: GestureService,
        rect: Rect,
        pressX: Int = -1,
        pressY: Int = -1,
        includeOutside: Boolean = false,
        walkBounds: Rect? = null,
        maxNodes: Int = 0,
        maxDurationMs: Int = 0,
    ): List<HammerNode> = withContext(Dispatchers.Default) {
        val startedAt = SystemClock.uptimeMillis()
        val roots = windowRoots(service)
        val pending = ArrayDeque<NodeFrame>()
        roots.forEach { pending.addLast(NodeFrame(it, 0, null)) }
        val visited = ArrayList<NodeFrame>()
        val texts = ArrayList<String?>()
        val candidates = ArrayList<HammerNode?>()
        var truncated = false
        val startX = pressX
        val startY = pressY
        while (pending.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            if (maxNodes > 0 && visited.size >= maxNodes) { truncated = true; break }
            if (maxDurationMs > 0 && SystemClock.uptimeMillis() - startedAt >= maxDurationMs) {
                truncated = true; break
            }
            val frame = pending.removeFirst()
            val node = frame.node
            val depth = frame.depth
            val index = visited.size
            visited.add(frame)
            val bounds = Rect().also(node::getBoundsInScreen)
            if (bounds.width() <= 0 || bounds.height() <= 0) {
                texts.add(null)
                candidates.add(null)
                if (depth < MAX_DEPTH) pushChildren(node, depth, pending, -1, index)
                continue
            }
            val inside = Rect.intersects(rect, bounds) || rect.contains(bounds)
            val text = readableText(node)
            texts.add(text)
            var candidate: HammerNode? = null
            if (text != null && (inside || includeOutside)) {
                val pressed = startX >= 0 && startY >= 0 && bounds.contains(startX, startY)
                val charBounds = if (pressed && node.text != null) {
                    characterBounds(node, text)
                } else null
                candidate = HammerNode(Rect(bounds), text, charBounds, inside)
            }
            candidates.add(candidate)
            if (depth >= MAX_DEPTH) continue
            val descend = walkBounds == null || Rect.intersects(bounds, walkBounds)
            if (descend) {
                val priorityIndex = if (startX >= 0 && startY >= 0 && bounds.contains(startX, startY)) {
                    smallestChildIndexAt(node, startX, startY)
                } else -1
                pushChildren(node, depth, pending, priorityIndex, index)
            }
        }
        if (truncated) Log.d(TAG, "walk capped at nodes=$maxNodes ms=$maxDurationMs visited=${visited.size}")
        // The original selector runs this over the whole visited tree before applying the
        // selection, so a container summary never leaks past the deeper text that replaced it.
        val entries = texts.mapIndexed { index, text ->
            AccessibilityTextEntry(visited[index].parentIndex, text, text != null)
        }
        val collected = preferredAccessibilityTextIndices(entries).mapNotNull(candidates::get)
        deduplicate(collected).sortedWith(compareBy({ it.bound.top }, { it.bound.left }))
    }

    private data class NodeFrame(
        val node: AccessibilityNodeInfo,
        val depth: Int,
        val parentIndex: Int?,
    )

    private fun pushChildren(
        node: AccessibilityNodeInfo,
        depth: Int,
        pending: ArrayDeque<NodeFrame>,
        priorityIndex: Int,
        parentIndex: Int,
    ) {
        val count = min(node.childCount, MAX_CHILDREN)
        val children = ArrayList<AccessibilityNodeInfo>(count)
        for (i in 0 until count) node.getChild(i)?.let(children::add)
        val priority = if (priorityIndex in children.indices) priorityIndex else -1
        if (priority >= 0) {
            pending.addFirst(NodeFrame(children[priority], depth + 1, parentIndex))
        }
        for (i in children.indices) {
            if (i != priority) {
                pending.addLast(NodeFrame(children[i], depth + 1, parentIndex))
            }
        }
    }

    /** Index of the smallest child containing the point, so a capped walk still covers it. */
    private fun smallestChildIndexAt(node: AccessibilityNodeInfo, x: Int, y: Int): Int {
        var best = -1
        var bestArea = Int.MAX_VALUE
        val bounds = Rect()
        val count = min(node.childCount, MAX_CHILDREN)
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            child.getBoundsInScreen(bounds)
            val area = bounds.width() * bounds.height()
            if (area in 1 until bestArea && bounds.contains(x, y)) {
                bestArea = area
                best = i
            }
        }
        return best
    }

    /**
     * Visible nodes follow the selector policy: image labels and control descriptions are
     * spoken UI, not visible text. A chat app marks message bubbles invisible and exposes
     * their only text through contentDescription, so that specific combination is still
     * read; invisible nodes with real text are not.
     */
    private fun readableText(node: AccessibilityNodeInfo): String? {
        val nativeText = node.text
        if (!node.isVisibleToUser) {
            if (!nativeText.isNullOrEmpty()) return null
            val description = node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                ?: return null
            return stripA11yRole(description).takeIf { it.isNotEmpty() }
        }
        val textGranularities = AccessibilityNodeInfo.MOVEMENT_GRANULARITY_CHARACTER or
            AccessibilityNodeInfo.MOVEMENT_GRANULARITY_WORD
        val supportsTextSelection = node.isEditable ||
            (node.movementGranularities and textGranularities) != 0 ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && node.isTextSelectable)
        val raw = accessibilityNodeText(
            text = nativeText,
            description = node.contentDescription,
            className = node.className,
            isClickable = node.isClickable,
            isLongClickable = node.isLongClickable,
            isCheckable = node.isCheckable,
            isScrollable = node.isScrollable,
            hasTextSelection = supportsTextSelection,
        ) ?: return null
        return stripA11yRole(raw.toString()).takeIf { it.isNotEmpty() }
    }

    /** Drops a node shadowed by an equal-text ancestor; identical text in another place is kept. */
    private fun deduplicate(nodes: List<HammerNode>): List<HammerNode> {
        val kept = ArrayList<HammerNode>(nodes.size)
        for (candidate in nodes) {
            val text = candidate.content ?: continue
            if (text.isEmpty()) continue
            if (kept.any { it.content == text && it.bound != candidate.bound && it.bound.contains(candidate.bound) }) continue
            kept.removeAll { it.content == text && it.bound != candidate.bound && candidate.bound.contains(it.bound) }
            kept.add(candidate)
        }
        return kept
    }

    /**
     * Douyin and MIUI append a control's role to its label ("全屏观看，按钮") and put state in
     * front ("未选中，收藏788，按钮"). Only strip the prefix when the caller does not index
     * per-character boxes, because removing a prefix shifts every following index.
     */
    fun stripA11yRole(label: String, stripPrefix: Boolean = false): String {
        var text = label
        var changed = true
        while (changed) {
            changed = false
            for (suffix in ROLE_SUFFIXES) {
                if (text.length > suffix.length && text.endsWith(suffix)) {
                    text = text.dropLast(suffix.length)
                    changed = true
                }
            }
            if (stripPrefix) {
                for (prefix in ROLE_PREFIXES) {
                    if (text.length > prefix.length && text.startsWith(prefix)) {
                        text = text.drop(prefix.length)
                        changed = true
                    }
                }
            }
        }
        return text.trim()
    }

    @Suppress("DEPRECATION")
    private fun windowRoots(service: AccessibilityService): List<AccessibilityNodeInfo> {
        val ownPackage = service.packageName
        val windows = service.windows
        try {
            return windows.sortedByDescending { it.layer }.mapNotNull { window ->
                if (window.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) return@mapNotNull null
                val root = window.root ?: return@mapNotNull null
                val packageName = root.packageName?.toString()
                if (packageName in SKIPPED_WINDOW_PACKAGES) return@mapNotNull null
                // The sheet itself is an activity window; reading it back would return our own chips.
                if (packageName != null && packageName == ownPackage) return@mapNotNull null
                root.takeIf { it.childCount > 0 }
            }
        } finally {
            windows.forEach { it.recycle() }
        }
    }

    /** Per-character boxes in screen coordinates, when the app exposes them. */
    @Suppress("DEPRECATION")
    private fun characterBounds(node: AccessibilityNodeInfo, text: CharSequence): List<Rect>? = runCatching {
        if (text.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return@runCatching null
        val extras = node.extras
        extras.putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, 0)
        extras.putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, text.length)
        node.refreshWithExtraData(
            AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY, extras,
        )
        val locations = node.extras.getParcelableArray(
            AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY,
        ) ?: return@runCatching null
        if (locations.size < text.length) return@runCatching null
        val rects = ArrayList<Rect>(text.length)
        var valid = 0
        for (index in 0 until text.length) {
            val value = locations[index]
            if (value is RectF) {
                rects.add(value.toRect())
                valid++
            } else {
                rects.add(Rect())
            }
        }
        if (valid > 0) rects else null
    }.getOrNull()
}
