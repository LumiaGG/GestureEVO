package io.github.lumiagg.gestureevo.utils

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import androidx.core.view.doOnPreDraw
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.card.MaterialCardView
import com.google.android.material.shape.CornerSize
import io.github.lumiagg.gestureevo.settings.ExternalActionSettingsActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assume.assumeTrue
import org.junit.Test

class GlassEffectUtilsTest {
    @Test
    fun cardBlurReusesUnchangedCornersAndTracksRelativeSizesAndShapeChanges() = withActivity { activity ->
        var measurements = 0
        val card = MaterialCardView(activity)
        card.shapeAppearanceModel = card.shapeAppearanceModel.toBuilder()
            .setAllCornerSizes(8f)
            .setTopRightCornerSize(CornerSize { bounds ->
                measurements++
                bounds.height() / 4f
            })
            .build()
        card.layout(0, 0, 240, 100)
        val geometry = CardBlurGeometry()
        assertArrayEquals(floatArrayOf(8f, 25f, 8f, 8f), geometry.corners(card, 0f), 0f)
        val initialMeasurements = measurements
        repeat(60) { geometry.corners(card, 0f) }
        assertEquals(initialMeasurements, measurements)
        card.layout(0, 0, 240, 200)
        assertArrayEquals(floatArrayOf(8f, 50f, 8f, 8f), geometry.corners(card, 0f), 0f)
        card.shapeAppearanceModel = card.shapeAppearanceModel.toBuilder()
            .setBottomLeftCornerSize(12f).build()
        assertArrayEquals(floatArrayOf(8f, 50f, 12f, 8f), geometry.corners(card, 0f), 0f)
    }

    @Test
    fun eachDistinctBlurRadiusReachesTheWindowOnceWithItsMatchingFlag() = withActivity { activity ->
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        val window = activity.window
        val original = requireNotNull(window.callback)
        val updates = mutableListOf<Pair<Int, Boolean>>()
        GlassEffectUtils.applyWindowBlur(window, false)
        window.callback = object : Window.Callback by original {
            override fun onWindowAttributesChanged(attrs: LayoutParams) {
                updates += attrs.blurBehindRadius to (attrs.flags and LayoutParams.FLAG_BLUR_BEHIND != 0)
                original.onWindowAttributesChanged(attrs)
            }
        }
        try {
            GlassEffectUtils.applyWindowBlurProgress(window, 0.5f)
            GlassEffectUtils.applyWindowBlurProgress(window, 0.505f)
            GlassEffectUtils.applyWindowBlur(window, true)
            GlassEffectUtils.applyWindowBlur(window, false)
            GlassEffectUtils.applyWindowBlur(window, false)
            assertEquals(listOf(36 to true, 72 to true, 0 to false), updates)
        } finally {
            window.callback = original
        }
    }

    @Test
    fun shadowTracksFadesAndIsReleasedWhenDisabledOrItsCardIsRemoved() = withActivity { activity ->
        val parent = FrameLayout(activity)
        activity.setContentView(parent)
        val card = MaterialCardView(activity).apply { radius = 16f }
        parent.addView(card, 320, 240)
        GlassEffectUtils.setCardShadowEnabled(card, true)
        GlassEffectUtils.setCardShadowEnabled(card, true)
        parent.awaitFrame()
        assertEquals(2, parent.childCount)
        val shadow = parent.getChildAt(0)
        assertSame(card, shadow.tag)
        card.alpha = 0.5f
        parent.awaitFrame()
        assertEquals(0.5f, shadow.alpha, 0f)
        GlassEffectUtils.setCardShadowEnabled(card, false)
        parent.awaitFrame()
        assertEquals(1, parent.childCount)
        assertSame(card, parent.getChildAt(0))
        GlassEffectUtils.setCardShadowEnabled(card, true)
        parent.removeView(card)
        parent.awaitFrame()
        assertEquals(0, parent.childCount)
    }

    private suspend fun View.awaitFrame() {
        val frame = CompletableDeferred<Unit>()
        doOnPreDraw { frame.complete(Unit) }
        invalidate()
        withTimeout(5_000L) { frame.await() }
    }

    private fun withActivity(test: suspend (Activity) -> Unit) = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, ExternalActionSettingsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        withContext(Dispatchers.Main) {
            try {
                test(activity)
            } finally {
                activity.finish()
            }
        }
    }
}
