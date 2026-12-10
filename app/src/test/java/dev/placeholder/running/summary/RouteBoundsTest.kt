package dev.placeholder.running.summary

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.core.analysis.RunAnalysis
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.recording.TrackPoint
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A run imported before GPX import checked coordinates (S-04) can hold a point the map cannot
 * show, such as latitude 95. Its summary crashed every time it opened: MapLibre's LatLng throws
 * for it. Now the map just doesn't zoom to such a route.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RouteBoundsTest {
    private fun run(vararg lats: Double) = RunAnalysis.of(
        lats.mapIndexed { i, lat -> TrackPoint(seq = i, segment = 0, fix = LocationFix(lat, 13.4, 4f, 1_000L * (i + 1))) },
    )

    @Test
    fun aStoredRunWithAnImpossiblePointDoesNotCrashTheMap() {
        assertNull(routeBounds(run(52.47, 52.48, 95.0)))
        assertNull(routeBounds(run(52.47, Double.NaN, 52.48)))
    }

    @Test
    fun aNormalRunStillGetsItsBounds() {
        assertNotNull(routeBounds(run(52.47, 52.48, 52.49)))
    }
}
