package io.github.lumiagg.gestureevo.inspire.hammer

import android.graphics.Point
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import io.github.lumiagg.gestureevo.gesture.GestureService
import io.github.lumiagg.gestureevo.inspire.HammerActivity
import io.github.lumiagg.gestureevo.inspire.SmartSegmenter
import io.github.lumiagg.gestureevo.inspire.cropByRect
import io.github.lumiagg.gestureevo.settings.InspireSettingsActivity
import io.github.lumiagg.gestureevo.utils.VibratorUtils
import io.github.lumiagg.gestureevo.utils.readKey
import io.github.lumiagg.gestureevo.utils.settingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The press-to-BigBang pipeline: ripple → target block → text → sheet.
 *
 * It owns nothing of GestureEVO's inspire selection: the target block, the text, the screenshot
 * and the resulting words all live in [HammerSession] until the sheet closes. The only touch on
 * shared state is launching [HammerActivity].
 */
internal class HammerPressFlow(
    private val service: GestureService,
    private val scope: CoroutineScope,
) {
    private val overlay = HammerRippleOverlay(service, scope)
    private var job: Job? = null
    /** Whole-screen tree read owned by the latest press, cancelled when a newer one arrives. */
    private var prefetch: Deferred<List<HammerNode>>? = null
    @Volatile private var sessionId = 0

    fun onPress(x: Int, y: Int) {
        // The sheet owns the screen while it is showing; a press on its own chips must not
        // start a second session against the app underneath.
        if (HammerSession.sheetVisible) return
        val id = ++sessionId
        prefetch?.cancel()
        prefetch = null
        job?.cancel()
        job = scope.launch {
            try {
                handlePress(id, x, y)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "press flow failed", error)
                if (id == sessionId) {
                    prefetch?.cancel()
                    prefetch = null
                    withContext(Dispatchers.Main) { overlay.cancelNow() }
                }
            }
        }
    }

    /** Drops the pending session (service destroyed, another overlay took over, ...). */
    fun cancel() {
        sessionId += 1
        prefetch?.cancel()
        prefetch = null
        job?.cancel()
        job = null
        overlay.cancelNow()
    }

    private fun alive(id: Int): Boolean = id == sessionId

    private suspend fun handlePress(id: Int, x: Int, y: Int) {
        val pressAt = SystemClock.uptimeMillis()
        HammerSession.beginPress()
        HammerSession.boomOrigin = Point(x, y)
        val metrics = service.resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val screen = Rect(0, 0, width, height)

        withContext(Dispatchers.Main) { overlay.showRipple(x, y) }
        if (service.settingsStore.readKey(InspireSettingsActivity.KEY_INSPIRE_SELECTION_VIBRATE, true)) {
            VibratorUtils.vibrator(service, true)
        }
        // Accessibility is the fast path, but a huge or stalled tree must not hold the sheet
        // forever. Once this budget is spent the press goes straight to screenshot OCR.
        val a11yTimeoutMs = service.settingsStore
            .readKey(KEY_A11Y_TIMEOUT_MS, DEFAULT_A11Y_TIMEOUT_MS)
            .coerceIn(MIN_A11Y_TIMEOUT_MS, MAX_A11Y_TIMEOUT_MS)
        val a11yDeadline = pressAt + a11yTimeoutMs
        // Whole-screen read starts now, while the app under the finger is still the focused
        // window. It feeds pull-to-extend and never blocks the sheet.
        val prefetch = scope.async(Dispatchers.Default) {
            val remaining = a11yDeadline - SystemClock.uptimeMillis()
            if (remaining <= 0) {
                emptyList()
            } else {
                withTimeoutOrNull(remaining) {
                    runSuspendCatching {
                        HammerTextExtractor.collect(
                            service, screen, x, y,
                            includeOutside = true,
                            maxNodes = PREFETCH_NODE_BUDGET,
                            maxDurationMs = PREFETCH_BUDGET_MS,
                        )
                    }.getOrDefault(emptyList())
                } ?: emptyList()
            }
        }
        if (!alive(id)) {
            prefetch.cancel()
            return
        }
        this.prefetch = prefetch

        val hitRemaining = a11yDeadline - SystemClock.uptimeMillis()
        var a11yTimedOut = hitRemaining <= 0
        val hit = if (a11yTimedOut) {
            null
        } else {
            val result = withTimeoutOrNull(hitRemaining) {
                runSuspendCatching { HammerTextExtractor.hitTest(service, x, y) }
            }
            if (result == null) a11yTimedOut = true
            result?.getOrNull()
        }
        if (!alive(id)) { prefetch.cancel(); return }
        val resolved = hit?.bound
        val imagePress = hit != null && hit.className.contains("Image", ignoreCase = true) &&
            hit.area in 1..(width * height * 0.9f).toInt()
        val target = resolveTarget(hit, x, y, width, height)
        HammerSession.dragRect = Rect(target)
        val seedBound = hit?.seedBound
        val seedUsable = seedBound != null && resolved != null && (
            resolved.contains(seedBound) ||
                (seedBound.contains(resolved) && seedBound.width().toLong() * seedBound.height() < width.toLong() * height / 2)
            )
        val seedText = hit?.seedText?.takeIf { seedUsable && it.isNotBlank() }

        // Give the whole-screen walk only a short grace: a warm tree answers in tens of ms,
        // a cold one (Douyin: ~1100 nodes, 1.4-5 s) must not hold the sheet back.
        val remainingBeforeWords = (a11yDeadline - SystemClock.uptimeMillis()).coerceAtLeast(0L)
        val graceMs = minOf(if (seedText != null) SEED_GRACE_MS else WALK_GRACE_MS, remainingBeforeWords)
        val prefetched = if (!a11yTimedOut && graceMs > 0) {
            withTimeoutOrNull(graceMs) { prefetch.await() }
        } else null
        val wholeScreenNodes = if (a11yTimedOut) null else prefetched.takeIf { !it.isNullOrEmpty() }
        var wordNodes: List<HammerNode> = emptyList()
        if (!imagePress && !a11yTimedOut) {
            wordNodes = when {
                wholeScreenNodes != null -> wholeScreenNodes.filter { coversMostOfBand(it.bound, target) }
                seedText != null -> listOf(
                    HammerNode(
                        seedBound!!.let { rect -> Rect(rect).apply { if (!intersect(target)) set(target) } },
                        seedText,
                        null,
                        inRect = true,
                    )
                )
                else -> {
                    val remaining = a11yDeadline - SystemClock.uptimeMillis()
                    if (remaining <= 0) {
                        a11yTimedOut = true
                        emptyList()
                    } else {
                        val collected = withTimeoutOrNull(remaining) {
                            runSuspendCatching {
                                HammerTextExtractor.collect(
                                    service, target, x, y,
                                    includeOutside = false, walkBounds = target,
                                )
                            }
                        }
                        if (collected == null) {
                            a11yTimedOut = true
                            emptyList()
                        } else {
                            collected.getOrNull().orEmpty()
                                .filter { coversMostOfBand(it.bound, target) }
                        }
                    }
                }
            }
        }
        if (a11yTimedOut) {
            Log.d(TAG, "accessibility timed out after ${a11yTimeoutMs}ms; falling back to OCR")
            prefetch.cancel()
            if (this.prefetch === prefetch) this.prefetch = null
        }

        var words: List<String>? = null
        if (wordNodes.isNotEmpty()) {
            val text = wordNodes.joinToString("") { it.content.orEmpty() }
            val segmented = withContext(Dispatchers.Default) {
                runSuspendCatching { SmartSegmenter.segment(service.applicationContext, text).toList() }.getOrNull()
            }
            if (!segmented.isNullOrEmpty()) {
                words = segmented
                val lines = wordNodes.mapIndexed { index, node ->
                    HammerTextLine(Rect(node.bound), node.content.orEmpty(), node.charBounds, index)
                }
                HammerSession.wordsA11y = segmented
                HammerSession.wordsSource = SOURCE_A11Y
                HammerSession.wordNodes = wordNodes
                HammerSession.accessibilityNodes = wholeScreenNodes ?: wordNodes
                HammerSession.bandTop = target.top
                HammerSession.bandBottom = target.bottom
                HammerSession.allLines = lines
                HammerSession.shownStart = 0
                HammerSession.shownEnd = lines.lastIndex
            }
        }

        if (words == null) {
            // Screenshot OCR. Hide the ripple so its rings are not captured into the crop.
            withContext(Dispatchers.Main) { overlay.hideForCapture() }
            val shot = runSuspendCatching { service.takeManagedScreenshot() }.getOrNull()
            val cropped = shot?.use { it.cropByRect(target) }
            withContext(Dispatchers.Main) { overlay.showAfterCapture() }
            if (!alive(id)) { prefetch.cancel(); return }
            if (cropped != null) {
                HammerSession.replaceScreenshot(cropped)
                val bitmap = cropped.bitmapOrNull
                val result = if (bitmap != null) {
                    runSuspendCatching { HammerOcrLoader(service).recognize(bitmap) }.getOrNull()
                } else null
                if (result != null) {
                    words = result.words
                    if (HammerSession.accessibilityNodes == null) {
                        HammerSession.accessibilityNodes = wordNodes.takeIf { it.isNotEmpty() }
                        HammerSession.bandTop = target.top
                        HammerSession.bandBottom = target.bottom
                    }
                }
            }
        }

        if (words.isNullOrEmpty()) {
            if (alive(id)) {
                withContext(Dispatchers.Main) { overlay.fadeOut() }
                HammerSession.clear()
                Log.d(TAG, "no words from accessibility or OCR, rect=$target")
            }
            prefetch.cancel()
            return
        }

        HammerSession.words = words
        HammerSession.dragRect = Rect(target)
        publishLinesLater(id, prefetch, wholeScreenNodes, target, y)
        Log.d(TAG, "words ready in ${SystemClock.uptimeMillis() - pressAt}ms source=${HammerSession.wordsSource}")
        withContext(Dispatchers.Main) { HammerActivity.start(service) }
        withTimeoutOrNull(READY_TIMEOUT_MS) { HammerSession.readySignal.first { it } }
        if (alive(id)) withContext(Dispatchers.Main) { overlay.fadeOut() }
    }

    /** Whole-screen lines for pull-to-extend, published once the tree read has landed. */
    private fun publishLinesLater(
        id: Int,
        prefetch: Deferred<List<HammerNode>>,
        wholeScreenNodes: List<HammerNode>?,
        target: Rect,
        pressY: Int,
    ) {
        if (wholeScreenNodes != null || prefetch.isCancelled) return
        val publish: suspend () -> Boolean = {
            val nodes = runSuspendCatching { prefetch.await() }.getOrDefault(emptyList())
            val current = HammerSession.allLines
            if (!alive(id) || nodes.isEmpty() || (current != null && current.size > 1)) {
                false
            } else {
                val lines = linesFromNodes(nodes, service.resources.displayMetrics.heightPixels)
                if (lines.isEmpty()) {
                    false
                } else {
                    HammerSession.allLines = lines
                    val nearest = lines.indices.minByOrNull { index ->
                        kotlin.math.abs(lines[index].bounds.centerY() - pressY)
                    } ?: 0
                    HammerSession.shownStart = nearest
                    HammerSession.shownEnd = nearest
                    true
                }
            }
        }
        HammerSession.refillA11yLines = publish
        scope.launch(Dispatchers.Default) { publish() }
    }

    private fun resolveTarget(hit: PointHit?, x: Int, y: Int, width: Int, height: Int): Rect {
        val resolved = hit?.bound
        val bandHalf = (height * 0.18f).toInt()
        val bandTop = (y - bandHalf).coerceAtLeast(0)
        val bandBottom = (y + bandHalf).coerceAtMost(height)
        val degenerate = resolved == null || resolved.width() < MIN_PRESS_RECT_PX ||
            resolved.height() < MIN_PRESS_RECT_PX
        val imagePress = hit != null && hit.className.contains("Image", ignoreCase = true) &&
            hit.area in 1..(width * height * 0.9f).toInt()
        return when {
            degenerate -> Rect(0, bandTop, width, bandBottom)
            imagePress -> resolved
            resolved.height() > height * 0.45f -> Rect(resolved.left, bandTop, resolved.right, bandBottom)
            else -> resolved
        }
    }

    /** Drops edge slivers: a sender name just above the bubble only touches the band by a few pixels. */
    private fun coversMostOfBand(bounds: Rect, target: Rect): Boolean {
        val overlap = minOf(bounds.bottom, target.bottom) - maxOf(bounds.top, target.top)
        val shorter = minOf(bounds.height(), target.height())
        return overlap > 0 && overlap * 2 >= shorter
    }

    /**
     * Screen-space lines from accessibility nodes. Fragments are dropped, containers kept:
     * dropping a container would split one sentence into the pieces its spans expose.
     */
    private fun linesFromNodes(nodes: List<HammerNode>, screenHeight: Int): List<HammerTextLine> {
        val contentTop = screenHeight / 20
        val contentBottom = screenHeight - screenHeight / 20
        return nodes.filter { node ->
            val text = node.content
            if (text.isNullOrBlank()) return@filter false
            if (node.bound.centerY() !in contentTop..contentBottom) return@filter false
            nodes.none { outer ->
                outer !== node && !outer.content.isNullOrBlank() &&
                    outer.bound != node.bound && outer.bound.contains(node.bound) &&
                    outer.content.contains(text)
            }
        }.mapIndexed { index, node ->
            HammerTextLine(Rect(node.bound), node.content.orEmpty(), node.charBounds, index)
        }
    }

    companion object {
        const val TAG = "HammerPressFlow"
        const val MIN_PRESS_RECT_PX = 16
        const val WALK_GRACE_MS = 120L
        const val SEED_GRACE_MS = 40L
        const val READY_TIMEOUT_MS = 8_000L
        const val PREFETCH_NODE_BUDGET = 480
        const val PREFETCH_BUDGET_MS = 600
        const val SOURCE_A11Y = "a11y"

        /** Milliseconds the accessibility walk may take before the press falls back to OCR. */
        const val KEY_A11Y_TIMEOUT_MS = "press_a11y_timeout_ms"
        const val DEFAULT_A11Y_TIMEOUT_MS = 3_000
        const val MIN_A11Y_TIMEOUT_MS = 1_000
        const val MAX_A11Y_TIMEOUT_MS = 10_000
    }
}
