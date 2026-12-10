package dev.placeholder.running.tracking.location

import android.Manifest
import android.app.Application
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.core.location.LocationFix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class GpsLocationSourceTest {
    /**
     * R-02: fixes that arrive while the collector is busy (the recording loop stuck behind the main
     * thread for a few seconds) are all delivered, in order. Before, conflate() kept only the
     * newest, so the track lost points and that stretch became one straight segment.
     */
    @Test
    fun fixesArrivingWhileTheCollectorIsBusyAreAllKept() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val manager = app.getSystemService(LocationManager::class.java)
        shadowOf(manager).setProviderEnabled(LocationManager.GPS_PROVIDER, true)

        val received = Collections.synchronizedList(mutableListOf<LocationFix>())
        val first = CountDownLatch(1)
        val busy = CountDownLatch(1)
        val scope = CoroutineScope(Dispatchers.Default)
        scope.launch {
            GpsLocationSource(app).fixes.collect { fix ->
                received += fix
                if (received.size == 1) {
                    first.countDown()
                    busy.await() // the collector is busy while the next fixes arrive
                }
            }
        }
        fun send(i: Int) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1)) // GPS asks for one fix per second
            shadowOf(manager).simulateLocation(
                Location(LocationManager.GPS_PROVIDER).apply {
                    latitude = 52.47 + i * 1e-5
                    longitude = 13.40
                    accuracy = 5f
                    time = 1_700_000_000_000L + i * 1000L
                    elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                },
            )
            shadowOf(Looper.getMainLooper()).idle()
        }
        val deadline = System.currentTimeMillis() + 5_000
        while (shadowOf(manager).getLocationRequests(LocationManager.GPS_PROVIDER).isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        send(0)
        assertTrue("no first fix", first.await(5, TimeUnit.SECONDS))
        for (i in 1..5) send(i)
        Thread.sleep(300) // let them pass the IO stage; they now wait for the busy collector
        busy.countDown()

        val until = System.currentTimeMillis() + 5_000
        while (received.size < 6 && System.currentTimeMillis() < until) Thread.sleep(10)
        scope.cancel()
        // Told apart by position: a fix's time is the phone's time it arrived (R-04), not the GPS time sent.
        assertEquals((1..5).map { 52.47 + it * 1e-5 }, received.drop(1).map { it.latitude })
    }
}
