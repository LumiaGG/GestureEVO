package io.github.lumiagg.gestureevo.inspire.hammer

import android.graphics.Point
import android.graphics.Rect
import io.github.lumiagg.gestureevo.inspire.ManagedBitmap
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Transient state of the press-to-BigBang flow.
 *
 * Kept apart from GestureEVO's own inspire selection session on purpose: the Big Bang sheet is
 * an optional, independently triggered feature and must not read or overwrite the selector's
 * text, screenshot or trigger side.
 */
object HammerSession {
    /** Bumped by every new press; a closing sheet only releases captures of its own generation. */
    @Volatile var generation: Int = 0

    /** Screen point the press came from, used as the origin of the reveal. */
    var boomOrigin: Point? = null

    /** Pressed block in screen coordinates. */
    var dragRect: Rect? = null

    var words: List<String>? = null
    var wordsA11y: List<String>? = null
    var wordsOcr: List<String>? = null
    /** "a11y" or "ocr": which source produced [words]. */
    var wordsSource: String? = null

    /** OCR lines in crop space (same origin as [dragRect]), used to map the press to a word. */
    var lines: List<HammerLine>? = null
    /** Accessibility nodes the words were built from, in text order. */
    var wordNodes: List<HammerNode>? = null
    var accessibilityNodes: List<HammerNode>? = null

    /** Every known line on screen, in screen coordinates, for pull-to-extend. */
    var allLines: List<HammerTextLine>? = null
    var shownStart: Int = -1
    var shownEnd: Int = -1
    var bandTop: Int = 0
    var bandBottom: Int = 0

    /** Runs one whole-screen accessibility read on demand when a seeded sheet is pulled. */
    var refillA11yLines: (suspend () -> Boolean)? = null

    private var screenshot: ManagedBitmap? = null

    /** Fires true when the sheet has chips on screen (or gave up), releasing the press ripple. */
    val readySignal = MutableStateFlow(false)

    /** True while the Big Bang sheet is the resumed foreground activity. */
    @Volatile var sheetVisible: Boolean = false

    fun markReady() { readySignal.value = true }
    fun resetReady() { readySignal.value = false }

    @Synchronized
    fun replaceScreenshot(handle: ManagedBitmap?) {
        val acquired = handle?.acquire()
        screenshot?.close()
        screenshot = acquired
    }

    @Synchronized
    fun acquireScreenshot(): ManagedBitmap? = screenshot?.acquire()

    /** True when this session already owns a screenshot the OCR fallback can use. */
    @Synchronized
    fun hasScreenshot(): Boolean = screenshot != null

    @Synchronized
    fun clearScreenshot() {
        screenshot?.close()
        screenshot = null
    }

    fun resetLines() {
        allLines = null
        shownStart = -1
        shownEnd = -1
        refillA11yLines = null
    }

    /** Clears everything except the current generation, so a new press starts from a blank slate. */
    fun beginPress() {
        generation += 1
        boomOrigin = null
        dragRect = null
        words = null
        wordsA11y = null
        wordsOcr = null
        wordsSource = null
        lines = null
        wordNodes = null
        accessibilityNodes = null
        bandTop = 0
        bandBottom = 0
        resetLines()
        resetReady()
        clearScreenshot()
    }

    /** Releases everything owned by the sheet once the session is over. */
    fun clear() {
        clearScreenshot()
        resetReady()
        words = null
        wordsA11y = null
        wordsOcr = null
        wordsSource = null
        lines = null
        wordNodes = null
        accessibilityNodes = null
        bandTop = 0
        bandBottom = 0
        dragRect = null
        boomOrigin = null
        resetLines()
    }
}
