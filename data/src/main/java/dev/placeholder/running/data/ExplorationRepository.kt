package dev.placeholder.running.data

import dev.placeholder.running.core.analysis.LatLon
import dev.placeholder.running.core.exploration.Claim
import dev.placeholder.running.core.exploration.ContractDraw
import dev.placeholder.running.core.exploration.Exploration
import dev.placeholder.running.core.exploration.Mission
import dev.placeholder.running.core.exploration.MissionTracker
import dev.placeholder.running.core.exploration.Square
import dev.placeholder.running.core.stats.Stats
import dev.placeholder.running.data.db.ContractEntity
import dev.placeholder.running.data.db.ExplorationGoalEntity
import dev.placeholder.running.data.db.RunningDatabase
import dev.placeholder.running.data.db.SquareRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.random.Random

/** This week's contract as the screens see it. */
data class WeeklyContract(
    val weekStart: LocalDate,
    val offers: List<Mission>,
    val chosen: Mission?,
    val canRedraw: Boolean,
    val start: LatLon,
)

/** Exploration squares, weekly contract and monthly goal. */
class ExplorationRepository(private val db: RunningDatabase, private val random: () -> Random = { Random.Default }) {
    private val dao = db.explorationDao()

    /** First claim per square, following every added, edited or deleted run. */
    val claims: Flow<List<Claim>> = dao.observeSquares().map(::claimsOf)

    suspend fun claimsNow(): List<Claim> = claimsOf(dao.squares())

    /** Squares claimed before [runId]'s start (for "new squares" in that run). */
    suspend fun claimedBefore(startedAt: Long): Set<Square> =
        dao.squares().filter { it.startedAt < startedAt }.mapTo(HashSet()) { Square(it.x, it.y) }

    suspend fun squaresOf(runId: Long): Set<Square> = dao.squares().filter { it.runId == runId }.mapTo(HashSet()) { Square(it.x, it.y) }

    fun goal(month: YearMonth): Flow<Int?> = dao.observeGoal(month.key()).map { it?.target }

    suspend fun setGoal(month: YearMonth, target: Int) = dao.saveGoal(ExplorationGoalEntity(month.key(), target.coerceIn(1, 500)))

    fun contract(weekStart: LocalDate): Flow<WeeklyContract?> = dao.observeContract(weekStart.toEpochDay()).map { it?.toContract() }

    /**
     * This week's offer, drawn once per week around [start] (the latest run's start) within
     * [budgetKm]; null when nothing can be offered (no budget, no runs yet).
     */
    suspend fun offerFor(today: LocalDate, start: LatLon?, budgetKm: Double?): WeeklyContract? {
        val week = Stats.weekStart(today)
        dao.contract(week.toEpochDay())?.let { return it.toContract() }
        if (start == null) return null
        val offers = ContractDraw.draw(start, claimedSet(), budgetKm, random())
        if (offers.isEmpty()) return null
        val row = ContractEntity(week.toEpochDay(), MissionCodec.write(offers), startLat = start.latitude, startLon = start.longitude)
        dao.saveContract(row)
        return row.toContract()
    }

    suspend fun choose(weekStart: LocalDate, index: Int) {
        val row = dao.contract(weekStart.toEpochDay()) ?: return
        if (index in MissionCodec.read(row.offers).indices) dao.saveContract(row.copy(chosenIndex = index))
    }

    /** One redraw per week: a fresh offer, nothing kept. */
    suspend fun redraw(weekStart: LocalDate, budgetKm: Double?) {
        val row = dao.contract(weekStart.toEpochDay()) ?: return
        if (row.redraws >= MAX_REDRAWS) return
        val offers = ContractDraw.draw(LatLon(row.startLat, row.startLon), claimedSet(), budgetKm, random())
        if (offers.isEmpty()) return
        dao.saveContract(row.copy(offers = MissionCodec.write(offers), chosenIndex = null, redraws = row.redraws + 1))
    }

    /** Was the kept mission done by a run of that week? Computed from the runs' squares, never stored. */
    suspend fun isDone(contract: WeeklyContract, zone: ZoneId): Boolean {
        val mission = contract.chosen ?: return false
        val rows = dao.squares()
        val from = contract.weekStart.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = contract.weekStart.plusWeeks(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return rows.filter { it.startedAt in from until to }.groupBy { it.runId }.any { (_, own) ->
            val started = own.first().startedAt
            val before = rows.filter { it.startedAt < started }.mapTo(HashSet()) { Square(it.x, it.y) }
            MissionTracker.isDone(mission, own.mapTo(HashSet()) { Square(it.x, it.y) }, before)
        }
    }

    private suspend fun claimedSet(): Set<Square> = dao.squares().mapTo(HashSet()) { Square(it.x, it.y) }

    private fun claimsOf(rows: List<SquareRow>): List<Claim> = Exploration.claims(
        rows.groupBy { it.runId }.map { (id, own) -> Triple(id, own.first().startedAt, own.mapTo(HashSet()) { Square(it.x, it.y) }) },
    )

    private fun ContractEntity.toContract(): WeeklyContract {
        val offers = MissionCodec.read(offers)
        return WeeklyContract(LocalDate.ofEpochDay(weekStartEpochDay), offers, chosenIndex?.let(offers::getOrNull), redraws < MAX_REDRAWS, LatLon(startLat, startLon))
    }

    private fun YearMonth.key() = year * 100 + monthValue

    companion object {
        const val MAX_REDRAWS = 1

        fun monthOf(millis: Long, zone: ZoneId): YearMonth = YearMonth.from(Instant.ofEpochMilli(millis).atZone(zone))
    }
}

/** Missions as text in the database: "R:x,y;x,y" or "N:6", offers separated by "|". */
object MissionCodec {
    fun write(missions: List<Mission>): String = missions.joinToString("|") { m ->
        when (m) {
            is Mission.ReachSquares -> "R:" + m.squares.joinToString(";") { "${it.x},${it.y}" }
            is Mission.NewSquares -> "N:${m.count}"
        }
    }

    fun read(text: String): List<Mission> = text.split("|").mapNotNull { part ->
        runCatching {
            when {
                part.startsWith("R:") -> Mission.ReachSquares(
                    part.removePrefix("R:").split(";").map { xy -> xy.split(",").let { Square(it[0].toInt(), it[1].toInt()) } },
                )
                part.startsWith("N:") -> Mission.NewSquares(part.removePrefix("N:").toInt())
                else -> null
            }
        }.getOrNull()
    }
}
