package dev.placeholder.running.gamification

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.placeholder.running.R
import dev.placeholder.running.core.gamification.Badge

/** Name of the badge. */
@get:StringRes
val Badge.title: Int
    get() = when (this) {
        Badge.FIRST_RUN -> R.string.badge_first_run
        Badge.FIRST_5K -> R.string.badge_first_5k
        Badge.FIRST_10K -> R.string.badge_first_10k
        Badge.FIRST_HALF -> R.string.badge_first_half
        Badge.TOTAL_50_KM -> R.string.badge_total_50
        Badge.TOTAL_100_KM -> R.string.badge_total_100
        Badge.TOTAL_500_KM -> R.string.badge_total_500
        Badge.TOTAL_1000_KM -> R.string.badge_total_1000
        Badge.RUNS_10 -> R.string.badge_runs_10
        Badge.RUNS_50 -> R.string.badge_runs_50
        Badge.RUNS_100 -> R.string.badge_runs_100
        Badge.WALK_RUN_DONE -> R.string.badge_walk_run
        Badge.FIRST_GOAL_WEEK -> R.string.badge_goal_week
        Badge.STREAK_4 -> R.string.badge_streak_4
        Badge.STREAK_12 -> R.string.badge_streak_12
        Badge.REST_DAYS_4_WEEKS -> R.string.badge_rest_days
        Badge.EFFORT_MONTH -> R.string.badge_effort_month
        Badge.PAUSE_USED -> R.string.badge_pause_used
    }

/** How to earn it, shown for locked badges too. */
@get:StringRes
val Badge.howTo: Int
    get() = when (this) {
        Badge.FIRST_RUN -> R.string.badge_first_run_how
        Badge.FIRST_5K -> R.string.badge_first_5k_how
        Badge.FIRST_10K -> R.string.badge_first_10k_how
        Badge.FIRST_HALF -> R.string.badge_first_half_how
        Badge.TOTAL_50_KM -> R.string.badge_total_50_how
        Badge.TOTAL_100_KM -> R.string.badge_total_100_how
        Badge.TOTAL_500_KM -> R.string.badge_total_500_how
        Badge.TOTAL_1000_KM -> R.string.badge_total_1000_how
        Badge.RUNS_10 -> R.string.badge_runs_10_how
        Badge.RUNS_50 -> R.string.badge_runs_50_how
        Badge.RUNS_100 -> R.string.badge_runs_100_how
        Badge.WALK_RUN_DONE -> R.string.badge_walk_run_how
        Badge.FIRST_GOAL_WEEK -> R.string.badge_goal_week_how
        Badge.STREAK_4 -> R.string.badge_streak_4_how
        Badge.STREAK_12 -> R.string.badge_streak_12_how
        Badge.REST_DAYS_4_WEEKS -> R.string.badge_rest_days_how
        Badge.EFFORT_MONTH -> R.string.badge_effort_month_how
        Badge.PAUSE_USED -> R.string.badge_pause_used_how
    }

/** The medal's symbol: plain text drawn in code, so there is no image asset to license (ASSETS.md). */
private val Badge.symbol: String
    get() = when (this) {
        Badge.FIRST_RUN -> "1"
        Badge.FIRST_5K -> "5K"
        Badge.FIRST_10K -> "10K"
        Badge.FIRST_HALF -> "21K"
        Badge.TOTAL_50_KM -> "50"
        Badge.TOTAL_100_KM -> "100"
        Badge.TOTAL_500_KM -> "500"
        Badge.TOTAL_1000_KM -> "1000"
        Badge.RUNS_10 -> "×10"
        Badge.RUNS_50 -> "×50"
        Badge.RUNS_100 -> "×100"
        Badge.WALK_RUN_DONE -> "W/R"
        Badge.FIRST_GOAL_WEEK -> "✓"
        Badge.STREAK_4 -> "4W"
        Badge.STREAK_12 -> "12W"
        Badge.REST_DAYS_4_WEEKS -> "Zz"
        Badge.EFFORT_MONTH -> "RPE"
        Badge.PAUSE_USED -> "II"
    }

/** A round medal; locked badges are an outline only. */
@Composable
fun BadgeMedal(badge: Badge, earned: Boolean, description: String, modifier: Modifier = Modifier, size: Dp = 52.dp) {
    val scheme = MaterialTheme.colorScheme
    val base = modifier.size(size).semantics { contentDescription = description }
    val shaped = if (earned) {
        base.background(scheme.tertiaryContainer, CircleShape).border(2.dp, scheme.tertiary, CircleShape)
    } else {
        base.border(1.5.dp, scheme.outlineVariant, CircleShape)
    }
    Box(shaped, contentAlignment = Alignment.Center) {
        Text(
            badge.symbol,
            color = if (earned) scheme.onTertiaryContainer else scheme.outline,
            fontWeight = FontWeight.Bold,
            fontSize = if (badge.symbol.length <= 2) 18.sp else if (badge.symbol.length == 3) 15.sp else 12.sp,
            maxLines = 1,
        )
    }
}
