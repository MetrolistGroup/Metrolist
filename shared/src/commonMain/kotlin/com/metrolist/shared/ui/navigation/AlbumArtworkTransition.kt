package com.metrolist.shared.ui.navigation

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateDp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.carousel.CarouselItemDrawInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.ui.components.CollectionPreviews
import kotlin.math.abs
import kotlin.uuid.Uuid

val LocalAlbumArtworkSource = staticCompositionLocalOf<String?> { null }

class AlbumArtworkSource(
    private val album: AlbumItem,
    val token: String,
    private val navigate: () -> Unit,
) {
    fun select() {
        CollectionPreviews.record(album)
        navigate()
    }

    @Composable
    fun modifier(
        cornerRadius: Dp,
        carouselItem: CarouselItemDrawInfo? = null,
        includePageSource: Boolean = true,
    ): Modifier =
        (if (includePageSource) Modifier.navigationPageSource(token) else Modifier)
            .albumArtworkTransition(album.id, AlbumArtworkRole.Card, cornerRadius, token, carouselItem)
}

@Composable
fun rememberAlbumArtworkSource(
    item: YTItem,
    onClick: (() -> Unit)?,
): AlbumArtworkSource? {
    if (onClick == null || item !is AlbumItem ||
        navigationPattern(LocalNavigationRoute.current, Screen.Album(item.id)) != NavigationPattern.Expressive
    ) {
        return null
    }
    // Saved with the page, so the album still finds this card after the page was disposed behind it.
    val token = rememberSaveable(item.id) { Uuid.random().toString() }
    return AlbumArtworkSource(item, token, onClick)
}

enum class AlbumArtworkRole { Card, Header }

internal fun albumArtworkKey(
    albumId: String,
    source: String,
): String = "album-artwork-$albumId:$source"

internal fun albumArtworkOverlayBounds(
    bounds: Rect,
    resting: Rect,
    visible: Rect,
): Rect {
    val verticalDistance = maxOf(0f, resting.top - bounds.center.y, bounds.center.y - resting.bottom)
    val horizontalDistance = maxOf(0f, resting.left - bounds.center.x, bounds.center.x - resting.right)
    return Rect(
        bounds.left + maxOf(0f, visible.left - resting.left - maxOf(abs(bounds.left - resting.left), verticalDistance)),
        bounds.top + maxOf(0f, visible.top - resting.top - maxOf(abs(bounds.top - resting.top), horizontalDistance)),
        bounds.right - maxOf(0f, resting.right - visible.right - maxOf(abs(bounds.right - resting.right), verticalDistance)),
        bounds.bottom - maxOf(0f, resting.bottom - visible.bottom - maxOf(abs(bounds.bottom - resting.bottom), horizontalDistance)),
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
private class ScrollContainerOverlayClip(
    private val overlay: NavOverlayCoordinates,
) : SharedTransitionScope.OverlayClip {
    var element: LayoutCoordinates? = null
    var carouselItem: CarouselItemDrawInfo? = null
    var cornerRadius: () -> Dp = { 0.dp }

    override fun getClipPath(
        sharedContentState: SharedTransitionScope.SharedContentState,
        bounds: Rect,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Path? {
        val root = overlay.coordinates?.takeIf { it.isAttached } ?: return null
        val resting = element?.takeIf { it.isAttached } ?: return null
        val full = root.localBoundingBoxOf(resting, clipBounds = false)
        val mask = carouselItem?.maskRect
        val visible =
            root.localBoundingBoxOf(resting).let { visible ->
                if (mask == null) visible else visible.intersect(full.copy(left = full.left + mask.left, right = full.left + mask.right))
            }
        val content = overlay.contentCoordinates?.takeIf { it.isAttached }?.let { root.localBoundingBoxOf(it) }
        // Restore margins near the slot; vertical settling inside the row must not widen the horizontal mask.
        val expanded = albumArtworkOverlayBounds(bounds, full, visible)
        val clip = content?.let { expanded.intersect(it) } ?: expanded
        if (clip.isEmpty) return Path()
        // Compose draws with the previous frame's path, which would trim a moving cover that nothing clips.
        if (clip == bounds) return null
        if (mask == null) return Path().apply { addRect(clip) }
        val radius = with(density) { CornerRadius(cornerRadius().toPx()) }
        return Path().apply { addRoundRect(RoundRect(clip, radius)) }
    }
}

private class AlbumArtworkCardAnchor {
    var coordinates: LayoutCoordinates? = null
    var isSharedElementPlaced = false

    fun isVisible(overlay: NavOverlayCoordinates): Boolean {
        val current = coordinates?.takeIf { it.isAttached } ?: return false
        val root = overlay.contentCoordinates?.takeIf { it.isAttached } ?: overlay.coordinates?.takeIf { it.isAttached }
        val bounds = root?.localBoundingBoxOf(current)
        return bounds != null && !bounds.isEmpty
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.albumArtworkTransition(
    albumId: String,
    role: AlbumArtworkRole,
    cornerRadius: Dp,
    source: String? = LocalAlbumArtworkSource.current,
    carouselItem: CarouselItemDrawInfo? = null,
): Modifier {
    val scope = LocalNavSharedTransitionScope.current
    val visibility = LocalNavVisibilityScope.current
    val overlay = LocalNavOverlayCoordinates.current
    val containers = LocalNavigationContainerState.current
    val route = LocalNavigationRoute.current
    val restingShape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    if (source == null || scope == null || visibility == null || overlay == null ||
        !rememberNavigationMotion().enabled
    ) {
        return clip(restingShape)
    }
    val key = albumArtworkKey(albumId, source)
    val cardAnchor =
        if (role == AlbumArtworkRole.Card) {
            remember(overlay, key) { AlbumArtworkCardAnchor() }
        } else {
            null
        }
    if (cardAnchor != null && containers != null) {
        val check: () -> Boolean =
            remember(cardAnchor, overlay) { { cardAnchor.isSharedElementPlaced && cardAnchor.isVisible(overlay) } }
        DisposableEffect(containers, key, check) {
            containers.registerAlbumArtworkVisibility(key, check)
            onDispose { containers.unregisterAlbumArtworkVisibility(key, check) }
        }
    }
    val placementModifier =
        if (cardAnchor != null) {
            Modifier.onPlaced { coordinates ->
                cardAnchor.coordinates = coordinates
                if (containers != null && containers.activeAlbumArtworkKey == key) {
                    val change = containers.change
                    if (change == null || change.destination == route) {
                        containers.updateActiveAlbumArtworkVisibility(key, cardAnchor.isVisible(overlay))
                    }
                }
            }
        } else {
            Modifier
        }
    if (cardAnchor != null) {
        val isShared by remember(containers, key, source) {
            derivedStateOf { containers?.isAlbumArtworkCardShared(key, source) == true }
        }
        if (!isShared) {
            cardAnchor.isSharedElementPlaced = false
            return then(placementModifier).clip(restingShape)
        }
    }
    val other = if (role == AlbumArtworkRole.Card) AlbumArtworkRole.Header else AlbumArtworkRole.Card
    DisposableEffect(overlay, key, role, cornerRadius) {
        overlay.radii["$key/$role"] = cornerRadius
        onDispose { overlay.radii.remove("$key/$role") }
    }
    val otherRadius = overlay.radii["$key/$other"] ?: cornerRadius
    val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Dp>()
    val radius =
        visibility.transition.animateDp(
            transitionSpec = { spatialSpec },
            label = "albumArtworkCorner",
        ) { state -> if (state == EnterExitState.Visible) cornerRadius else otherRadius }
    val overlayClip = remember(overlay) { ScrollContainerOverlayClip(overlay) }
    overlayClip.carouselItem = carouselItem
    overlayClip.cornerRadius = { radius.value }
    return then(placementModifier)
        .onPlaced {
            overlayClip.element = it
            cardAnchor?.isSharedElementPlaced = true
        }.navigationSharedElement(key, restingShape, overlayClip)
        .graphicsLayer {
            val currentRadius = radius.value
            shape = if (currentRadius == cornerRadius) restingShape else RoundedCornerShape(currentRadius)
            this.clip = true
        }
}
