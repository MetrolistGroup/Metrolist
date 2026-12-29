/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.createBitmap
import com.metrolist.android.R
import kotlin.math.roundToInt
import android.R as AndroidR

private const val MINI_CARD_HEIGHT_DP = 74f
private const val MINI_CARD_RADIUS_DP = 20f
private const val MINI_CONTENT_PADDING_DP = 6f
private const val MINI_COMPACT_CONTENT_PADDING_DP = 4f
private const val MINI_HORIZONTAL_PADDING_DP = 8f
private const val MINI_COMPACT_HEIGHT_DP = 64
private const val MINI_ARTWORK_MAX_PX = 544

private const val MINI_ROW_MIN_WIDTH_DP = 156
private const val MINI_TITLE_MIN_WIDTH_DP = 210
private const val MINI_FULL_MIN_WIDTH_DP = 290

private const val MINI_ENABLED_ALPHA = 255
private const val MINI_DISABLED_ALPHA = 97

/** Resizable one-row mini player matching Metrolist's skinny 74dp Material You pill with up to 5 controls. */
internal fun createMiniPlayerRemoteViews(
    context: Context,
    width: Int,
    height: Int,
    state: WidgetState,
    controls: WidgetControls,
    source: Bitmap,
    schemes: WidgetColorSchemes,
): RemoteViews =
    RemoteViews(context.packageName, R.layout.widget_mini_player).apply {
        val density = context.resources.displayMetrics.density
        val tile = width < MINI_ROW_MIN_WIDTH_DP
        val cardHeight = minOf(height.toFloat(), MINI_CARD_HEIGHT_DP, if (tile) width.toFloat() else MINI_CARD_HEIGHT_DP).coerceAtLeast(1f)
        val cardWidth = if (tile) cardHeight else width.toFloat()
        val horizontal = ((width - cardWidth).coerceAtLeast(0f) / 2f * density).roundToInt()
        val vertical = ((height - cardHeight).coerceAtLeast(0f) / 2f * density).roundToInt()
        setViewPadding(AndroidR.id.background, horizontal, vertical, horizontal, vertical)

        setViewVisibility(R.id.widget_mini_tile_artwork, if (tile) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.widget_mini_pill_container, if (tile) View.GONE else View.VISIBLE)

        fun bindAction(
            button: Int,
            icon: Int?,
            label: Int,
            enabled: Boolean,
            action: String,
            requestCode: Int,
        ) {
            setContentDescription(button, context.getString(label))
            setBoolean(button, "setEnabled", enabled)
            icon?.let { setInt(it, "setImageAlpha", if (enabled) MINI_ENABLED_ALPHA else MINI_DISABLED_ALPHA) }
            setOnClickPendingIntent(button, widgetActionPendingIntent(context, action, requestCode))
        }

        val playing = controls.playbackRequested
        if (tile) {
            val artPx = (cardHeight * density).roundToInt().coerceIn(1, MINI_ARTWORK_MAX_PX)
            val radiusPx = (MINI_CARD_RADIUS_DP / cardHeight * artPx).coerceAtLeast(0f)
            setImageViewBitmap(R.id.widget_mini_tile_artwork, roundedMiniArtwork(source, artPx, radiusPx))
            bindAction(
                AndroidR.id.background,
                null,
                if (playing) R.string.pause else R.string.play,
                controls.canPlayPause,
                MusicWidgetReceiver.ACTION_PLAY_PAUSE,
                51,
            )
            return@apply
        }

        val fontScale = context.resources.configuration.fontScale.coerceAtLeast(1f)
        val titleMinHeight = 12f + 38f + 2f + 16f * fontScale
        val compactHeight = cardHeight < titleMinHeight
        val vPadPx = ((if (compactHeight) MINI_COMPACT_CONTENT_PADDING_DP else MINI_CONTENT_PADDING_DP) * density).roundToInt()
        val hPadPx = (MINI_HORIZONTAL_PADDING_DP * density).roundToInt()
        setViewPadding(R.id.widget_mini_content, hPadPx, vPadPx, hPadPx, vPadPx)

        setImageViewBitmap(R.id.widget_mini_artwork, getCookie9Bitmap(source))
        setImageViewBitmap(R.id.widget_mini_play_background, cookie12MaskBitmap())

        val showMedium = width >= MINI_TITLE_MIN_WIDTH_DP
        val showFull = width >= MINI_FULL_MIN_WIDTH_DP
        val showTitle = showMedium && !compactHeight
        setViewVisibility(R.id.widget_mini_title, if (showTitle) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.widget_mini_shuffle, if (showFull) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.widget_mini_previous, if (showMedium) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.widget_mini_like, if (showMedium) View.VISIBLE else View.GONE)

        val header =
            if (showFull && state.artist.isNotBlank()) {
                context.getString(R.string.widget_mini_title_artist, state.title, state.artist)
            } else {
                state.title
            }
        setTextViewText(R.id.widget_mini_title, header)

        setImageViewResource(R.id.widget_mini_play_icon, if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)
        bindAction(
            R.id.widget_mini_play,
            R.id.widget_mini_play_icon,
            if (playing) R.string.pause else R.string.play,
            controls.canPlayPause,
            MusicWidgetReceiver.ACTION_PLAY_PAUSE,
            51,
        )
        bindAction(
            R.id.widget_mini_previous,
            R.id.widget_mini_previous_icon,
            R.string.previous,
            controls.canPrevious,
            MusicWidgetReceiver.ACTION_PREVIOUS,
            50,
        )
        bindAction(
            R.id.widget_mini_next,
            R.id.widget_mini_next_icon,
            R.string.next,
            controls.canNext,
            MusicWidgetReceiver.ACTION_NEXT,
            52,
        )
        bindAction(
            R.id.widget_mini_shuffle,
            R.id.widget_mini_shuffle_icon,
            R.string.shuffle,
            controls.canShuffle,
            MusicWidgetReceiver.ACTION_SHUFFLE,
            53,
        )
        setImageViewResource(
            R.id.widget_mini_like_icon,
            if (state.isLiked) R.drawable.ic_widget_heart_nav else R.drawable.ic_widget_heart_outline_nav,
        )
        bindAction(
            R.id.widget_mini_like,
            R.id.widget_mini_like_icon,
            if (state.isLiked) R.string.unlike else R.string.action_like,
            controls.canLike,
            MusicWidgetReceiver.ACTION_LIKE,
            54,
        )

        setWidgetTint(context, R.id.widget_mini_surface_background, schemes, ::widgetSurfaceRole)
        setWidgetTextColor(context, R.id.widget_mini_title, schemes) { it.onSurface }
        setWidgetTint(context, R.id.widget_mini_shuffle_icon, schemes) {
            if (controls.isShuffleEnabled) it.primary else it.onSurfaceVariant
        }
        setWidgetTint(context, R.id.widget_mini_previous_icon, schemes) { it.onSurface }
        setWidgetTint(context, R.id.widget_mini_next_icon, schemes) { it.onSurface }
        setWidgetTint(context, R.id.widget_mini_play_background, schemes) { it.primary }
        setWidgetTint(context, R.id.widget_mini_play_icon, schemes) { it.onPrimary }
        setWidgetTint(context, R.id.widget_mini_like_icon, schemes) {
            if (state.isLiked) it.tertiary else it.onSurface
        }

        setBoolean(AndroidR.id.background, "setEnabled", true)
        setContentDescription(AndroidR.id.background, context.getString(R.string.app_name))
        setOnClickPendingIntent(AndroidR.id.background, openAppPendingIntent(context, 0))
    }

private fun roundedMiniArtwork(
    source: Bitmap,
    size: Int,
    radius: Float,
): Bitmap =
    createBitmap(size, size).also { output ->
        val scale = maxOf(size.toFloat() / source.width, size.toFloat() / source.height)
        val matrix =
            Matrix().apply {
                setScale(scale, scale)
                postTranslate((size - source.width * scale) / 2f, (size - source.height * scale) / 2f)
            }
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
            }
        Canvas(output).drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), radius, radius, paint)
    }
