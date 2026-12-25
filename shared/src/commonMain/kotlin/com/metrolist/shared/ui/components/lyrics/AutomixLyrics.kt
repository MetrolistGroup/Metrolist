/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components.lyrics

import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.model.LyricsEntry
import com.metrolist.shared.model.WordTimestamp
import com.metrolist.shared.playback.automix.AutomixArtworkState
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.player.AutomixMotion
import com.metrolist.shared.viewmodels.LyricsUiState
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal fun visualLyricsAlignment(
    alignment: TextAlign,
    layoutDirection: LayoutDirection,
    isRtlContent: Boolean,
): TextAlign =
    when (alignment) {
        TextAlign.Right, TextAlign.Left -> alignment
        TextAlign.Center, TextAlign.Justify -> TextAlign.Center
        TextAlign.End -> if (isRtlContent || layoutDirection == LayoutDirection.Rtl) TextAlign.Left else TextAlign.Right
        else -> if (isRtlContent || layoutDirection == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left
    }

/** The audio renderer supplies a monotone, potentially non-linear map from the playing song to the next. */
private fun AutomixArtworkState.outgoingTime(incomingMs: Long): Long {
    if (incomingMs >= nextStartMs) return handoffMs + (incomingMs - nextStartMs)
    var low = startMs
    var high = handoffMs
    while (low < high) {
        val mid = low + (high - low) / 2
        if (incomingPositionAt(mid) < incomingMs) low = mid + 1 else high = mid
    }
    return low
}

internal class MixLyricsRow(
    val sourceIndex: Int,
    val source: LyricsEntry,
    val incomingTitle: String?,
    val entry: LyricsEntry,
    val startMs: Long,
) {
    val incoming get() = incomingTitle != null
    val alignment = if (incoming) TextAlign.Right else TextAlign.Left

    fun readOnlyModifier(): Modifier {
        val title = incomingTitle ?: return Modifier
        return Modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) { stateDescription = title }
    }
}

private fun AutomixArtworkState.mergeLyrics(
    outgoing: List<LyricsEntry>,
    outgoingOffset: Int,
    next: LyricsUiState,
    globalOffset: Int,
): List<MixLyricsRow> {
    val offset = LyricsUtils.combinedLyricsOffsetMs(outgoingOffset, globalOffset)
    val nextOffset = LyricsUtils.combinedLyricsOffsetMs(next.timingOffsetMs, globalOffset)
    val entryMs = incomingPositionAt(startMs) + nextOffset
    val cutoffMs = minOf(endMs, handoffMs) + offset

    fun mapTime(time: Long) = outgoingTime(time - nextOffset) + offset

    fun mapSeconds(seconds: Double) = mapTime((seconds * 1000).roundToLong()) / 1000.0

    fun mapWords(words: List<WordTimestamp>?) =
        words?.map { it.copy(startTime = mapSeconds(it.startTime), endTime = mapSeconds(it.endTime)) }

    fun clipWords(words: List<WordTimestamp>?) =
        words?.map { word ->
            val cutoff = cutoffMs / 1000.0
            if (word.endTime <= cutoff) word else word.copy(startTime = minOf(word.startTime, cutoff), endTime = cutoff)
        }

    val rows = ArrayList<MixLyricsRow>()

    fun addSong(
        lyrics: List<LyricsEntry>,
        incoming: Boolean,
    ) {
        // Attach backing parts and infer missing ends before a different singer can become the next line.
        val display = mergeBackgroundLyricsEntries(lyrics)
        val lines = display.mapIndexed { i, line -> LyricsListItem.Line(i, line) }
        for (item in buildLyricsTimelineItems(lines, display)) {
            val line = display[item.lineIndex]
            if (line.isBackground && line.text.isBlank() && line.words.isNullOrEmpty()) continue
            if (incoming) {
                // A line the blend enters halfway through starts with the blend.
                if (item.sourceEndTimeMs <= entryMs) continue
                val mapped =
                    line.copy(
                        time = mapTime(line.time),
                        endTime = mapTime(item.sourceEndTimeMs),
                        words = mapWords(line.words),
                        romanizedWords = mapWords(line.romanizedWords),
                    )
                rows.add(MixLyricsRow(item.lineIndex, line, incomingSong.title, mapped, mapTime(item.startTimeMs)))
            } else {
                if (line.time >= cutoffMs) continue
                val mapped =
                    if (item.sourceEndTimeMs > cutoffMs) {
                        line.copy(endTime = cutoffMs, words = clipWords(line.words), romanizedWords = clipWords(line.romanizedWords))
                    } else {
                        line.copy(endTime = item.sourceEndTimeMs)
                    }
                rows.add(MixLyricsRow(item.lineIndex, line, null, mapped, item.startTimeMs))
            }
        }
    }
    addSong(outgoing, false)
    addSong(next.lyrics, true)
    rows.sortBy { it.startMs }
    return rows
}

internal class MixLyrics(
    val motion: AutomixMotion,
    val preview: LyricsUiState?,
    val rows: List<MixLyricsRow>?,
    val paired: Boolean = rows != null,
    val nextHasSingers: Boolean = false,
) {
    val lyrics = rows?.map { it.entry }
    val settling get() = motion.isComplete
    val joinedLate = rows != null && motion.transition.positionMs - motion.transition.startMs > SCROLL_ANIMATION_MAX_DURATION_MS
    val positionMs get() = if (preview == null) motion.positionMs else motion.incomingPositionMs
}

@Composable
internal fun rememberMixLyrics(
    songId: Any?,
    lyrics: List<LyricsEntry>,
    timingOffsetMs: Int,
    motion: AutomixMotion?,
    incoming: LyricsUiState?,
): MixLyrics? {
    val transition = motion?.transition ?: return null
    if (transition.outgoingSongId == transition.incomingSongId) return null
    var prepared by remember(transition.interaction) { mutableStateOf<Pair<LyricsUiState, Boolean>?>(null) }
    if (motion.isComplete) {
        // The new song ID can arrive one frame before its loader adopts the preloaded lyrics.
        val (next, paired) = prepared?.takeIf { it.first.songId == songId } ?: return null
        return remember(motion, lyrics.isEmpty()) { MixLyrics(motion, next.takeIf { lyrics.isEmpty() }, null, paired) }
    }
    // The preloader can move on to the next pair before the playing song ID changes.
    val next = if (transition.isComplete) prepared?.first ?: incoming else incoming
    if (songId != transition.outgoingSongId || next == null || next.songId != transition.incomingSongId ||
        !remember(next.lyrics) { LyricsUtils.hasPlaybackTiming(next.lyrics) }
    ) {
        SideEffect { prepared = null }
        return null
    }
    val globalOffset = Settings.shared.globalLyricsOffsetMs
    val respect = Settings.shared.respectAgentPositioning
    val mix =
        remember(motion, lyrics, timingOffsetMs, next, globalOffset, respect) {
            if (LyricsUtils.hasPlaybackTiming(lyrics)) {
                val rows = transition.mergeLyrics(lyrics, timingOffsetMs, next, globalOffset)
                val nextHasSingers =
                    respect && (
                        next.agents.size > 1 || next.lyrics
                            .mapNotNull { it.agent }
                            .distinct()
                            .size > 1
                    )
                if (rows.isEmpty()) null else MixLyrics(motion, null, rows, nextHasSingers = nextHasSingers)
            } else {
                MixLyrics(motion, next, null)
            }
        }
    SideEffect { prepared = mix?.let { next to it.paired } }
    return mix
}

// A lone preloaded document still yields to the playing song on the first gesture.
internal fun MixLyrics.previewModifier(): Modifier {
    if (preview == null || settling) return Modifier
    val interaction = motion.transition.interaction
    return Modifier
        .onPreviewKeyEvent {
            interaction.dismissLyrics()
            false
        }.pointerInput(interaction) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Press || event.type == PointerEventType.Scroll) {
                        interaction.dismissLyrics()
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        }
}

private const val ROW_DELAY_MS = 20L

// On the first placement, open or close the space between retained rows with the same
// spring as their horizontal movement. Subsequent scrolling belongs to the normal shifter.
internal class MixLyricsReflow(
    private val remaining: State<Float>,
) {
    private var offset by mutableFloatStateOf(Float.NaN)

    fun place(
        flip: LyricsItemFlip,
        top: Float,
    ) {
        if (!offset.isNaN()) return
        offset = if (flip.lastTop.isNaN()) 0f else flip.lastTop - top
        flip.lastTop = top
    }

    fun translation(): Float = if (offset.isNaN() || offset == 0f) 0f else offset * remaining.value
}

internal class MixLyricsSlide(
    val remaining: (Int) -> Float,
    val reflow: State<Float>,
    private val entering: State<Float>,
    private val leaving: State<Float>,
    private val entryMs: Long,
) {
    fun fadeFor(
        item: LyricsListItem,
        row: MixLyricsRow?,
    ): State<Float>? =
        when {
            row != null -> if (row.incoming) entering else leaving
            item is LyricsListItem.Line && item.entry.time < entryMs -> entering
            else -> null
        }
}

/** Sample the theme spring on media time. A paused or scrubbed blend has no independent animation clock. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MixLyrics.rememberSlide(
    position: () -> Long,
    effectiveOffsetMs: Int,
    source: List<LyricsEntry>,
): MixLyricsSlide {
    val scheme = MaterialTheme.motionScheme
    return remember(this, position, effectiveOffsetMs, source, scheme) {
        val spec = scheme.defaultSpatialSpec<Float>()
        val spring = TargetBasedAnimation(spec, Float.VectorConverter, 0f, 1f)
        val boundary = (if (settling) motion.transition.nextStartMs else motion.transition.startMs) + effectiveOffsetMs
        val anchor = source.indexOfLast { it.time <= boundary }.coerceAtLeast(0)
        val elapsed by derivedStateOf(structuralEqualityPolicy()) {
            val age = position() - boundary
            val duration = spring.durationNanos / 1_000_000L + 1 + 6 * ROW_DELAY_MS
            if (settling && age < 0) duration else age.coerceIn(0L, duration)
        }
        val fraction: (Int) -> Float = { index ->
            val delay = (index - anchor + 2).coerceIn(0, 6) * ROW_DELAY_MS
            val time = (elapsed - delay).coerceAtLeast(0L)
            1f - spring.getValueFromNanos(time * 1_000_000L)
        }
        val reflow = derivedStateOf(structuralEqualityPolicy()) { fraction(anchor - 2) }
        // Reveal inserted lines as soon as their neighbours have opened enough space.
        val incomingAlpha = derivedStateOf(structuralEqualityPolicy()) { (1f - 2f * reflow.value).coerceIn(0f, 1f) }
        val fade = TargetBasedAnimation(scheme.fastEffectsSpec<Float>(), Float.VectorConverter, 0f, 1f)
        val outgoingAlpha =
            derivedStateOf(structuralEqualityPolicy()) {
                fade.getValueFromNanos((motion.transition.handoffMs - motion.positionMs).coerceAtLeast(0L) * 1_000_000L)
            }
        val entryMs = motion.transition.incomingPositionAt(motion.transition.startMs) + effectiveOffsetMs
        MixLyricsSlide(fraction, reflow, incomingAlpha, outgoingAlpha, entryMs)
    }
}

internal fun LyricsListItem.Line.mixKey(
    mix: MixLyrics?,
    songKey: String?,
    owner: String?,
): String {
    val row = mix?.rows?.get(index)
    val song = if (row?.incoming == true) mix.motion.transition.incomingSongId else songKey
    val line = row?.sourceIndex ?: index
    return if (song == owner) "line_$line" else "line_${song}_$line"
}

/** LazyColumn normally anchors the first row, which may belong to the song being removed. */
private fun LazyListState.retainLyricsAnchor(
    keys: Array<String>,
    target: Int,
) {
    val anchor =
        layoutInfo.visibleItemsInfo
            .filter { it.contentType == "lyric-line" && (it.key as? String) in keys }
            .minByOrNull { abs(it.offset) }
    if (anchor != null) {
        requestScrollToItem(keys.indexOf(anchor.key as String), -anchor.offset)
    } else if (target in keys.indices) {
        requestScrollToItem(target)
    }
}

/** A natural handoff continues the same list. An unrelated track change gets the normal fresh state. */
internal class LyricsListContinuity {
    var listKey: String? = null
    var merged = false
    var autoScroll = true

    @Composable
    fun update(
        owner: String?,
        mix: MixLyrics?,
        auto: Boolean,
        state: LazyListState,
        keys: Array<String>,
        target: Int,
        shifter: LyricsScrollShifter,
    ) {
        val mixing = mix?.rows != null
        if (!mixing && !merged) return
        SideEffect {
            if (merged != mixing && state.layoutInfo.visibleItemsInfo.isNotEmpty()) {
                shifter.clearBackgroundMeasurements()
                // Seeking directly into a splice can put the playing line a screen away from the old anchor.
                if (auto && mix?.joinedLate == true && target in keys.indices) {
                    state.requestScrollToItem(target)
                } else {
                    state.retainLyricsAnchor(keys, target)
                }
            }
            listKey = owner
            merged = mixing
            autoScroll = auto
        }
    }
}

/** Keep the normal singer inset, letting a long run use just enough of it to preserve the song's line breaks. */
internal fun Modifier.mixTextPlacement(
    text: String,
    style: TextStyle,
    measurer: TextMeasurer,
    inset: Float,
    keepWrapping: Boolean,
    from: Float,
    to: Float,
    remaining: (() -> Float)?,
): Modifier {
    fun fullWidth(width: Int) = (width / (1f - inset)).roundToInt()

    fun measure(width: Int) = measurer.measure(text, style, constraints = Constraints(maxWidth = width))

    val placement =
        if (remaining == null || from == to) {
            this
        } else {
            drawWithCache {
                val width = fullWidth(size.width.roundToInt())
                val lines = measure(if (keepWrapping) width else size.width.roundToInt())
                val distances =
                    FloatArray(lines.lineCount) { i ->
                        (from - to) * (width - (lines.getLineRight(i) - lines.getLineLeft(i)))
                    }
                onDrawWithContent {
                    val fraction = remaining()
                    if (fraction == 0f) {
                        drawContent()
                    } else if (distances.size == 1) {
                        translate(left = distances[0] * fraction) { this@onDrawWithContent.drawContent() }
                    } else {
                        // Wrapped lines have different lengths and travel different distances.
                        val height = size.height / distances.size
                        distances.forEachIndexed { i, distance ->
                            clipRect(-size.width, i * height, size.width * 2, (i + 1) * height) {
                                translate(left = distance * fraction) { this@onDrawWithContent.drawContent() }
                            }
                        }
                    }
                }
            }
        }
    if (!keepWrapping) return placement
    return placement.layout { measurable, constraints ->
        val width = constraints.maxWidth
        val original = measure(fullWidth(width))
        val needed = (0 until original.lineCount).maxOfOrNull { original.getLineRight(it) - original.getLineLeft(it) } ?: 0f
        val extra = (ceil(needed).toInt() - width).coerceAtLeast(0)
        val child = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = width + extra))
        layout(child.width - extra, child.height) {
            child.place(-(to * extra).roundToInt(), 0)
        }
    }
}
