package dev.placeholder.running.core.signals

/**
 * Notices when GPS goes quiet during a run (decision 6, TRACK-02): no position for
 * [lostAfterMillis] while recording gives [Cue.GPS_LOST] once, and the first position after that
 * gives [Cue.GPS_BACK]. Every position counts, also one the track filter drops: it shows that GPS
 * works. Pure; the tracking service feeds it with monotonic time (Clock.elapsedMillis).
 */
class GpsWatch(private val lostAfterMillis: Long = LOST_AFTER_MILLIS) {
    private var lastFix: Long? = null
    private var countingSince: Long? = null
    private var lostAt: Long? = null

    /** True from [Cue.GPS_LOST] until the next position. */
    val isLost: Boolean get() = lostAt != null

    fun onFix(elapsedMillis: Long) {
        lastFix = elapsedMillis
    }

    /**
     * Once per tick. [counting]: the run is recording (auto-pause counts, since GPS keeps
     * reporting while the runner stands; a manual pause does not, and the wait starts again after it).
     */
    fun onTick(elapsedMillis: Long, counting: Boolean): Cue? {
        val lost = lostAt
        if (lost != null) {
            val fix = lastFix ?: return null
            if (fix < lost) return null
            lostAt = null
            countingSince = null
            return Cue.GPS_BACK
        }
        if (!counting) {
            countingSince = null
            return null
        }
        val since = countingSince ?: elapsedMillis.also { countingSince = it }
        val quietSince = maxOf(since, lastFix ?: since)
        if (elapsedMillis - quietSince < lostAfterMillis) return null
        lostAt = elapsedMillis
        return Cue.GPS_LOST
    }

    companion object {
        const val LOST_AFTER_MILLIS = 15_000L
    }
}
