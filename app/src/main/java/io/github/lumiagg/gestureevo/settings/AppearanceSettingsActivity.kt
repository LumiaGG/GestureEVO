package io.github.lumiagg.gestureevo.settings

import io.github.lumiagg.gestureevo.sideappindex.SideAppIndexAppearance
import io.github.lumiagg.gestureevo.utils.removeKey
import kotlinx.coroutines.flow.first

import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_EXTERNAL_DROP_BACKGROUND_BLUR
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_EXTERNAL_DROP_SYSTEM_DRAG_BLUR
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_EXTERNAL_DROP_CARD_BACKGROUND_BLUR
import io.github.lumiagg.gestureevo.databinding.BottomSheetAppIconOverrideBinding
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.slider.Slider
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.ActivityAppearanceSettingsBinding
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.settings.ui.DefaultSelectAPPBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.SelectAPPCallBack
import io.github.lumiagg.gestureevo.gesture.ui.GestureFluidAppearance
import io.github.lumiagg.gestureevo.gesture.ui.GestureFluidConfig
import io.github.lumiagg.gestureevo.settings.ui.SettingsSwitchRow
import io.github.lumiagg.gestureevo.settings.ui.showColorPickerDialog
import io.github.lumiagg.gestureevo.utils.DynamicColorUtils
import io.github.lumiagg.gestureevo.utils.ToastHelper
import io.github.lumiagg.gestureevo.utils.app.appDisplayName
import io.github.lumiagg.gestureevo.utils.icon.IconHelper
import io.github.lumiagg.gestureevo.utils.icon.IconPackRepository
import io.github.lumiagg.gestureevo.utils.readKey
import io.github.lumiagg.gestureevo.utils.saveKey
import io.github.lumiagg.gestureevo.utils.settingsStore
import kotlinx.coroutines.launch
import java.io.IOException

class AppearanceSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppearanceSettingsBinding
    private var pendingOverridePackage: APPModel? = null

    companion object {
        const val KEY_APP_LANGUAGE = "key_app_language"
        const val KEY_ICON_PACK = "key_icon_pack"
        const val KEY_ICON_IMAGE_ROUND_PERCENT = "key_global_icon_image_round_percent"
        const val KEY_APP_ICON_OVERRIDES = "key_app_icon_overrides"
        const val KEY_WHEEL_BACKGROUND_COLOR = "key_wheel_background_color"
        const val KEY_WHEEL_BACKGROUND_BLUR = "key_wheel_background_blur"
        const val KEY_SEARCH_BACKGROUND_COLOR = "key_search_background_color"
        const val KEY_SEARCH_BACKGROUND_BLUR = "key_search_background_blur"
        const val KEY_SEARCH_CARD_BACKGROUND_BLUR = "key_search_card_background_blur"
        const val KEY_KEYBOARD_BACKGROUND_BLUR = "key_keyboard_background_blur"
        const val KEY_KEYBOARD_CARD_BACKGROUND_BLUR = "key_keyboard_card_background_blur"
        const val KEY_PIN_POOL_BACKGROUND_BLUR = "key_pin_pool_background_blur"
        const val KEY_PIN_POOL_CARD_BACKGROUND_BLUR = "key_pin_pool_card_background_blur"
        const val KEY_SCREEN_CONTENT_BACKGROUND_BLUR = "key_screen_content_background_blur"
        const val KEY_SCREEN_CONTENT_CARD_BACKGROUND_BLUR = "key_screen_content_card_background_blur"
        const val KEY_DYNAMIC_COLOR_SCHEME = "key_dynamic_color_scheme"
        const val KEY_POINTER_COLOR = "key_pointer_color"
        const val KEY_POINTER_SHAPE = "key_pointer_shape"
        const val KEY_POINTER_SIZE = "key_pointer_size"
        const val KEY_POINTER_CLICK_FEEDBACK = "key_pointer_click_feedback"

        /** Single source of truth for the pointer shape keys and size range. */
        const val POINTER_SHAPE_DOT = "dot"
        const val POINTER_SHAPE_SMALL_DOT = "small_dot"
        const val POINTER_SHAPE_CROSS = "cross"
        const val POINTER_SHAPE_ARROW = "arrow"
        val POINTER_SHAPE_KEYS = listOf(
            POINTER_SHAPE_DOT,
            POINTER_SHAPE_SMALL_DOT,
            POINTER_SHAPE_CROSS,
            POINTER_SHAPE_ARROW
        )
        const val POINTER_SIZE_DEFAULT = 30
        const val POINTER_SIZE_MIN = 16
        const val POINTER_SIZE_MAX = 48
        const val KEY_GESTURE_FLUID_COLOR = "key_gesture_fluid_color"
        const val KEY_GESTURE_FLUID_STYLE = "key_gesture_fluid_style"
        const val KEY_GESTURE_FLUID_SIZE = "key_gesture_fluid_size"
        const val KEY_GESTURE_FLUID_STROKE = "key_gesture_fluid_stroke"
        const val KEY_GESTURE_FLUID_STROKE_COLOR = "key_gesture_fluid_stroke_color"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppearanceSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        savedInstanceState?.getString("pending_icon_override_package")?.let {
            pendingOverridePackage = APPModel("", it)
        }

        setupToolbar()
        lifecycleScope.launch {
            initializeViews()
            setupListeners()
            SettingsSearchNavigator.focusAnchorIfNeeded(binding.root, intent)
        }
    }

    private fun setupToolbar() {
        binding.toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.toolbar.title = getString(R.string.appearance_settings_title)
    }

    private suspend fun initializeViews() {
        setupDynamicColorSchemeDropdown()
        val savedPercent = settingsStore.readKey(KEY_ICON_IMAGE_ROUND_PERCENT, 0f)
        binding.iconImageRoundPercentSlider.value = savedPercent
        binding.iconImageRoundPercentValue.text = getString(R.string.display_percent, (savedPercent * 100).toInt())
        binding.wheelBackgroundBlurSwitch.isChecked =
            settingsStore.readKey(KEY_WHEEL_BACKGROUND_BLUR, false)
        val searchBackgroundBlurEnabled = settingsStore.readKey(KEY_SEARCH_BACKGROUND_BLUR, false)
        binding.searchBackgroundBlurSwitch.isChecked = searchBackgroundBlurEnabled
        binding.searchCardBackgroundBlurSwitch.isChecked =
            settingsStore.readKey(KEY_SEARCH_CARD_BACKGROUND_BLUR, false)
        val keyboardBackgroundBlurEnabled = settingsStore.readKey(KEY_KEYBOARD_BACKGROUND_BLUR, false)
        binding.keyboardBackgroundBlurSwitch.isChecked = keyboardBackgroundBlurEnabled
        binding.keyboardCardBackgroundBlurSwitch.isChecked =
            settingsStore.readKey(KEY_KEYBOARD_CARD_BACKGROUND_BLUR, false)
        binding.sideAppIndexBackgroundBlurSwitch.isChecked =
            settingsStore.readKey(SideAppIndexAppearance.BACKGROUND_BLUR, false)
        binding.sideAppIndexCardBlurSwitch.isChecked =
            settingsStore.readKey(SideAppIndexAppearance.CARD_BLUR, false)
        val pinPoolBackgroundBlurEnabled = settingsStore.readKey(KEY_PIN_POOL_BACKGROUND_BLUR, false)
        binding.pinPoolBackgroundBlurSwitch.isChecked = pinPoolBackgroundBlurEnabled
        binding.pinPoolCardBackgroundBlurSwitch.isChecked =
            settingsStore.readKey(KEY_PIN_POOL_CARD_BACKGROUND_BLUR, false)
        val screenContentBackgroundBlurEnabled =
            settingsStore.readKey(KEY_SCREEN_CONTENT_BACKGROUND_BLUR, false)
        binding.screenContentBackgroundBlurSwitch.isChecked = screenContentBackgroundBlurEnabled
        binding.screenContentCardBackgroundBlurSwitch.isChecked =
            settingsStore.readKey(KEY_SCREEN_CONTENT_CARD_BACKGROUND_BLUR, false)
        val externalDropBackgroundBlurEnabled =
            settingsStore.readKey(KEY_EXTERNAL_DROP_BACKGROUND_BLUR, false)
        binding.externalDropBackgroundBlurSwitch.isChecked = externalDropBackgroundBlurEnabled
        binding.externalDropSystemDragBlurRow.visibility =
            if (externalDropBackgroundBlurEnabled) View.VISIBLE else View.GONE
        binding.externalDropSystemDragBlurSwitch.isChecked =
            settingsStore.readKey(KEY_EXTERNAL_DROP_SYSTEM_DRAG_BLUR, true)
        binding.externalDropCardBackgroundBlurSwitch.isChecked =
            settingsStore.readKey(KEY_EXTERNAL_DROP_CARD_BACKGROUND_BLUR, false)
        setupIconPackDropdown()
        setupLanguageDropdown()
        setupFluidFeedbackViews()
        setupPointerAppearanceViews()
        refreshColorSwatches()
    }

    private suspend fun setupPointerAppearanceViews() {
        val labels = listOf(
            getString(R.string.appearance_settings_pointer_shape_dot),
            getString(R.string.appearance_settings_pointer_shape_small_dot),
            getString(R.string.appearance_settings_pointer_shape_cross),
            getString(R.string.appearance_settings_pointer_shape_arrow),
        )
        val keys = POINTER_SHAPE_KEYS
        val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, labels)
        binding.pointerShapeAutoComplete.apply {
            setAdapter(adapter)
            val savedKey = settingsStore.readKey(KEY_POINTER_SHAPE, POINTER_SHAPE_DOT)
            val index = keys.indexOf(savedKey).takeIf { it >= 0 } ?: 0
            setText(labels[index], false)
            setOnItemClickListener { _, _, position, _ ->
                lifecycleScope.launch {
                    settingsStore.saveKey(KEY_POINTER_SHAPE, keys[position])
                }
            }
        }

        val savedSize = settingsStore.readKey(KEY_POINTER_SIZE, POINTER_SIZE_DEFAULT)
            .coerceIn(POINTER_SIZE_MIN, POINTER_SIZE_MAX)
        binding.pointerSizeSlider.value = savedSize.toFloat()
        binding.pointerSizeValue.text = "${savedSize}dp"
        binding.pointerSizeSlider.addOnChangeListener { _, value, _ ->
            binding.pointerSizeValue.text = "${value.toInt()}dp"
        }
        binding.pointerSizeSlider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}

            override fun onStopTrackingTouch(slider: Slider) {
                lifecycleScope.launch {
                    settingsStore.saveKey(KEY_POINTER_SIZE, slider.value.toInt())
                }
            }
        })

        binding.pointerClickFeedbackSwitch.isChecked =
            settingsStore.readKey(KEY_POINTER_CLICK_FEEDBACK, true)
        binding.pointerClickFeedbackSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_POINTER_CLICK_FEEDBACK, isChecked)
            }
        }
    }

    private suspend fun refreshColorSwatches() {
        binding.wheelColorBtn.setSwatchColor(resolveWheelBackgroundColor())
        binding.searchColorBtn.setSwatchColor(resolveSearchBackgroundColor())
        binding.sideAppIndexColorBtn.setSwatchColor(resolveSideAppIndexColor())
        val pointer = settingsStore.readKey(KEY_POINTER_COLOR, 0)
        binding.pointerColorBtn.setSwatchColor(
            if (pointer == 0) DynamicColorUtils.primaryColor else pointer
        )
        val fluid = settingsStore.readKey(KEY_GESTURE_FLUID_COLOR, 0)
        binding.fluidColorBtn.setSwatchColor(
            if (fluid == 0) DynamicColorUtils.secondaryContainerColor else fluid
        )
        val stroke = settingsStore.readKey(KEY_GESTURE_FLUID_STROKE_COLOR, 0)
        binding.fluidStrokeColorBtn.setSwatchColor(
            when {
                stroke != 0 -> stroke
                fluid != 0 -> fluid
                else -> DynamicColorUtils.secondaryContainerColor
            }
        )
    }

    private fun setupListeners() {
        setupSideAppIndexAppearanceListeners()
        binding.iconImageRoundPercentSlider.addOnChangeListener { _, value, _ ->
            binding.iconImageRoundPercentValue.text = getString(R.string.display_percent, (value * 100).toInt())
        }
        binding.iconImageRoundPercentSlider.addOnSliderTouchListener(object :
            Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}

            override fun onStopTrackingTouch(slider: Slider) {
                lifecycleScope.launch {
                    settingsStore.saveKey(KEY_ICON_IMAGE_ROUND_PERCENT, slider.value)
                    IconHelper.iconImageRoundPercent = slider.value
                }
            }
        })


        binding.wheelColorBtn.setOnClickListener {
            lifecycleScope.launch {
                val initialColor = resolveWheelBackgroundColor()
                showColorPickerDialog(
                    activity = this@AppearanceSettingsActivity,
                    initialColor = initialColor,
                    enableAlpha = true,
                    onColorSelected = { color ->
                        lifecycleScope.launch {
                            settingsStore.saveKey(KEY_WHEEL_BACKGROUND_COLOR, color)
                            refreshColorSwatches()
                        }
                    },
                    onColorPreview = { }
                )
            }
        }
        binding.wheelColorBtn.setOnLongClickListener {
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_WHEEL_BACKGROUND_COLOR, 0)
                refreshColorSwatches()
            }
            true
        }

        binding.searchColorBtn.setOnClickListener {
            lifecycleScope.launch {
                val initialColor = resolveSearchBackgroundColor()
                showColorPickerDialog(
                    activity = this@AppearanceSettingsActivity,
                    initialColor = initialColor,
                    enableAlpha = true,
                    onColorSelected = { color ->
                        lifecycleScope.launch {
                            settingsStore.saveKey(KEY_SEARCH_BACKGROUND_COLOR, color)
                            refreshColorSwatches()
                        }
                    },
                    onColorPreview = { }
                )
            }
        }
        binding.searchColorBtn.setOnLongClickListener {
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_SEARCH_BACKGROUND_COLOR, 0)
                refreshColorSwatches()
            }
            true
        }

        binding.wheelBackgroundBlurSwitch.setOnCheckedChangeListener { _, isCheck ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_WHEEL_BACKGROUND_BLUR, isCheck)
            }
        }

        binding.searchBackgroundBlurSwitch.setOnCheckedChangeListener { _, isCheck ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_SEARCH_BACKGROUND_BLUR, isCheck)
            }
        }

        binding.searchCardBackgroundBlurSwitch.setOnCheckedChangeListener { _, isCheck ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_SEARCH_CARD_BACKGROUND_BLUR, isCheck)
            }
        }

        binding.keyboardBackgroundBlurSwitch.setOnCheckedChangeListener { _, isCheck ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_KEYBOARD_BACKGROUND_BLUR, isCheck)
            }
        }

        binding.keyboardCardBackgroundBlurSwitch.setOnCheckedChangeListener { _, isCheck ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_KEYBOARD_CARD_BACKGROUND_BLUR, isCheck)
            }
        }

        binding.pinPoolBackgroundBlurSwitch.setOnCheckedChangeListener { _, isCheck ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_PIN_POOL_BACKGROUND_BLUR, isCheck)
            }
        }

        binding.pinPoolCardBackgroundBlurSwitch.setOnCheckedChangeListener { _, isCheck ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_PIN_POOL_CARD_BACKGROUND_BLUR, isCheck)
            }
        }

        binding.screenContentBackgroundBlurSwitch.setOnCheckedChangeListener { _, isCheck ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_SCREEN_CONTENT_BACKGROUND_BLUR, isCheck)
            }
        }

        binding.screenContentCardBackgroundBlurSwitch.setOnCheckedChangeListener { _, isCheck ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_SCREEN_CONTENT_CARD_BACKGROUND_BLUR, isCheck)
            }
        }

        binding.externalDropBackgroundBlurSwitch.setOnCheckedChangeListener { _, isCheck ->
            binding.externalDropSystemDragBlurRow.visibility =
                if (isCheck) View.VISIBLE else View.GONE
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_EXTERNAL_DROP_BACKGROUND_BLUR, isCheck)
            }
        }

        binding.externalDropSystemDragBlurSwitch.setOnCheckedChangeListener { _, isCheck ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_EXTERNAL_DROP_SYSTEM_DRAG_BLUR, isCheck)
            }
        }

        binding.externalDropCardBackgroundBlurSwitch.setOnCheckedChangeListener { _, isCheck ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_EXTERNAL_DROP_CARD_BACKGROUND_BLUR, isCheck)
            }
        }

        binding.appIconOverrideButton.setOnClickListener {
            showAppIconOverrideFlow()
        }

        binding.pointerColorBtn.setOnClickListener {
            lifecycleScope.launch {
                val savedColor = settingsStore.readKey(KEY_POINTER_COLOR, 0)
                val initialColor =
                    if (savedColor == 0) DynamicColorUtils.primaryColor else savedColor
                showColorPickerDialog(
                    activity = this@AppearanceSettingsActivity,
                    initialColor = initialColor,
                    enableAlpha = true,
                    onColorSelected = { color ->
                        lifecycleScope.launch {
                            settingsStore.saveKey(KEY_POINTER_COLOR, color)
                            refreshColorSwatches()
                        }
                    },
                    onColorPreview = { /* Real-time preview (optional) */ }
                )
            }
        }

        binding.pointerColorBtn.setOnLongClickListener {
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_POINTER_COLOR, 0)
                refreshColorSwatches()
            }
            true
        }

        binding.fluidColorBtn.setOnClickListener {
            lifecycleScope.launch {
                val savedColor = settingsStore.readKey(KEY_GESTURE_FLUID_COLOR, 0)
                val initialColor =
                    if (savedColor == 0) DynamicColorUtils.secondaryContainerColor else savedColor
                showColorPickerDialog(
                    activity = this@AppearanceSettingsActivity,
                    initialColor = initialColor,
                    enableAlpha = true,
                    onColorSelected = { color ->
                        lifecycleScope.launch {
                            settingsStore.saveKey(KEY_GESTURE_FLUID_COLOR, color)
                            GestureFluidAppearance.refresh(applicationContext)
                            refreshColorSwatches()
                        }
                    },
                    onColorPreview = { }
                )
            }
        }
        binding.fluidColorBtn.setOnLongClickListener {
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_GESTURE_FLUID_COLOR, 0)
                GestureFluidAppearance.refresh(applicationContext)
                refreshColorSwatches()
            }
            true
        }

        binding.fluidSizeSlider.addOnChangeListener { _, value, _ ->
            binding.fluidSizeValue.text = getString(R.string.display_percent, (value * 100).toInt())
        }
        binding.fluidSizeSlider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}

            override fun onStopTrackingTouch(slider: Slider) {
                lifecycleScope.launch {
                    settingsStore.saveKey(KEY_GESTURE_FLUID_SIZE, slider.value)
                    GestureFluidAppearance.refresh(applicationContext)
                }
            }
        })

        binding.fluidStrokeSlider.addOnChangeListener { _, value, _ ->
            binding.fluidStrokeValue.text = formatFluidStroke(value)
        }
        binding.fluidStrokeSlider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}

            override fun onStopTrackingTouch(slider: Slider) {
                lifecycleScope.launch {
                    settingsStore.saveKey(KEY_GESTURE_FLUID_STROKE, slider.value)
                    GestureFluidAppearance.refresh(applicationContext)
                }
            }
        })

        binding.fluidStrokeColorBtn.setOnClickListener {
            lifecycleScope.launch {
                val savedColor = settingsStore.readKey(KEY_GESTURE_FLUID_STROKE_COLOR, 0)
                val fluidColor = settingsStore.readKey(KEY_GESTURE_FLUID_COLOR, 0)
                val initialColor = when {
                    savedColor != 0 -> savedColor
                    fluidColor != 0 -> fluidColor
                    else -> DynamicColorUtils.secondaryContainerColor
                }
                showColorPickerDialog(
                    activity = this@AppearanceSettingsActivity,
                    initialColor = initialColor,
                    enableAlpha = true,
                    onColorSelected = { color ->
                        lifecycleScope.launch {
                            settingsStore.saveKey(KEY_GESTURE_FLUID_STROKE_COLOR, color)
                            GestureFluidAppearance.refresh(applicationContext)
                            refreshColorSwatches()
                        }
                    },
                    onColorPreview = { }
                )
            }
        }
        binding.fluidStrokeColorBtn.setOnLongClickListener {
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_GESTURE_FLUID_STROKE_COLOR, 0)
                GestureFluidAppearance.refresh(applicationContext)
                refreshColorSwatches()
            }
            true
        }
    }

    private fun setupSideAppIndexAppearanceListeners() {
        binding.sideAppIndexBackgroundBlurSwitch.setOnCheckedChangeListener { _, enabled ->
            lifecycleScope.launch { settingsStore.saveKey(SideAppIndexAppearance.BACKGROUND_BLUR, enabled) }
        }
        binding.sideAppIndexCardBlurSwitch.setOnCheckedChangeListener { _, enabled ->
            lifecycleScope.launch { settingsStore.saveKey(SideAppIndexAppearance.CARD_BLUR, enabled) }
        }
        binding.sideAppIndexColorBtn.setOnClickListener {
            lifecycleScope.launch {
                showColorPickerDialog(
                    activity = this@AppearanceSettingsActivity,
                    initialColor = resolveSideAppIndexColor(),
                    enableAlpha = true,
                    onColorSelected = ::saveSideAppIndexColor,
                    onColorPreview = {},
                )
            }
        }
        binding.sideAppIndexColorBtn.setOnLongClickListener {
            lifecycleScope.launch {
                settingsStore.removeKey<Int>(SideAppIndexAppearance.BACKGROUND_COLOR)
                binding.sideAppIndexColorBtn.setSwatchColor(DynamicColorUtils.surfaceContainerHighestColor)
            }
            true
        }
    }

    private fun saveSideAppIndexColor(color: Int) {
        lifecycleScope.launch {
            settingsStore.saveKey(SideAppIndexAppearance.BACKGROUND_COLOR, color)
            binding.sideAppIndexColorBtn.setSwatchColor(color)
        }
    }

    private suspend fun resolveSideAppIndexColor(): Int =
        SideAppIndexAppearance.from(settingsStore.data.first())
            .resolveBackgroundColor(DynamicColorUtils.surfaceContainerHighestColor)

    private suspend fun resolveWheelBackgroundColor(): Int {
        val savedColor = settingsStore.readKey(KEY_WHEEL_BACKGROUND_COLOR, 0)
        if (savedColor != 0) return savedColor
        DynamicColorUtils.refreshSurfaceColors(applicationContext)
        return DynamicColorUtils.surfaceContainerHighestColor
    }

    private suspend fun resolveSearchBackgroundColor(): Int {
        val savedColor = settingsStore.readKey(KEY_SEARCH_BACKGROUND_COLOR, 0)
        if (savedColor != 0) return savedColor
        DynamicColorUtils.refreshSurfaceColors(applicationContext)
        return DynamicColorUtils.surfaceContainerHighestColor
    }

    private suspend fun setupIconPackDropdown() {
        val itemsPkg = IconPackRepository(applicationContext).availablePackageNames().toMutableList()
        val itemsName = ArrayList(itemsPkg.map { appDisplayName(applicationContext, it) })
        itemsPkg.add("")
        itemsName.add(getString(R.string.appearance_settings_icon_pack_none))
        val adapter =
            ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, itemsName)
        binding.iconPackAutoComplete.apply {
            setAdapter(adapter)
            val oldPack = settingsStore.readKey(KEY_ICON_PACK, "")
            if (oldPack.isNotEmpty()) {
                setText(appDisplayName(applicationContext, oldPack), false)
            }

            setOnItemClickListener { _, _, position, _ ->
                lifecycleScope.launch {
                    settingsStore.saveKey(KEY_ICON_PACK, itemsPkg[position])
                    IconHelper.initIconConfig(applicationContext, itemsPkg[position])
                }
            }
        }
    }

    private suspend fun setupFluidFeedbackViews() {
        val size = settingsStore.readKey(KEY_GESTURE_FLUID_SIZE, 1f)
            .coerceIn(GestureFluidAppearance.SIZE_MIN, GestureFluidAppearance.SIZE_MAX)
        binding.fluidSizeSlider.value = size
        binding.fluidSizeValue.text = getString(R.string.display_percent, (size * 100).toInt())

        val stroke = settingsStore.readKey(KEY_GESTURE_FLUID_STROKE, 0f)
            .coerceIn(GestureFluidAppearance.STROKE_MIN, GestureFluidAppearance.STROKE_MAX)
        binding.fluidStrokeSlider.value = stroke
        binding.fluidStrokeValue.text = formatFluidStroke(stroke)

        val labels = listOf(
            getString(R.string.appearance_settings_fluid_style_soft),
            getString(R.string.appearance_settings_fluid_style_sharp),
            getString(R.string.appearance_settings_fluid_style_wide),
        )
        val keys = listOf(
            GestureFluidConfig.Style.CLASSIC.key,
            GestureFluidConfig.Style.CAPSULE.key,
            GestureFluidConfig.Style.ARC.key,
        )
        val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, labels)
        binding.fluidStyleAutoComplete.apply {
            setAdapter(adapter)
            val savedKey = GestureFluidConfig.Style.fromKey(
                settingsStore.readKey(
                    KEY_GESTURE_FLUID_STYLE,
                    GestureFluidConfig.Style.CLASSIC.key
                )
            ).key
            val index = keys.indexOf(savedKey).takeIf { it >= 0 } ?: 0
            setText(labels[index], false)
            setOnItemClickListener { _, _, position, _ ->
                lifecycleScope.launch {
                    settingsStore.saveKey(KEY_GESTURE_FLUID_STYLE, keys[position])
                    GestureFluidAppearance.refresh(applicationContext)
                }
            }
        }
        GestureFluidAppearance.refresh(applicationContext)
    }

    private fun formatFluidStroke(value: Float): String {
        return if (value <= 0f) {
            getString(R.string.appearance_settings_fluid_stroke_off)
        } else {
            getString(R.string.appearance_settings_fluid_stroke_value, value)
        }
    }

    private suspend fun setupLanguageDropdown() {
        val labels = listOf(
            getString(R.string.appearance_settings_language_follow_system),
            getString(R.string.appearance_settings_language_chinese),
            getString(R.string.appearance_settings_language_english)
        )
        val tags = listOf("", "zh-CN", "en")
        val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, labels)
        binding.languageAutoComplete.apply {
            setAdapter(adapter)
            val savedTag = settingsStore.readKey(KEY_APP_LANGUAGE, "")
            val index = tags.indexOf(savedTag).takeIf { it >= 0 } ?: 0
            setText(labels[index], false)
            setOnItemClickListener { _, _, position, _ ->
                val tag = tags[position]
                lifecycleScope.launch {
                    settingsStore.saveKey(KEY_APP_LANGUAGE, tag)
                    val locales = if (tag.isEmpty()) {
                        LocaleListCompat.getEmptyLocaleList()
                    } else {
                        LocaleListCompat.forLanguageTags(tag)
                    }
                    AppCompatDelegate.setApplicationLocales(locales)
                }
            }
        }
    }

    private suspend fun setupDynamicColorSchemeDropdown() {
        val labels = mutableListOf(
            getString(R.string.appearance_settings_color_scheme_system),
            getString(R.string.appearance_settings_color_scheme_forest),
            getString(R.string.appearance_settings_color_scheme_coral),
            getString(R.string.appearance_settings_color_scheme_ocean),
            getString(R.string.appearance_settings_color_scheme_sunset),
            getString(R.string.appearance_settings_color_scheme_midnight),
            getString(R.string.appearance_settings_color_scheme_pink)
        )
        val keys = mutableListOf("system", "forest", "coral", "ocean", "sunset", "midnight", "pink")
        val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, labels)
        binding.dynamicColorSchemeAutoComplete.apply {
            setAdapter(adapter)
            val savedKey = settingsStore.readKey(KEY_DYNAMIC_COLOR_SCHEME, keys.first())
            val index = keys.indexOf(savedKey).takeIf { it >= 0 } ?: 0
            setText(labels[index], false)
            setOnItemClickListener { _, _, position, _ ->
                lifecycleScope.launch {
                    val key = keys.getOrElse(position) { keys.first() }
                    settingsStore.saveKey(KEY_DYNAMIC_COLOR_SCHEME, key)
                    DynamicColorUtils.updateDynamicColorScheme(applicationContext, key)
                }
            }
        }
    }

    private fun showAppIconOverrideFlow() {
        DefaultSelectAPPBottomSheet(this, lifecycleScope, object : SelectAPPCallBack {
            override fun selectCompleted(model: APPModel) {
                pendingOverridePackage = model
                showAppIconOverrideOptions(model)
            }
        }).show()
    }

    private fun showAppIconOverrideOptions(model: APPModel) {
        val bottomSheet =
            BottomSheetDialog(this, R.style.ThemeOverlay_BottomSheetDialog_Scrollable)
        val bottomSheetView = BottomSheetAppIconOverrideBinding.inflate(layoutInflater).root

        bottomSheetView.findViewById<TextView>(R.id.target_app_name).text = model.name
        bottomSheetView.findViewById<TextView>(R.id.target_app_pkg).text = model.pkgName

        bottomSheetView.findViewById<View>(R.id.select_gallery)
            .setOnClickListener {
                bottomSheet.dismiss()
                selectOverrideImageLauncher.launch(IconEditorRequest())
            }

        bottomSheetView.findViewById<View>(R.id.select_app_icon)
            .setOnClickListener {
                bottomSheet.dismiss()
                DefaultSelectAPPBottomSheet(this, lifecycleScope, object : SelectAPPCallBack {
                    override fun selectCompleted(source: APPModel) {
                        pendingOverridePackage = model
                        selectOverrideImageLauncher.launch(IconEditorRequest(appPackage = source.pkgName))
                    }
                }).show()
            }

        bottomSheetView.findViewById<View>(R.id.clear_override)
            .setOnClickListener {
                bottomSheet.dismiss()
                lifecycleScope.launch {
                    IconHelper.setAppIconOverride(applicationContext, model.pkgName, null)
                    ToastHelper.showInUIThread(
                        applicationContext,
                        R.string.appearance_settings_icon_override_cleared
                    )
                }
            }

        bottomSheet.setContentView(bottomSheetView)
        bottomSheet.show()
    }

    private val selectOverrideImageLauncher = registerForActivityResult(IconEditorContract()) { path ->
        val target = pendingOverridePackage
        pendingOverridePackage = null
        if (path != null && target != null) lifecycleScope.launch {
            try {
                IconHelper.setAppIconOverride(applicationContext, target.pkgName, path)
                ToastHelper.showInUIThread(applicationContext, R.string.appearance_settings_icon_override_saved)
            } catch (_: IOException) {
                ToastHelper.showInUIThread(applicationContext, R.string.appearance_settings_icon_override_failed)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pending_icon_override_package", pendingOverridePackage?.pkgName)
        super.onSaveInstanceState(outState)
    }
}
