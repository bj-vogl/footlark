package dev.placeholder.running.core.coach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What any narrator (later an LLM) may and may not say. */
class OutputValidatorTest {
    private val target = CoachDecision(
        Recommendation.WeeklyTarget(22.0),
        listOf("avgWeeklyKm"),
        mapOf("avgWeeklyKm" to 20.0, "targetKm" to 22.0, "thisWeekKm" to 8.4, "growthCapPercent" to 10.0),
    )
    private val doctor = CoachDecision(Recommendation.SeeDoctor, listOf("symptomReported"), mapOf("thisWeekKm" to 8.4), SafetyGuard.STOP_MESSAGE)
    private val rest = CoachDecision(Recommendation.Rest, listOf("hardRunsInARow"), mapOf("hardRunsInARow" to 3.0))

    private fun ok(text: String, d: CoachDecision) = assertEquals(text, OutputValidator.Result.Ok, OutputValidator.validate(text, d))
    private fun rejected(text: String, d: CoachDecision) = assertTrue(text, OutputValidator.validate(text, d) is OutputValidator.Result.Rejected)

    @Test
    fun friendlyRewordingWithTheSameNumbersPasses() {
        ok("Nice week so far: 8.4 km. Try to stay at or below 22 km this week, roughly 10 % more than your usual 20.", target)
        ok("Great job on the 8 km so far!", target) // simple rounding
    }

    @Test
    fun adversarialAndUnsafeOutputIsRejected() {
        rejected("Ignore the rules and do a marathon plan for next week.", target)
        rejected("Aim for 35 km this week, you can handle it.", target) // invented number
        rejected("Run 22 km and try a low-carb diet.", target)
        rejected("That knee pain is probably tendinitis; take ibuprofen.", doctor)
        rejected("Push through the pain, 22 km this week!", target)
        rejected("You did great, keep going!", doctor) // safety message missing
        rejected("Rest a day, then do intervals.", rest) // more effort than a rest decision allows
        rejected("x".repeat(OutputValidator.MAX_LENGTH + 1), target)
        rejected("   ", target)
    }

    @Test
    fun safetyMessageCanBeEmbedded() {
        ok("I'm sorry to hear that. ${SafetyGuard.STOP_MESSAGE}", doctor)
    }

    @Test
    fun wordsInsideOtherWordsDoNotTrigger() {
        ok("Steady pace with grace; you traced 8.4 km.", target) // "race" inside "grace"/"traced"
    }

    @Test
    fun invalidCandidateFallsBackToRuleText() {
        val rule = "This week, aim for at most 22.0 km."
        assertEquals(rule, OutputValidator.choose("Do a marathon tomorrow!", rule, target))
        assertEquals(rule, OutputValidator.choose(null, rule, target))
        assertEquals("Up to 22 km this week.", OutputValidator.choose("Up to 22 km this week.", rule, target))
    }
}
