package com.metrolist.android.ui.component

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.shared.ui.components.rememberModalSheetState
import com.metrolist.shared.ui.mixing.TransitionDiscardGuard
import com.metrolist.shared.ui.mixing.TransitionEditor
import com.metrolist.shared.ui.mixing.TransitionEditorTarget
import com.metrolist.shared.ui.mixing.TransitionPreviewHost

/** The transition editor for the pair saved as [ids]; [resolved] is that pair in the current list, or null while it isn't there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransitionEditorSheet(
    ids: List<String>,
    resolved: TransitionEditorTarget?,
    onClose: () -> Unit,
) {
    val playerConnection = LocalPlayerConnection.current
    // rememberSaveable inputs reset a live draft but don't identify it during restoration.
    val guard = key(ids) { rememberSaveable(saver = TransitionDiscardGuard.Saver) { TransitionDiscardGuard() } }

    // A refresh can separate the pair while the sheet has unsaved edits.
    var retained by remember(ids) { mutableStateOf<TransitionEditorTarget?>(null) }
    LaunchedEffect(ids, resolved) {
        if (retained == null) {
            retained = resolved
        } else if (resolved == null) {
            guard.request(onClose)
        }
    }
    val target = retained ?: return
    // A swipe, Back or the scrim would hide the sheet before asking, so unsaved edits keep it open.
    val sheetState =
        rememberModalSheetState(SheetValue.Hidden) { value ->
            val keepOpen = value == SheetValue.Hidden && guard.hasUnsavedEdits
            if (keepOpen) guard.request(onClose)
            !keepOpen
        }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val previewHost =
        remember(playerConnection, lifecycle) {
            playerConnection?.let { connection ->
                TransitionPreviewHost(
                    source = connection::mixPreviewSource,
                    volume = connection.mixPreviewVolume,
                    pausePlayback = {
                        lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && connection.pauseForMixPreview()
                    },
                    playbackStarts = connection.mixPreviewPlaybackStarts,
                    analyzeFirst = connection::analyzeMixingFirst,
                    stopAnalyzingFirst = connection::stopAnalyzingMixingFirst,
                )
            }
        }
    LifecycleStartEffect(previewHost) {
        onStopOrDispose { previewHost?.suspendPreview() }
    }
    // Wider than a default sheet so tablets get the editor's side-by-side layout.
    AdaptiveModalBottomSheet(
        onDismissRequest = { guard.request(onClose) },
        sheetState = sheetState,
        sheetMaxWidth = 840.dp,
    ) {
        TransitionEditor(
            playlistId = target.playlistId,
            from = target.from,
            to = target.to,
            guard = guard,
            onClose = onClose,
            previewHost = previewHost,
        )
    }
}
