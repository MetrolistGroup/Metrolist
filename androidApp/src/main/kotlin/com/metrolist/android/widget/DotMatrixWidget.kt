/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import android.content.Context
import android.graphics.Bitmap
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.metrolist.android.R
import java.util.Locale
import kotlin.math.roundToInt
import android.R as AndroidR

private const val DOT_CARD_MAX_HEIGHT_DP = 176f
private const val DOT_CARD_PADDING_DP = 16f
private const val DOT_COMPACT_HORIZONTAL_PADDING_DP = 8f
private const val DOT_ARTWORK_GAP_DP = 16f
private const val DOT_CONTROLS_MIN_WIDTH_DP = 128f
private const val DOT_CONTROLS_HEIGHT_DP = 40f
private const val DOT_ARTWORK_DOTS = 28
private const val DOT_TWO_LINES_MIN_HEIGHT_DP = 140f
private const val DOT_TITLE_PITCH_DP = 2.3f
private const val DOT_ENABLED_ALPHA = 255
private const val DOT_DISABLED_ALPHA = 97

/** Monochrome dot-matrix player: halftone cover, dotted title and a single red accent. */
internal fun createDotMatrixRemoteViews(
    context: Context,
    width: Int,
    height: Int,
    state: WidgetState,
    controls: WidgetControls,
    source: Bitmap,
): RemoteViews =
    RemoteViews(context.packageName, R.layout.widget_dot_matrix).apply {
        val density = context.resources.displayMetrics.density
        val cardHeight = minOf(height.toFloat(), DOT_CARD_MAX_HEIGHT_DP)
        val horizontal = 0
        val vertical = ((height - cardHeight).coerceAtLeast(0f) / 2f * density).roundToInt()
        setViewPadding(AndroidR.id.background, horizontal, vertical, horizontal, vertical)

        val hPad = if (width < 160) DOT_COMPACT_HORIZONTAL_PADDING_DP else DOT_CARD_PADDING_DP
        val hPadPx = (hPad * density).roundToInt()
        val vPadPx = (DOT_CARD_PADDING_DP * density).roundToInt()
        setViewPadding(R.id.widget_dot_card, hPadPx, vPadPx, hPadPx, vPadPx)

        val artworkSide = (cardHeight - 2 * DOT_CARD_PADDING_DP).coerceAtLeast(1f)
        val showArtwork = width - 2 * hPad - artworkSide - DOT_ARTWORK_GAP_DP >= DOT_CONTROLS_MIN_WIDTH_DP
        setViewVisibility(R.id.widget_dot_artwork, if (showArtwork) View.VISIBLE else View.GONE)
        if (showArtwork) {
            val halftone = halftoneArtwork(source, (artworkSide * density).roundToInt(), DOT_ARTWORK_DOTS)
            setImageViewBitmap(R.id.widget_dot_artwork, halftone)
        }

        val textWidth = width - 2 * hPad - if (showArtwork) artworkSide + DOT_ARTWORK_GAP_DP else 0f
        // Scripts the dot font lacks, such as Arabic or Japanese, use the plain text view instead.
        val dotTitle = dotMatrixText(state.title)
        setViewVisibility(R.id.widget_dot_title, if (dotTitle != null) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.widget_dot_title_text, if (dotTitle == null) View.VISIBLE else View.GONE)
        setTextViewText(R.id.widget_dot_title_text, state.title)
        val availableForText = (cardHeight - 2 * DOT_CARD_PADDING_DP - DOT_CONTROLS_HEIGHT_DP).coerceAtLeast(0f)
        val fontScale = context.resources.configuration.fontScale.coerceAtLeast(1f)
        if (dotTitle != null) {
            val lines = if (cardHeight >= DOT_TWO_LINES_MIN_HEIGHT_DP) 2 else 1
            val color = context.getColor(R.color.widget_dot_text)
            val title = dotMatrixBitmap(dotTitle, (textWidth * density).roundToInt(), DOT_TITLE_PITCH_DP * density, lines, color)
            setImageViewBitmap(R.id.widget_dot_title, title)
            setContentDescription(R.id.widget_dot_title, state.title)
            val dotTitleHeightDp = lines * 7 * DOT_TITLE_PITCH_DP + if (lines == 2) 3 * DOT_TITLE_PITCH_DP else 0f
            val showArtist = availableForText >= (dotTitleHeightDp + 7f + 11f * fontScale + 4f)
            setViewVisibility(R.id.widget_dot_artist, if (showArtist) View.VISIBLE else View.GONE)
        } else {
            val showArtist = availableForText >= (17f * fontScale + 7f + 11f * fontScale + 4f)
            setViewVisibility(R.id.widget_dot_artist, if (showArtist) View.VISIBLE else View.GONE)
            val maxTitleDp = minOf(17f * fontScale, (availableForText - 4f).coerceAtLeast(12f))
            setTextViewTextSize(R.id.widget_dot_title_text, TypedValue.COMPLEX_UNIT_DIP, maxTitleDp)
        }
        setTextViewText(R.id.widget_dot_artist, state.artist.uppercase(Locale.getDefault()))

        fun bindAction(
            button: Int,
            icon: Int,
            label: Int,
            enabled: Boolean,
            action: String,
            requestCode: Int,
        ) {
            setContentDescription(button, context.getString(label))
            setBoolean(button, "setEnabled", enabled)
            setInt(icon, "setImageAlpha", if (enabled) DOT_ENABLED_ALPHA else DOT_DISABLED_ALPHA)
            setOnClickPendingIntent(button, widgetActionPendingIntent(context, action, requestCode))
        }

        val playing = controls.playbackRequested
        setImageViewResource(R.id.widget_dot_play_icon, if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)
        bindAction(
            R.id.widget_dot_previous,
            R.id.widget_dot_previous_icon,
            R.string.previous,
            controls.canPrevious,
            MusicWidgetReceiver.ACTION_PREVIOUS,
            60,
        )
        bindAction(
            R.id.widget_dot_play,
            R.id.widget_dot_play_icon,
            if (playing) R.string.pause else R.string.play,
            controls.canPlayPause,
            MusicWidgetReceiver.ACTION_PLAY_PAUSE,
            61,
        )
        bindAction(
            R.id.widget_dot_next,
            R.id.widget_dot_next_icon,
            R.string.next,
            controls.canNext,
            MusicWidgetReceiver.ACTION_NEXT,
            62,
        )
        setOnClickPendingIntent(AndroidR.id.background, openAppPendingIntent(context, 0))
    }
