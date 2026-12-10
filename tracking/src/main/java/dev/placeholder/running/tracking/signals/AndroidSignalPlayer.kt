package dev.placeholder.running.tracking.signals

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import dev.placeholder.running.core.signals.Cue
import dev.placeholder.running.core.signals.CuePattern
import dev.placeholder.running.core.signals.CuePatterns
import dev.placeholder.running.core.signals.SignalPlayer
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** User settings for the player (Settings screen); read on every cue, so changes apply at once. */
data class PlayerSettings(val sound: Boolean = true, val volume: Float = 1f, val vibration: Boolean = true)

/**
 * Plays cues as generated sine tones (no sound files, so no asset licences) and vibration.
 *
 * - Static AudioTrack per cue: "preferred for UI and game sounds that are played often"
 *   (AudioTrack docs, checked 2026-11-24).
 * - Transient audio focus with ducking, so music dips instead of stopping; Android 8+ ducks
 *   automatically. From Android 15 focus is granted only to the top app or a foreground service:
 *   the tracking service is one. The cue plays even if focus is refused (it is short).
 * - Usage NAVIGATION_GUIDANCE: prompts while moving, like turn-by-turn directions; follows the media
 *   volume on common devices (*to check on a phone*).
 * - Vibration with alarm usage: the Vibrator docs say background apps need ringtone,
 *   notification or alarm usage. Notification usage was silently dropped on a test phone
 *   ("ignored_for_settings": notification vibration is off there, 2026-11-24). These are signals
 *   the runner switched on in the app (and can switch off there), so they must not depend on the
 *   phone's notification setting.
 */
class AndroidSignalPlayer(
    context: Context,
    private val settings: () -> PlayerSettings,
) : SignalPlayer {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val tracks = mutableMapOf<Cue, AudioTrack>()

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { }
        .build()
    private val abandonFocus = Runnable { audioManager?.abandonAudioFocusRequest(focusRequest) }

    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            appContext.getSystemService(Vibrator::class.java)
        }

    override fun play(cue: Cue) {
        val s = settings()
        val pattern = CuePatterns.of(cue)
        try {
            if (s.sound && s.volume > 0f) playSound(cue, pattern, s.volume)
            if (s.vibration && pattern.vibration.isNotEmpty()) vibrate(pattern.vibration)
        } catch (e: RuntimeException) { // a cue must never break the recording
            Log.e(TAG, "Could not play $cue", e)
        }
    }

    private fun playSound(cue: Cue, pattern: CuePattern, volume: Float) {
        val track = tracks.getOrPut(cue) { buildTrack(pattern) }
        handler.removeCallbacks(abandonFocus)
        audioManager?.requestAudioFocus(focusRequest)
        if (track.playState != AudioTrack.PLAYSTATE_STOPPED) track.stop()
        track.reloadStaticData()
        track.setVolume(volume)
        track.play()
        handler.postDelayed(abandonFocus, pattern.durationMs + FOCUS_MARGIN_MS)
    }

    private fun buildTrack(pattern: CuePattern): AudioTrack {
        val samples = synthesize(pattern)
        return AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
            .also { it.write(samples, 0, samples.size) }
    }

    private fun vibrate(timings: List<Long>) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val effect = VibrationEffect.createWaveform(timings.toLongArray(), -1)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
    }

    override fun release() {
        handler.removeCallbacks(abandonFocus)
        audioManager?.abandonAudioFocusRequest(focusRequest)
        tracks.values.forEach { it.release() }
        tracks.clear()
    }

    companion object {
        private const val TAG = "SignalPlayer"
        const val SAMPLE_RATE = 44_100
        private const val FOCUS_MARGIN_MS = 150L
        private const val FADE_MS = 8

        /** 16-bit mono PCM: each tone a sine with short fades (no clicks), then silence. */
        fun synthesize(pattern: CuePattern): ShortArray {
            val total = pattern.tones.sumOf { (it.ms + it.gapMs) * SAMPLE_RATE / 1000 }
            val out = ShortArray(total)
            var pos = 0
            for (tone in pattern.tones) {
                val n = tone.ms * SAMPLE_RATE / 1000
                val fade = FADE_MS * SAMPLE_RATE / 1000
                for (i in 0 until n) {
                    val envelope = min(1.0, min(i, n - 1 - i).toDouble() / fade)
                    val v = sin(2 * PI * tone.hz * i / SAMPLE_RATE) * envelope * AMPLITUDE * tone.gain
                    out[pos + i] = (v * Short.MAX_VALUE).toInt().toShort()
                }
                pos += n + tone.gapMs * SAMPLE_RATE / 1000
            }
            return out
        }

        private const val AMPLITUDE = 0.8
    }
}
