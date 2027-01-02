package com.metrolist.shared.ui.mixing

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ShapeDefaults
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.daos.DatabaseDao
import com.metrolist.shared.db.entities.MixingTransitionEntity
import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.mixing_bpm
import com.metrolist.shared.generated.resources.mixing_discard
import com.metrolist.shared.generated.resources.mixing_discard_message
import com.metrolist.shared.generated.resources.mixing_discard_title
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
import com.metrolist.shared.generated.resources.mixing_save_failed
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
import com.metrolist.shared.playback.automix.mixingLivePreview
import com.metrolist.shared.playback.fadesWithoutAnalysis
import com.metrolist.shared.playback.forTransitionSide
import com.metrolist.shared.playback.mixingPlaylistKey
import com.metrolist.shared.ui.components.analysisFailed
import com.metrolist.shared.ui.components.analysisMessage
import com.metrolist.shared.ui.components.camelotKey
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.theme.morphSafe
import com.metrolist.shared.ui.utils.verticalScrollWithDrag
import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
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
    internal var restored: TransitionEditorState.Edits? = null

    /** A running save closes the editor itself, or keeps it open when it fails. */
    internal var saving by mutableStateOf(false)

    val hasUnsavedEdits: Boolean get() = draft?.isDirty ?: (restored != null)

    companion object {
        val Saver =
            Saver<TransitionDiscardGuard, Any>(
                save = { guard -> (guard.draft?.saveEdits() ?: guard.restored)?.let { Json.encodeToString(it) } },
                restore = { saved ->
                    if (saved !is String) return@Saver null
                    val edits =
                        try {
                            Json.decodeFromString<TransitionEditorState.Edits>(saved)
                        } catch (_: IllegalArgumentException) {
                            return@Saver null
                        }
                    TransitionDiscardGuard().apply { restored = edits }
                },
            )
    }

    /** Runs [leave] now, or once the user has agreed to discard the edits. */
    fun request(leave: () -> Unit) {
        if (saving) return
        if (hasUnsavedEdits) pending = leave else leave()
    }
}

/** What the editor's live preview needs from the app. */
class TransitionPreviewHost(
    /** A complete local copy of a song's audio, or null when it can't be had. */
    val source: suspend (SongItem) -> MixPreviewSource?,
    /** Returns false if local playback cannot be paused. */
    val pausePlayback: suspend () -> Boolean,
    val playbackStarts: Flow<*>,
    val volume: Flow<Float>,
    /** Moves the pair to the front of the analysis queue. */
    val analyzeFirst: suspend (playlistId: String, songs: List<SongItem>) -> Unit,
    /** Takes back [analyzeFirst] when the pair has no Custom transition, which is the only one that needs whole songs. */
    val stopAnalyzingFirst: (songs: List<SongItem>) -> Unit,
) {
    internal var allowAutomatic = true
    internal var onSuspend: (() -> Unit)? = null

    /** Focus, route or visibility loss requires an explicit restart. */
    fun suspendPreview() {
        allowAutomatic = false
        onSuspend?.invoke()
    }
}

// Room can emit the same grid with a new waveform array, or fill in the key without changing analyzedAt.
private fun SongAnalysisEntity?.matches(other: SongAnalysisEntity?): Boolean =
    if (this == null || other == null) this === other else sameAs(other)

private fun SongAnalysisEntity.sameAs(other: SongAnalysisEntity): Boolean =
    detectorId == other.detectorId && keyName == other.keyName && bpm == other.bpm &&
        beatsJson == other.beatsJson && downbeatsJson == other.downbeatsJson && waveform.contentEquals(other.waveform) &&
        vocals.contentEquals(other.vocals)

@Composable
private fun rememberAnalysis(
    dao: DatabaseDao,
    songId: String,
    outgoing: Boolean,
): SongAnalysisEntity? {
    val analysis by
        remember(songId, outgoing) {
            dao.songAnalysisFlow(songId).map { it?.forTransitionSide(outgoing) }.flowOn(Dispatchers.Default)
        }.collectAsState(null)
    // The state keeps the previous song's row until the new query answers.
    return analysis?.takeIf { it.songId == songId }
}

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
    TransitionDiscardDialog(guard)
    val requestClose = { guard.request(onClose) }
    val dao = remember { KoinPlatform.getKoin().get<MusicDatabase>().dao() }
    val playlistKey = mixingPlaylistKey(playlistId)
    val outgoing = rememberAnalysis(dao, from.id, outgoing = true)
    val incoming = rememberAnalysis(dao, to.id, outgoing = false)
    var isCustom by remember(playlistKey, from.id, to.id) { mutableStateOf(false) }
    var saved by remember(playlistKey, from.id, to.id) { mutableStateOf<SavedTransition?>(null) }
    LaunchedEffect(playlistKey, from.id, to.id) {
        val row = dao.mixingTransition(playlistKey, from.id, to.id)
        isCustom = row != null
        saved = SavedTransition(row)
    }
    LaunchedEffect(previewHost, playlistId, from.id, to.id) { previewHost?.analyzeFirst?.invoke(playlistId, listOf(from, to)) }
    DisposableEffect(previewHost, playlistKey, from.id, to.id) {
        onDispose { if (!isCustom) previewHost?.stopAnalyzingFirst?.invoke(listOf(from, to)) }
    }
    val loaded = saved ?: return
    // Editing waits for both analyses unless a song can't get one. Once open, a retry must not hide the draft.
    var editing by remember(playlistKey, from.id, to.id) { mutableStateOf(false) }
    val awaited =
        listOf(from to outgoing, to to incoming)
            .firstOrNull { (song, analysis) -> analysis == null && !song.fadesWithoutAnalysis && !analysisFailed(song) }
            ?.first
    if (awaited == null) editing = true
    if (awaited != null && !editing) {
        AnalyzingPlaceholder(awaited, requestClose.takeIf { showClose }, modifier)
        return
    }
    var current by
        remember(loaded) {
            mutableStateOf(TransitionEditorState(from, to, outgoing, incoming, loaded.row).apply { restoreEdits(guard.restored) })
        }
    val state = current
    val scope = rememberCoroutineScope()
    var saveFailed by remember(loaded) { mutableStateOf(false) }
    DisposableEffect(loaded, guard) {
        guard.draft = state
        guard.restored = null
        onDispose {
            guard.draft = null
            guard.pending = null
            guard.saving = false
        }
    }
    val audio = rememberEditorPreview(state, previewHost)
    LaunchedEffect(state, outgoing, incoming, audio?.status) {
        if (state.outgoing.matches(outgoing) && state.incoming.matches(incoming)) return@LaunchedEffect
        // New beats also replace the gesture handlers. Beats the blend was missing don't wait for the preview to end.
        snapshotFlow {
            guard.draft === state && guard.pending == null && !guard.saving && !state.isInteracting &&
                (state.findingBeats || audio == null || audio.status.value == MixPreviewStatus.STOPPED)
        }.first { it }
        current = TransitionEditorState(from, to, outgoing, incoming, loaded.row).apply { restoreEdits(state.saveEdits()) }
        guard.draft = current
    }

    TransitionEditorContent(
        state = state,
        saving = guard.saving,
        saveFailed = saveFailed,
        onSave = {
            if (!guard.saving) {
                guard.saving = true
                saveFailed = false
                scope.launch {
                    val row = state.toEntity(playlistKey, Clock.System.now().toEpochMilliseconds())
                    try {
                        // Closing the editor must not separate a stored edit from the news of it.
                        withContext(NonCancellable) {
                            if (row != null) dao.upsert(row) else loaded.row?.let { dao.delete(it) }
                            isCustom = row != null
                            MixingTransitionChanges.notifyChanged(playlistKey, from.id, to.id)
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Logger.w("TransitionEditor", "Couldn't save transition", error)
                        saveFailed = true
                        guard.saving = false
                        return@launch
                    }
                    // The same pair can be opened again while the editor animates out.
                    saved = SavedTransition(row)
                    onClose()
                }
            }
        },
        onClose = requestClose.takeIf { showClose },
        audio = audio,
        modifier = modifier,
    )
}

@Composable
private fun TransitionDiscardDialog(guard: TransitionDiscardGuard) {
    guard.pending?.let { leave ->
        AlertDialog(
            onDismissRequest = { guard.pending = null },
            title = { Text(stringResource(Res.string.mixing_discard_title)) },
            text = { Text(stringResource(Res.string.mixing_discard_message)) },
            confirmButton = {
                TextButton(onClick = {
                    guard.draft = null
                    guard.restored = null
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
    val engine = remember(state.from.id, state.to.id, host) { mixingLivePreview(host::suspendPreview) }
    // Null while the audio is being decoded.
    var loaded by remember(engine) { mutableStateOf<Boolean?>(null) }
    var attempt by remember(engine) { mutableIntStateOf(0) }
    // The bars to play before the blend, once everything is ready.
    var pending by remember(engine) { mutableStateOf<Int?>(null) }

    fun stop() {
        pending = null
        engine.stop()
    }

    fun request(
        leadBars: Int,
        automatic: Boolean = false,
    ) {
        if (automatic && (!host.allowAutomatic || loaded == false)) return
        if (loaded == false) attempt++
        pending = leadBars
    }

    DisposableEffect(engine) {
        host.onSuspend = {
            pending = null
            engine.close()
        }
        onDispose {
            host.onSuspend = null
            engine.close()
        }
    }
    val playback = engine.status.collectAsState()
    val status = remember(engine) { derivedStateOf { if (pending != null) MixPreviewStatus.LOADING else playback.value } }
    val playhead = engine.playhead.collectAsState()
    val matched = engine.matched.collectAsState()
    LaunchedEffect(engine) { host.volume.collect { engine.volume = it } }
    LaunchedEffect(host) { host.playbackStarts.collect { host.suspendPreview() } }
    LaunchedEffect(engine, state) {
        var heard = state.toSpec()
        engine.retime(state.outgoing, state.incoming, heard)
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
                    stop()
                } else {
                    engine.update(spec)
                    if (engine.status.value == MixPreviewStatus.STOPPED && pending == null) {
                        request(leadBars = 1, automatic = true)
                    }
                }
            }
    }

    LaunchedEffect(engine, attempt) {
        loaded = null
        val ready =
            try {
                val from = host.source(state.from)
                val to = from?.let { host.source(state.to) }
                to != null && engine.load(from, to)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Logger.w("TransitionEditor", "No audio to preview", error)
                false
            }
        if (!ready) pending = null
        loaded = ready
    }
    LaunchedEffect(engine, pending, loaded) {
        val leadBars = pending ?: return@LaunchedEffect
        if (loaded != true) return@LaunchedEffect
        if (host.pausePlayback()) {
            host.allowAutomatic = true
            engine.play(leadBars)
        }
        pending = null
    }

    return StageAudio(
        status = status,
        playhead = playhead,
        matched = matched,
        toggle = { if (status.value == MixPreviewStatus.STOPPED) request(leadBars = 2) else stop() },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TransitionEditorContent(
    state: TransitionEditorState,
    saving: Boolean,
    saveFailed: Boolean,
    onSave: () -> Unit,
    /** Null where the editor is swiped away instead. */
    onClose: (() -> Unit)?,
    audio: StageAudio?,
    modifier: Modifier = Modifier,
) {
    val songs: @Composable ColumnScope.() -> Unit = {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            EditorCard(0) { SongRow(state.from, state.outgoing, incoming = false) }
            EditorCard(1) { TransitionStage(state, audio, Modifier.padding(vertical = 2.dp)) }
            EditorCard(2) { SongRow(state.to, state.incoming, incoming = true) }
        }
        TransitionControls(state, audio, Modifier.padding(horizontal = 16.dp))
    }
    val settings: @Composable ColumnScope.() -> Unit = {
        Presets(state)
        TransitionFineTune(state, audio?.matched?.value != false, Modifier.padding(horizontal = 16.dp))
    }

    // The row being written is the last one, so the editor takes no more edits until it closes or the save fails.
    val input =
        if (saving) {
            Modifier
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }.onPreviewKeyEvent { true }
                .clearAndSetSemantics {}
        } else {
            Modifier
        }
    BoxWithConstraints(modifier.then(input)) {
        val wide = maxWidth >= WIDE_EDITOR_MIN_WIDTH
        Column(
            modifier = Modifier.verticalScrollWithDrag(rememberScrollState()).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            EditorHeader(onClose) {
                Button(onClick = onSave, enabled = !saving && state.isDirty, modifier = Modifier.height(48.dp)) {
                    Text(stringResource(Res.string.save))
                }
            }
            if (saveFailed) {
                Text(
                    text = stringResource(Res.string.mixing_save_failed),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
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

// The app theme's shapes are much rounder than Material's, too round for groups this dense.
internal val CARD_CORNER = 12.dp
internal val INNER_CORNER = 4.dp
internal val CHIP_CORNER = 8.dp

private fun chipShape(
    start: Dp = CHIP_CORNER,
    end: Dp = CHIP_CORNER,
) = RoundedCornerShape(topStart = start, topEnd = end, bottomEnd = end, bottomStart = start)

@Composable
private fun EditorCard(
    index: Int,
    content: @Composable () -> Unit,
) {
    Surface(
        shape =
            when (index) {
                0 -> RoundedCornerShape(CARD_CORNER, CARD_CORNER, INNER_CORNER, INNER_CORNER)
                2 -> RoundedCornerShape(INNER_CORNER, INNER_CORNER, CARD_CORNER, CARD_CORNER)
                else -> RoundedCornerShape(INNER_CORNER)
            },
        color = MaterialTheme.colorScheme.surfaceContainer,
        content = content,
    )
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
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AsyncImage(
            url = song.previewThumbnailUrl,
            // The app theme overrides Material's 4 dp extraSmall with 16 dp.
            modifier = Modifier.size(48.dp).clip(ShapeDefaults.ExtraSmall).background(colors.surfaceContainerHigh),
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
        AnalysisChip(analysis?.tempo?.bpm?.roundToInt(), camelotKey(analysis?.keyName), incoming)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AnalysisChip(
    bpm: Int?,
    key: String?,
    incoming: Boolean,
) {
    if (bpm == null && key == null) return
    val colors = MaterialTheme.colorScheme
    val container = if (incoming) colors.tertiaryContainer else colors.primaryContainer
    val content = if (incoming) colors.onTertiaryContainer else colors.onPrimaryContainer

    @Composable
    fun Segment(
        text: String,
        shape: Shape,
        modifier: Modifier = Modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = content,
            maxLines = 1,
            modifier =
                modifier
                    .background(container, shape)
                    .heightIn(min = 32.dp)
                    .wrapContentHeight()
                    .padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        if (bpm != null) {
            val description = stringResource(Res.string.mixing_bpm, bpm)
            Segment(
                text = bpm.toString(),
                shape = chipShape(end = if (key == null) CHIP_CORNER else INNER_CORNER),
                modifier = Modifier.semantics { contentDescription = description },
            )
        }
        if (key != null) {
            Segment(key, chipShape(start = if (bpm == null) CHIP_CORNER else INNER_CORNER))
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
                    }.morphSafe(),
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
    song: SongItem,
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        EditorHeader(onClose)
        Text(
            text = analysisMessage(song),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}
