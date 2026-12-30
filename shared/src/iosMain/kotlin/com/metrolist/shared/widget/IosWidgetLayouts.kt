@file:OptIn(ExperimentalForeignApi::class)
@file:Suppress("FunctionName")

package com.metrolist.shared.widget

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.widget_size_large
import com.metrolist.shared.generated.resources.widget_size_medium
import com.metrolist.shared.generated.resources.widget_size_small
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.ThemeMode
import com.metrolist.shared.ui.settings.WidgetPreviewSize
import com.metrolist.shared.ui.settings.WidgetPreviews
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import platform.UIKit.UIView

private const val LAYOUTS_KEY = "MetrolistWidgetLayouts"

/** Hosts the WidgetKit views inside the app; iosApp implements it because the views are SwiftUI. */
interface IosWidgetPreviewProvider {
    fun createPreview(): UIView

    /** Shows the widget [kind] in the family [size] with [layouts], the JSON the widget extension reads. */
    fun updatePreview(
        view: UIView,
        kind: String,
        size: String,
        layouts: String,
        dark: Boolean,
    )
}

private enum class WidgetFamilySize(
    val id: String,
    val width: Int,
    val height: Int,
) {
    // Sizes on a 390pt wide iPhone; iOS stretches each family slightly on other screens.
    SMALL("small", 158, 158),
    MEDIUM("medium", 338, 158),
    LARGE("large", 338, 354),
}

private val WidgetKind.families: List<WidgetFamilySize>
    get() =
        when (this) {
            WidgetKind.MUSIC, WidgetKind.PLAYLISTS -> WidgetFamilySize.entries
            WidgetKind.MINI_PLAYER, WidgetKind.EXPRESSIVE -> listOf(WidgetFamilySize.SMALL, WidgetFamilySize.MEDIUM)
            WidgetKind.TURNTABLE -> listOf(WidgetFamilySize.SMALL, WidgetFamilySize.LARGE)
        }

// Decoded by WidgetLayouts in iosApp/MetrolistWidget/WidgetSupport.swift.
@Serializable
private data class IosWidgetLayout(
    val small: WidgetControlGroups,
    val medium: WidgetControlGroups,
    val large: WidgetControlGroups,
    val hidden: Set<WidgetContent>,
    // The mini player widget follows the artwork shape of the in-app mini player.
    val cookieArtwork: Boolean,
)

private fun WidgetLayout.forIos(kind: WidgetKind): IosWidgetLayout {
    fun groups(size: WidgetFamilySize): WidgetControlGroups {
        if (kind == WidgetKind.TURNTABLE) {
            val corners = groups.inCorners(slotsPerEdge = 3)
            return WidgetCorner.entries.map { corners[it].orEmpty() }
        }
        return groups.fitting(slots(kind, size))
    }
    return IosWidgetLayout(
        small = groups(WidgetFamilySize.SMALL),
        medium = groups(WidgetFamilySize.MEDIUM),
        large = groups(WidgetFamilySize.LARGE),
        hidden = hidden,
        cookieArtwork = Settings.shared.expressiveMiniPlayerCookieArtwork,
    )
}

/** How many 28pt buttons fit next to the rest of the content. */
private fun WidgetLayout.slots(
    kind: WidgetKind,
    size: WidgetFamilySize,
): Int {
    val artwork = shows(WidgetContent.ARTWORK)
    return when (kind) {
        // Its 36pt buttons get a row of their own when they do not fit beside the title.
        WidgetKind.MINI_PLAYER -> {
            if (size == WidgetFamilySize.SMALL) 3 else 6
        }

        WidgetKind.EXPRESSIVE -> {
            if (size == WidgetFamilySize.SMALL) 3 else 4
        }

        WidgetKind.PLAYLISTS -> {
            when (size) {
                WidgetFamilySize.SMALL -> if (artwork) 1 else 3
                WidgetFamilySize.MEDIUM -> if (artwork) 4 else 5
                WidgetFamilySize.LARGE -> if (artwork) 3 else 4
            }
        }

        else -> {
            when (size) {
                WidgetFamilySize.SMALL -> 4
                WidgetFamilySize.MEDIUM -> if (artwork) 5 else 6
                WidgetFamilySize.LARGE -> 6
            }
        }
    }
}

private fun iosWidgetLayouts(): String =
    Json.encodeToString(
        Settings.shared.widgetLayouts.entries
            .associate { (kind, layout) -> kind.name to layout.forIos(kind) },
    )

internal object IosWidgetLayouts {
    internal fun launch(scope: CoroutineScope): Job =
        scope.launch {
            snapshotFlow(::iosWidgetLayouts).distinctUntilChanged().collect { IosWidgets.write(LAYOUTS_KEY, it) }
        }

    /** Null before iOS 17, which the widgets need. */
    internal val previews: WidgetPreviews? by lazy {
        val provider = IosWidgets.previewProvider ?: return@lazy null
        WidgetPreviews(
            sizes = { kind ->
                kind.families.map { family ->
                    WidgetPreviewSize(
                        id = family.id,
                        label =
                            when (family) {
                                WidgetFamilySize.SMALL -> Res.string.widget_size_small
                                WidgetFamilySize.MEDIUM -> Res.string.widget_size_medium
                                WidgetFamilySize.LARGE -> Res.string.widget_size_large
                            },
                        width = family.width,
                        height = family.height,
                    )
                }
            },
            content = { kind, size, modifier -> IosWidgetPreview(provider, kind, size, modifier) },
        )
    }
}

@Composable
private fun IosWidgetPreview(
    provider: IosWidgetPreviewProvider,
    kind: WidgetKind,
    size: WidgetPreviewSize,
    modifier: Modifier,
) {
    val layouts = iosWidgetLayouts()
    // Widgets follow the system appearance unless the app theme fixes it, which the palette already covers.
    val dark = Settings.shared.themeMode == ThemeMode.DARK || Settings.shared.themeMode == ThemeMode.PURE_BLACK || isSystemInDarkTheme()
    val revision by produceState(0) { IosWidgets.revision.collect { value = it } }
    Box(modifier) {
        UIKitView(
            factory = provider::createPreview,
            modifier = Modifier.matchParentSize(),
            update = { view ->
                // Reads the revision so a new song or theme redraws the preview.
                revision
                provider.updatePreview(view, kind.name, size.id, layouts, dark)
            },
            properties = UIKitInteropProperties(interactionMode = null, isNativeAccessibilityEnabled = false),
        )
    }
}
