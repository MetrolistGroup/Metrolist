package com.metrolist.android.ui.menu

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.widget.Toast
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
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import com.metrolist.android.utils.copyToClipboard
import com.metrolist.android.utils.shareImage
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
import com.metrolist.shared.generated.resources.share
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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RecommendationShareDialog(
    item: YTItem,
    onDismiss: () -> Unit,
) {
    val database: MusicDatabase = koinInject()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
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
    var shareFailed by remember(item) { mutableStateOf(false) }
    var sharing by remember(item) { mutableStateOf(false) }

    LaunchedEffect(displayed, artists, mediaLabel, appName, rtl, renderAttempt) {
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
                                        .size(COVER_SIZE)
                                        .allowHardware(false)
                                        .build(),
                                ).image
                                ?.toImageBitmap()
                                ?.asAndroidBitmap()
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                }
            preview =
                withContext(Dispatchers.Default) {
                    renderRecommendationCard(cover, mediaLabel, displayed.title, artists, ratingHalves, appName, rtl).asImageBitmap()
                }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            renderFailed = true
        }
    }

    AlertDialog(
        onDismissRequest = { if (!sharing) onDismiss() },
        title = { Text(shareLabel) },
        text = {
            Column {
                preview?.let {
                    Image(it, stringResource(Res.string.preview), Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 370.dp))
                }
                if ((preview == null && !renderFailed) || sharing) ContainedLoadingIndicator()
                if (renderFailed) {
                    Text(stringResource(Res.string.recommendation_card_failed), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { renderAttempt++ }, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(Res.string.retry))
                    }
                }
                if (shareFailed) Text(stringResource(Res.string.recommendation_card_share_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(
                enabled = preview != null && !sharing,
                shapes = ButtonDefaults.shapes(),
                onClick = {
                    val image = preview ?: return@Button
                    if (sharing) return@Button
                    sharing = true
                    shareFailed = false
                    scope.launch {
                        try {
                            publicUrl?.let { url ->
                                try {
                                    context.copyToClipboard(
                                        appName,
                                        url,
                                        copiedMessage.takeIf { Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU },
                                    )
                                } catch (_: RuntimeException) {
                                    Toast.makeText(context, copyFailedMessage, Toast.LENGTH_SHORT).show()
                                }
                            }
                            if (shareImage(context, image, shareLabel)) onDismiss() else shareFailed = true
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            shareFailed = true
                        } finally {
                            sharing = false
                        }
                    }
                },
            ) { Text(stringResource(Res.string.share)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !sharing, shapes = ButtonDefaults.shapes()) {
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
                id.takeIf(publicVideoId::matches)?.let { ShareUrls.youtubeMusicSong(it) }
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

private const val STORY_WIDTH = 1080
private const val STORY_HEIGHT = 1920
private const val COVER_SIZE = 792

private fun renderRecommendationCard(
    cover: Bitmap?,
    mediaLabel: String,
    title: String,
    artist: String,
    ratingHalves: Int?,
    appName: String,
    rtl: Boolean,
): Bitmap {
    val image = Bitmap.createBitmap(STORY_WIDTH, STORY_HEIGHT, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(image)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val ink = Color.rgb(18, 20, 32)
    val accent = cover?.let { it.getPixel(it.width / 2, it.height / 2) } ?: Color.rgb(89, 93, 157)
    val center = STORY_WIDTH / 2f

    paint.shader =
        LinearGradient(
            0f,
            100f,
            STORY_WIDTH.toFloat(),
            STORY_HEIGHT.toFloat(),
            ColorUtils.blendARGB(ink, accent, .38f),
            ink,
            Shader.TileMode.CLAMP,
        )
    canvas.drawRect(0f, 0f, STORY_WIDTH.toFloat(), STORY_HEIGHT.toFloat(), paint)
    paint.shader = null

    val left = (STORY_WIDTH - COVER_SIZE) / 2f
    val coverBounds = RectF(left, 294f, left + COVER_SIZE, 294f + COVER_SIZE)
    val coverMask = Path().apply { addRoundRect(coverBounds, 44f, 44f, Path.Direction.CW) }
    canvas.save()
    canvas.clipPath(coverMask)
    if (cover != null) {
        val side = minOf(cover.width, cover.height)
        val x = (cover.width - side) / 2
        val y = (cover.height - side) / 2
        canvas.drawBitmap(cover, Rect(x, y, x + side, y + side), coverBounds, paint)
    } else {
        paint.color = ColorUtils.blendARGB(ink, accent, .55f)
        canvas.drawRect(coverBounds, paint)
        paint.color = ColorUtils.blendARGB(ink, accent, .26f)
        canvas.drawCircle(center, coverBounds.centerY(), 230f, paint)
        paint.color = ColorUtils.blendARGB(ink, accent, .70f)
        canvas.drawCircle(center, coverBounds.centerY(), 77f, paint)
        paint.color = ink
        canvas.drawCircle(center, coverBounds.centerY(), 13f, paint)
    }
    canvas.restore()

    val muted = Color.rgb(213, 216, 231)
    canvas.drawStoryText(mediaLabel, 194f, 34f, muted, true, 1, rtl)
    val titleHeight = canvas.drawStoryText(title, 1160f, 76f, Color.WHITE, true, 2, rtl)
    val artistTop = 1160f + titleHeight + 16f
    val artistHeight = if (artist.isBlank()) 0 else canvas.drawStoryText(artist, artistTop, 43f, muted, false, 2, rtl)

    if (ratingHalves != null) {
        val starY = artistTop + artistHeight + 70f
        val filled = Color.rgb(255, 205, 114)
        val empty = Color.rgb(111, 116, 140)
        for (index in 0 until 5) {
            val x = center + (index - 2) * 59f
            val star = storyStar(x, starY)
            val halves = ratingHalves - index * 2
            paint.color = if (halves >= 2) filled else empty
            canvas.drawPath(star, paint)
            if (halves == 1) {
                canvas.save()
                canvas.clipRect(0f, 0f, x, STORY_HEIGHT.toFloat())
                paint.color = filled
                canvas.drawPath(star, paint)
                canvas.restore()
            }
        }
    }
    canvas.drawStoryText(appName, 1640f, 34f, muted, true, 1, rtl)
    return image
}

private fun Canvas.drawStoryText(
    text: String,
    top: Float,
    size: Float,
    color: Int,
    bold: Boolean,
    maxLines: Int,
    rtl: Boolean,
): Int {
    val textWidth = 848
    val paint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
    val layout =
        StaticLayout.Builder
            .obtain(text, 0, text.length, paint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setTextDirection(if (rtl) TextDirectionHeuristics.FIRSTSTRONG_RTL else TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setMaxLines(maxLines)
            .setIncludePad(false)
            .build()
    save()
    translate((STORY_WIDTH - textWidth) / 2f, top)
    layout.draw(this)
    restore()
    return layout.height
}

private fun storyStar(
    x: Float,
    y: Float,
): Path =
    Path().apply {
        for (point in 0 until 10) {
            val angle = point * PI / 5 - PI / 2
            val radius = if (point % 2 == 0) 23f else 10f
            val tipX = x + (cos(angle) * radius).toFloat()
            val tipY = y + (sin(angle) * radius).toFloat()
            if (point == 0) moveTo(tipX, tipY) else lineTo(tipX, tipY)
        }
        close()
    }
