package dev.placeholder.running.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TileVersionTest {
    @Test
    fun versionComesFromTheTileAddress() {
        assertEquals("20261122_124456_pt", TileVersion.fromTileUrl("https://tiles.openfreemap.org/planet/20261122_124456_pt/{z}/{x}/{y}.pbf"))
        assertNull(TileVersion.fromTileUrl("https://example.org/tiles/{z}/{x}/{y}.pbf"))
    }

    /** A server answer cannot put path, query or other URL characters into tile addresses. */
    @Test
    fun onlyLettersDigitsAndUnderscoreAreAccepted() {
        for (bad in listOf("..", "2026%2F..", "2026?x=1", "2026#a", "2026.pbf", "a b", "2026-11", "x@evil.org", "")) {
            assertNull(bad, TileVersion.fromTileUrl("https://tiles.openfreemap.org/planet/$bad/{z}/{x}/{y}.pbf"))
        }
        assertNull(TileVersion.fromTileUrl("https://tiles.openfreemap.org/planet/../../evil/{z}/{x}/{y}.pbf"))
        assertEquals("v2_abc", TileVersion.fromTileUrl("https://tiles.openfreemap.org/planet/v2_abc/{z}/{x}/{y}.pbf"))
    }
}
