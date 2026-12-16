/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

internal const val PLAYLIST_WIDGET_COMPACT_MAX_WIDTH_DP = 340

private const val PLAYLIST_WIDGET_COMPACT_MAX_PICKS = 4

// The compact layout has 6dp padding around a 48dp now-playing row, then 54dp per quick pick row.
internal fun playlistWidgetCompactPickRows(height: Int): Int = ((height - 60) / 54).coerceIn(1, PLAYLIST_WIDGET_COMPACT_MAX_PICKS)

internal fun playlistWidgetQuickPickCapacity(
    minWidth: Int,
    minHeight: Int,
    maxHeight: Int,
): Int =
    when {
        minWidth < PLAYLIST_WIDGET_COMPACT_MAX_WIDTH_DP -> playlistWidgetCompactPickRows(maxHeight)
        minHeight < 330 -> 4
        minWidth >= 360 -> 8
        else -> 4
    }

internal fun playlistWidgetDisplayCount(
    available: Int,
    capacity: Int,
): Int {
    val capped = minOf(available, capacity, 8)
    return when {
        capped >= 8 -> 8
        capped >= 4 -> 4
        else -> capped
    }
}

internal fun needsTopWidgetSong(
    precedingPicks: Int,
    capacity: Int,
): Boolean = precedingPicks < playlistWidgetDisplayCount(precedingPicks + 1, capacity)
