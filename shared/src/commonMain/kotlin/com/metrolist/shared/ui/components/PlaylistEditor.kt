@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.choose_from_library
import com.metrolist.shared.generated.resources.delete
import com.metrolist.shared.generated.resources.delete_playlist_question
import com.metrolist.shared.generated.resources.description
import com.metrolist.shared.generated.resources.edit_playlist
import com.metrolist.shared.generated.resources.edit_playlist_cover
import com.metrolist.shared.generated.resources.logo
import com.metrolist.shared.generated.resources.playlist_cover_update_failed
import com.metrolist.shared.generated.resources.playlist_name
import com.metrolist.shared.generated.resources.playlist_update_failed
import com.metrolist.shared.generated.resources.remove_custom_image
import com.metrolist.shared.generated.resources.save
import com.metrolist.shared.generated.resources.youtube_request_failed
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.canEdit
import com.metrolist.shared.playlist.PlaylistPartiallyUpdatedException
import com.metrolist.shared.ui.tv.TvTextField
import com.metrolist.shared.ui.tv.tvFocusHighlight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

class PlaylistEditor(
    private val scope: CoroutineScope,
    private val update: suspend (PlaylistItem, String, String) -> Result<Unit>,
    private val loadDescription: suspend (PlaylistItem) -> String?,
    private val canEditRemote: () -> Boolean,
    private val delete: (suspend (String) -> Result<Unit>)? = null,
    private val pickCover: (suspend () -> ByteArray?)? = null,
    private val saveCover: (suspend (PlaylistItem, ByteArray?, Boolean) -> Result<Unit>)? = null,
) {
    var playlist by mutableStateOf<PlaylistItem?>(null)
        private set
    var deleting by mutableStateOf(false)
        private set
    val name = TextFieldState()
    val description = TextFieldState()
    var busy by mutableStateOf(false)
        private set
    var descriptionLoaded by mutableStateOf(false)
        private set
    var descriptionFailed by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var pickJob by mutableStateOf<Job?>(null)
    private var descriptionJob: Job? = null

    var coverBytes by mutableStateOf<ByteArray?>(null)
        private set
    var removeCover by mutableStateOf(false)
        private set
    var coverFailed by mutableStateOf(false)
        private set
    var choosingCoverMethod by mutableStateOf(false)
        private set
    val canEditCover: Boolean
        get() = pickCover != null && saveCover != null

    // A save must finish, but closing the editor abandons an open image picker.
    val canDismiss: Boolean
        get() = !busy || pickJob != null

    fun canEditMetadata(playlist: PlaylistItem): Boolean = playlist.canEdit && (playlist.isLocal || canEditRemote())

    fun chooseCover() {
        if (busy || deleting || !canEditCover) return
        busy = true
        coverFailed = false
        lateinit var job: Job
        job =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val bytes = pickCover?.invoke()
                    if (pickJob === job && bytes != null) {
                        require(bytes.isNotEmpty())
                        coverBytes = bytes
                        removeCover = false
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (pickJob === job) coverFailed = true
                } finally {
                    if (pickJob === job) {
                        pickJob = null
                        busy = false
                    }
                }
            }
        pickJob = job
        job.start()
    }

    fun removeCustomCover() {
        if (busy || deleting || !canEditCover) return
        coverBytes = null
        removeCover = true
        coverFailed = false
    }

    fun show(
        playlist: PlaylistItem,
        deleting: Boolean = false,
    ) {
        if (busy || (deleting && !canEditMetadata(playlist))) return
        this.playlist = playlist
        this.deleting = deleting
        name.setTextAndPlaceCursorAtEnd(playlist.title)
        description.setTextAndPlaceCursorAtEnd(playlist.description.orEmpty())
        failed = false
        coverFailed = false
        coverBytes = null
        removeCover = false
        choosingCoverMethod = false
        descriptionJob?.cancel()
        descriptionFailed = false
        descriptionLoaded = deleting || playlist.description != null || !canEditMetadata(playlist)
        if (!descriptionLoaded) {
            descriptionJob =
                scope.launch {
                    try {
                        val loaded = loadDescription(playlist)
                        this@PlaylistEditor.playlist = playlist.copy(description = loaded)
                        description.setTextAndPlaceCursorAtEnd(loaded.orEmpty())
                        descriptionLoaded = true
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        // The field stays locked, so nobody replaces a description they could not see.
                        descriptionFailed = true
                    }
                }
        }
    }

    fun dismiss() {
        if (!canDismiss) return
        pickJob?.cancel()
        pickJob = null
        busy = false
        close()
    }

    // The closing dialog still draws the staged cover, so it is released once the dialog is gone.
    internal fun onDialogHidden() {
        if (playlist == null) coverBytes = null
    }

    private fun close() {
        descriptionJob?.cancel()
        playlist = null
        choosingCoverMethod = false
    }

    fun dismissCoverMethod() {
        choosingCoverMethod = false
    }

    fun confirm(uploadToYouTube: Boolean? = null) {
        val selected = playlist ?: return
        if (busy) return
        val canEditMetadata = canEditMetadata(selected)
        val canUploadCover = !selected.isLocal && canEditMetadata
        if (deleting && !canEditMetadata) {
            failed = true
            return
        }
        val requestedName = if (canEditMetadata) name.text.toString().trim() else selected.title
        val requestedDescription = if (canEditMetadata) description.text.toString().trim() else selected.description.orEmpty()
        if (!deleting && canEditMetadata && requestedName.isEmpty()) return
        val deleteRequested = deleting
        val coverChanged = !deleteRequested && canEditCover && (coverBytes != null || removeCover)
        if (coverChanged && canUploadCover && uploadToYouTube == null) {
            choosingCoverMethod = true
            return
        }
        choosingCoverMethod = false
        if (coverChanged && uploadToYouTube == true && !canUploadCover) {
            coverFailed = true
            return
        }
        val metadataChanged =
            canEditMetadata &&
                (
                    requestedName != selected.title.trim() ||
                        requestedDescription != selected.description.orEmpty().trim()
                )
        busy = true
        failed = false
        coverFailed = false
        // The save compares the fields with the values it started from, so they must not change under it.
        descriptionJob?.cancel()
        scope.launch {
            try {
                val result =
                    when {
                        deleteRequested -> checkNotNull(delete).invoke(selected.id)
                        metadataChanged -> update(selected, requestedName, requestedDescription)
                        else -> Result.success(Unit)
                    }
                if (result.isFailure) {
                    (result.exceptionOrNull() as? PlaylistPartiallyUpdatedException)?.let { error ->
                        playlist = selected.copy(title = error.updatedName)
                    }
                    failed = true
                } else if (coverChanged) {
                    val updated =
                        if (metadataChanged) {
                            selected.copy(title = requestedName, description = requestedDescription)
                        } else {
                            selected
                        }
                    playlist = updated
                    val coverResult = checkNotNull(saveCover).invoke(updated, coverBytes, uploadToYouTube == true)
                    if (coverResult.isSuccess) {
                        close()
                    } else {
                        coverFailed = true
                    }
                } else {
                    close()
                }
            } finally {
                busy = false
            }
        }
    }
}

@Composable
fun PlaylistEditDialog(editor: PlaylistEditor) {
    PopupContent(editor.playlist) { playlist -> PlaylistEditDialogContent(editor, playlist) }
    PopupVisibility(visible = editor.choosingCoverMethod) {
        PlaylistCoverMethodDialog(
            onDismiss = editor::dismissCoverMethod,
            onSelect = { editor.confirm(it) },
        )
    }
}

@Composable
private fun PlaylistEditDialogContent(
    editor: PlaylistEditor,
    playlist: PlaylistItem,
) {
    val canEditMetadata = editor.canEditMetadata(playlist)
    DisposableEffect(editor) {
        onDispose(editor::onDialogHidden)
    }
    AlertDialog(
        onDismissRequest = editor::dismiss,
        title = {
            Text(
                stringResource(
                    when {
                        editor.deleting -> Res.string.delete_playlist_question
                        canEditMetadata -> Res.string.edit_playlist
                        else -> Res.string.edit_playlist_cover
                    },
                ),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (editor.deleting) {
                    Text(playlist.title)
                } else {
                    if (editor.canEditCover) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            AsyncImage(
                                model =
                                    editor.coverBytes ?: if (editor.removeCover) null else playlist.customThumbnail ?: playlist.thumbnail,
                                contentDescription = null,
                                fallback = painterResource(Res.drawable.logo),
                                error = painterResource(Res.drawable.logo),
                                contentScale = ContentScale.Crop,
                                filterQuality = FilterQuality.Medium,
                                modifier = Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)),
                            )
                            Column {
                                TextButton(
                                    onClick = editor::chooseCover,
                                    enabled = !editor.busy,
                                    modifier = Modifier.tvFocusHighlight(CircleShape),
                                    shapes = ButtonDefaults.shapes(),
                                ) {
                                    Text(stringResource(Res.string.choose_from_library))
                                }
                                if (editor.coverBytes != null || (!editor.removeCover && !playlist.customThumbnail.isNullOrBlank())) {
                                    TextButton(
                                        onClick = editor::removeCustomCover,
                                        enabled = !editor.busy,
                                        modifier = Modifier.tvFocusHighlight(CircleShape),
                                        shapes = ButtonDefaults.shapes(),
                                    ) {
                                        Text(stringResource(Res.string.remove_custom_image))
                                    }
                                }
                            }
                        }
                    }
                    if (canEditMetadata) {
                        TvTextField(
                            state = editor.name,
                            label = stringResource(Res.string.playlist_name),
                            enabled = !editor.busy,
                        )
                        TvTextField(
                            state = editor.description,
                            label = stringResource(Res.string.description),
                            enabled = !editor.busy && editor.descriptionLoaded,
                            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 6),
                        )
                    }
                }
                if (editor.descriptionFailed) {
                    Text(stringResource(Res.string.youtube_request_failed), color = MaterialTheme.colorScheme.error)
                }
                if (editor.coverFailed) {
                    Text(stringResource(Res.string.playlist_cover_update_failed), color = MaterialTheme.colorScheme.error)
                }
                if (editor.failed) {
                    Text(stringResource(Res.string.playlist_update_failed), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !editor.busy && (editor.deleting || !canEditMetadata || editor.name.text.isNotBlank()),
                onClick = { editor.confirm() },
                modifier = Modifier.tvFocusHighlight(CircleShape),
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(if (editor.deleting) Res.string.delete else Res.string.save)) }
        },
        dismissButton = {
            TextButton(
                enabled = editor.canDismiss,
                onClick = editor::dismiss,
                modifier = Modifier.tvFocusHighlight(CircleShape),
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(Res.string.cancel)) }
        },
    )
}
