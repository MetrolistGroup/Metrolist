package com.metrolist.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.android.data.HistoryEntry
import com.metrolist.shared.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import java.time.ZoneId

internal data class AchievementStats(
    val longestStreak: Int,
    val musicDays: Int,
    val maxPlaysInDay: Int,
    val distinctSongs: Int,
    val usedRecovery: Boolean,
)

internal enum class Achievement(
    val emoji: String,
    val nameRes: StringResource,
    val descRes: StringResource,
    private val rule: (AchievementStats) -> Boolean,
) {
    STREAK_7("🔥", Res.string.badge_streak_7, Res.string.badge_streak_7_desc, { it.longestStreak >= 7 }),
    STREAK_30("🌙", Res.string.badge_streak_30, Res.string.badge_streak_30_desc, { it.longestStreak >= 30 }),
    STREAK_100("☀️", Res.string.badge_streak_100, Res.string.badge_streak_100_desc, { it.longestStreak >= 100 }),
    STREAK_365("🏆", Res.string.badge_streak_365, Res.string.badge_streak_365_desc, { it.longestStreak >= 365 }),
    DAYS_50("📅", Res.string.badge_days_50, Res.string.badge_days_50_desc, { it.musicDays >= 50 }),
    DAYS_200("💎", Res.string.badge_days_200, Res.string.badge_days_200_desc, { it.musicDays >= 200 }),
    DAY_25("🎧", Res.string.badge_day_25, Res.string.badge_day_25_desc, { it.maxPlaysInDay >= 25 }),
    DAY_100("⚡", Res.string.badge_day_100, Res.string.badge_day_100_desc, { it.maxPlaysInDay >= 100 }),
    SONGS_100("🧭", Res.string.badge_songs_100, Res.string.badge_songs_100_desc, { it.distinctSongs >= 100 }),
    SONGS_1000("📚", Res.string.badge_songs_1000, Res.string.badge_songs_1000_desc, { it.distinctSongs >= 1000 }),
    COMEBACK("♻️", Res.string.badge_comeback, Res.string.badge_comeback_desc, { it.usedRecovery }),
    ;

    fun isUnlocked(stats: AchievementStats): Boolean = rule(stats)
}

internal fun computeAchievementStats(
    history: List<HistoryEntry>,
    streak: ListeningStreak,
    recoveries: List<StreakRecovery>,
    zone: ZoneId = ZoneId.systemDefault(),
): AchievementStats {
    val maxPlaysInDay =
        history
            .filter { it.playedAt > 0L }
            .groupingBy { it.localDate(zone) }
            .eachCount()
            .values
            .maxOrNull() ?: 0
    return AchievementStats(
        longestStreak = streak.longest,
        musicDays = streak.musicDays,
        maxPlaysInDay = maxPlaysInDay,
        distinctSongs = history.mapTo(mutableSetOf()) { it.songId }.size,
        usedRecovery = recoveries.isNotEmpty(),
    )
}

@Composable
internal fun AchievementsSection(stats: AchievementStats) {
    val unlocked = Achievement.entries.count { it.isUnlocked(stats) }
    Text(
        text = stringResource(Res.string.achievements_title),
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
    )
    Text(
        text = stringResource(Res.string.achievements_progress, unlocked, Achievement.entries.size),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))
    Achievement.entries.chunked(2).forEach { pair ->
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            pair.forEach { badge ->
                AchievementCard(badge, badge.isUnlocked(stats), Modifier.weight(1f))
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun AchievementCard(
    badge: Achievement,
    unlocked: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(20.dp))
                .alpha(if (unlocked) 1f else 0.4f)
                .padding(14.dp),
    ) {
        Text(text = if (unlocked) badge.emoji else "🔒", fontSize = 28.sp)
        Spacer(Modifier.height(6.dp))
        Text(text = stringResource(badge.nameRes), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text(
            text = stringResource(badge.descRes),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
