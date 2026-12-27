package com.metrolist.shared.ui.statistics

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.statistics_chart_detail
import com.metrolist.shared.generated.resources.statistics_chart_hour
import com.metrolist.shared.generated.resources.statistics_chart_less
import com.metrolist.shared.generated.resources.statistics_chart_listens
import com.metrolist.shared.generated.resources.statistics_chart_more
import com.metrolist.shared.generated.resources.statistics_chart_range
import com.metrolist.shared.ui.components.LazyListScrollbar
import com.metrolist.shared.ui.screens.StatisticsPeriod
import com.metrolist.shared.ui.utils.carouselScroll
import com.metrolist.shared.utils.isDesktop
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.Instant

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ActivityHeatmap(
    dailyStats: Map<String, Int>,
    period: StatisticsPeriod,
    dateRange: StatisticsDateRange? = null,
) {
    val formatter = rememberStatisticsFormatter()
    val today = dateRange?.end ?: Clock.System.todayIn(TimeZoneContext.System.currentTimeZone())
    val firstDate =
        remember(today, dailyStats, period, dateRange) {
            dateRange?.start
                ?: if (period == StatisticsPeriod.ALL) {
                    dailyStats.entries
                        .asSequence()
                        .filter { it.value > 0 }
                        .mapNotNull { runCatching { LocalDate.parse(it.key) }.getOrNull() }
                        .filter { it <= today }
                        .minOrNull()
                } else {
                    Instant.fromEpochMilliseconds(period.epochRange().first).toLocalDateTime(TimeZoneContext.System.currentTimeZone()).date
                }
        }
    val weeks =
        remember(today, dailyStats, firstDate, period, dateRange) {
            listeningActivityWeeks(
                today = today,
                counts = dailyStats,
                firstDate = firstDate,
                showFullRange = dateRange != null || period == StatisticsPeriod.ALL,
            )
        }
    val days = remember(weeks) { weeks.flatten().filterNotNull() }
    val buckets = remember(days) { listeningCountBuckets(days.maxOf { it.count }) }
    var selectedDate by remember(today, dailyStats, firstDate, period, dateRange) { mutableStateOf(today) }
    val selectedDay = days.firstOrNull { it.date == selectedDate } ?: days.last()
    val listState = rememberLazyListState()
    val viewportSize by remember(listState) { derivedStateOf { listState.layoutInfo.viewportSize } }
    val labelHeight =
        with(LocalDensity.current) {
            MaterialTheme.typography.labelMedium.lineHeight
                .toDp()
        }
    val monthHeaderHeight = labelHeight + 8.dp
    val minimumCellSize = 28.dp.coerceAtLeast(labelHeight + 4.dp)
    val monday = today.minus(today.dayOfWeek.ordinal, DateTimeUnit.DAY)
    val weekdayLabels = (0..6).map { formatter.weekday(monday.plus(it, DateTimeUnit.DAY)) }
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium
    val weekdayWidth =
        with(LocalDensity.current) {
            weekdayLabels.maxOf { textMeasurer.measure(it, labelStyle).size.width }.toDp()
        }
    val monthLabelsByWeek =
        remember(weeks) {
            buildMap {
                weeks.forEachIndexed { index, week ->
                    val day =
                        week.filterNotNull().firstOrNull { it.date.day == 1 }
                            ?: week.filterNotNull().firstOrNull()?.takeIf { index == 0 }
                    if (day != null) put(index, day.date)
                }
            }
        }
    // Week rows keep their height on resize, so only the column layout has to follow the viewport.
    LaunchedEffect(weeks.size, if (isDesktop) Unit else viewportSize) {
        if (weeks.isNotEmpty()) {
            listState.scrollToItem(weeks.lastIndex)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChartDetail(formatter.date(selectedDate), selectedDay.count, formatter)
        if (isDesktop) {
            ActivityWeekRows(
                weeks = weeks,
                weekdayLabels = weekdayLabels,
                monthLabelsByWeek = monthLabelsByWeek,
                listState = listState,
                rowHeight = minimumCellSize,
                selectedDate = selectedDate,
                buckets = buckets,
                formatter = formatter,
            ) { selectedDate = it }
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val density = LocalDensity.current
                val availableGridWidthPx = with(density) { (maxWidth - weekdayWidth - 8.dp).coerceAtLeast(0.dp).toPx() }
                val fittedCellSize = with(density) { (availableGridWidthPx / weeks.size.coerceAtLeast(1)).toInt().toDp() }
                val cellSizePx =
                    with(density) {
                        fittedCellSize.coerceIn(minimumCellSize, minimumCellSize.coerceAtLeast(32.dp)).roundToPx()
                    }.coerceAtLeast(1)
                val cellSize = with(density) { cellSizePx.toDp() }
                val fitsInViewport = weeks.size.toLong() * cellSizePx.toLong() <= availableGridWidthPx.toLong()
                val rowWidth =
                    if (fitsInViewport) {
                        (with(density) { (cellSizePx * weeks.size).toDp() } + weekdayWidth + 8.dp).coerceAtMost(maxWidth)
                    } else {
                        maxWidth
                    }
                Row(
                    Modifier.width(rowWidth).align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column {
                        Spacer(Modifier.height(monthHeaderHeight))
                        weekdayLabels.forEach { label ->
                            Box(Modifier.height(cellSize), contentAlignment = Alignment.CenterStart) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    LazyRow(
                        state = listState,
                        modifier = Modifier.weight(1f).carouselScroll(listState),
                    ) {
                        items(
                            count = weeks.size,
                            key = { weekIndex -> weeks[weekIndex].firstNotNullOfOrNull { it?.date?.toString() } ?: weekIndex },
                        ) { weekIndex ->
                            val week = weeks[weekIndex]
                            Column(Modifier.width(cellSize)) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(monthHeaderHeight)
                                        .padding(start = 4.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    monthLabelsByWeek[weekIndex]?.let { date ->
                                        Text(
                                            text = formatter.month(date),
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.wrapContentWidth(Alignment.Start, unbounded = true),
                                        )
                                    }
                                }
                                week.forEach { day ->
                                    if (day == null) {
                                        Spacer(Modifier.size(cellSize))
                                    } else {
                                        HeatmapCell(
                                            day,
                                            cellSize,
                                            day.date == selectedDate,
                                            buckets,
                                            formatter,
                                        ) { selectedDate = day.date }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            ChartScrollIndicator(listState, weeks.size)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(Res.string.statistics_chart_less), style = MaterialTheme.typography.labelMedium)
                Text(stringResource(Res.string.statistics_chart_more), style = MaterialTheme.typography.labelMedium)
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                buckets.forEachIndexed { index, range ->
                    val label =
                        if (range.first == range.last) {
                            formatter.number(range.first.toLong())
                        } else {
                            stringResource(
                                Res.string.statistics_chart_range,
                                formatter.number(range.first.toLong()),
                                formatter.number(range.last.toLong()),
                            )
                        }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(16.dp).clip(RoundedCornerShape(5.dp)).background(activityColor(index, buckets.lastIndex)))
                        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private const val VISIBLE_WEEK_ROWS = 8

@Composable
private fun ActivityWeekRows(
    weeks: List<List<StatisticsDay?>>,
    weekdayLabels: List<String>,
    monthLabelsByWeek: Map<Int, LocalDate>,
    listState: LazyListState,
    rowHeight: Dp,
    selectedDate: LocalDate,
    buckets: List<IntRange>,
    formatter: StatisticsFormatter,
    onSelect: (LocalDate) -> Unit,
) {
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium
    val monthWidth =
        with(LocalDensity.current) {
            monthLabelsByWeek.values
                .maxOfOrNull { textMeasurer.measure(formatter.month(it), labelStyle).size.width }
                ?.toDp() ?: 0.dp
        } + 8.dp
    val scrollbarSpace = 16.dp

    Column {
        Row(Modifier.fillMaxWidth().padding(end = scrollbarSpace)) {
            Spacer(Modifier.width(monthWidth))
            weekdayLabels.forEach { label ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(label, style = labelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(rowHeight * weeks.size.coerceAtMost(VISIBLE_WEEK_ROWS))) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(end = scrollbarSpace)) {
                items(
                    count = weeks.size,
                    key = { weekIndex -> weeks[weekIndex].firstNotNullOfOrNull { it?.date?.toString() } ?: weekIndex },
                ) { weekIndex ->
                    Row(Modifier.fillMaxWidth().height(rowHeight), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(monthWidth)) {
                            monthLabelsByWeek[weekIndex]?.let { date ->
                                Text(formatter.month(date), style = labelStyle, maxLines = 1, softWrap = false)
                            }
                        }
                        weeks[weekIndex].forEach { day ->
                            if (day == null) {
                                Spacer(Modifier.weight(1f))
                            } else {
                                HeatmapCell(
                                    day,
                                    rowHeight,
                                    day.date == selectedDate,
                                    buckets,
                                    formatter,
                                    Modifier.weight(1f).height(rowHeight),
                                ) { onSelect(day.date) }
                            }
                        }
                    }
                }
            }
            LazyListScrollbar(listState, Modifier.align(Alignment.CenterEnd))
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HeatmapCell(
    day: StatisticsDay,
    cellSize: Dp,
    selected: Boolean,
    buckets: List<IntRange>,
    formatter: StatisticsFormatter,
    modifier: Modifier = Modifier.size(cellSize),
    onSelect: () -> Unit,
) {
    val label = remember(day.date, formatter) { formatter.date(day.date) }
    val description = chartDescription(label, day.count, formatter)
    val corner = animateDpAsState(cellSize * if (selected) 0.4f else 0.12f, MaterialTheme.motionScheme.fastSpatialSpec())
    val inset = animateDpAsState(if (selected) 2.dp else 4.dp, MaterialTheme.motionScheme.fastSpatialSpec())
    val bucket = buckets.indexOfFirst { day.count in it }
    val color = activityColor(bucket, buckets.lastIndex)
    val outline = MaterialTheme.colorScheme.onSurface
    Canvas(modifier.chartSelection(description, selected, onSelect)) {
        val padding = inset.value.toPx()
        val bounds = Size((size.width - padding * 2).coerceAtLeast(0f), (size.height - padding * 2).coerceAtLeast(0f))
        val radius = CornerRadius(corner.value.toPx())
        drawRoundRect(color, Offset(padding, padding), bounds, radius)
        if (selected) drawRoundRect(outline, Offset(padding, padding), bounds, radius, style = Stroke(2.dp.toPx()))
    }
}

@Composable
private fun activityColor(
    bucket: Int,
    lastBucket: Int,
): Color =
    if (bucket == 0) {
        MaterialTheme.colorScheme.surfaceContainerHighest
    } else {
        lerp(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.primary, bucket.toFloat() / lastBucket)
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun HourlyActivityChart(hourlyStats: Map<Int, Int>) {
    val formatter = rememberStatisticsFormatter()
    val counts = remember(hourlyStats) { (0..23).map { hourlyStats[it]?.coerceAtLeast(0) ?: 0 } }
    val ticks = remember(counts) { listeningCountTicks(counts.max()) }
    var selectedHour by remember(hourlyStats) { mutableIntStateOf(counts.indices.maxBy { counts[it] }) }
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val axisColor = MaterialTheme.colorScheme.outline
    val chartHeight = 144.dp
    val tickLabelHeight =
        with(LocalDensity.current) {
            MaterialTheme.typography.labelSmall.lineHeight
                .toDp()
        }
    val scroll = rememberScrollState()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChartDetail(formatter.hour(selectedHour), counts[selectedHour], formatter)
        Text(
            stringResource(Res.string.statistics_chart_listens),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column {
                Column(
                    Modifier.height(chartHeight + tickLabelHeight),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End,
                ) {
                    ticks.asReversed().forEach { tick ->
                        Text(
                            formatter.number(tick),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                val plotWidth = maxWidth.coerceAtLeast((if (isDesktop) 24.dp else 48.dp) * 24)
                val slotWidthPx = with(LocalDensity.current) { (plotWidth / 24).toPx() }
                LaunchedEffect(hourlyStats, scroll.viewportSize, slotWidthPx) {
                    scroll.scrollTo((slotWidthPx * (selectedHour + 0.5f) - scroll.viewportSize / 2f).toInt().coerceAtLeast(0))
                }
                Column(Modifier.carouselScroll(scroll).horizontalScroll(scroll).width(plotWidth)) {
                    Box(Modifier.fillMaxWidth().padding(top = tickLabelHeight / 2).height(chartHeight)) {
                        Canvas(Modifier.fillMaxSize()) {
                            ticks.forEach { tick ->
                                val y = size.height * (1f - tick.toFloat() / ticks.last())
                                drawLine(if (tick == 0L) axisColor else gridColor, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                            }
                            val axisX = if (isRtl) size.width else 0f
                            drawLine(axisColor, Offset(axisX, 0f), Offset(axisX, size.height), 1.dp.toPx())
                        }
                        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) {
                            counts.forEachIndexed { hour, count ->
                                HourlyBar(
                                    hour,
                                    count,
                                    hour == selectedHour,
                                    ticks.last(),
                                    chartHeight,
                                    formatter,
                                    Modifier.weight(1f).fillMaxHeight(),
                                ) { selectedHour = hour }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        (0..23).forEach { hour ->
                            Box(
                                Modifier.weight(1f).height(28.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (hour == selectedHour) {
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 1.dp)
                                            .clip(MaterialTheme.shapes.small)
                                            .background(MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            formatter.number(hour.toLong()),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                    }
                                } else if (hour % 3 == 0 || hour == 23) {
                                    Text(formatter.number(hour.toLong()), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
        ChartScrollIndicator(scroll)
        Text(
            stringResource(Res.string.statistics_chart_hour),
            Modifier.align(Alignment.End),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ChartDetail(
    label: String,
    count: Int,
    formatter: StatisticsFormatter,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            label,
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            formatter.number(count.toLong()),
            style = MaterialTheme.typography.titleLargeEmphasized,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            stringResource(Res.string.statistics_chart_listens),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HourlyBar(
    hour: Int,
    count: Int,
    selected: Boolean,
    maximum: Long,
    chartHeight: Dp,
    formatter: StatisticsFormatter,
    modifier: Modifier,
    onSelect: () -> Unit,
) {
    val label = remember(hour, formatter) { formatter.hour(hour) }
    val description = chartDescription(label, count, formatter)
    val fraction =
        animateFloatAsState(listeningBarFraction(count, maximum, 4.dp / chartHeight), MaterialTheme.motionScheme.defaultSpatialSpec())
    val color =
        animateColorAsState(
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
            MaterialTheme.motionScheme.fastEffectsSpec(),
        )
    val width = animateFloatAsState(if (selected) 0.7f else 0.55f, MaterialTheme.motionScheme.fastSpatialSpec())
    val emptyColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    Canvas(modifier.chartSelection(description, selected, onSelect)) {
        if (count > 0) {
            val barWidth = size.width * width.value.coerceIn(0f, 1f)
            val barHeight = size.height * fraction.value.coerceIn(0f, 1f)
            val x = (size.width - barWidth) / 2f
            val y = size.height - barHeight
            val radius = minOf(3.dp.toPx(), barHeight / 2f)
            drawRoundRect(color.value, Offset(x, y), Size(barWidth, barHeight), CornerRadius(radius))
            drawRect(color.value, Offset(x, y + barHeight / 2f), Size(barWidth, barHeight / 2f))
        } else {
            drawRoundRect(
                emptyColor,
                Offset((size.width - 10.dp.toPx()) / 2f, size.height - 2.dp.toPx()),
                Size(10.dp.toPx(), 2.dp.toPx()),
                CornerRadius(1.dp.toPx()),
            )
        }
    }
}

@Composable
private fun chartDescription(
    label: String,
    count: Int,
    formatter: StatisticsFormatter,
): String =
    stringResource(
        Res.string.statistics_chart_detail,
        label,
        stringResource(Res.string.statistics_chart_listens),
        formatter.number(count.toLong()),
    )

@Composable
private fun Modifier.chartSelection(
    description: String,
    isSelected: Boolean,
    onSelect: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val select by rememberUpdatedState(onSelect)
    LaunchedEffect(source) {
        source.interactions.collect { interaction ->
            if (interaction is HoverInteraction.Enter || interaction is PressInteraction.Press ||
                interaction is FocusInteraction.Focus
            ) {
                select()
            }
        }
    }
    return clickable(source, indication = null, role = Role.Button, onClick = onSelect)
        .semantics {
            contentDescription = description
            selected = isSelected
        }
}

@Composable
private fun ChartScrollIndicator(
    state: LazyListState,
    totalItems: Int,
) {
    val layoutInfo = state.layoutInfo
    val visibleItems = layoutInfo.visibleItemsInfo
    if (totalItems <= 0 || visibleItems.isEmpty()) return
    val itemSize = visibleItems.first().size
    if (itemSize <= 0) return
    val viewportSize = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).coerceAtLeast(1)
    val totalContentSize = totalItems.toLong() * itemSize.toLong()
    val maxScroll = (totalContentSize - viewportSize).coerceAtLeast(0L)
    if (maxScroll == 0L) return
    val scrollOffset =
        (state.firstVisibleItemIndex.toLong() * itemSize.toLong() + state.firstVisibleItemScrollOffset.toLong())
            .coerceIn(0L, maxScroll)
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val thumb = MaterialTheme.colorScheme.outline
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
        val thumbWidth = (size.width * viewportSize.toFloat() / totalContentSize.toFloat()).coerceIn(size.height, size.width)
        val progress = (scrollOffset.toDouble() / maxScroll.toDouble()).toFloat().coerceIn(0f, 1f)
        val x = (size.width - thumbWidth) * if (isRtl) 1f - progress else progress
        drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
        drawRoundRect(thumb, topLeft = Offset(x, 0f), size = Size(thumbWidth, size.height), cornerRadius = CornerRadius(size.height / 2))
    }
}

@Composable
private fun ChartScrollIndicator(scroll: ScrollState) {
    if (scroll.maxValue == 0) return
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val thumb = MaterialTheme.colorScheme.outline
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
        val thumbWidth = size.width * scroll.viewportSize / (scroll.viewportSize + scroll.maxValue).toFloat()
        val progress = scroll.value.toFloat() / scroll.maxValue
        val x = (size.width - thumbWidth) * if (isRtl) 1f - progress else progress
        drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
        drawRoundRect(thumb, topLeft = Offset(x, 0f), size = Size(thumbWidth, size.height), cornerRadius = CornerRadius(size.height / 2))
    }
}
