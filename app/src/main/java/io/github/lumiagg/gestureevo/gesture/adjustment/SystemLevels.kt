package io.github.lumiagg.gestureevo.gesture.adjustment

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.annotation.WorkerThread
import io.github.lumiagg.gestureevo.R
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class AdjustmentUnavailable(@StringRes val messageId: Int) : Exception()

internal class SystemLevels(private val context: Context) {
    private val brightness = BrightnessRange()
    private val audio by lazy { requireNotNull(context.getSystemService(AudioManager::class.java)) }

    @WorkerThread
    fun read(target: AdjustmentTarget): AdjustmentLevel = when (target) {
        AdjustmentTarget.MEDIA_VOLUME -> {
            val min = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                audio.getStreamMinVolume(AudioManager.STREAM_MUSIC)
            } else 0
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (audio.isVolumeFixed || min >= max) throw AdjustmentUnavailable(R.string.adjustment_volume_fixed)
            AdjustmentLevel(audio.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(min, max), min, max)
        }
        AdjustmentTarget.BRIGHTNESS -> {
            requireManualBrightness()
            val current = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            val maximum = brightness.maximumFor(current, ::systemBrightnessLimit)
                ?: throw AdjustmentUnavailable(R.string.adjustment_brightness_range)
            // Zero is the platform's backlight-off value.
            AdjustmentLevel(current.coerceAtLeast(1), 1, maximum)
        }
    }

    @WorkerThread
    suspend fun write(target: AdjustmentTarget, value: Int): Int = when (target) {
        AdjustmentTarget.MEDIA_VOLUME -> {
            currentCoroutineContext().ensureActive()
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
            audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        }
        AdjustmentTarget.BRIGHTNESS -> {
            requireManualBrightness()
            currentCoroutineContext().ensureActive()
            val resolver = context.contentResolver
            if (!Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, value)) {
                throw AdjustmentUnavailable(R.string.adjustment_brightness_failed)
            }
            Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS)
        }
    }

    private fun requireManualBrightness() {
        if (!Settings.System.canWrite(context)) {
            throw AdjustmentUnavailable(R.string.adjustment_brightness_permission)
        }
        val mode = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE)
        if (mode != Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) {
            throw AdjustmentUnavailable(R.string.adjustment_brightness_auto)
        }
    }

    @SuppressLint("DiscouragedApi")
    private fun systemBrightnessLimit(): Int {
        val resources = context.resources
        val id = resources.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
        return if (id != 0) resources.getInteger(id) else 0
    }
}
