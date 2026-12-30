/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import android.content.Context
import android.view.View
import android.widget.RemoteViews
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.metrolist.android.R
import com.metrolist.shared.widget.WidgetControl
import com.metrolist.shared.widget.WidgetControlGroups

internal const val BUTTON_GAP_DP = 6
private const val WIDE_PLAY_UNIT_DP = 44
private const val DISABLED_ALPHA = 97

/** One layout per button size, because RemoteViews cannot resize views before API 31. */
internal enum class WidgetButtonSize(
    val layout: Int,
    private val minWidth: Int,
) {
    SMALL(R.layout.widget_button_small, 32),
    MEDIUM(R.layout.widget_button_medium, 40),
    LARGE(R.layout.widget_button_large, 48),
    MINI(R.layout.widget_button_mini, 36),
    FILL(R.layout.widget_button_fill, 36),
    ROUND(R.layout.widget_button_round, 38),
    TRANSPORT(R.layout.widget_button_round, 28),
    SCALED(R.layout.widget_button_scaled, 34),
    COLUMN(R.layout.widget_button_column, 28),
    ;

    /** How many buttons fit in [space] dp when every button stands alone. */
    fun slots(space: Int): Int = ((space + BUTTON_GAP_DP) / (minWidth + BUTTON_GAP_DP)).coerceAtLeast(1)

    /** Whether the play button can be twice as wide as the other [count] - 1 buttons. */
    fun fitsWidePlay(
        count: Int,
        space: Int,
    ): Boolean = (count + 1) * WIDE_PLAY_UNIT_DP + (count - 1) * BUTTON_GAP_DP <= space
}

internal class WidgetButtonColors(
    val container: (ColorScheme) -> Color,
    val content: (ColorScheme) -> Color,
    /** Uses the softer container while paused, for widgets without other text or artwork. */
    val quietPlay: Boolean = false,
    /** Draws no background behind a button that stands alone. */
    val plain: Boolean = false,
    /** Keeps every button a circle, without the scalloped shapes. */
    val round: Boolean = false,
    /** Colors only the heart of a liked song, without a highlighted background. */
    val likedContent: ((ColorScheme) -> Color)? = null,
) {
    companion object {
        val Secondary = WidgetButtonColors({ it.secondaryContainer }, { it.onSecondaryContainer })
        val Tertiary = WidgetButtonColors({ it.tertiaryContainer }, { it.onTertiaryContainer })
        val QuietTertiary = WidgetButtonColors({ it.tertiaryContainer }, { it.onTertiaryContainer }, quietPlay = true)
        val Plain = WidgetButtonColors({ it.secondaryContainer }, { it.onSurface }, quietPlay = true, plain = true)

        /** The colors of ExpressiveMiniPlayer. */
        val MiniPlayer = WidgetButtonColors({ it.onPrimary }, { it.primary }, round = true, likedContent = { it.error })
    }
}

/**
 * Replaces the children of [containerId] with [groups]. Buttons in one group share a background, and
 * [iconPadding] in px sizes the icons of [WidgetButtonSize.SCALED]. [groupInset] in px keeps its shared backgrounds as tall as
 * the buttons that stand alone.
 */
internal fun RemoteViews.bindWidgetButtons(
    context: Context,
    containerId: Int,
    groups: WidgetControlGroups,
    controls: WidgetControls,
    schemes: WidgetColorSchemes,
    size: WidgetButtonSize,
    colors: WidgetButtonColors,
    widePlay: Boolean = false,
    showPlayLabel: Boolean = false,
    iconPadding: Int = 0,
    groupInset: Int = 0,
) {
    removeAllViews(containerId)
    groups.forEachIndexed { groupIndex, group ->
        if (groupIndex > 0 && size != WidgetButtonSize.COLUMN) {
            addView(containerId, RemoteViews(context.packageName, R.layout.widget_button_gap))
        }
        group.forEachIndexed { index, control ->
            val wide = widePlay && control == WidgetControl.PLAY_PAUSE
            val button = RemoteViews(context.packageName, if (wide) R.layout.widget_button_fill_wide else size.layout)
            button.bindGroupBackground(context, index, group.size, size, schemes, colors)
            button.bindButton(context, control, grouped = group.size > 1, controls, schemes, size, colors)
            if (wide) {
                button.setViewVisibility(R.id.widget_button_label, if (showPlayLabel) View.VISIBLE else View.GONE)
                button.setTextViewText(R.id.widget_button_label, context.getString(control.label(controls)))
                button.setWidgetTextColor(context, R.id.widget_button_label, schemes) { it.onPrimary }
            }
            if (size == WidgetButtonSize.SCALED) {
                button.setViewPadding(R.id.widget_button_icon, iconPadding, iconPadding, iconPadding, iconPadding)
                button.setViewPadding(R.id.widget_button_group, 0, groupInset, 0, groupInset)
            }
            addView(containerId, button)
        }
    }
}

private fun RemoteViews.bindGroupBackground(
    context: Context,
    index: Int,
    count: Int,
    size: WidgetButtonSize,
    schemes: WidgetColorSchemes,
    colors: WidgetButtonColors,
) {
    if (count < 2) return
    val column = size == WidgetButtonSize.COLUMN
    setViewVisibility(R.id.widget_button_group, View.VISIBLE)
    setImageViewResource(
        R.id.widget_button_group,
        when (index) {
            0 -> if (column) R.drawable.widget_group_top else R.drawable.widget_group_start
            count - 1 -> if (column) R.drawable.widget_group_bottom else R.drawable.widget_group_end
            else -> R.drawable.widget_group_middle
        },
    )
    setWidgetTint(context, R.id.widget_button_group, schemes, colors.container)
}

private fun RemoteViews.bindButton(
    context: Context,
    control: WidgetControl,
    grouped: Boolean,
    controls: WidgetControls,
    schemes: WidgetColorSchemes,
    size: WidgetButtonSize,
    colors: WidgetButtonColors,
) {
    val isPlay = control == WidgetControl.PLAY_PAUSE
    val likedContent = colors.likedContent.takeIf { control == WidgetControl.LIKE && controls.isLiked }
    val active = control.isActive(controls) && likedContent == null
    val enabled = control.isEnabled(controls)
    val quiet = isPlay && colors.quietPlay && !active
    val container: (ColorScheme) -> Color =
        when {
            quiet -> { scheme -> scheme.primaryContainer }
            isPlay -> { scheme -> scheme.primary }
            active -> { scheme -> scheme.tertiary }
            else -> colors.container
        }
    val content: (ColorScheme) -> Color =
        when {
            likedContent != null -> likedContent
            quiet -> { scheme -> scheme.onPrimaryContainer }
            isPlay -> { scheme -> scheme.onPrimary }
            active -> { scheme -> scheme.onTertiary }
            grouped && colors.plain -> { scheme -> scheme.onSecondaryContainer }
            else -> colors.content
        }

    if (isPlay || active || (!grouped && !colors.plain)) {
        setViewVisibility(R.id.widget_button_shape, View.VISIBLE)
        when {
            size == WidgetButtonSize.FILL -> {
                setImageViewResource(
                    R.id.widget_button_shape,
                    if (active) R.drawable.widget_play_pill_selected_bg else R.drawable.widget_play_pill_bg,
                )
            }

            colors.round -> {
                setImageViewResource(R.id.widget_button_shape, R.drawable.widget_circle_bg)
            }

            isPlay || size == WidgetButtonSize.SCALED -> {
                setImageViewBitmap(R.id.widget_button_shape, cookie12MaskBitmap())
            }

            active -> {
                setImageViewBitmap(R.id.widget_button_shape, cookie9MaskBitmap())
            }

            else -> {
                setImageViewResource(R.id.widget_button_shape, R.drawable.widget_circle_bg)
            }
        }
        setWidgetTint(context, R.id.widget_button_shape, schemes, container)
    } else {
        setViewVisibility(R.id.widget_button_shape, View.GONE)
    }

    setImageViewResource(R.id.widget_button_icon, control.icon(controls))
    setWidgetTint(context, R.id.widget_button_icon, schemes, content)
    setInt(R.id.widget_button_icon, "setImageAlpha", if (enabled) 255 else DISABLED_ALPHA)
    setContentDescription(R.id.widget_button, context.getString(control.label(controls)))
    setBoolean(R.id.widget_button, "setEnabled", enabled)
    setOnClickPendingIntent(R.id.widget_button, widgetActionPendingIntent(context, control.action, control.ordinal + 1))
}

private fun WidgetControl.isActive(controls: WidgetControls): Boolean =
    when (this) {
        WidgetControl.PLAY_PAUSE -> controls.playbackRequested
        WidgetControl.LIKE -> controls.isLiked
        WidgetControl.SHUFFLE -> controls.isShuffled
        WidgetControl.REPEAT -> controls.repeat != WidgetRepeat.OFF
        WidgetControl.NEXT, WidgetControl.PREVIOUS -> false
    }

private fun WidgetControl.isEnabled(controls: WidgetControls): Boolean =
    when (this) {
        WidgetControl.PLAY_PAUSE -> controls.canPlayPause
        WidgetControl.NEXT -> controls.canNext
        WidgetControl.PREVIOUS -> controls.canPrevious
        WidgetControl.LIKE -> controls.canLike
        WidgetControl.SHUFFLE -> controls.canShuffle
        WidgetControl.REPEAT -> controls.canRepeat
    }

private fun WidgetControl.icon(controls: WidgetControls): Int =
    when (this) {
        WidgetControl.PLAY_PAUSE -> if (controls.playbackRequested) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
        WidgetControl.NEXT -> R.drawable.ic_widget_skip_next
        WidgetControl.PREVIOUS -> R.drawable.ic_widget_skip_previous
        WidgetControl.LIKE -> if (controls.isLiked) R.drawable.ic_widget_heart_nav else R.drawable.ic_widget_heart_outline_nav
        WidgetControl.SHUFFLE -> R.drawable.ic_widget_shuffle
        WidgetControl.REPEAT -> if (controls.repeat == WidgetRepeat.ONE) R.drawable.ic_widget_repeat_one else R.drawable.ic_widget_repeat
    }

private fun WidgetControl.label(controls: WidgetControls): Int =
    when (this) {
        WidgetControl.PLAY_PAUSE -> {
            if (controls.playbackRequested) R.string.pause else R.string.play
        }

        WidgetControl.NEXT -> {
            R.string.next
        }

        WidgetControl.PREVIOUS -> {
            R.string.previous
        }

        WidgetControl.LIKE -> {
            if (controls.isLiked) R.string.unlike else R.string.action_like
        }

        WidgetControl.SHUFFLE -> {
            if (controls.isShuffled) R.string.widget_shuffle_disable else R.string.widget_shuffle_enable
        }

        WidgetControl.REPEAT -> {
            when (controls.repeat) {
                WidgetRepeat.OFF -> R.string.repeat_mode_off
                WidgetRepeat.ONE -> R.string.repeat_mode_one
                WidgetRepeat.ALL -> R.string.repeat_mode_all
            }
        }
    }

private val WidgetControl.action: String
    get() =
        when (this) {
            WidgetControl.PLAY_PAUSE -> MusicWidgetReceiver.ACTION_PLAY_PAUSE
            WidgetControl.NEXT -> MusicWidgetReceiver.ACTION_NEXT
            WidgetControl.PREVIOUS -> MusicWidgetReceiver.ACTION_PREVIOUS
            WidgetControl.LIKE -> MusicWidgetReceiver.ACTION_LIKE
            WidgetControl.SHUFFLE -> MusicWidgetReceiver.ACTION_SHUFFLE
            WidgetControl.REPEAT -> MusicWidgetReceiver.ACTION_REPEAT
        }
