package io.github.lumiagg.gestureevo.settings

import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_GLOBAL_PRESS_EARLY_TEXT
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_GLOBAL_PRESS_ENABLED
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_GLOBAL_PRESS_TIMEOUT
import io.github.lumiagg.gestureevo.drop.DropPreferences.DEFAULT_GLOBAL_PRESS_TIMEOUT_MS
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_GLOBAL_PRESS_ALLOWED
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_EXTERNAL_DROP_ENABLED
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_EXTERNAL_DROP_CONVERSION
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_EXTERNAL_DROP_POSITION
import io.github.lumiagg.gestureevo.drop.DropPreferences.EXTERNAL_DROP_POSITION_BOTTOM
import io.github.lumiagg.gestureevo.drop.DropPreferences.EXTERNAL_DROP_POSITION_LEFT
import io.github.lumiagg.gestureevo.drop.DropPreferences.EXTERNAL_DROP_POSITION_RIGHT
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_EXTERNAL_DROP_SHOW_ENGINES
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_EXTERNAL_DROP_SIDEBAR_MAX_COLUMNS
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_EXTERNAL_DROP_SIDEBAR_MAX_HEIGHT_PERCENT
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_EXTERNAL_DROP_SIDEBAR_FILL_PRIORITY
import io.github.lumiagg.gestureevo.drop.DropPreferences.EXTERNAL_DROP_FILL_HEIGHT
import io.github.lumiagg.gestureevo.drop.DropPreferences.EXTERNAL_DROP_FILL_COLUMNS
import android.content.Intent
import io.github.lumiagg.gestureevo.utils.app.AShizuku
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.lumiagg.gestureevo.settings.ui.bindLinkRadarSwitch
import io.github.lumiagg.gestureevo.drop.PressInputStatus
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.ActivityInspireSettingsBinding
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.db.getAPPDao
import io.github.lumiagg.gestureevo.gesture.EventBusManager.produceKeyboardEvent
import io.github.lumiagg.gestureevo.gesture.KeyboardEvent
import io.github.lumiagg.gestureevo.quick.ui.KeyboardType
import io.github.lumiagg.gestureevo.settings.ui.BlackListSelectAPPBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.DefaultSelectAPPBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.IntegerSliderBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.PointerTouchAreaOffsetBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.SelectAPPCallBack
import io.github.lumiagg.gestureevo.settings.ui.showEditTextBottomSheet
import io.github.lumiagg.gestureevo.sideappindex.KEY_SIDE_APP_INDEX_REVERSE_LETTERS
import io.github.lumiagg.gestureevo.utils.ToastHelper
import io.github.lumiagg.gestureevo.utils.app.appDisplayName
import io.github.lumiagg.gestureevo.utils.readKey
import io.github.lumiagg.gestureevo.utils.saveKey
import io.github.lumiagg.gestureevo.utils.settingsStore
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

class InspireSettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityInspireSettingsBinding
    private var externalDropPosition = EXTERNAL_DROP_POSITION_BOTTOM

    private val notSelection: String
        get() = getString(R.string.inspire_settings_current_not_selected)
    private val clearSelection: String
        get() = getString(R.string.inspire_settings_clear_selection)
    private val evoImageEditorLabel: String
        get() = getString(R.string.inspire_settings_use_evo_image_editor)
    private val evoSearchLabel: String
        get() = getString(R.string.inspire_settings_use_evo_search)

    companion object {
        // Preference keys
        const val KEY_OCR_PRIORITY = "inspire_ocr_priority"
        const val KEY_INSPIRE_DOUBLE_CHECK = "key_inspire_double_check"
        const val KEY_INSPIRE_HIGHLIGHT_SELECTION_TEXT = "key_inspire_highlight_selection_text"
        const val KEY_SCREEN_CONTENT_LINK_RADAR = "key_screen_content_link_radar"
        const val KEY_INSPIRE_SELECTION_VIBRATE = "key_inspire_selection_vibrate"
        const val KEY_INSPIRE_EDGE_BACK = "key_inspire_edge_back"
        const val KEY_INSPIRE_DELAY_REMOVE_IMAGE = "key_inspire_delay_remove_image"
        const val KEY_INSPIRE_SHOW_ENGINE = "key_inspire_show_engine"
        const val KEY_DEFAULT_IMAGE_TEXT_OVERLAY = "key_default_image_text_overlay"
        const val KEY_INSPIRE_STRONG_COPY = "key_inspire_strong_copy"
        const val KEY_KEYBOARD_TYPE = "keyboard_type"
        const val KEY_TRANSLATION_APP = "key_translation_app"

        const val KEY_IMAGE_APP = "key_image_app"
        const val KEY_DEFAULT_SHARE_IMAGE_APP = "key_default_share_image_app"
        const val KEY_SEARCH_APP = "key_search_app"
        const val KEY_SEARCH_LINK = "key_search_link"
        const val KEY_SHOW_NOTIFICATION_ICON = "key_show_notification_icon"
        const val KEY_NOTIFICATION_IMAGE_DISPLAY_SECONDS =
            "key_notification_image_display_seconds"
        const val KEY_SHOW_POINTER_TRAIL = "key_show_pointer_trail"

        const val KEY_ALWAYS_SHOW_POINTER_TOUCH_AREA = "key_always_show_pointer_touch_area"
        const val KEY_POINTER_TOUCH_AREA_OFFSET_DP = "key_pointer_touch_area_offset_dp"
        const val KEY_ENABLE_POINTER_DRAG_MODE = "key_enable_pointer_drag_mode"
        const val KEY_POINTER_DRAG_DOUBLE_CHECK = "key_pointer_drag_double_check"
        const val KEY_POINTER_HOVER_MENU = "key_pointer_hover_menu"
        const val KEY_POINTER_TOP_EDGE_PANELS = "key_pointer_top_edge_panels"
        const val KEY_PIN_POOL_DISPLAY_MODE = "key_pin_pool_display_mode"
        const val KEY_PIN_POOL_LOCAL_RULE_EXTRACTION = "key_pin_pool_local_rule_extraction"
        const val DEFAULT_PIN_POOL_LOCAL_RULE_EXTRACTION = false
        const val KEY_PIN_POOL_SAVE_SCREEN_CONTENT_IMAGES =
            "key_pin_pool_save_screen_content_images"
        const val KEY_PIN_POOL_AUTO_COPY_IMAGE_TO_CLIPBOARD =
            "key_pin_pool_auto_copy_image_to_clipboard"
        const val DEFAULT_PIN_POOL_AUTO_COPY_IMAGE_TO_CLIPBOARD = false
        const val KEY_PIN_POOL_AUTO_DELETE_DAYS = "key_pin_pool_auto_delete_days"
        const val PIN_POOL_AUTO_DELETE_DAYS_MAX = 30
        const val PIN_POOL_DISPLAY_MODE_FULLSCREEN = "fullscreen"
        const val PIN_POOL_DISPLAY_MODE_LEFT_SIDEBAR = "left_sidebar"
        const val PIN_POOL_DISPLAY_MODE_RIGHT_SIDEBAR = "right_sidebar"
        const val PIN_POOL_DISPLAY_MODE_FOLLOW_TRIGGER = "follow_trigger"
        const val PIN_POOL_DISPLAY_MODE_LEGACY_SIDEBAR = "sidebar"
        const val KEY_DEFAULT_SHARE_BEHAVIOR = "key_default_share_behavior"
        const val DEFAULT_NOTIFICATION_IMAGE_DISPLAY_SECONDS = 6
//        const val KEY_POINTER_ICON_PATH = "key_pointer_icon_PATH"
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityInspireSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupToolbar()
        bindLinkRadarSwitch(binding.pointerLinkRadarSwitch)

        lifecycleScope.launch {
            initializeViews()
            setupListeners()
            SettingsSearchNavigator.focusAnchorIfNeeded(binding.root, intent)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { PressInputStatus.message.collect { binding.globalPressStatusText.setText(it) } }
                launch {
                    getAPPDao().observeAppCountWithFlags(
                        APPModel.FLAG_LAUNCHER or APPModel.FLAG_SIDE_APP_INDEX_DISABLED,
                    ).collect { count ->
                        binding.sideAppIndexBlacklistCount.text =
                            resources.getQuantityString(R.plurals.side_app_index_blacklist_count, count, count)
                    }
                }
                getAPPDao().observeSelectedPackages(APPModel.FLAG_ACCESSIBILITY_DISABLED).collect { packages ->
                    binding.accessibilityBlacklistCount.text = resources.getQuantityString(
                        R.plurals.accessibility_blacklist_count,
                        packages.size,
                        packages.size,
                    )
                }
            }
        }
    }

    private fun setupToolbar() {
        // Setup back button
        binding.toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        binding.toolbar.setNavigationOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
    }

    private suspend fun initializeViews() {
        binding.sideAppIndexReverseLettersSwitch.isChecked =
            settingsStore.readKey(KEY_SIDE_APP_INDEX_REVERSE_LETTERS, false)
        io.github.lumiagg.gestureevo.drop.DropPreferences.ensureGlobalPressWhitelist(this)
        // Initialize OCR-priority switch state
        val ocrPriority = settingsStore.readKey(KEY_OCR_PRIORITY, true)
        binding.ocrPrioritySwitch.isChecked = ocrPriority

        // Double confirmation
        binding.doubleCheckSwitch.isChecked = settingsStore.readKey(KEY_INSPIRE_DOUBLE_CHECK, false)
        binding.highlightSelectionTextSwitch.isChecked =
            settingsStore.readKey(KEY_INSPIRE_HIGHLIGHT_SELECTION_TEXT, true)
        updateHighlightSelectionTextVisibility(binding.doubleCheckSwitch.isChecked)

        // Vibrate on selection enter
        binding.selectionVibrateSwitch.isChecked =
            settingsStore.readKey(KEY_INSPIRE_SELECTION_VIBRATE, true)
        binding.edgeBackSwitch.isChecked = settingsStore.readKey(KEY_INSPIRE_EDGE_BACK, true)

        // Delayed deletion
        binding.delayRemoveImageSwitch.isChecked =
            settingsStore.readKey(KEY_INSPIRE_DELAY_REMOVE_IMAGE, false)

        // Display search engines
        binding.showEngineSwitch.isChecked = settingsStore.readKey(KEY_INSPIRE_SHOW_ENGINE, false)
        binding.defaultImageTextOverlaySwitch.isChecked =
            settingsStore.readKey(KEY_DEFAULT_IMAGE_TEXT_OVERLAY, false)
        binding.strongCopySwitch.isChecked = settingsStore.readKey(KEY_INSPIRE_STRONG_COPY, false)
        // Default share behavior
        val defaultShareBehavior = settingsStore.readKey(KEY_DEFAULT_SHARE_BEHAVIOR, "tokenization")
        updateDefaultShareBehaviorText(defaultShareBehavior)
        binding.globalPressEarlyTextSwitch.isChecked = settingsStore.readKey(KEY_GLOBAL_PRESS_EARLY_TEXT, false)
        binding.globalPressImmediateSwitch.isChecked = settingsStore.readKey(io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_GLOBAL_PRESS_IMMEDIATE, false)
        binding.globalPressSwitch.isChecked = settingsStore.readKey(KEY_GLOBAL_PRESS_ENABLED, false)
        updateGlobalPressSettingsEnabled()
        binding.selectedGlobalPressTimeoutText.text = getString(
            R.string.global_press_milliseconds, settingsStore.readKey(KEY_GLOBAL_PRESS_TIMEOUT, DEFAULT_GLOBAL_PRESS_TIMEOUT_MS)
        )
        updateGlobalPressAllowedText(settingsStore.readKey(KEY_GLOBAL_PRESS_ALLOWED, "").split('|'))
        binding.externalDropSwitch.isChecked = settingsStore.readKey(KEY_EXTERNAL_DROP_ENABLED, true)
        binding.externalDropConversionSwitch.isChecked = settingsStore.readKey(KEY_EXTERNAL_DROP_CONVERSION, false)
        binding.externalDropEnginesSwitch.isChecked = settingsStore.readKey(KEY_EXTERNAL_DROP_SHOW_ENGINES, true)
        updateExternalDropPositionText(
            settingsStore.readKey(KEY_EXTERNAL_DROP_POSITION, EXTERNAL_DROP_POSITION_BOTTOM)
        )
        updateExternalDropSidebarMaxColumnsText(
            settingsStore.readKey(KEY_EXTERNAL_DROP_SIDEBAR_MAX_COLUMNS, 2)
        )
        updateExternalDropSidebarMaxHeightText(
            settingsStore.readKey(KEY_EXTERNAL_DROP_SIDEBAR_MAX_HEIGHT_PERCENT, 50)
        )
        updateExternalDropSidebarFillPriorityText(
            settingsStore.readKey(KEY_EXTERNAL_DROP_SIDEBAR_FILL_PRIORITY, EXTERNAL_DROP_FILL_HEIGHT)
        )

        // Notification icon
        binding.notificationIconSwitch.isChecked =
            settingsStore.readKey(KEY_SHOW_NOTIFICATION_ICON, false)
        updateNotificationDisplayTimeText(
            settingsStore.readKey(
                KEY_NOTIFICATION_IMAGE_DISPLAY_SECONDS,
                DEFAULT_NOTIFICATION_IMAGE_DISPLAY_SECONDS
            )
        )

        binding.screenContentLinkRadarSwitch.isChecked = settingsStore.readKey(KEY_SCREEN_CONTENT_LINK_RADAR, false)

        // Pointer trail
        binding.pointerTrailSwitch.isChecked =
            settingsStore.readKey(KEY_SHOW_POINTER_TRAIL, false)

        binding.pointerTouchAreaSwitch.isChecked =
            settingsStore.readKey(KEY_ALWAYS_SHOW_POINTER_TOUCH_AREA, false)
        updatePointerTouchAreaOffsetText(settingsStore.readKey(KEY_POINTER_TOUCH_AREA_OFFSET_DP, 0))

        binding.pointerDragModeSwitch.isChecked =
            settingsStore.readKey(KEY_ENABLE_POINTER_DRAG_MODE, false)
        binding.pointerDragDoubleCheckSwitch.isChecked =
            settingsStore.readKey(KEY_POINTER_DRAG_DOUBLE_CHECK, false)
        updatePointerDragDoubleCheckVisibility(binding.pointerDragModeSwitch.isChecked)
        binding.pointerHoverMenuSwitch.isChecked = settingsStore.readKey(KEY_POINTER_HOVER_MENU, false)
        binding.pointerTopEdgePanelsSwitch.isChecked = settingsStore.readKey(KEY_POINTER_TOP_EDGE_PANELS, false)
        updatePointerHoverMenuSetting(binding.pointerHoverMenuSwitch.isChecked)

        val pinPoolDisplayMode =
            settingsStore.readKey(KEY_PIN_POOL_DISPLAY_MODE, PIN_POOL_DISPLAY_MODE_RIGHT_SIDEBAR)
        updatePinPoolModeText(pinPoolDisplayMode)
        binding.pinPoolLocalRuleExtractionSwitch.isChecked = settingsStore.readKey(
            KEY_PIN_POOL_LOCAL_RULE_EXTRACTION,
            DEFAULT_PIN_POOL_LOCAL_RULE_EXTRACTION
        )
        val autoSaveEnabled = settingsStore.readKey(
            KEY_PIN_POOL_SAVE_SCREEN_CONTENT_IMAGES,
            true
        )
        binding.pinPoolSaveScreenContentSwitch.isChecked = autoSaveEnabled
        binding.pinPoolAutoCopyClipboardSwitch.isChecked = settingsStore.readKey(
            KEY_PIN_POOL_AUTO_COPY_IMAGE_TO_CLIPBOARD,
            DEFAULT_PIN_POOL_AUTO_COPY_IMAGE_TO_CLIPBOARD
        )
        updatePinPoolAutoDeleteVisibility(autoSaveEnabled)
        updatePinPoolAutoDeleteText(
            settingsStore.readKey(KEY_PIN_POOL_AUTO_DELETE_DAYS, 0)
        )

        // Initialize keyboard type selection state
        val keyboardType = settingsStore.readKey(KEY_KEYBOARD_TYPE, KeyboardType.DOUBLE_KEY.name)
        updateKeyboardTypeText(KeyboardType.valueOfSafe(keyboardType))

        // Translation app
        val translationApp = settingsStore.readKey(KEY_TRANSLATION_APP, "")
        updateSelectionRow(
            textView = binding.selectedTranslationAppText,
            clearButton = binding.clearTranslationAppButton,
            value = if (translationApp.isEmpty()) notSelection
            else appDisplayName(applicationContext, translationApp) ?: notSelection
        )

        // Image app
        val imageApp = settingsStore.readKey(KEY_IMAGE_APP, "")
        updateImageSelectionText(
            value = if (imageApp.isEmpty()) evoImageEditorLabel
            else appDisplayName(applicationContext, imageApp) ?: evoImageEditorLabel
        )

        // Default image sharing app
        val defaultShareImageApp = settingsStore.readKey(KEY_DEFAULT_SHARE_IMAGE_APP, "")
        updateSelectionRow(
            textView = binding.selectedDefaultShareImageAppText,
            clearButton = binding.clearDefaultShareImageAppButton,
            value = if (defaultShareImageApp.isEmpty()) notSelection
            else appDisplayName(applicationContext, defaultShareImageApp) ?: notSelection
        )

        // Search app
        val searchLink = settingsStore.readKey(KEY_SEARCH_LINK, "")
        if (searchLink.isEmpty()) {
            val searchApp = settingsStore.readKey(KEY_SEARCH_APP, "")
            updateSearchSelectionText(
                value =
                if (searchApp.isEmpty()) evoSearchLabel
                else appDisplayName(applicationContext, searchApp) ?: evoSearchLabel
            )
        } else {
            updateSearchSelectionText(searchLink)
        }
    }

    private fun setupListeners() {
        binding.sideAppIndexBlacklistRow.setOnClickListener {
            BlackListSelectAPPBottomSheet(
                this,
                lifecycleScope,
                object : SelectAPPCallBack {},
                blackListFlag = APPModel.FLAG_SIDE_APP_INDEX_DISABLED,
            ).show()
        }
        binding.sideAppIndexReverseLettersSwitch.setOnCheckedChangeListener { _, enabled ->
            lifecycleScope.launch { settingsStore.saveKey(KEY_SIDE_APP_INDEX_REVERSE_LETTERS, enabled) }
        }
        // OCR-priority switch listener
        binding.ocrPrioritySwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_OCR_PRIORITY, isChecked)
                updateOcrPriorityState(isChecked)
            }
        }

        // Double confirmation
        binding.doubleCheckSwitch.setOnCheckedChangeListener { _, isChecked ->
            updateHighlightSelectionTextVisibility(isChecked)
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_INSPIRE_DOUBLE_CHECK, isChecked)
            }
        }

        binding.highlightSelectionTextSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch { settingsStore.saveKey(KEY_INSPIRE_HIGHLIGHT_SELECTION_TEXT, isChecked) }
        }

        // Vibrate on selection enter
        binding.selectionVibrateSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_INSPIRE_SELECTION_VIBRATE, isChecked)
            }
        }

        binding.edgeBackSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_INSPIRE_EDGE_BACK, isChecked)
            }
        }

        // Delayed deletion
        binding.delayRemoveImageSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_INSPIRE_DELAY_REMOVE_IMAGE, isChecked)
            }
        }

        // Display search engines
        binding.showEngineSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_INSPIRE_SHOW_ENGINE, isChecked)
            }
        }

        binding.defaultImageTextOverlaySwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_DEFAULT_IMAGE_TEXT_OVERLAY, isChecked)
            }
        }

        binding.strongCopySwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_INSPIRE_STRONG_COPY, isChecked)
            }
        }

        binding.defaultShareBehaviorRow.setOnClickListener {
            showDefaultShareBehaviorDialog()
        }

        binding.globalPressSwitch.setOnCheckedChangeListener { _, enabled ->
            updateGlobalPressSettingsEnabled()
            lifecycleScope.launch {
                if (enabled && !AShizuku.checkPermission(this@InspireSettingsActivity)) {
                    binding.globalPressSwitch.isChecked = false
                    return@launch
                }
                if (enabled != binding.globalPressSwitch.isChecked) return@launch
                settingsStore.saveKey(KEY_GLOBAL_PRESS_ENABLED, enabled)
                if (enabled) {
                    MaterialAlertDialogBuilder(this@InspireSettingsActivity)
                        .setMessage(R.string.global_press_permission_required)
                        .setPositiveButton(android.R.string.ok, null).show()
                }
            }
        }
        binding.globalPressEarlyTextSwitch.setOnCheckedChangeListener { _, enabled ->
            lifecycleScope.launch { settingsStore.saveKey(KEY_GLOBAL_PRESS_EARLY_TEXT, enabled) }
        }
        binding.globalPressImmediateSwitch.setOnCheckedChangeListener { _, enabled ->
            lifecycleScope.launch { settingsStore.saveKey(io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_GLOBAL_PRESS_IMMEDIATE, enabled) }
        }
        binding.globalPressTimeoutRow.setOnClickListener {
            lifecycleScope.launch {
                val values = intArrayOf(300, 500, 700, 1000, 1500, 2000)
                val current = settingsStore.readKey(KEY_GLOBAL_PRESS_TIMEOUT, DEFAULT_GLOBAL_PRESS_TIMEOUT_MS)
                MaterialAlertDialogBuilder(this@InspireSettingsActivity)
                    .setTitle(R.string.global_press_timeout)
                    .setSingleChoiceItems(values.map { getString(R.string.global_press_milliseconds, it) }.toTypedArray(), values.indexOf(current)) { dialog, which ->
                        lifecycleScope.launch {
                            settingsStore.saveKey(KEY_GLOBAL_PRESS_TIMEOUT, values[which])
                            binding.selectedGlobalPressTimeoutText.text = getString(R.string.global_press_milliseconds, values[which])
                        }
                        dialog.dismiss()
                    }.show()
            }
        }
        binding.globalPressAllowedRow.setOnClickListener {
            lifecycleScope.launch {
                val packages = settingsStore.readKey(KEY_GLOBAL_PRESS_ALLOWED, "").split('|').filter(String::isNotBlank).toMutableList()
                io.github.lumiagg.gestureevo.settings.ui.BlackListWithNoDBSelectAPPBottomSheet(
                    this@InspireSettingsActivity, lifecycleScope,
                    object : io.github.lumiagg.gestureevo.settings.ui.BlackListWithNoDBSelectAPPBottomSheet.BlackListSelectAPPCallBack {
                        override fun selectCompleted(blackList: List<String>) {
                            lifecycleScope.launch {
                                settingsStore.saveKey(KEY_GLOBAL_PRESS_ALLOWED, blackList.joinToString("|"))
                                updateGlobalPressAllowedText(blackList)
                            }
                        }
                    }, packages, whitelist = true,
                ).show()
            }
        }
        binding.externalDropSwitch.setOnCheckedChangeListener { _, isChecked ->
            updateExternalDropSettingsEnabled()
            lifecycleScope.launch { settingsStore.saveKey(KEY_EXTERNAL_DROP_ENABLED, isChecked) }
        }
        binding.externalDropConversionSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch { settingsStore.saveKey(KEY_EXTERNAL_DROP_CONVERSION, isChecked) }
        }
        binding.externalDropPositionRow.setOnClickListener {
            showExternalDropPositionDialog()
        }
        binding.externalDropEnginesSwitch.setOnCheckedChangeListener { _, isChecked ->
            updateExternalDropSettingsEnabled()
            lifecycleScope.launch { settingsStore.saveKey(KEY_EXTERNAL_DROP_SHOW_ENGINES, isChecked) }
        }
        binding.externalDropSidebarMaxColumnsRow.setOnClickListener {
            showExternalDropSidebarMaxColumnsDialog()
        }
        binding.externalDropSidebarMaxHeightRow.setOnClickListener {
            showExternalDropSidebarMaxHeightDialog()
        }
        binding.externalDropSidebarFillPriorityRow.setOnClickListener {
            showExternalDropSidebarFillPriorityDialog()
        }

        binding.keyboardTypeRow.setOnClickListener {
            showKeyboardTypeDialog()
        }

        // Notification app whitelist button click listener
        binding.notificationListenerWhiteListButton.setOnClickListener {
            BlackListSelectAPPBottomSheet(
                this,
                lifecycleScope,
                object : SelectAPPCallBack {
                    override fun selectCompleted(model: APPModel) {}
                },
                blackListFlag = APPModel.FLAG_NOTIFICATION_APPS_ENABLE
            ).show()
        }

        binding.accessibilityBlacklistRow.setOnClickListener {
            BlackListSelectAPPBottomSheet(
                this,
                lifecycleScope,
                object : SelectAPPCallBack {},
                blackListFlag = APPModel.FLAG_ACCESSIBILITY_DISABLED,
            ).show()
        }

        // Notification icon blacklist button click listener
        binding.notificationIconBlackListButton.setOnClickListener {
            BlackListSelectAPPBottomSheet(
                this,
                lifecycleScope,
                object : SelectAPPCallBack {
                    override fun selectCompleted(model: APPModel) {}
                },
                blackListFlag = APPModel.FLAG_NOTIFICATION_ICON_DISABLE,
            ).show()
        }

        binding.notificationDisplayTimeRow.setOnClickListener {
            showNotificationDisplayTimeBottomSheet()
        }

        // Notification permission check button
        binding.notificationPermissionButton.setOnClickListener {
            val intent: Intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            startActivity(intent)
        }

        binding.notificationIconSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_SHOW_NOTIFICATION_ICON, isChecked)
            }
        }

        // Translation app selection
        binding.translationAppRow.setOnClickListener {
            openAppSelector(
                key = KEY_TRANSLATION_APP,
                textView = binding.selectedTranslationAppText,
                clearButton = binding.clearTranslationAppButton
            )
        }
        binding.clearTranslationAppButton.setOnClickListener {
            clearSingleAppSelection(
                textView = binding.selectedTranslationAppText,
                key = KEY_TRANSLATION_APP,
                clearButton = binding.clearTranslationAppButton
            )
        }

        // Image app selection
        binding.imageAppRow.setOnClickListener { showImageAppConfigDialog() }
        binding.clearImageAppButton.setOnClickListener {
            selectEvoImageEditor()
        }

        // Default image sharing app selection
        binding.defaultShareImageAppRow.setOnClickListener {
            openAppSelector(
                key = KEY_DEFAULT_SHARE_IMAGE_APP,
                textView = binding.selectedDefaultShareImageAppText,
                clearButton = binding.clearDefaultShareImageAppButton
            )
        }
        binding.clearDefaultShareImageAppButton.setOnClickListener {
            clearSingleAppSelection(
                textView = binding.selectedDefaultShareImageAppText,
                key = KEY_DEFAULT_SHARE_IMAGE_APP,
                clearButton = binding.clearDefaultShareImageAppButton
            )
        }

        binding.searchAppRow.setOnClickListener { showSearchConfigDialog() }
        binding.clearSearchAppButton.setOnClickListener {
            selectEvoSearch()
        }

        // Pointer
        binding.pointerTrailSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_SHOW_POINTER_TRAIL, isChecked)
            }
        }

        binding.pointerTouchAreaSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_ALWAYS_SHOW_POINTER_TOUCH_AREA, isChecked)
            }
        }

        binding.pointerTouchAreaOffsetRow.setOnClickListener {
            showPointerTouchAreaOffsetBottomSheet()
        }

        binding.pointerDragModeSwitch.setOnCheckedChangeListener { _, isChecked ->
            updatePointerDragDoubleCheckVisibility(isChecked)
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_ENABLE_POINTER_DRAG_MODE, isChecked)
            }
        }

        binding.pointerDragDoubleCheckSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch { settingsStore.saveKey(KEY_POINTER_DRAG_DOUBLE_CHECK, isChecked) }
        }

        binding.screenContentLinkRadarSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch { settingsStore.saveKey(KEY_SCREEN_CONTENT_LINK_RADAR, isChecked) }
        }

        binding.pointerHoverMenuSwitch.setOnCheckedChangeListener { _, isChecked ->
            updatePointerHoverMenuSetting(isChecked)
            lifecycleScope.launch { settingsStore.saveKey(KEY_POINTER_HOVER_MENU, isChecked) }
        }

        binding.pointerTopEdgePanelsSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch { settingsStore.saveKey(KEY_POINTER_TOP_EDGE_PANELS, isChecked) }
        }

        binding.pinPoolModeRow.setOnClickListener {
            showPinPoolModeDialog()
        }

        binding.pinPoolLocalRuleExtractionSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_PIN_POOL_LOCAL_RULE_EXTRACTION, isChecked)
            }
        }

        binding.pinPoolSaveScreenContentSwitch.setOnCheckedChangeListener { _, isChecked ->
            updatePinPoolAutoDeleteVisibility(isChecked)
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_PIN_POOL_SAVE_SCREEN_CONTENT_IMAGES, isChecked)
            }
        }

        binding.pinPoolAutoDeleteRow.setOnClickListener {
            showPinPoolAutoDeleteBottomSheet()
        }

        binding.pinPoolAutoCopyClipboardSwitch.setOnCheckedChangeListener { _, isChecked ->
            lifecycleScope.launch {
                settingsStore.saveKey(KEY_PIN_POOL_AUTO_COPY_IMAGE_TO_CLIPBOARD, isChecked)
            }
        }
    }

    private fun updateOcrPriorityState(enabled: Boolean) {
        // Additional logic when OCR-priority state changes
        // Such as updating UI state or triggering related functions
    }

    private fun clearSingleAppSelection(textView: TextView, key: String, clearButton: View) {
        lifecycleScope.launch {
            updateSelectionRow(textView, clearButton, notSelection)
            settingsStore.saveKey(key, "")
            ToastHelper.showInUIThread(applicationContext, clearSelection)
        }
    }

    private fun openAppSelector(key: String, textView: TextView, clearButton: View) {
        DefaultSelectAPPBottomSheet(this, lifecycleScope, object : SelectAPPCallBack {
            override fun selectCompleted(model: APPModel) {
                updateSelectionRow(textView, clearButton, model.name)
                lifecycleScope.launch {
                    settingsStore.saveKey(key, model.pkgName)
                }
            }
        }).show()
    }

    private fun showSearchConfigDialog() {
        val options = arrayOf(
            getString(R.string.inspire_settings_use_evo_search),
            getString(R.string.inspire_settings_select_app),
            getString(R.string.inspire_settings_custom_link)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.inspire_settings_search_app_title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> selectEvoSearch()
                    1 -> openSearchAppSelector()
                    2 -> showSearchLinkEditor()
                }
            }
            .show()
    }

    private fun showImageAppConfigDialog() {
        val options = arrayOf(
            getString(R.string.inspire_settings_use_evo_image_editor),
            getString(R.string.inspire_settings_select_app)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.inspire_settings_image_app_title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> selectEvoImageEditor()
                    1 -> openImageAppSelector()
                }
            }
            .show()
    }

    private fun selectEvoImageEditor() {
        lifecycleScope.launch {
            updateImageSelectionText(evoImageEditorLabel)
            settingsStore.saveKey(KEY_IMAGE_APP, "")
        }
    }

    private fun openImageAppSelector() {
        DefaultSelectAPPBottomSheet(this, lifecycleScope, object : SelectAPPCallBack {
            override fun selectCompleted(model: APPModel) {
                updateImageSelectionText(model.name)
                lifecycleScope.launch {
                    settingsStore.saveKey(KEY_IMAGE_APP, model.pkgName)
                }
            }
        }).show()
    }

    private fun selectEvoSearch() {
        lifecycleScope.launch {
            updateSearchSelectionText(evoSearchLabel)
            settingsStore.saveKey(KEY_SEARCH_LINK, "")
            settingsStore.saveKey(KEY_SEARCH_APP, "")
        }
    }

    private fun openSearchAppSelector() {
        DefaultSelectAPPBottomSheet(this, lifecycleScope, object : SelectAPPCallBack {
            override fun selectCompleted(model: APPModel) {
                updateSearchSelectionText(model.name)
                lifecycleScope.launch {
                    settingsStore.saveKey(KEY_SEARCH_APP, model.pkgName)
                    settingsStore.saveKey(KEY_SEARCH_LINK, "")
                }
            }
        }).show()
    }

    private fun showSearchLinkEditor() {
        lifecycleScope.launch {
            val searchLink = settingsStore.readKey(KEY_SEARCH_LINK, "")
            showEditTextBottomSheet(
                activity = this@InspireSettingsActivity,
                coroutineScope = lifecycleScope,
                title = getString(R.string.inspire_settings_enter_link),
                hint = getString(R.string.inspire_settings_enter_link),
                defaultText = searchLink,
                onConfirm = { inputText ->
                    if (inputText.isNotEmpty()) {
                        updateSearchSelectionText(inputText)
                        lifecycleScope.launch {
                            settingsStore.saveKey(KEY_SEARCH_LINK, inputText)
                            settingsStore.saveKey(KEY_SEARCH_APP, "")
                        }
                    }
                }
            )
        }
    }

    private fun updateSelectedAppText(textView: TextView, value: String) {
        textView.text = value
    }

    private fun updateGlobalPressAllowedText(packages: List<String>) {
        val count = packages.filter(String::isNotBlank).distinct().size
        binding.selectedGlobalPressAllowedText.text = if (count == 0) {
            getString(R.string.global_press_allowed_none)
        } else {
            resources.getQuantityString(R.plurals.global_press_allowed_count, count, count)
        }
    }

    private fun updateDefaultShareBehaviorText(value: String) {
        binding.selectedDefaultShareBehaviorText.text = when (value) {
            "pinpool" -> getString(R.string.inspire_settings_share_to_pinpool)
            else -> getString(R.string.inspire_settings_share_to_tokenization)
        }
    }

    private fun updateGlobalPressSettingsEnabled() {
        val enabled = binding.globalPressSwitch.isChecked
        listOf(
            binding.globalPressEarlyTextRow,
            binding.globalPressEarlyTextSwitch,
            binding.globalPressImmediateRow,
            binding.globalPressImmediateSwitch,
            binding.globalPressTimeoutRow,
            binding.globalPressAllowedRow
        ).forEach { row ->
            row.isEnabled = enabled
            row.alpha = if (enabled) 1f else 0.5f
        }
    }

    private fun updateExternalDropSettingsEnabled() {
        binding.externalDropConversionRow.isEnabled = binding.externalDropSwitch.isChecked
        binding.externalDropConversionSwitch.isEnabled = binding.externalDropSwitch.isChecked
        binding.externalDropConversionRow.alpha = if (binding.externalDropSwitch.isChecked) 1f else 0.5f
        val enabled = binding.externalDropSwitch.isChecked || binding.externalDropEnginesSwitch.isChecked
        val sidebarEnabled = enabled && (externalDropPosition == EXTERNAL_DROP_POSITION_LEFT ||
            externalDropPosition == EXTERNAL_DROP_POSITION_RIGHT)
        listOf(
            binding.externalDropSidebarMaxColumnsRow,
            binding.externalDropSidebarMaxHeightRow,
            binding.externalDropSidebarFillPriorityRow
        ).forEach { row ->
            row.isEnabled = sidebarEnabled
            row.alpha = if (sidebarEnabled) 1f else 0.5f
        }
    }

    private fun updateExternalDropPositionText(value: String) {
        externalDropPosition = when (value) {
            EXTERNAL_DROP_POSITION_LEFT, EXTERNAL_DROP_POSITION_RIGHT -> value
            else -> EXTERNAL_DROP_POSITION_BOTTOM
        }
        updateExternalDropSettingsEnabled()
        binding.selectedExternalDropPositionText.text = getString(
            when (value) {
                EXTERNAL_DROP_POSITION_LEFT -> R.string.inspire_settings_external_drop_position_left
                EXTERNAL_DROP_POSITION_RIGHT -> R.string.inspire_settings_external_drop_position_right
                else -> R.string.inspire_settings_external_drop_position_bottom
            }
        )
    }

    private fun showExternalDropPositionDialog() {
        val options = arrayOf(
            getString(R.string.inspire_settings_external_drop_position_bottom),
            getString(R.string.inspire_settings_external_drop_position_left),
            getString(R.string.inspire_settings_external_drop_position_right)
        )
        lifecycleScope.launch {
            val current = settingsStore.readKey(KEY_EXTERNAL_DROP_POSITION, EXTERNAL_DROP_POSITION_BOTTOM)
            val checkedItem = when (current) {
                EXTERNAL_DROP_POSITION_LEFT -> 1
                EXTERNAL_DROP_POSITION_RIGHT -> 2
                else -> 0
            }
            MaterialAlertDialogBuilder(this@InspireSettingsActivity)
                .setTitle(R.string.inspire_settings_external_drop_position)
                .setSingleChoiceItems(options, checkedItem) { dialog, which ->
                    val value = when (which) {
                        1 -> EXTERNAL_DROP_POSITION_LEFT
                        2 -> EXTERNAL_DROP_POSITION_RIGHT
                        else -> EXTERNAL_DROP_POSITION_BOTTOM
                    }
                    lifecycleScope.launch {
                        settingsStore.saveKey(KEY_EXTERNAL_DROP_POSITION, value)
                        updateExternalDropPositionText(value)
                    }
                    dialog.dismiss()
                }
                .show()
        }
    }

    private fun updateExternalDropSidebarMaxColumnsText(value: Int) {
        binding.selectedExternalDropSidebarMaxColumnsText.text = value.coerceIn(1, 3).toString()
    }

    private fun showExternalDropSidebarMaxColumnsDialog() {
        val values = listOf(1, 2, 3)
        lifecycleScope.launch {
            val current = settingsStore.readKey(KEY_EXTERNAL_DROP_SIDEBAR_MAX_COLUMNS, 2).coerceIn(1, 3)
            MaterialAlertDialogBuilder(this@InspireSettingsActivity)
                .setTitle(R.string.inspire_settings_external_drop_sidebar_max_columns)
                .setSingleChoiceItems(values.map { it.toString() }.toTypedArray(), values.indexOf(current)) { dialog, which ->
                    val value = values[which]
                    lifecycleScope.launch {
                        settingsStore.saveKey(KEY_EXTERNAL_DROP_SIDEBAR_MAX_COLUMNS, value)
                        updateExternalDropSidebarMaxColumnsText(value)
                    }
                    dialog.dismiss()
                }
                .show()
        }
    }

    private fun updateExternalDropSidebarMaxHeightText(value: Int) {
        binding.selectedExternalDropSidebarMaxHeightText.text = getString(
            R.string.inspire_settings_external_drop_sidebar_height_percent, value.coerceIn(30, 80)
        )
    }

    private fun showExternalDropSidebarMaxHeightDialog() {
        val values = listOf(30, 40, 50, 60, 70, 80)
        val options = values.map {
            getString(R.string.inspire_settings_external_drop_sidebar_height_percent, it)
        }.toTypedArray()
        lifecycleScope.launch {
            val current = settingsStore.readKey(KEY_EXTERNAL_DROP_SIDEBAR_MAX_HEIGHT_PERCENT, 50).coerceIn(30, 80)
            MaterialAlertDialogBuilder(this@InspireSettingsActivity)
                .setTitle(R.string.inspire_settings_external_drop_sidebar_max_height)
                .setSingleChoiceItems(options, values.indexOf(current)) { dialog, which ->
                    val value = values[which]
                    lifecycleScope.launch {
                        settingsStore.saveKey(KEY_EXTERNAL_DROP_SIDEBAR_MAX_HEIGHT_PERCENT, value)
                        updateExternalDropSidebarMaxHeightText(value)
                    }
                    dialog.dismiss()
                }
                .show()
        }
    }

    private fun updateExternalDropSidebarFillPriorityText(value: String) {
        binding.selectedExternalDropSidebarFillPriorityText.setText(
            if (value == EXTERNAL_DROP_FILL_COLUMNS) R.string.inspire_settings_external_drop_fill_columns
            else R.string.inspire_settings_external_drop_fill_height
        )
    }

    private fun showExternalDropSidebarFillPriorityDialog() {
        val options = arrayOf(
            getString(R.string.inspire_settings_external_drop_fill_height),
            getString(R.string.inspire_settings_external_drop_fill_columns)
        )
        lifecycleScope.launch {
            val current = settingsStore.readKey(KEY_EXTERNAL_DROP_SIDEBAR_FILL_PRIORITY, EXTERNAL_DROP_FILL_HEIGHT)
            val checkedItem = if (current == EXTERNAL_DROP_FILL_COLUMNS) 1 else 0
            MaterialAlertDialogBuilder(this@InspireSettingsActivity)
                .setTitle(R.string.inspire_settings_external_drop_sidebar_fill_priority)
                .setSingleChoiceItems(options, checkedItem) { dialog, which ->
                    val value = if (which == 1) EXTERNAL_DROP_FILL_COLUMNS else EXTERNAL_DROP_FILL_HEIGHT
                    lifecycleScope.launch {
                        settingsStore.saveKey(KEY_EXTERNAL_DROP_SIDEBAR_FILL_PRIORITY, value)
                        updateExternalDropSidebarFillPriorityText(value)
                    }
                    dialog.dismiss()
                }
                .show()
        }
    }

    private fun updateKeyboardTypeText(type: KeyboardType) {
        binding.selectedKeyboardTypeText.text = when (type) {
            KeyboardType.T9 -> getString(R.string.inspire_settings_keyboard_type_t9)
            KeyboardType.DOUBLE_KEY, KeyboardType.FULL_KEY ->
                getString(R.string.inspire_settings_keyboard_type_double_key)
        }
    }

    private fun updatePinPoolModeText(value: String) {
        binding.selectedPinPoolModeText.text = when (value) {
            PIN_POOL_DISPLAY_MODE_FULLSCREEN -> getString(R.string.inspire_settings_pin_pool_mode_fullscreen)
            PIN_POOL_DISPLAY_MODE_LEFT_SIDEBAR -> getString(R.string.inspire_settings_pin_pool_mode_left_sidebar)
            PIN_POOL_DISPLAY_MODE_FOLLOW_TRIGGER -> getString(R.string.inspire_settings_pin_pool_mode_follow_trigger)
            else -> getString(R.string.inspire_settings_pin_pool_mode_right_sidebar)
        }
    }

    private fun showPinPoolModeDialog() {
        val options = arrayOf(
            getString(R.string.inspire_settings_pin_pool_mode_fullscreen),
            getString(R.string.inspire_settings_pin_pool_mode_left_sidebar),
            getString(R.string.inspire_settings_pin_pool_mode_right_sidebar),
            getString(R.string.inspire_settings_pin_pool_mode_follow_trigger),
        )
        lifecycleScope.launch {
            val current = settingsStore.readKey(
                KEY_PIN_POOL_DISPLAY_MODE,
                PIN_POOL_DISPLAY_MODE_RIGHT_SIDEBAR
            )
            val checkedItem = when (current) {
                PIN_POOL_DISPLAY_MODE_FULLSCREEN -> 0
                PIN_POOL_DISPLAY_MODE_LEFT_SIDEBAR -> 1
                PIN_POOL_DISPLAY_MODE_FOLLOW_TRIGGER -> 3
                else -> 2
            }
            MaterialAlertDialogBuilder(this@InspireSettingsActivity)
                .setTitle(R.string.inspire_settings_pin_pool_mode_title)
                .setSingleChoiceItems(options, checkedItem) { dialog, which ->
                    val value = when (which) {
                        0 -> PIN_POOL_DISPLAY_MODE_FULLSCREEN
                        1 -> PIN_POOL_DISPLAY_MODE_LEFT_SIDEBAR
                        3 -> PIN_POOL_DISPLAY_MODE_FOLLOW_TRIGGER
                        else -> PIN_POOL_DISPLAY_MODE_RIGHT_SIDEBAR
                    }
                    lifecycleScope.launch {
                        settingsStore.saveKey(KEY_PIN_POOL_DISPLAY_MODE, value)
                        updatePinPoolModeText(value)
                    }
                    dialog.dismiss()
                }
                .show()
        }
    }

    private fun showDefaultShareBehaviorDialog() {
        val options = arrayOf(
            getString(R.string.inspire_settings_share_to_tokenization),
            getString(R.string.inspire_settings_share_to_pinpool)
        )
        lifecycleScope.launch {
            val current = settingsStore.readKey(KEY_DEFAULT_SHARE_BEHAVIOR, "tokenization")
            val checkedItem = if (current == "pinpool") 1 else 0
            MaterialAlertDialogBuilder(this@InspireSettingsActivity)
                .setTitle(R.string.inspire_settings_default_share_behavior_title)
                .setSingleChoiceItems(options, checkedItem) { dialog, which ->
                    val value = if (which == 1) "pinpool" else "tokenization"
                    lifecycleScope.launch {
                        settingsStore.saveKey(KEY_DEFAULT_SHARE_BEHAVIOR, value)
                        updateDefaultShareBehaviorText(value)
                    }
                    dialog.dismiss()
                }
                .show()
        }
    }

    private fun showKeyboardTypeDialog() {
        val options = arrayOf(
            getString(R.string.inspire_settings_keyboard_type_double_key),
            getString(R.string.inspire_settings_keyboard_type_t9)
        )
        lifecycleScope.launch {
            val current = KeyboardType.valueOfSafe(
                settingsStore.readKey(KEY_KEYBOARD_TYPE, KeyboardType.DOUBLE_KEY.name)
            )
            val checkedItem = if (current == KeyboardType.T9) 1 else 0
            MaterialAlertDialogBuilder(this@InspireSettingsActivity)
                .setTitle(R.string.inspire_settings_keyboard_type_title)
                .setSingleChoiceItems(options, checkedItem) { dialog, which ->
                    val value = if (which == 1) KeyboardType.T9 else KeyboardType.DOUBLE_KEY
                    lifecycleScope.launch {
                        settingsStore.saveKey(KEY_KEYBOARD_TYPE, value.name)
                        updateKeyboardTypeText(value)
                        produceKeyboardEvent(KeyboardEvent(show = true, reloadKeyboard = true))
                    }
                    dialog.dismiss()
                }
                .show()
        }
    }

    private fun updateSelectionRow(textView: TextView, clearButton: View, value: String) {
        updateSelectedAppText(textView, value)
        clearButton.visibility = if (value == notSelection) View.GONE else View.VISIBLE
    }

    private fun updateSearchSelectionText(value: String) {
        updateSelectedAppText(binding.selectedSearchAppText, value)
        binding.clearSearchAppButton.visibility = if (
            value == evoSearchLabel
        ) {
            View.GONE
        } else {
            View.VISIBLE
        }
    }

    private fun updateImageSelectionText(value: String) {
        updateSelectedAppText(binding.selectedImageAppText, value)
        binding.clearImageAppButton.visibility = if (
            value == evoImageEditorLabel
        ) {
            View.GONE
        } else {
            View.VISIBLE
        }
    }

    private fun showNotificationDisplayTimeBottomSheet() {
        lifecycleScope.launch {
            IntegerSliderBottomSheet(
                activity = this@InspireSettingsActivity,
                initialValue = settingsStore.readKey(
                    KEY_NOTIFICATION_IMAGE_DISPLAY_SECONDS,
                    DEFAULT_NOTIFICATION_IMAGE_DISPLAY_SECONDS
                ),
                titleRes = R.string.inspire_settings_notification_display_time,
                maxValue = 30,
                zeroLabelRes = R.string.inspire_settings_notification_display_time_persist_short,
                valueFormatRes = R.string.inspire_settings_notification_display_time_seconds,
            ) { selectedSeconds ->
                lifecycleScope.launch {
                    settingsStore.saveKey(KEY_NOTIFICATION_IMAGE_DISPLAY_SECONDS, selectedSeconds)
                    updateNotificationDisplayTimeText(selectedSeconds)
                }
            }.show()
        }
    }

    private fun updateNotificationDisplayTimeText(seconds: Int) {
        binding.selectedNotificationDisplayTimeText.text = formatNotificationDisplayTime(seconds)
    }

    private fun showPointerTouchAreaOffsetBottomSheet() {
        lifecycleScope.launch {
            PointerTouchAreaOffsetBottomSheet(
                activity = this@InspireSettingsActivity,
                initialOffsetDp = settingsStore.readKey(KEY_POINTER_TOUCH_AREA_OFFSET_DP, 0)
            ) { selectedOffsetDp ->
                lifecycleScope.launch {
                    settingsStore.saveKey(KEY_POINTER_TOUCH_AREA_OFFSET_DP, selectedOffsetDp)
                    updatePointerTouchAreaOffsetText(selectedOffsetDp)
                }
            }.show()
        }
    }

    private fun updateHighlightSelectionTextVisibility(doubleCheckEnabled: Boolean) {
        binding.highlightSelectionTextRow.visibility = if (doubleCheckEnabled) View.VISIBLE else View.GONE
    }

    private fun updatePointerDragDoubleCheckVisibility(dragModeEnabled: Boolean) {
        binding.pointerDragDoubleCheckRow.visibility = if (dragModeEnabled) View.VISIBLE else View.GONE
    }

    private fun updatePointerHoverMenuSetting(enabled: Boolean) {
        binding.pointerDragModeSwitch.isEnabled = !enabled
        binding.pointerDragModeRow.isEnabled = !enabled
        binding.pointerDragModeRow.alpha = if (enabled) 0.5f else 1f
        binding.pointerHoverMenuHint.visibility = if (enabled) View.VISIBLE else View.GONE
    }

    private fun updatePointerTouchAreaOffsetText(offsetDp: Int) {
        binding.selectedPointerTouchAreaOffsetText.text = getString(
            R.string.inspire_settings_pointer_touch_area_offset_dp,
            offsetDp.coerceIn(-100, 100)
        )
    }

    private fun updatePinPoolAutoDeleteVisibility(autoSaveEnabled: Boolean) {
        binding.pinPoolAutoDeleteGroup.visibility =
            if (autoSaveEnabled) View.VISIBLE else View.GONE
    }

    private fun showPinPoolAutoDeleteBottomSheet() {
        lifecycleScope.launch {
            IntegerSliderBottomSheet(
                activity = this@InspireSettingsActivity,
                initialValue = settingsStore.readKey(KEY_PIN_POOL_AUTO_DELETE_DAYS, 0),
                titleRes = R.string.inspire_settings_pin_pool_auto_delete_title,
                maxValue = PIN_POOL_AUTO_DELETE_DAYS_MAX,
                zeroLabelRes = R.string.inspire_settings_pin_pool_auto_delete_off_short,
                valueFormatRes = R.string.inspire_settings_pin_pool_auto_delete_days,
            ) { selectedDays ->
                lifecycleScope.launch {
                    settingsStore.saveKey(KEY_PIN_POOL_AUTO_DELETE_DAYS, selectedDays)
                    updatePinPoolAutoDeleteText(selectedDays)
                }
            }.show()
        }
    }

    private fun updatePinPoolAutoDeleteText(days: Int) {
        binding.selectedPinPoolAutoDeleteText.text = formatPinPoolAutoDelete(days)
    }

    private fun formatPinPoolAutoDelete(days: Int): String {
        return if (days <= 0) {
            getString(R.string.inspire_settings_pin_pool_auto_delete_off)
        } else {
            getString(R.string.inspire_settings_pin_pool_auto_delete_days, days)
        }
    }

    private fun formatNotificationDisplayTime(seconds: Int): String {
        return if (seconds <= 0) {
            getString(R.string.inspire_settings_notification_display_time_persist)
        } else {
            getString(R.string.inspire_settings_notification_display_time_seconds, seconds)
        }
    }
}
