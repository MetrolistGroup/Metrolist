@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.metrolist.shared.generated.resources.rename_playlist
import com.metrolist.shared.generated.resources.save
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.canEdit
import com.metrolist.shared.playlist.PlaylistPartiallyUpdatedException
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.PlaylistCoverMethodDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

internal class MobilePlaylistEditor(
    private val scope: CoroutineScope,
    private val update: suspend (PlaylistItem, String, String) -> Result<Unit>,
    private val delete: suspend (String) -> Result<Unit>,
    private val canEditRemote: () -> Boolean = { false },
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
    var failed by mutableStateOf(false)
        private set

    var coverBytes by mutableStateOf<ByteArray?>(null)
        private set
    var removeCover by mutableStateOf(false)
        private set
    var coverFailed by mutableStateOf(false)
        private set
    var choosingCoverMethod by mutableStateOf(false)
        private set
    val canEditMetadata: Boolean
        get() = playlist?.let { it.canEdit && (it.isLocal || canEditRemote()) } == true
    val canEditCover: Boolean
        get() = playlist != null && pickCover != null && saveCover != null
    private val canUploadCover: Boolean
        get() = playlist?.isLocal == false && canEditMetadata

    fun chooseCover() {
        if (busy || deleting || !canEditCover) return
        busy = true
        coverFailed = false
        scope.launch {
            try {
                pickCover?.invoke()?.let {
                    require(it.isNotEmpty())
                    coverBytes = it
                    removeCover = false
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                coverFailed = true
            } finally {
                busy = false
            }
        }
    }

    fun removeCustomCover() {
        if (busy || deleting || !canEditCover) return
        coverBytes = null
        removeCover = true
        coverFailed = false
    }

    fun show(
        playlist: PlaylistItem,
        deleting: Boolean,
    ) {
        if (busy || (deleting && (!playlist.canEdit || (!playlist.isLocal && !canEditRemote())))) return
        this.playlist = playlist
        this.deleting = deleting
        name.setTextAndPlaceCursorAtEnd(playlist.title)
        description.setTextAndPlaceCursorAtEnd(playlist.description.orEmpty())
        failed = false
        coverFailed = false
        coverBytes = null
        removeCover = false
        choosingCoverMethod = false
    }

    fun dismiss() {
        if (!busy) {
            playlist = null
            coverBytes = null
            removeCover = false
            choosingCoverMethod = false
        }
    }

    fun dismissCoverMethod() {
        choosingCoverMethod = false
    }

    fun confirm(uploadToYouTube: Boolean? = null) {
        val selected = playlist ?: return
        if (busy) return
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
                        (!selected.isLocal && requestedDescription != selected.description.orEmpty().trim())
                )
        busy = true
        failed = false
        coverFailed = false
        scope.launch {
            try {
                val result =
                    when {
                        deleteRequested -> delete(selected.id)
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
                            selected.copy(
                                title = requestedName,
                                description = if (selected.isLocal) selected.description else requestedDescription,
                            )
                        } else {
                            selected
                        }
                    playlist = updated
                    val coverResult = checkNotNull(saveCover).invoke(updated, coverBytes, uploadToYouTube == true)
                    if (coverResult.isSuccess) {
                        playlist = null
                        coverBytes = null
                        removeCover = false
                    } else {
                        coverFailed = true
                    }
                } else {
                    playlist = null
                }
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun MobilePlaylistEditDialog(editor: MobilePlaylistEditor) {
    val playlist = editor.playlist ?: return
    AlertDialog(
        onDismissRequest = editor::dismiss,
        title = {
            Text(
                stringResource(
                    when {
                        editor.deleting -> Res.string.delete_playlist_question
                        !editor.canEditMetadata -> Res.string.edit_playlist_cover
                        editor.canEditCover || !playlist.isLocal -> Res.string.edit_playlist
                        else -> Res.string.rename_playlist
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
                                TextButton(onClick = editor::chooseCover, enabled = !editor.busy, shapes = ButtonDefaults.shapes()) {
                                    Text(stringResource(Res.string.choose_from_library))
                                }
                                if (editor.coverBytes != null || (!editor.removeCover && !playlist.customThumbnail.isNullOrBlank())) {
                                    TextButton(
                                        onClick = editor::removeCustomCover,
                                        enabled = !editor.busy,
                                        shapes = ButtonDefaults.shapes(),
                                    ) {
                                        Text(stringResource(Res.string.remove_custom_image))
                                    }
                                }
                            }
                        }
                    }
                    if (editor.canEditMetadata) {
                        OutlinedTextField(
                            state = editor.name,
                            label = { Text(stringResource(Res.string.playlist_name)) },
                            lineLimits = TextFieldLineLimits.SingleLine,
                            enabled = !editor.busy,
                        )
                        if (!playlist.isLocal) {
                            OutlinedTextField(
                                state = editor.description,
                                label = { Text(stringResource(Res.string.description)) },
                                enabled = !editor.busy,
                            )
                        }
                    }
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
                enabled = !editor.busy && (editor.deleting || !editor.canEditMetadata || editor.name.text.isNotBlank()),
                onClick = { editor.confirm() },
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(if (editor.deleting) Res.string.delete else Res.string.save)) }
        },
        dismissButton = {
            TextButton(
                enabled = !editor.busy,
                onClick = editor::dismiss,
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(Res.string.cancel)) }
        },
    )
    if (editor.choosingCoverMethod) {
        PlaylistCoverMethodDialog(
            onDismiss = editor::dismissCoverMethod,
            onSelect = { editor.confirm(it) },
        )
    }
}
