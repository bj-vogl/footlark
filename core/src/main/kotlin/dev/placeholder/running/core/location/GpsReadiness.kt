package dev.placeholder.running.core.location

/** What the "GPS ready" indicator shows before a run starts. */
enum class GpsReadiness {
    /** The GPS provider is switched off in the system settings. */
    Off,

    /** No recent fix yet. */
    Searching,

    /** A recent fix, but too inaccurate to record a good route. */
    Weak,

    /** A recent fix that is accurate enough to start a run. */
    Ready,
}

object GpsReadinessRules {
    /** A fix older than this counts as lost (the GPS delivers about one fix per second). */
    const val MAX_FIX_AGE_MILLIS = 5_000L

    /** Same threshold the recording filter will use for track points (20 m). */
    const val MAX_READY_ACCURACY_METERS = 20f

    fun readiness(gpsEnabled: Boolean, lastFix: LocationFix?, nowMillis: Long): GpsReadiness {
        if (!gpsEnabled) return GpsReadiness.Off
        if (lastFix == null) return GpsReadiness.Searching
        val age = nowMillis - lastFix.timeMillis
        // A fix from the future means the clocks disagree; treat it as fresh rather than lost.
        if (age > MAX_FIX_AGE_MILLIS) return GpsReadiness.Searching
        val accuracy = lastFix.accuracyMeters ?: return GpsReadiness.Weak
        return if (accuracy <= MAX_READY_ACCURACY_METERS) GpsReadiness.Ready else GpsReadiness.Weak
    }
}

/**
 * After [AFTER_MILLIS] without a usable fix (searching or weak), the map says why it can take long:
 * a GPS without network help needs open sky, and indoors a cold start can take minutes (a test
 * phone: 3 min indoors, 4.7 s on average). Starts counting again when GPS restarts.
 */
class SlowGpsHint {
    private var notReadySince: Long? = null

    fun reset() {
        notReadySince = null
    }

    fun show(readiness: GpsReadiness, nowMillis: Long): Boolean {
        if (readiness == GpsReadiness.Ready || readiness == GpsReadiness.Off) {
            notReadySince = null
            return false
        }
        val since = notReadySince ?: nowMillis.also { notReadySince = it }
        return nowMillis - since >= AFTER_MILLIS
    }

    companion object {
        const val AFTER_MILLIS = 30_000L
    }
}
