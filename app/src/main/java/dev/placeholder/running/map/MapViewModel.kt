package dev.placeholder.running.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.placeholder.running.core.location.Clock
import dev.placeholder.running.core.location.GpsReadiness
import dev.placeholder.running.core.location.GpsReadinessRules
import dev.placeholder.running.core.location.GpsSwitch
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.location.LocationSource
import dev.placeholder.running.core.location.SatelliteSource
import dev.placeholder.running.core.location.SatelliteStatus
import dev.placeholder.running.core.location.SlowGpsHint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

data class GpsUiState(
    val readiness: GpsReadiness,
    val lastFix: LocationFix?,
    val satellites: SatelliteStatus,
    /** Searching for a while: show why it can take long ([SlowGpsHint]). */
    val slow: Boolean = false,
) {
    companion object {
        val Initial = GpsUiState(GpsReadiness.Searching, lastFix = null, satellites = SatelliteStatus(0, 0))
    }
}

class MapViewModel(
    locationSource: LocationSource,
    satelliteSource: SatelliteSource,
    gpsSwitch: GpsSwitch,
    private val clock: Clock = Clock.System,
) : ViewModel() {

    private val slowHint = SlowGpsHint()

    /** Re-evaluates readiness every second, so a lost fix turns into "Searching". */
    private val ticker: Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(TICK_MILLIS)
        }
    }

    /**
     * GPS runs only while the map is visible: collection stops 5 s after the screen goes away
     * (the delay keeps the GPS on through a screen rotation).
     */
    val gps: StateFlow<GpsUiState> = combine(
        gpsSwitch.isEnabled,
        locationSource.fixes.map<LocationFix, LocationFix?> { it }.onStart { emit(null) },
        satelliteSource.status.onStart { emit(SatelliteStatus(0, 0)) },
        ticker,
    ) { enabled, fix, satellites, _ ->
        val now = clock.nowMillis()
        val readiness = GpsReadinessRules.readiness(enabled, fix, now)
        GpsUiState(
            readiness = readiness,
            lastFix = fix,
            satellites = satellites,
            slow = slowHint.show(readiness, now),
        )
    }.onStart { slowHint.reset() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GpsUiState.Initial)

    private companion object {
        const val TICK_MILLIS = 1_000L
    }
}
