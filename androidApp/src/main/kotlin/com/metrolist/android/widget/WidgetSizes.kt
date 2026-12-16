/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import android.appwidget.AppWidgetManager
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import androidx.core.os.BundleCompat

private fun exactAppWidgetSizes(options: Bundle): List<SizeF>? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        BundleCompat.getParcelableArrayList(options, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)?.takeIf { it.isNotEmpty() }
    } else {
        null
    }

internal fun hasExactAppWidgetSizes(options: Bundle): Boolean = exactAppWidgetSizes(options) != null

/** The launcher's sizes for a widget in dp, or its landscape and portrait sizes when it reports no exact ones. */
internal fun appWidgetSizes(options: Bundle): List<Pair<Int, Int>> {
    exactAppWidgetSizes(options)?.let { sizes -> return sizes.map { it.width.toInt() to it.height.toInt() }.distinct() }
    val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
    val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
    val maxWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, minWidth)
    val maxHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, minHeight)
    return listOf(maxWidth to minHeight, minWidth to maxHeight)
}

/** Combines one RemoteViews per entry of [appWidgetSizes] so the launcher shows the one that fits. */
internal fun sizedRemoteViews(
    sizes: List<Pair<Int, Int>>,
    views: List<RemoteViews>,
    useSizeMap: Boolean,
): RemoteViews =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && useSizeMap) {
        RemoteViews(sizes.zip(views).associate { (size, view) -> SizeF(size.first.toFloat(), size.second.toFloat()) to view })
    } else {
        RemoteViews(views[0], views[1])
    }
