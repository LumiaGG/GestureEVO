package io.github.lumiagg.gestureevo.press

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import io.github.lumiagg.gestureevo.drop.TouchInputSource
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.utils.readKey
import io.github.lumiagg.gestureevo.utils.settingsStore
import io.github.lumiagg.gestureevo.utils.shizuku.ShizukuServiceHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Press-to-BigBang trigger policy.
 *
 * Subscribes to the app-wide kernel touch stream only while its own switch is on. The stream
 * itself is shared with long-press drag ([io.github.lumiagg.gestureevo.drop.GlobalPressDragSource]),
 * so this class owns no Shizuku connection, parser or command relay.
 */
class PressController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val input: TouchInputSource,
) {
    /** Fired for every accepted press, on the main thread, with screen pixels. */
    var onPressRequested: (x: Int, y: Int) -> Unit = { _, _ -> }

    /** The host vetoes presses while another overlay or guide-owned interaction is active. */
    @Volatile
    var interactionAllowed: () -> Boolean = { true }

    /** A press that slipped through just before the unlock broadcast opened a sheet by mistake. */
    var onUnlockPressDiscarded: () -> Unit = {}

    sealed interface Status {
        data object Stopped : Status
        data object Starting : Status
        data object Listening : Status
        data class Unavailable(val reason: String) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Stopped)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val detector = PressDetector()
    private val powerManager: PowerManager? = context.getSystemService(PowerManager::class.java)
    private val keyguardManager: KeyguardManager? = context.getSystemService(KeyguardManager::class.java)
    private var settingsJob: Job? = null

    @Volatile private var enabled = false
    @Volatile private var exclusiveGesture = false
    @Volatile private var unlockedAtMs = 0L
    @Volatile private var gestureDownAtMs = 0L
    @Volatile private var lastPressAtMs = 0L

    private val listener = object : TouchInputSource.Listener {
        override fun onPointer(event: TouchInputSource.PointerEvent) = handleEvent(event)

        override fun onUnavailable() {
            if (enabled) _status.value = Status.Unavailable(context.getString(R.string.press_status_unavailable))
        }

        override fun onDisconnected() {
            if (enabled) _status.value = Status.Unavailable(context.getString(R.string.press_status_disconnected))
        }

        override fun onStatus(status: TouchInputSource.Status) {
            if (!enabled) return
            _status.value = when (status) {
                TouchInputSource.Status.Connecting -> Status.Starting
                TouchInputSource.Status.Ready -> Status.Listening
                TouchInputSource.Status.Unavailable -> Status.Unavailable(context.getString(R.string.press_status_unavailable))
                TouchInputSource.Status.Stopped -> Status.Stopped
            }
        }
    }

    /** Starts following the feature switch and thresholds. Safe to call more than once. */
    fun start() {
        if (settingsJob?.isActive == true) return
        settingsJob = scope.launch(Dispatchers.Main) {
            context.settingsStore.data.map { prefs ->
                Settings(
                    enabled = prefs.readKey(KEY_ENABLED, false),
                    exclusive = prefs.readKey(KEY_EXCLUSIVE, false),
                    pressure = prefs.readKey(KEY_PRESSURE_THRESHOLD, PressConfig().pressureThreshold),
                    major = prefs.readKey(KEY_MAJOR_THRESHOLD, PressConfig().majorThreshold),
                    confirmFrames = prefs.readKey(KEY_CONFIRM_FRAMES, PressConfig().confirmFrames),
                )
            }.distinctUntilChanged().collect(::apply)
        }
    }

    /** Stops following settings and leaves the shared hub; called when the service dies. */
    fun close() {
        settingsJob?.cancel()
        settingsJob = null
        enabled = false
        input.unsubscribe(SUBSCRIBER)
        detector.reset()
        _status.value = Status.Stopped
    }

    private fun apply(settings: Settings) {
        detector.updateConfig(
            PressConfig(
                pressureThreshold = settings.pressure.coerceIn(1, 100),
                majorThreshold = settings.major.coerceIn(1, 100),
                confirmFrames = settings.confirmFrames.coerceIn(1, 12),
            ),
        )
        exclusiveGesture = settings.exclusive
        enabled = settings.enabled
        if (settings.enabled) {
            input.subscribe(SUBSCRIBER, listener)
        } else {
            input.unsubscribe(SUBSCRIBER)
            detector.reset()
            _status.value = Status.Stopped
        }
    }

    private fun handleEvent(event: TouchInputSource.PointerEvent) {
        if (!enabled) return
        if (event.action == MotionEvent.ACTION_DOWN) gestureDownAtMs = System.currentTimeMillis()
        val outcome = detector.onEvent(
            action = event.action,
            x = event.x,
            y = event.y,
            pressure = event.pressure,
            touchMajor = event.touchMajor,
            pointerCount = event.pointerCount,
            timeUptimeMs = event.eventTime,
        )
        if (outcome is PressOutcome.Fired) handleFired(outcome)
    }

    private fun handleFired(fired: PressOutcome.Fired) {
        if (powerManager?.isInteractive != true) return
        if (keyguardManager?.isKeyguardLocked == true) return
        // The unlocking thumb is still on the glass when ACTION_USER_PRESENT arrives, so a
        // gesture that started before the unlock must not count as a deliberate press.
        val now = System.currentTimeMillis()
        if (unlockedAtMs > 0L && now - unlockedAtMs in 0..UNLOCK_GRACE_MS &&
            gestureDownAtMs > 0L && gestureDownAtMs < unlockedAtMs
        ) return
        if (!interactionAllowed()) return
        if (exclusiveGesture) cancelActiveGesture(fired.x, fired.y)
        lastPressAtMs = now
        onPressRequested(fired.x, fired.y)
    }

    /**
     * Ends the gesture the app is holding so its own long press cannot fire alongside ours.
     * The injected DOWN+CANCEL needs the shell uid, so it runs in the Shizuku user service.
     */
    private fun cancelActiveGesture(x: Int, y: Int) {
        scope.launch(Dispatchers.IO) {
            try {
                val service = withTimeout(SERVICE_TIMEOUT_MS) { ShizukuServiceHelper.awaitService() }
                val nowUptime = SystemClock.uptimeMillis()
                val downUptime = if (gestureDownAtMs > 0L) {
                    (nowUptime - (System.currentTimeMillis() - gestureDownAtMs)).coerceAtLeast(0L)
                } else 0L
                if (!service.injectGestureCancel(x.toFloat(), y.toFloat(), downUptime)) {
                    Log.w(TAG, "injectGestureCancel was refused")
                }
            } catch (_: TimeoutCancellationException) {
                Log.w(TAG, "Shizuku user service not available for gesture cancellation")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "cancel gesture failed: ${error.message}")
            }
        }
    }

    /** Called on ACTION_USER_PRESENT. Presses that started before it are the unlock itself. */
    fun noteUnlocked() {
        val now = System.currentTimeMillis()
        unlockedAtMs = now
        if (lastPressAtMs > 0L && now - lastPressAtMs in 0..UNLOCK_RETRACT_MS) {
            onUnlockPressDiscarded()
        }
    }

    private data class Settings(
        val enabled: Boolean,
        val exclusive: Boolean,
        val pressure: Int,
        val major: Int,
        val confirmFrames: Int,
    )

    companion object {
        private const val TAG = "PressController"
        private const val SUBSCRIBER = "press-bigbang"
        private const val SERVICE_TIMEOUT_MS = 2_000L
        private const val UNLOCK_GRACE_MS = 3_000L
        private const val UNLOCK_RETRACT_MS = 2_000L

        const val KEY_ENABLED = "press_bigbang_enabled"
        const val KEY_EXCLUSIVE = "press_exclusive_gesture"
        const val KEY_PRESSURE_THRESHOLD = "press_pressure_threshold"
        const val KEY_MAJOR_THRESHOLD = "press_major_threshold"
        const val KEY_CONFIRM_FRAMES = "press_confirm_frames"
    }
}
