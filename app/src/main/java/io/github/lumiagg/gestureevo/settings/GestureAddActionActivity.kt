package io.github.lumiagg.gestureevo.settings

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.core.graphics.createBitmap
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.ActivityGestureAddActionBinding
import io.github.lumiagg.gestureevo.databinding.ActivityGestureAddActionConfigBinding
import io.github.lumiagg.gestureevo.databinding.BottomSheetAccActionSelectBinding
import io.github.lumiagg.gestureevo.databinding.BottomSheetClipboardActionSelectBinding
import io.github.lumiagg.gestureevo.databinding.BottomSheetIconSelectBinding
import io.github.lumiagg.gestureevo.databinding.BottomSheetShortcutSourceSelectBinding
import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.db.DatabaseManager
import io.github.lumiagg.gestureevo.diagnostics.AppLogger
import io.github.lumiagg.gestureevo.diagnostics.LogLevel
import io.github.lumiagg.gestureevo.diagnostics.LogModule
import io.github.lumiagg.gestureevo.gesture.ActionViewEvent
import io.github.lumiagg.gestureevo.gesture.EventBusManager
import io.github.lumiagg.gestureevo.gesture.config.ActionConfig
import io.github.lumiagg.gestureevo.gesture.config.GestureActionDataManager
import io.github.lumiagg.gestureevo.gesture.config.GestureActionDataManager.buildTag
import io.github.lumiagg.gestureevo.gesture.config.GestureActionItem
import io.github.lumiagg.gestureevo.gesture.config.GestureActionType
import io.github.lumiagg.gestureevo.gesture.config.IconType
import io.github.lumiagg.gestureevo.gesture.ui.ActionView
import io.github.lumiagg.gestureevo.gesture.ui.RoundImageTextView
import io.github.lumiagg.gestureevo.gesture.ui.gestureActionIcon
import io.github.lumiagg.gestureevo.settings.ui.ActivityModel
import io.github.lumiagg.gestureevo.settings.ui.DefaultSelectAPPBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.LocalUserShortcutSheet
import io.github.lumiagg.gestureevo.settings.ui.IntegerSliderBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.SelectAPPCallBack
import io.github.lumiagg.gestureevo.settings.ui.SelectActivityBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.SelectActivityCallBack
import io.github.lumiagg.gestureevo.settings.ui.SelectShortcutCallback
import io.github.lumiagg.gestureevo.settings.ui.ShortcutModel
import io.github.lumiagg.gestureevo.settings.ui.ShortcutSelectAPPBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.canBindTool
import io.github.lumiagg.gestureevo.settings.ui.showActionSelectBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.showDynamicShortcutSelectBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.showEditTextBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.showPieGroupSelectBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.toolDescription
import io.github.lumiagg.gestureevo.utils.DynamicColorUtils
import io.github.lumiagg.gestureevo.utils.GestureActionLink
import io.github.lumiagg.gestureevo.utils.MAX_ACTION_DELAY_MS
import io.github.lumiagg.gestureevo.utils.MultiUserAPP
import io.github.lumiagg.gestureevo.utils.NotificationPermissionUtils
import io.github.lumiagg.gestureevo.utils.TempDndPermissionRequester
import io.github.lumiagg.gestureevo.utils.app.syncAppCatalog
import io.github.lumiagg.gestureevo.utils.icon.IconFileUtils
import io.github.lumiagg.gestureevo.utils.icon.IconHelper
import io.github.lumiagg.gestureevo.utils.icon.IconImageIO
import io.github.lumiagg.gestureevo.utils.shortcuts.DynamicShortcuts
import io.github.lumiagg.gestureevo.utils.shortcuts.queryLegacyShortcutProviders
import io.github.lumiagg.gestureevo.utils.shortcuts.shortcutCreationIntent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ConfigButtonsState(var enable: Boolean = false)
class GestureAddActionActivity : AppCompatActivity() {
    private lateinit var binding: ActivityGestureAddActionBinding
    private var itemListTag = ""
    private var sourceActionView = ActionView.ActionViewType.MAIN
    private var editMode = false
    private var externalActionMode = false
    private var returnActionItemMode = false
    private var savingAction = false
    private var actionItem = GestureActionItem()
    private val firstActionLink = GestureActionLink()
    private val secondActionLink = GestureActionLink()
    private val firstButtonsState = ConfigButtonsState()
    private val secondButtonsState = ConfigButtonsState()
    private val iconFileUtils = IconFileUtils(this)
    private var pendingShortcutLink: GestureActionLink? = null
    private var pendingShortcutConfig: ActivityGestureAddActionConfigBinding? = null
    private var selectTriggerActionMode = false
    private var expectItemTag: String? = null
    private lateinit var tempDndPermissionRequester: TempDndPermissionRequester

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGestureAddActionBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tempDndPermissionRequester = TempDndPermissionRequester(this)
        initView()
        initData(savedInstanceState)
        savedInstanceState?.getString(STATE_SHORTCUT_LINK)?.let {
            pendingShortcutLink = parseValidLink(it)
            pendingShortcutConfig = if (savedInstanceState.getBoolean(STATE_SHORTCUT_LONG)) binding.longAction else binding.shortAction
        }
        firstButtonsState.enable = true
        secondButtonsState.enable = true
        if (!externalActionMode) gestureActionIcon(this, binding.actionIcon, actionItem)
        binding.subWheelButton.visibility = if (externalActionMode || selectTriggerActionMode) View.GONE else View.VISIBLE
        binding.subWheelButton.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.gesture_add_action_sub_wheel)
                .setItems(arrayOf(getString(R.string.gesture_add_action_sub_wheel_choose), getString(R.string.gesture_add_action_sub_wheel_clear))) { _, index ->
                    if (index == 1) {
                        actionItem.subActionListTag = null
                    } else {
                        showPieGroupSelectBottomSheet(this, lifecycleScope,
                            currentSelectedTag = actionItem.subActionListTag.orEmpty(),
                            onSelect = { actionItem.subActionListTag = it; renderSubWheelButton() })
                    }
                    renderSubWheelButton()
                }.show()
        }
        renderSubWheelButton()
        binding.toolbar.setTitle(if (editMode) R.string.action_editor_edit else R.string.action_editor_title)
        if (!externalActionMode && !selectTriggerActionMode) {
            binding.toolbar.menu.add(when {
                editMode -> R.string.action_placeholder_save
                returnActionItemMode -> R.string.action_placeholder_single
                else -> R.string.action_placeholder_add
            })
                .setOnMenuItemClickListener {
                    if (editMode || returnActionItemMode) saveAction(true) else batchSavePlaceHolder(5)
                    true
                }
        }
        if (selectTriggerActionMode) {
            initSelectTriggerActionView()
        } else if (externalActionMode) {
            initExternalActionView()
        }
        renderConfig(binding.shortAction)
        renderConfig(binding.longAction)
    }

    private fun initView() {
        binding.longAction.actionTitle.text = getString(R.string.gesture_add_action_long_press)
        binding.shortAction.actionTimeout.text = getString(R.string.gesture_add_action_touch_execute)
        binding.fab.setOnClickListener { saveAction(false) }
        binding.toolbar.setNavigationIconTint(DynamicColorUtils.primaryColor)
        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.changeIcon.setOnClickListener { selectImage(binding.actionIcon) }
        binding.actionIcon.setOnClickListener {
            selectImage(it as RoundImageTextView)
        }
        binding.actionIcon.setImageWithBackplate(R.drawable.baseline_image_24)
        binding.btnSyncDown.setOnClickListener {
            syncLink(binding.shortAction, binding.longAction)
        }
        binding.btnSyncUp.setOnClickListener {
            syncLink(binding.longAction, binding.shortAction)
        }
        setConfigButtons(binding.shortAction)
        setConfigButtons(binding.longAction)
    }

    private fun initSelectTriggerActionView() {
        binding.longAction.root.visibility = View.GONE
        binding.shortAction.actionTitle.visibility = View.GONE
        binding.syncButtonsLayout.visibility = View.GONE
        binding.iconSettings.visibility = View.GONE
        // Must add timeout parameter when fixed gesture selection is used
        binding.shortAction.actionTimeout.isChecked = true
        binding.shortAction.actionTimeout.isEnabled = false
    }

    private fun initExternalActionView() {
        binding.iconSettings.visibility = View.GONE
        binding.longAction.root.visibility = View.GONE
        binding.syncButtonsLayout.visibility = View.GONE
        binding.shortAction.actionTitle.text = getString(R.string.external_action_config_title)
        binding.fab.text = getString(R.string.external_action_save_button)
        binding.fab.setOnClickListener {
            saveExternalAction()
        }
    }

    private fun setConfigButtons(configBinding: ActivityGestureAddActionConfigBinding) {
        configBinding.actionSelect.setOnClickListener {
            showActionPicker(configBinding)
        }

        configBinding.executionToggle.setOnClickListener {
            configBinding.executionOptions.isVisible = !configBinding.executionOptions.isVisible
        }
        configBinding.actionDelay.setOnClickListener {
            editActionDelay(configBinding)
        }
        configBinding.advancedToggle.setOnClickListener {
            configBinding.actionLinkLayout.isVisible = !configBinding.actionLinkLayout.isVisible
        }
        configBinding.configureAction.setOnClickListener {
            val link = parseValidLink(configBinding.actionLink.text.toString()) ?: return@setOnClickListener
            selectAction(configBinding, link.actionType)
        }
        configBinding.actionLinkLayout.setEndIconOnClickListener {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(
                ClipData.newPlainText(getString(R.string.action_raw_link), configBinding.actionLink.text.toString()))
            Snackbar.make(binding.root, R.string.action_link_copied, Snackbar.LENGTH_SHORT).show()
        }
        configBinding.actionLink.doAfterTextChanged {
            if (configBinding.actionLink.hasFocus()) {
                parseValidLink(it.toString())?.let { link ->
                    configBinding.getButtonsState().enable = false
                    configBinding.getActionLink().parseLink(link.buildLink())
                    configBinding.actionFreeform.isChecked = link.isFreeform
                    configBinding.actionNewWindow.isChecked = link.isNewWindow
                    configBinding.actionDualOpen.isChecked = link.isDualOpen
                    configBinding.actionTimeout.isChecked = link.isTimeout
                    configBinding.getButtonsState().enable = true
                }
            }
            renderConfig(configBinding)
        }
        configBinding.actionExternButtons.setOnCheckedStateChangeListener { group, checkedIds ->
            if (!configBinding.getButtonsState().enable) return@setOnCheckedStateChangeListener
            val actionLink = configBinding.getActionLink()
            if (!configBinding.actionLink.text.isNullOrBlank() && parseValidLink(configBinding.actionLink.text.toString()) == null) return@setOnCheckedStateChangeListener
            parseValidLink(configBinding.actionLink.text.toString())?.let { actionLink.parseLink(it.buildLink()) }
            actionLink.isFreeform = configBinding.actionFreeform.isChecked
            actionLink.isNewWindow = configBinding.actionNewWindow.isChecked
            actionLink.isTimeout = configBinding.actionTimeout.isChecked
            if (configBinding.actionDualOpen.isChecked && actionLink.pkg != null) {
                actionLink.userId =
                    MultiUserAPP(applicationContext).getSerialNumberForUser(actionLink.pkg!!)
            } else {
                actionLink.userId = 0
            }
            applyLink(configBinding)
        }
    }

    private fun editActionDelay(configBinding: ActivityGestureAddActionConfigBinding) {
        val link = parseValidLink(configBinding.actionLink.text.toString()) ?: return
        IntegerSliderBottomSheet(
            activity = this,
            initialValue = link.delayMs.toInt(),
            titleRes = R.string.action_delay_title,
            maxValue = MAX_ACTION_DELAY_MS.toInt(),
            stepSize = 10,
            zeroLabelRes = R.string.action_delay_immediate,
            valueFormatRes = R.string.action_delay_milliseconds,
            exactInput = IntegerSliderBottomSheet.ExactInput(
                hintRes = R.string.action_delay_input,
                rangeErrorRes = R.string.action_delay_range,
            ),
        ) { value ->
            link.delayMs = value.toLong()
            fillActionConfig(configBinding, link.buildLink())
        }.show()
    }

    private fun initData(savedInstanceState: Bundle?) {
        returnActionItemMode = intent.getBooleanExtra(EXTRA_RETURN_ACTION_ITEM, false)
        externalActionMode = intent.getBooleanExtra(EXTRA_EXTERNAL_ACTION_MODE, false)
        if (externalActionMode) {
            intent.getStringExtra(EXTRA_EXTERNAL_ACTION_LINK)?.let {
                fillActionConfig(binding.shortAction, it)
            } ?: run {
                binding.shortAction.getButtonsState().enable = true
            }
            return
        }

        itemListTag = intent.getStringExtra("tag").toString()
        sourceActionView = ActionView.ActionViewType.valueOf(
            intent.getStringExtra("source") ?: ActionView.ActionViewType.MAIN.name
        )
        editMode = intent.getBooleanExtra("editMode", false)
        selectTriggerActionMode = intent.getBooleanExtra("triggerActionMode", false)
        expectItemTag = intent.getStringExtra("expectItemTag")
        if (editMode || savedInstanceState?.containsKey(EXTRA_ACTION_ITEM) == true) {
            GestureActionItem.toModel(savedInstanceState?.getString(EXTRA_ACTION_ITEM) ?: intent.getStringExtra(EXTRA_ACTION_ITEM)!!)?.let {
                actionItem = it
                actionItem.firstStageLink?.let {
                    fillActionConfig(binding.shortAction, actionItem.firstStageLink!!)
                }
                actionItem.secondStageLink?.let {
                    fillActionConfig(binding.longAction, actionItem.secondStageLink!!)
                }
            }
        } else {
            binding.shortAction.getButtonsState().enable = true
            binding.longAction.getButtonsState().enable = true
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val draft = actionItem.copy().apply {
            firstStageLink = binding.shortAction.actionLink.text.toString()
            secondStageLink = binding.longAction.actionLink.text.toString()
        }
        outState.putString(EXTRA_ACTION_ITEM, draft.toJson(false))
        outState.putString(STATE_SHORTCUT_LINK, pendingShortcutLink?.buildLink())
        outState.putBoolean(STATE_SHORTCUT_LONG, pendingShortcutConfig == binding.longAction)
        super.onSaveInstanceState(outState)
    }

    private fun renderSubWheelButton() {
        binding.subWheelButton.setText(if (actionItem.subActionListTag.isNullOrBlank())
            R.string.gesture_add_action_sub_wheel else R.string.gesture_add_action_sub_wheel_linked)
    }

    private fun fillActionConfig(
        configBinding: ActivityGestureAddActionConfigBinding, link: String
    ) {
        configBinding.getButtonsState().enable = false
        val actionLink = configBinding.getActionLink()
        actionLink.parseLink(link)
        if (configBinding == binding.shortAction) actionItem.firstStageLink = link
        else actionItem.secondStageLink = link
        configBinding.actionSelect.text = actionLink.actionType.showName(this)
        configBinding.actionFreeform.isChecked = actionLink.isFreeform
        configBinding.actionNewWindow.isChecked = actionLink.isNewWindow
        configBinding.actionDualOpen.isChecked = actionLink.isDualOpen
        configBinding.actionTimeout.isChecked = actionLink.isTimeout
        configBinding.getButtonsState().enable = true
        if (configBinding == binding.shortAction && actionItem.iconType == IconType.OTHER) {
            binding.actionIcon.setImageWithBackplate(R.drawable.baseline_gesture_24)
            gestureActionIcon(this, binding.actionIcon, actionItem)
        }
        applyLink(configBinding)
    }

    private fun allowsSlideAdjustment(configBinding: ActivityGestureAddActionConfigBinding): Boolean =
        selectTriggerActionMode && configBinding === binding.shortAction &&
            intent.getBooleanExtra(EXTRA_ALLOW_SLIDE_ADJUSTMENT, false)

    private fun showActionPicker(configBinding: ActivityGestureAddActionConfigBinding) {
        showActionSelectBottomSheet(
            activity = this,
            current = parseValidLink(configBinding.actionLink.text.toString()) ?: GestureActionLink(),
            allowWheel = intent.getBooleanExtra(EXTRA_ALLOW_WHEEL, true),
            allowNone = intent.getBooleanExtra(EXTRA_ALLOW_NONE, true),
            externalAction = externalActionMode,
            allowSlideAdjustment = allowsSlideAdjustment(configBinding)
        ) { choice ->
            if (choice.parameters != null) {
                val link = GestureActionLink().apply {
                    actionType = choice.type
                    choice.parameters.forEach { (key, value) -> addParams(key, value) }
                    isTimeout = selectTriggerActionMode || parseValidLink(configBinding.actionLink.text.toString())?.isTimeout == true
                }
                if (choice.type == GestureActionType.BRIGHTNESS_SLIDE) {
                    configureSlideBrightness { commitAction(configBinding, link) }
                } else {
                    commitAction(configBinding, link)
                }
            } else {
                selectAction(configBinding, choice.type)
            }
        }
    }

    private fun parseValidLink(text: String): GestureActionLink? = runCatching {
        val uri = Uri.parse(text)
        require(uri.scheme == "gesture-evo" && uri.authority == "action")
        require(GestureActionType.entries.any { it.name == uri.lastPathSegment })
        GestureActionLink().parseLink(text)
    }.getOrNull()

    private fun toolError(config: ActivityGestureAddActionConfigBinding, link: GestureActionLink): Int? {
        val type = link.actionType
        if (!type.canBindTool(Build.VERSION.SDK_INT, externalActionMode, allowsSlideAdjustment(config))) {
            return if (type.isSlideAdjustment()) R.string.slide_binding_hint else R.string.color_picker_binding_hint
        }
        if (type.isSlideAdjustment() && link.delayMs > 0) return R.string.slide_delay_unsupported
        return null
    }

    private fun renderConfig(configBinding: ActivityGestureAddActionConfigBinding) {
        val raw = configBinding.actionLink.text.toString()
        val link = parseValidLink(raw)
        val slide = link?.actionType?.isSlideAdjustment() == true
        updateCopyButtons()
        configBinding.actionLinkLayout.error = when {
            link != null -> toolError(configBinding, link)?.let(::getString)
            raw.isNotBlank() -> getString(R.string.action_link_invalid)
            else -> null
        }
        configBinding.actionSelect.text = link?.actionType?.showName(this) ?: getString(R.string.gesture_add_action_config_select_event)
        val params = link?.queryList?.toMap().orEmpty()
        val detail = when (link?.actionType) {
            GestureActionType.OPEN_APP, GestureActionType.FREEZE_APP -> params["pkg"]?.let { pkg ->
                runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
            }
            GestureActionType.ACC_ACTION -> mapOf(
                "1" to R.string.acc_action_select_back, "2" to R.string.acc_action_select_home,
                "3" to R.string.acc_action_select_recents, "4" to R.string.acc_action_select_notifications,
                "5" to R.string.acc_action_select_quick_settings, "6" to R.string.acc_action_select_power_dialog,
                "8" to R.string.acc_action_select_lock_screen, "9" to R.string.acc_action_select_screenshot
            )[params["accAction"]]?.let(::getString)
            GestureActionType.TEMP_DND -> params["minutes"]?.let { getString(R.string.action_minutes_summary, it) }
            GestureActionType.PAUSE_GESTURE -> getString(
                R.string.pause_gesture_action_summary,
                getString(if (params["scope"] == "all") R.string.pause_gesture_scope_all else R.string.pause_gesture_scope_current),
                params["seconds"] ?: "3"
            )
            GestureActionType.SHOW_ACTION_VIEW -> getString(R.string.quick_setup_action_wheel_desc)
            GestureActionType.OPEN_ACTIVITY -> params["activityName"]
            GestureActionType.OTHER_LINK, GestureActionType.OTHER_SHORTCUT -> params["uri"]
            GestureActionType.CLIPBOARD_ACTION -> mapOf(
                "pin" to R.string.clipboard_action_select_pin, "search" to R.string.clipboard_action_select_search,
                "translate" to R.string.clipboard_action_select_translate,
                "inspire" to R.string.clipboard_action_select_share_inspire, "saveImage" to R.string.clipboard_action_select_save_image
            )[params["clipAction"]]?.let(::getString)
            GestureActionType.OPEN_SHELL -> params["shell"]
            else -> link?.actionType?.toolDescription?.let(::getString)
        }
        val options = listOfNotNull(
            getString(R.string.gesture_add_action_config_freeform).takeIf { link?.isFreeform == true },
            getString(R.string.gesture_add_action_config_new_window).takeIf { link?.isNewWindow == true },
            getString(R.string.gesture_add_action_config_dual_open).takeIf { link?.isDualOpen == true },
            getString(if (configBinding == binding.shortAction) R.string.gesture_add_action_touch_execute else R.string.gesture_add_action_config_timeout_execute)
                .takeIf { link?.isTimeout == true },
            link?.delayMs?.takeIf { it > 0 }?.let { getString(R.string.action_delay_summary, it) }
        )
        configBinding.actionSummary.text = if (slide) {
            listOfNotNull(detail, getString(R.string.slide_binding_hint)).joinToString("\n")
        } else {
            (listOfNotNull(detail) + options).joinToString(" · ")
                .ifBlank { link?.actionType?.showName(this) ?: getString(R.string.action_not_selected) }
        }
        val appOptions = link?.actionType in setOf(GestureActionType.OPEN_APP, GestureActionType.OPEN_ACTIVITY, GestureActionType.OTHER_SHORTCUT)
        configBinding.actionFreeform.isVisible = appOptions || link?.isFreeform == true
        configBinding.actionNewWindow.isVisible = appOptions || link?.isNewWindow == true
        configBinding.actionDualOpen.isVisible = (appOptions && params["pkg"] != null) || link?.isDualOpen == true
        configBinding.configureAction.isVisible = link?.actionType in CONFIGURABLE_ACTIONS
        configBinding.executionToggle.isVisible = link != null && !slide
        configBinding.actionDelay.isVisible = when (link?.actionType) {
            null, GestureActionType.NONE, GestureActionType.CLICK_THROUGH -> false
            GestureActionType.SHOW_ACTION_VIEW -> !selectTriggerActionMode
            else -> true
        }
        val delayMs = link?.delayMs ?: 0
        configBinding.actionDelay.text = if (delayMs > 0) {
            getString(R.string.action_delay_value, delayMs)
        } else {
            getString(R.string.action_delay_title)
        }
        if (link == null || slide) configBinding.executionOptions.isVisible = false
    }

    private fun commitAction(configBinding: ActivityGestureAddActionConfigBinding, link: GestureActionLink) {
        val previous = parseValidLink(configBinding.actionLink.text.toString())
        link.delayMs = previous?.takeIf { it.actionType == link.actionType && !link.actionType.isSlideAdjustment() }?.delayMs ?: 0
        if (configBinding == binding.shortAction && actionItem.iconType == IconType.OTHER) actionItem.name = null
        fillActionConfig(configBinding, link.buildLink())
        if (configBinding == binding.shortAction && !selectTriggerActionMode && !externalActionMode &&
            binding.longAction.actionLink.text.isNullOrEmpty()) {
            fillActionConfig(binding.longAction, link.buildLink())
        }
    }

    private val selectImageLauncher = registerForActivityResult(IconEditorContract()) { path ->
        if (path != null) lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) { IconImageIO.read(path) }
            if (bitmap != null) {
                iconFileUtils.setImgBitmap(bitmap)
                iconFileUtils.imgPath = path
                actionItem.iconType = IconType.URI
                actionItem.icon = path
                binding.actionIcon.setImage(bitmap)
            } else {
                Toast.makeText(this@GestureAddActionActivity, R.string.icon_editor_load_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun selectGalleryIcon() {
        lifecycleScope.launch {
            val style = if (selectTriggerActionMode) null else {
                intent.getStringExtra(EXTRA_ICON_WHEEL_STYLE) ?: run {
                    val tag = itemListTag.takeUnless { it.isBlank() || it == "null" } ?: ActionConfig.DEFAULT_TAG
                    val main = GestureActionDataManager.readActionConfig(this@GestureAddActionActivity, tag, false)
                    val config = if (sourceActionView == ActionView.ActionViewType.SUB) {
                        GestureActionDataManager.readActionConfig(this@GestureAddActionActivity, tag, true).apply {
                            if (subActionFollowConfig) {
                                itemDiameter = main.itemDiameter * 0.8f
                                iconPadding = main.iconPadding * 0.8f
                                iconCornerRadius = main.iconCornerRadius * 0.8f
                            }
                        }
                    } else main
                    config.toJson(false)
                }
            }
            selectImageLauncher.launch(IconEditorRequest(wheelStyle = style))
        }
    }

    private fun updateAndSaveUriImage(img: Drawable) {
        actionItem.iconType = IconType.URI
        binding.actionIcon.setImage(img)
        img.let { drawable ->
            val bitmap =
                createBitmap(drawable.intrinsicWidth, drawable.intrinsicHeight)
            val canvas = android.graphics.Canvas(bitmap)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            iconFileUtils.setImgBitmap(bitmap)
        }
    }

    private fun selectImage(view: RoundImageTextView) {
        val bottomSheet = BottomSheetDialog(
            this, R.style.ThemeOverlay_BottomSheetDialog_Scrollable
        )
        val bottomSheetView = BottomSheetIconSelectBinding.inflate(layoutInflater).root

        bottomSheetView.findViewById<View>(R.id.select_gallery)
            .setOnClickListener {
                bottomSheet.dismiss()
                selectGalleryIcon()
            }

        bottomSheetView.findViewById<View>(R.id.select_app_icon)
            .setOnClickListener {
                bottomSheet.dismiss()
                DefaultSelectAPPBottomSheet(this, lifecycleScope, object : SelectAPPCallBack {
                    override fun selectCompleted(model: APPModel) {
                        IconHelper.getIcon(applicationContext, model.pkgName)?.let { drawable ->
                            updateAndSaveUriImage(drawable)
                        }
                    }
                }).show()
            }

        bottomSheetView.findViewById<View>(R.id.select_text_icon)
            .setOnClickListener {
                bottomSheet.dismiss()
                showEditTextBottomSheet(
                    activity = this,
                    coroutineScope = lifecycleScope,
                    title = getString(R.string.gesture_add_action_text_icon_title),
                    hint = getString(R.string.gesture_add_action_text_icon_hint),
                    onConfirm = { inputText ->
                        actionItem.name = inputText.trim()
                        actionItem.iconType = IconType.TEXT
                        binding.actionIcon.setText(actionItem.name ?: "")
                    }
                )
            }

        bottomSheet.setContentView(bottomSheetView)
        bottomSheet.show()
    }

    @Suppress("DEPRECATION") // ACTION_CREATE_SHORTCUT returns these legacy extras.
    private val shortcutPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val actionLink = pendingShortcutLink
        val configBinding = pendingShortcutConfig
        pendingShortcutLink = null
        pendingShortcutConfig = null
        if (result.resultCode != RESULT_OK || actionLink == null || configBinding == null) {
            return@registerForActivityResult
        }
        val data = result.data ?: return@registerForActivityResult
        val shortcutIntent = IntentCompat.getParcelableExtra(data, Intent.EXTRA_SHORTCUT_INTENT, Intent::class.java)
            ?: return@registerForActivityResult
        actionLink.addParams("uri", shortcutIntent.toUri(Intent.URI_INTENT_SCHEME))
        commitAction(configBinding, actionLink)
        if (configBinding == binding.shortAction) {
            IntentCompat.getParcelableExtra(data, Intent.EXTRA_SHORTCUT_ICON, Bitmap::class.java)?.let { icon ->
                actionItem.iconType = IconType.URI
                iconFileUtils.setImgBitmap(icon)
                binding.actionIcon.setImage(icon)
            }
        }
    }

    private fun selectAccAction(callback: (Int, Drawable?) -> Unit) {
        val bottomSheet = BottomSheetDialog(
            this, R.style.ThemeOverlay_BottomSheetDialog_Scrollable
        )
        val binding = BottomSheetAccActionSelectBinding.inflate(layoutInflater)

        binding.root.touchables.forEach { view ->
            val actionId = (view.tag as? String)?.toIntOrNull() ?: return@forEach
            view.setOnClickListener {
                callback(actionId, null)
                bottomSheet.dismiss()
            }
        }

        bottomSheet.setContentView(binding.root)
        bottomSheet.show()
    }

    private fun selectClipboardAction(callback: (String, Drawable?) -> Unit) {
        val bottomSheet = BottomSheetDialog(
            this, R.style.ThemeOverlay_BottomSheetDialog_Scrollable
        )
        val binding = BottomSheetClipboardActionSelectBinding.inflate(layoutInflater)

        binding.root.touchables.forEach { view ->
            val actionId = view.tag as? String ?: return@forEach
            view.setOnClickListener {
                callback(actionId, null)
                bottomSheet.dismiss()
            }
        }

        bottomSheet.setContentView(binding.root)
        bottomSheet.show()
    }

    private fun selectAction(
        configBinding: ActivityGestureAddActionConfigBinding, type: GestureActionType
    ) {
        val actionLink = parseValidLink(configBinding.actionLink.text.toString()) ?: GestureActionLink()
        if (selectTriggerActionMode) actionLink.isTimeout = true
        actionLink.actionType = type
        val oldQueryList: ArrayList<Pair<String, String>> = ArrayList()
        oldQueryList.addAll(actionLink.queryList)
        actionLink.queryList.clear()

        when (type) {
            GestureActionType.OPEN_APP, GestureActionType.FREEZE_APP -> {
                lifecycleScope.launch {
                    try {
                        syncAppCatalog(applicationContext)
                        if (isFinishing || isDestroyed) return@launch
                        DefaultSelectAPPBottomSheet(this@GestureAddActionActivity, lifecycleScope, object : SelectAPPCallBack {
                            override fun selectCompleted(model: APPModel) {
                                actionLink.addParams("pkg", model.pkgName)
                                actionLink.userId = if (actionLink.isDualOpen && model.userId == 0)
                                    MultiUserAPP(applicationContext).getSerialNumberForUser(model.pkgName)
                                else model.userId.toLong()
                                commitAction(configBinding, actionLink)
                            }
                        }).show()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Unable to load applications", e)
                        Toast.makeText(this@GestureAddActionActivity, R.string.guide_load_failed, Toast.LENGTH_LONG).show()
                    }
                }
            }

            GestureActionType.OPEN_ACTIVITY -> {
                SelectActivityBottomSheet(this, lifecycleScope, object : SelectActivityCallBack {
                    override fun selectCompleted(model: ActivityModel) {
                        val intent = Intent().apply {
                            component = ComponentName(model.packageName, model.activityName)
                        }
                        // Convert Intent to URI
                        val uri = intent.toUri(Intent.URI_INTENT_SCHEME)
                        actionLink.addParams("uri", uri)
                        actionLink.addParams("pkg", model.packageName)
                        actionLink.addParams("activityName", model.activityName)
                        actionLink.addParams("isExported", model.isExported.toString())
                        commitAction(configBinding, actionLink)
                        if (configBinding == binding.shortAction && actionItem.iconType == IconType.OTHER) {
                            binding.actionIcon.setImage(IconHelper.getIcon(applicationContext, model.packageName))
                        }
                    }
                }).show()
            }

            GestureActionType.OTHER_LINK -> {
                showEditTextBottomSheet(
                    activity = this,
                    coroutineScope = lifecycleScope,
                    title = getString(R.string.gesture_add_action_link_title),
                    hint = getString(R.string.gesture_add_action_link_hint),
                    defaultText = oldQueryList.find { it.first == "uri" }?.second,
                    onConfirm = { inputText ->
                        if (inputText.isNotEmpty()) {
                            actionLink.addParams("uri", inputText)
                            commitAction(configBinding, actionLink)
                        }
                    }
                )
            }

            GestureActionType.OPEN_SHELL -> {
                showEditTextBottomSheet(
                    activity = this,
                    coroutineScope = lifecycleScope,
                    title = getString(R.string.gesture_add_action_shell_title),
                    hint = getString(R.string.gesture_add_action_shell_hint),
                    defaultText = oldQueryList.find { it.first == "shell" }?.second,
                    onConfirm = { inputText ->
                        if (inputText.isNotEmpty()) {
                            actionLink.addParams("shell", inputText)
                            commitAction(configBinding, actionLink)
                        }
                    }
                )
            }

            GestureActionType.TEMP_DND -> {
                selectTempDndAction(configBinding, actionLink, oldQueryList)
            }

            GestureActionType.PAUSE_GESTURE -> {
                showPauseGestureSecondsInput(configBinding, actionLink, oldQueryList)
            }

            GestureActionType.OTHER_SHORTCUT -> {
                selectOtherShortcut(configBinding, actionLink)
            }

            GestureActionType.SHOW_ACTION_VIEW -> {
                val defaultTag = intent.getStringExtra(EXTRA_DEFAULT_WHEEL_TAG)
                if (defaultTag != null) {
                    actionLink.addParams("actionItemsTag", defaultTag)
                    commitAction(configBinding, actionLink)
                    return
                }
                showPieGroupSelectBottomSheet(
                    activity = this,
                    coroutineScope = lifecycleScope,
                    currentSelectedTag = itemListTag,
                    onSelect = { selectedTag ->
                        actionLink.addParams("actionItemsTag", selectedTag)
                        commitAction(configBinding, actionLink)
                    }
                )
            }

            GestureActionType.ACC_ACTION -> {
                selectAccAction { actionId, icon ->
                    actionLink.addParams("accAction", actionId.toString())
                    commitAction(configBinding, actionLink)
                }
            }

            GestureActionType.CLIPBOARD_ACTION -> {
                selectClipboardAction { actionId, icon ->
                    actionLink.addParams("clipAction", actionId)
                    commitAction(configBinding, actionLink)
                }
            }

            else -> {
                commitAction(configBinding, actionLink)
            }
        }
    }

    private fun selectTempDndAction(
        configBinding: ActivityGestureAddActionConfigBinding,
        actionLink: GestureActionLink,
        oldQueryList: ArrayList<Pair<String, String>>
    ) {
        val showMinutesInput = {
            showEditTextBottomSheet(
                activity = this,
                coroutineScope = lifecycleScope,
                title = getString(R.string.gesture_add_action_temp_dnd_minutes_title),
                hint = getString(R.string.gesture_add_action_temp_dnd_minutes_hint),
                defaultText = oldQueryList.find { it.first == "minutes" }?.second ?: "15",
                onConfirm = { inputText ->
                    val minutes = inputText.trim().toIntOrNull()
                    if (minutes == null || minutes <= 0) {
                        Toast.makeText(
                            this,
                            getString(R.string.gesture_add_action_temp_dnd_minutes_invalid),
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        actionLink.addParams("minutes", minutes.toString())
                        commitAction(configBinding, actionLink)
                    }
                }
            )
        }

        tempDndPermissionRequester.ensurePermissionWithPrompt {
            showMinutesInput()
        }
    }

    private fun showPauseGestureSecondsInput(
        configBinding: ActivityGestureAddActionConfigBinding,
        actionLink: GestureActionLink,
        oldQueryList: ArrayList<Pair<String, String>>
    ) {
        val showSecondsInput = {
            val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_BottomSheetDialog_Scrollable)
            val content = layoutInflater.inflate(R.layout.pause_gesture_bottomsheet, null)
            val input = content.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.pause_seconds)
            val inputLayout = content.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.pause_seconds_layout)
            val scope = content.findViewById<android.widget.RadioGroup>(R.id.pause_scope)
            input.setText(oldQueryList.find { it.first == "seconds" }?.second ?: "3")
            scope.check(if (oldQueryList.find { it.first == "scope" }?.second == "all") R.id.pause_all else R.id.pause_current)
            content.findViewById<View>(R.id.btn_cancel).setOnClickListener { dialog.dismiss() }
            content.findViewById<View>(R.id.btn_confirm).setOnClickListener {
                val seconds = input.text.toString().trim().toIntOrNull()
                if (seconds == null || seconds !in 1..io.github.lumiagg.gestureevo.gesture.GestureManager.MAX_PAUSE_GESTURE_SECONDS) {
                    inputLayout.error = getString(R.string.gesture_add_action_pause_seconds_invalid)
                } else {
                    actionLink.addParams("seconds", seconds.toString())
                    actionLink.addParams("scope", if (scope.checkedRadioButtonId == R.id.pause_all) "all" else "current")
                    commitAction(configBinding, actionLink)
                    dialog.dismiss()
                }
            }
            dialog.setContentView(content)
            dialog.show()
        }
        // The countdown notification is the only handle on a paused trigger, so ask for
        // notification access while the action is being configured.
        if (NotificationPermissionUtils.canPostNotifications(this)) {
            showSecondsInput()
        } else {
            tempDndPermissionRequester.ensureNotificationPermissionWithPrompt(showSecondsInput)
        }
    }

    private fun selectOtherShortcut(configBinding: ActivityGestureAddActionConfigBinding, actionLink: GestureActionLink) {
        val bottomSheet = BottomSheetDialog(
            this, R.style.ThemeOverlay_BottomSheetDialog_Scrollable
        )
        val bottomSheetView = BottomSheetShortcutSourceSelectBinding.inflate(layoutInflater).root

        bottomSheetView.findViewById<View>(R.id.selectDynamicShortcut).setOnClickListener {
            bottomSheet.dismiss()
            lifecycleScope.launch {
                val records = try {
                    DatabaseManager.db.dynamicShortcutDao().getImported()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Unable to load imported shortcuts", e)
                    Toast.makeText(this@GestureAddActionActivity, R.string.dynamic_shortcuts_failed, Toast.LENGTH_LONG).show()
                    return@launch
                }
                if (isFinishing || isDestroyed) return@launch
                if (records.isEmpty()) {
                    MaterialAlertDialogBuilder(this@GestureAddActionActivity)
                        .setMessage(R.string.dynamic_shortcuts_empty)
                        .setPositiveButton(R.string.dynamic_shortcuts_import) { _, _ ->
                            startActivity(Intent(this@GestureAddActionActivity, DynamicShortcutSettingsActivity::class.java))
                        }
                        .setNegativeButton(android.R.string.cancel, null).show()
                } else {
                    showDynamicShortcutSelectBottomSheet(this@GestureAddActionActivity, records) { record ->
                        actionLink.addParams("uri", DynamicShortcuts.uri(record))
                        actionLink.addParams("pkg", record.packageName)
                        commitAction(configBinding, actionLink)
                    }
                }
            }
        }

        bottomSheetView.findViewById<View>(R.id.selectLocalShortcut)
            .setOnClickListener {
                bottomSheet.dismiss()
                ShortcutSelectAPPBottomSheet(this, lifecycleScope, object : SelectAPPCallBack {
                    override fun selectCompleted(model: APPModel) {
                        selectLegacyShortcutProvider(model.pkgName, configBinding, actionLink)
                    }
                }).show()
            }

        bottomSheetView.findViewById<View>(R.id.selectOnlineShortcut)
            .setOnClickListener {
                bottomSheet.dismiss()
                LocalUserShortcutSheet(this, lifecycleScope, object : SelectShortcutCallback {
                    override fun selectCompleted(model: ShortcutModel) {
                        actionLink.addParams("uri", model.scheme)
                        actionLink.addParams("pkg", model.packageName)
                        commitAction(configBinding, actionLink)
                    }
                }).show()
            }

        bottomSheet.setContentView(bottomSheetView)
        bottomSheet.show()
    }

    private fun selectLegacyShortcutProvider(
        packageName: String,
        configBinding: ActivityGestureAddActionConfigBinding,
        actionLink: GestureActionLink,
    ) {
        val providers = queryLegacyShortcutProviders(this, packageName)
        when (providers.size) {
            0 -> showShortcutCreationFailure()
            1 -> launchLegacyShortcutProvider(providers.single(), configBinding, actionLink)
            else -> MaterialAlertDialogBuilder(this)
                .setTitle(R.string.shortcut_source_select_local)
                .setItems(providers.map { it.loadLabel(packageManager) }.toTypedArray()) { _, index ->
                    launchLegacyShortcutProvider(providers[index], configBinding, actionLink)
                }
                .show()
        }
    }

    private fun launchLegacyShortcutProvider(
        provider: ResolveInfo,
        configBinding: ActivityGestureAddActionConfigBinding,
        actionLink: GestureActionLink,
    ) {
        pendingShortcutLink = actionLink.copy(queryList = ArrayList(actionLink.queryList)).apply {
            addParams("pkg", provider.activityInfo.packageName)
        }
        pendingShortcutConfig = configBinding
        val failure = try {
            shortcutPickerLauncher.launch(provider.shortcutCreationIntent())
            return
        } catch (e: ActivityNotFoundException) {
            e
        } catch (e: SecurityException) {
            e
        }
        pendingShortcutLink = null
        pendingShortcutConfig = null
        AppLogger.event(LogModule.ACTION, "shortcut_creation_launch_failed", LogLevel.WARN, error = failure)
        showShortcutCreationFailure()
    }

    private fun showShortcutCreationFailure() {
        Toast.makeText(this, R.string.gesture_add_action_shortcut_create_failed, Toast.LENGTH_SHORT).show()
    }

    private fun applyLink(configBinding: ActivityGestureAddActionConfigBinding) {
        configBinding.actionLink.setText(configBinding.getActionLink().buildLink())
    }

    private fun syncLink(
        sourceConfig: ActivityGestureAddActionConfigBinding,
        targetConfig: ActivityGestureAddActionConfigBinding
    ) {
        val previous = targetConfig.actionLink.text.toString()
        if (parseValidLink(sourceConfig.actionLink.text.toString()) == null) return
        targetConfig.getButtonsState().enable = false
        fillActionConfig(targetConfig, sourceConfig.actionLink.text.toString())
        val targetTitle = targetConfig.actionTitle.text
        Snackbar.make(binding.root, getString(R.string.action_copy_result, targetTitle), Snackbar.LENGTH_LONG)
            .setAnchorView(binding.fab)
            .setAction(R.string.action_undo) {
                targetConfig.getActionLink().apply {
                    actionType = GestureActionType.NONE
                    queryList.clear()
                    isFreeform = false
                    isNewWindow = false
                    isTimeout = false
                    userId = 0
                    delayMs = 0
                }
                if (parseValidLink(previous) == null) {
                    fillActionConfig(targetConfig, GestureActionLink().buildLink())
                    targetConfig.actionLink.setText(previous)
                } else fillActionConfig(targetConfig, previous)
            }.show()
    }

    private fun updateCopyButtons() {
        val hasShort = parseValidLink(binding.shortAction.actionLink.text.toString()) != null
        val hasLong = parseValidLink(binding.longAction.actionLink.text.toString()) != null
        binding.btnSyncDown.isEnabled = hasShort
        binding.btnSyncUp.isEnabled = hasLong
        binding.copyConfigHint.isVisible = hasShort || hasLong
    }


    private fun batchSavePlaceHolder(total: Int) {
        if (savingAction) return
        savingAction = true
        binding.fab.isEnabled = false
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    repeat(total) {
                        val item = GestureActionItem().apply { iconType = IconType.INVISIBLE }
                        GestureActionDataManager.addActionItem(applicationContext, itemListTag, item)
                    }
                }
                finish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Unable to save placeholders", e)
                Toast.makeText(this@GestureAddActionActivity, R.string.gesture_add_action_save_failed, Toast.LENGTH_LONG).show()
            } finally {
                savingAction = false
                binding.fab.isEnabled = true
            }
        }
    }

    private fun validateDraft(isPlaceHolder: Boolean = false): Boolean {
        val configs = if (externalActionMode || selectTriggerActionMode) listOf(binding.shortAction)
            else listOf(binding.shortAction, binding.longAction)
        for (config in configs) {
            val raw = config.actionLink.text.toString()
            if (raw.isBlank() && (config == binding.longAction ||
                    (!externalActionMode && !selectTriggerActionMode &&
                        (!actionItem.subActionListTag.isNullOrBlank() || actionItem.iconType == IconType.INVISIBLE ||
                            !binding.longAction.actionLink.text.isNullOrBlank())))) continue
            val link = parseValidLink(raw)
            val error = when {
                link != null -> toolError(config, link) ?: continue
                isPlaceHolder -> continue
                raw.isBlank() -> R.string.external_action_select_required
                else -> R.string.action_link_invalid
            }
            config.actionLinkLayout.isVisible = raw.isNotBlank()
            config.actionLinkLayout.error = getString(error)
            Snackbar.make(binding.root, error, Snackbar.LENGTH_LONG).show()
            return false
        }
        return true
    }

    private fun saveExternalAction() {
        if (!validateDraft()) return
        val link = binding.shortAction.actionLink.text?.toString().orEmpty()
        if (link.isEmpty()) {
            Toast.makeText(
                this,
                getString(R.string.external_action_select_required),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        setResult(
            RESULT_OK,
            Intent().apply {
                putExtra(EXTRA_EXTERNAL_ACTION_LINK, link)
            }
        )
        finish()
    }

    private fun saveAction(isPlaceHolder: Boolean) {
        if (savingAction || !validateDraft(isPlaceHolder)) return
        val savedItem = actionItem.copy().apply {
            firstStageLink = binding.shortAction.actionLink.text.toString()
            secondStageLink = binding.longAction.actionLink.text.toString()
            if (isPlaceHolder) iconType = IconType.INVISIBLE
        }
        savingAction = true
        binding.fab.isEnabled = false
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (iconFileUtils.saveIcon()) savedItem.icon = iconFileUtils.imgPath
                    if (!returnActionItemMode) {
                        if (editMode) {
                            GestureActionDataManager.updateActionItem(applicationContext, itemListTag, savedItem)
                        } else {
                            savedItem.tag = expectItemTag ?: buildTag()
                            GestureActionDataManager.addActionItem(applicationContext, itemListTag, savedItem)
                        }
                    }
                }
                if (returnActionItemMode) {
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_ACTION_ITEM, savedItem.toJson(false)))
                } else if (selectTriggerActionMode) {
                    setResult(RESULT_OK)
                }
                finish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Unable to save action", e)
                Toast.makeText(this@GestureAddActionActivity, R.string.gesture_add_action_save_failed, Toast.LENGTH_LONG).show()
            } finally {
                savingAction = false
                binding.fab.isEnabled = true
            }
        }
    }

    fun ActivityGestureAddActionConfigBinding.getActionLink(): GestureActionLink {
        return if (this == binding.shortAction) firstActionLink else secondActionLink
    }

    fun ActivityGestureAddActionConfigBinding.getButtonsState(): ConfigButtonsState {
        return if (this == binding.shortAction) firstButtonsState else secondButtonsState
    }

    override fun finish() {
        super.finish()
        if (selectTriggerActionMode || externalActionMode || returnActionItemMode) return
        if (sourceActionView == ActionView.ActionViewType.MAIN) {
            EventBusManager.produceActionViewEvent(
                lifecycleScope, ActionViewEvent(
                    show = true,
                    workMode = ActionView.WorkMode.CONFIG_MAIN,
                    mainItemListTag = itemListTag
                )
            )
        } else {
            EventBusManager.produceActionViewEvent(
                lifecycleScope, ActionViewEvent(
                    show = true,
                    workMode = ActionView.WorkMode.CONFIG_SUB,
                    subItemListTag = itemListTag
                )
            )
        }
    }


    companion object {
        private val CONFIGURABLE_ACTIONS = setOf(
            GestureActionType.OPEN_APP, GestureActionType.FREEZE_APP, GestureActionType.OPEN_ACTIVITY,
            GestureActionType.OTHER_SHORTCUT, GestureActionType.OTHER_LINK, GestureActionType.OPEN_SHELL,
            GestureActionType.CLIPBOARD_ACTION, GestureActionType.TEMP_DND, GestureActionType.PAUSE_GESTURE,
            GestureActionType.SHOW_ACTION_VIEW, GestureActionType.ACC_ACTION
        )
        private const val STATE_SHORTCUT_LINK = "pending_shortcut_link"
        private const val STATE_SHORTCUT_LONG = "pending_shortcut_long"
        const val EXTRA_ALLOW_WHEEL = "allow_wheel"
        const val EXTRA_ALLOW_NONE = "allow_none"
        internal const val EXTRA_ALLOW_SLIDE_ADJUSTMENT = "allow_slide_adjustment"
        const val EXTRA_DEFAULT_WHEEL_TAG = "default_wheel_tag"
        const val TAG = "GestureAddActionActivity"
        const val EXTRA_EXTERNAL_ACTION_MODE = "extra_external_action_mode"
        const val EXTRA_EXTERNAL_ACTION_LINK = "extra_external_action_link"
        const val EXTRA_RETURN_ACTION_ITEM = "extra_return_action_item"
        const val EXTRA_ACTION_ITEM = "item"
        const val EXTRA_ICON_WHEEL_STYLE = "icon_wheel_style"
    }
}
