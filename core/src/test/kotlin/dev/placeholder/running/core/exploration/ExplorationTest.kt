package dev.placeholder.running.core.exploration

import dev.placeholder.running.core.analysis.LatLon
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.recording.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.random.Random

class SquaresTest {
    private val berlin = LatLon(52.47, 13.40)

    @Test
    fun aSquareContainsItsPointsAndIsAbout186mWideInBerlin() {
        val s = Squares.of(berlin)
        val (sw, ne) = s.bounds()
        assertTrue(berlin.latitude in sw.latitude..ne.latitude)
        assertTrue(berlin.longitude in sw.longitude..ne.longitude)
        val width = dev.placeholder.running.core.location.Geo.distanceMeters(sw.latitude, sw.longitude, sw.latitude, ne.longitude)
        assertEquals(186.0, width, 1.0) // 186 m at 52.47° N
        assertEquals(s, Squares.of(s.center()))
    }

    @Test
    fun gridEdgesBelongToExactlyOneSquare() {
        val s = Squares.of(berlin)
        val nw = Squares.corner(s.x, s.y)
        // The north-west corner belongs to this square; a hair west or north belongs to the neighbours.
        assertEquals(s, Squares.of(nw.latitude - 1e-9, nw.longitude + 1e-9))
        assertEquals(Square(s.x - 1, s.y), Squares.of(nw.latitude - 1e-9, nw.longitude - 1e-9))
        assertEquals(Square(s.x, s.y - 1), Squares.of(nw.latitude + 1e-9, nw.longitude + 1e-9))
        // Grid limits: the antimeridian and the poles stay inside the grid.
        assertEquals(0, Squares.of(0.0, -180.0).x)
        assertEquals((1 shl Squares.ZOOM) - 1, Squares.of(0.0, 180.0).x)
        assertEquals(0, Squares.of(89.9, 0.0).y)
    }

    private fun track(vararg legs: Pair<Int, List<LatLon>>): List<TrackPoint> {
        var seq = 0
        return legs.flatMap { (segment, pts) -> pts.map { TrackPoint(seq++, segment, LocationFix(it.latitude, it.longitude, 4f, seq * 1000L)) } }
    }

    @Test
    fun squaresBetweenPointsAreClaimedButPausesAreNotBridged() {
        val a = berlin
        val b = LatLon(berlin.latitude, berlin.longitude + 600.0 / 67_800) // 600 m east: 4 squares on the way
        val through = Squares.claimedBy(track(0 to listOf(a, b)))
        assertTrue("claimed ${through.size}", through.size in 4..5)
        assertTrue(through.all { it.y == Squares.of(a).y })
        val paused = Squares.claimedBy(track(0 to listOf(a), 1 to listOf(b)))
        assertEquals(setOf(Squares.of(a), Squares.of(b)), paused)
    }

    @Test
    fun claimsFollowAddedAndDeletedRunsAndCountTheMonthAndTheCluster() {
        val zone = ZoneId.of("Europe/Berlin")
        fun at(d: String) = LocalDate.parse(d).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        val s = Squares.of(berlin)
        val row = (0..4).map { Square(s.x + it, s.y) }.toSet()
        val far = setOf(Square(s.x + 50, s.y + 50))
        val runs = listOf(Triple(1L, at("2026-10-05"), row), Triple(2L, at("2026-11-03"), row + far))
        val claims = Exploration.claims(runs)
        assertEquals(6, claims.size)
        assertEquals(1L, claims.first { it.square == s }.firstRunId)
        val stats = Exploration.stats(claims, YearMonth.of(2026, 11), zone)
        assertEquals(ExplorationStats(total = 6, thisMonth = 1, largestCluster = 5), stats)
        // Deleting run 1 moves the claims to run 2 (all in November now).
        val after = Exploration.claims(runs.drop(1))
        assertEquals(6, Exploration.newInMonth(after, YearMonth.of(2026, 11), zone))
        assertTrue(after.all { it.firstRunId == 2L })
    }

    @Test
    fun outlineHasOnlyTheOuterEdges() {
        assertEquals(4, Squares.outline(setOf(Square(0, 0))).size)
        // Two squares side by side: 6 outer edges, the shared one is left out.
        assertEquals(6, Squares.outline(setOf(Square(0, 0), Square(1, 0))).size)
        // A 3 × 3 block: only its 12 border edges, nothing inside.
        val block = (0..2).flatMap { x -> (0..2).map { y -> Square(x, y) } }.toSet()
        assertEquals(12, Squares.outline(block).size)
        // A hole in the middle gets its own outline: 12 outer + 4 inner.
        assertEquals(16, Squares.outline(block - Square(1, 1)).size)
        assertTrue(Squares.outline(emptySet()).isEmpty())
    }

    @Test
    fun diagonalSquaresAreNoCluster() {
        assertEquals(1, Exploration.largestCluster(setOf(Square(0, 0), Square(1, 1))))
        assertEquals(3, Exploration.largestCluster(setOf(Square(0, 0), Square(1, 0), Square(1, 1), Square(5, 5))))
    }
}

class ContractsTest {
    private val home = LatLon(52.47, 13.40)

    /** Generated targets never exceed today's budget (property test over many seeds). */
    @Test
    fun targetsNeverExceedTheBudget() {
        repeat(500) { seed ->
            val r = Random(seed)
            val budget = r.nextDouble(0.5, 15.0)
            val center = Squares.of(home)
            val claimed = (0 until r.nextInt(0, 400)).mapTo(HashSet()) { Square(center.x + r.nextInt(-30, 30), center.y + r.nextInt(-30, 30)) }
            val missions = ContractDraw.draw(home, claimed, budget, Random(seed))
            for (m in missions.filterIsInstance<Mission.ReachSquares>()) {
                assertTrue("seed $seed: ${ContractDraw.tourMeters(home, m.squares)} > ${budget * 1000}", ContractDraw.tourMeters(home, m.squares) <= budget * 1000)
                assertTrue("seed $seed: targets must be unclaimed", m.squares.none { it in claimed })
                assertEquals(m.squares.size, m.squares.toSet().size)
            }
        }
    }

    @Test
    fun noBudgetNoContractAndTooLittleDataStaysShort() {
        assertTrue(ContractDraw.draw(home, emptySet(), 0.0, Random(1)).isEmpty())
        val short = ContractDraw.draw(home, emptySet(), null, Random(1))
        assertEquals(3, short.size)
        short.filterIsInstance<Mission.ReachSquares>().forEach { assertTrue(ContractDraw.tourMeters(home, it.squares) <= ContractDraw.DEFAULT_BUDGET_KM * 1000) }
        assertEquals(Mission.NewSquares(6), short.last())
    }

    @Test
    fun trackerSignalsEachTargetAndThenDone() {
        val c = Squares.of(home)
        val targets = listOf(Square(c.x + 2, c.y), Square(c.x + 4, c.y))
        val t = MissionTracker(Mission.ReachSquares(targets), emptySet())
        val events = (0..6).flatMap { i -> t.onPoint(Square(c.x + i, c.y).center(), 0) }
        assertEquals(listOf(MissionTracker.Event.TARGET_REACHED, MissionTracker.Event.MISSION_DONE), events)
        assertTrue(t.done)
        assertTrue(MissionTracker.isDone(Mission.ReachSquares(targets), (0..6).map { Square(c.x + it, c.y) }.toSet(), emptySet()))
    }

    @Test
    fun newSquaresCountOnlyNeverClaimedOnes() {
        val c = Squares.of(home)
        val old = (0..2).map { Square(c.x + it, c.y) }.toSet()
        val t = MissionTracker(Mission.NewSquares(3), old)
        val events = (0..5).map { i -> t.onPoint(Square(c.x + i, c.y).center(), 0) }
        // Squares 3, 4 and 5 are new: done at the third one, nothing before.
        assertEquals(listOf(5), events.indices.filter { events[it].isNotEmpty() })
        assertEquals(listOf(MissionTracker.Event.MISSION_DONE), events[5])
        assertTrue(t.done)
        assertFalse(MissionTracker.isDone(Mission.NewSquares(3), old + Square(c.x + 3, c.y), old))
    }

    @Test
    fun headHomeWarnsAtHalfTheBudgetAndAgainWhenStillMovingAway() {
        val h = HeadHome(4_000.0, home)
        fun east(m: Double) = LatLon(home.latitude, home.longitude + m / 67_800)
        assertFalse(h.onPoint(east(1_500.0), 1_500.0))
        assertTrue(h.onPoint(east(2_000.0), 2_000.0))
        assertFalse(h.onPoint(east(2_200.0), 2_200.0))
        assertTrue(h.onPoint(east(2_350.0), 2_350.0))
        assertFalse("heading home: no warning", h.onPoint(east(1_800.0), 2_900.0))
    }
}
