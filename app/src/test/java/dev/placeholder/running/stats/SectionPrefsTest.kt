package dev.placeholder.running.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SectionPrefsTest {
    private val all = StatsSection.entries.toSet()

    @Test
    fun sectionsKeepTheirFixedOrder() {
        assertEquals(
            listOf("overview", "trend", "goal", "coach", "exploration", "records", "badges"),
            SectionPrefs().shown(all).map { it.key },
        )
    }

    @Test
    fun sectionsWithoutContentAreLeftOut() {
        val noGame = all - StatsSection.GOAL - StatsSection.BADGES - StatsSection.EXPLORATION
        assertEquals(
            listOf(StatsSection.OVERVIEW, StatsSection.TREND, StatsSection.COACH, StatsSection.RECORDS),
            SectionPrefs().shown(noGame),
        )
    }

    @Test
    fun hidingAndShowingAgain() {
        val hidden = SectionPrefs().setHidden(StatsSection.TREND, true).setHidden(StatsSection.BADGES, true)
        assertFalse(StatsSection.TREND in hidden.shown(all))
        assertFalse(StatsSection.BADGES in hidden.shown(all))
        val back = hidden.setHidden(StatsSection.TREND, false)
        assertEquals(listOf("overview", "trend", "goal", "coach", "exploration", "records"), back.shown(all).map { it.key })
    }

    @Test
    fun foldingUpTogglesAndStaysShown() {
        val folded = SectionPrefs().toggleCollapsed(StatsSection.OVERVIEW)
        assertTrue(folded.isCollapsed(StatsSection.OVERVIEW))
        assertTrue(StatsSection.OVERVIEW in folded.shown(all))
        assertFalse(folded.toggleCollapsed(StatsSection.OVERVIEW).isCollapsed(StatsSection.OVERVIEW))
    }

    @Test
    fun onlyOverviewAndTrendStartOpen() {
        val fresh = SectionPrefs()
        assertEquals(
            listOf(StatsSection.OVERVIEW, StatsSection.TREND),
            StatsSection.entries.filter { !fresh.isCollapsed(it) },
        )
    }

    @Test
    fun openingAClosedByDefaultSectionIsRemembered() {
        val opened = SectionPrefs().toggleCollapsed(StatsSection.BADGES)
        assertFalse(opened.isCollapsed(StatsSection.BADGES))
        assertEquals(setOf("badges"), opened.expanded)
        val closedAgain = opened.toggleCollapsed(StatsSection.BADGES)
        assertTrue(closedAgain.isCollapsed(StatsSection.BADGES))
        assertTrue("badges" !in closedAgain.expanded)
    }

    @Test
    fun aChoiceStoredBeforeTheNewDefaultIsKept() {
        // Older versions stored only folded-up sections; those stay folded, Overview and Trend open.
        val old = SectionPrefs(collapsed = setOf("trend"))
        assertTrue(old.isCollapsed(StatsSection.TREND))
        assertFalse(old.isCollapsed(StatsSection.OVERVIEW))
    }

    @Test
    fun storedKeysNeverChange() {
        // The prefs store these keys; renaming one would silently reset a user's choice.
        assertEquals(
            setOf("overview", "trend", "goal", "coach", "exploration", "records", "badges"),
            StatsSection.entries.map { it.key }.toSet(),
        )
    }
}
