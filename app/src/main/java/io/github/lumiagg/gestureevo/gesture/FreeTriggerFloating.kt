package io.github.lumiagg.gestureevo.gesture

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.WindowManager
import androidx.annotation.MainThread
import io.github.lumiagg.gestureevo.floating.BaseFloatingWindow
import io.github.lumiagg.gestureevo.gesture.config.FreeTriggerConfig
import io.github.lumiagg.gestureevo.gesture.config.FreeTriggerDataManager
import io.github.lumiagg.gestureevo.gesture.config.GestureActionDataManager
import io.github.lumiagg.gestureevo.gesture.config.GestureActionItem
import io.github.lumiagg.gestureevo.gesture.config.gestureConfigurationWriteMutex
import io.github.lumiagg.gestureevo.gesture.ui.TriggerCallBack
import io.github.lumiagg.gestureevo.gesture.ui.TriggerIndicatorEdges
import io.github.lumiagg.gestureevo.gesture.ui.TriggerView
import io.github.lumiagg.gestureevo.gesture.ui.triggerAreaPreviewColor
import io.github.lumiagg.gestureevo.utils.ScreenUtil
import io.github.lumiagg.gestureevo.utils.dp2px
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import java.lang.ref.WeakReference
import kotlin.math.max
import kotlin.math.min


data class TriggerViewGroup(
    val tag: String,
    val originalView: TriggerView,
    var mirrorView: TriggerView? = null
) {
    /**
     * Returns a list of all active views.
     */
    fun getAllViews(): List<TriggerView> {
        return if (mirrorView != null) {
            listOf(originalView, mirrorView!!)
        } else {
            listOf(originalView)
        }
    }

    /**
     * Cleans up view resources.
     */
    fun cleanUp(removeView: (View) -> Unit) {
        removeView(originalView)
        mirrorView?.let(removeView)
    }
}

class FreeTriggerFloating(
    private val context: GestureService,
    private val triggerTouchProxyCallBack: TriggerCallBack
) : BaseFloatingWindow(context, context, TAG) {
    companion object {
        const val TAG = "FreeTriggerFloating"
        var realTriggerIsEnable = false
        var expectTriggerIsEnable = true

        @Volatile
        private var instanceRef: WeakReference<FreeTriggerFloating>? = null

        fun current(): FreeTriggerFloating? = instanceRef?.get()
    }

    private val triggerViews = mutableMapOf<String, TriggerViewGroup>()
    private val clickThrough = TriggerClickThrough()
    private val actionCooldownJobs = mutableMapOf<String, Job>()
    private val cooldownDeadlines = mutableMapOf<String, Long>()
    private val cooldownTriggerNames = mutableMapOf<String, String>()
    private val cooldownTotalDurations = mutableMapOf<String, Long>()
    private var triggers = listOf<FreeTriggerConfig>()
    private var lastPackageName: String? = context.packageName
    private var lastOrientation: Int = Configuration.ORIENTATION_UNDEFINED
    private var guidePreviewActive = false
    private var configurationPreview: ConfigurationPreview? = null

    private data class ConfigurationPreview(val triggerTag: String?)

    init {
        instanceRef = WeakReference(this)
        context.launch {
            reloadTriggers()
            checkTriggerOrientation()
            resetAllTriggerEnable()
        }
    }

    suspend fun migrateActionMap(context: Context, configs: List<FreeTriggerConfig>) = withContext(
        Dispatchers.IO
    ) {
        if (configs.none { it.actionMap.isNotEmpty() }) return@withContext configs
        gestureConfigurationWriteMutex.withLock {
            // The snapshot can become stale while waiting for a guide commit.
            val current = FreeTriggerDataManager.readTriggers(context).map { it.copy() }
            if (current.none { it.actionMap.isNotEmpty() }) return@withLock current
            current.forEach { config ->
                if (config.actionMap.isNotEmpty()) {
                    val items = ArrayList(config.actionMap.map { (key, link) ->
                        GestureActionItem().apply { tag = key; firstStageLink = link }
                    })
                    GestureActionDataManager.saveActionItemList(context, config.tag, items)
                    config.actionMap = emptyMap()
                    config.gestureActionList = items
                }
            }
            FreeTriggerDataManager.saveTriggers(context, current)
            current
        }
    }

    suspend fun reloadTriggers() = withContext(Dispatchers.Main) {
        // Read all trigger configurations
        val newConfigs = migrateActionMap(context, FreeTriggerDataManager.readTriggers(context))

        // Collect all view tags that should exist
        val expectedViewTags = newConfigs.filter { it.enable }.map { it.tag }.toSet()

        // Remove view groups that are no longer needed
        val tagsToRemove = triggerViews.keys - expectedViewTags
        tagsToRemove.forEach { tag ->
            actionCooldownJobs.remove(tag)?.cancel()
            cooldownDeadlines.remove(tag)
            cooldownTriggerNames.remove(tag)
            cooldownTotalDurations.remove(tag)
            PauseGestureNotification.cancel(context, tag)
            triggerViews[tag]?.cleanUp { detachViewSafely(it, immediate = false) }
            triggerViews.remove(tag)
        }

        // Update or create views
        newConfigs.forEach { config ->
            if (config.enable) {
                val tag = config.tag

                if (tag in triggerViews) {
                    // Update existing view group
                    updateTriggerViewGroup(config)
                } else {
                    // Create new view group
                    createTriggerViewGroup(config)
                }
            }
        }

        triggers = newConfigs
        refreshTriggerVisibility()
    }

    private fun createTriggerViewGroup(config: FreeTriggerConfig) {
        val originalView = buildView(config, false)
        val viewGroup = TriggerViewGroup(config.tag, originalView)

        // Create mirrored view if mirroring is enabled
        if (config.getState(FreeTriggerConfig.FLAG_MIRROR)) {
            viewGroup.mirrorView = buildView(config, true)
        }

        triggerViews[config.tag] = viewGroup
    }

    private fun updateTriggerViewGroup(config: FreeTriggerConfig) {
        val viewGroup = triggerViews[config.tag] ?: return

        // Update original view
        viewGroup.originalView.triggerConfig = config
        val originalLayoutParams = createWindowLayoutParams(viewGroup.originalView)
        updateViewLayoutSafely(viewGroup.originalView, originalLayoutParams)

        // Handle mirrored view
        if (config.getState(FreeTriggerConfig.FLAG_MIRROR)) {
            if (viewGroup.mirrorView == null) {
                // Need to create new mirrored view
                viewGroup.mirrorView = buildView(config, true)
            } else {
                // Update existing mirrored view
                viewGroup.mirrorView?.let { view ->
                    view.triggerConfig = config
                    updateViewLayoutSafely(view, createWindowLayoutParams(view))
                }
            }
        } else if (viewGroup.mirrorView != null) {
            // Mirrored view no longer needed, remove it
            viewGroup.mirrorView?.let { detachViewSafely(it, immediate = false) }
            viewGroup.mirrorView = null
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildView(config: FreeTriggerConfig, isMirror: Boolean): TriggerView {
        val view = TriggerView(context).apply {
            tag = if (isMirror) "${config.tag}_mirror" else config.tag
            this.triggerConfig = config
            triggerCallBack = triggerTouchProxyCallBack
            isActivated = true
            this.isMirror = isMirror
            // Apply package/orientation rules after the whole group has been created.
            visibility = View.GONE
        }

        addViewSafely(view, createWindowLayoutParams(view))
        return view
    }

    private fun createWindowLayoutParams(view: TriggerView): WindowManager.LayoutParams {
        val config = view.triggerConfig
        val isMirror = view.isMirror
        val screen = ScreenUtil.getScreenDimensions(context)
        val bounds = freeTriggerBounds(screen, config, isMirror)
        view.indicatorEdges = TriggerIndicatorEdges.fromBounds(bounds.left, bounds.right, screen.width)
        updateTriggerAppearance(view)

        return WindowManager.LayoutParams().apply {
            var windowFlags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

            if (config.getState(FreeTriggerConfig.FLAG_BELOW_KEYBOARD)) {
                windowFlags = windowFlags or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            }

            configureAccessibilityOverlay(
                windowFlags,
                width = bounds.width(),
                height = bounds.height(),
                title = if (isMirror) {
                    "GestureEVO:FreeTriggerFloating:Mirror:${config.tag}"
                } else {
                    "GestureEVO:FreeTriggerFloating:${config.tag}"
                },
            )

            x = bounds.left
            y = bounds.top
        }
    }

    /** A trigger group includes both the original area and its mirror. */
    suspend fun pauseGestureTemporarily(
        sourceTriggerTag: String?,
        durationMs: Long,
        allTriggers: Boolean
    ) = withContext(Dispatchers.Main) {
        val tags = if (allTriggers) triggerViews.keys.toList() else listOfNotNull(sourceTriggerTag)
        tags.forEach { pauseTriggerTemporarily(it, durationMs) }
    }

    suspend fun pauseTriggerTemporarily(
        tag: String,
        durationMs: Long,
        triggerName: String? = null,
        extend: Boolean = false
    ): Boolean = withContext(Dispatchers.Main) {
        if (triggerViews[tag] == null) return@withContext false
        // Deadline-based: the timestamp is the source of truth, so a repeated pause only
        // pushes the deadline out and visibility checks cannot restore the trigger early.
        val now = SystemClock.elapsedRealtime()
        val base = if (extend) maxOf(cooldownDeadlines[tag] ?: 0L, now) else now
        cooldownDeadlines[tag] = base + durationMs
        setVisibility(tag, false)
        val displayName = sequenceOf(
            triggerName,
            cooldownTriggerNames[tag],
            triggers.find { it.tag == tag }?.name
        ).firstOrNull { !it.isNullOrBlank() } ?: tag
        cooldownTriggerNames[tag] = displayName
        // Total time is cumulative across extensions, mirroring how the DND notification
        // reports the whole session rather than only what is left.
        val totalMs = if (extend) {
            (cooldownTotalDurations[tag] ?: 0L) + durationMs
        } else {
            durationMs
        }
        cooldownTotalDurations[tag] = totalMs
        PauseGestureNotification.show(
            context,
            tag,
            displayName,
            totalMs,
            remainingMs = (cooldownDeadlines[tag] ?: 0L) - now
        )
        // A repeated pause replaces the pending restore so only one timer per trigger survives.
        actionCooldownJobs.remove(tag)?.cancel()
        val job = context.launch {
            while (true) {
                val remaining = (cooldownDeadlines[tag] ?: break) - SystemClock.elapsedRealtime()
                if (remaining <= 0L) break
                delay(remaining)
            }
            if (cooldownDeadlines[tag]?.let { it <= SystemClock.elapsedRealtime() } == true) {
                clearPauseState(tag)
                val currentGroup = triggerViews[tag] ?: return@launch
                checkTriggerVisibility(currentGroup.originalView)
            }
        }
        actionCooldownJobs[tag] = job
        job.invokeOnCompletion {
            if (actionCooldownJobs[tag] === job) actionCooldownJobs.remove(tag)
        }
        true
    }

    /** Ends a temporary pause right away, e.g. from the countdown notification. */
    suspend fun restorePausedTrigger(tag: String) = withContext(Dispatchers.Main) {
        val hadDeadline = cooldownDeadlines.remove(tag) != null
        cooldownTriggerNames.remove(tag)
        cooldownTotalDurations.remove(tag)
        actionCooldownJobs.remove(tag)?.cancel()
        PauseGestureNotification.cancel(context, tag)
        if (!hadDeadline) return@withContext
        val currentGroup = triggerViews[tag] ?: return@withContext
        checkTriggerVisibility(currentGroup.originalView)
    }

    private fun clearPauseState(tag: String) {
        cooldownDeadlines.remove(tag)
        cooldownTriggerNames.remove(tag)
        cooldownTotalDurations.remove(tag)
        actionCooldownJobs.remove(tag)
        PauseGestureNotification.cancel(context, tag)
    }

    private fun isCoolingDown(tag: String): Boolean =
        (cooldownDeadlines[tag] ?: 0L) > SystemClock.elapsedRealtime()

    @MainThread
    internal suspend fun performClickThrough(
        source: TriggerView,
        longPressTimeoutMs: Long?,
        dispatch: suspend (Long) -> Boolean,
    ): Boolean {
        val config = source.triggerConfig
        val tag = config.tag
        val group = triggerViews[tag] ?: return false
        if (!source.isShown || source !in group.getAllViews()) return false
        return clickThrough.perform(
            tag, longPressTimeoutMs,
            hideAndAwait = {
                if (setVisibility(tag, false)) {
                    group.getAllViews().forEach { it.awaitWindowHidden() }
                    triggerViews[tag] === group && source.triggerConfig === config &&
                        source in group.getAllViews() && source.isAttachedToWindow &&
                        group.getAllViews().none { it.windowVisibility == View.VISIBLE } &&
                        realTriggerIsEnable && isTriggerEnabled(source) &&
                        !guidePreviewActive && !isCoolingDown(tag)
                } else false
            },
            dispatch = dispatch,
            restore = {
                if (realTriggerIsEnable) {
                    triggerViews[tag]?.let { checkTriggerVisibility(it.originalView) }
                }
            },
        )
    }

    private suspend fun setVisibility(tag: String, isVisible: Boolean): Boolean =
        withContext(Dispatchers.Main.immediate) {
            if (isVisible && (isCoolingDown(tag) || clickThrough.isHidden(tag))) {
                return@withContext triggerViews.containsKey(tag)
            }
            if (guidePreviewActive) {
                triggerViews[tag]?.getAllViews()?.forEach { it.visibility = View.GONE }
                return@withContext triggerViews.containsKey(tag)
            }
            if (isVisible) realTriggerIsEnable = true
            val viewGroup = triggerViews[tag] ?: return@withContext false
            val targetVisible = if (isVisible) View.VISIBLE else View.GONE
            var result = true

            // Update both windows in the same main-thread turn. Waiting for a draw
            // here can stall package updates, especially when a window is hidden
            // or not attached yet.
            viewGroup.getAllViews().forEach { view ->
                if (view.visibility != targetVisible) {
                    try {
                        view.visibility = targetVisible
                    } catch (e: Exception) {
                        e.printStackTrace()
                        result = false
                    }
                }
            }

            result
        }

    private fun isTriggerEnabled(view: TriggerView): Boolean =
        expectTriggerIsEnable && view.triggerConfig.enable && view.enabledOrientation && view.enabledPackage

    private suspend fun checkTriggerVisibility(triggerView: TriggerView) {
        setVisibility(triggerView.triggerConfig.tag, isTriggerEnabled(triggerView))
    }

    suspend fun setGuidePreviewActive(active: Boolean) = withContext(Dispatchers.Main) {
        if (guidePreviewActive == active) return@withContext
        guidePreviewActive = active
        if (active) {
            triggerViews.values.forEach { group ->
                group.getAllViews().forEach { it.visibility = View.GONE }
            }
        } else {
            refreshTriggerVisibility()
        }
    }

    suspend fun checkTriggerPackage(targetPkg: String) = withContext(Dispatchers.Main) {
        lastPackageName = targetPkg
        refreshTriggerVisibility()
    }

    suspend fun checkTriggerOrientation(newOrientation: Int = Configuration.ORIENTATION_UNDEFINED) = withContext(Dispatchers.Main) {
        lastOrientation = resolveOrientation(newOrientation)
        refreshTriggerVisibility()
    }

    suspend fun setConfigurationPreview(enabled: Boolean, triggerTag: String?) =
        withContext(Dispatchers.Main) {
            val preview = if (enabled) ConfigurationPreview(triggerTag) else null
            if (configurationPreview == preview) return@withContext
            configurationPreview = preview
            refreshTriggerAppearance()
        }

    fun refreshTriggerAppearance() {
        triggerViews.values.forEach { group ->
            group.getAllViews().forEach(::updateTriggerAppearance)
        }
    }

    private fun updateTriggerAppearance(view: TriggerView) {
        val preview = configurationPreview
        val highlightColor = if (preview != null && preview.triggerTag == null) {
            triggerAreaPreviewColor(view.isMirror)
        } else {
            null
        }
        // The individual editor draws the current trigger over its own content.
        val editorDrawsTrigger = preview?.triggerTag == view.triggerConfig.tag
        view.updateTriggerAppearance(
            highlightColor,
            showEdgeIndicator = view.triggerConfig.showEdgeIndicator && !editorDrawsTrigger,
        )
    }

    suspend fun resetAllTriggerEnable() =
        withContext(Dispatchers.Main) {
            Log.d(TAG, "resetAllTriggerEnable: ")
            refreshTriggerVisibility()
        }

    suspend fun disableAllTrigger() =
        withContext(Dispatchers.Main) {
            realTriggerIsEnable = false
            triggers.forEach { trigger ->
                setVisibility(trigger.tag, false)
            }
        }

    /**
     * Readjust all trigger positions when screen orientation changes.
     */
    suspend fun adjustPositionsForScreenSize() = withContext(Dispatchers.Main) {
        triggers.forEach { config ->
            val viewGroup = triggerViews[config.tag] ?: return@forEach

            // Update original view position
            val originalLayoutParams = createWindowLayoutParams(viewGroup.originalView)
            try {
                updateViewLayoutSafely(viewGroup.originalView, originalLayoutParams)
            } catch (e: Exception) {
                e.printStackTrace()
            }

            // Update mirrored view position if present
            viewGroup.mirrorView?.let { mirrorView ->
                val mirrorLayoutParams = createWindowLayoutParams(mirrorView)
                try {
                    updateViewLayoutSafely(mirrorView, mirrorLayoutParams)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    private suspend fun refreshTriggerVisibility() = withContext(Dispatchers.Main) {
        val currentOrientation = resolveOrientation(lastOrientation)
        val currentPackage = lastPackageName

        triggers.forEach { trigger ->
            val visibleByOrientation = isOrientationAllowed(trigger, currentOrientation)
            val visibleByPackage = currentPackage?.let { isPackageAllowed(trigger, it) } ?: true

            triggerViews[trigger.tag]?.let { group ->
                group.getAllViews().forEach { view ->
                    view.enabledOrientation = visibleByOrientation
                    view.enabledPackage = visibleByPackage
                }
                checkTriggerVisibility(group.originalView)
            }
        }
        adjustPositionsForScreenSize()
    }

    private fun resolveOrientation(inputOrientation: Int): Int {
        return if (inputOrientation == Configuration.ORIENTATION_UNDEFINED) {
            ScreenUtil.getDisplayOrientation(context)
        } else {
            inputOrientation
        }
    }

    private fun isOrientationAllowed(trigger: FreeTriggerConfig, orientation: Int): Boolean {
        val allowPortrait = trigger.getState(FreeTriggerConfig.FLAG_PORTRAIT)
        val allowLandscape = trigger.getState(FreeTriggerConfig.FLAG_LANDSCAPE)
        if (!allowPortrait && !allowLandscape) return true
        return when (orientation) {
            Configuration.ORIENTATION_PORTRAIT -> allowPortrait
            Configuration.ORIENTATION_LANDSCAPE -> allowLandscape
            else -> allowPortrait || allowLandscape
        }
    }

    fun isPackageAllowedForTrigger(trigger: FreeTriggerConfig, targetPkg: String): Boolean {
        return isPackageAllowed(trigger, targetPkg)
    }

    private fun isPackageAllowed(trigger: FreeTriggerConfig, targetPkg: String): Boolean {
        return trigger.isPackageAllowed(targetPkg, context.packageName)
    }

    fun destroy() {
        actionCooldownJobs.values.forEach(Job::cancel)
        actionCooldownJobs.clear()
        cooldownDeadlines.clear()
        cooldownTotalDurations.clear()
        cooldownTriggerNames.keys.toList().forEach { tag ->
            PauseGestureNotification.cancel(context, tag)
        }
        cooldownTriggerNames.clear()
        if (instanceRef?.get() === this) instanceRef = null
        triggerViews.values.forEach { viewGroup ->
            viewGroup.cleanUp { detachViewSafely(it, immediate = false) }
        }
        triggerViews.clear()
    }
}

internal fun freeTriggerBounds(
    context: Context,
    config: FreeTriggerConfig,
    isMirror: Boolean = false,
): Rect = freeTriggerBounds(ScreenUtil.getScreenDimensions(context), config, isMirror)

internal fun freeTriggerBounds(
    screen: ScreenUtil.ScreenDimensions,
    config: FreeTriggerConfig,
    isMirror: Boolean,
    widthDp: Int = config.width,
    heightDp: Int = config.height,
): Rect {
    val screenWidth = screen.width
    val screenHeight = screen.height
    val width = min(widthDp.dp2px.toInt(), screenWidth)
    val height = min(heightDp.dp2px.toInt(), screenHeight)
    val initialX = if (isMirror) {
        screenWidth - (config.xRelativeValue * screenWidth).toInt() - width
    } else {
        (config.xRelativeValue * screenWidth).toInt()
    }
    val x = initialX.coerceIn(0, max(0, screenWidth - width))
    val y = (config.yRelativeValue * screenHeight).toInt().coerceIn(0, max(0, screenHeight - height))
    return Rect(x, y, x + width, y + height)
}
