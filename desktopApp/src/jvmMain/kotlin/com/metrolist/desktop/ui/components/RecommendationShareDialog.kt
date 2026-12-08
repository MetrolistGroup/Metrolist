@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.desktop.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.utils.saveImage
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.observeMediaRating
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.album
import com.metrolist.shared.generated.resources.app_name
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.clipboard_copy_failed
import com.metrolist.shared.generated.resources.link_copied_to_clipboard
import com.metrolist.shared.generated.resources.preview
import com.metrolist.shared.generated.resources.recommendation_card_failed
import com.metrolist.shared.generated.resources.recommendation_card_share_failed
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.save
import com.metrolist.shared.generated.resources.share_recommendation
import com.metrolist.shared.generated.resources.song
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.displayThumbnailUrl
import com.metrolist.shared.model.isUploadedType
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.ContainedLoadingIndicator
import com.metrolist.shared.ui.utils.toImageBitmap
import com.metrolist.shared.utils.ShareUrls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

@Composable
fun RecommendationShareDialog(
    item: YTItem,
    onDismiss: () -> Unit,
) {
    val database: MusicDatabase = koinInject()
    val context = LocalPlatformContext.current
    val scope = rememberCoroutineScope()
    val direction = LocalLayoutDirection.current
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val displayed = if (item is SongItem) SongMetadataState.displayed(item) else item
    val artists =
        when (displayed) {
            is AlbumItem -> displayed.artists
            is SongItem -> displayed.artists
            else -> error("Only albums and songs can be shared as recommendations")
        }.joinToString { it.name }
    val mediaLabel = stringResource(if (item is AlbumItem) Res.string.album else Res.string.song)
    val appName = stringResource(Res.string.app_name)
    val shareLabel = stringResource(Res.string.share_recommendation)
    val copiedMessage = stringResource(Res.string.link_copied_to_clipboard)
    val copyFailedMessage = stringResource(Res.string.clipboard_copy_failed)
    val publicUrl = remember(item) { item.recommendationUrl() }
    var renderAttempt by remember(item) { mutableIntStateOf(0) }
    var preview by remember(item) { mutableStateOf<ImageBitmap?>(null) }
    var renderFailed by remember(item) { mutableStateOf(false) }
    var saveFailed by remember(item) { mutableStateOf(false) }
    var saving by remember(item) { mutableStateOf(false) }

    LaunchedEffect(displayed, artists, mediaLabel, appName, direction, renderAttempt) {
        preview = null
        renderFailed = false
        try {
            val ratingHalves = database.observeMediaRating(item).first()
            val cover =
                displayed.displayThumbnailUrl?.let { url ->
                    try {
                        withTimeoutOrNull(10_000) {
                            SingletonImageLoader
                                .get(context)
                                .execute(
                                    ImageRequest
                                        .Builder(context)
                                        .data(url)
                                        .size(RECOMMENDATION_COVER_SIZE)
                                        .build(),
                                ).image
                                ?.toImageBitmap()
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                }
            preview =
                withContext(Dispatchers.Default) {
                    renderRecommendationCard(cover, mediaLabel, displayed.title, artists, ratingHalves, appName, measurer, direction)
                }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            renderFailed = true
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = !saving, dismissOnClickOutside = !saving),
        title = { Text(shareLabel) },
        text = {
            Column {
                preview?.let {
                    Image(it, stringResource(Res.string.preview), Modifier.fillMaxWidth().heightIn(max = 480.dp))
                }
                if ((preview == null && !renderFailed) || saving) ContainedLoadingIndicator()
                if (renderFailed) {
                    Text(stringResource(Res.string.recommendation_card_failed), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { renderAttempt++ }, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(Res.string.retry))
                    }
                }
                if (saveFailed) Text(stringResource(Res.string.recommendation_card_share_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(
                enabled = preview != null && !saving,
                shapes = ButtonDefaults.shapes(),
                onClick = {
                    val image = preview ?: return@Button
                    if (saving) return@Button
                    saving = true
                    saveFailed = false
                    scope.launch {
                        try {
                            if (saveImage(image, shareLabel, "metrolist-recommendation.png")) {
                                publicUrl?.let { url ->
                                    val copied =
                                        withContext(Dispatchers.IO) {
                                            try {
                                                val selection = StringSelection(url)
                                                Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, selection)
                                                true
                                            } catch (_: Exception) {
                                                false
                                            }
                                        }
                                    AppState.scope.launch {
                                        AppState.snackbarHostState.showSnackbar(if (copied) copiedMessage else copyFailedMessage)
                                    }
                                }
                                onDismiss()
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            saveFailed = true
                        } finally {
                            saving = false
                        }
                    }
                },
            ) { Text(stringResource(Res.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

private val publicVideoId = Regex("[A-Za-z0-9_-]{11}")
private val publicAlbumId = Regex("MPREb_[A-Za-z0-9_-]+")
private val publicAlbumPlaylistId = Regex("OLAK5uy_[A-Za-z0-9_-]+")

private fun YTItem.recommendationUrl(): String? =
    when (this) {
        is SongItem -> {
            if (isLocal || id.startsWith("local_") || isUploaded || uploadEntityId != null || isUploadedType(musicVideoType)) {
                null
            } else {
                id.takeIf(publicVideoId::matches)?.let(ShareUrls::youtubeMusicSong)
            }
        }

        is AlbumItem -> {
            id.takeIf(publicAlbumId::matches)?.let(ShareUrls::album)
                ?: playlistId?.removePrefix("VL")?.takeIf(publicAlbumPlaylistId::matches)?.let(ShareUrls::playlist)
        }

        else -> {
            null
        }
    }
