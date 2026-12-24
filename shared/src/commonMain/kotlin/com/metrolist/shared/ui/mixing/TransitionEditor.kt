package com.metrolist.shared.ui.mixing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.MixingTransitionEntity
import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.mixing_analyzing
import com.metrolist.shared.generated.resources.mixing_bars
import com.metrolist.shared.generated.resources.mixing_beat_match
import com.metrolist.shared.generated.resources.mixing_custom_curve_hint
import com.metrolist.shared.generated.resources.mixing_discard
import com.metrolist.shared.generated.resources.mixing_discard_message
import com.metrolist.shared.generated.resources.mixing_discard_title
import com.metrolist.shared.generated.resources.mixing_edit_transition
import com.metrolist.shared.generated.resources.mixing_ingredient_effects
import com.metrolist.shared.generated.resources.mixing_ingredient_eq
import com.metrolist.shared.generated.resources.mixing_ingredient_filter
import com.metrolist.shared.generated.resources.mixing_ingredient_volume
import com.metrolist.shared.generated.resources.mixing_keep_editing
import com.metrolist.shared.generated.resources.mixing_not_beat_matchable
import com.metrolist.shared.generated.resources.mixing_preset_afterglow
import com.metrolist.shared.generated.resources.mixing_preset_blend
import com.metrolist.shared.generated.resources.mixing_preset_dissolve
import com.metrolist.shared.generated.resources.mixing_preset_fade
import com.metrolist.shared.generated.resources.mixing_preset_melt
import com.metrolist.shared.generated.resources.mixing_preset_none
import com.metrolist.shared.generated.resources.mixing_preset_rise
import com.metrolist.shared.generated.resources.mixing_preset_slam
import com.metrolist.shared.generated.resources.mixing_preset_surge
import com.metrolist.shared.generated.resources.mixing_preset_wave
import com.metrolist.shared.generated.resources.mixing_presets
import com.metrolist.shared.generated.resources.mixing_preview
import com.metrolist.shared.generated.resources.mixing_stop_preview
import com.metrolist.shared.generated.resources.mixing_style_eq_1
import com.metrolist.shared.generated.resources.mixing_style_eq_10
import com.metrolist.shared.generated.resources.mixing_style_eq_11
import com.metrolist.shared.generated.resources.mixing_style_eq_12
import com.metrolist.shared.generated.resources.mixing_style_eq_13
import com.metrolist.shared.generated.resources.mixing_style_eq_14
import com.metrolist.shared.generated.resources.mixing_style_eq_15
import com.metrolist.shared.generated.resources.mixing_style_eq_4
import com.metrolist.shared.generated.resources.mixing_style_filter_10
import com.metrolist.shared.generated.resources.mixing_style_filter_11
import com.metrolist.shared.generated.resources.mixing_style_filter_12
import com.metrolist.shared.generated.resources.mixing_style_filter_13
import com.metrolist.shared.generated.resources.mixing_style_filter_14
import com.metrolist.shared.generated.resources.mixing_style_filter_15
import com.metrolist.shared.generated.resources.mixing_style_filter_5
import com.metrolist.shared.generated.resources.mixing_style_filter_6
import com.metrolist.shared.generated.resources.mixing_style_filter_7
import com.metrolist.shared.generated.resources.mixing_style_filter_9
import com.metrolist.shared.generated.resources.mixing_style_fx_1
import com.metrolist.shared.generated.resources.mixing_style_fx_10
import com.metrolist.shared.generated.resources.mixing_style_fx_11
import com.metrolist.shared.generated.resources.mixing_style_fx_2
import com.metrolist.shared.generated.resources.mixing_style_fx_3
import com.metrolist.shared.generated.resources.mixing_style_fx_4
import com.metrolist.shared.generated.resources.mixing_style_fx_5
import com.metrolist.shared.generated.resources.mixing_style_fx_6
import com.metrolist.shared.generated.resources.mixing_style_fx_7
import com.metrolist.shared.generated.resources.mixing_style_fx_8
import com.metrolist.shared.generated.resources.mixing_style_fx_9
import com.metrolist.shared.generated.resources.mixing_style_none
import com.metrolist.shared.generated.resources.mixing_style_volume_1
import com.metrolist.shared.generated.resources.mixing_style_volume_10
import com.metrolist.shared.generated.resources.mixing_style_volume_11
import com.metrolist.shared.generated.resources.mixing_style_volume_2
import com.metrolist.shared.generated.resources.mixing_style_volume_5
import com.metrolist.shared.generated.resources.mixing_style_volume_6
import com.metrolist.shared.generated.resources.mixing_style_volume_7
import com.metrolist.shared.generated.resources.mixing_style_volume_9
import com.metrolist.shared.generated.resources.mixing_transition_auto
import com.metrolist.shared.generated.resources.mixing_transition_custom
import com.metrolist.shared.generated.resources.save
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.playback.BEATS_PER_BAR
import com.metrolist.shared.playback.MIXING_WAVEFORM_PER_SECOND
import com.metrolist.shared.playback.MixingPresets
import com.metrolist.shared.playback.MixingTransitionChanges
import com.metrolist.shared.playback.MixingTransitionSpec
import com.metrolist.shared.playback.automix.MixPreviewSource
import com.metrolist.shared.playback.automix.MixPreviewStatus
import com.metrolist.shared.playback.automix.MixingLivePreview
import com.metrolist.shared.playback.loudnessAt
import com.metrolist.shared.playback.mix.AUTO_EQ
import com.metrolist.shared.playback.mix.AUTO_VOLUME
import com.metrolist.shared.playback.mix.Curve
import com.metrolist.shared.playback.mix.CurvePoint
import com.metrolist.shared.playback.mix.toCurve
import com.metrolist.shared.playback.mixingPlaylistKey
import com.metrolist.shared.ui.components.ChipShelf
import com.metrolist.shared.ui.components.ExpressiveSwitch
import com.metrolist.shared.ui.components.MixingAnalysisLabel
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.components.rememberSongAnalyses
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.listentogether.SettingsSubScreenGroup
import com.metrolist.shared.ui.listentogether.SettingsSubScreenItem
import com.metrolist.shared.ui.menu.ExpressiveSelectionMenu
import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.time.Clock

private val presetNames: Map<String, StringResource> =
    mapOf(
        "fade" to Res.string.mixing_preset_fade,
        "rise" to Res.string.mixing_preset_rise,
        "blend" to Res.string.mixing_preset_blend,
        "wave" to Res.string.mixing_preset_wave,
        "melt" to Res.string.mixing_preset_melt,
        "slam" to Res.string.mixing_preset_slam,
        "dissolve" to Res.string.mixing_preset_dissolve,
        "surge" to Res.string.mixing_preset_surge,
        "afterglow" to Res.string.mixing_preset_afterglow,
        "none" to Res.string.mixing_preset_none,
    )

// Each ingredient's choices in menu order, with their names: drawn by hand first, then native style ids; 0 is None.
private val volumeNames: Map<Int, StringResource> =
    mapOf(
        CUSTOM_STYLE to Res.string.mixing_transition_custom,
        AUTO_VOLUME to Res.string.mixing_transition_auto,
        6 to Res.string.mixing_style_volume_6,
        7 to Res.string.mixing_style_volume_7,
        5 to Res.string.mixing_style_volume_5,
        10 to Res.string.mixing_style_volume_10,
        9 to Res.string.mixing_style_volume_9,
        1 to Res.string.mixing_style_volume_1,
        2 to Res.string.mixing_style_volume_2,
        11 to Res.string.mixing_style_volume_11,
    )

private val eqNames: Map<Int, StringResource> =
    mapOf(
        CUSTOM_STYLE to Res.string.mixing_transition_custom,
        AUTO_EQ to Res.string.mixing_transition_auto,
        4 to Res.string.mixing_style_eq_4,
        10 to Res.string.mixing_style_eq_10,
        11 to Res.string.mixing_style_eq_11,
        1 to Res.string.mixing_style_eq_1,
        12 to Res.string.mixing_style_eq_12,
        13 to Res.string.mixing_style_eq_13,
        14 to Res.string.mixing_style_eq_14,
        15 to Res.string.mixing_style_eq_15,
        0 to Res.string.mixing_style_none,
    )

private val filterNames: Map<Int, StringResource> =
    mapOf(
        CUSTOM_STYLE to Res.string.mixing_transition_custom,
        10 to Res.string.mixing_style_filter_10,
        9 to Res.string.mixing_style_filter_9,
        11 to Res.string.mixing_style_filter_11,
        13 to Res.string.mixing_style_filter_13,
        6 to Res.string.mixing_style_filter_6,
        5 to Res.string.mixing_style_filter_5,
        7 to Res.string.mixing_style_filter_7,
        12 to Res.string.mixing_style_filter_12,
        14 to Res.string.mixing_style_filter_14,
        15 to Res.string.mixing_style_filter_15,
        0 to Res.string.mixing_style_none,
    )

private val fxNames: Map<Int, StringResource> =
    mapOf(
        1 to Res.string.mixing_style_fx_1,
        2 to Res.string.mixing_style_fx_2,
        3 to Res.string.mixing_style_fx_3,
        8 to Res.string.mixing_style_fx_8,
        9 to Res.string.mixing_style_fx_9,
        4 to Res.string.mixing_style_fx_4,
        5 to Res.string.mixing_style_fx_5,
        6 to Res.string.mixing_style_fx_6,
        7 to Res.string.mixing_style_fx_7,
        10 to Res.string.mixing_style_fx_10,
        11 to Res.string.mixing_style_fx_11,
        0 to Res.string.mixing_style_none,
    )

private val VolumeColor = Color(0xFF41ADDF)
private val EqColor = Color(0xFFFFD035)
private val FilterColor = Color(0xFFEF97FF)
private val FxColor = Color(0xFFDADADA)

private val CustomIngredient.color: Color
    get() =
        when (this) {
            CustomIngredient.VOLUME -> VolumeColor
            CustomIngredient.EQ -> EqColor
            CustomIngredient.FILTER -> FilterColor
        }

/** Asks before unsaved edits are lost, however the editor is being left. */
@Stable
class TransitionDiscardGuard {
    internal var draft by mutableStateOf<TransitionEditorState?>(null)
    internal var pending by mutableStateOf<(() -> Unit)?>(null)

    val hasUnsavedEdits: Boolean get() = draft?.isDirty == true

    /** Runs [leave] now, or once the user has agreed to discard the edits. */
    fun request(leave: () -> Unit) {
        if (hasUnsavedEdits) pending = leave else leave()
    }
}

/** What the editor's live preview needs from the app. */
class TransitionPreviewHost(
    /** A complete local copy of a song's audio, or null when it can't be had. */
    val source: suspend (SongItem) -> MixPreviewSource?,
    /** Pauses normal playback before the preview plays. */
    val pausePlayback: () -> Unit,
    /** Emits when normal playback starts, where no audio focus tells the preview to stop. */
    val playbackStarts: Flow<*>? = null,
)

/** The editor's live preview engine and its Play button. */
private class EditorPreview(
    val engine: MixingLivePreview,
    val toggle: () -> Unit,
)

/** One saved-or-Auto transition, loaded once; null while loading. */
private class SavedTransition(
    val row: MixingTransitionEntity?,
)

/**
 * Edits how [from] blends into [to] in [playlistId]: Save writes the Custom transition (or removes it for Auto), and
 * the next playback preparation picks it up. Closing with unsaved changes asks first.
 */
@Composable
fun TransitionEditor(
    playlistId: String,
    from: SongItem,
    to: SongItem,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** Plays the draft (saved or not) live; null where it can't be previewed. */
    previewHost: TransitionPreviewHost? = null,
    /** Shared with a host that can also close the editor or switch its pair. */
    guard: TransitionDiscardGuard = remember { TransitionDiscardGuard() },
) {
    val dao = remember { KoinPlatform.getKoin().get<MusicDatabase>().dao() }
    val playlistKey = mixingPlaylistKey(playlistId)
    val analyses = rememberSongAnalyses(remember(from.id, to.id) { listOf(from.id, to.id) }, enabled = true, withWaveform = true)
    val saved by produceState<SavedTransition?>(null, playlistKey, from.id, to.id) {
        value = SavedTransition(dao.mixingTransition(playlistKey, from.id, to.id))
    }
    val outgoing = analyses[from.id]
    val incoming = analyses[to.id]
    val loaded = saved ?: return
    // Editing waits for both analyses, so their arrival can't reset a draft.
    if (outgoing == null || incoming == null) {
        AnalyzingPlaceholder(onClose, modifier)
        return
    }
    val state = remember(loaded) { TransitionEditorState(from, to, outgoing, incoming, loaded.row) }
    val scope = rememberCoroutineScope()
    DisposableEffect(state) {
        guard.draft = state
        onDispose {
            guard.draft = null
            guard.pending = null
        }
    }
    val requestClose = { guard.request(onClose) }

    val preview = rememberEditorPreview(state, previewHost)

    TransitionEditorContent(
        state = state,
        onSave = {
            scope.launch {
                val row = state.toEntity(playlistKey, Clock.System.now().toEpochMilliseconds())
                if (row != null) dao.upsert(row) else loaded.row?.let { dao.delete(it) }
                MixingTransitionChanges.notifyChanged()
                onClose()
            }
        },
        onClose = requestClose,
        modifier = modifier,
        preview = preview,
    )

    guard.pending?.let { leave ->
        AlertDialog(
            onDismissRequest = { guard.pending = null },
            title = { Text(stringResource(Res.string.mixing_discard_title)) },
            text = { Text(stringResource(Res.string.mixing_discard_message)) },
            confirmButton = {
                TextButton(onClick = {
                    guard.draft = null
                    guard.pending = null
                    leave()
                }) { Text(stringResource(Res.string.mixing_discard)) }
            },
            dismissButton = {
                TextButton(onClick = { guard.pending = null }) { Text(stringResource(Res.string.mixing_keep_editing)) }
            },
        )
    }
}

// A start point still being dragged restarts the preview only once the finger rests this long.
private const val DRAG_REST_MS = 300L

/** The preview of [state]'s draft: every edit is heard, and playing while it is being made. */
@Composable
private fun rememberEditorPreview(
    state: TransitionEditorState,
    host: TransitionPreviewHost?,
): EditorPreview? {
    if (host == null) return null
    val currentHost by rememberUpdatedState(host)
    val engine = remember(state) { MixingLivePreview() }
    var unavailable by remember(state) { mutableStateOf(false) }

    fun play(leadBars: Int) {
        if (state.isNone || unavailable) return
        currentHost.pausePlayback()
        engine.play(leadBars)
    }

    DisposableEffect(engine) { onDispose { engine.close() } }
    LaunchedEffect(engine) {
        val sources =
            try {
                currentHost.source(state.from)?.let { from -> currentHost.source(state.to)?.let { from to it } }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Logger.w("TransitionEditor", "No audio to preview", error)
                null
            }
        if (sources == null) {
            unavailable = true
            engine.stop()
            return@LaunchedEffect
        }
        engine.load(sources.first, sources.second, state.outgoing, state.incoming, state.toSpec())
    }
    LaunchedEffect(engine) {
        var heard = state.toSpec()
        snapshotFlow { state.toSpec() to state.isInteracting }
            .drop(1)
            .collectLatest { (spec, dragging) ->
                if (spec == heard) return@collectLatest
                val moved =
                    spec.outgoingStartMs != heard.outgoingStartMs || spec.incomingStartMs != heard.incomingStartMs ||
                        spec.bars != heard.bars
                if (dragging && moved) delay(DRAG_REST_MS)
                heard = spec
                if (state.isNone) {
                    engine.stop()
                } else {
                    engine.update(spec)
                    if (engine.status.value == MixPreviewStatus.STOPPED) play(leadBars = 1)
                }
            }
    }
    LaunchedEffect(engine) { currentHost.playbackStarts?.collect { engine.stop() } }

    return EditorPreview(engine) {
        if (engine.status.value == MixPreviewStatus.STOPPED) {
            engine.update(state.toSpec())
            play(leadBars = 2)
        } else {
            engine.stop()
        }
    }
}

@Composable
private fun TransitionEditorContent(
    state: TransitionEditorState,
    onSave: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    preview: EditorPreview? = null,
) {
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= WIDE_EDITOR_MIN_WIDTH
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            EditorHeader(state, onSave, onClose)
            if (wide) {
                // Tablets and wide panels: the songs get the larger pane, the recipe sits beside them.
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.weight(3f), verticalArrangement = Arrangement.spacedBy(12.dp)) { TransitionTimeline(state, preview) }
                    Column(Modifier.weight(2f), verticalArrangement = Arrangement.spacedBy(12.dp)) { TransitionRecipe(state) }
                }
            } else {
                TransitionTimeline(state, preview)
                TransitionRecipe(state)
            }
        }
    }
}

/** Below this width the editor stacks its panes. */
private val WIDE_EDITOR_MIN_WIDTH = 600.dp

@Composable
private fun EditorHeader(
    state: TransitionEditorState,
    onSave: () -> Unit,
    onClose: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(Res.string.mixing_edit_transition),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f),
        )
        Button(onClick = onSave, enabled = state.isDirty) { Text(stringResource(Res.string.save)) }
        IconButton(onClick = onClose) {
            Icon(MetrolistIcons.Outlined.Close, contentDescription = stringResource(Res.string.close))
        }
    }
}

/** Both songs around the blend, and how to draw on it while an ingredient is drawn by hand. */
@Composable
private fun TransitionTimeline(
    state: TransitionEditorState,
    preview: EditorPreview?,
) {
    TransitionTrackLabel(state.from, state.outgoing, warn = !state.beatMatchable)
    TransitionStage(state, preview)
    TransitionTrackLabel(state.to, state.incoming, warn = !state.beatMatchable)
    state.editing?.takeUnless { state.isNone }?.let { ingredient ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.width(4.dp).height(16.dp).background(ingredient.color, CircleShape))
            Text(
                text = stringResource(Res.string.mixing_custom_curve_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val CUSTOM_CHIP = "custom"

/** Beat matching, the preset shelf and, unless the pair changes without a blend, each ingredient. */
@Composable
private fun TransitionRecipe(state: TransitionEditorState) {
    SettingsSubScreenGroup(
        items =
            listOf(
                SettingsSubScreenItem(
                    title = stringResource(Res.string.mixing_beat_match),
                    description = stringResource(Res.string.mixing_not_beat_matchable).takeUnless { state.beatMatchable },
                    trailingContent = {
                        ExpressiveSwitch(
                            checked = state.beatMatched,
                            onCheckedChange = state::selectBeatMatch,
                            enabled = state.beatMatchable,
                        )
                    },
                    onClick = if (state.beatMatchable) ({ state.selectBeatMatch(!state.beatMatched) }) else null,
                ),
            ),
        horizontalPadding = 0.dp,
    )

    Text(stringResource(Res.string.mixing_presets), style = MaterialTheme.typography.labelLarge)
    // Custom marks a transition whose ingredients were changed: it is shown while selected, and chosen by changing them below.
    // An edited Auto transition keeps Auto's recipe, which has no chip of its own.
    val custom = state.isCustom || state.presetId == MixingPresets.DEFAULT.id
    ChipShelf(
        options =
            listOfNotNull(CUSTOM_CHIP.takeIf { custom }, AUTO_PRESET_ID) + (MixingPresets.all + MixingPresets.NONE).map { it.id },
        selectedOption = if (custom) CUSTOM_CHIP else state.presetId,
        onSelectionChange = { id -> if (id != null && id != CUSTOM_CHIP) state.selectPreset(id) },
        label = { id ->
            when (id) {
                CUSTOM_CHIP -> stringResource(Res.string.mixing_transition_custom)
                AUTO_PRESET_ID -> stringResource(Res.string.mixing_transition_auto)
                else -> presetNames[id]?.let { stringResource(it) } ?: id
            }
        },
        selectionRequired = true,
        contentPadding = PaddingValues(0.dp),
    )

    if (!state.isNone) {
        SettingsSubScreenGroup(
            items =
                listOf(
                    ingredientItem(
                        Res.string.mixing_ingredient_volume,
                        VolumeColor,
                        state.volumeChoice,
                        volumeNames,
                        state::selectVolume,
                    ),
                    ingredientItem(Res.string.mixing_ingredient_eq, EqColor, state.eqChoice, eqNames, state::selectEq),
                    ingredientItem(
                        Res.string.mixing_ingredient_filter,
                        FilterColor,
                        state.filterChoice,
                        filterNames,
                        state::selectFilter,
                    ),
                    ingredientItem(Res.string.mixing_ingredient_effects, FxColor, state.effectiveFx, fxNames, state::selectFx),
                ),
            horizontalPadding = 0.dp,
        )
    }
}

/** One ingredient of the blend: its curve's colour, the style it plays now, and a menu of the others. */
@Composable
private fun ingredientItem(
    label: StringResource,
    color: Color,
    current: Int,
    names: Map<Int, StringResource>,
    onSelect: (Int) -> Unit,
): SettingsSubScreenItem {
    var expanded by remember { mutableStateOf(false) }
    return SettingsSubScreenItem(
        title = stringResource(label),
        description = names[current]?.let { stringResource(it) },
        leadingContent = { Box(Modifier.width(4.dp).height(24.dp).background(color, CircleShape)) },
        trailingContent = {
            Box {
                Icon(MetrolistIcons.Outlined.KeyboardArrowDown, contentDescription = null)
                ExpressiveSelectionMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    options = names.keys.toList(),
                    selectedOption = current,
                    onOptionSelected = onSelect,
                    optionLabel = { stringResource(names.getValue(it)) },
                )
            }
        },
        onClick = { expanded = true },
    )
}

@Composable
private fun AnalyzingPlaceholder(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(Res.string.mixing_edit_transition),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onClose) {
                Icon(MetrolistIcons.Outlined.Close, contentDescription = stringResource(Res.string.close))
            }
        }
        Text(
            text = stringResource(Res.string.mixing_analyzing),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TransitionTrackLabel(
    song: SongItem,
    analysis: SongAnalysisEntity?,
    warn: Boolean,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AsyncImage(
            url = song.previewThumbnailUrl,
            modifier =
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
        Column(Modifier.weight(1f)) {
            Text(song.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = song.artists.joinToString { it.name },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        MixingAnalysisLabel(analysis, warn = warn && analysis?.bpm != null)
    }
}

@Composable
private fun BarsMenu(
    state: TransitionEditorState,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        FilterChip(
            selected = true,
            onClick = { expanded = true },
            label = { Text(stringResource(Res.string.mixing_bars, state.bars)) },
            trailingIcon = { Icon(MetrolistIcons.Outlined.KeyboardArrowDown, contentDescription = null) },
        )
        ExpressiveSelectionMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            options = state.barOptions,
            selectedOption = state.bars,
            onOptionSelected = state::selectBars,
            optionLabel = { stringResource(Res.string.mixing_bars, it) },
        )
    }
}

/** Plays the transition from just before it, or stops it; waits visibly while the songs are still being decoded. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PreviewButton(
    state: TransitionEditorState,
    preview: EditorPreview,
) {
    val status by preview.engine.status.collectAsState()
    val playing = status != MixPreviewStatus.STOPPED
    val label = stringResource(if (playing) Res.string.mixing_stop_preview else Res.string.mixing_preview)
    FilledTonalIconButton(
        onClick = preview.toggle,
        modifier = Modifier.semantics { contentDescription = label },
        enabled = playing || !state.isNone,
        shapes = IconButtonDefaults.shapes(),
    ) {
        if (status == MixPreviewStatus.LOADING) {
            LoadingIndicator(Modifier.size(24.dp))
        } else {
            Icon(if (playing) MetrolistIcons.Filled.Stop else MetrolistIcons.Filled.PlayArrow, contentDescription = null)
        }
    }
}

private val LANE_HEIGHT = 104.dp

// Each side of the blend shows a fifth of its length: the blend gets about 70 % of the stage, as in Spotify's editor.
private const val STAGE_MARGIN_SHARE = 0.2
private val RULER_HEIGHT = 56.dp
private val BARS_ROW_HEIGHT = 52.dp
private val CURVE_INSET = 8.dp
private val HANDLE_RADIUS = 7.dp
private val HANDLE_REACH = 24.dp
private const val WAVEFORM_STEP_PX = 2f

/** Where the blend sits on the stage: [padding] seconds either side of its [overlap] seconds of [bars] four-beat bars. */
private class StageScale(
    val padding: Double,
    val overlap: Double,
    val bars: Int,
) {
    val span = overlap + 2 * padding
    val beatSeconds = overlap / (bars * BEATS_PER_BAR)

    /** The x of [blendSeconds] from the blend's start on a stage [width] wide. */
    fun x(
        blendSeconds: Double,
        width: Float,
    ) = ((padding + blendSeconds) / span * width).toFloat()
}

/** A curve's (u, value) on a lane: u across the blend box, value 1 at the top and 0 at the bottom, [inset] from the edges. */
private class CurvePlot(
    private val boxStart: Float,
    private val boxEnd: Float,
    height: Float,
    private val inset: Float,
) {
    private val bottom = height - inset

    fun x(u: Double) = boxStart + (boxEnd - boxStart) * u.toFloat()

    fun y(value: Double) = bottom - (bottom - inset) * value.toFloat().coerceIn(0f, 1f)

    fun offset(point: CurvePoint) = Offset(x(point.u), y(point.value))

    fun u(x: Float) = ((x - boxStart) / (boxEnd - boxStart)).toDouble().coerceIn(0.0, 1.0)

    fun value(y: Float) = ((bottom - y) / (bottom - inset)).toDouble().coerceIn(0.0, 1.0)
}

private fun Density.curvePlot(
    scale: StageScale,
    size: Size,
) = CurvePlot(scale.x(0.0, size.width), scale.x(scale.overlap, size.width), size.height, CURVE_INSET.toPx())

/**
 * Both songs on one time axis around the blend: the outgoing song on top, the incoming one below, the blend box across
 * both divided into bars and beats, with the beat ruler and the play button between them and the blend's length below.
 * While a preview plays, a line follows it.
 */
@Composable
private fun TransitionStage(
    state: TransitionEditorState,
    preview: EditorPreview?,
) {
    // The blend takes most of the stage, as it is what plays; the songs around it are a drag away.
    val scale = StageScale(state.overlapSeconds * STAGE_MARGIN_SHARE, state.overlapSeconds, state.bars)
    // Seconds from the blend's start, on the outgoing song's clock, then on the incoming song's once it plays alone.
    val heard =
        preview?.let {
            it.engine.playhead
                .collectAsState()
                .value
        }
    val playhead = heard?.run { outgoingSeconds?.minus(state.outgoingStart) ?: incomingSeconds?.minus(state.incomingStart) }
    val boxColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val lineColor = MaterialTheme.colorScheme.onSurface
    Box(Modifier.fillMaxWidth().drawBehind { drawBlendBox(scale, boxColor, lineColor) }) {
        Column {
            // Primary marks the playhead and the bars, so the songs take the other two accents.
            StageLane(state, incoming = false, scale, MaterialTheme.colorScheme.secondary, playhead)
            Box(Modifier.fillMaxWidth().height(RULER_HEIGHT), contentAlignment = Alignment.Center) {
                BeatRuler(scale, playhead, Modifier.matchParentSize())
                preview?.let { PreviewButton(state, it) }
            }
            StageLane(state, incoming = true, scale, MaterialTheme.colorScheme.tertiary, playhead)
            Spacer(Modifier.height(BARS_ROW_HEIGHT))
        }
        BarsMenu(state, Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp))
    }
}

/** The blend box behind both lanes, its bars and, fainter, their beats. */
private fun DrawScope.drawBlendBox(
    scale: StageScale,
    boxColor: Color,
    lineColor: Color,
) {
    val start = scale.x(0.0, size.width)
    val end = scale.x(scale.overlap, size.width)
    drawRoundRect(boxColor, Offset(start, 0f), Size(end - start, size.height), CornerRadius(16.dp.toPx()))
    for (beat in 1 until scale.bars * BEATS_PER_BAR) {
        val x = scale.x(beat * scale.beatSeconds, size.width)
        val bar = beat % BEATS_PER_BAR == 0
        drawLine(lineColor.copy(alpha = if (bar) 0.18f else 0.07f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
    }
    for (x in listOf(start, end)) drawLine(lineColor.copy(alpha = 0.6f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
}

/** Ticks on the blend's beat grid across the whole stage: tall for each bar, short for the beats between. */
@Composable
private fun BeatRuler(
    scale: StageScale,
    playhead: Double?,
    modifier: Modifier = Modifier,
) {
    val barColor = MaterialTheme.colorScheme.primary
    val beatColor = MaterialTheme.colorScheme.onSurfaceVariant
    val playheadColor = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        val middle = size.height / 2
        val reach = 8.dp.toPx()
        val first = ceil(-scale.padding / scale.beatSeconds).toInt()
        val last = floor((scale.span - scale.padding) / scale.beatSeconds).toInt()
        for (beat in first..last) {
            val x = scale.x(beat * scale.beatSeconds, size.width)
            val bar = beat.mod(BEATS_PER_BAR) == 0
            val half = if (bar) reach else reach / 2
            drawLine(
                color = if (bar) barColor else beatColor.copy(alpha = 0.6f),
                start = Offset(x, middle - half),
                end = Offset(x, middle + half),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        playhead?.let { drawPlayhead(scale.x(it, size.width), playheadColor) }
    }
}

private fun DrawScope.drawPlayhead(
    x: Float,
    color: Color,
) {
    if (x in 0f..size.width) drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.5.dp.toPx())
}

/**
 * One song under the blend box with the curves it plays. Dragging the song sideways slides it under the box, snapping to
 * a beat (or 100 ms) when let go; while an ingredient is drawn by hand, its points can be added, dragged and removed here.
 * A focused lane also takes the keyboard: arrows step a beat (a second without beat matching; a bar for the incoming song,
 * whose start keeps the bars together), Shift or Page Up/Down four times that (ten seconds), Alt 10 ms, Home/End the
 * start's limits.
 */
@Composable
private fun StageLane(
    state: TransitionEditorState,
    incoming: Boolean,
    scale: StageScale,
    color: Color,
    playhead: Double?,
) {
    val analysis = if (incoming) state.incoming else state.outgoing
    val songStart = if (incoming) state.incomingStart else state.outgoingStart
    val downbeats = (if (incoming) state.incomingDownbeats else state.outgoingDownbeats).takeIf { state.beatMatched }
    val automation = state.automation
    val curves =
        when {
            state.isNone -> emptyList()
            incoming -> listOf(automation.volumeIn to VolumeColor, automation.eqLowIn to EqColor, automation.cutoffIn to FilterColor)
            else -> listOf(automation.volumeOut to VolumeColor, automation.eqLowOut to EqColor, automation.cutoffOut to FilterColor)
        }
    val editingColor = state.editing?.color?.takeUnless { state.isNone }
    val points = state.points(incoming)
    val handleFill = MaterialTheme.colorScheme.surface
    val playheadColor = MaterialTheme.colorScheme.primary
    // The incoming song only starts on beats that keep the bars together, so its arrow keys step a bar.
    val beatSeconds = analysis?.bpm?.let { 60.0 / it * if (incoming && state.beatMatched) BEATS_PER_BAR else 1 }
    val currentScale by rememberUpdatedState(scale)
    val focus = remember { FocusRequester() }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(LANE_HEIGHT)
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { event ->
                val step = keyboardStep(event, state.beatMatched, beatSeconds) ?: return@onKeyEvent false
                if (event.type == KeyEventType.KeyDown) state.moveStart(incoming, step.first, step.second)
                true
            }.pointerInput(state, incoming) { laneGestures(state, incoming, { currentScale }, onDown = focus::requestFocus) },
    ) {
        val secondsPerPx = scale.span / size.width
        val plot = curvePlot(scale, size)
        val boxStart = scale.x(0.0, size.width)
        val boxEnd = scale.x(scale.overlap, size.width)
        drawWaveform(analysis?.waveform, songStart - scale.padding, secondsPerPx, color, boxStart, boxEnd)
        downbeats?.forEach { beat ->
            val x = ((beat - songStart + scale.padding) / secondsPerPx).toFloat()
            if (x in 0f..size.width) drawLine(color, Offset(x, 0f), Offset(x, size.height * 0.1f), strokeWidth = 2f)
        }
        curves.forEach { (curve, curveColor) -> drawCurve(curve, curveColor, plot, emphasized = curveColor == editingColor) }
        if (editingColor != null) drawHandles(points, editingColor, handleFill, plot)
        playhead?.let { drawPlayhead(scale.x(it, size.width), playheadColor) }
    }
}

private fun TransitionEditorState.moveStart(
    incoming: Boolean,
    deltaSeconds: Double,
    snap: Boolean,
) = if (incoming) moveIncoming(deltaSeconds, snap) else moveOutgoing(deltaSeconds, snap)

/**
 * A lane's touch: a hand-drawn point under the finger is dragged (between its neighbours) or, tapped, removed. Elsewhere a
 * tap inside the blend box adds a point, and a sideways drag slides the song, leaving vertical drags to the editor's scroll.
 */
private suspend fun PointerInputScope.laneGestures(
    state: TransitionEditorState,
    incoming: Boolean,
    scale: () -> StageScale,
    onDown: () -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown()
    onDown()
    val stage = scale()
    val width = size.width.toFloat()
    val plot = curvePlot(stage, size.toSize())
    val points = state.points(incoming)
    val handle =
        points.indices
            .map { it to (plot.offset(points[it]) - down.position).getDistance() }
            .filter { it.second <= HANDLE_REACH.toPx() }
            .minByOrNull { it.second }
            ?.first
    var dragging = false
    var travel = Offset.Zero
    var released = false
    try {
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            // Another handler, such as the editor's scroll, took the gesture.
            if (change.isConsumed) return@awaitEachGesture
            if (!change.pressed) {
                // A tap counts only when let go inside the lane.
                released = !change.isOutOfBounds(size, extendedTouchPadding)
                break
            }
            val delta = change.positionChange()
            travel += delta
            if (!dragging) {
                if (travel.getDistance() <= viewConfiguration.touchSlop) continue
                if (handle == null && abs(travel.y) > abs(travel.x)) return@awaitEachGesture
                dragging = true
                state.isInteracting = true
            }
            change.consume()
            if (handle != null) {
                state.movePoint(incoming, handle, plot.u(change.position.x), plot.value(change.position.y))
            } else {
                // Dragging the song right brings an earlier moment of it under the blend box.
                state.moveStart(incoming, -delta.x / width * stage.span, snap = false)
            }
        }
        if (dragging && handle == null) state.moveStart(incoming, 0.0, snap = true)
    } finally {
        if (dragging) state.isInteracting = false
    }
    when {
        dragging || !released -> {}

        handle != null -> {
            state.removePoint(incoming, handle)
        }

        points.isNotEmpty() && down.position.x in plot.x(0.0)..plot.x(1.0) -> {
            val u = plot.u(down.position.x)
            // Only a tap on the curve itself adds a point there.
            if (abs(plot.y(points.toCurve().at(u)) - down.position.y) <= HANDLE_REACH.toPx()) {
                state.addPoint(incoming, u, plot.value(down.position.y))
            }
        }
    }
}

/** What a key press does to a start: seconds to move by, and whether it then snaps; null for other keys. */
private fun keyboardStep(
    event: KeyEvent,
    beatMatched: Boolean,
    beatSeconds: Double?,
): Pair<Double, Boolean>? {
    val beat = beatSeconds?.takeIf { beatMatched } ?: 1.0
    val bar = if (beatSeconds != null && beatMatched) beat * BEATS_PER_BAR else 10.0
    val direction =
        when (event.key) {
            Key.DirectionRight, Key.PageDown -> 1.0
            Key.DirectionLeft, Key.PageUp -> -1.0
            else -> 0.0
        }
    return when {
        event.key == Key.MoveHome -> -KEY_TO_LIMIT to false
        event.key == Key.MoveEnd -> KEY_TO_LIMIT to false
        direction == 0.0 -> null
        event.isAltPressed -> direction * 0.01 to false
        event.isShiftPressed || event.key == Key.PageUp || event.key == Key.PageDown -> direction * bar to beatMatched
        else -> direction * beat to beatMatched
    }
}

private const val KEY_TO_LIMIT = 1e6

/** [curve] across the blend box; the one being drawn by hand is thicker. */
private fun DrawScope.drawCurve(
    curve: Curve,
    color: Color,
    plot: CurvePlot,
    emphasized: Boolean,
) {
    val steps = 96
    val path = Path()
    for (step in 0..steps) {
        val u = step.toDouble() / steps
        val x = plot.x(u)
        val y = plot.y(curve.at(u))
        if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    val width = if (emphasized) 4.dp else 2.5.dp
    drawPath(path, color, style = Stroke(width.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** The points of the curve drawn by hand; the two ends, fixed in time, are filled. */
private fun DrawScope.drawHandles(
    points: List<CurvePoint>,
    color: Color,
    fill: Color,
    plot: CurvePlot,
) {
    val radius = HANDLE_RADIUS.toPx()
    points.forEachIndexed { index, point ->
        val center = plot.offset(point)
        val end = index == 0 || index == points.lastIndex
        drawCircle(if (end) color else fill, radius, center)
        drawCircle(color, radius, center, style = Stroke(2.5.dp.toPx()))
    }
}

/**
 * The song's loudness from [firstSecond] on, mirrored around the lane's middle in two layers, a light core over a full
 * outline; dimmed outside the blend box. Without a waveform, a flat line.
 */
private fun DrawScope.drawWaveform(
    waveform: ByteArray?,
    firstSecond: Double,
    secondsPerPx: Double,
    color: Color,
    boxStart: Float,
    boxEnd: Float,
) {
    val middle = size.height / 2
    if (waveform == null) {
        drawLine(color.copy(alpha = 0.4f), Offset(0f, middle), Offset(size.width, middle), strokeWidth = 2f)
        return
    }
    val levels =
        FloatArray((size.width / WAVEFORM_STEP_PX).toInt() + 2) { step ->
            val position = (firstSecond + step * WAVEFORM_STEP_PX * secondsPerPx) * MIXING_WAVEFORM_PER_SECOND
            if (position < 0) {
                0f
            } else {
                // Between the envelope's ten values a second, so the outline doesn't step.
                val index = position.toInt()
                val fraction = (position - index).toFloat()
                waveform.loudnessAt(index) * (1 - fraction) + waveform.loudnessAt(index + 1) * fraction
            }
        }
    val outline = mirroredPath(levels, middle * 0.95f)
    val core = mirroredPath(levels, middle * 0.5f)
    val coreColor = lerp(color, Color.White, 0.55f)
    drawPath(outline, color.copy(alpha = 0.3f))
    drawPath(core, coreColor.copy(alpha = 0.3f))
    clipRect(left = boxStart, right = boxEnd) {
        drawPath(outline, color)
        drawPath(core, coreColor)
    }
}

/** [levels] (0..1, one every [WAVEFORM_STEP_PX]) as a shape mirrored around the middle, at most [reach] from it. */
private fun DrawScope.mirroredPath(
    levels: FloatArray,
    reach: Float,
): Path {
    val middle = size.height / 2
    val path = Path()
    levels.forEachIndexed { step, level ->
        val y = middle - max(level * reach, 0.5f)
        if (step == 0) path.moveTo(0f, y) else path.lineTo(step * WAVEFORM_STEP_PX, y)
    }
    for (step in levels.indices.reversed()) path.lineTo(step * WAVEFORM_STEP_PX, middle + max(levels[step] * reach, 0.5f))
    path.close()
    return path
}
