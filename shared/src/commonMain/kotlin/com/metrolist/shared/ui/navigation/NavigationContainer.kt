package com.metrolist.shared.ui.navigation

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin

class NavigationContainerState {
    val input = NavigationInputState()
    var change by mutableStateOf<NavigationChange?>(null)
        internal set
    internal var pendingPageOrigin: TransformOrigin? = null
    internal var pendingAlbumArtworkSource by mutableStateOf<String?>(null)
    private val pageOrigins = mutableMapOf<Screen, TransformOrigin>()
    private val albumArtworkVisibilityChecks = mutableMapOf<String, () -> Boolean>()
    internal var activeAlbumArtworkKey by mutableStateOf<String?>(null)
        private set
    private var activeAlbumArtworkVisible by mutableStateOf(false)
    internal var pendingPopup: NavigationPopupOrigin? = null

    internal fun takePopupSource(): NavigationPopupOrigin? = pendingPopup.also { pendingPopup = null }

    internal fun registerAlbumArtworkVisibility(
        key: String,
        check: () -> Boolean,
    ) {
        albumArtworkVisibilityChecks[key] = check
    }

    internal fun unregisterAlbumArtworkVisibility(
        key: String,
        check: () -> Boolean,
    ) {
        if (albumArtworkVisibilityChecks[key] !== check) return
        albumArtworkVisibilityChecks.remove(key)
        updateActiveAlbumArtworkVisibility(key, false)
    }

    internal fun updateActiveAlbumArtworkVisibility(
        key: String,
        visible: Boolean,
    ) {
        if (key == activeAlbumArtworkKey && activeAlbumArtworkVisible != visible) {
            activeAlbumArtworkVisible = visible
        }
    }

    /**
     * A card joins the shared transition when it is pressed, not when it navigates. Compose animates from the bounds
     * an element had when it was last placed, so one added in the frame that opens the album starts at the header.
     */
    internal fun isAlbumArtworkCardShared(
        key: String,
        source: String,
    ): Boolean =
        // NavDisplay scales and fades the page during a back drag, but the overlay draws a shared element outside it.
        !input.backInProgress &&
            (source == pendingAlbumArtworkSource || (key == activeAlbumArtworkKey && activeAlbumArtworkVisible))

    internal fun navigate(
        change: NavigationChange,
        reuseOrigin: Boolean = false,
    ) {
        val gesturePop = change.isPop && input.backInProgress
        input.reset()
        val album = (if (change.isPop) change.source else change.destination) as? Screen.Album
        // A back gesture already moved the artwork with its page, so the rest of that pop must not morph it.
        val key = album?.artworkSource?.takeUnless { gesturePop }?.let { albumArtworkKey(album.id, it) }
        activeAlbumArtworkKey = key
        activeAlbumArtworkVisible =
            when {
                key == null -> false

                // The card is composed in this same frame and has to join at once. It leaves again if it is off screen.
                change.isPop -> true

                else -> albumArtworkVisibilityChecks[key]?.invoke() == true
            }
        if (!change.isPop && (!reuseOrigin || change.destination !in pageOrigins)) {
            pageOrigins[change.destination] = pendingPageOrigin ?: TransformOrigin.Center
        }
        pendingPageOrigin = null
        pendingAlbumArtworkSource = null
        pendingPopup = null
        this.change = change
    }

    fun pageOrigin(route: Screen?): TransformOrigin = pageOrigins[route] ?: TransformOrigin.Center

    fun pagePattern(
        source: Screen?,
        destination: Screen?,
    ): NavigationPattern = if (destination is Screen.Album) NavigationPattern.Default else navigationPattern(source, destination)

    internal val elementPattern: NavigationPattern
        get() {
            val edge = change
            if (edge == null || input.backInProgress) return NavigationPattern.Default
            return pagePattern(
                source = if (edge.isPop) edge.destination else edge.source,
                destination = if (edge.isPop) edge.source else edge.destination,
            )
        }
}

val LocalNavigationContainerState = staticCompositionLocalOf<NavigationContainerState?> { null }
val LocalNavigationRoute = staticCompositionLocalOf<Screen?> { null }

@Composable
fun NavigationDestination(
    route: Screen,
    visibility: AnimatedVisibilityScope,
    content: @Composable () -> Unit,
) {
    val input = LocalNavigationContainerState.current?.input
    val settled = visibility.transition.acceptsInput(EnterExitState.Visible)
    CompositionLocalProvider(
        LocalNavVisibilityScope provides visibility,
        LocalNavigationRoute provides route,
        LocalAlbumArtworkSource provides (route as? Screen.Album)?.artworkSource,
    ) {
        // Pages are transparent at rest; an opaque page while it animates keeps the other page from showing through
        // everything but this page's images during the crossfade. NavDisplay defers its transition during a
        // predictive back drag, so the transition states only diverge once the gesture commits.
        val animating = visibility.transition.currentState != visibility.transition.targetState || input?.backInProgress == true
        Box(
            Modifier
                .fillMaxSize()
                .then(if (animating) Modifier.background(MaterialTheme.colorScheme.surface) else Modifier)
                .blockInput(!(input?.acceptsInput(settled) ?: settled)),
        ) { content() }
    }
}
