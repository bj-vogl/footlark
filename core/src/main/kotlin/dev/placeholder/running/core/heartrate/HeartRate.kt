package dev.placeholder.running.core.heartrate

import dev.placeholder.running.core.location.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/** One heart-rate reading. */
data class HeartRateSample(val bpm: Int, val timeMillis: Long)

/** A strap or watch (or the simulated one); emits while connected. */
interface HeartRateSource {
    val samples: Flow<HeartRateSample>

    companion object {
        val None = object : HeartRateSource {
            override val samples: Flow<HeartRateSample> = kotlinx.coroutines.flow.emptyFlow()
        }
    }
}

/**
 * The Heart Rate Measurement characteristic (0x2A37) of the standard Heart Rate service (0x180D).
 *
 * Verified 2026-11-25: bit 0 of the flags byte selects a UINT8 or UINT16
 * value starting at offset 1 (Android "Transfer BLE data" guide); UUIDs from Zephyr's uuid.h.
 * *Unverified* (the Bluetooth SIG pages refuse automated reads): flag bit 2 = sensor contact
 * supported, bit 1 = contact detected, UINT16 little-endian. Energy and RR intervals are not read.
 */
object HeartRateMeasurement {
    const val SERVICE = 0x180D
    const val MEASUREMENT = 0x2A37
    const val CLIENT_CONFIG = 0x2902

    /** Plausible human heart rates; anything else is a broken reading. */
    val PLAUSIBLE = 25..250

    /** The heart rate in bpm, or null if the packet is too short, implausible or the strap has no skin contact. */
    fun parse(value: ByteArray): Int? {
        if (value.size < 2) return null
        val flags = value[0].toInt() and 0xFF
        val contactSupported = flags and 0x04 != 0
        val contactDetected = flags and 0x02 != 0
        if (contactSupported && !contactDetected) return null
        val bpm = if (flags and 0x01 == 0) {
            value[1].toInt() and 0xFF
        } else {
            if (value.size < 3) return null
            (value[1].toInt() and 0xFF) or ((value[2].toInt() and 0xFF) shl 8)
        }
        return bpm.takeIf { it in PLAUSIBLE }
    }

    /** A 16-bit UUID in its full 128-bit form (Bluetooth base UUID). */
    fun uuid(short: Int): String = "0000%04x-0000-1000-8000-00805f9b34fb".format(short)
}

/**
 * Five zones as shares of the maximum heart rate (50–60, 60–70, 70–80, 80–90, 90–100 %), a common
 * convention (*heuristic*, not medical advice). Zone 0 = below 50 %.
 */
object HeartRateZones {
    val LOWER_BOUNDS = listOf(0.5, 0.6, 0.7, 0.8, 0.9)

    /** Default when the user has not set one: no age is asked, so a deliberately round guess. */
    const val DEFAULT_MAX_HR = 190

    fun zoneOf(bpm: Int, maxHr: Int): Int = LOWER_BOUNDS.indexOfLast { bpm >= it * maxHr } + 1

    /** Lower bpm of zones 1–5. */
    fun bounds(maxHr: Int): List<Int> = LOWER_BOUNDS.map { (it * maxHr).roundToInt() }

    /**
     * Time per zone (index 0–5) from (moving time ms, bpm) samples in order; each sample counts
     * until the next one, at most [MAX_GAP_MILLIS] (a dropout is not time in any zone).
     */
    fun timeInZones(samples: List<Pair<Long, Int>>, maxHr: Int): LongArray {
        val out = LongArray(6)
        for ((a, b) in samples.zipWithNext()) {
            val dt = b.first - a.first
            if (dt in 1..MAX_GAP_MILLIS) out[zoneOf(a.second, maxHr)] += dt
        }
        return out
    }

    const val MAX_GAP_MILLIS = 10_000L
}

/**
 * A simulated strap for the emulator and tests: one reading per second, rising from
 * 95 to about 150 bpm in the first minutes, then wandering ±8 bpm.
 */
class FakeHeartRateSource(private val clock: Clock, private val periodMillis: Long = 1_000) : HeartRateSource {
    override val samples: Flow<HeartRateSample> = flow {
        val start = clock.nowMillis()
        while (true) {
            val t = (clock.nowMillis() - start) / 1000.0
            val warmUp = 95 + 55 * (1 - kotlin.math.exp(-t / 120))
            emit(HeartRateSample((warmUp + 8 * sin(2 * PI * t / 90)).roundToInt(), clock.nowMillis()))
            delay(periodMillis)
        }
    }
}

/**
 * The optional zone beep: a hint to slow down when the heart rate
 * stays above [limitBpm] for [SUSTAINED_MILLIS], repeated at most every [REPEAT_MILLIS] while it
 * stays high. Never a target. Times are moving time, so pauses do not count.
 */
class HeartRateAlert(private val limitBpm: Int) {
    private var aboveSince: Long? = null
    private var lastAlert: Long? = null

    /** True when the cue should play now. */
    fun onSample(bpm: Int?, movingTimeMillis: Long): Boolean {
        if (bpm == null || bpm <= limitBpm) {
            aboveSince = null
            return false
        }
        val since = aboveSince ?: movingTimeMillis.also { aboveSince = it }
        if (movingTimeMillis - since < SUSTAINED_MILLIS) return false
        val last = lastAlert
        if (last != null && movingTimeMillis - last < REPEAT_MILLIS) return false
        lastAlert = movingTimeMillis
        return true
    }

    companion object {
        const val SUSTAINED_MILLIS = 30_000L
        const val REPEAT_MILLIS = 180_000L

        /** "Above zone N" means at or above the lower bound of zone N + 1. */
        fun limitAboveZone(zone: Int, maxHr: Int): Int = HeartRateZones.bounds(maxHr)[zone] - 1
    }
}

/**
 * Heart-rate drift ("aerobic decoupling"): heart rate per speed in the second half of the moving
 * time compared with the first half, in percent. Rising at the same pace is a common sign of
 * fatigue, heat or too little fluid (*heuristic*). Only for runs of at least
 * [MIN_MOVING_MILLIS] with heart rate on most of the way; otherwise null.
 */
object HeartRateDrift {
    const val MIN_MOVING_MILLIS = 20 * 60_000L

    /** [samples]: (moving time ms, moving distance m, bpm) in order. */
    fun percent(samples: List<Triple<Long, Double, Int>>, movingTimeMillis: Long): Double? {
        if (movingTimeMillis < MIN_MOVING_MILLIS || samples.size < 10) return null
        val covered = samples.last().first - samples.first().first
        if (covered < movingTimeMillis * 0.8) return null
        val mid = samples.first().first + covered / 2
        fun ratio(part: List<Triple<Long, Double, Int>>): Double? {
            if (part.size < 2) return null
            val dt = (part.last().first - part.first().first) / 1000.0
            val dd = part.last().second - part.first().second
            if (dt <= 0 || dd <= 0) return null
            return part.map { it.third }.average() / (dd / dt)
        }
        val first = ratio(samples.filter { it.first <= mid }) ?: return null
        val second = ratio(samples.filter { it.first >= mid }) ?: return null
        return (second / first - 1) * 100
    }
}
