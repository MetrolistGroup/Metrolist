/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.widget_size_cells
import com.metrolist.shared.generated.resources.widget_size_placed
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.settings.WidgetPreviewSize
import com.metrolist.shared.ui.settings.WidgetPreviews
import com.metrolist.shared.widget.WidgetKind
import org.koin.compose.koinInject
import kotlin.math.roundToInt

private const val PLACED_SIZE_ID = "placed"

/** Widget previews drawn from the same RemoteViews as the home screen, or null where widgets do not exist. */
@Composable
internal fun rememberWidgetPreviews(): WidgetPreviews? {
    // Widgets use the system's theme and density, not the ones set inside the app.
    val context = LocalContext.current.applicationContext
    return remember(context) {
        val manager = AppWidgetManager.getInstance(context) ?: return@remember null
        if (manager.installedProviders.none { it.provider.packageName == context.packageName }) return@remember null
        WidgetPreviews(
            sizes = { kind -> placedSizes(context, manager, kind) + kind.gridSizes() },
            content = { kind, size, modifier -> WidgetPreview(context, kind, size, modifier) },
        )
    }
}

private val WidgetKind.receiver: Class<out AppWidgetProvider>
    get() =
        when (this) {
            WidgetKind.MUSIC -> MusicWidgetReceiver::class.java
            WidgetKind.EXPRESSIVE -> ExpressiveWidgetReceiver::class.java
            WidgetKind.TURNTABLE -> TurntableWidgetReceiver::class.java
            WidgetKind.PLAYLISTS -> PlaylistWidgetReceiver::class.java
        }

private fun WidgetKind.gridSizes(): List<WidgetPreviewSize> =
    when (this) {
        WidgetKind.MUSIC -> listOf(4 to 2, 3 to 2, 2 to 1, 3 to 1, 4 to 1, 5 to 1, 5 to 2)
        WidgetKind.EXPRESSIVE -> listOf(2 to 2, 3 to 3, 2 to 1, 1 to 2)
        WidgetKind.TURNTABLE -> listOf(2 to 2, 3 to 3)
        WidgetKind.PLAYLISTS -> listOf(2 to 2, 4 to 2, 5 to 2, 5 to 3)
    }.map { (columns, rows) ->
        // Portrait size of a cell span: https://developer.android.com/develop/ui/views/appwidgets/layouts#anatomy_determining_size
        WidgetPreviewSize(
            id = "$columns:$rows",
            label = Res.string.widget_size_cells,
            labelArguments = listOf(columns, rows),
            width = 73 * columns - 16,
            height = 118 * rows - 16,
        )
    }

/** The size of the first placed widget in the current orientation, so its preview matches the launcher. */
private fun placedSizes(
    context: Context,
    manager: AppWidgetManager,
    kind: WidgetKind,
): List<WidgetPreviewSize> {
    val id = manager.getAppWidgetIds(ComponentName(context, kind.receiver)).firstOrNull() ?: return emptyList()
    val options = manager.getAppWidgetOptions(id)
    val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val width =
        options.getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
    val height =
        options.getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
    if (width <= 0 || height <= 0) return emptyList()
    return listOf(WidgetPreviewSize(PLACED_SIZE_ID, Res.string.widget_size_placed, width = width, height = height))
}

@Composable
private fun WidgetPreview(
    context: Context,
    kind: WidgetKind,
    size: WidgetPreviewSize,
    modifier: Modifier,
) {
    val manager: MetrolistWidgetManager = koinInject()
    val layout = Settings.shared.widgetLayout(kind)
    val theme = WidgetThemeConfig.fromSettings()
    val revision by manager.revision.collectAsState()
    val views by
        produceState<RemoteViews?>(null, layout, theme, revision) {
            value = manager.createPreview(kind, size.width, size.height)
        }
    val density = context.resources.displayMetrics.density
    AndroidView(
        factory = { PreviewHost(context) },
        update = { host -> views?.let(host::show) },
        modifier =
            modifier.layout { measurable, constraints ->
                val width = (size.width * density).roundToInt()
                val height = (size.height * density).roundToInt()
                val placeable = measurable.measure(Constraints.fixed(width, height))
                val scale = minOf(1f, constraints.maxWidth.toFloat() / width, constraints.maxHeight.toFloat() / height)
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.placeWithLayer((constraints.maxWidth - width) / 2, (constraints.maxHeight - height) / 2) {
                        scaleX = scale
                        scaleY = scale
                        // Scaling the finished picture hides the edges between grouped buttons.
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                }
            },
    )
}

/** Shows a widget without letting its buttons react. */
private class PreviewHost(
    context: Context,
) : FrameLayout(context) {
    private var shown: RemoteViews? = null

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
    }

    fun show(views: RemoteViews) {
        if (views === shown) return
        shown = views
        removeAllViews()
        // The application context keeps AppCompat from replacing views that RemoteViews must recognize.
        addView(views.apply(context, this))
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = true
}
