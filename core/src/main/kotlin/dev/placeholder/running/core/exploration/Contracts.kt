package dev.placeholder.running.core.exploration

import dev.placeholder.running.core.analysis.LatLon
import dev.placeholder.running.core.location.Geo
import kotlin.math.roundToInt
import kotlin.random.Random

/** A weekly mission made of squares only. */
sealed interface Mission {
    /** Run through every one of these unclaimed squares (in any order, in one run). */
    data class ReachSquares(val squares: List<Square>) : Mission

    /** Claim this many squares that were never claimed before, in one run. */
    data class NewSquares(val count: Int) : Mission
}

/**
 * Draws the weekly offer: three missions, each reachable and
 * returnable within [budgetKm] from [start], measured as a round trip with [STREET_FACTOR] for
 * detours. Never a target outside the budget; with no budget (rest, symptoms) nothing is offered.
 */
object ContractDraw {
    /** Straight lines are shorter than streets; a common rule of thumb (*heuristic*). */
    const val STREET_FACTOR = 1.3

    /** With too little data for a budget, contracts stay short (*heuristic*). */
    const val DEFAULT_BUDGET_KM = 3.0

    /** A target closer than this to the start would be no mission at all. */
    private const val MIN_TARGET_METERS = 250.0

    fun draw(start: LatLon, claimed: Set<Square>, budgetKm: Double?, random: Random): List<Mission> {
        val budget = (budgetKm ?: DEFAULT_BUDGET_KM)
        if (budget <= 0.0) return emptyList()
        val candidates = unclaimedWithin(start, claimed, budget * 1000 / 2 / STREET_FACTOR)
        val out = mutableListOf<Mission>()
        reach(start, candidates, 3, budget, random)?.let { out += it }
        reach(start, candidates.filter { c -> out.none { m -> m is Mission.ReachSquares && c in m.squares } }, 2, budget, random)?.let { out += it }
        out += Mission.NewSquares(newSquareTarget(budget))
        return out
    }

    /** New squares one run of [budgetKm] can plausibly claim: about 2 per km, at least 3 (*heuristic*). */
    fun newSquareTarget(budgetKm: Double): Int = (budgetKm * 2).roundToInt().coerceIn(3, 30)

    /** Round trip start → targets (nearest first) → start, times [STREET_FACTOR], in metres. */
    fun tourMeters(start: LatLon, squares: List<Square>): Double {
        var at = start
        var total = 0.0
        val left = squares.map { it.center() }.toMutableList()
        while (left.isNotEmpty()) {
            val next = left.minBy { dist(at, it) }
            total += dist(at, next)
            at = next
            left.remove(next)
        }
        return (total + dist(at, start)) * STREET_FACTOR
    }

    private fun reach(start: LatLon, candidates: List<Square>, count: Int, budgetKm: Double, random: Random): Mission.ReachSquares? {
        if (candidates.size < count) return null
        repeat(200) {
            val pick = candidates.shuffled(random).take(count)
            if (tourMeters(start, pick) <= budgetKm * 1000) return Mission.ReachSquares(pick)
        }
        return null
    }

    /** Unclaimed squares whose centre is between [MIN_TARGET_METERS] and [radius] from [start]. */
    private fun unclaimedWithin(start: LatLon, claimed: Set<Square>, radius: Double): List<Square> {
        if (radius < MIN_TARGET_METERS) return emptyList()
        val center = Squares.of(start)
        // A square is at least 191 m wide here, but narrower near the poles: size the search box by its real width.
        val width = Geo.distanceMeters(center.bounds().first.latitude, center.bounds().first.longitude, center.bounds().first.latitude, center.bounds().second.longitude)
            .coerceAtLeast(1.0)
        val r = (radius / width).toInt() + 1
        val out = mutableListOf<Square>()
        for (dx in -r..r) for (dy in -r..r) {
            val s = Square(center.x + dx, center.y + dy)
            if (s in claimed) continue
            val d = dist(start, s.center())
            if (d in MIN_TARGET_METERS..radius) out += s
        }
        return out
    }

    private fun dist(a: LatLon, b: LatLon) = Geo.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)

}

/**
 * Follows one mission during a run (no screen needed during the run): pattern 1 for each
 * target square reached, pattern 2 once the mission is done. [claimedBefore] are the squares
 * already claimed before this run (for [Mission.NewSquares]).
 */
class MissionTracker(private val mission: Mission, private val claimedBefore: Set<Square>) {
    private val visited = HashSet<Square>()
    private var last: LatLon? = null
    private var lastSegment = -1

    var done = false
        private set

    enum class Event { TARGET_REACHED, MISSION_DONE }

    /** Feeds a kept point; [segment] changes after a pause, so no line is bridged across it. */
    fun onPoint(p: LatLon, segment: Int): List<Event> {
        if (done) return emptyList()
        val prev = last.takeIf { segment == lastSegment }
        last = p
        lastSegment = segment
        val squares = if (prev == null) setOf(Squares.of(p)) else Squares.between(prev, p)
        val fresh = squares.filter { visited.add(it) }
        if (fresh.isEmpty()) return emptyList()
        return when (mission) {
            is Mission.ReachSquares -> {
                val hits = fresh.count { it in mission.squares }
                when {
                    hits == 0 -> emptyList()
                    mission.squares.all { it in visited } -> { done = true; listOf(Event.MISSION_DONE) }
                    else -> listOf(Event.TARGET_REACHED)
                }
            }
            is Mission.NewSquares -> {
                if (visited.count { it !in claimedBefore } >= mission.count) {
                    done = true
                    listOf(Event.MISSION_DONE)
                } else {
                    emptyList()
                }
            }
        }
    }

    /** After the run, from the run's stored squares: was the mission done? */
    companion object {
        fun isDone(mission: Mission, runSquares: Set<Square>, claimedBefore: Set<Square>): Boolean = when (mission) {
            is Mission.ReachSquares -> runSquares.containsAll(mission.squares)
            is Mission.NewSquares -> runSquares.count { it !in claimedBefore } >= mission.count
        }
    }
}

/**
 * The head-home warning (pattern 5, a safety cue): once half the budget is run, and again
 * whenever the runner gets another [AGAIN_METERS] farther from the start than at the last warning.
 */
class HeadHome(private val budgetMeters: Double, private val start: LatLon) {
    private var warnedAtDistanceFromStart: Double? = null

    fun onPoint(p: LatLon, runDistanceMeters: Double): Boolean {
        if (budgetMeters <= 0) return false
        val away = Geo.distanceMeters(start.latitude, start.longitude, p.latitude, p.longitude)
        val warned = warnedAtDistanceFromStart
        if (warned == null) {
            if (runDistanceMeters < budgetMeters / 2) return false
            warnedAtDistanceFromStart = away
            return true
        }
        if (away >= warned + AGAIN_METERS) {
            warnedAtDistanceFromStart = away
            return true
        }
        return false
    }

    companion object {
        const val AGAIN_METERS = 300.0
    }
}
