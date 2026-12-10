package dev.placeholder.running.map

import dev.placeholder.running.core.location.Clock
import dev.placeholder.running.core.location.GpsReadiness
import dev.placeholder.running.core.location.GpsSwitch
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.location.LocationSource
import dev.placeholder.running.core.location.SatelliteSource
import dev.placeholder.running.core.location.SatelliteStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The "still looking for satellites" hint on the map (a test phone needed 3 min indoors). */
@OptIn(ExperimentalCoroutinesApi::class)
class MapViewModelSlowGpsTest {
    private val dispatcher = StandardTestDispatcher()
    private val fixes = MutableSharedFlow<LocationFix>()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = MapViewModel(
        locationSource = object : LocationSource { override val fixes = this@MapViewModelSlowGpsTest.fixes },
        satelliteSource = object : SatelliteSource { override val status = flowOf(SatelliteStatus(6, 0)) },
        gpsSwitch = object : GpsSwitch { override val isEnabled = flowOf(true) },
        clock = Clock { dispatcher.scheduler.currentTime },
    )

    @Test
    fun hintAfter30sWithoutAFixAndGoneOnceReady() = runTest(dispatcher) {
        val vm = viewModel()
        val collector = launch { vm.gps.collect {} }
        advanceTimeBy(20_000)
        assertEquals(GpsReadiness.Searching, vm.gps.value.readiness)
        assertFalse(vm.gps.value.slow)
        advanceTimeBy(11_000)
        assertTrue(vm.gps.value.slow)
        fixes.emit(LocationFix(52.47, 13.40, 4f, dispatcher.scheduler.currentTime))
        runCurrent()
        assertEquals(GpsReadiness.Ready, vm.gps.value.readiness)
        assertFalse(vm.gps.value.slow)
        collector.cancel()
    }
}
