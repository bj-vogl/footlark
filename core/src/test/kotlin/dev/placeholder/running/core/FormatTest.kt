package dev.placeholder.running.core

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun durations() {
        assertEquals("0:00", Format.duration(0))
        assertEquals("0:59", Format.duration(59_999))
        assertEquals("27:31", Format.duration(1_651_000))
        assertEquals("1:02:05", Format.duration(3_725_000))
        assertEquals("0:00", Format.duration(-5))
    }

    @Test
    fun totalDurations() {
        assertEquals("0 min", Format.totalDuration(0))
        assertEquals("45 min", Format.totalDuration(2_700_000))
        assertEquals("3 h 05 min", Format.totalDuration(11_100_000))
        assertEquals("214 h 57 min", Format.totalDuration(773_820_000))
    }

    @Test
    fun distances() {
        assertEquals("0.00", Format.distanceKm(0.0))
        assertEquals("4.99", Format.distanceKm(4_999.9))
        assertEquals("5.00", Format.distanceKm(5_000.0))
        assertEquals("21.09", Format.distanceKm(21_097.5)) // half marathon: rounded down
    }

    @Test
    fun shortDistances() {
        assertEquals("0 m", Format.shortDistance(-3.0))
        assertEquals("152 m", Format.shortDistance(152.9))
        assertEquals("999 m", Format.shortDistance(999.9))
        assertEquals("1.00 km", Format.shortDistance(1_000.0))
        assertEquals("2.34 km", Format.shortDistance(2_345.0))
    }

    @Test
    fun paces() {
        assertEquals("5:30", Format.pace(330.0))
        assertEquals("4:00", Format.pace(239.6))
        assertEquals("–:––", Format.pace(null))
        assertEquals("–:––", Format.pace(4000.0))
    }
}
