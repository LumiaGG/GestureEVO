package io.github.lumiagg.gestureevo.gesture

import io.github.lumiagg.gestureevo.diagnostics.AppLogger
import io.github.lumiagg.gestureevo.diagnostics.LogLevel
import io.github.lumiagg.gestureevo.diagnostics.LogModule
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import io.github.lumiagg.gestureevo.drop.ExternalDropFloating
import io.github.lumiagg.gestureevo.drop.DragContentConverter
import io.github.lumiagg.gestureevo.drop.DropContentDispatcher
import io.github.lumiagg.gestureevo.drop.DropImageDecoder
import io.github.lumiagg.gestureevo.drop.PressContentCapture
import io.github.lumiagg.gestureevo.drop.GlobalPressDragSource
import io.github.lumiagg.gestureevo.inspire.ManagedBitmap
import io.github.lumiagg.gestureevo.inspire.PictureFloating
import io.github.lumiagg.gestureevo.inspire.XiaomiTranslationAutomation
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_EXTERNAL_DROP_CONVERSION
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_EXTERNAL_DROP_ENABLED
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_EXTERNAL_DROP_POSITION
import io.github.lumiagg.gestureevo.drop.DropPreferences.EXTERNAL_DROP_POSITION_BOTTOM
import io.github.lumiagg.gestureevo.drop.DropPreferences.KEY_EXTERNAL_DROP_SHOW_ENGINES
import io.github.lumiagg.gestureevo.utils.AccessibilityBlacklist
import io.github.lumiagg.gestureevo.utils.CurrentPackageProvider
import io.github.lumiagg.gestureevo.utils.DynamicColorUtils
import io.github.lumiagg.gestureevo.utils.RecentAppsRecorder
import io.github.lumiagg.gestureevo.utils.readKey
import io.github.lumiagg.gestureevo.utils.settingsStore
import io.github.lumiagg.gestureevo.utils.icon.IconHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume


class GestureService : AccessibilityService(), CoroutineScope {
    lateinit var job: Job

    // CoroutineScope implementation
    override val coroutineContext: CoroutineContext
        get() = Dispatchers.Default + job

    private var powerManager: PowerManager? = null
    private val gestureBroadcastReceiver = GestureBroadcastReceiver()
    var gestureManager: GestureManager? = null
        private set
    private var lastNightMode = Configuration.UI_MODE_NIGHT_UNDEFINED
    private var externalDropFloating: ExternalDropFloating? = null
    private var externalDropSettingsJob: Job? = null
    private var globalPressDragSource: GlobalPressDragSource? = null
    internal val xiaomiTranslationAutomation = XiaomiTranslationAutomation(this)

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        CurrentPackageProvider.onAccessibilityEvent(event)
        xiaomiTranslationAutomation.onWindowEvent(event)
        gestureManager?.onWindowStateChanged(event)
        globalPressDragSource?.onWindowEvent(event)
    }

    override fun onInterrupt() {
        gestureManager?.onAccessibilityInterrupted()
        globalPressDragSource?.cancel("accessibility_interrupted")
        xiaomiTranslationAutomation.cancel()
        AppLogger.event(
            LogModule.SERVICE, "accessibility_interrupted",
            LogLevel.WARN)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        AppLogger.event(
            LogModule.SERVICE, "accessibility_connected")
        AccessibilityBlacklist.start(this)
        CurrentPackageProvider.setService(this)
        initReceiver()
        launch(Dispatchers.Main) {
            delay(1000)
            gestureManager = GestureManager(this@GestureService, this)
            globalPressDragSource = GlobalPressDragSource(
                this@GestureService, this@GestureService,
                PressContentCapture(this@GestureService, this@GestureService::takeScreenshot),
            ) { externalDropFloating }.also { it.start() }
            observeExternalDropSettings()
            DynamicColorUtils.themeRevision.collect {
                gestureManager?.refreshOverlayThemes()
            }
        }
        launch(Dispatchers.IO) {
            DynamicColorUtils.captureColor(
                this@GestureService,
                this@GestureService
            )
            RecentAppsRecorder.initLauncherPackagesInDB(applicationContext)
        }
    }

    private fun observeExternalDropSettings() {
        data class DropSettings(val showTools: Boolean, val showEngines: Boolean, val position: String,
            val conversion: Boolean)
        externalDropSettingsJob?.cancel()
        externalDropSettingsJob = launch(Dispatchers.Main) {
            var previousSettings: DropSettings? = null
            settingsStore.data.map { preferences ->
                DropSettings(
                    preferences.readKey(KEY_EXTERNAL_DROP_ENABLED, true),
                    preferences.readKey(KEY_EXTERNAL_DROP_SHOW_ENGINES, true),
                    preferences.readKey(KEY_EXTERNAL_DROP_POSITION, EXTERNAL_DROP_POSITION_BOTTOM),
                    preferences.readKey(KEY_EXTERNAL_DROP_CONVERSION, false),
                )
            }.distinctUntilChanged().combine(DynamicColorUtils.themeRevision) { settings, _ ->
                settings
            }.collect { settings ->
                val (showTools, showEngines, position) = settings
                // Cold dynamic-color publication must not replace the panel mid-press.
                if (previousSettings == settings) {
                    while (globalPressDragSource?.isGestureActive == true) delay(50)
                }
                previousSettings = settings
                globalPressDragSource?.cancel("panel_settings_rebuild")
                externalDropFloating?.destroy()
                externalDropFloating = if (showTools || showEngines) {
                    val decoder = DropImageDecoder(this@GestureService)
                    val dispatcher = DropContentDispatcher(
                        this@GestureService, decoder,
                        showTextPin = { PictureFloating.build(this@GestureService, it) },
                        showImagePin = { PictureFloating.build(this@GestureService, it) },
                    )
                    ExternalDropFloating(this@GestureService, this@GestureService, position, showTools, dispatcher,
                        DragContentConverter(this@GestureService, decoder)).also {
                        it.onSystemDragStarted = { globalPressDragSource?.onSystemDragStarted() }
                        it.onSystemDragEnded = { globalPressDragSource?.onSystemDragEnded() }
                        it.start()
                    }
                } else null
            }
        }
    }

    private fun initReceiver() {
        val filter = IntentFilter()
        filter.addAction(Intent.ACTION_SCREEN_OFF)
        filter.addAction(Intent.ACTION_SCREEN_ON)
        filter.addAction(Intent.ACTION_USER_PRESENT)
        filter.addAction(Intent.ACTION_CONFIGURATION_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(gestureBroadcastReceiver, filter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(gestureBroadcastReceiver, filter)
        }
        gestureBroadcastReceiver.isReceiverRegistered = true
    }

    override fun onCreate() {
        super.onCreate()
        job = Job()

        setTheme(com.google.android.material.R.style.Theme_Material3_DayNight)
        lastNightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        launch {
            IconHelper.initIconConfig(applicationContext)
        }
    }

    override fun onDestroy() {
        xiaomiTranslationAutomation.cancel()
        AppLogger.event(
            LogModule.SERVICE, "accessibility_destroyed",
            LogLevel.WARN)
        globalPressDragSource?.close()
        globalPressDragSource = null
        externalDropSettingsJob?.cancel()
        externalDropSettingsJob = null
        externalDropFloating?.destroy()
        externalDropFloating = null
        super.onDestroy()
        gestureManager?.destroy()
        gestureManager = null
        if (gestureBroadcastReceiver.isReceiverRegistered) {
            unregisterReceiver(gestureBroadcastReceiver)
        }
        CurrentPackageProvider.clearService()
        AccessibilityBlacklist.stop()
        io.github.lumiagg.gestureevo.pin.PinDragCancelOverlay.hide(notify = false)
        job.cancel()
    }

    suspend fun setActionViewTouchEnabled(enabled: Boolean) = withContext(Dispatchers.Main) {
        gestureManager?.setActionViewTouchEnabled(enabled)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        globalPressDragSource?.cancel("configuration_changed")
        val nightMode = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (nightMode != lastNightMode) {
            lastNightMode = nightMode
            // Day/night flips are theme revisions too: overlays built on stale themed
            // contexts (e.g. the external drop panel) must be recreated.
            DynamicColorUtils.notifySystemThemeChanged(createConfigurationContext(newConfig))
        }
        super.onConfigurationChanged(newConfig)
        gestureManager?.onConfigurationChanged(newConfig)
        externalDropFloating?.onConfigurationChanged()
    }

    private val takeCaptureService: ExecutorService =
        ThreadPoolExecutor(1, 2, 30, TimeUnit.SECONDS, ArrayBlockingQueue(10))

    suspend fun takeScreenshot(): Bitmap? =
        withTimeoutOrNull(3500L) {
            suspendCancellableCoroutine { continuation ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    takeScreenshot(0, takeCaptureService, object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            if (!continuation.isActive) {
                                screenshot.hardwareBuffer.close()
                                return
                            }
                            val bitmap = runCatching {
                                var hardwareBitmap: Bitmap? = null
                                try {
                                    hardwareBitmap = Bitmap.wrapHardwareBuffer(
                                        screenshot.hardwareBuffer,
                                        screenshot.colorSpace
                                    )
                                    hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, true)
                                } finally {
                                    hardwareBitmap?.recycle()
                                    screenshot.hardwareBuffer.close()
                                }
                            }.onFailure {
                                AppLogger.event(
                                    LogModule.SERVICE, "screenshot_failed",
                                    LogLevel.ERROR, error = it)
                            }.getOrNull()
                            if (bitmap != null) {
                                Log.d(TAG, "takeScreenshot success")
                            } else {
                                Log.d(TAG, "takeScreenshot onFailure: bitmap is null")
                            }
                            continuation.resume(bitmap) { bitmap?.recycle() }
                        }

                        override fun onFailure(errorCode: Int) {
                            if (!continuation.isActive) return
                            Log.d(TAG, "takeScreenshot onFailure: $errorCode")
                            continuation.resume(null) {}
                        }
                    })
                } else {
                    if (continuation.isActive) {
                        continuation.resume(null) {}
                    }
                }
            }
        }.also {
            if (it == null) {
                Log.d(TAG, "takeScreenshot timeout or null")
            }
        }

    suspend fun takeManagedScreenshot(): ManagedBitmap? =
        takeScreenshot()?.let(ManagedBitmap::from)

    suspend fun performClickAsync(
        x: Float,
        y: Float,
        duration: Long = 100L,
        clickCount: Int = 1,
    ): Boolean {
        if (!x.isFinite() || !y.isFinite() || x < 0 || y < 0 || duration <= 0 || clickCount !in 1..2) {
            Log.d(TAG, "Click cancelled: invalid gesture parameters")
            return false
        }

        val clickPath = Path().apply {
            moveTo(x, y)
        }

        val gestureBuilder = GestureDescription.Builder()
        // Non-overlapping strokes keep a double tap in one accepted gesture, not two races.
        repeat(clickCount) { index ->
            gestureBuilder.addStroke(GestureDescription.StrokeDescription(
                clickPath, index * (duration + 80L), duration,
            ))
        }
        Log.d(TAG, "performClickAsync: start click")
        return dispatchGestureAsync(gestureBuilder.build(), "click")
    }

    suspend fun performSwipeAsync(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        duration: Long = 600L,
        holdDuration: Long = 0L,
        useDecelerationCurve: Boolean = true,
    ): Boolean {
        if (startX < 0 || startY < 0 || endX < 0 || endY < 0) {
            Log.d(TAG, "Swipe cancelled: negative position")
            return false
        }

        val swipePath = if (useDecelerationCurve) {
            createDecelerationPath(startX, startY, endX, endY)
        } else {
            Path().apply {
                moveTo(startX, startY)
                lineTo(endX, endY)
            }
        }

        // If hold duration is needed, use willContinue param of StrokeDescription
        val gesture = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            GestureDescription.StrokeDescription(swipePath, 0, duration, holdDuration > 0)
        } else {
            GestureDescription.StrokeDescription(swipePath, 0, duration)
        }

        val gestureBuilder = GestureDescription.Builder().apply {
            addStroke(gesture)

            // If hold duration is specified, append a stationary stroke
            if (holdDuration > 0) {
                val holdPath = Path().apply {
                    moveTo(endX, endY)
                    lineTo(endX, endY)  // Stay stationary at end position
                }
                val holdStroke = GestureDescription.StrokeDescription(
                    holdPath,
                    duration,  // Start after swipe duration
                    holdDuration
                )
                addStroke(holdStroke)
            }
        }

        Log.d(
            TAG,
            "performSwipeAsync: start swipe from ($startX,$startY) to ($endX,$endY), duration=${duration}ms, hold=${holdDuration}ms"
        )

        return dispatchGestureAsync(gestureBuilder.build(), "swipe")
    }

    private suspend fun dispatchGestureAsync(gesture: GestureDescription, gestureType: String): Boolean =
        suspendCancellableCoroutine { continuation ->
            if (!continuation.isActive) return@suspendCancellableCoroutine
            if (AccessibilityBlacklist.isGestureBlocked(CurrentPackageProvider.currentPackageFlow.value, gestureType)) {
                continuation.resume(false)
                return@suspendCancellableCoroutine
            }

            val callback = object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (continuation.isActive) continuation.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (continuation.isActive) continuation.resume(false)
                }
            }
            val accepted = try {
                dispatchGesture(gesture, callback, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                AppLogger.event(
                    LogModule.SERVICE, "gesture_dispatch_failed", LogLevel.WARN,
                    fields = mapOf("type" to gestureType), error = e,
                )
                false
            }
            if (!accepted && continuation.isActive) continuation.resume(false)
        }

    /**
     * Creates a swipe path with deceleration effect.
     * Simulates natural finger deceleration using a cubic Bezier curve.
     */
    private fun createDecelerationPath(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float
    ): Path {
        return Path().apply {
            moveTo(startX, startY)

            // Calculate control points to create deceleration curve
            // Create cubic Bezier curve using two control points
            val deltaX = endX - startX
            val deltaY = endY - startY

            // First control point: near start, sets higher initial speed
            val cp1X = startX + deltaX * 0.2f
            val cp1Y = startY + deltaY * 0.2f

            // Second control point: near end, sets deceleration effect
            val cp2X = startX + deltaX * 0.7f
            val cp2Y = startY + deltaY * 0.7f

            cubicTo(cp1X, cp1Y, cp2X, cp2Y, endX, endY)
        }
    }


    private inner class GestureBroadcastReceiver : BroadcastReceiver() {
        var isReceiverRegistered = false
        override fun onReceive(context: Context, intent: Intent) {
            Log.d(TAG, "onReceive: ${intent.action}")
            globalPressDragSource?.onScreenChanged()
            when (intent.action) {

                Intent.ACTION_USER_PRESENT -> {
                    gestureManager?.activeSomeFloating()
                }

                Intent.ACTION_SCREEN_OFF -> {
                    if (powerManager == null) {
                        powerManager = getSystemService(POWER_SERVICE) as PowerManager
                    }
                    // This broadcast may arrive after ACTION_USER_PRESENT, leading to deadlock
                    if (powerManager?.isInteractive == true) {
                        return
                    }
                    gestureManager?.inactiveAllFloating()
                }
            }
        }
    }


    companion object {
        private const val TAG = "GestureService"

    }
}
