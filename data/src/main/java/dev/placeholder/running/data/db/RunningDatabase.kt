package dev.placeholder.running.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * The app's only database. Version 1 is the first schema (exported to data/schemas).
 * Never use destructive migration once real runs exist (hard rule: recorded runs must never be lost): every later
 * version needs a Migration (or AutoMigration) and a migration test (see MigrationTest).
 */
@Database(
    entities = [
        RunEntity::class, TrackPointEntity::class, WeeklyGoalEntity::class, GoalPauseEntity::class, BadgeAwardEntity::class,
        RunSquareEntity::class, ContractEntity::class, ExplorationGoalEntity::class,
    ],
    version = 7,
    exportSchema = true,
    autoMigrations = [
        // 1 -> 2: nullable columns best5kMs, best10kMs, bestHalfMs. Existing rows keep all data.
        AutoMigration(from = 1, to = 2),
        // 2 -> 3 (coach groundwork): effortRpe, feeling, dataQuality, qualityReasons, droppedPoints
        // (nullable) and qualityConfirmed (default 0).
        AutoMigration(from = 2, to = 3),
        // 3 -> 4: nullable intervalPlan and planMode.
        AutoMigration(from = 3, to = 4),
        // 4 -> 5: nullable bestMarathonMs; new tables weekly_goal, goal_pause, badge_award.
        AutoMigration(from = 4, to = 5),
        // 5 -> 6: new tables run_square, contract, exploration_goal; runs unchanged.
        AutoMigration(from = 5, to = 6),
        // 6 -> 7: nullable run.steps; existing runs keep everything and show no steps.
        AutoMigration(from = 6, to = 7),
    ],
)
abstract class RunningDatabase : RoomDatabase() {
    abstract fun runDao(): RunDao

    abstract fun gamificationDao(): GamificationDao

    abstract fun explorationDao(): ExplorationDao

    companion object {
        const val NAME = "running.db"

        fun create(context: Context): RunningDatabase =
            Room.databaseBuilder(context.applicationContext, RunningDatabase::class.java, NAME).build()
    }
}
