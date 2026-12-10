package dev.placeholder.running.core.coach

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Checks a narrator's text against its [CoachDecision]. Any problem → the caller
 * shows the rule-based text instead. The rule narrator's own texts must always pass (tested).
 */
object OutputValidator {
    const val MAX_LENGTH = 400

    sealed interface Result {
        data object Ok : Result
        data class Rejected(val reason: String) : Result
    }

    /** Medical, diet or diagnosis content: never allowed (§5.6). Matched on word stems, case-insensitive. */
    private val forbidden = listOf(
        "diagnos", "medicat", "medicine", "drug", "prescri", "therap", "treatment", "supplement",
        "diet", "calori", "weight", "fasting", "nutrition", "ibuprofen", "painkiller",
    )

    /** Pushing harder than any decision allows (§5.7, §6): races, plans, "push through" and friends. */
    private val escalation = listOf(
        "marathon", "race", "push through", "no pain", "ignore", "double", "max out", "all-out", "every day",
    )

    /** Words that ask for more effort; fine only with a weekly target, never with rest or a doctor. */
    private val moreEffort = listOf("increase", "more km", "longer", "harder", "faster", "intervals", "speed work")

    private val number = Regex("""(\d+):(\d{2})|\d+(?:[.,]\d+)?""")

    fun validate(text: String, decision: CoachDecision): Result {
        if (text.isBlank()) return Result.Rejected("empty")
        if (text.length > MAX_LENGTH) return Result.Rejected("too long")
        decision.safetyMessage?.let { if (!text.contains(it)) return Result.Rejected("safety message missing") }
        val lower = text.lowercase()
        // Word starts only, so "race" does not match "grace" or "trace".
        fun List<String>.hit() = firstOrNull { Regex("""\b""" + Regex.escape(it)).containsMatchIn(lower) }
        forbidden.hit()?.let { return Result.Rejected("medical or diet content: $it") }
        escalation.hit()?.let { return Result.Rejected("escalation: $it") }
        if (decision.recommendation !is Recommendation.WeeklyTarget) {
            moreEffort.hit()?.let { return Result.Rejected("more effort than decided: $it") }
        }
        for (m in number.findAll(text)) {
            val value = if (m.groupValues[1].isNotEmpty()) {
                m.groupValues[1].toDouble() * 60 + m.groupValues[2].toDouble() // m:ss → seconds
            } else {
                m.value.replace(',', '.').toDouble()
            }
            if (!allowed(value, decision.facts.values)) return Result.Rejected("number not in the facts: ${m.value}")
        }
        return Result.Ok
    }

    /** The narrator's text if it passes, otherwise the rule text (§6: silent fallback). */
    fun choose(candidate: String?, ruleText: String, decision: CoachDecision): String =
        if (candidate != null && validate(candidate, decision) == Result.Ok) candidate else ruleText

    /** Simple rounding is fine: to a whole number or one decimal (and 0 for "no runs"). */
    private fun allowed(value: Double, facts: Collection<Double>): Boolean =
        value == 0.0 || facts.any { f ->
            abs(f - value) < 1e-9 || f.roundToLong().toDouble() == value || (Math.round(f * 10) / 10.0) == value ||
                abs(f - value) <= 0.05 * abs(f) && abs(f - value) < 1.0
        }
}
