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

private const val MINI_CARD_HEIGHT_DP = 82f
private const val MINI_CARD_RADIUS_DP = 22f
private const val MINI_ARTWORK_RADIUS_DP = 15f
private const val MINI_CONTENT_PADDING_DP = 8f
private const val MINI_ARTWORK_MAX_PX = 544

private const val MINI_ROW_MIN_WIDTH_DP = 120
private const val MINI_TITLE_MIN_WIDTH_DP = 210
private const val MINI_FULL_MIN_WIDTH_DP = 290

private const val MINI_ENABLED_ALPHA = 255
private const val MINI_DISABLED_ALPHA = 97

/** Resizable one-row mini player widget with stacked title and up to 5 large controls. */
internal fun createMiniPlayerRemoteViews(
    context: Context,
    width: Int,
    height: Int,
    state: WidgetState,
    controls: WidgetControls,
    source: Bitmap,
): RemoteViews =
    RemoteViews(context.packageName, R.layout.widget_mini_player).apply {
        val density = context.resources.displayMetrics.density
        val tile = width < MINI_ROW_MIN_WIDTH_DP
        val cardHeight = minOf(height.toFloat(), MINI_CARD_HEIGHT_DP, if (tile) width.toFloat() else MINI_CARD_HEIGHT_DP).coerceAtLeast(1f)
        val cardWidth = if (tile) cardHeight else width.toFloat()
        val horizontal = ((width - cardWidth).coerceAtLeast(0f) / 2f * density).roundToInt()
        val vertical = ((height - cardHeight).coerceAtLeast(0f) / 2f * density).roundToInt()
        setViewPadding(android.R.id.background, horizontal, vertical, horizontal, vertical)

        val contentPaddingPx = if (tile) 0 else (MINI_CONTENT_PADDING_DP * density).roundToInt()
        setViewPadding(R.id.widget_mini_content, contentPaddingPx, contentPaddingPx, contentPaddingPx, contentPaddingPx)

        val artDp = if (tile) cardHeight else (cardHeight - 2 * MINI_CONTENT_PADDING_DP).coerceAtLeast(1f)
        val artPx = (artDp * density).roundToInt().coerceIn(1, MINI_ARTWORK_MAX_PX)
        val radiusDp = if (tile) MINI_CARD_RADIUS_DP else MINI_ARTWORK_RADIUS_DP
        val radiusPx = (radiusDp / artDp * artPx).coerceAtLeast(0f)
        setImageViewBitmap(R.id.widget_mini_artwork, roundedMiniArtwork(source, artPx, radiusPx))

        setViewVisibility(R.id.widget_mini_right, if (tile) View.GONE else View.VISIBLE)

        val showTitle = width >= MINI_TITLE_MIN_WIDTH_DP
        val showFull = width >= MINI_FULL_MIN_WIDTH_DP
        setViewVisibility(R.id.widget_mini_title, if (showTitle) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.widget_mini_shuffle, if (showFull) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.widget_mini_previous, if (showTitle) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.widget_mini_like, if (showTitle) View.VISIBLE else View.GONE)

        val header =
            if (showFull && state.artist.isNotBlank()) {
                "${state.title} · ${state.artist}"
            } else {
                state.title
            }
        setTextViewText(R.id.widget_mini_title, header)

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
        setInt(
            R.id.widget_mini_shuffle_icon,
            "setColorFilter",
            context.getColor(if (controls.isShuffleEnabled) R.color.widget_mini_accent else R.color.widget_mini_text_muted),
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
        setInt(
            R.id.widget_mini_like_icon,
            "setColorFilter",
            context.getColor(if (state.isLiked) R.color.widget_mini_accent else R.color.widget_mini_text_muted),
        )
        bindAction(
            R.id.widget_mini_like,
            R.id.widget_mini_like_icon,
            if (state.isLiked) R.string.unlike else R.string.action_like,
            controls.canLike,
            MusicWidgetReceiver.ACTION_LIKE,
            54,
        )

        if (tile) {
            bindAction(
                android.R.id.background,
                null,
                if (playing) R.string.pause else R.string.play,
                controls.canPlayPause,
                MusicWidgetReceiver.ACTION_PLAY_PAUSE,
                51,
            )
        } else {
            setOnClickPendingIntent(android.R.id.background, openAppPendingIntent(context, 0))
        }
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
