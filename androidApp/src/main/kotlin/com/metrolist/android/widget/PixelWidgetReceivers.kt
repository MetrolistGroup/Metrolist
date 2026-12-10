/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

enum class PixelWidgetVariant(
    val receiverClass: Class<out AppWidgetProvider>,
    val supportsProgress: Boolean,
) {
    VINYL_1X1(PixelVinyl1x1WidgetReceiver::class.java, supportsProgress = true),
    STACK_1X2(PixelStack1x2WidgetReceiver::class.java, supportsProgress = false),
    FULL_BLEED_2X2(PixelFullBleed2x2WidgetReceiver::class.java, supportsProgress = false),
    BLEND_2X1(PixelBlend2x1WidgetReceiver::class.java, supportsProgress = false),
    DOCK_2X1(PixelDock2x1WidgetReceiver::class.java, supportsProgress = false),
    SPLIT_2X1(PixelSplit2x1WidgetReceiver::class.java, supportsProgress = true),
    PILL_VINYL_2X1(PixelPillVinyl2x1WidgetReceiver::class.java, supportsProgress = true),
    LARGE_CONTROLS_2X1(PixelLargeControls2x1WidgetReceiver::class.java, supportsProgress = false),
}

abstract class BasePixelWidgetReceiver(
    private val variant: PixelWidgetVariant,
) : AppWidgetProvider(),
    KoinComponent {
    private val widgetManager: MetrolistWidgetManager by inject()

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        requestWidgetRefresh(context, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        requestWidgetRefresh(context, intArrayOf(appWidgetId))
    }

    override fun onDeleted(
        context: Context,
        appWidgetIds: IntArray,
    ) {
        requestWidgetRefresh(context, intArrayOf())
    }

    private fun requestWidgetRefresh(
        context: Context,
        appWidgetIds: IntArray,
    ) = refreshPlayerWidgets(context, "pixel_${variant.name.lowercase()}", { widgetManager.refreshProgressDemand() }) {
        widgetManager.updateIdlePixelWidgets(variant, appWidgetIds)
    }
}

class PixelVinyl1x1WidgetReceiver : BasePixelWidgetReceiver(PixelWidgetVariant.VINYL_1X1)

class PixelStack1x2WidgetReceiver : BasePixelWidgetReceiver(PixelWidgetVariant.STACK_1X2)

class PixelFullBleed2x2WidgetReceiver : BasePixelWidgetReceiver(PixelWidgetVariant.FULL_BLEED_2X2)

class PixelBlend2x1WidgetReceiver : BasePixelWidgetReceiver(PixelWidgetVariant.BLEND_2X1)

class PixelDock2x1WidgetReceiver : BasePixelWidgetReceiver(PixelWidgetVariant.DOCK_2X1)

class PixelSplit2x1WidgetReceiver : BasePixelWidgetReceiver(PixelWidgetVariant.SPLIT_2X1)

class PixelPillVinyl2x1WidgetReceiver : BasePixelWidgetReceiver(PixelWidgetVariant.PILL_VINYL_2X1)

class PixelLargeControls2x1WidgetReceiver : BasePixelWidgetReceiver(PixelWidgetVariant.LARGE_CONTROLS_2X1)
