package dev.placeholder.running.core.signals

/** One tone of a cue: a sine at [hz] for [ms], then [gapMs] of silence; [gain] 0..1 (quieter hints). */
data class Tone(val hz: Double, val ms: Int, val gapMs: Int = 70, val gain: Float = 1f)

/**
 * What a cue sounds and feels like. [vibration] are on/off timings in ms starting with "off"
 * (VibrationEffect.createWaveform), empty = no vibration.
 */
data class CuePattern(val tones: List<Tone>, val vibration: List<Long> = emptyList()) {
    val durationMs: Int get() = tones.sumOf { it.ms + it.gapMs }
}

/**
 * The fixed vocabulary. Every
 * cue has its own sound; vibrations only where the meaning matters without sound (intervals).
 * Pitches: A4 440, C5 523, D5 587, E5 659, G5 784, C6 1047, G6 1568; low 392, high 1175.
 */
object CuePatterns {
    private const val LOW = 392.0
    private const val MID = 659.0
    private const val HIGH = 1175.0
    private const val C5 = 523.0
    private const val E5 = 659.0
    private const val G5 = 784.0
    private const val C6 = 1047.0
    private const val G6 = 1568.0
    private const val BUZZ = 220.0
    private const val SLOW = 330.0
    private const val A4 = 440.0
    private const val D5 = 587.0

    private val SHORT_SHORT = listOf(0L, 120, 120, 120)

    fun of(cue: Cue): CuePattern = when (cue) {
        Cue.RUN_STARTED -> CuePattern(listOf(Tone(MID, 450)))
        Cue.PAUSED -> CuePattern(listOf(Tone(LOW, 160), Tone(LOW, 160)))
        Cue.RESUMED -> CuePattern(listOf(Tone(HIGH, 160), Tone(HIGH, 160)))
        Cue.AUTO_PAUSED -> CuePattern(listOf(Tone(LOW, 110, gain = 0.7f)))
        Cue.AUTO_RESUMED -> CuePattern(listOf(Tone(HIGH, 110, gain = 0.7f)))
        Cue.KM -> CuePattern(listOf(Tone(G5, 200)))
        Cue.FIVE_KM -> CuePattern(listOf(Tone(G5, 140), Tone(G5, 140), Tone(G5, 140)))
        // 2 rising beeps + 2 short vibrations = start running.
        Cue.INTERVAL_RUN -> CuePattern(listOf(Tone(C5, 180, 60), Tone(G5, 220)), SHORT_SHORT)
        // 2 falling beeps + 1 long vibration = start walking.
        Cue.INTERVAL_WALK -> CuePattern(listOf(Tone(G5, 180, 60), Tone(C5, 220)), listOf(0L, 600))
        // Three-note fanfare + 3 short vibrations (pattern 2, "completed"; 3 pulses so it differs from "run").
        Cue.COMPLETED -> CuePattern(
            listOf(Tone(C5, 140, 40), Tone(E5, 140, 40), Tone(G5, 140, 40), Tone(C6, 350)),
            listOf(0L, 120, 120, 120, 120, 120),
        )
        // Pattern 1: a short, bright rising chime above every other cue, with one short pulse.
        Cue.REACHED -> CuePattern(listOf(Tone(C6, 90, 30), Tone(G6, 240)), listOf(0L, 150))
        // Pattern 5: a low buzz below every other cue, two long pulses (one long pulse already means "walk").
        Cue.HEAD_HOME -> CuePattern(listOf(Tone(BUZZ, 650)), listOf(0L, 450, 150, 450))
        // Three quick low tones, no vibration: easy to tell from the walk signal (two falling) and pause (two low, longer).
        Cue.HEART_RATE_HIGH -> CuePattern(listOf(Tone(SLOW, 100, 60), Tone(SLOW, 100, 60), Tone(SLOW, 100)))
        // Decision 6: unlike the normal beeps, two long tones (no other cue has two), falling when
        // GPS is lost and rising when it is back; three long pulses, or a long and a short one.
        Cue.GPS_LOST -> CuePattern(listOf(Tone(D5, 420, 80), Tone(A4, 420, 60)), listOf(0L, 500, 200, 500, 200, 500))
        Cue.GPS_BACK -> CuePattern(listOf(Tone(A4, 420, 80), Tone(D5, 420, 60)), listOf(0L, 500, 200, 120))
    }
}

/** Plays cues; the tracking service calls it on the main thread. Must never throw or block long. */
interface SignalPlayer {
    fun play(cue: Cue)

    fun release() {}

    companion object {
        val None = object : SignalPlayer {
            override fun play(cue: Cue) = Unit
        }
    }
}
