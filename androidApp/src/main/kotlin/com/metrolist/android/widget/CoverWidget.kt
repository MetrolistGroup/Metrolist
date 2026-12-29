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
import android.widget.RemoteViews
import androidx.core.graphics.createBitmap
import com.metrolist.android.R
import kotlin.math.roundToInt

private const val COVER_CARD_RADIUS_DP = 24f
private const val COVER_ARTWORK_MAX_PX = 544

/** The song cover as one big play/pause button, showing only the cover at all times. */
internal fun createCoverRemoteViews(
    context: Context,
    width: Int,
    height: Int,
    source: Bitmap,
    controls: WidgetControls,
): RemoteViews =
    RemoteViews(context.packageName, R.layout.widget_cover).apply {
        val density = context.resources.displayMetrics.density
        val side = minOf(width, height).coerceAtLeast(1).toFloat()
        val horizontal = ((width - side).coerceAtLeast(0f) / 2f * density).roundToInt()
        val vertical = ((height - side).coerceAtLeast(0f) / 2f * density).roundToInt()
        setViewPadding(android.R.id.background, horizontal, vertical, horizontal, vertical)

        val sidePx = (side * density).roundToInt().coerceIn(1, COVER_ARTWORK_MAX_PX)
        val radius = COVER_CARD_RADIUS_DP / side * sidePx
        setImageViewBitmap(R.id.widget_cover_artwork, roundedCoverBitmap(source, sidePx, radius))

        val label = if (controls.playbackRequested) R.string.pause else R.string.play
        setContentDescription(android.R.id.background, context.getString(label))
        setBoolean(android.R.id.background, "setEnabled", controls.canPlayPause)
        setOnClickPendingIntent(
            android.R.id.background,
            widgetActionPendingIntent(context, MusicWidgetReceiver.ACTION_PLAY_PAUSE, 40),
        )
    }

private fun roundedCoverBitmap(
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
