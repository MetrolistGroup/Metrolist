/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import com.metrolist.android.R
import android.graphics.Color as AndroidColor

private const val PIXEL_REQ_OPEN_APP = 100
private const val PIXEL_REQ_PREV = 101
private const val PIXEL_REQ_PLAY_PAUSE = 102
private const val PIXEL_REQ_NEXT = 103
private const val PIXEL_REQ_LIKE = 104

internal fun buildPixelWidgetRemoteViews(
    context: Context,
    variant: PixelWidgetVariant,
    state: WidgetState,
    controls: WidgetControls,
    albumArt: Bitmap?,
    fallbackArt: Bitmap,
    schemes: WidgetColorSchemes,
    widthDp: Int = 0,
    heightDp: Int = 0,
): RemoteViews {
    val currentScheme = schemes.current(context)
    val progressFraction =
        if (state.duration > 0L) {
            (state.currentPosition.toFloat() / state.duration.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
    val playing = controls.playbackRequested
    val playIconRes = if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
    val playBgRes = if (playing) R.drawable.widget_pixel_squircle_bg else R.drawable.widget_circle_bg
    val playLabel = context.getString(if (playing) R.string.pause else R.string.play)
    val combinedTitleArtist =
        if (state.artist.isNotBlank()) {
            context.getString(R.string.widget_pixel_title_artist, state.title, state.artist)
        } else {
            state.title
        }

    return when (variant) {
        PixelWidgetVariant.VINYL_1X1 -> {
            val views = RemoteViews(context.packageName, R.layout.widget_pixel_vinyl_1x1)
            val vinylBitmap =
                renderVinylRingBitmap(
                    albumArt = albumArt,
                    fallbackArt = fallbackArt,
                    progress = progressFraction,
                    bgColor = widgetSurfaceRole(currentScheme).toArgb(),
                    trackColor = currentScheme.surfaceContainerHighest.toArgb(),
                    progressColor = currentScheme.primary.toArgb(),
                    sizePx = 220,
                )
            views.setImageViewBitmap(R.id.pixel_vinyl_art, vinylBitmap)
            views.setImageViewResource(R.id.widget_play_pause, playIconRes)
            views.setWidgetTint(context, R.id.pixel_vinyl_center_ring, schemes) { it.primary }
            views.setWidgetTint(context, R.id.pixel_vinyl_center_bg, schemes, ::widgetSurfaceRole)
            views.setWidgetTint(context, R.id.widget_play_pause, schemes) { it.primary }
            views.bindPlayOnly(context, controls, playLabel)
            views.setOnClickPendingIntent(android.R.id.background, openAppPendingIntent(context, PIXEL_REQ_OPEN_APP))
            views
        }

        PixelWidgetVariant.STACK_1X2 -> {
            val views = RemoteViews(context.packageName, R.layout.widget_pixel_stack_1x2)
            views.setWidgetTint(context, R.id.widget_surface_background, schemes, ::widgetSurfaceRole)
            views.setImageViewBitmap(R.id.pixel_stack_artwork, getRoundedCornerBitmap(albumArt ?: fallbackArt))
            views.setImageViewResource(R.id.widget_play_background, playBgRes)
            views.setImageViewResource(R.id.widget_play_pause, playIconRes)
            views.setImageViewResource(
                R.id.widget_like_button,
                if (state.isLiked) R.drawable.ic_widget_heart_nav else R.drawable.ic_widget_heart_outline_nav,
            )
            views.setWidgetTint(context, R.id.widget_play_background, schemes) { it.primary }
            views.setWidgetTint(context, R.id.widget_play_pause, schemes) { it.onPrimary }
            views.setWidgetTint(context, R.id.widget_like_button, schemes) {
                if (state.isLiked) it.tertiary else it.onSurfaceVariant
            }
            views.setWidgetTint(context, R.id.widget_next, schemes) { it.onSurface }

            views.bindPlayOnly(context, controls, playLabel)
            views.bindButton(
                id = R.id.widget_like_container,
                iconId = R.id.widget_like_button,
                label = context.getString(if (state.isLiked) R.string.unlike else R.string.action_like),
                enabled = controls.canLike,
                pendingIntent = widgetActionPendingIntent(context, MusicWidgetReceiver.ACTION_LIKE, PIXEL_REQ_LIKE),
            )
            views.bindButton(
                id = R.id.widget_next_container,
                iconId = R.id.widget_next,
                label = context.getString(R.string.next),
                enabled = controls.canNext,
                pendingIntent = widgetActionPendingIntent(context, MusicWidgetReceiver.ACTION_NEXT, PIXEL_REQ_NEXT),
            )
            views.setOnClickPendingIntent(android.R.id.background, openAppPendingIntent(context, PIXEL_REQ_OPEN_APP))
            views
        }

        PixelWidgetVariant.FULL_BLEED_2X2 -> {
            val views = RemoteViews(context.packageName, R.layout.widget_pixel_fullbleed_2x2)
            val (cardWidth, cardHeight) = scaledCardDimensions(widthDp, heightDp, defaultWidthPx = 360, defaultHeightPx = 360)
            val cardBitmap =
                renderFullBleedCardBitmap(
                    albumArt = albumArt,
                    fallbackBgColor = currentScheme.surfaceContainerHigh.toArgb(),
                    widthPx = cardWidth,
                    heightPx = cardHeight,
                    cornerRadiusPx = minOf(cardWidth, cardHeight) * 0.15f,
                    topScrimAlpha = 36,
                    bottomScrimAlpha = 215,
                )
            views.setImageViewBitmap(R.id.pixel_fullbleed_artwork, cardBitmap)
            views.setTextViewText(R.id.widget_song_title, state.title)
            views.setTextViewText(R.id.widget_artist_name, state.artist)
            views.setImageViewResource(R.id.widget_play_pause, playIconRes)
            views.setImageViewResource(
                R.id.widget_like_button,
                if (state.isLiked) R.drawable.ic_widget_heart_nav else R.drawable.ic_widget_heart_outline_nav,
            )
            views.setWidgetTint(context, R.id.widget_play_background, schemes) { it.primary }
            views.setWidgetTint(context, R.id.widget_play_pause, schemes) { it.onPrimary }
            views.setInt(
                R.id.widget_like_button,
                "setColorFilter",
                if (state.isLiked) AndroidColor.parseColor("#FB7185") else AndroidColor.WHITE,
            )
            views.bindThreeControls(context, controls, playLabel)
            views.bindButton(
                id = R.id.widget_like_container,
                iconId = R.id.widget_like_button,
                label = context.getString(if (state.isLiked) R.string.unlike else R.string.action_like),
                enabled = controls.canLike,
                pendingIntent = widgetActionPendingIntent(context, MusicWidgetReceiver.ACTION_LIKE, PIXEL_REQ_LIKE),
            )
            views.setOnClickPendingIntent(android.R.id.background, openAppPendingIntent(context, PIXEL_REQ_OPEN_APP))
            views
        }

        PixelWidgetVariant.BLEND_2X1 -> {
            val views = RemoteViews(context.packageName, R.layout.widget_pixel_blend_2x1)
            val (cardWidth, cardHeight) = scaledCardDimensions(widthDp, heightDp, defaultWidthPx = 380, defaultHeightPx = 180)
            val blendedBitmap =
                renderBlendedWideBitmap(
                    albumArt = albumArt,
                    surfaceColor = widgetSurfaceRole(currentScheme).toArgb(),
                    widthPx = cardWidth,
                    heightPx = cardHeight,
                    cornerRadiusPx = minOf(cardWidth, cardHeight) * 0.26f,
                )
            views.setImageViewBitmap(R.id.pixel_blend_artwork, blendedBitmap)
            views.setTextViewText(R.id.widget_song_title, combinedTitleArtist)
            views.setWidgetTextColor(context, R.id.widget_song_title, schemes) { it.onSurface }
            views.setImageViewResource(R.id.widget_play_background, playBgRes)
            views.setImageViewResource(R.id.widget_play_pause, playIconRes)
            views.setWidgetTint(context, R.id.widget_prev_background, schemes) { it.secondaryContainer }
            views.setWidgetTint(context, R.id.widget_next_background, schemes) { it.secondaryContainer }
            views.setWidgetTint(context, R.id.widget_prev, schemes) { it.onSecondaryContainer }
            views.setWidgetTint(context, R.id.widget_next, schemes) { it.onSecondaryContainer }
            views.setWidgetTint(context, R.id.widget_play_background, schemes) { it.primary }
            views.setWidgetTint(context, R.id.widget_play_pause, schemes) { it.onPrimary }
            views.bindThreeControls(context, controls, playLabel)
            views.setOnClickPendingIntent(android.R.id.background, openAppPendingIntent(context, PIXEL_REQ_OPEN_APP))
            views
        }

        PixelWidgetVariant.DOCK_2X1 -> {
            val views = RemoteViews(context.packageName, R.layout.widget_pixel_dock_2x1)
            val (cardWidth, cardHeight) = scaledCardDimensions(widthDp, heightDp, defaultWidthPx = 380, defaultHeightPx = 180)
            val cardBitmap =
                renderFullBleedCardBitmap(
                    albumArt = albumArt,
                    fallbackBgColor = currentScheme.surfaceContainerHigh.toArgb(),
                    widthPx = cardWidth,
                    heightPx = cardHeight,
                    cornerRadiusPx = minOf(cardWidth, cardHeight) * 0.26f,
                    topScrimAlpha = 88,
                    bottomScrimAlpha = 180,
                )
            views.setImageViewBitmap(R.id.pixel_dock_artwork, cardBitmap)
            views.setTextViewText(R.id.widget_song_title, combinedTitleArtist)
            views.setImageViewResource(R.id.widget_play_pause, playIconRes)
            views.setWidgetTint(context, R.id.widget_play_background, schemes) { it.primary }
            views.setWidgetTint(context, R.id.widget_play_pause, schemes) { it.onPrimary }
            views.bindThreeControls(context, controls, playLabel)
            views.setOnClickPendingIntent(android.R.id.background, openAppPendingIntent(context, PIXEL_REQ_OPEN_APP))
            views
        }

        PixelWidgetVariant.SPLIT_2X1 -> {
            val views = RemoteViews(context.packageName, R.layout.widget_pixel_split_2x1)
            views.setWidgetTint(context, R.id.widget_surface_background, schemes, ::widgetSurfaceRole)
            val leftArt =
                renderFullBleedCardBitmap(
                    albumArt = albumArt,
                    fallbackBgColor = currentScheme.primaryContainer.toArgb(),
                    widthPx = 220,
                    heightPx = 160,
                    cornerRadiusPx = 32f,
                    topScrimAlpha = 24,
                    bottomScrimAlpha = 205,
                )
            views.setImageViewBitmap(R.id.pixel_split_artwork, leftArt)
            views.setTextViewText(R.id.widget_song_title, state.title)
            views.setTextViewText(R.id.widget_artist_name, state.artist)
            views.setWidgetTint(context, R.id.pixel_split_controls_bg, schemes) { it.secondaryContainer }
            views.setWidgetTint(context, R.id.widget_prev, schemes) { it.onSecondaryContainer }
            views.setWidgetTint(context, R.id.widget_next, schemes) { it.onSecondaryContainer }
            views.setImageViewResource(R.id.widget_play_background, playBgRes)
            views.setImageViewResource(R.id.widget_play_pause, playIconRes)
            views.setWidgetTint(context, R.id.widget_play_background, schemes) { it.primary }
            views.setWidgetTint(context, R.id.widget_play_pause, schemes) { it.onPrimary }
            views.setWidgetProgressTint(context, musicWidgetProgressIds, schemes)
            if (state.duration > 0L) {
                views.setViewVisibility(R.id.widget_progress_container, View.VISIBLE)
                views.setWidgetProgress(musicWidgetProgressIds, state.duration, state.currentPosition)
            } else {
                views.setViewVisibility(R.id.widget_progress_container, View.GONE)
            }
            views.bindThreeControls(context, controls, playLabel)
            views.setOnClickPendingIntent(android.R.id.background, openAppPendingIntent(context, PIXEL_REQ_OPEN_APP))
            views
        }

        PixelWidgetVariant.PILL_VINYL_2X1 -> {
            val views = RemoteViews(context.packageName, R.layout.widget_pixel_pill_vinyl_2x1)
            views.setWidgetTint(context, R.id.widget_surface_background, schemes, ::widgetSurfaceRole)
            val vinylBitmap =
                renderVinylRingBitmap(
                    albumArt = albumArt,
                    fallbackArt = fallbackArt,
                    progress = progressFraction,
                    bgColor = widgetSurfaceRole(currentScheme).toArgb(),
                    trackColor = currentScheme.surfaceContainerHighest.toArgb(),
                    progressColor = currentScheme.primary.toArgb(),
                    sizePx = 180,
                )
            views.setImageViewBitmap(R.id.pixel_vinyl_art, vinylBitmap)
            views.setTextViewText(R.id.widget_song_title, state.title)
            views.setWidgetTextColor(context, R.id.widget_song_title, schemes) { it.onSurface }
            views.setWidgetTint(context, R.id.widget_prev, schemes) { it.onSurface }
            views.setWidgetTint(context, R.id.widget_next, schemes) { it.onSurface }
            views.setImageViewResource(R.id.widget_play_background, playBgRes)
            views.setImageViewResource(R.id.widget_play_pause, playIconRes)
            views.setWidgetTint(context, R.id.widget_play_background, schemes) { it.primary }
            views.setWidgetTint(context, R.id.widget_play_pause, schemes) { it.onPrimary }
            views.bindThreeControls(context, controls, playLabel)
            views.setOnClickPendingIntent(android.R.id.background, openAppPendingIntent(context, PIXEL_REQ_OPEN_APP))
            views
        }

        PixelWidgetVariant.LARGE_CONTROLS_2X1 -> {
            val views = RemoteViews(context.packageName, R.layout.widget_pixel_large_controls_2x1)
            val (cardWidth, cardHeight) = scaledCardDimensions(widthDp, heightDp, defaultWidthPx = 380, defaultHeightPx = 180)
            val cardBitmap =
                renderFullBleedCardBitmap(
                    albumArt = albumArt,
                    fallbackBgColor = currentScheme.surfaceContainerHigh.toArgb(),
                    widthPx = cardWidth,
                    heightPx = cardHeight,
                    cornerRadiusPx = minOf(cardWidth, cardHeight) * 0.26f,
                    topScrimAlpha = 115,
                    bottomScrimAlpha = 165,
                )
            views.setImageViewBitmap(R.id.pixel_large_controls_artwork, cardBitmap)
            views.setTextViewText(R.id.widget_song_title, combinedTitleArtist)
            views.setImageViewResource(R.id.widget_play_background, playBgRes)
            views.setImageViewResource(R.id.widget_play_pause, playIconRes)
            views.setWidgetTint(context, R.id.widget_play_background, schemes) { it.primary }
            views.setWidgetTint(context, R.id.widget_play_pause, schemes) { it.onPrimary }
            views.bindThreeControls(context, controls, playLabel)
            views.setOnClickPendingIntent(android.R.id.background, openAppPendingIntent(context, PIXEL_REQ_OPEN_APP))
            views
        }
    }
}

private fun RemoteViews.bindPlayOnly(
    context: Context,
    controls: WidgetControls,
    playLabel: String,
) {
    bindButton(
        id = R.id.widget_play_pause_container,
        iconId = R.id.widget_play_pause,
        label = playLabel,
        enabled = controls.canPlayPause,
        pendingIntent = widgetActionPendingIntent(context, MusicWidgetReceiver.ACTION_PLAY_PAUSE, PIXEL_REQ_PLAY_PAUSE),
    )
}

private fun RemoteViews.bindThreeControls(
    context: Context,
    controls: WidgetControls,
    playLabel: String,
) {
    bindButton(
        id = R.id.widget_prev_container,
        iconId = R.id.widget_prev,
        label = context.getString(R.string.previous),
        enabled = controls.canPrevious,
        pendingIntent = widgetActionPendingIntent(context, MusicWidgetReceiver.ACTION_PREVIOUS, PIXEL_REQ_PREV),
    )
    bindPlayOnly(context, controls, playLabel)
    bindButton(
        id = R.id.widget_next_container,
        iconId = R.id.widget_next,
        label = context.getString(R.string.next),
        enabled = controls.canNext,
        pendingIntent = widgetActionPendingIntent(context, MusicWidgetReceiver.ACTION_NEXT, PIXEL_REQ_NEXT),
    )
}

private fun RemoteViews.bindButton(
    id: Int,
    iconId: Int,
    label: String,
    enabled: Boolean,
    pendingIntent: PendingIntent,
) {
    setContentDescription(id, label)
    setBoolean(id, "setEnabled", enabled)
    setOnClickPendingIntent(id, pendingIntent)
    setInt(iconId, "setImageAlpha", if (enabled) 255 else 97)
}

internal fun renderVinylRingBitmap(
    albumArt: Bitmap?,
    fallbackArt: Bitmap,
    progress: Float,
    bgColor: Int,
    trackColor: Int,
    progressColor: Int,
    sizePx: Int,
): Bitmap {
    val output = createBitmap(sizePx, sizePx)
    val canvas = Canvas(output)
    val cx = sizePx / 2f
    val cy = sizePx / 2f

    // Outer circular background
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
    canvas.drawCircle(cx, cy, cx, bgPaint)

    // Progress ring track & active arc
    val stroke = sizePx * 0.055f
    val ringInset = stroke / 2f + sizePx * 0.03f
    val ringRect = RectF(ringInset, ringInset, sizePx - ringInset, sizePx - ringInset)
    val trackPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            color = trackColor
        }
    canvas.drawOval(ringRect, trackPaint)

    if (progress > 0.005f) {
        val progPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                color = progressColor
            }
        canvas.drawArc(ringRect, -90f, 360f * progress.coerceIn(0f, 1f), false, progPaint)
    }

    // Inner circular album art
    val artRadius = cx - ringInset - stroke * 0.9f
    val artSource = albumArt ?: fallbackArt
    val artDiameter = (artRadius * 2f).toInt().coerceAtLeast(1)
    val shader = createCenterCropShader(artSource, artDiameter, artDiameter)
    val shaderMatrix = Matrix()
    shader.getLocalMatrix(shaderMatrix)
    shaderMatrix.postTranslate(cx - artRadius, cy - artRadius)
    shader.setLocalMatrix(shaderMatrix)
    val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader }
    canvas.drawCircle(cx, cy, artRadius, artPaint)

    return output
}

internal fun renderFullBleedCardBitmap(
    albumArt: Bitmap?,
    fallbackBgColor: Int,
    widthPx: Int,
    heightPx: Int,
    cornerRadiusPx: Float,
    topScrimAlpha: Int,
    bottomScrimAlpha: Int,
): Bitmap {
    val output = createBitmap(widthPx, heightPx)
    val canvas = Canvas(output)
    val rect = RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat())

    val bgPaint =
        if (albumArt != null) {
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                shader = createCenterCropShader(albumArt, widthPx, heightPx)
            }
        } else {
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fallbackBgColor }
        }
    canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, bgPaint)

    val scrimPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader =
                LinearGradient(
                    0f,
                    0f,
                    0f,
                    heightPx.toFloat(),
                    AndroidColor.argb(topScrimAlpha, 0, 0, 0),
                    AndroidColor.argb(bottomScrimAlpha, 0, 0, 0),
                    Shader.TileMode.CLAMP,
                )
        }
    canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, scrimPaint)
    return output
}

internal fun renderBlendedWideBitmap(
    albumArt: Bitmap?,
    surfaceColor: Int,
    widthPx: Int,
    heightPx: Int,
    cornerRadiusPx: Float,
): Bitmap {
    val output = createBitmap(widthPx, heightPx)
    val canvas = Canvas(output)
    val rect = RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat())

    val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceColor }
    canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, basePaint)

    if (albumArt != null) {
        val artWidth = (widthPx * 0.62f).toInt()
        val artLayer = createBitmap(widthPx, heightPx)
        val artCanvas = Canvas(artLayer)
        val artPaint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                shader = createCenterCropShader(albumArt, artWidth, heightPx)
            }
        artCanvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, artPaint)

        // Smooth horizontal gradient into surfaceColor
        val fadePaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader =
                    LinearGradient(
                        0f,
                        0f,
                        widthPx.toFloat(),
                        0f,
                        intArrayOf(
                            AndroidColor.argb(38, 0, 0, 0),
                            surfaceColor,
                            surfaceColor,
                        ),
                        floatArrayOf(0f, 0.58f, 1f),
                        Shader.TileMode.CLAMP,
                    )
            }
        artCanvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, fadePaint)
        canvas.drawBitmap(artLayer, 0f, 0f, null)
        artLayer.recycle()
    }
    return output
}

private fun scaledCardDimensions(
    widthDp: Int,
    heightDp: Int,
    defaultWidthPx: Int,
    defaultHeightPx: Int,
): Pair<Int, Int> {
    if (widthDp <= 0 || heightDp <= 0) return defaultWidthPx to defaultHeightPx
    val maxDim = 420f
    val scale = minOf(maxDim / maxOf(widthDp, heightDp), 2.5f)
    val w = (widthDp * scale).toInt().coerceIn(120, 420)
    val h = (heightDp * scale).toInt().coerceIn(80, 420)
    return w to h
}

private fun createCenterCropShader(
    bitmap: Bitmap,
    targetWidth: Int,
    targetHeight: Int,
): BitmapShader {
    val scale = maxOf(targetWidth.toFloat() / bitmap.width, targetHeight.toFloat() / bitmap.height)
    return BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        setLocalMatrix(
            Matrix().apply {
                setScale(scale, scale)
                postTranslate(
                    (targetWidth - bitmap.width * scale) / 2f,
                    (targetHeight - bitmap.height * scale) / 2f,
                )
            },
        )
    }
}
