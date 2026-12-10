package dev.placeholder.running.tracking.location

import android.app.Application
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.core.heartrate.HeartRateSample
import dev.placeholder.running.core.location.Clock
import dev.placeholder.running.core.recording.RecordingConfig
import dev.placeholder.running.core.recording.RecordingEngine
import dev.placeholder.running.core.recording.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * R-04: a fix's time is put on the phone's clock, the clock the run's start and the heart-rate
 * readings use. Before, it was the GPS time: with the phone's clock set ahead (phone test,
 * 2026-12-10: about 70 s), every fix of the first minute counted as older than the start and was
 * dropped, and heart-rate readings never matched a fix.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class FixTimeTest {
    @Test
    fun aFixJustReceivedGetsThePhonesTimeEvenWhenTheClockIsAhead() {
        val phoneAheadBy = 120_000L
        val location = Location(LocationManager.GPS_PROVIDER).apply {
            latitude = 52.47
            longitude = 13.40
            time = System.currentTimeMillis() - phoneAheadBy // GPS time: two minutes behind the phone's clock
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() // received just now
        }
        val fix = location.toFix()
        val off = abs(fix.timeMillis - System.currentTimeMillis())
        assertTrue("the fix is $off ms off the phone's clock", off < 2_000)
    }

    /**
     * The whole chain on a virtual clock: the phone's clock 2 minutes ahead of GPS time, a run of
     * 40 s at 3 m/s with a strap at 150 bpm. With fix times from [toFix] nothing is lost and every
     * point has heart rate. The same fixes with their GPS times (the old way) lose everything.
     */
    @Test
    fun aRunWithThePhoneClockAheadKeepsItsStartAndItsHeartRate() {
        val phoneAheadBy = 120_000L
        var phone = 1_765_000_000_000L
        var elapsedNanos = 5_000_000_000_000L
        val clock = Clock { phone }
        val engine = RecordingEngine(clock, RecordingConfig())
        val oldWay = RecordingEngine(clock, RecordingConfig())
        val start = phone
        val kept = mutableListOf<TrackPoint>()
        val keptOldWay = mutableListOf<TrackPoint>()
        for (i in 1..40) {
            phone += 1_000
            elapsedNanos += 1_000_000_000
            val sample = HeartRateSample(150, phone) // the strap's readings carry the phone's time
            engine.onHeartRate(sample)
            oldWay.onHeartRate(sample)
            val location = Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 52.47 + i * 3.0 / 111_195.0
                longitude = 13.40
                accuracy = 4f
                speed = 3f
                time = phone - phoneAheadBy - 300 // taken 0.3 s ago, stamped with GPS time
                elapsedRealtimeNanos = elapsedNanos - 300_000_000
            }
            val fix = location.toFix(phone, elapsedNanos)
            kept += engine.onFix(fix)
            keptOldWay += oldWay.onFix(fix.copy(timeMillis = location.time))
        }
        assertTrue("first point ${kept.firstOrNull()?.fix?.timeMillis?.minus(start)} ms after the start", kept.first().fix.timeMillis - start <= 2_000)
        assertEquals(40, kept.size)
        assertEquals(List(40) { 150 }, kept.map { it.heartRateBpm })
        assertTrue("the old way should have lost the start", keptOldWay.isEmpty())
    }
}
