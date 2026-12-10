package dev.placeholder.running.core.location

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SlowGpsHintTest {
    private val hint = SlowGpsHint()

    @Test
    fun appearsAfter30sWithoutAUsableFix() {
        assertFalse(hint.show(GpsReadiness.Searching, 0))
        assertFalse(hint.show(GpsReadiness.Weak, 29_999))
        assertTrue(hint.show(GpsReadiness.Weak, 30_000))
    }

    @Test
    fun goesAwayWhenReadyAndCountsAgainAfterwards() {
        hint.show(GpsReadiness.Searching, 0)
        assertTrue(hint.show(GpsReadiness.Searching, 40_000))
        assertFalse(hint.show(GpsReadiness.Ready, 41_000))
        assertFalse(hint.show(GpsReadiness.Searching, 60_000))
        assertTrue(hint.show(GpsReadiness.Searching, 90_000))
    }

    @Test
    fun notWhenLocationIsOffThatHasItsOwnCard() {
        hint.show(GpsReadiness.Searching, 0)
        assertFalse(hint.show(GpsReadiness.Off, 60_000))
    }

    @Test
    fun aRestartOfTheGpsStartsFromZero() {
        hint.show(GpsReadiness.Searching, 0)
        hint.reset()
        assertFalse(hint.show(GpsReadiness.Searching, 100_000))
    }
}
