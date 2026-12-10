package dev.placeholder.running.welcome

import dev.placeholder.running.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstStartAnswersTest {
    @Test
    fun continuingWithThePreselectedAnswersChangesNothing() {
        val defaults = AppSettings()
        assertEquals(defaults, FirstStartAnswers.of(defaults).applyTo(defaults))
    }

    @Test
    fun noGamesSwitchesOffGoalsBadgesTheirSoundsAndExploration() {
        val s = FirstStartAnswers(coach = true, games = false).applyTo(AppSettings())
        assertFalse(s.gamification)
        assertFalse(s.gameCues)
        assertFalse(s.exploration)
        assertTrue(s.coach)
    }

    @Test
    fun noCoachOnlySwitchesOffTheCoach() {
        val s = FirstStartAnswers(coach = false, games = true).applyTo(AppSettings())
        assertFalse(s.coach)
        assertTrue(s.gamification && s.gameCues && s.exploration)
    }
}
