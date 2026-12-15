package com.metrolist.android.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import com.metrolist.android.data.HistoryEntry
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.streak_level_beacon
import com.metrolist.shared.generated.resources.streak_level_bonfire
import com.metrolist.shared.generated.resources.streak_level_candle
import com.metrolist.shared.generated.resources.streak_level_comet
import com.metrolist.shared.generated.resources.streak_level_lamp
import com.metrolist.shared.generated.resources.streak_level_sun
import com.metrolist.shared.generated.resources.streak_level_torch
import com.metrolist.shared.generated.resources.streak_level_welding
import org.jetbrains.compose.resources.StringResource
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal data class RankedItem(
    val key: String,
    val title: String,
    val subtitle: String,
    val thumbnail: String?,
    val plays: Int,
)

internal fun HistoryEntry.primaryArtist(): String? = artists.split(", ").firstOrNull { it.isNotBlank() }

internal fun HistoryEntry.localDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli(playedAt).atZone(zone).toLocalDate()

internal fun rankSongs(
    entries: List<HistoryEntry>,
    limit: Int,
): List<RankedItem> =
    entries
        .groupBy { it.songId }
        .map { (id, list) ->
            val first = list.first()
            RankedItem(id, first.title, first.artists, first.thumbnailUrl, list.size)
        }.sortedByDescending { it.plays }
        .take(limit)

internal fun rankArtists(
    entries: List<HistoryEntry>,
    limit: Int,
): List<RankedItem> =
    entries
        .filter { it.primaryArtist() != null }
        .groupBy { it.primaryArtist().orEmpty() }
        .map { (name, list) ->
            val topSong = list.groupBy { it.songId }.maxByOrNull { it.value.size }?.value?.first()
            RankedItem(name, name, topSong?.title.orEmpty(), topSong?.thumbnailUrl, list.size)
        }.sortedByDescending { it.plays }
        .take(limit)

internal fun rankAlbums(
    entries: List<HistoryEntry>,
    limit: Int,
): List<RankedItem> =
    entries
        .filter { !it.album.isNullOrBlank() }
        .groupBy { it.album.orEmpty() }
        .map { (album, list) ->
            val first = list.first()
            RankedItem(album, album, first.primaryArtist().orEmpty(), first.thumbnailUrl, list.size)
        }.sortedByDescending { it.plays }
        .take(limit)

internal data class ListeningStreak(
    val current: Int,
    val longest: Int,
    val musicDays: Int,
)

internal fun computeStreaks(playedAtMillis: List<Long>): ListeningStreak {
    val zone = ZoneId.systemDefault()
    val days =
        playedAtMillis
            .filter { it > 0L }
            .mapTo(sortedSetOf<LocalDate>()) { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
    if (days.isEmpty()) return ListeningStreak(0, 0, 0)

    var longest = 0
    var run = 0
    var previous: LocalDate? = null
    for (day in days) {
        run = if (previous != null && previous.plusDays(1) == day) run + 1 else 1
        if (run > longest) longest = run
        previous = day
    }

    val today = LocalDate.now(zone)
    var cursor = if (today in days) today else today.minusDays(1)
    var current = 0
    while (cursor in days) {
        current++
        cursor = cursor.minusDays(1)
    }
    return ListeningStreak(current, longest, days.size)
}

internal enum class FlameTier(
    val days: Int,
    val nameRes: StringResource,
    val top: Color,
    val bottom: Color,
) {
    CANDLE(1, Res.string.streak_level_candle, Color(0xFFFFC107), Color(0xFFFF8F00)),
    LAMP(7, Res.string.streak_level_lamp, Color(0xFFFFA726), Color(0xFFE65100)),
    TORCH(14, Res.string.streak_level_torch, Color(0xFFFF7043), Color(0xFFC62828)),
    BONFIRE(30, Res.string.streak_level_bonfire, Color(0xFFFF5252), Color(0xFFD81B60)),
    BEACON(61, Res.string.streak_level_beacon, Color(0xFFFF4DD2), Color(0xFF7B1FA2)),
    WELDING(91, Res.string.streak_level_welding, Color(0xFF40C4FF), Color(0xFF2962FF)),
    COMET(183, Res.string.streak_level_comet, Color(0xFFB388FF), Color(0xFF4527A0)),
    SUN(365, Res.string.streak_level_sun, Color(0xFFFFD54F), Color(0xFFFFA000)),
    ;

    companion object {
        fun forStreak(days: Int): FlameTier? = entries.lastOrNull { it.days <= days }

        fun nextAfter(days: Int): FlameTier? = entries.firstOrNull { it.days > days }
    }
}

@Composable
internal fun FlameIcon(
    top: Color,
    bottom: Color,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val outer =
                Path().apply {
                    moveTo(w * 0.5f, 0f)
                    cubicTo(w * 0.62f, h * 0.22f, w * 0.95f, h * 0.45f, w * 0.88f, h * 0.72f)
                    cubicTo(w * 0.82f, h * 0.95f, w * 0.62f, h, w * 0.5f, h)
                    cubicTo(w * 0.38f, h, w * 0.18f, h * 0.95f, w * 0.12f, h * 0.72f)
                    cubicTo(w * 0.05f, h * 0.45f, w * 0.38f, h * 0.22f, w * 0.5f, 0f)
                    close()
                }
            drawPath(outer, Brush.verticalGradient(listOf(top, bottom)))
            val inner =
                Path().apply {
                    moveTo(w * 0.5f, h * 0.46f)
                    cubicTo(w * 0.6f, h * 0.58f, w * 0.72f, h * 0.68f, w * 0.66f, h * 0.82f)
                    cubicTo(w * 0.62f, h * 0.93f, w * 0.55f, h * 0.95f, w * 0.5f, h * 0.95f)
                    cubicTo(w * 0.45f, h * 0.95f, w * 0.38f, h * 0.93f, w * 0.34f, h * 0.82f)
                    cubicTo(w * 0.28f, h * 0.68f, w * 0.4f, h * 0.58f, w * 0.5f, h * 0.46f)
                    close()
                }
            drawPath(inner, Color.White.copy(alpha = 0.92f))
        }
    }
}
