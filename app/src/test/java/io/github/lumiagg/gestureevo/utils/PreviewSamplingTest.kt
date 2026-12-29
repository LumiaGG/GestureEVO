package io.github.lumiagg.gestureevo.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewSamplingTest {
    @Test fun longScreenshotsAndPanoramasAreBoundedByTheirLongSide() {
        assertEquals(16, fitPreviewSampleSize(1080, 16000, 800, 800))
        assertEquals(16, fitPreviewSampleSize(16000, 1080, 800, 800))
    }

    @Test fun maintainsEnoughPixelsForTheFittedImage() {
        assertEquals(1, fitPreviewSampleSize(800, 800, 800, 800))
        assertEquals(1, fitPreviewSampleSize(500, 100, 800, 800))
        assertEquals(2, fitPreviewSampleSize(2160, 1792, 1080, 900))
        assertEquals(1, fitPreviewSampleSize(2159, 1792, 1080, 900))
        assertEquals(4, fitPreviewSampleSize(1080, 3600, 1080, 900))
    }
}
