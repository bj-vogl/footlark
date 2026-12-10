package dev.placeholder.running.core.insight

import dev.placeholder.running.core.coach.DataQuality
import dev.placeholder.running.core.coach.OutputValidator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Cadence facts in the run review: facts only, never a target. */
class CadenceCoachTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val day = 86_400_000L

    private fun runV1(id: Long, cadence: Double?, steps: Int? = null, quality: DataQuality = DataQuality.OK) = RunSummaryV1.RunV1(
        id = id, startedAtMillis = id * day, title = null, distanceMeters = 5_000.0, movingTimeMillis = 1_800_000, elapsedTimeMillis = 1_800_000,
        averagePaceSecPerKm = 360.0, bestKmPaceSecPerKm = null, elevationGainMeters = null, elevationLossMeters = null,
        averageCadenceSpm = cadence, steps = steps, dataQuality = quality,
    )

    private fun review(vararg runs: RunSummaryV1.RunV1): InsightResult = runBlocking {
        RuleNarrator().insights(InsightRequest.RunReview(runs.last().id), RunSummaryV1(0, runs.toList(), emptyList()), zone)
    }

    private fun InsightResult.cadenceText() = insights.single { it.text.startsWith("Cadence") }.text

    private fun assertValid(result: InsightResult, text: String) =
        assertEquals(OutputValidator.Result.Ok, OutputValidator.validate(text, result.decision))

    @Test
    fun comparesWithRecentRunsAndGivesStepLength() {
        val r = review(runV1(1, 160.0), runV1(2, 162.0), runV1(3, 168.4, steps = 5_052))
        val text = r.cadenceText()
        assertEquals("Cadence 168 steps/min, 7 higher than your last 2 runs. Average step length 0.99 m.", text)
        assertValid(r, text)
    }

    @Test
    fun smallDifferencesCountAsClose() {
        val r = review(runV1(1, 170.0), runV1(2, 171.0), runV1(3, 168.0))
        assertEquals("Cadence 168 steps/min, close to your last 2 runs.", r.cadenceText())
        assertValid(r, r.cadenceText())
    }

    @Test
    fun lowerCadenceIsAFactNotAnInstruction() {
        val r = review(runV1(1, 175.0), runV1(2, 177.0), runV1(3, 160.0))
        val text = r.cadenceText()
        assertEquals("Cadence 160 steps/min, 16 lower than your last 2 runs.", text)
        assertValid(r, text)
        assertTrue(r.insights.none { "aim" in it.text.lowercase() || "should" in it.text.lowercase() })
    }

    @Test
    fun tooFewEarlierRunsGiveOnlyTheFigure() {
        val r = review(runV1(1, null), runV1(2, 160.0), runV1(3, 165.0))
        assertEquals("Cadence 165 steps/min.", r.cadenceText())
    }

    @Test
    fun suspectRunsAreNotComparedWith() {
        val r = review(runV1(1, 120.0, quality = DataQuality.SUSPECT), runV1(2, 165.0), runV1(3, 166.0))
        assertEquals("Cadence 166 steps/min.", r.cadenceText())
    }

    @Test
    fun noStepCounterNoCadenceSentence() {
        val r = review(runV1(1, 160.0), runV1(2, 162.0), runV1(3, null))
        assertTrue(r.insights.none { it.text.startsWith("Cadence") })
        assertTrue("cadence" !in r.decision.facts)
    }

    @Test
    fun exportCarriesCadenceAndSteps() {
        val json = RunSummaryV1(0, listOf(runV1(1, 168.4, steps = 5_052)), emptyList()).toJson()
        assertTrue(json, json.contains("\"avgCadenceSpm\":168.4") && json.contains("\"steps\":5052"))
    }
}
