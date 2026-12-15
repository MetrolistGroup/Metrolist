package com.metrolist.android.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.metrolist.android.LocalMiniPlayerBottomInset
import com.metrolist.android.data.HistoryEntry
import com.metrolist.android.data.PlayHistoryRepository
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.profile_plays_count
import com.metrolist.shared.generated.resources.stats_artists
import com.metrolist.shared.generated.resources.stats_busiest
import com.metrolist.shared.generated.resources.stats_day
import com.metrolist.shared.generated.resources.stats_hours_listened
import com.metrolist.shared.generated.resources.stats_minutes_listened
import com.metrolist.shared.generated.resources.stats_month
import com.metrolist.shared.generated.resources.stats_most_played
import com.metrolist.shared.generated.resources.stats_new_songs
import com.metrolist.shared.generated.resources.stats_no_data
import com.metrolist.shared.generated.resources.stats_songs
import com.metrolist.shared.generated.resources.stats_tab_albums
import com.metrolist.shared.generated.resources.stats_tab_artists
import com.metrolist.shared.generated.resources.stats_tab_songs
import com.metrolist.shared.generated.resources.stats_title
import com.metrolist.shared.generated.resources.stats_week
import com.metrolist.shared.generated.resources.stats_year
import com.metrolist.shared.ui.glass.iosMaterial
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private const val STATS_HISTORY_LIMIT = 20000
private const val RANK_LIMIT = 10

private enum class StatsPeriod { DAY, WEEK, MONTH, YEAR }

private enum class RankTab { SONGS, ARTISTS, ALBUMS }

private data class PeriodRange(
    val start: LocalDate,
    val end: LocalDate,
)

private fun rangeFor(
    period: StatsPeriod,
    offset: Int,
): PeriodRange {
    val today = LocalDate.now()
    return when (period) {
        StatsPeriod.DAY -> today.plusDays(offset.toLong()).let { PeriodRange(it, it) }
        StatsPeriod.WEEK -> {
            val start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(offset.toLong())
            PeriodRange(start, start.plusDays(6))
        }
        StatsPeriod.MONTH -> {
            val start = today.withDayOfMonth(1).plusMonths(offset.toLong())
            PeriodRange(start, start.plusMonths(1).minusDays(1))
        }
        StatsPeriod.YEAR -> {
            val start = today.withDayOfYear(1).plusYears(offset.toLong())
            PeriodRange(start, start.plusYears(1).minusDays(1))
        }
    }
}

private fun titleFor(
    period: StatsPeriod,
    range: PeriodRange,
): String {
    val locale = Locale.getDefault()
    return when (period) {
        StatsPeriod.DAY -> range.start.format(DateTimeFormatter.ofPattern("EEEE, d MMM", locale))
        StatsPeriod.WEEK ->
            range.start.format(DateTimeFormatter.ofPattern("d MMM", locale)) +
                " – " + range.end.format(DateTimeFormatter.ofPattern("d MMM", locale))
        StatsPeriod.MONTH -> range.start.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale))
        StatsPeriod.YEAR -> range.start.year.toString()
    }
}

private data class Buckets(
    val minutes: List<Float>,
    val axisLabels: List<String>,
    val bucketLabels: List<String>,
)

private fun bucketize(
    period: StatsPeriod,
    range: PeriodRange,
    entries: List<HistoryEntry>,
): Buckets {
    val locale = Locale.getDefault()
    val zone = java.time.ZoneId.systemDefault()
    fun minutesOf(e: HistoryEntry) = (e.playTimeMs ?: 0L) / 60_000f
    return when (period) {
        StatsPeriod.DAY -> {
            val values = FloatArray(24)
            entries.forEach {
                val hour =
                    java.time.Instant
                        .ofEpochMilli(it.playedAt)
                        .atZone(zone)
                        .hour
                values[hour] += minutesOf(it)
            }
            Buckets(
                values.toList(),
                listOf("00", "06", "12", "18"),
                List(24) { h -> "%02d.00–%02d.00".format(h, (h + 1) % 24) },
            )
        }
        StatsPeriod.WEEK -> {
            val values = FloatArray(7)
            entries.forEach { values[it.localDate(zone).dayOfWeek.ordinal] += minutesOf(it) }
            val names = DayOfWeek.values().toList().map { it.getDisplayName(TextStyle.SHORT, locale) }
            Buckets(values.toList(), DayOfWeek.values().toList().map { it.getDisplayName(TextStyle.NARROW, locale) }, names)
        }
        StatsPeriod.MONTH -> {
            val days = YearMonth.from(range.start).lengthOfMonth()
            val values = FloatArray(days)
            entries.forEach { values[it.localDate(zone).dayOfMonth - 1] += minutesOf(it) }
            val axis = listOf(1, 8, 15, 22, 29).filter { it <= days }.map { it.toString() }
            Buckets(values.toList(), axis, List(days) { d -> range.start.plusDays(d.toLong()).format(DateTimeFormatter.ofPattern("d MMM", locale)) })
        }
        StatsPeriod.YEAR -> {
            val values = FloatArray(12)
            entries.forEach { values[it.localDate(zone).monthValue - 1] += minutesOf(it) }
            val months = (1..12).map { java.time.Month.of(it) }
            Buckets(values.toList(), months.map { it.getDisplayName(TextStyle.NARROW, locale) }, months.map { it.getDisplayName(TextStyle.FULL, locale) })
        }
    }
}

@Composable
fun ProfileStatsScreen(onNavigateBack: () -> Unit) {
    val repository = koinInject<PlayHistoryRepository>()
    var history by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    LaunchedEffect(Unit) {
        history = runCatching { repository.getRecentHistory(limit = STATS_HISTORY_LIMIT) }.getOrDefault(emptyList())
    }

    var period by remember { mutableStateOf(StatsPeriod.DAY) }
    var offset by remember { mutableIntStateOf(0) }
    var rankTab by remember { mutableStateOf(RankTab.SONGS) }

    val range = remember(period, offset) { rangeFor(period, offset) }
    val inRange =
        remember(history, range) {
            history.filter { entry ->
                val date = entry.localDate()
                !date.isBefore(range.start) && !date.isAfter(range.end)
            }
        }
    val buckets = remember(inRange, period, range) { bucketize(period, range, inRange) }
    val totalMinutes = buckets.minutes.sum()
    val busiestIndex = buckets.minutes.indices.maxByOrNull { buckets.minutes[it] }
    val busiestMinutes = busiestIndex?.let { buckets.minutes[it] } ?: 0f

    val firstPlayed =
        remember(history) {
            history
                .groupBy { it.songId }
                .mapValues { (_, list) -> list.minOf { it.playedAt } }
        }
    val newSongs =
        remember(inRange, firstPlayed, range) {
            inRange.map { it.songId }.distinct().count { id ->
                val first = firstPlayed[id] ?: return@count false
                val date =
                    java.time.Instant
                        .ofEpochMilli(first)
                        .atZone(java.time.ZoneId.systemDefault())
                        .toLocalDate()
                !date.isBefore(range.start) && !date.isAfter(range.end)
            }
        }
    val songCount = remember(inRange) { inRange.map { it.songId }.distinct().size }
    val artistCount = remember(inRange) { inRange.mapNotNull { it.primaryArtist() }.distinct().size }
    val ranked =
        remember(inRange, rankTab) {
            when (rankTab) {
                RankTab.SONGS -> rankSongs(inRange, RANK_LIMIT)
                RankTab.ARTISTS -> rankArtists(inRange, RANK_LIMIT)
                RankTab.ALBUMS -> rankAlbums(inRange, RANK_LIMIT)
            }
        }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LocalMiniPlayerBottomInset.current + 24.dp),
    ) {
        item {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.size(44.dp).iosMaterial(CircleShape),
                ) {
                    Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            }
            Text(
                text = stringResource(Res.string.stats_title),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Spacer(Modifier.height(16.dp))
            PeriodTabs(
                selected = period,
                onSelect = {
                    period = it
                    offset = 0
                },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(16.dp))
        }
        item {
            Column(
                modifier =
                    Modifier
                        .padding(horizontal = 16.dp)
                        .fillMaxWidth()
                        .iosMaterial(RoundedCornerShape(28.dp), fill = Color(0xFF1C1C1E).copy(alpha = 0.85f))
                        .padding(20.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { offset -= 1 }) {
                        Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                    Text(
                        text = titleFor(period, range),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { offset += 1 }, enabled = offset < 0) {
                        Icon(MetrolistIcons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                    }
                }
                Spacer(Modifier.height(12.dp))
                val bigNumber: String
                val bigLabel: String
                if (totalMinutes >= 60f) {
                    bigNumber = "%.1f".format(totalMinutes / 60f)
                    bigLabel = stringResource(Res.string.stats_hours_listened)
                } else {
                    bigNumber = totalMinutes.toInt().toString()
                    bigLabel = stringResource(Res.string.stats_minutes_listened)
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(text = bigNumber, fontSize = 56.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = bigLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                }
                if (busiestIndex != null && busiestMinutes > 0f) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text =
                            stringResource(
                                Res.string.stats_busiest,
                                "${buckets.bucketLabels[busiestIndex]} · ${busiestMinutes.toInt().coerceAtLeast(1)}m",
                            ),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(16.dp))
                BarChart(values = buckets.minutes, labels = buckets.axisLabels)
                Spacer(Modifier.height(20.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    CountCell(songCount, stringResource(Res.string.stats_songs), Modifier.weight(1f))
                    CountCell(artistCount, stringResource(Res.string.stats_artists), Modifier.weight(1f))
                    CountCell(newSongs, stringResource(Res.string.stats_new_songs), Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(20.dp))
        }
        item {
            Column(
                modifier =
                    Modifier
                        .padding(horizontal = 16.dp)
                        .fillMaxWidth()
                        .iosMaterial(RoundedCornerShape(28.dp), fill = Color(0xFF1C1C1E).copy(alpha = 0.85f))
                        .padding(20.dp),
            ) {
                Text(
                    text = stringResource(Res.string.stats_most_played),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(12.dp))
                RankTabs(selected = rankTab, onSelect = { rankTab = it })
                Spacer(Modifier.height(8.dp))
                if (ranked.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.stats_no_data),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                } else {
                    ranked.forEachIndexed { index, item ->
                        RankRow(rank = index + 1, item = item, round = rankTab == RankTab.ARTISTS)
                    }
                }
            }
        }
    }
}

@Composable
private fun PeriodTabs(
    selected: StatsPeriod,
    onSelect: (StatsPeriod) -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels =
        listOf(
            StatsPeriod.DAY to stringResource(Res.string.stats_day),
            StatsPeriod.WEEK to stringResource(Res.string.stats_week),
            StatsPeriod.MONTH to stringResource(Res.string.stats_month),
            StatsPeriod.YEAR to stringResource(Res.string.stats_year),
        )
    Row(
        modifier = modifier.fillMaxWidth().iosMaterial(CircleShape).padding(4.dp),
    ) {
        labels.forEach { (value, label) ->
            val isSelected = value == selected
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(if (isSelected) Color.White.copy(alpha = 0.22f) else Color.Transparent)
                        .clickable { onSelect(value) }
                        .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = label, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

@Composable
private fun RankTabs(
    selected: RankTab,
    onSelect: (RankTab) -> Unit,
) {
    val labels =
        listOf(
            RankTab.SONGS to stringResource(Res.string.stats_tab_songs),
            RankTab.ARTISTS to stringResource(Res.string.stats_tab_artists),
            RankTab.ALBUMS to stringResource(Res.string.stats_tab_albums),
        )
    Row(modifier = Modifier.fillMaxWidth().clip(CircleShape).background(Color.White.copy(alpha = 0.08f)).padding(4.dp)) {
        labels.forEach { (value, label) ->
            val isSelected = value == selected
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(if (isSelected) Color.White.copy(alpha = 0.22f) else Color.Transparent)
                        .clickable { onSelect(value) }
                        .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = label, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

@Composable
private fun BarChart(
    values: List<Float>,
    labels: List<String>,
) {
    val barColor = Color.White
    val emptyColor = Color.White.copy(alpha = 0.18f)
    Column(modifier = Modifier.fillMaxWidth()) {
        Canvas(modifier = Modifier.fillMaxWidth().height(140.dp)) {
            val count = values.size.coerceAtLeast(1)
            val slot = size.width / count
            val barWidth = slot * 0.55f
            val maxValue = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)
            val minHeight = 4.dp.toPx()
            values.forEachIndexed { index, value ->
                val height = if (value <= 0f) minHeight else maxOf(minHeight, size.height * (value / maxValue))
                drawRoundRect(
                    color = if (value <= 0f) emptyColor else barColor,
                    topLeft = Offset(index * slot + (slot - barWidth) / 2f, size.height - height),
                    size = Size(barWidth, height),
                    cornerRadius = CornerRadius(barWidth / 2f),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            labels.forEach {
                Text(text = it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CountCell(
    value: Int,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = value.toString(), fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RankRow(
    rank: Int,
    item: RankedItem,
    round: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = rank.toString(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
            textAlign = TextAlign.Center,
        )
        Box(
            modifier =
                Modifier
                    .size(52.dp)
                    .clip(if (round) CircleShape else RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            if (item.thumbnail != null) {
                AsyncImage(
                    model = item.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = stringResource(Res.string.profile_plays_count, item.plays),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
