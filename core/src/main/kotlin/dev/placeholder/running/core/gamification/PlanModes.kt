package dev.placeholder.running.core.gamification

/** What "Plan my run" offers. */
enum class PlanMode { JUST_RUN, WALK_RUN }

object PlanModes {
    /** While coaching is paused for symptoms only "Just run" remains (safety beats the game). */
    fun available(symptomActive: Boolean): List<PlanMode> =
        if (symptomActive) listOf(PlanMode.JUST_RUN) else PlanMode.entries.toList()

    /** A weekly goal cannot be set or raised while symptoms are open; the streak can still be paused. */
    fun canSetGoal(symptomActive: Boolean): Boolean = !symptomActive
}
