package dev.placeholder.running.core.location

import kotlinx.coroutines.flow.Flow

/**
 * Seam for positions. The Android implementation uses `LocationManager` with the GPS
 * provider; tests and emulator playback use fakes.
 * Collecting the flow starts the GPS; cancelling it stops the GPS.
 */
interface LocationSource {
    val fixes: Flow<LocationFix>
}

/** Seam for satellite status, used for the "GPS ready" indicator. */
interface SatelliteSource {
    val status: Flow<SatelliteStatus>
}

/** Whether the GPS provider is switched on in the system settings. */
interface GpsSwitch {
    val isEnabled: Flow<Boolean>
}

/** Seam for the current time, so time-dependent rules can be tested. */
fun interface Clock {
    fun nowMillis(): Long

    /**
     * Monotonic time for timers (interval phases): never jumps when the wall clock is changed.
     * Android: SystemClock.elapsedRealtime(), which keeps counting in deep sleep. Tests use the
     * virtual wall clock.
     */
    fun elapsedMillis(): Long = nowMillis()

    companion object {
        val System = Clock { java.lang.System.currentTimeMillis() }
    }
}
