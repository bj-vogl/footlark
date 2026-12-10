package dev.placeholder.running.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Weekly goals, pauses and badges. */
@Dao
interface GamificationDao {
    @Insert
    suspend fun insertGoal(goal: WeeklyGoalEntity): Long

    @Query("SELECT * FROM weekly_goal ORDER BY validFromEpochDay, id")
    fun observeGoals(): Flow<List<WeeklyGoalEntity>>

    @Query("SELECT * FROM weekly_goal ORDER BY validFromEpochDay, id")
    suspend fun goals(): List<WeeklyGoalEntity>

    /** Goals set for a week replace each other: only the newest set in a week stays. */
    @Query("DELETE FROM weekly_goal WHERE validFromEpochDay = :epochDay")
    suspend fun deleteGoalsFrom(epochDay: Long)

    @Insert
    suspend fun insertPause(pause: GoalPauseEntity): Long

    @Query("SELECT * FROM goal_pause ORDER BY fromEpochDay")
    fun observePauses(): Flow<List<GoalPauseEntity>>

    @Query("SELECT * FROM goal_pause ORDER BY fromEpochDay")
    suspend fun pauses(): List<GoalPauseEntity>

    @Query("UPDATE goal_pause SET toEpochDay = :toEpochDay WHERE id = :id")
    suspend fun endPause(id: Long, toEpochDay: Long)

    /** Already earned badges are kept as they are (first award wins). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAwards(awards: List<BadgeAwardEntity>): List<Long>

    @Query("SELECT * FROM badge_award ORDER BY awardedAt")
    fun observeAwards(): Flow<List<BadgeAwardEntity>>

    @Query("SELECT * FROM badge_award ORDER BY awardedAt")
    suspend fun awards(): List<BadgeAwardEntity>
}
