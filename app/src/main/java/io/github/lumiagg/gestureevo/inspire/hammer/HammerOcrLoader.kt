package io.github.lumiagg.gestureevo.inspire.hammer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.Point
import io.github.lumiagg.gestureevo.inspire.OcrImageTextProcessor
import io.github.lumiagg.gestureevo.inspire.ScreenContentNode
import io.github.lumiagg.gestureevo.inspire.SmartSegmenter
import io.github.lumiagg.gestureevo.ocr.ScreenOcr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/**
 * OCR for the Big Bang sheet, on top of GestureEVO's existing PP-OCR pipeline.
 *
 * Lines are kept twice: [HammerLine] in crop space maps a press point to a character, while
 * [HammerTextLine] in screen space lets the sheet reveal the rows above and below.
 */
internal class HammerOcrLoader(private val context: Context) {
    private val processor = OcrImageTextProcessor(context.applicationContext)

    data class Result(val words: List<String>)

    data class AdjacentExpansion(
        val words: List<String>,
        val newStart: Int,
        val newEnd: Int,
        val prepend: Boolean,
    )

    /** Recognizes the cropped screenshot of the current session, if there is one. */
    suspend fun recognizeSelection(): Result? {
        val handle = HammerSession.acquireScreenshot() ?: return null
        return try {
            handle.bitmapOrNull?.let { recognize(it) }
        } finally {
            handle.close()
        }
    }

    suspend fun recognize(bitmap: Bitmap): Result? = withContext(Dispatchers.Default) {
        val session = ScreenOcr.openSession()
        try {
            val result = processor.process(bitmap, ocrSession = session)
            val nodes = result.imageTextNodes
            if (nodes.isEmpty()) return@withContext null
            val document = buildDocument(nodes)
            val words = SmartSegmenter.segment(context.applicationContext, document.text)
            if (words.isEmpty()) return@withContext null
            publish(document, words)
            Result(words)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w(TAG, "Big Bang OCR failed", error)
            null
        } finally {
            session.close()
        }
    }

    private fun publish(document: Document, words: List<String>) {
        HammerSession.lines = document.lines
        HammerSession.words = words
        HammerSession.wordsOcr = words
        HammerSession.wordsSource = SOURCE_OCR
        val origin = HammerSession.dragRect?.let { Point(it.left, it.top) } ?: Point(0, 0)
        val screenLines = document.lines.mapIndexed { index, line ->
            HammerTextLine(
                bounds = Rect(line.bounds).apply { offset(origin.x, origin.y) },
                text = line.text,
                charBounds = line.charBounds,
                paragraphNo = index,
            )
        }
        if (screenLines.isNotEmpty()) {
            HammerSession.allLines = screenLines
            HammerSession.shownStart = 0
            HammerSession.shownEnd = screenLines.lastIndex
        }
    }

    /**
     * Words for the rows directly above or below what is currently shown.
     *
     * Nothing is committed here: the caller advances [HammerSession.shownStart] / shownEnd
     * only after the new chips actually laid out.
     */
    suspend fun recognizeAdjacent(direction: String): AdjacentExpansion? {
        val refill = HammerSession.refillA11yLines
        if (refill != null) {
            HammerSession.refillA11yLines = null
            runSuspendCatching { refill() }
        }
        val lines = HammerSession.allLines
        if (lines.isNullOrEmpty()) return accessibilityAdjacent(direction)

        var start = HammerSession.shownStart
        var end = HammerSession.shownEnd
        if (start < 0 || end < start || end > lines.lastIndex) {
            start = 0
            end = lines.lastIndex
        }
        val prepend = direction == "before"
        val from: Int
        val to: Int
        if (prepend) {
            from = (start - ADJACENT_LINE_BATCH).coerceAtLeast(0)
            to = start - 1
        } else {
            from = end + 1
            to = (end + ADJACENT_LINE_BATCH).coerceAtMost(lines.lastIndex)
        }
        if (from > to || from < 0 || to > lines.lastIndex) return null
        val picked = lines.subList(from, to + 1).filter { it.text.isNotBlank() }
        if (picked.isEmpty()) return null
        val joined = joinByParagraph(picked)
        if (joined.isEmpty()) return null
        val words = SmartSegmenter.segment(context.applicationContext, joined)
        if (words.isEmpty()) return null
        return AdjacentExpansion(words, from, to, prepend)
    }

    fun hasAdjacent(direction: String): Boolean {
        if (HammerSession.refillA11yLines != null) return true
        val lines = HammerSession.allLines ?: return false
        if (lines.isEmpty()) return false
        val start = HammerSession.shownStart
        val end = HammerSession.shownEnd
        if (start < 0 || end < start) return false
        return if (direction == "before") start > 0 else end < lines.lastIndex
    }

    /** Fallback when no whole-screen line cache exists: read nodes just outside the band. */
    private suspend fun accessibilityAdjacent(direction: String): AdjacentExpansion? {
        val nodes = HammerSession.accessibilityNodes ?: return null
        val top = HammerSession.bandTop
        val bottom = HammerSession.bandBottom
        if (top <= 0 || bottom <= top) return null
        val candidates = if (direction == "before") {
            nodes.filter { it.bound.bottom <= top }.sortedByDescending { it.bound.top }.take(ADJACENT_LINE_BATCH)
        } else {
            nodes.filter { it.bound.top >= bottom }.sortedBy { it.bound.top }.take(ADJACENT_LINE_BATCH)
        }
        if (candidates.isEmpty()) return null
        val text = candidates.joinToString("\n") { it.content.orEmpty() }.trim()
        if (text.isBlank()) return null
        HammerSession.bandTop = candidates.minOf { it.bound.top }
        HammerSession.bandBottom = candidates.maxOf { it.bound.bottom }
        val words = SmartSegmenter.segment(context.applicationContext, text)
        if (words.isEmpty()) return null
        return AdjacentExpansion(
            words = words,
            newStart = HammerSession.shownStart,
            newEnd = HammerSession.shownEnd,
            prepend = direction == "before",
        )
    }

    private fun joinByParagraph(lines: List<HammerTextLine>): String {
        val builder = StringBuilder()
        var previous = lines.first().paragraphNo
        lines.forEachIndexed { index, line ->
            val text = line.text.trim()
            if (text.isEmpty()) return@forEachIndexed
            if (builder.isNotEmpty() && index > 0 && line.paragraphNo != previous) builder.append('\n')
            previous = line.paragraphNo
            builder.append(text)
        }
        return builder.toString()
    }

    private class Document(val text: String, val lines: List<HammerLine>)

    /**
     * Groups OCR boxes into visual rows and records each row's character range in the document.
     * The document is line-joined, so each visual row is one paragraph for pull-to-extend.
     */
    private fun buildDocument(nodes: List<ScreenContentNode>): Document {
        val rows = groupIntoRows(nodes)
        val builder = StringBuilder()
        val lines = ArrayList<HammerLine>(rows.size)
        rows.forEach { row ->
            val (lineText, charBounds) = joinRow(row)
            if (lineText.isEmpty()) return@forEach
            if (builder.isNotEmpty()) builder.append('\n')
            val start = builder.length
            builder.append(lineText)
            val bounds = Rect(
                row.minOf { it.bound.left }, row.minOf { it.bound.top },
                row.maxOf { it.bound.right }, row.maxOf { it.bound.bottom },
            )
            lines.add(HammerLine(start, builder.length, bounds, lineText, charBounds))
        }
        return Document(builder.toString(), lines)
    }

    private fun groupIntoRows(nodes: List<ScreenContentNode>): List<List<ScreenContentNode>> {
        val sorted = nodes.sortedWith(compareBy({ it.bound.top }, { it.bound.left }))
        val rows = ArrayList<MutableList<ScreenContentNode>>()
        for (node in sorted) {
            val row = rows.lastOrNull()
            if (row != null && overlapsVertically(row.last(), node)) row.add(node)
            else rows.add(mutableListOf(node))
        }
        rows.forEach { it.sortBy { node -> node.bound.left } }
        return rows
    }

    private fun overlapsVertically(a: ScreenContentNode, b: ScreenContentNode): Boolean {
        val overlap = min(a.bound.bottom, b.bound.bottom) - max(a.bound.top, b.bound.top)
        val shorter = min(a.bound.height(), b.bound.height())
        return shorter > 0 && overlap * 2 >= shorter
    }

    /** Joins one visual row, keeping a space only where the source had a visible gap. */
    private fun joinRow(row: List<ScreenContentNode>): Pair<String, List<Rect>?> {
        val builder = StringBuilder()
        var previous: ScreenContentNode? = null
        var previousText = ""
        for (node in row) {
            val text = node.content?.trim().orEmpty()
            if (text.isEmpty()) continue
            if (previous != null && needsSpace(previous, previousText, node, text)) builder.append(' ')
            builder.append(text)
            previous = node
            previousText = text
        }
        // ScreenContentNode only exposes the whole box, so there are no per-character bounds.
        return builder.toString() to null
    }

    private fun needsSpace(previous: ScreenContentNode, previousText: String, node: ScreenContentNode, text: String): Boolean {
        if (previousText.isEmpty() || text.isEmpty()) return false
        if (previousText.last().isWhitespace() || text.first().isWhitespace()) return false
        if (text.first() in CLOSING_PUNCTUATION) return false
        if (previousText.last() in OPENING_PUNCTUATION) return false
        val gap = node.bound.left - previous.bound.right
        if (gap > charGapPx()) return true
        val a = previousText.last()
        val b = text.first()
        if (isCjk(a) || isCjk(b)) return false
        if (a.isLetterOrDigit() && b.isLetterOrDigit()) return false
        if (a in CLOSING_PUNCTUATION || b in OPENING_PUNCTUATION) return false
        return false
    }

    private fun charGapPx(): Int =
        (CHAR_GAP_DP * context.resources.displayMetrics.density).toInt()

    private fun isCjk(ch: Char): Boolean =
        Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.HAN ||
            ch in '\u3000'..'\u303f' || ch in '\uff00'..'\uffef'

    companion object {
        private const val TAG = "HammerOcrLoader"
        private const val SOURCE_OCR = "ocr"
        private const val ADJACENT_LINE_BATCH = 3
        private const val CHAR_GAP_DP = 10f
        private const val CLOSING_PUNCTUATION = "，。！？；：、）》」』】,.!?;:)]}"
        private const val OPENING_PUNCTUATION = "（《「『【([{"
    }
}