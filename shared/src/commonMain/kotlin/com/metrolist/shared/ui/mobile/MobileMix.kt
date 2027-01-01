package com.metrolist.shared.ui.mobile

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.fromPlaylist
import com.metrolist.shared.playback.queuePlaylist
import com.metrolist.shared.ui.mixing.TransitionDiscardGuard
import com.metrolist.shared.ui.mixing.TransitionEditor
import com.metrolist.shared.ui.mixing.TransitionEditorTarget
import com.metrolist.shared.ui.mixing.TransitionPreviewHost
import com.metrolist.shared.ui.playback.PlaybackController
import kotlinx.coroutines.Job
import kotlinx.coroutines.job

internal interface MobileMixHost {
    fun transitionPreview(editor: Job): TransitionPreviewHost
}

internal fun List<SongItem>.fromOrderedPlaylist(
    id: String?,
    title: String,
    origin: String?,
) = fromPlaylist(queuePlaylist(id, title)?.copy(mixingOrigin = origin))

@Composable
internal fun PlaybackController.mobileMixEditor(origin: String?): ((SongItem, SongItem) -> Unit)? {
    if (this !is MobileMixHost || origin == null) return null
    var target by remember(origin) { mutableStateOf<TransitionEditorTarget?>(null) }
    target?.let { pair ->
        val guard = remember(pair) { TransitionDiscardGuard() }
        val editor = rememberCoroutineScope().coroutineContext.job
        val host = remember(pair, this) { transitionPreview(editor) }
        val close = { target = null }
        Dialog(onDismissRequest = { guard.request(close) }) {
            Surface(Modifier.safeDrawingPadding().fillMaxWidth()) {
                TransitionEditor(pair.playlistId, pair.from, pair.to, close, previewHost = host, showClose = true, guard = guard)
            }
        }
    }
    return { from, to -> target = TransitionEditorTarget(origin, from, to) }
}
