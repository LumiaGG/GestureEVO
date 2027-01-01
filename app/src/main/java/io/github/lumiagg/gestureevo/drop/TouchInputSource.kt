package io.github.lumiagg.gestureevo.drop

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import io.github.lumiagg.gestureevo.ITouchInterruptionGuard
import io.github.lumiagg.gestureevo.utils.process.ProcessOutputLines
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * One privileged kernel touch stream for the whole app.
 *
 * The stream is opened while at least one feature is subscribed and closed when the last
 * subscriber leaves. Both the long-press drag ([GlobalPressDragSource]) and press-to-BigBang
 * subscribe here, so they share one Shizuku connection, one `getevent` process and one evdev
 * parser instead of competing for the touch panel.
 */
internal class TouchInputSource(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    /** One parsed primary-pointer frame, mapped to screen pixels. */
    data class PointerEvent(
        val action: Int,
        val x: Float,
        val y: Float,
        /** Event time on the uptime clock, as reported by `getevent`. */
        val eventTime: Long,
        /** Raw ABS_MT_PRESSURE value in driver units (0 when the panel reports none). */
        val pressure: Int,
        /** Raw ABS_MT_TOUCH_MAJOR value in driver units. */
        val touchMajor: Int,
        /** Contacts still down, including ignored secondary fingers. */
        val pointerCount: Int,
    )

    enum class Status { Connecting, Ready, Unavailable, Stopped }

    interface Listener {
        fun onPointer(event: PointerEvent)
        /** The stream ended; the hub retries on its own after a short delay. */
        fun onDisconnected() {}
        /** Called once per outage, after the first failed (re)connect. */
        fun onUnavailable() {}
        fun onStatus(status: Status) {}
    }

    private class Run {
        var job: Job? = null
        @Volatile var cancelled = false
        @Volatile var ready = false
        @Volatile var connection: ShizukuTouchConnection? = null
    }

    private val listeners = LinkedHashMap<Any, Listener>()
    private var run: Run? = null

    /** Registers [listener]; opens the stream when this is the first subscriber. Main thread. */
    fun subscribe(key: Any, listener: Listener) {
        synchronized(this) {
            listeners[key] = listener
            if (run == null) {
                val started = Run()
                run = started
                started.job = scope.launch(Dispatchers.IO) { connectLoop(started) }
            } else {
                val current = run
                if (current != null) scope.launch(Dispatchers.Main) {
                    val subscribed = synchronized(this@TouchInputSource) { listeners[key] === listener }
                    if (!current.cancelled && subscribed) {
                        listener.onStatus(if (current.ready) Status.Ready else Status.Connecting)
                    }
                }
            }
        }
    }

    /** Removes [listener]; closes the stream when nobody else needs it. Main thread. */
    fun unsubscribe(key: Any) {
        synchronized(this) {
            if (listeners.remove(key) == null) return
            if (listeners.isNotEmpty()) return
            val stopped = run ?: return
            run = null
            stopped.cancelled = true
            stopped.job?.cancel()
            val connection = stopped.connection
            stopped.connection = null
            scope.launch(NonCancellable + Dispatchers.IO) { runCatching { connection?.close() } }
        }
    }

    suspend fun interruptSourceTouch(
        sourcePackage: String, x: Float, y: Float, displayId: Int,
        deadlineUptimeMs: Long, guard: ITouchInterruptionGuard,
    ): Boolean {
        val current = synchronized(this) { run } ?: return false
        if (current.cancelled) return false
        val connection = current.connection ?: return false
        return connection.interrupt(sourcePackage, x, y, displayId, deadlineUptimeMs, guard)
    }

    private suspend fun connectLoop(r: Run) {
        notifyStatus(r, Status.Connecting)
        var reportedFailure = false
        while (scope.isActive && !r.cancelled) {
            try {
                val connection = ShizukuTouchConnection()
                val cancelled = synchronized(this) {
                    if (r.cancelled) {
                        true
                    } else {
                        r.connection = connection
                        false
                    }
                }
                if (cancelled) {
                    runCatching { connection.close() }
                    return
                }
                val ready = AtomicBoolean()
                val deadline = scope.launch(Dispatchers.IO) {
                    delay(10_000)
                    if (!ready.get() && r.connection === connection) runCatching { connection.close() }
                }
                try {
                    if (r.cancelled) break
                    val pipe = connection.open()
                    if (r.cancelled || !scope.isActive) { pipe.close(); break }
                    val manager = context.getSystemService(WindowManager::class.java)
                    var device: TouchInputProtocol.Device? = null
                    var eventTime = 0L
                    val pendingFrames = AtomicInteger()
                    val parser = EvdevTouchParser { action, x, y, touchMajor, _, _, pressure, pointers ->
                        val metrics = DisplayMetrics()
                        @Suppress("DEPRECATION")
                        manager.defaultDisplay.getRealMetrics(metrics)
                        @Suppress("DEPRECATION")
                        val point = TouchInputProtocol.map(
                            x, y, checkNotNull(device), metrics.widthPixels, metrics.heightPixels,
                            manager.defaultDisplay.rotation,
                        )
                        val event = PointerEvent(action, point[0], point[1], eventTime, pressure, touchMajor, pointers)
                        check(pendingFrames.incrementAndGet() <= 64) { "Touch delivery queue exceeded its budget" }
                        scope.launch(Dispatchers.Main) {
                            try {
                                if (!r.cancelled && r.connection === connection) deliver(event)
                            } finally {
                                pendingFrames.decrementAndGet()
                            }
                        }
                    }
                    ParcelFileDescriptor.AutoCloseInputStream(pipe).use { input ->
                        ProcessOutputLines.read(input, maxLength = 512, onDiscard = {
                            throw IllegalStateException("Oversized input frame")
                        }) { line ->
                            if (r.cancelled || !scope.isActive) return@read false
                            if (!ready.get()) {
                                val header = line.split(' ')
                                check(header.size == 5 && header[0] == "EVO_TOUCH") { "Touch stream not ready" }
                                device = TouchInputProtocol.Device("", header[1].toInt(), header[2].toInt(), header[3].toInt(), header[4].toInt())
                                check(device!!.maxX > device!!.minX && device!!.maxY > device!!.minY)
                                ready.set(true)
                                r.ready = true
                                deadline.cancel()
                                reportedFailure = false
                                notifyStatus(r, Status.Ready)
                            } else {
                                val timestamp = TouchInputProtocol.eventTime(line, SystemClock.uptimeMillis())
                                if (timestamp == null) {
                                    parser.cancel()
                                } else {
                                    eventTime = timestamp
                                    TouchInputProtocol.event(line)?.let { values ->
                                        if (values[0] == 0 && values[1] == 3) throw IllegalStateException("Input frames lost")
                                        parser.consume(values[0], values[1], values[2])
                                    }
                                }
                            }
                            true
                        }
                    }
                    if (!r.cancelled) throw IllegalStateException("Touch stream ended unexpectedly")
                } finally {
                    deadline.cancel()
                    runCatching { connection.close() }
                    synchronized(this) { if (r.connection === connection) r.connection = null }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("EVO-Press", "Touch input unavailable", error)
                if (!r.cancelled) {
                    notifyStatus(r, Status.Unavailable)
                    if (!reportedFailure) {
                        reportedFailure = true
                        notifyFailure(r)
                    }
                }
            } finally {
                r.ready = false
                if (!r.cancelled) notifyDisconnected(r)
            }
            if (!r.cancelled) delay(3000)
        }
    }

    private fun deliver(event: PointerEvent) {
        val snapshot = synchronized(this) { listeners.values.toList() }
        for (listener in snapshot) {
            runCatching { listener.onPointer(event) }.onFailure { Log.w("EVO-Press", "touch listener failed", it) }
        }
    }

    private fun notifyStatus(r: Run, status: Status) {
        scope.launch(Dispatchers.Main) {
            if (r.cancelled) return@launch
            synchronized(this@TouchInputSource) { listeners.values.toList() }.forEach { listener ->
                runCatching { listener.onStatus(status) }
            }
        }
    }

    private fun notifyFailure(r: Run) {
        scope.launch(Dispatchers.Main) {
            if (r.cancelled) return@launch
            synchronized(this@TouchInputSource) { listeners.values.toList() }.forEach { listener ->
                runCatching { listener.onUnavailable() }
            }
        }
    }

    private fun notifyDisconnected(r: Run) {
        scope.launch(Dispatchers.Main) {
            if (r.cancelled) return@launch
            synchronized(this@TouchInputSource) { listeners.values.toList() }.forEach { listener ->
                runCatching { listener.onDisconnected() }
            }
        }
    }
}
