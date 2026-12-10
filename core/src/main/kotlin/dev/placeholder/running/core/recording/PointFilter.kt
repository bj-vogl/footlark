package dev.placeholder.running.core.recording

import dev.placeholder.running.core.location.Geo
import dev.placeholder.running.core.location.LocationFix

/** Why a GPS fix was not used for the track. */
enum class Rejection { InaccurateFix, ImpossibleJump, NotNewer }

/**
 * Decides whether a fix counts towards the track: accuracy within about 20 m, no jump implying more than about 12 m/s ([RecordingConfig]).
 * Unknown accuracy is accepted: the emulator and some phones omit it, and dropping every such
 * point would lose whole runs.
 *
 * @param previous last kept point of the same segment, or null at the start of a segment
 * @return null if the fix is accepted, otherwise the reason it was rejected
 */
fun rejectionOf(fix: LocationFix, previous: LocationFix?, config: RecordingConfig): Rejection? {
    val accuracy = fix.accuracyMeters
    if (accuracy != null && accuracy > config.maxAccuracyMeters) return Rejection.InaccurateFix
    if (previous == null) return null
    val dtMillis = fix.timeMillis - previous.timeMillis
    if (dtMillis <= 0) return Rejection.NotNewer
    val speed = Geo.distanceMeters(previous, fix) / (dtMillis / 1000.0)
    if (speed > config.maxSpeedMps) return Rejection.ImpossibleJump
    return null
}
