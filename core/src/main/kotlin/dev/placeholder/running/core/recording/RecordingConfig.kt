package dev.placeholder.running.core.recording

/**
 * Tunable thresholds for recording. Starting values are estimates, to be tuned on real runs.
 */
data class RecordingConfig(
    /** Points with a worse accuracy radius are dropped (about 20 m). */
    val maxAccuracyMeters: Float = 20f,
    /** A jump implying a higher speed than this from the last kept point is dropped (about 12 m/s). */
    val maxSpeedMps: Double = 12.0,
    /** Auto-pause: slower than this (about 1 km/h) ... */
    val autoPauseSpeedMps: Double = 1.0 / 3.6,
    /** ... for this long. */
    val autoPauseAfterMillis: Long = 5_000,
    /** Auto-resume when moving faster than this (about 2.2 km/h; above the pause threshold to avoid flicker). */
    val autoResumeSpeedMps: Double = 0.6,
    /** ... or when this far from where the auto-pause began (works when the reported speed is wrong). */
    val autoResumeDistanceMeters: Double = 10.0,
    /**
     * Never auto-pause while the position moved faster than this over [movementWindowMillis], whatever
     * speed the GPS reports. Above normal GPS jitter when standing; the emulator reports 0 m/s always.
     */
    val clearlyMovingMps: Double = 1.5,
    val movementWindowMillis: Long = 5_000,
    val autoPauseEnabled: Boolean = true,
    /** Current pace is measured over this window. */
    val currentPaceWindowMillis: Long = 30_000,
    /** Below this distance in the window, the current pace is unknown rather than wildly off. */
    val currentPaceMinMeters: Double = 10.0,
)
