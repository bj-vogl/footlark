package dev.placeholder.running.tracking.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import dev.placeholder.running.core.Format
import dev.placeholder.running.core.recording.PauseReason
import dev.placeholder.running.core.recording.RecordingSnapshot
import dev.placeholder.running.core.recording.RunStatus
import dev.placeholder.running.tracking.R

/** The ongoing run notification: time, distance, pace, and Pause/Resume and Stop buttons. */
internal class TrackingNotification(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannel() {
        // Default importance, but without sound or vibration: Android files low-importance
        // notifications as "silent", which the lock screen hides (emulator API 36, 2026-11-27).
        // The run's progress should show on the lock screen. A channel's importance cannot change
        // once created, so this is a new channel and the old low one is removed.
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.tracking_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.tracking_channel_description)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
        manager.deleteNotificationChannel(OLD_CHANNEL_ID)
    }

    fun build(snapshot: RecordingSnapshot?, gpsLost: Boolean = false): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_run)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC) // time and distance only; fine on the lock screen
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openAppIntent())
            // Android 16+ Live Update: ongoing, with a title, no custom views, not
            // colorized, channel above IMPORTANCE_MIN (Live Update docs, checked 2026-11-27).
            // Ignored on older versions and when the user turned Live Updates off for the app.
            .setRequestPromotedOngoing(true)

        if (snapshot == null) {
            return builder.setContentTitle(context.getString(R.string.tracking_notification_starting)).build()
        }

        val title = when {
            snapshot.status == RunStatus.PAUSED && snapshot.pauseReason == PauseReason.AUTO ->
                context.getString(R.string.tracking_notification_title_auto_paused)
            snapshot.status == RunStatus.PAUSED -> context.getString(R.string.tracking_notification_title_paused)
            gpsLost -> context.getString(R.string.tracking_notification_title_gps_lost)
            else -> context.getString(R.string.tracking_notification_title_recording)
        }
        val text = "${Format.duration(snapshot.movingTimeMillis)} · ${Format.distanceKm(snapshot.distanceMeters)} km · " +
            "${Format.pace(snapshot.averagePaceSecPerKm)} min/km" +
            (snapshot.heartRateBpm?.let { " · $it bpm" } ?: "")
        builder.setContentTitle(title).setContentText(text)
        // The status-bar chip of a Live Update has room for a few characters: the distance.
        builder.setShortCriticalText("${Format.distanceKm(snapshot.distanceMeters)} km")

        if (snapshot.status == RunStatus.PAUSED) {
            builder.addAction(0, context.getString(R.string.tracking_action_resume), serviceIntent(TrackingService.ACTION_RESUME, 1))
        } else {
            builder.addAction(0, context.getString(R.string.tracking_action_pause), serviceIntent(TrackingService.ACTION_PAUSE, 2))
        }
        builder.addAction(0, context.getString(R.string.tracking_action_stop), serviceIntent(TrackingService.ACTION_STOP, 3))
        return builder.build()
    }

    fun update(snapshot: RecordingSnapshot, gpsLost: Boolean = false) {
        // Silently skipped by Android if POST_NOTIFICATIONS is denied; the service keeps running.
        runCatching { manager.notify(NOTIFICATION_ID, build(snapshot, gpsLost)) }
    }

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            context,
            requestCode,
            Tracking.intentFor(context, action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun openAppIntent(): PendingIntent? {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        return PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        const val CHANNEL_ID = "run_progress"

        /** Until 2026-11-27: low importance, hidden on the lock screen. */
        private const val OLD_CHANNEL_ID = "run_recording"
        const val NOTIFICATION_ID = 1001
    }
}
