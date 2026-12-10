package dev.placeholder.running.core.heartrate

import dev.placeholder.running.core.analysis.RunAnalysis
import dev.placeholder.running.core.location.Clock
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.recording.RecordingEngine
import dev.placeholder.running.core.recording.TrackPoint
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartRateMeasurementTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    @Test
    fun eightAndSixteenBitValues() {
        assertEquals(72, HeartRateMeasurement.parse(bytes(0x00, 72)))
        assertEquals(200, HeartRateMeasurement.parse(bytes(0x00, 200))) // unsigned byte
        assertEquals(180, HeartRateMeasurement.parse(bytes(0x01, 180, 0))) // UINT16, little-endian
        assertEquals(150, HeartRateMeasurement.parse(bytes(0x11, 150, 0, 0x20, 0x03))) // RR interval present: ignored
    }

    @Test
    fun noSkinContactShortOrImplausibleGivesNothing() {
        assertNull("contact supported, not detected", HeartRateMeasurement.parse(bytes(0x04, 0)))
        assertEquals(140, HeartRateMeasurement.parse(bytes(0x06, 140))) // supported and detected
        assertNull(HeartRateMeasurement.parse(bytes(0x00)))
        assertNull(HeartRateMeasurement.parse(bytes(0x01, 80)))
        assertNull(HeartRateMeasurement.parse(bytes(0x00, 0)))
        assertNull(HeartRateMeasurement.parse(bytes(0x01, 0x2C, 0x01))) // 300 bpm
    }

    @Test
    fun uuidsUseTheBluetoothBase() {
        assertEquals("0000180d-0000-1000-8000-00805f9b34fb", HeartRateMeasurement.uuid(HeartRateMeasurement.SERVICE))
        assertEquals("00002a37-0000-1000-8000-00805f9b34fb", HeartRateMeasurement.uuid(HeartRateMeasurement.MEASUREMENT))
    }
}

class HeartRateZonesTest {
    @Test
    fun zonesFromMaxHeartRate() {
        assertEquals(listOf(95, 114, 133, 152, 171), HeartRateZones.bounds(190))
        assertEquals(0, HeartRateZones.zoneOf(90, 190))
        assertEquals(1, HeartRateZones.zoneOf(95, 190))
        assertEquals(3, HeartRateZones.zoneOf(140, 190))
        assertEquals(5, HeartRateZones.zoneOf(185, 190))
    }

    @Test
    fun timeInZonesSkipsDropouts() {
        val samples = listOf(0L to 120, 1_000L to 120, 2_000L to 160, 3_000L to 160, 60_000L to 160, 61_000L to 100)
        val t = HeartRateZones.timeInZones(samples, 190)
        assertArrayEquals(longArrayOf(0, 0, 2_000, 0, 2_000, 0), t) // 57 s gap left out
    }
}

class HeartRateRecordingTest {
    private var now = 1_700_000_000_000L
    private val clock = object : Clock {
        override fun nowMillis() = now
        override fun elapsedMillis() = now
    }

    private fun fix(m: Double) = LocationFix(52.47 + m / 111_195.0, 13.40, 4f, now)

    @Test
    fun pointsGetFreshReadingsOnlyAndTheAverageIsTimeWeighted() {
        val engine = RecordingEngine(clock)
        val points = mutableListOf<TrackPoint>()
        for (i in 0..120) {
            now += 1000
            if (i < 60) engine.onHeartRate(HeartRateSample(if (i < 30) 120 else 150, now))
            points += engine.onFix(fix(i * 3.0))
        }
        assertEquals(null, engine.snapshot().heartRateBpm) // last reading 61 s old: a dropout
        assertTrue(points.first().heartRateBpm != null)
        assertNull("after the dropout", points.last().heartRateBpm)
        val a = RunAnalysis.of(points)
        assertEquals(135.0, a.averageHeartRateBpm!!, 3.0)
        assertTrue(a.heartRate.isNotEmpty())
    }

    @Test
    fun noDeviceNoHeartRate() {
        val engine = RecordingEngine(clock)
        val points = (0..30).flatMap { now += 1000; engine.onFix(fix(it * 3.0)) }
        assertTrue(points.all { it.heartRateBpm == null })
        assertNull(RunAnalysis.of(points).averageHeartRateBpm)
    }

    @Test
    fun simulatedStrapWarmsUpWithinPlausibleRange() = runBlocking {
        val source = FakeHeartRateSource(clock, periodMillis = 0)
        val readings = source.samples.take(5).toList()
        assertTrue(readings.all { it.bpm in 85..160 })
    }
}

class HeartRateAlertTest {
    /** Seconds at which the alert fires for a bpm per second. */
    private fun fires(alert: HeartRateAlert, bpm: (Int) -> Int?, seconds: Int) =
        (0..seconds).filter { alert.onSample(bpm(it), it * 1000L) }

    @Test
    fun firesAfter30sAboveAndRepeatsEvery3MinAtMost() {
        assertEquals(listOf(30, 210, 390), fires(HeartRateAlert(160), { 165 }, 400))
    }

    @Test
    fun aDipBelowRestartsTheWaitAndDropoutsNeverFire() {
        assertEquals(listOf(45), fires(HeartRateAlert(160), { if (it == 14) 150 else 165 }, 100))
        assertEquals(emptyList<Int>(), fires(HeartRateAlert(160), { null }, 100))
        assertEquals(emptyList<Int>(), fires(HeartRateAlert(160), { 160 }, 100)) // at the limit is fine
    }

    @Test
    fun aboveZoneMeansFromTheNextZonesLowerBound() {
        assertEquals(151, HeartRateAlert.limitAboveZone(3, 190)) // zone 4 starts at 152
        assertEquals(170, HeartRateAlert.limitAboveZone(4, 190))
    }
}

class HeartRateDriftTest {
    /** 40 min at 3 m/s, one sample per 10 s, with heart rate from [bpm] (minute → bpm). */
    private fun run(minutes: Int = 40, bpm: (Double) -> Int) = (0..minutes * 6).map { k ->
        val t = k * 10_000L
        Triple(t, t / 1000.0 * 3.0, bpm(t / 60_000.0))
    }

    @Test
    fun steadyRunHasNoDriftAndRisingHeartRateHas() {
        assertEquals(0.0, HeartRateDrift.percent(run { 150 }, 40 * 60_000L)!!, 0.5)
        val rising = HeartRateDrift.percent(run { m -> if (m < 20) 145 else 160 }, 40 * 60_000L)!!
        assertEquals(10.3, rising, 1.0)
    }

    @Test
    fun shortOrPoorlyCoveredRunsGiveNothing() {
        assertNull(HeartRateDrift.percent(run(15) { 150 }, 15 * 60_000L))
        assertNull("heart rate on only half the run", HeartRateDrift.percent(run(20) { 150 }, 40 * 60_000L))
    }
}

class HeartRateCoachTest {
    private fun runV1(id: Long, drift: Double?, at: Long) = dev.placeholder.running.core.insight.RunSummaryV1.RunV1(
        id = id, startedAtMillis = at, title = null, distanceMeters = 8_000.0, movingTimeMillis = 2_700_000, elapsedTimeMillis = 2_700_000,
        averagePaceSecPerKm = 337.5, bestKmPaceSecPerKm = null, elevationGainMeters = null, elevationLossMeters = null,
        averageHeartRateBpm = 152.0, heartRateDriftPercent = drift,
    )

    @Test
    fun reviewMentionsHighDriftOnlyAsAReasonToTakeItEasy() = kotlinx.coroutines.runBlocking {
        val data = dev.placeholder.running.core.insight.RunSummaryV1(generatedAtMillis = 0, runs = listOf(runV1(1, 1.0, 0), runV1(2, 9.4, 86_400_000)), weeklyTotals = emptyList())
        val narrator = dev.placeholder.running.core.insight.RuleNarrator()
        val zone = java.time.ZoneId.of("Europe/Berlin")
        val high = narrator.insights(dev.placeholder.running.core.insight.InsightRequest.RunReview(2), data, zone)
        val note = high.insights.single { "heart rate rose" in it.text }
        assertTrue(note.text.contains("9 %") && note.text.contains("easy"))
        assertEquals(
            dev.placeholder.running.core.coach.OutputValidator.Result.Ok,
            dev.placeholder.running.core.coach.OutputValidator.validate(note.text, high.decision),
        )
        val low = narrator.insights(dev.placeholder.running.core.insight.InsightRequest.RunReview(1), data, zone)
        assertTrue(low.insights.none { "heart rate rose" in it.text })
    }
}
