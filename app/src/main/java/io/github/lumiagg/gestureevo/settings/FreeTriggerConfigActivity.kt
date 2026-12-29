package io.github.lumiagg.gestureevo.settings

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.databinding.FreeTriggerConfigBottomsheetBinding
import io.github.lumiagg.gestureevo.gesture.EventBusManager.produceFreeTriggerEvent
import io.github.lumiagg.gestureevo.gesture.FreeTriggerEvent
import io.github.lumiagg.gestureevo.gesture.config.FreeTriggerConfig
import io.github.lumiagg.gestureevo.gesture.config.FreeTriggerDataManager
import io.github.lumiagg.gestureevo.gesture.config.GestureActionDataManager
import io.github.lumiagg.gestureevo.gesture.config.GestureActionItem
import io.github.lumiagg.gestureevo.gesture.config.GestureActionType
import io.github.lumiagg.gestureevo.gesture.config.supportsSlideAdjustment
import io.github.lumiagg.gestureevo.gesture.ui.GesturePhase
import io.github.lumiagg.gestureevo.gesture.ui.TriggerEdgeIndicatorDrawable
import io.github.lumiagg.gestureevo.gesture.ui.TriggerIndicatorEdges
import io.github.lumiagg.gestureevo.gesture.ui.defaultTriggerIndicatorColor
import io.github.lumiagg.gestureevo.gesture.ui.GestureType
import io.github.lumiagg.gestureevo.gesture.ui.GestureTypeEvent
import io.github.lumiagg.gestureevo.settings.ui.BlackListWithNoDBSelectAPPBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.FreeTriggerEditorPreviewView
import io.github.lumiagg.gestureevo.settings.ui.GestureAngleConfig
import io.github.lumiagg.gestureevo.settings.ui.GestureAngleConfigBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.GestureAngleConfigCallback
import io.github.lumiagg.gestureevo.settings.ui.GestureAngleStorge
import io.github.lumiagg.gestureevo.settings.ui.GestureTimingConfigBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.GestureTimingConfigCallback
import io.github.lumiagg.gestureevo.settings.ui.GestureTypeSelectBottomSheet
import io.github.lumiagg.gestureevo.settings.ui.GestureTypeSelectCallback
import io.github.lumiagg.gestureevo.settings.ui.OnQuadrantClick
import io.github.lumiagg.gestureevo.settings.ui.showColorPickerDialog
import io.github.lumiagg.gestureevo.utils.DynamicColorUtils
import io.github.lumiagg.gestureevo.utils.ScreenUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import java.util.Locale

class FreeTriggerConfigActivity : AppCompatActivity() {
    private lateinit var binding: FreeTriggerConfigBottomsheetBinding
    private lateinit var trigger: FreeTriggerConfig
    private lateinit var triggerPreview: FreeTriggerEditorPreviewView
    private var pendingBatchEvents: List<GestureTypeEvent> = emptyList()
    private var deleted = false
    private lateinit var actionSelectionLauncher: ActivityResultLauncher<Intent>
    private var isInitializingViews = true
    private var pendingWidth = 0
    private var pendingHeight = 0
    private var savedWidth = 0
    private var savedHeight = 0
    private var sizeAdjustMode = SizeAdjustMode.SMALL
    private var ignoreSizeSliderChange = false
    private var isShowingSizeRiskDialog = false
    private val saveMutex = Mutex()
    private val edgeIndicatorSample = TriggerEdgeIndicatorDrawable()

    private enum class SizeAdjustMode(val gain: Int) {
        SMALL(1),
        MEDIUM(2),
        LARGE(10)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DynamicColorUtils.captureColor(applicationContext, lifecycleScope)
        binding = FreeTriggerConfigBottomsheetBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBarInsets()

        val triggerJson = savedInstanceState?.getString(STATE_TRIGGER_JSON)
            ?: intent.getStringExtra(EXTRA_TRIGGER_JSON)
        trigger = FreeTriggerConfig.toModel(triggerJson ?: "") ?: run {
            finish()
            return
        }
        triggerPreview = FreeTriggerEditorPreviewView(this)
        addContentView(
            triggerPreview,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        registerSelectionLauncher()
        setupViews()
        isInitializingViews = false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::trigger.isInitialized) {
            outState.putString(STATE_TRIGGER_JSON, trigger.toJson(format = false))
        }
    }

    private fun applySystemBarInsets() {
        val initialPaddingTop = binding.root.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                view.paddingLeft,
                initialPaddingTop + systemBars.top,
                view.paddingRight,
                view.paddingBottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            produceFreeTriggerEvent(FreeTriggerEvent(isConfig = true, configTrigger = trigger))
        }
    }

    override fun onPause() {
        super.onPause()
        lifecycleScope.launch {
            produceFreeTriggerEvent(FreeTriggerEvent(isConfig = false))
        }
    }

    private fun createSliderTouchListener(onStop: (() -> Unit)? = null) = object : Slider.OnSliderTouchListener {
        override fun onStartTrackingTouch(slider: Slider) = Unit
        override fun onStopTrackingTouch(slider: Slider) {
            onStop?.invoke() ?: saveTriggerConfig()
        }
    }

    private fun createSliderLabelFormatter() = LabelFormatter { value ->
        String.format(Locale.US, "%d", sliderValueToActual(value))
    }

    private fun setupViews() {
        pendingWidth = trigger.width
        pendingHeight = trigger.height
        savedWidth = trigger.width
        savedHeight = trigger.height
        sizeAdjustMode = resolveInitialSizeMode(pendingWidth, pendingHeight)

        with(binding) {
            nameInput.setText(trigger.name)

            portraitChip.isChecked = trigger.getState(FreeTriggerConfig.FLAG_PORTRAIT)
            landscapeChip.isChecked = trigger.getState(FreeTriggerConfig.FLAG_LANDSCAPE)
            blacklistChip.isChecked = trigger.getState(FreeTriggerConfig.FLAG_BLACKLIST)
            whitelistChip.isChecked = trigger.getState(FreeTriggerConfig.FLAG_WHITELIST)
            mirrorSwitch.isChecked = trigger.getState(FreeTriggerConfig.FLAG_MIRROR)
            belowKeyboardSwitch.isChecked = trigger.getState(FreeTriggerConfig.FLAG_BELOW_KEYBOARD)
            followTriggerPointSwitch.isChecked =
                trigger.getState(FreeTriggerConfig.FLAG_WHEEL_FOLLOW_TRIGGER_POINT)
            followTriggerPointSwitch.isEnabled = true
            feedbackSwitch.isChecked = trigger.getState(FreeTriggerConfig.FLAG_FEEDBACK)
            feedbackSwitch.isEnabled = true

            xPositionSlider.value = trigger.xRelativeValue
            xPositionSlider.addOnSliderTouchListener(createSliderTouchListener())
            yPositionSlider.value = trigger.yRelativeValue
            yPositionSlider.addOnSliderTouchListener(createSliderTouchListener())
            widthSlider.setLabelFormatter(createSliderLabelFormatter())
            widthSlider.addOnSliderTouchListener(createSliderTouchListener {
                commitSizeChangeIfNeeded()
            })
            heightSlider.setLabelFormatter(createSliderLabelFormatter())
            heightSlider.addOnSliderTouchListener(createSliderTouchListener {
                commitSizeChangeIfNeeded()
            })
            applySizeModeSelection(sizeAdjustMode, syncSliders = true)
            bindEdgeIndicatorSettings()

            pieConfigQuadrant.setQuadrantState(trigger.getQuadrant())
            bindImmediateSaveListeners()

            actionButton.setOnClickListener {
                GestureTypeSelectBottomSheet(
                    activity = this@FreeTriggerConfigActivity,
                    coroutineScope = lifecycleScope,
                    triggerConfig = trigger,
                    callback = object : GestureTypeSelectCallback {
                        override fun onGestureEventSelected(gestureTypeEvent: GestureTypeEvent) {
                            pendingBatchEvents = emptyList()
                            startActionSelection(gestureTypeEvent)
                        }

                        override fun onBatchGestureEventsSelected(events: List<GestureTypeEvent>) {
                            if (events.isEmpty()) return
                            pendingBatchEvents = events
                            startActionSelection(events.first())
                        }
                    }
                ).show()
            }

            angleButton.setOnClickListener {
                GestureAngleConfigBottomSheet(
                    activity = this@FreeTriggerConfigActivity,
                    coroutineScope = lifecycleScope,
                    triggerConfig = trigger,
                    callback = object : GestureAngleConfigCallback {
                        override fun onAngleConfigChanged(configs: List<GestureAngleConfig>) {
                            val angleMap = mutableMapOf<GestureType, GestureAngleStorge>()
                            configs.forEach {
                                angleMap[it.gestureType] =
                                    GestureAngleStorge(s = it.startAngle, e = it.endAngle)
                            }
                            trigger.gestureAngleMap = angleMap
                            saveTriggerConfig()
                        }
                    }
                ).show()
            }

            timeButton.setOnClickListener {
                GestureTimingConfigBottomSheet(
                    activity = this@FreeTriggerConfigActivity,
                    triggerConfig = trigger,
                    callback = object : GestureTimingConfigCallback {
                        override fun onTimingConfigChanged() {
                            saveTriggerConfig()
                        }
                    }
                ).show()
            }

            manageListButton.setOnClickListener {
                if (trigger.getState(FreeTriggerConfig.FLAG_BLACKLIST)) {
                    showBlacklistSelection()
                } else {
                    showWhitelistSelection()
                }
            }

            deleteButton.setOnClickListener {
                deleted = true
                lifecycleScope.launch {
                    FreeTriggerDataManager.removeTrigger(this@FreeTriggerConfigActivity, trigger.tag)
                    produceFreeTriggerEvent(FreeTriggerEvent(isConfig = true))
                    setResult(RESULT_OK)
                    finish()
                }
            }

            cancelButton.setOnClickListener { finish() }

            pieConfigQuadrant.onQuadrantClick = object : OnQuadrantClick {
                override fun onQuadrantClick(quadrantClickedList: ArrayList<Boolean>) {
                    trigger.setQuadrant(quadrantClickedList)
                    saveTriggerConfig()
                }
            }
        }
    }

    private fun bindEdgeIndicatorSettings() = with(binding) {
        edgeIndicatorSwitch.isChecked = trigger.showEdgeIndicator
        edgeIndicatorOptions.isVisible = trigger.showEdgeIndicator
        edgeIndicatorPreview.foreground = edgeIndicatorSample
        edgeIndicatorWidthSlider.apply {
            valueFrom = FreeTriggerConfig.MIN_EDGE_INDICATOR_WIDTH_DP.toFloat()
            valueTo = FreeTriggerConfig.MAX_EDGE_INDICATOR_WIDTH_DP.toFloat()
            stepSize = 1f
            value = trigger.resolvedEdgeIndicatorWidthDp().toFloat()
            setLabelFormatter { getString(R.string.quick_setup_dp, it.toInt()) }
            addOnChangeListener { _, newValue, fromUser ->
                if (!fromUser) return@addOnChangeListener
                trigger.edgeIndicatorWidthDp = newValue.toInt()
                triggerImmediateSave()
            }
        }
        edgeIndicatorSwitch.setOnCheckedChangeListener { _, enabled ->
            trigger.showEdgeIndicator = enabled
            edgeIndicatorOptions.isVisible = enabled
            triggerImmediateSave()
        }
        edgeIndicatorColorRow.setOnClickListener {
            showColorPickerDialog(
                activity = this@FreeTriggerConfigActivity,
                initialColor = trigger.edgeIndicatorColor
                    ?: defaultTriggerIndicatorColor(this@FreeTriggerConfigActivity),
                onColorSelected = { color ->
                    trigger.edgeIndicatorColor = color
                    triggerImmediateSave()
                },
                onColorPreview = ::refreshTriggerPreview,
            ).setOnDismissListener { refreshTriggerPreview() }
        }
        refreshTriggerPreview()
    }

    private fun refreshTriggerPreview(previewColor: Int? = null) {
        val color = previewColor ?: trigger.edgeIndicatorColor ?: defaultTriggerIndicatorColor(this)
        edgeIndicatorSample.update(
            color = color,
            widthPx = trigger.resolvedEdgeIndicatorWidthDp() * resources.displayMetrics.density,
            edges = TriggerIndicatorEdges.LEFT,
        )
        binding.edgeIndicatorColorRow.setSwatchColor(color)
        triggerPreview.update(trigger, pendingWidth, pendingHeight, color)
    }

    private fun bindImmediateSaveListeners() {
        with(binding) {
            nameInput.doAfterTextChanged {
                triggerImmediateSave()
            }
            portraitChip.setOnCheckedChangeListener { _, _ -> triggerImmediateSave() }
            landscapeChip.setOnCheckedChangeListener { _, _ -> triggerImmediateSave() }
            blacklistChip.setOnCheckedChangeListener { _, _ -> triggerImmediateSave() }
            whitelistChip.setOnCheckedChangeListener { _, _ -> triggerImmediateSave() }
            mirrorSwitch.setOnCheckedChangeListener { _, _ -> triggerImmediateSave() }
            belowKeyboardSwitch.setOnCheckedChangeListener { _, _ -> triggerImmediateSave() }
            followTriggerPointSwitch.setOnCheckedChangeListener { _, _ -> triggerImmediateSave() }
            feedbackSwitch.setOnCheckedChangeListener { _, _ -> triggerImmediateSave() }

            xPositionSlider.addOnChangeListener { _, _, fromUser ->
                if (fromUser) triggerImmediateSave()
            }
            yPositionSlider.addOnChangeListener { _, _, fromUser ->
                if (fromUser) triggerImmediateSave()
            }
            widthSlider.addOnChangeListener { slider, _, fromUser ->
                if (!fromUser || ignoreSizeSliderChange) return@addOnChangeListener
                pendingWidth = sliderValueToActual(slider.value)
                refreshTriggerPreview()
            }
            heightSlider.addOnChangeListener { slider, _, fromUser ->
                if (!fromUser || ignoreSizeSliderChange) return@addOnChangeListener
                pendingHeight = sliderValueToActual(slider.value)
                refreshTriggerPreview()
            }
            sizeModeChipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
                if (isInitializingViews || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
                val newMode = when (checkedIds.first()) {
                    R.id.sizeModeMediumChip -> SizeAdjustMode.MEDIUM
                    R.id.sizeModeLargeChip -> SizeAdjustMode.LARGE
                    else -> SizeAdjustMode.SMALL
                }
                if (newMode != sizeAdjustMode) {
                    applySizeModeSelection(newMode, syncSliders = true)
                }
            }
        }
    }

    private fun resolveInitialSizeMode(width: Int, height: Int): SizeAdjustMode {
        val maxValue = maxOf(width, height)
        return when {
            maxValue <= 100 -> SizeAdjustMode.SMALL
            maxValue <= 200 -> SizeAdjustMode.MEDIUM
            else -> SizeAdjustMode.LARGE
        }
    }

    private fun applySizeModeSelection(mode: SizeAdjustMode, syncSliders: Boolean) {
        sizeAdjustMode = mode
        binding.sizeModeHint.text = getString(R.string.free_trigger_size_mode_hint, mode.gain)
        when (mode) {
            SizeAdjustMode.SMALL -> binding.sizeModeSmallChip.isChecked = true
            SizeAdjustMode.MEDIUM -> binding.sizeModeMediumChip.isChecked = true
            SizeAdjustMode.LARGE -> binding.sizeModeLargeChip.isChecked = true
        }
        if (syncSliders) {
            syncSizeSlidersFromPending()
        }
    }

    private fun syncSizeSlidersFromPending() {
        ignoreSizeSliderChange = true
        binding.widthSlider.value = actualToSliderValue(pendingWidth)
        binding.heightSlider.value = actualToSliderValue(pendingHeight)
        ignoreSizeSliderChange = false
    }

    private fun sliderValueToActual(sliderValue: Float): Int {
        return sliderValue.toInt().coerceAtLeast(1) * sizeAdjustMode.gain
    }

    private fun actualToSliderValue(actualValue: Int): Float {
        return ceil(actualValue / sizeAdjustMode.gain.toFloat()).toInt()
            .coerceIn(1, 100)
            .toFloat()
    }

    private fun commitSizeChangeIfNeeded() {
        if (deleted || isInitializingViews || isShowingSizeRiskDialog) return
        if (pendingWidth == savedWidth && pendingHeight == savedHeight) return
        val reasons = getSizeRiskReasons(pendingWidth, pendingHeight)
        if (reasons.isEmpty()) {
            savedWidth = pendingWidth
            savedHeight = pendingHeight
            saveTriggerConfig()
            return
        }
        isShowingSizeRiskDialog = true
        AlertDialog.Builder(this)
            .setTitle(R.string.free_trigger_size_risk_title)
            .setMessage(
                getString(
                    R.string.free_trigger_size_risk_message,
                    reasons.joinToString("、")
                )
            )
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.free_trigger_size_risk_confirm) { _, _ ->
                savedWidth = pendingWidth
                savedHeight = pendingHeight
                saveTriggerConfig()
            }
            .setOnDismissListener {
                isShowingSizeRiskDialog = false
                restoreSavedSize()
            }
            .show()
    }

    private fun restoreSavedSize() {
        pendingWidth = savedWidth
        pendingHeight = savedHeight
        syncSizeSlidersFromPending()
        refreshTriggerPreview()
    }

    private fun getSizeRiskReasons(widthDp: Int, heightDp: Int): List<String> {
        val screenWidthPx = ScreenUtil.getScreenRealWidth(this, false)
        val screenHeightPx = ScreenUtil.getScreenRealHeight(this, false)
        val widthPx = (widthDp * resources.displayMetrics.density).toInt()
        val heightPx = (heightDp * resources.displayMetrics.density).toInt()

        val reasons = mutableListOf<String>()
        val widthThreshold = minOf((screenWidthPx * 0.35f).toInt(), (180 * resources.displayMetrics.density).toInt())
        val heightThreshold = minOf((screenHeightPx * 0.55f).toInt(), (320 * resources.displayMetrics.density).toInt())
        val areaThreshold = (screenWidthPx * screenHeightPx * 0.15f).toInt()

        if (widthPx > widthThreshold) {
            reasons.add(getString(R.string.free_trigger_size_risk_reason_width))
        }
        if (heightPx > heightThreshold) {
            reasons.add(getString(R.string.free_trigger_size_risk_reason_height))
        }
        if (widthPx * heightPx > areaThreshold) {
            reasons.add(getString(R.string.free_trigger_size_risk_reason_area))
        }
        return reasons
    }

    private fun triggerImmediateSave() {
        if (isInitializingViews || deleted) return
        saveTriggerConfig()
    }

    private fun showBlacklistSelection() {
        BlackListWithNoDBSelectAPPBottomSheet(
            this,
            lifecycleScope,
            blackListSelectAPPCallBack = object :
                BlackListWithNoDBSelectAPPBottomSheet.BlackListSelectAPPCallBack {
                override fun selectCompleted(blackList: List<String>) {
                    trigger.blackList = blackList
                    saveTriggerConfig()
                }
            },
            blackList = ArrayList(trigger.blackList),
        ).show()
    }

    private fun showWhitelistSelection() {
        BlackListWithNoDBSelectAPPBottomSheet(
            this,
            lifecycleScope,
            blackListSelectAPPCallBack = object :
                BlackListWithNoDBSelectAPPBottomSheet.BlackListSelectAPPCallBack {
                override fun selectCompleted(blackList: List<String>) {
                    trigger.whiteList = blackList
                    saveTriggerConfig()
                }
            },
            blackList = ArrayList(trigger.whiteList),
            whitelist = true
        ).show()
    }

    private fun saveTriggerConfig() {
        with(binding) {
            trigger.name = nameInput.text.toString()
            trigger.setState(FreeTriggerConfig.FLAG_PORTRAIT, portraitChip.isChecked)
            trigger.setState(FreeTriggerConfig.FLAG_LANDSCAPE, landscapeChip.isChecked)
            trigger.setState(FreeTriggerConfig.FLAG_BLACKLIST, blacklistChip.isChecked)
            trigger.setState(FreeTriggerConfig.FLAG_WHITELIST, whitelistChip.isChecked)
            trigger.xRelativeValue = xPositionSlider.value
            trigger.yRelativeValue = yPositionSlider.value
            trigger.width = savedWidth
            trigger.height = savedHeight
            trigger.setState(FreeTriggerConfig.FLAG_MIRROR, mirrorSwitch.isChecked)
            trigger.setState(FreeTriggerConfig.FLAG_BELOW_KEYBOARD, belowKeyboardSwitch.isChecked)
            trigger.setState(
                FreeTriggerConfig.FLAG_WHEEL_FOLLOW_TRIGGER_POINT,
                followTriggerPointSwitch.isChecked
            )
            trigger.setState(FreeTriggerConfig.FLAG_FEEDBACK, feedbackSwitch.isChecked)
            trigger.setQuadrant(pieConfigQuadrant.getQuadrantClickedList())
        }
        refreshTriggerPreview()

        val snapshot = trigger.copy()
        lifecycleScope.launch {
            val saved = saveMutex.withLock {
                FreeTriggerDataManager.updateTrigger(this@FreeTriggerConfigActivity, snapshot)
            }
            if (!saved) return@launch
            produceFreeTriggerEvent(FreeTriggerEvent())
            setResult(RESULT_OK)
        }
    }

    private fun startActionSelection(gestureTypeEvent: GestureTypeEvent) {
        val targets = pendingBatchEvents.ifEmpty { listOf(gestureTypeEvent) }
        val intent = Intent(this, GestureAddActionActivity::class.java).apply {
            putExtra("triggerActionMode", true)
            putExtra(GestureAddActionActivity.EXTRA_ALLOW_SLIDE_ADJUSTMENT, allowsSlideAdjustment(targets))
            putExtra("tag", trigger.tag)
            putExtra("expectItemTag", gestureTypeEvent.toActionKey())
            trigger.getGestureAction(gestureTypeEvent.toActionKey())?.let {
                putExtra("editMode", true)
                putExtra("item", it.toJson())
            }
        }
        actionSelectionLauncher.launch(intent)
    }

    private fun allowsSlideAdjustment(events: List<GestureTypeEvent>) = canBindSlideAdjustment(events) {
        trigger.getGestureAction(it.toActionKey())?.firstStageAction
    }

    private fun registerSelectionLauncher() {
        actionSelectionLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == RESULT_OK) {
                lifecycleScope.launch {
                    trigger.updateGestureActionList(this@FreeTriggerConfigActivity)
                    if (pendingBatchEvents.isNotEmpty()) {
                        applyBatchSelection()
                        pendingBatchEvents = emptyList()
                    }
                    binding.actionButton.performClick()
                }
            }
        }
    }

    private suspend fun applyBatchSelection() {
        val uniqueEvents = pendingBatchEvents.distinctBy { it.toActionKey() }
        val primaryEvent = uniqueEvents.firstOrNull() ?: return
        val primaryKey = primaryEvent.toActionKey()
        val templateItem = trigger.getGestureAction(primaryKey) ?: return
        if (templateItem.firstStageAction.isSlideAdjustment() && !allowsSlideAdjustment(uniqueEvents)) return
        val templateJson = templateItem.toJson()
        withContext(Dispatchers.IO) {
            uniqueEvents.drop(1).forEach { event ->
                val copy = GestureActionItem.toModel(templateJson) ?: return@forEach
                copy.tag = event.toActionKey()
                GestureActionDataManager.addActionItem(this@FreeTriggerConfigActivity, trigger.tag, copy)
            }
        }
        trigger.updateGestureActionList(this)
    }

    companion object {
        private const val EXTRA_TRIGGER_JSON = "extra_trigger_json"
        private const val STATE_TRIGGER_JSON = "state_trigger_json"

        fun createIntent(context: Context, trigger: FreeTriggerConfig): Intent {
            return Intent(context, FreeTriggerConfigActivity::class.java).apply {
                putExtra(EXTRA_TRIGGER_JSON, trigger.toJson())
            }
        }
    }
}

internal fun canBindSlideAdjustment(
    events: List<GestureTypeEvent>,
    triggerAction: (GestureTypeEvent) -> GestureActionType?
): Boolean = events.isNotEmpty() && events.all { event ->
    if (!event.supportsSlideAdjustment()) return@all false
    if (event.phase != GesturePhase.SP) return@all true
    // The trigger phase consumes the swipe unless it is explicitly set to None.
    val start = event.copy(phase = GesturePhase.TD)
    start !in events && triggerAction(start) == GestureActionType.NONE
}
