package com.metrolist.shared.ui.mixing

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.shared.db.entities.MixingTransitionEntity
import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.BEATS_PER_BAR
import com.metrolist.shared.playback.LOCAL_GRID_SUFFIX
import com.metrolist.shared.playback.MIXING_WAVEFORM_PER_SECOND
import com.metrolist.shared.playback.MixingPreset
import com.metrolist.shared.playback.MixingPresets
import com.metrolist.shared.playback.MixingTransitionSpec
import com.metrolist.shared.playback.autoMixSpec
import com.metrolist.shared.playback.availableBars
import com.metrolist.shared.playback.barAlignedBeat
import com.metrolist.shared.playback.coversBeat
import com.metrolist.shared.playback.crossfadeSeconds
import com.metrolist.shared.playback.encodeCustomCurves
import com.metrolist.shared.playback.isBeatMatchable
import com.metrolist.shared.playback.mix.CurvePoint
import com.metrolist.shared.playback.mix.CustomCurve
import com.metrolist.shared.playback.mix.CustomCurves
import com.metrolist.shared.playback.mix.MixAutomation
import com.metrolist.shared.playback.nearestIndex
import com.metrolist.shared.playback.pulseRatio
import com.metrolist.shared.playback.snapStartSeconds
import com.metrolist.shared.playback.toMixSong
import com.metrolist.shared.playback.toSpec
import com.metrolist.shared.playback.transitionStartLimits
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** The editor's preset for "no saved transition": playback picks one. */
const val AUTO_PRESET_ID = "auto"

/** The menu choice for an ingredient drawn by hand; not a native style. */
const val CUSTOM_STYLE = -1

/** The ingredients that can be drawn by hand. */
enum class CustomIngredient { VOLUME, EQ, FILTER }

/** A draft of one pair's transition. Any edit to an Auto transition makes it Custom. */
@Stable
class TransitionEditorState(
    val from: SongItem,
    val to: SongItem,
    val outgoing: SongAnalysisEntity?,
    val incoming: SongAnalysisEntity?,
    saved: MixingTransitionEntity?,
) {
    val outgoingDuration = durationSeconds(from, outgoing)
    val incomingDuration = durationSeconds(to, incoming)
    val beatMatchable = isBeatMatchable(outgoing, incoming)

    /** Only the beats near the songs' ends are known so far; the rest follow with the full analysis. */
    val findingBeats = listOf(outgoing, incoming).any { it?.detectorId?.endsWith(LOCAL_GRID_SUFFIX) == true }
    val outgoingBeats = outgoing?.tempo?.beats ?: DoubleArray(0)
    val outgoingDownbeats = outgoing?.tempo?.downbeats ?: DoubleArray(0)
    val incomingBeats = incoming?.tempo?.beats ?: DoubleArray(0)
    val incomingDownbeats = incoming?.tempo?.downbeats ?: DoubleArray(0)

    /** The blend lengths that fit these two songs. */
    val barOptions = availableBars(outgoing?.tempo?.bpm, minOf(outgoingDuration, incomingDuration))

    private val auto =
        autoMixSpec(outgoing.toMixSong(outgoingDuration), incoming.toMixSong(incomingDuration))

    var bars by mutableIntStateOf(saved?.bars ?: auto.bars)
        private set
    var presetId by mutableStateOf(saved?.presetId ?: AUTO_PRESET_ID)
        private set
    var beatMatch by mutableStateOf(saved?.beatMatch ?: auto.beatMatch)
        private set
    private var timedSeconds by mutableStateOf(auto.timedSeconds.takeIf { saved == null })
    var volumeStyle by mutableStateOf(saved?.volumeStyle)
        private set
    var eqStyle by mutableStateOf(saved?.eqStyle)
        private set
    var filterStyle by mutableStateOf(saved?.filterStyle)
        private set
    var fxStyle by mutableStateOf(saved?.fxStyle)
        private set
    var customCurves by mutableStateOf(saved?.toSpec()?.customCurves ?: CustomCurves())
        private set

    /** The hand-drawn ingredient whose points the stage edits. */
    var editing by mutableStateOf(CustomIngredient.entries.firstOrNull { customCurves.of(it) != null })
        private set

    /** A start or point is being dragged; the draft isn't worth playing until it settles. */
    var isInteracting by mutableStateOf(false)
    var outgoingStart by mutableDoubleStateOf(0.0)
        private set
    var incomingStart by mutableDoubleStateOf(0.0)
        private set

    /** The grid, including the end of the blend, follows the outgoing song's local beat intervals. */
    fun beatOffset(index: Int): Double {
        if (beatMatched && outgoingBeats.coversBeat(outgoingStart)) {
            val first = nearestIndex(outgoingBeats, outgoingStart)
            if (first >= 0 && first + bars * BEATS_PER_BAR < outgoingBeats.size) {
                outgoingBeats.getOrNull(first + index)?.let { return it - outgoingBeats[first] }
            }
        }
        return (timedSeconds ?: crossfadeSeconds(bars, outgoing?.tempo?.bpm)) * index / (bars * BEATS_PER_BAR)
    }

    val overlapSeconds: Double get() = beatOffset(bars * BEATS_PER_BAR)
    val limits
        get() =
            if (timedSeconds == null) {
                transitionStartLimits(outgoingDuration, incomingDuration, overlapSeconds)
            } else {
                transitionStartLimits(outgoingDuration, incomingDuration, overlapSeconds, releaseSeconds = 0.0)
            }
    val beatMatched: Boolean get() = beatMatch && beatMatchable
    val isAuto: Boolean get() = presetId == AUTO_PRESET_ID
    val isNone: Boolean get() = presetId == MixingPresets.NONE.id

    /** The recipe the blend starts from: Auto plays the default one. */
    val preset: MixingPreset get() = if (isAuto) MixingPresets.DEFAULT else MixingPresets.byId(presetId)

    /** The native style each ingredient plays: the override, else the recipe's own. */
    val effectiveVolume: Int get() = volumeStyle ?: preset.volume
    val effectiveEq: Int get() = eqStyle ?: preset.eq
    val effectiveFilter: Int get() = filterStyle ?: preset.filter
    val effectiveFx: Int get() = fxStyle ?: preset.fx

    /** What each ingredient's menu shows as chosen: [CUSTOM_STYLE] when drawn by hand. */
    val volumeChoice: Int get() = if (customCurves.volume != null) CUSTOM_STYLE else effectiveVolume
    val eqChoice: Int get() = if (customCurves.eq != null) CUSTOM_STYLE else effectiveEq
    val filterChoice: Int get() = if (customCurves.filter != null) CUSTOM_STYLE else effectiveFilter

    /** Whether an ingredient was changed from the recipe, which makes the transition Custom. */
    val isCustom: Boolean
        get() = volumeStyle != null || eqStyle != null || filterStyle != null || fxStyle != null || !customCurves.isEmpty

    /** The curves the blend automates, for drawing over the songs. */
    val automation: MixAutomation get() = toSpec().automation()

    private var initial: MixingTransitionSpec

    init {
        outgoingStart = (saved?.outgoingStartMs ?: auto.outgoingStartMs) / 1000.0
        incomingStart = (saved?.incomingStartMs ?: auto.incomingStartMs) / 1000.0
        // Auto's points are shown exactly as they play.
        if (saved != null) alignBars()
        initial = draft()
    }

    val isDirty: Boolean get() = if (isAuto) initial.presetId != AUTO_PRESET_ID else draft() != initial

    // Save only on recreation or a new analysis, never while a point is moving.
    internal fun saveEdits(): List<Any?> {
        if (!isDirty) return emptyList()
        return listOf(editing?.name) + initial.fields() + draft().fields()
    }

    internal fun restoreEdits(fields: List<Any?>) {
        if (fields.isEmpty()) return
        val values = fields.iterator()
        val ingredient = (values.next() as String?)?.let(CustomIngredient::valueOf)
        initial = values.readSpec()
        val edited = values.readSpec()
        if (edited.presetId == AUTO_PRESET_ID) {
            selectPreset(AUTO_PRESET_ID)
            return
        }
        presetId = edited.presetId
        bars = edited.bars
        beatMatch = edited.beatMatch
        timedSeconds = edited.timedSeconds
        outgoingStart = edited.outgoingStartMs / 1000.0
        incomingStart = edited.incomingStartMs / 1000.0
        volumeStyle = edited.volumeStyle
        eqStyle = edited.eqStyle
        filterStyle = edited.filterStyle
        fxStyle = edited.fxStyle
        customCurves = edited.customCurves ?: CustomCurves()
        editing = ingredient
        // The draft may have been placed before these beats were known.
        alignBars()
    }

    /**
     * Moves the outgoing song's blend start by [deltaSeconds]; [snap] puts it on the nearest beat once the move ends, and
     * [toBar] on a bar line that is close, as letting go of a drag does.
     */
    fun moveOutgoing(
        deltaSeconds: Double,
        snap: Boolean = false,
        toBar: Boolean = false,
    ) {
        markCustom()
        val target = outgoingStart + deltaSeconds
        outgoingStart =
            if (snap) {
                val downbeats = if (toBar) outgoingDownbeats else NO_DOWNBEATS
                snapStartSeconds(target, outgoingBeats, downbeats, beatMatched, limits.outgoing, BAR_REACH_BEATS)
            } else {
                target.coerceIn(limits.outgoing)
            }
        if (snap) alignBars()
    }

    fun moveIncoming(
        deltaSeconds: Double,
        snap: Boolean = false,
        toBar: Boolean = false,
    ) {
        markCustom()
        val target = incomingStart + deltaSeconds
        incomingStart =
            if (snap) {
                val downbeats = if (toBar) incomingDownbeats else NO_DOWNBEATS
                snapStartSeconds(target, incomingBeats, downbeats, beatMatched, limits.incoming, BAR_REACH_BEATS)
            } else {
                target.coerceIn(limits.incoming)
            }
        if (snap) alignBars()
    }

    fun selectBars(count: Int) {
        markCustom()
        bars = count
        moveOutgoing(0.0, snap = true)
        moveIncoming(0.0, snap = true)
    }

    /** A named recipe replaces the whole one, overrides included; Auto also returns to its computed timing. */
    fun selectPreset(id: String) {
        presetId = id
        if (id != AUTO_PRESET_ID) measureInBars()
        volumeStyle = null
        eqStyle = null
        filterStyle = null
        fxStyle = null
        customCurves = CustomCurves()
        editing = null
        if (id == AUTO_PRESET_ID) {
            bars = auto.bars
            beatMatch = auto.beatMatch
            timedSeconds = auto.timedSeconds
            outgoingStart = auto.outgoingStartMs / 1000.0
            incomingStart = auto.incomingStartMs / 1000.0
        }
    }

    /** A native style, or [CUSTOM_STYLE] to draw the volume by hand. */
    fun selectVolume(style: Int) {
        if (style == CUSTOM_STYLE) return drawByHand(CustomIngredient.VOLUME)
        markCustom()
        dropHandDrawn(CustomIngredient.VOLUME)
        volumeStyle = style.takeIf { it != preset.volume }
    }

    fun selectEq(style: Int) {
        if (style == CUSTOM_STYLE) return drawByHand(CustomIngredient.EQ)
        markCustom()
        dropHandDrawn(CustomIngredient.EQ)
        eqStyle = style.takeIf { it != preset.eq }
    }

    fun selectFilter(style: Int) {
        if (style == CUSTOM_STYLE) return drawByHand(CustomIngredient.FILTER)
        markCustom()
        dropHandDrawn(CustomIngredient.FILTER)
        filterStyle = style.takeIf { it != preset.filter }
    }

    /** Draws [ingredient] by hand from where its current curves start and end, and edits its points on the stage. */
    private fun drawByHand(ingredient: CustomIngredient) {
        markCustom()
        if (customCurves.of(ingredient) == null) {
            val automation = automation
            val curve =
                when (ingredient) {
                    CustomIngredient.VOLUME -> CustomCurve.from(automation.volumeOut, automation.volumeIn)
                    CustomIngredient.EQ -> CustomCurve.from(automation.eqLowOut, automation.eqLowIn)
                    CustomIngredient.FILTER -> CustomCurve.from(automation.cutoffOut, automation.cutoffIn)
                }
            customCurves = customCurves.with(ingredient, curve)
        }
        editing = ingredient
    }

    private fun dropHandDrawn(ingredient: CustomIngredient) {
        customCurves = customCurves.with(ingredient, null)
        if (editing == ingredient) editing = CustomIngredient.entries.firstOrNull { customCurves.of(it) != null }
    }

    /** The edited ingredient's points on one song's side, or empty when nothing is drawn by hand. */
    fun points(incoming: Boolean): List<CurvePoint> = editing?.let { customCurves.of(it) }?.side(incoming).orEmpty()

    /** Adds a point at [u] across the blend, unless one is already there; the ends are fixed in time, so it goes between them. */
    fun addPoint(
        incoming: Boolean,
        u: Double,
        value: Double,
    ) = editPoints(incoming) { points ->
        val point = CurvePoint.of(u, value)
        if (points.any { abs(it.u - point.u) < POINT_STEP }) points else (points + point).sortedBy { it.u }
    }

    /** Moves point [index]; it stays a step inside its neighbours, and the end points only move in value. */
    fun movePoint(
        incoming: Boolean,
        index: Int,
        u: Double,
        value: Double,
    ) = editPoints(incoming) { points ->
        val clampedU =
            when (index) {
                0, points.lastIndex -> {
                    points[index].u
                }

                else -> {
                    val earliest = points[index - 1].u + POINT_STEP
                    u.coerceIn(earliest, maxOf(earliest, points[index + 1].u - POINT_STEP))
                }
            }
        points.toMutableList().apply { this[index] = CurvePoint.of(clampedU, value) }
    }

    /** Removes point [index], unless it is one of the two ends. */
    fun removePoint(
        incoming: Boolean,
        index: Int,
    ) = editPoints(incoming) { points -> points.filterIndexed { i, _ -> i != index || i == 0 || i == points.lastIndex } }

    private fun editPoints(
        incoming: Boolean,
        edit: (List<CurvePoint>) -> List<CurvePoint>,
    ) {
        val ingredient = editing ?: return
        val curve = customCurves.of(ingredient) ?: return
        val points = curve.side(incoming)
        if (points.isEmpty()) return
        customCurves = customCurves.with(ingredient, curve.withSide(incoming, edit(points)))
    }

    fun selectFx(style: Int) {
        markCustom()
        fxStyle = style.takeIf { it != preset.fx }
    }

    fun selectBeatMatch(enabled: Boolean) {
        markCustom()
        beatMatch = enabled
        alignBars()
    }

    /**
     * Moves the incoming start to the nearest beat that keeps both songs' bars together through the blend, as playback pairs
     * them; the outgoing start stays on whichever beat was chosen.
     */
    private fun alignBars() {
        if (!beatMatched) return
        // Until the whole song is analyzed, a chosen start can lie where no beats are known. Leave it there.
        if (!outgoingBeats.coversBeat(outgoingStart) || !incomingBeats.coversBeat(incomingStart)) return
        val pulse = pulseRatio(outgoing?.tempo?.bpm, incoming?.tempo?.bpm) ?: return
        val firstBeat = nearestIndex(outgoingBeats, outgoingStart).takeIf { it >= 0 } ?: return
        outgoingStart = outgoingBeats[firstBeat]
        val target = nearestIndex(incomingBeats, incomingStart).takeIf { it >= 0 } ?: return
        val beat =
            barAlignedBeat(outgoingBeats, outgoingDownbeats, firstBeat, incomingBeats, incomingDownbeats, target, pulse) {
                incomingBeats[it] in limits.incoming
            }
        incomingStart = incomingBeats[beat]
    }

    /** The row to save, or null for Auto (no row). */
    fun toEntity(
        playlistKey: String,
        now: Long,
    ): MixingTransitionEntity? =
        if (isAuto) {
            null
        } else {
            MixingTransitionEntity(
                playlistId = playlistKey,
                fromSongId = from.id,
                toSongId = to.id,
                outgoingStartMs = (outgoingStart * 1000).roundToLong(),
                incomingStartMs = (incomingStart * 1000).roundToLong(),
                bars = bars,
                presetId = presetId,
                updatedAt = now,
                beatMatch = beatMatch,
                volumeStyle = volumeStyle,
                eqStyle = eqStyle,
                filterStyle = filterStyle,
                fxStyle = fxStyle,
                customCurves = encodeCustomCurves(customCurves),
            )
        }

    /** The draft as a transition to play, saved or not: what Preview renders. */
    fun toSpec() =
        MixingTransitionSpec(
            outgoingStartMs = (outgoingStart * 1000).roundToLong(),
            incomingStartMs = (incomingStart * 1000).roundToLong(),
            bars = bars,
            presetId = preset.id,
            beatMatch = beatMatch,
            volumeStyle = volumeStyle,
            eqStyle = eqStyle,
            filterStyle = filterStyle,
            fxStyle = fxStyle,
            customCurves = customCurves.takeUnless { it.isEmpty },
            timedSeconds = timedSeconds,
        )

    private fun markCustom() {
        if (isAuto) presetId = MixingPresets.DEFAULT.id
        measureInBars()
    }

    /** Only Auto fades for a fixed time. The bars that replace it can be longer, so the starts make room for them. */
    private fun measureInBars() {
        if (timedSeconds == null) return
        timedSeconds = null
        outgoingStart = outgoingStart.coerceIn(limits.outgoing)
        incomingStart = incomingStart.coerceIn(limits.incoming)
    }

    // The raw preset id, so Auto stays distinct from the recipe it plays.
    private fun draft() = toSpec().copy(presetId = presetId)
}

// The editor places points in thousandths. Two shorts per point keep even six full curves under 25 KiB.
private fun List<CurvePoint>.coordinates() =
    ShortArray(size * 2) { i ->
        val point = this[i / 2]
        ((if (i % 2 == 0) point.u else point.value) * 1000).roundToInt().toShort()
    }

private fun MixingTransitionSpec.fields(): List<Any?> =
    listOf(
        outgoingStartMs,
        incomingStartMs,
        bars,
        presetId,
        beatMatch,
        volumeStyle,
        eqStyle,
        filterStyle,
        fxStyle,
        timedSeconds,
        customCurves?.volume?.outgoing?.coordinates(),
        customCurves?.volume?.incoming?.coordinates(),
        customCurves?.eq?.outgoing?.coordinates(),
        customCurves?.eq?.incoming?.coordinates(),
        customCurves?.filter?.outgoing?.coordinates(),
        customCurves?.filter?.incoming?.coordinates(),
    )

private fun Iterator<Any?>.readSpec(): MixingTransitionSpec {
    fun points() =
        (next() as ShortArray?)?.let { data ->
            List(data.size / 2) { i -> CurvePoint(data[i * 2] / 1000.0, data[i * 2 + 1] / 1000.0) }
        }

    fun curve(): CustomCurve? {
        val outgoing = points()
        val incoming = points()
        return if (outgoing != null && incoming != null) CustomCurve(outgoing, incoming) else null
    }
    return MixingTransitionSpec(
        outgoingStartMs = next() as Long,
        incomingStartMs = next() as Long,
        bars = next() as Int,
        presetId = next() as String,
        beatMatch = next() as Boolean,
        volumeStyle = next() as Int?,
        eqStyle = next() as Int?,
        filterStyle = next() as Int?,
        fxStyle = next() as Int?,
        timedSeconds = next() as Double?,
        customCurves = CustomCurves(curve(), curve(), curve()).takeUnless { it.isEmpty },
    )
}

private val NO_DOWNBEATS = DoubleArray(0)

// A start let go this close to a bar line goes onto it.
private const val BAR_REACH_BEATS = 1.2

// Points are kept to a thousandth; two at one moment would make a vertical jump the DSP can't play.
private const val POINT_STEP = 0.001

private fun CustomCurves.of(ingredient: CustomIngredient) =
    when (ingredient) {
        CustomIngredient.VOLUME -> volume
        CustomIngredient.EQ -> eq
        CustomIngredient.FILTER -> filter
    }

private fun CustomCurves.with(
    ingredient: CustomIngredient,
    curve: CustomCurve?,
) = when (ingredient) {
    CustomIngredient.VOLUME -> copy(volume = curve)
    CustomIngredient.EQ -> copy(eq = curve)
    CustomIngredient.FILTER -> copy(filter = curve)
}

private fun durationSeconds(
    song: SongItem,
    analysis: SongAnalysisEntity?,
): Double =
    song.duration?.takeIf { it > 0 }?.toDouble()
        ?: analysis
            ?.waveform
            ?.size
            ?.toDouble()
            ?.div(MIXING_WAVEFORM_PER_SECOND)
        ?: analysis?.tempo?.beats?.lastOrNull()
        ?: 0.0

/** Which pair the transition editor is open for. */
data class TransitionEditorTarget(
    val playlistId: String,
    val from: SongItem,
    val to: SongItem,
)
