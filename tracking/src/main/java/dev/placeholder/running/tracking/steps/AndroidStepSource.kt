package dev.placeholder.running.tracking.steps

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener2
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dev.placeholder.running.core.steps.StepReading
import dev.placeholder.running.core.steps.StepSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * The phone's step counter: Android's TYPE_STEP_COUNTER, which counts steps since the last
 * reboot in hardware, also while the processor sleeps, as long as a listener is registered
 * (Sensor reference, checked 2026-11-27). Registered only while a run's service collects it.
 * Without the sensor, or without ACTIVITY_RECOGNITION on Android 10+, it emits nothing.
 */
class AndroidStepSource(private val context: Context) : StepSource {
    /** The registered listener while [readings] is collected, for [flush]. */
    @Volatile private var active: Pair<SensorManager, SensorEventListener2>? = null

    @Volatile private var flushed: CompletableDeferred<Unit>? = null

    override val readings: Flow<StepReading>
        get() {
            val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return emptyFlow()
            val sensor = sensors.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return emptyFlow()
            if (!canCountSteps(context)) return emptyFlow()
            return callbackFlow {
                val listener = object : SensorEventListener2 {
                    override fun onSensorChanged(event: SensorEvent) {
                        // event.timestamp is nanoseconds since boot; the engine works in wall-clock time.
                        val ageMillis = (SystemClock.elapsedRealtimeNanos() - event.timestamp) / 1_000_000
                        val time = System.currentTimeMillis() - ageMillis.coerceAtLeast(0)
                        trySend(StepReading(event.values[0].toLong(), time))
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

                    // Called after every event batched at the time of flush() was delivered (SensorEventListener2).
                    override fun onFlushCompleted(sensor: Sensor?) {
                        flushed?.complete(Unit)
                    }
                }
                // Report latency 0: events as soon as they are available, not batched (SensorManager
                // reference, checked 2026-11-27). The counter itself may still lag up to 10 s.
                sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL, 0)
                active = sensors to listener
                awaitClose {
                    active = null
                    sensors.unregisterListener(listener)
                }
            }
        }

    override suspend fun flush(): Boolean {
        val (sensors, listener) = active ?: return false
        val done = CompletableDeferred<Unit>()
        flushed = done
        if (!sensors.flush(listener)) return false
        withTimeoutOrNull(FLUSH_TIMEOUT_MILLIS) { done.await() }
        return true
    }

    companion object {
        /** Stop never waits longer than this for the last steps. */
        const val FLUSH_TIMEOUT_MILLIS = 1_500L

        /** The phone has a step counter. */
        fun hasSensor(context: Context): Boolean =
            (context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null

        /** ACTIVITY_RECOGNITION is a runtime permission from Android 10 (API 29); before, none is needed. */
        fun canCountSteps(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
    }
}
