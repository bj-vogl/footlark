package dev.placeholder.running.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** A run's square with the run's start time, for computing first claims. */
data class SquareRow(val runId: Long, val startedAt: Long, val x: Int, val y: Int)

/** Exploration squares, contracts and monthly goals. */
@Dao
interface ExplorationDao {
    @Query("DELETE FROM run_square WHERE runId = :runId")
    suspend fun deleteSquares(runId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSquares(squares: List<RunSquareEntity>)

    @Transaction
    suspend fun replaceSquares(runId: Long, squares: List<RunSquareEntity>) {
        deleteSquares(runId)
        insertSquares(squares)
    }

    /**
     * Squares of finished, trusted runs (a SUSPECT run the user did not confirm claims nothing,
     * like it sets no record; same rule as RunEntity.effectiveQuality).
     */
    @Query(
        """SELECT s.runId AS runId, r.startedAt AS startedAt, s.x AS x, s.y AS y FROM run_square s JOIN run r ON r.id = s.runId
           WHERE r.status = 'FINISHED' AND (r.qualityConfirmed = 1 OR r.dataQuality IS NULL OR r.dataQuality != 'SUSPECT')""",
    )
    fun observeSquares(): Flow<List<SquareRow>>

    @Query(
        """SELECT s.runId AS runId, r.startedAt AS startedAt, s.x AS x, s.y AS y FROM run_square s JOIN run r ON r.id = s.runId
           WHERE r.status = 'FINISHED' AND (r.qualityConfirmed = 1 OR r.dataQuality IS NULL OR r.dataQuality != 'SUSPECT')""",
    )
    suspend fun squares(): List<SquareRow>

    @Query("SELECT * FROM contract WHERE weekStartEpochDay = :week")
    fun observeContract(week: Long): Flow<ContractEntity?>

    @Query("SELECT * FROM contract WHERE weekStartEpochDay = :week")
    suspend fun contract(week: Long): ContractEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveContract(contract: ContractEntity)

    @Query("SELECT * FROM contract ORDER BY weekStartEpochDay")
    suspend fun contracts(): List<ContractEntity>

    /** Keeps a contract that is already there (restoring a backup). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertContractIfAbsent(contract: ContractEntity)

    @Query("SELECT * FROM exploration_goal ORDER BY month")
    suspend fun explorationGoals(): List<ExplorationGoalEntity>

    /** Keeps a goal that is already there (restoring a backup). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGoalIfAbsent(goal: ExplorationGoalEntity)

    @Query("SELECT * FROM exploration_goal WHERE month = :month")
    fun observeGoal(month: Int): Flow<ExplorationGoalEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveGoal(goal: ExplorationGoalEntity)
}
