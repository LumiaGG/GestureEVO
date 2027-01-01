package io.github.lumiagg.gestureevo.inspire.hammer

import android.graphics.Rect

/** One accessibility text node as the Big Bang flow sees it. */
data class HammerNode(
    val bound: Rect,
    val content: String?,
    /** Per-character boxes in screen coordinates, when the app exposes them. */
    val charBounds: List<Rect>? = null,
    /** False for nodes outside the pressed block; they only feed pull-to-extend. */
    val inRect: Boolean = true,
) {
    val area: Int get() = bound.width() * bound.height()
}

/** One OCR line in crop space with its character range in the joined text. */
data class HammerLine(
    val start: Int,
    val end: Int,
    val bounds: Rect,
    val text: String = "",
    val charBounds: List<Rect>? = null,
)

/** One screen-space text line, independent of whether OCR or accessibility produced it. */
data class HammerTextLine(
    val bounds: Rect,
    val text: String,
    val charBounds: List<Rect>? = null,
    val paragraphNo: Int = 0,
)