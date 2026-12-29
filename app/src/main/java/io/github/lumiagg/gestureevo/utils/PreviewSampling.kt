package io.github.lumiagg.gestureevo.utils

/** A fit-center preview needs enough pixels on its limiting axis, including for long screenshots. */
internal fun fitPreviewSampleSize(width: Int, height: Int, maxWidth: Int, maxHeight: Int): Int =
    Integer.highestOneBit(maxOf(1, width / maxWidth, height / maxHeight))
