package io.github.lumiagg.gestureevo.press

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.lifecycleScope
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.ActivityPressSettingsBinding
import io.github.lumiagg.gestureevo.inspire.HammerAppearance
import io.github.lumiagg.gestureevo.inspire.hammer.HammerPressFlow
import io.github.lumiagg.gestureevo.utils.readKey
import io.github.lumiagg.gestureevo.utils.saveKey
import io.github.lumiagg.gestureevo.utils.settingsStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The one page for press-to-BigBang: master switch, gesture ownership, trigger calibration and
 * the panel gutter.
 *
 * Everything is written to the shared settings store, so [PressController] reacts while the
 * screen is still open and this page keeps no copy of the state.
 */
class PressSettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityPressSettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPressSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.resetDefaultsButton.setOnClickListener { restoreDefaults() }
        lifecycleScope.launch {
            val preferences = settingsStore.data.first()
            bindSwitches(preferences)
            bindSliders(preferences)
        }
    }

    private fun bindSwitches(preferences: Preferences) {
        binding.pressEnabledSwitch.isChecked = preferences.readKey(PressController.KEY_ENABLED, false)
        binding.pressEnabledSwitch.setOnCheckedChangeListener { _, checked ->
            persist(PressController.KEY_ENABLED, checked)
        }
        binding.exclusiveGestureSwitch.isChecked =
            preferences.readKey(PressController.KEY_EXCLUSIVE, false)
        binding.exclusiveGestureSwitch.setOnCheckedChangeListener { _, checked ->
            persist(PressController.KEY_EXCLUSIVE, checked)
        }
    }

    private fun bindSliders(preferences: Preferences) {
        val defaults = PressConfig()
        val a11yTimeout = preferences.readKey(
            HammerPressFlow.KEY_A11Y_TIMEOUT_MS,
            HammerPressFlow.DEFAULT_A11Y_TIMEOUT_MS,
        )
        bindSlider(
            slider = binding.a11yTimeoutSlider,
            initial = a11yTimeout / MILLIS_PER_SECOND,
            render = { value ->
                binding.a11yTimeoutValue.text =
                    getString(R.string.press_settings_a11y_timeout_value, value)
            },
            save = { value ->
                settingsStore.saveKey(HammerPressFlow.KEY_A11Y_TIMEOUT_MS, value * MILLIS_PER_SECOND)
            },
        )
        bindSlider(
            slider = binding.pressureSlider,
            initial = preferences.readKey(PressController.KEY_PRESSURE_THRESHOLD, defaults.pressureThreshold),
            render = { value -> binding.pressureValue.text = getString(R.string.press_settings_value, value) },
            save = { value -> settingsStore.saveKey(PressController.KEY_PRESSURE_THRESHOLD, value) },
        )
        bindSlider(
            slider = binding.majorSlider,
            initial = preferences.readKey(PressController.KEY_MAJOR_THRESHOLD, defaults.majorThreshold),
            render = { value -> binding.majorValue.text = getString(R.string.press_settings_value, value) },
            save = { value -> settingsStore.saveKey(PressController.KEY_MAJOR_THRESHOLD, value) },
        )
        bindSlider(
            slider = binding.framesSlider,
            initial = preferences.readKey(PressController.KEY_CONFIRM_FRAMES, defaults.confirmFrames),
            render = { value -> binding.framesValue.text = framesText(value) },
            save = { value -> settingsStore.saveKey(PressController.KEY_CONFIRM_FRAMES, value) },
        )
        bindSlider(
            slider = binding.sideInsetSlider,
            initial = preferences.readKey(
                HammerAppearance.KEY_SIDE_INSET_DP,
                HammerAppearance.DEFAULT_SIDE_INSET_DP,
            ),
            render = { value ->
                HammerAppearance.sideInsetDp = value
                binding.sideInsetValue.text =
                    getString(R.string.inspire_settings_side_inset_value, value)
            },
            save = { value -> settingsStore.saveKey(HammerAppearance.KEY_SIDE_INSET_DP, value) },
        )
    }

    private fun bindSlider(
        slider: Slider,
        initial: Int,
        render: (Int) -> Unit,
        save: suspend (Int) -> Unit,
    ) {
        val value = initial.coerceIn(slider.valueFrom.toInt(), slider.valueTo.toInt())
        slider.value = value.toFloat()
        render(value)
        slider.addOnChangeListener { _, newValue, fromUser ->
            if (fromUser) render(newValue.toInt())
        }
        slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) {
                val newValue = slider.value.toInt()
                lifecycleScope.launch { save(newValue) }
            }
        })
    }

    /** Restores calibration and panel appearance; the two switches keep their state. */
    private fun restoreDefaults() {
        val defaults = PressConfig()
        binding.pressureSlider.value = defaults.pressureThreshold.toFloat()
        binding.pressureValue.text = getString(R.string.press_settings_value, defaults.pressureThreshold)
        binding.majorSlider.value = defaults.majorThreshold.toFloat()
        binding.majorValue.text = getString(R.string.press_settings_value, defaults.majorThreshold)
        binding.framesSlider.value = defaults.confirmFrames.toFloat()
        binding.framesValue.text = framesText(defaults.confirmFrames)
        binding.a11yTimeoutSlider.value =
            (HammerPressFlow.DEFAULT_A11Y_TIMEOUT_MS / MILLIS_PER_SECOND).toFloat()
        binding.a11yTimeoutValue.text = getString(
            R.string.press_settings_a11y_timeout_value,
            HammerPressFlow.DEFAULT_A11Y_TIMEOUT_MS / MILLIS_PER_SECOND,
        )
        binding.sideInsetSlider.value = HammerAppearance.DEFAULT_SIDE_INSET_DP.toFloat()
        HammerAppearance.sideInsetDp = HammerAppearance.DEFAULT_SIDE_INSET_DP
        binding.sideInsetValue.text = getString(
            R.string.inspire_settings_side_inset_value,
            HammerAppearance.DEFAULT_SIDE_INSET_DP,
        )
        lifecycleScope.launch {
            settingsStore.saveKey(PressController.KEY_PRESSURE_THRESHOLD, defaults.pressureThreshold)
            settingsStore.saveKey(PressController.KEY_MAJOR_THRESHOLD, defaults.majorThreshold)
            settingsStore.saveKey(PressController.KEY_CONFIRM_FRAMES, defaults.confirmFrames)
            settingsStore.saveKey(
                HammerPressFlow.KEY_A11Y_TIMEOUT_MS,
                HammerPressFlow.DEFAULT_A11Y_TIMEOUT_MS,
            )
            settingsStore.saveKey(HammerAppearance.KEY_SIDE_INSET_DP, HammerAppearance.DEFAULT_SIDE_INSET_DP)
            Snackbar.make(binding.root, R.string.press_settings_restore_done, Snackbar.LENGTH_SHORT).show()
        }
    }

    private fun framesText(frames: Int): String =
        getString(R.string.press_settings_confirm_frames_value, frames, frames * FRAME_INTERVAL_MS)

    private fun persist(key: String, value: Boolean) {
        lifecycleScope.launch { settingsStore.saveKey(key, value) }
    }

    private companion object {
        /** One evdev frame at 125 Hz. */
        const val FRAME_INTERVAL_MS = 8
        const val MILLIS_PER_SECOND = 1_000
    }
}
