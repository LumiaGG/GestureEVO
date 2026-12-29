package io.github.lumiagg.gestureevo.utils.icon

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class IconMemoryCacheTest {
    @Test fun budgetEvictsLeastRecentIconsWithoutRecyclingViewsBitmaps() {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        fun icon(size: Int) = BitmapDrawable(resources, Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888))
        val cache = IconMemoryCache(128)
        val held = icon(128)
        cache.put("first", icon(128))
        cache.put("old", held)
        assertNotNull(cache["first"])
        cache.put("last", icon(128))
        assertNull(cache["old"])
        assertNotNull(cache["first"])
        cache.put("oversized", icon(256))
        assertNull(cache["oversized"])
        assertNotNull(cache["last"])
        cache.clear()
        assertNull(cache["first"])
        assertFalse(held.bitmap.isRecycled)
    }
}
