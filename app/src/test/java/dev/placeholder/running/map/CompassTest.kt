package dev.placeholder.running.map

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompassTest {
    @Test
    fun compassShowsOnlyWhenTheMapIsTurned() {
        assertFalse(isRotated(0.0))
        assertFalse(isRotated(0.3))
        assertFalse(isRotated(359.8))
        assertFalse(isRotated(360.0))
        assertFalse(isRotated(-0.2))
        assertTrue(isRotated(1.0))
        assertTrue(isRotated(180.0))
        assertTrue(isRotated(359.0))
        assertTrue(isRotated(-45.0))
        assertTrue(isRotated(725.0))
    }
}
