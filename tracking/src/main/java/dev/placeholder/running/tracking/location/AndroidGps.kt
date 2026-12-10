package dev.placeholder.running.tracking.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.altitude.AltitudeConverter
import android.os.Build
import android.os.Bundle
import android.util.Log
import java.io.IOException
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import dev.placeholder.running.core.location.GpsSwitch
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.location.LocationSource
import dev.placeholder.running.core.location.SatelliteSource
import dev.placeholder.running.core.location.SatelliteStatus
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Converts Android's [Location] into the app's own [LocationFix].
 *
 * Altitude: [Location.getAltitude] is height above the WGS84 ellipsoid, about 45–50 m above sea
 * level in Germany (Location docs, checked 2026-11-24). From Android 14 the sea-level altitude is
 * used instead (see [withSeaLevelAltitude]); if it is missing there, the altitude is left out
 * rather than mixing the two references in one track. Before Android 14 it stays ellipsoidal.
 */
fun Location.toFix(
    phoneNowMillis: Long = System.currentTimeMillis(),
    elapsedNowNanos: Long = SystemClock.elapsedRealtimeNanos(),
): LocationFix = LocationFix(
    latitude = latitude,
    longitude = longitude,
    accuracyMeters = if (hasAccuracy()) accuracy else null,
    timeMillis = phoneTime(phoneNowMillis, elapsedNowNanos),
    altitudeMeters = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> if (hasMslAltitude()) mslAltitudeMeters else null
        hasAltitude() -> altitude
        else -> null
    },
    speedMetersPerSecond = if (hasSpeed()) speed else null,
    bearingDegrees = if (hasBearing()) bearing else null,
)

/**
 * When the fix was taken, on the phone's clock: the clock the run's start and the heart-rate
 * readings use. The age comes from [Location.getElapsedRealtimeNanos] (time since boot, which a
 * clock change does not move), so a phone clock set ahead or behind no longer makes fixes look
 * older or newer than the run (R-04: GPS time was used, and with the phone's clock about 70 s
 * ahead the first minute of the track was dropped). Without that time (some mock providers), the
 * GPS time stays.
 */
internal fun Location.phoneTime(phoneNowMillis: Long, elapsedNowNanos: Long): Long {
    val received = elapsedRealtimeNanos
    if (received <= 0L || received > elapsedNowNanos) return time
    return phoneNowMillis - (elapsedNowNanos - received) / 1_000_000
}

/*
 * All LocationManager (un)registration runs on Dispatchers.IO via flowOn, never on the main thread:
 * these are binder calls into the system, and the emulator's GNSS service was seen to deadlock while
 * stopping GPS and satellite status at the same time (2026-11-24), which froze the app (ANR).
 * Callbacks still arrive on the main looper.
 */

/**
 * Positions from the GPS provider of Android's own [LocationManager], about once per second.
 * No Google Play services and no Fused Location Provider (hard rule: the app runs without any Google services).
 *
 * The caller must hold ACCESS_FINE_LOCATION before collecting [fixes]; if it was revoked,
 * the flow ends instead of crashing.
 */
class GpsLocationSource(private val context: Context) : LocationSource {
    private val locationManager = context.getSystemService(LocationManager::class.java)

    // Lint cannot follow the checkSelfPermission call inside callbackFlow; the check is right there.
    @SuppressLint("MissingPermission")
    override val fixes: Flow<LocationFix> = callbackFlow {
        // All four methods are implemented: on Android 8–10 they are abstract in LocationListener.
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                trySend(location)
            }

            @Deprecated("Deprecated in Android API 29; still called on older versions")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            close() // the permission screen comes first; this only guards against misuse
            return@callbackFlow
        }
        requestAssistance()
        try {
            lastKnownLocation()?.let { trySend(it) } // for the map; recording ignores fixes from before the start
            // This (provider, interval, distance, listener, Looper) overload exists on all supported versions.
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                UPDATE_INTERVAL_MILLIS,
                0f,
                listener,
                Looper.getMainLooper(),
            )
        } catch (e: SecurityException) {
            close() // permission revoked while the app was running
        }
        awaitClose { locationManager.removeUpdates(listener) }
    }.map { it.withSeaLevelAltitude().toFix() }.flowOn(Dispatchers.IO).buffer(FIX_BUFFER)

    /**
     * Adds the sea-level altitude on Android 14+ with the framework's AltitudeConverter (geoid
     * data on the device, no network, no Play services). It may load data and take seconds the
     * first time, so it runs on Dispatchers.IO (AltitudeConverter docs, checked 2026-11-24).
     */
    private fun Location.withSeaLevelAltitude(): Location {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && hasAltitude() && !hasMslAltitude()) {
            try {
                altitudeConverter?.addMslAltitudeToLocation(context, this)
            } catch (e: IOException) {
                Log.w(TAG, "No sea-level altitude", e)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "No sea-level altitude", e)
            }
        }
        return this
    }

    private val altitudeConverter by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) AltitudeConverter() else null
    }

    /**
     * Asks Android to refresh the GPS chip's time and predicted satellite orbits (PSDS), so a start
     * after hours with location off is a warm start, not a cold one.
     * Android downloads from the servers the phone maker configured; nothing is sent
     * but the request. A no-op where the chip fetches its orbit data itself (AOSP
     * GnssLocationProvider: only if the native GNSS reports PSDS support); without network Android
     * queues it. At most every [ASSIST_INTERVAL_MILLIS], since the data lasts for days.
     */
    private fun requestAssistance() {
        val now = SystemClock.elapsedRealtime()
        val last = lastAssistAt
        if (last != null && now - last < ASSIST_INTERVAL_MILLIS) return
        lastAssistAt = now
        try {
            locationManager.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_time_injection", null)
            locationManager.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_psds_injection", null)
        } catch (e: SecurityException) {
            Log.w(TAG, "No GPS assistance", e)
        }
    }

    @Suppress("MissingPermission")
    private fun lastKnownLocation(): Location? = try {
        locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
    } catch (e: SecurityException) {
        null
    }

    /** Last GPS position Android remembers, so the map can start near the runner. */
    @Suppress("MissingPermission")
    fun lastKnownFix(): LocationFix? = try {
        locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.toFix()
    } catch (e: SecurityException) {
        null
    }

    private companion object {
        const val UPDATE_INTERVAL_MILLIS = 1_000L

        /**
         * Fixes kept while the collector is busy: over a minute at one per second. Every fix is a
         * track point, so none is dropped (R-02: conflate() kept only the newest, and a busy main
         * thread turned that stretch of the track into one straight line).
         */
        const val FIX_BUFFER = 64
        const val ASSIST_INTERVAL_MILLIS = 4 * 60 * 60 * 1000L
        const val TAG = "GpsLocationSource"

        /** Per process: every screen's GPS source shares it. */
        @Volatile
        var lastAssistAt: Long? = null
    }
}

/** Satellite counts from [GnssStatus], for the "GPS ready" indicator. */
class GnssSatelliteSource(private val context: Context) : SatelliteSource {
    private val locationManager = context.getSystemService(LocationManager::class.java)

    // Lint cannot follow the checkSelfPermission call inside callbackFlow; the check is right there.
    @SuppressLint("MissingPermission")
    override val status: Flow<SatelliteStatus> = callbackFlow {
        val callback = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                var used = 0
                for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) used++
                trySend(SatelliteStatus(visible = status.satelliteCount, usedInFix = used))
            }

            override fun onStopped() {
                trySend(SatelliteStatus(visible = 0, usedInFix = 0))
            }
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            close()
            return@callbackFlow
        }
        try {
            // The Handler overload exists since API 24 and is not deprecated, so it covers minSdk 26 to 36.
            locationManager.registerGnssStatusCallback(callback, Handler(Looper.getMainLooper()))
        } catch (e: SecurityException) {
            close()
        }
        awaitClose { locationManager.unregisterGnssStatusCallback(callback) }
    }.flowOn(Dispatchers.IO).conflate()
}

/** Follows the system's location switch, so the app can explain when GPS is turned off. */
class AndroidGpsSwitch(private val context: Context) : GpsSwitch {
    private val locationManager = context.getSystemService(LocationManager::class.java)

    override val isEnabled: Flow<Boolean> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(isGpsEnabled())
            }
        }
        trySend(isGpsEnabled())
        // A system broadcast: registering it needs no export flag and no permission.
        context.registerReceiver(receiver, IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION))
        awaitClose { context.unregisterReceiver(receiver) }
    }.flowOn(Dispatchers.IO).distinctUntilChanged()

    fun isGpsEnabled(): Boolean = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
}
