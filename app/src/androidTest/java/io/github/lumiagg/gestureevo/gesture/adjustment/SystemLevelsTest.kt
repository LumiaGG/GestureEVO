package io.github.lumiagg.gestureevo.gesture.adjustment

import android.media.AudioManager
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lumiagg.gestureevo.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeFalse
import org.junit.Test

class SystemLevelsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun mediaUsesTheMusicStreamAndHonoursFixedVolume() {
        val audio = requireNotNull(context.getSystemService(AudioManager::class.java))
        val levels = SystemLevels(context)
        if (audio.isVolumeFixed) {
            val failure = assertThrows(AdjustmentUnavailable::class.java) {
                levels.read(AdjustmentTarget.MEDIA_VOLUME)
            }
            assertEquals(R.string.adjustment_volume_fixed, failure.messageId)
        } else {
            val level = levels.read(AdjustmentTarget.MEDIA_VOLUME)
            assertEquals(audio.getStreamVolume(AudioManager.STREAM_MUSIC), level.value)
            assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), level.maximum)
        }
    }

    @Test
    fun brightnessExplainsTheCurrentRestrictionWithoutRequestingAccess() {
        val expected = if (!Settings.System.canWrite(context)) {
            R.string.adjustment_brightness_permission
        } else {
            val mode = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE)
            assumeFalse(mode == Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            R.string.adjustment_brightness_auto
        }
        val failure = assertThrows(AdjustmentUnavailable::class.java) {
            SystemLevels(context).read(AdjustmentTarget.BRIGHTNESS)
        }
        assertEquals(expected, failure.messageId)
    }
}
