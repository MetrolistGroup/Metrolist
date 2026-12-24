package com.metrolist.shared.ui.mixing

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.MixingTransitionEntity
import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.mixing_analyzing
import com.metrolist.shared.generated.resources.mixing_bpm
import com.metrolist.shared.generated.resources.mixing_discard
import com.metrolist.shared.generated.resources.mixing_discard_message
import com.metrolist.shared.generated.resources.mixing_discard_title
import com.metrolist.shared.generated.resources.mixing_fine_tune
import com.metrolist.shared.generated.resources.mixing_keep_editing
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
import com.metrolist.shared.generated.resources.mixing_transition_auto
import com.metrolist.shared.generated.resources.mixing_transition_custom
import com.metrolist.shared.generated.resources.mixing_transition_title
import com.metrolist.shared.generated.resources.save
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.playback.MixingPresets
import com.metrolist.shared.playback.MixingTransitionChanges
import com.metrolist.shared.playback.automix.MixPreviewSource
import com.metrolist.shared.playback.automix.MixPreviewStatus
import com.metrolist.shared.playback.automix.MixingLivePreview
import com.metrolist.shared.playback.mixingPlaylistKey
import com.metrolist.shared.ui.components.camelotKey
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.components.rememberSongAnalyses
import com.metrolist.shared.ui.icons.MetrolistIcons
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
import kotlin.math.roundToInt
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
    /** Shown where the editor can't be swiped away. */
    showClose: Boolean = false,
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
        AnalyzingPlaceholder(onClose.takeIf { showClose }, modifier)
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

    val audio = rememberEditorPreview(state, previewHost)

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
        onClose = requestClose.takeIf { showClose },
        audio = audio,
        modifier = modifier,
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
): StageAudio? {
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
    val status = engine.status.collectAsState()
    val playhead = engine.playhead.collectAsState()
    val waveforms = engine.waveforms.collectAsState()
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

    return StageAudio(
        status = status,
        playhead = playhead,
        waveforms = waveforms,
        toggle = {
            if (engine.status.value == MixPreviewStatus.STOPPED) {
                engine.update(state.toSpec())
                play(leadBars = 2)
            } else {
                engine.stop()
            }
        },
        playSong = { incoming, fromSeconds ->
            if (!unavailable) {
                currentHost.pausePlayback()
                engine.update(state.toSpec())
                engine.playSong(incoming, fromSeconds)
            }
        },
        stop = engine::stop,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TransitionEditorContent(
    state: TransitionEditorState,
    onSave: () -> Unit,
    /** Null where the editor is swiped away instead. */
    onClose: (() -> Unit)?,
    audio: StageAudio?,
    modifier: Modifier = Modifier,
    fineTuneOpen: Boolean = false,
) {
    var fineTune by remember(state) { mutableStateOf(fineTuneOpen) }
    val motion = MaterialTheme.motionScheme
    val sizeSpec = motion.defaultSpatialSpec<IntSize>()
    val alphaSpec = motion.defaultEffectsSpec<Float>()

    val songs: @Composable ColumnScope.() -> Unit = {
        SongRow(state.from, state.outgoing, incoming = false)
        TransitionStage(state, audio, editingVisible = fineTune)
        SongRow(state.to, state.incoming, incoming = true)
    }
    val settings: @Composable ColumnScope.() -> Unit = {
        Presets(state)
        AnimatedVisibility(
            visible = fineTune,
            enter = expandVertically(sizeSpec) + fadeIn(alphaSpec),
            exit = shrinkVertically(sizeSpec) + fadeOut(alphaSpec),
        ) {
            TransitionFineTune(state, Modifier.padding(horizontal = 16.dp))
        }
    }

    BoxWithConstraints(modifier) {
        val wide = maxWidth >= WIDE_EDITOR_MIN_WIDTH
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            EditorHeader(onClose) {
                val label = stringResource(Res.string.mixing_fine_tune)
                FilledTonalIconToggleButton(
                    checked = fineTune,
                    onCheckedChange = { fineTune = it },
                    shapes = IconButtonDefaults.toggleableShapes(),
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(MetrolistIcons.Outlined.Tune, contentDescription = label)
                }
                Button(onClick = onSave, enabled = state.isDirty, modifier = Modifier.height(48.dp)) {
                    Text(stringResource(Res.string.save))
                }
            }
            if (wide) {
                // Tablets and wide panels: the songs get the larger pane, the recipe sits beside them.
                Row {
                    Column(Modifier.weight(3f), verticalArrangement = Arrangement.spacedBy(12.dp), content = songs)
                    Column(Modifier.weight(2f), verticalArrangement = Arrangement.spacedBy(12.dp), content = settings)
                }
            } else {
                songs()
                settings()
            }
        }
    }
}

/** Below this width the editor stacks its panes. */
private val WIDE_EDITOR_MIN_WIDTH = 600.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EditorHeader(
    onClose: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(Res.string.mixing_transition_title),
            style = MaterialTheme.typography.titleLargeEmphasized,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        actions()
        onClose?.let {
            IconButton(onClick = it) { Icon(MetrolistIcons.Outlined.Close, contentDescription = stringResource(Res.string.close)) }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SongRow(
    song: SongItem,
    analysis: SongAnalysisEntity?,
    incoming: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AsyncImage(
            url = song.previewThumbnailUrl,
            modifier = Modifier.size(56.dp).clip(MaterialTheme.shapes.extraSmall).background(colors.surfaceContainerHigh),
        )
        Column(Modifier.weight(1f)) {
            Text(song.title, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = song.artists.joinToString { it.name },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        analysis?.tempo?.bpm?.let {
            Text(
                text = stringResource(Res.string.mixing_bpm, it.roundToInt()),
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant,
            )
        }
        camelotKey(analysis?.keyName)?.let { key ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = if (incoming) colors.tertiaryContainer else colors.primaryContainer,
                contentColor = if (incoming) colors.onTertiaryContainer else colors.onPrimaryContainer,
            ) {
                Text(key, style = MaterialTheme.typography.labelLargeEmphasized, modifier = Modifier.padding(12.dp, 6.dp))
            }
        }
    }
}

private const val CUSTOM_PRESET = "custom"

/** The recipes as one connected group, scrolling where they don't fit. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Presets(state: TransitionEditorState) {
    // Custom marks a transition whose ingredients were changed: it is shown while selected, and chosen by changing them.
    // An edited Auto transition keeps Auto's recipe, which has no button of its own.
    val custom = state.isCustom || state.presetId == MixingPresets.DEFAULT.id
    val options = listOfNotNull(CUSTOM_PRESET.takeIf { custom }, AUTO_PRESET_ID) + (MixingPresets.all + MixingPresets.NONE).map { it.id }
    val selected = if (custom) CUSTOM_PRESET else state.presetId
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        options.forEachIndexed { index, id ->
            ToggleButton(
                checked = id == selected,
                onCheckedChange = { if (id != CUSTOM_PRESET) state.selectPreset(id) },
                shapes =
                    when (index) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    },
                // The default container is too close to the sheet's own color to read as a group.
                colors = ToggleButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
                modifier = Modifier.semantics { role = Role.RadioButton },
            ) {
                Text(
                    text =
                        when (id) {
                            CUSTOM_PRESET -> stringResource(Res.string.mixing_transition_custom)
                            AUTO_PRESET_ID -> stringResource(Res.string.mixing_transition_auto)
                            else -> presetNames[id]?.let { stringResource(it) } ?: id
                        },
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun AnalyzingPlaceholder(
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        EditorHeader(onClose)
        Text(
            text = stringResource(Res.string.mixing_analyzing),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}
