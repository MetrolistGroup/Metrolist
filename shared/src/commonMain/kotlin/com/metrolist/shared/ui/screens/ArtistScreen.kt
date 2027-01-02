@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.carousel.CarouselDefaults
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.shared.constants.CarouselItemCornerRadius
import com.metrolist.shared.constants.CarouselItemSize
import com.metrolist.shared.constants.CarouselItemSpacing
import com.metrolist.shared.db.entities.ArtistEntity
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_like
import com.metrolist.shared.generated.resources.artist_about_title
import com.metrolist.shared.generated.resources.artist_actions
import com.metrolist.shared.generated.resources.artist_latest_release
import com.metrolist.shared.generated.resources.artist_metadata_pair
import com.metrolist.shared.generated.resources.artist_refresh
import com.metrolist.shared.generated.resources.artist_subscriber_count
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.error_occurred
import com.metrolist.shared.generated.resources.error_unknown
import com.metrolist.shared.generated.resources.loading
import com.metrolist.shared.generated.resources.monthly_audience_short
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.radio
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.see_all
import com.metrolist.shared.generated.resources.shuffle
import com.metrolist.shared.generated.resources.song_count
import com.metrolist.shared.generated.resources.songs
import com.metrolist.shared.generated.resources.subscribe
import com.metrolist.shared.generated.resources.subscribed
import com.metrolist.shared.generated.resources.top_tracks
import com.metrolist.shared.generated.resources.unblock
import com.metrolist.shared.generated.resources.unlike
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistPageResult
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.isVideoShelf
import com.metrolist.shared.model.previewAspectRatio
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.displayNames
import com.metrolist.shared.settings.displayTitle
import com.metrolist.shared.state.AlbumLikeState
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.components.BlurredArtworkBackground
import com.metrolist.shared.ui.components.CollectionPreviews
import com.metrolist.shared.ui.components.ExplicitBadge
import com.metrolist.shared.ui.components.FittingText
import com.metrolist.shared.ui.components.ItemStatusBadges
import com.metrolist.shared.ui.components.LikedBadge
import com.metrolist.shared.ui.components.ListItemTitle
import com.metrolist.shared.ui.components.RefreshIndicator
import com.metrolist.shared.ui.components.SectionTitle
import com.metrolist.shared.ui.components.SubscribeConfetti
import com.metrolist.shared.ui.components.VideoShelf
import com.metrolist.shared.ui.components.YTGridItem
import com.metrolist.shared.ui.components.YTListItem
import com.metrolist.shared.ui.components.animateCurrentSongColors
import com.metrolist.shared.ui.components.animatedCurrentSongArtworkShape
import com.metrolist.shared.ui.components.carouselArtworkShape
import com.metrolist.shared.ui.components.currentSongSemantics
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.components.isLikedAsState
import com.metrolist.shared.ui.components.loadingShimmer
import com.metrolist.shared.ui.components.rememberCurrentSongArtworkRotation
import com.metrolist.shared.ui.components.rememberFlingSafePullToRefreshState
import com.metrolist.shared.ui.components.squareArtworkSlot
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.artworkMenuActions
import com.metrolist.shared.ui.menu.onSecondaryClick
import com.metrolist.shared.ui.navigation.AdaptiveWidthBreakpoint
import com.metrolist.shared.ui.navigation.AlbumArtworkSource
import com.metrolist.shared.ui.navigation.ContentMaxWidth
import com.metrolist.shared.ui.navigation.navigationPageSource
import com.metrolist.shared.ui.navigation.navigationPopupSource
import com.metrolist.shared.ui.navigation.widthBreakpoint
import com.metrolist.shared.ui.theme.morphSafe
import com.metrolist.shared.ui.tv.tvCarouselItem
import com.metrolist.shared.ui.tv.tvRevealWhole
import com.metrolist.shared.ui.tv.tvRowActions
import com.metrolist.shared.ui.utils.DragScrollableColumn
import com.metrolist.shared.ui.utils.carouselScroll
import com.metrolist.shared.ui.utils.desktopArrowScroll
import com.metrolist.shared.ui.utils.measureAtLookaheadSize
import com.metrolist.shared.ui.utils.rememberGalleryFlingBehavior
import com.metrolist.shared.ui.utils.turn
import com.metrolist.shared.utils.formatDuration
import com.metrolist.shared.utils.highResolutionArtworkUrl
import com.metrolist.shared.utils.isPullToRefreshSupported
import com.metrolist.shared.utils.monthlyAudienceText
import com.metrolist.shared.utils.parseAudienceCount
import com.metrolist.shared.utils.withoutPlaybackCountLabel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun ArtistScreen(
    artist: ArtistItem?,
    artistId: String,
    initialArtistName: String? = null,
    currentSongId: String? = null,
    isPlaying: Boolean = false,
    onItemsVisible: ((List<YTItem>) -> Unit)? = null,
    sections: Map<String, List<YTItem>>,
    sectionBrowseIds: Map<String, Pair<String?, String?>> = emptyMap(),
    loadableSections: Set<String> = emptySet(),
    sectionContinuation: (@Composable (String) -> Unit)? = null,
    isLoading: Boolean,
    errorMessage: String?,
    onRefresh: () -> Unit,
    onItemClick: (String, YTItem) -> Unit,
    onVideoItemClick: (String, YTItem) -> Unit = onItemClick,
    onAlbumArtworkClick: ((AlbumItem, String) -> Unit)? = null,
    onItemLongClick: (YTItem) -> Unit,
    songContainer: @Composable (SongItem, @Composable () -> Unit) -> Unit = { _, content -> content() },
    onSectionClick: ((String, String?, String) -> Unit)? = null,
    onVideoSectionClick: ((String, String?, String) -> Unit)? = onSectionClick,
    onPlayItem: ((YTItem) -> Unit)? = null,
    isSongLiked: ((String) -> Boolean)? = null,
    onLikeSong: ((SongItem) -> Unit)? = null,
    onBackClick: (() -> Unit)?,
    onMenuClick: (() -> Unit)? = null,
    onPlayAllClick: () -> Unit,
    onShuffleClick: () -> Unit,
    onMixClick: () -> Unit,
    onRefreshClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    listState: LazyListState? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    headerWindowInsets: WindowInsets = WindowInsets.statusBars,
    isSubscribed: Boolean = false,
    subscribeSuccessCount: Int = 0,
    showSubscribe: Boolean = false,
    onSubscribeClick: () -> Unit = {},
    onUnblockClick: (() -> Unit)? = null,
    description: String? = artist?.description,
    aboutImageUrl: String? = artist?.banner ?: artist?.thumbnail,
    artistLogoUrl: String? = null,
    onAboutClick: (() -> Unit)? = null,
    headerVideoLayer: (@Composable (Modifier) -> Unit)? = null,
    onAppBarVisibleChange: (Boolean) -> Unit = {},
    overlay: @Composable () -> Unit = {},
) {
    val initialArtist =
        remember(artistId, initialArtistName) {
            CollectionPreviews.artist(artistId) ?: ArtistItem(artistId, initialArtistName.orEmpty(), null)
        }
    val state = listState ?: rememberLazyListState()
    Box(modifier.fillMaxSize()) {
        ArtistScreenLayout(
            isLoading = isLoading,
            hasContent = artist != null,
            errorMessage = errorMessage,
            onRefresh = onRefresh,
            onBackClick = onBackClick,
        ) {
            ArtistScreenContent(
                artist = artist ?: initialArtist,
                isPlaceholder = artist == null,
                currentSongId = currentSongId,
                isPlaying = isPlaying,
                onItemsVisible = onItemsVisible,
                sections = sections,
                sectionBrowseIds = sectionBrowseIds,
                loadableSections = loadableSections,
                sectionContinuation = sectionContinuation,
                onItemClick = onItemClick,
                onVideoItemClick = onVideoItemClick,
                onAlbumArtworkClick = onAlbumArtworkClick,
                onItemLongClick = onItemLongClick,
                songContainer = songContainer,
                onSectionClick = onSectionClick,
                onVideoSectionClick = onVideoSectionClick,
                onPlayItem = onPlayItem,
                isSongLiked = isSongLiked,
                onLikeSong = onLikeSong,
                onBackClick = onBackClick,
                onMenuClick = onMenuClick,
                onPlayAllClick = onPlayAllClick,
                onShuffleClick = onShuffleClick,
                onMixClick = onMixClick,
                onRefreshClick = onRefreshClick,
                listState = state,
                contentPadding = contentPadding,
                headerWindowInsets = headerWindowInsets,
                isSubscribed = isSubscribed,
                subscribeSuccessCount = subscribeSuccessCount,
                showSubscribe = showSubscribe && !ArtistEntity.isUnlinkedId(artistId),
                onSubscribeClick = onSubscribeClick,
                onUnblockClick = onUnblockClick,
                description = description,
                aboutImageUrl = aboutImageUrl,
                artistLogoUrl = artistLogoUrl,
                onAboutClick = onAboutClick,
                headerVideoLayer = headerVideoLayer,
                onAppBarVisibleChange = onAppBarVisibleChange,
            )
        }
        overlay()
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ArtistScreenLayout(
    isLoading: Boolean,
    hasContent: Boolean,
    errorMessage: String?,
    onRefresh: () -> Unit,
    onBackClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        if (hasContent && errorMessage != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).windowInsetsPadding(WindowInsets.statusBars),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                TextButton(onClick = onRefresh, enabled = !isLoading, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.retry))
                }
            }
        }
        if (!hasContent && !isLoading && onBackClick != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBackClick, shapes = IconButtonDefaults.shapes()) {
                    Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, stringResource(Res.string.back))
                }
            }
        }
        val layoutBody = @Composable {
            when {
                !hasContent && !isLoading -> {
                    Column(
                        Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(stringResource(Res.string.error_occurred), color = MaterialTheme.colorScheme.error)
                        Text(errorMessage?.takeIf(String::isNotBlank) ?: stringResource(Res.string.error_unknown))
                        Button(onClick = onRefresh, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.retry)) }
                    }
                }

                else -> {
                    content()
                }
            }
        }

        if (isPullToRefreshSupported && !LocalIsTv.current) {
            var userRefreshing by remember { mutableStateOf(false) }
            val isLoadingNow by rememberUpdatedState(isLoading && hasContent)
            LaunchedEffect(userRefreshing) {
                if (!userRefreshing) return@LaunchedEffect
                withTimeoutOrNull(1_500L) { snapshotFlow { isLoadingNow }.first { it } }
                snapshotFlow { isLoadingNow }.first { !it }
                userRefreshing = false
            }
            val refreshState = rememberFlingSafePullToRefreshState()
            PullToRefreshBox(
                isRefreshing = userRefreshing,
                onRefresh = {
                    userRefreshing = true
                    if (!isLoadingNow) onRefresh()
                },
                state = refreshState,
                indicator = {
                    Box(Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.statusBars)) {
                        RefreshIndicator(
                            state = refreshState,
                            isRefreshing = userRefreshing,
                        )
                    }
                },
                modifier = Modifier.weight(1f),
            ) {
                layoutBody()
            }
        } else {
            Box(Modifier.weight(1f)) {
                layoutBody()
            }
        }
    }
}

@Composable
private fun ArtistScreenContent(
    currentSongId: String?,
    isPlaying: Boolean,
    onItemsVisible: ((List<YTItem>) -> Unit)?,
    artist: ArtistItem,
    isPlaceholder: Boolean,
    sections: Map<String, List<YTItem>>,
    sectionBrowseIds: Map<String, Pair<String?, String?>>,
    loadableSections: Set<String>,
    sectionContinuation: (@Composable (String) -> Unit)?,
    onItemClick: (String, YTItem) -> Unit,
    onVideoItemClick: (String, YTItem) -> Unit = onItemClick,
    onAlbumArtworkClick: ((AlbumItem, String) -> Unit)? = null,
    onItemLongClick: (YTItem) -> Unit,
    songContainer: @Composable (SongItem, @Composable () -> Unit) -> Unit,
    onSectionClick: ((String, String?, String) -> Unit)?,
    onVideoSectionClick: ((String, String?, String) -> Unit)? = onSectionClick,
    onPlayItem: ((YTItem) -> Unit)? = null,
    isSongLiked: ((String) -> Boolean)? = null,
    onLikeSong: ((SongItem) -> Unit)? = null,
    onBackClick: (() -> Unit)?,
    onMenuClick: (() -> Unit)?,
    onPlayAllClick: () -> Unit,
    onShuffleClick: () -> Unit,
    onMixClick: () -> Unit,
    onRefreshClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    headerWindowInsets: WindowInsets = WindowInsets.statusBars,
    isSubscribed: Boolean = false,
    subscribeSuccessCount: Int = 0,
    showSubscribe: Boolean = false,
    onSubscribeClick: () -> Unit = {},
    onUnblockClick: (() -> Unit)? = null,
    description: String? = artist.description,
    aboutImageUrl: String? = artist.banner ?: artist.thumbnail,
    artistLogoUrl: String? = null,
    onAboutClick: (() -> Unit)? = null,
    headerVideoLayer: (@Composable (Modifier) -> Unit)? = null,
    onAppBarVisibleChange: (Boolean) -> Unit = {},
) {
    val page = remember(sections, sectionBrowseIds) { ArtistPageResult(sections, sectionBrowseIds) }
    val loadingText = stringResource(Res.string.loading)
    val topTracksSection = remember(page) { page.topTracksSection }
    val videoSections = remember(page) { page.videoSections }
    val librarySection = remember(page) { page.librarySection }
    val isTv = LocalIsTv.current
    val contentFocusRequester = remember { FocusRequester() }
    val contentFocus = if (isTv) Modifier.focusRequester(contentFocusRequester).focusRestorer().focusGroup() else Modifier
    val containerTop = remember { mutableFloatStateOf(0f) }
    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .onGloballyPositioned { containerTop.floatValue = it.positionInWindow().y },
        contentAlignment = Alignment.TopCenter,
    ) {
        val widthBreakpoint = maxWidth.widthBreakpoint
        val isWide = widthBreakpoint >= AdaptiveWidthBreakpoint.EXPANDED
        val isMedium = widthBreakpoint == AdaptiveWidthBreakpoint.MEDIUM
        // Phones show the whole square profile picture; wider layouts keep the banner strip.
        val isCompact = !isWide && !isMedium
        val headerImageHeight =
            if (isCompact) {
                minOf(maxWidth * 1.1f, maxHeight * 0.56f).coerceAtLeast(360.dp)
            } else if (isWide) {
                minOf(maxHeight * 0.78f, 640.dp).coerceAtLeast(440.dp)
            } else {
                minOf(maxHeight * 0.6f, 440.dp).coerceAtLeast(360.dp)
            }
        // Window coordinates, so the hero title can be compared with the top bar it scrolls under.
        val titleTop = remember { mutableFloatStateOf(Float.POSITIVE_INFINITY) }
        val titleRestTop = remember { mutableFloatStateOf(Float.POSITIVE_INFINITY) }
        val appBarBottom = remember { mutableFloatStateOf(0f) }
        val surface = MaterialTheme.colorScheme.surface
        val headerTop = contentPadding.calculateTopPadding()
        val density = LocalDensity.current
        val headerHeightPx = with(density) { headerImageHeight.toPx() }.coerceAtLeast(1f)
        val heroBottomPx = with(density) { (headerTop + headerImageHeight).toPx() }
        val heroFadePx = with(density) { HeroTitleFadeDistance.toPx() }
        val heroLiftPx = with(density) { HeroContentLift.toPx() }
        val heroCollapseProgress =
            remember(listState, headerHeightPx) {
                {
                    if (listState.firstVisibleItemIndex > 0) {
                        1f
                    } else {
                        (listState.firstVisibleItemScrollOffset / headerHeightPx).coerceIn(0f, 1f)
                    }
                }
            }
        // Where the page surface starts covering the hero image, in list coordinates.
        val heroCoverTop =
            remember(listState, heroBottomPx) {
                {
                    if (listState.firstVisibleItemIndex == 0) heroBottomPx - listState.firstVisibleItemScrollOffset else 0f
                }
            }
        val heroContentAlpha =
            remember(heroCollapseProgress, heroFadePx) {
                {
                    val scrollFade = 1f - heroCollapseProgress() * 1.45f
                    // Gone before the title reaches the top bar, so it never shows behind the bar's buttons.
                    val barLimit = maxOf(appBarBottom.floatValue, containerTop.floatValue)
                    val restGap = titleRestTop.floatValue - barLimit
                    val barFade =
                        if (restGap > 0f) {
                            (titleTop.floatValue - barLimit) / minOf(heroFadePx, restGap)
                        } else {
                            // Large text can rest the title under the bar; it stays visible there until scrolled.
                            (titleTop.floatValue - titleRestTop.floatValue + heroFadePx) / heroFadePx
                        }
                    minOf(scrollFade, barFade).coerceIn(0f, 1f)
                }
            }
        ArtistHeaderImage(
            imageUrl = if (isCompact) artist.thumbnail ?: artist.banner else artist.banner ?: artist.thumbnail,
            square = isCompact,
            isWide = isWide,
            headerVideoLayer = headerVideoLayer,
            modifier =
                Modifier
                    .padding(top = headerTop)
                    .fillMaxWidth()
                    .height(headerImageHeight)
                    .clipToBounds()
                    .graphicsLayer {
                        val p = heroCollapseProgress()
                        translationY = -(p * headerHeightPx * 0.28f)
                        val scale = 1f + (p * 0.04f)
                        scaleX = scale
                        scaleY = scale
                        alpha = (1f - p * 0.72f).coerceIn(0f, 1f)
                    }.then(
                        if (isPlaceholder && artist.banner == null && artist.thumbnail == null) {
                            Modifier.loadingShimmer().background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        } else {
                            Modifier
                        },
                    ),
        )
        DragScrollableColumn(
            desktopScrollbar = true,
            state = listState,
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val featherPx = heroControlsBottomPadding(compact = !isWide).toPx().coerceAtLeast(1f)
                        val featherBrush =
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                1f to surface,
                                startY = 0f,
                                endY = featherPx,
                            )
                        onDrawBehind {
                            // Items below the header gap are transparent, so paint the page behind them.
                            val top = heroCoverTop().coerceAtLeast(0f)
                            // Keep the feather in the gap under the hero controls; their translucent pills would show it.
                            val featherTop = (top - featherPx).coerceAtLeast(0f)
                            val featherHeight = top - featherTop
                            if (featherHeight > 0f) {
                                if (featherHeight >= featherPx) {
                                    translate(top = featherTop) {
                                        drawRect(
                                            brush = featherBrush,
                                            topLeft = Offset.Zero,
                                            size = Size(size.width, featherPx),
                                        )
                                    }
                                } else {
                                    // Scale the cached feather gradient to fit the clipped top gap so y = 0 stays transparent.
                                    withTransform({
                                        translate(top = featherTop)
                                        scale(scaleX = 1f, scaleY = featherHeight / featherPx, pivot = Offset.Zero)
                                    }) {
                                        drawRect(
                                            brush = featherBrush,
                                            topLeft = Offset.Zero,
                                            size = Size(size.width, featherPx),
                                        )
                                    }
                                }
                            }
                            drawRect(
                                color = surface,
                                topLeft = Offset(0f, top),
                                size = Size(size.width, (size.height - top).coerceAtLeast(0f)),
                            )
                        }
                    }.desktopArrowScroll(listState)
                    .then(contentFocus)
                    .then(
                        if (isPlaceholder) {
                            Modifier.semantics {
                                contentDescription = loadingText
                                liveRegion = LiveRegionMode.Polite
                            }
                        } else {
                            Modifier
                        },
                    ),
            contentPadding = contentPadding,
        ) {
            item(key = "artist_header", contentType = "header") {
                ArtistHeader(
                    artist = artist,
                    isPlaceholder = isPlaceholder,
                    heroHeight = headerImageHeight,
                    useCompactControls = !isWide,
                    showInlineMenu = !isCompact,
                    isSubscribed = isSubscribed,
                    subscribeSuccessCount = subscribeSuccessCount,
                    showSubscribe = showSubscribe,
                    onMenuClick = onMenuClick,
                    onTitleTop = { top ->
                        titleTop.floatValue = top
                        if (listState.firstVisibleItemIndex == 0) {
                            titleRestTop.floatValue = top + listState.firstVisibleItemScrollOffset + heroCollapseProgress() * heroLiftPx
                        }
                    },
                    onPlayAllClick = onPlayAllClick,
                    onShuffleClick = onShuffleClick,
                    onMixClick = onMixClick,
                    onSubscribeClick = onSubscribeClick,
                    onUnblockClick = onUnblockClick,
                    artistLogoUrl = artistLogoUrl,
                    scrollCollapseProgress = heroCollapseProgress,
                    contentAlpha = heroContentAlpha,
                )
            }

            if (isPlaceholder) {
                item(key = "artist_loading_sections", contentType = "loading") {
                    ArtistLoadingSections(isWide, isMedium)
                }
            } else {
                renderArtistSections(
                    artistId = artist.id,
                    topTracksSection = topTracksSection,
                    videoSections = videoSections,
                    librarySection = librarySection,
                    currentSongId = currentSongId,
                    isPlaying = isPlaying,
                    onItemsVisible = onItemsVisible,
                    sections = sections,
                    sectionBrowseIds = sectionBrowseIds,
                    loadableSections = loadableSections,
                    sectionContinuation = sectionContinuation,
                    onItemClick = onItemClick,
                    onVideoItemClick = onVideoItemClick,
                    onAlbumArtworkClick = onAlbumArtworkClick,
                    onItemLongClick = onItemLongClick,
                    songContainer = songContainer,
                    onSectionClick = onSectionClick,
                    onVideoSectionClick = onVideoSectionClick,
                    onPlayItem = onPlayItem,
                    isSongLiked = isSongLiked,
                    onLikeSong = onLikeSong,
                    isWide = isWide,
                    isMedium = isMedium,
                    about =
                        onAboutClick?.let { onClick ->
                            {
                                item(key = "artist_about", contentType = "about") {
                                    ArtistAboutCard(
                                        artist = artist,
                                        description = description,
                                        imageUrl = aboutImageUrl,
                                        isWide = isWide,
                                        descriptionLines = if (isMedium) 2 else 4,
                                        onClick = onClick,
                                    )
                                }
                            }
                        },
                )
            }

            item(key = "artist_footer_space", contentType = "spacer") { Spacer(Modifier.height(24.dp)) }
        }
        val barMenuClick = onMenuClick.takeIf { isCompact }
        if (onBackClick != null || barMenuClick != null || onRefreshClick != null) {
            ArtistTopAppBarOverlay(
                title = artist.displayTitle,
                isPlaceholder = isPlaceholder,
                listState = listState,
                heroCoverTop = heroCoverTop,
                containerTop = { containerTop.floatValue },
                appBarBottom = { appBarBottom.floatValue },
                onAppBarBottomChanged = { appBarBottom.floatValue = it },
                onAppBarVisibleChange = onAppBarVisibleChange,
                onBackClick = onBackClick,
                onRefreshClick = onRefreshClick,
                barMenuClick = barMenuClick,
                isTv = isTv,
                contentFocusRequester = contentFocusRequester,
                headerWindowInsets = headerWindowInsets,
            )
        }
    }
}

@Composable
private fun ArtistTopAppBarOverlay(
    title: String,
    isPlaceholder: Boolean,
    listState: LazyListState,
    heroCoverTop: () -> Float,
    containerTop: () -> Float,
    appBarBottom: () -> Float,
    onAppBarBottomChanged: (Float) -> Unit,
    onAppBarVisibleChange: (Boolean) -> Unit,
    onBackClick: (() -> Unit)?,
    onRefreshClick: (() -> Unit)?,
    barMenuClick: (() -> Unit)?,
    isTv: Boolean,
    contentFocusRequester: FocusRequester,
    headerWindowInsets: WindowInsets,
) {
    // The bar turns opaque only once the hero image is fully behind it, so no strip of it shows below the bar.
    val showAppBar by remember(listState, heroCoverTop) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 ||
                containerTop() + heroCoverTop() <= appBarBottom()
        }
    }
    LaunchedEffect(showAppBar) { onAppBarVisibleChange(showAppBar) }
    val progress by animateFloatAsState(if (showAppBar) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
    val surface = MaterialTheme.colorScheme.surface
    val iconColor = lerp(Color.White, MaterialTheme.colorScheme.onSurface, progress)
    // The list starts behind this bar, so D-pad focus search never treats it as below.
    val buttonModifier =
        Modifier
            .drawBehind { drawCircle(Color.Black, alpha = 0.4f * (1f - progress)) }
            .focusProperties { if (isTv) down = contentFocusRequester }
    TopAppBar(
        title = {
            Text(
                title,
                modifier =
                    Modifier
                        .graphicsLayer { alpha = progress }
                        .then(if (isPlaceholder) Modifier.clearAndSetSemantics {} else Modifier),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            if (onBackClick != null) {
                IconButton(onClick = onBackClick, modifier = buttonModifier, shapes = IconButtonDefaults.shapes()) {
                    Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, stringResource(Res.string.back), tint = iconColor)
                }
            }
        },
        actions = {
            if (onRefreshClick != null) {
                IconButton(onClick = onRefreshClick, modifier = buttonModifier, shapes = IconButtonDefaults.shapes()) {
                    Icon(MetrolistIcons.Outlined.Refresh, stringResource(Res.string.artist_refresh), tint = iconColor)
                }
            }
            if (barMenuClick != null) {
                IconButton(
                    onClick = barMenuClick,
                    modifier = buttonModifier.navigationPopupSource(),
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(MetrolistIcons.Default.MoreVert, stringResource(Res.string.artist_actions), tint = iconColor)
                }
            }
        },
        modifier =
            Modifier
                .onGloballyPositioned { onAppBarBottomChanged(it.boundsInWindow().bottom) }
                .drawBehind { drawRect(surface, alpha = progress) },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        windowInsets = headerWindowInsets,
    )
}

@Composable
private fun ArtistPlaceholderBlock(
    modifier: Modifier,
    shape: Shape = RoundedCornerShape(4.dp),
) {
    Spacer(modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh))
}

@Composable
private fun ArtistPlaceholderText(
    style: TextStyle,
    modifier: Modifier = Modifier,
    fraction: Float = 0.7f,
) {
    val color = MaterialTheme.colorScheme.surfaceContainerHigh
    Text(
        text = "",
        style = style,
        modifier =
            modifier.fillMaxWidth().clearAndSetSemantics {}.drawBehind {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(if (layoutDirection == LayoutDirection.Rtl) size.width * (1f - fraction) else 0f, size.height * 0.2f),
                    size = Size(size.width * fraction, size.height * 0.6f),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                )
            },
    )
}

@Composable
private fun ArtistLoadingSections(
    isWide: Boolean,
    isMedium: Boolean,
) {
    val isSpacious = isWide || isMedium
    val horizontalPadding = if (isWide) 24.dp else 16.dp
    val imageSize = if (isSpacious) 180.dp else 135.dp
    Box(Modifier.fillMaxWidth().clearAndSetSemantics {}, contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().loadingShimmer()) {
            Column(Modifier.padding(top = 15.dp)) {
                SectionTitle(
                    title = stringResource(Res.string.artist_latest_release),
                    modifier = Modifier.padding(horizontal = horizontalPadding),
                    isWide = isSpacious,
                )
                Spacer(Modifier.height(10.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        ArtistPlaceholderBlock(Modifier.size(imageSize), RoundedCornerShape(12.dp))
                        Column(Modifier.height(imageSize).weight(1f)) {
                            ArtistPlaceholderText(
                                if (isSpacious) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                            )
                            ArtistPlaceholderText(MaterialTheme.typography.bodyLarge, fraction = 0.5f)
                            Spacer(Modifier.weight(1f))
                            ArtistPlaceholderBlock(
                                Modifier.align(if (isWide) Alignment.Start else Alignment.End).size(width = 88.dp, height = 40.dp),
                                CircleShape,
                            )
                        }
                    }
                }
            }
            Column(Modifier.padding(top = 15.dp)) {
                SectionTitle(
                    title = stringResource(Res.string.top_tracks),
                    modifier = Modifier.padding(horizontal = horizontalPadding),
                    isWide = isSpacious,
                )
                Spacer(Modifier.height(10.dp))
                Column(Modifier.padding(horizontal = horizontalPadding)) {
                    repeat(5) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ArtistPlaceholderBlock(Modifier.size(if (isWide) 40.dp else 48.dp))
                            Spacer(Modifier.width(if (isWide) 16.dp else 12.dp))
                            Column(Modifier.weight(1f)) {
                                ArtistPlaceholderText(MaterialTheme.typography.bodyMedium)
                                ArtistPlaceholderText(MaterialTheme.typography.bodySmall, fraction = 0.45f)
                            }
                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                ArtistPlaceholderBlock(Modifier.size(24.dp), CircleShape)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.renderArtistSections(
    artistId: String,
    topTracksSection: String?,
    videoSections: Set<String>,
    librarySection: String?,
    currentSongId: String?,
    isPlaying: Boolean,
    onItemsVisible: ((List<YTItem>) -> Unit)?,
    sections: Map<String, List<YTItem>>,
    sectionBrowseIds: Map<String, Pair<String?, String?>>,
    loadableSections: Set<String>,
    sectionContinuation: (@Composable (String) -> Unit)?,
    onItemClick: (String, YTItem) -> Unit,
    onVideoItemClick: (String, YTItem) -> Unit = onItemClick,
    onAlbumArtworkClick: ((AlbumItem, String) -> Unit)? = null,
    onItemLongClick: (YTItem) -> Unit,
    songContainer: @Composable (SongItem, @Composable () -> Unit) -> Unit,
    onSectionClick: ((String, String?, String) -> Unit)?,
    onVideoSectionClick: ((String, String?, String) -> Unit)? = onSectionClick,
    onPlayItem: ((YTItem) -> Unit)?,
    isSongLiked: ((String) -> Boolean)? = null,
    onLikeSong: ((SongItem) -> Unit)? = null,
    isWide: Boolean = false,
    isMedium: Boolean = false,
    about: (LazyListScope.() -> Unit)? = null,
) {
    val aboutBefore = librarySection
    val latestReleaseItems = sections["latest_release"]?.takeIf { it.isNotEmpty() }
    val latestRelease = (latestReleaseItems?.singleOrNull() as? AlbumItem)
    val topTrackItems = topTracksSection?.let { sections[it] }?.takeIf { it.isNotEmpty() }
    val showWideSpotlight = isWide && (latestRelease != null || topTrackItems != null)
    if (showWideSpotlight) {
        item(key = "artist_wide_spotlight", contentType = "spotlight") {
            ArtistWideSpotlightSection(
                artistId = artistId,
                latestRelease = latestRelease,
                topTracksTitle = topTracksSection,
                topTrackItems = topTrackItems,
                topTracksBrowse = topTracksSection?.let { sectionBrowseIds[it] },
                currentSongId = currentSongId,
                isPlaying = isPlaying,
                onItemsVisible = onItemsVisible,
                onItemClick = onItemClick,
                onAlbumArtworkClick = onAlbumArtworkClick,
                onItemLongClick = onItemLongClick,
                songContainer = songContainer,
                onSectionClick = onSectionClick,
                onPlayItem = onPlayItem,
                isSongLiked = isSongLiked,
                onLikeSong = onLikeSong,
            )
        }
    }
    sections.forEach { (title, items) ->
        if (title == aboutBefore) about?.invoke(this)
        val handledInSpotlight = showWideSpotlight && ((title == "latest_release" && latestRelease != null) || title == topTracksSection)
        if (!handledInSpotlight && items.isNotEmpty() && title != "header") {
            val browseTarget = sectionBrowseIds[title]
            val browseId = browseTarget?.first
            val onBrowse = if (items.isVideoShelf(allowUntypedSongs = title in videoSections)) onVideoSectionClick else onSectionClick
            item(key = "section_$title", contentType = "section") {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(modifier = Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(top = 15.dp)) {
                        val sectionTitle =
                            when {
                                title == "latest_release" -> stringResource(Res.string.artist_latest_release)
                                title == topTracksSection -> stringResource(Res.string.top_tracks)
                                else -> title
                            }
                        SectionTitle(
                            title = sectionTitle,
                            modifier = Modifier.padding(horizontal = if (isWide) 24.dp else 16.dp),
                            seeAllLabel = stringResource(Res.string.see_all),
                            showSeeAllLabel = false,
                            onClick =
                                if (browseId != null && onBrowse != null) {
                                    { onBrowse(browseId, browseTarget.second, sectionTitle) }
                                } else {
                                    null
                                },
                            isWide = isWide || isMedium,
                        )
                        Spacer(Modifier.height(10.dp))

                        ArtistSectionContent(
                            sectionKey = "$artistId:$title",
                            items = items,
                            currentSongId = currentSongId,
                            isPlaying = isPlaying,
                            isLatestRelease = title == "latest_release",
                            songRows = if (title == topTracksSection) 5 else 4,
                            isTopTracks = title == topTracksSection,
                            isLibrary = title == librarySection,
                            isVideo = title in videoSections,
                            onItemsVisible = onItemsVisible,
                            continuationContent =
                                if (title in loadableSections && sectionContinuation != null) {
                                    { sectionContinuation(title) }
                                } else {
                                    null
                                },
                            onItemClick = { onItemClick(title, it) },
                            onVideoItemClick = { onVideoItemClick(title, it) },
                            onAlbumArtworkClick = onAlbumArtworkClick,
                            onItemLongClick = onItemLongClick,
                            songContainer = songContainer,
                            onPlayItem = onPlayItem,
                            isSongLiked = isSongLiked,
                            onLikeSong = onLikeSong,
                            isWide = isWide,
                            isMedium = isMedium,
                        )
                    }
                }
            }
        }
    }
    if (aboutBefore == null) about?.invoke(this)
}

@Composable
private fun artistMetadata(
    first: String?,
    second: String?,
): String =
    when {
        first.isNullOrBlank() -> second.orEmpty()
        second.isNullOrBlank() -> first
        else -> stringResource(Res.string.artist_metadata_pair, first, second)
    }

private fun heroControlsBottomPadding(compact: Boolean): Dp = if (compact) 18.dp else 24.dp

private val HeroTitleFadeDistance = 48.dp

private val HeroContentLift = 24.dp

@Composable
private fun ArtistHeader(
    artist: ArtistItem,
    isPlaceholder: Boolean,
    heroHeight: Dp,
    useCompactControls: Boolean,
    showInlineMenu: Boolean,
    isSubscribed: Boolean,
    subscribeSuccessCount: Int,
    showSubscribe: Boolean,
    onMenuClick: (() -> Unit)?,
    onTitleTop: (Float) -> Unit,
    onPlayAllClick: () -> Unit,
    onShuffleClick: () -> Unit,
    onMixClick: () -> Unit,
    onSubscribeClick: () -> Unit,
    onUnblockClick: (() -> Unit)?,
    artistLogoUrl: String? = null,
    scrollCollapseProgress: () -> Float = { 0f },
    contentAlpha: () -> Float = { 1f },
) {
    val isTv = LocalIsTv.current
    // The D-pad passes over disabled buttons, so on TV the faded hero stays reachable and scrolls back in on focus.
    val isHeroVisible by remember(contentAlpha, isTv) {
        derivedStateOf { isTv || contentAlpha() > 0f }
    }
    val actionsEnabled = !isPlaceholder && isHeroVisible
    val isLightSurface = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val heroTextColor = if (isLightSurface) MaterialTheme.colorScheme.onSurface else Color.White
    val heroSubColor = if (isLightSurface) MaterialTheme.colorScheme.onSurfaceVariant else Color.White.copy(alpha = 0.82f)
    val textShadow =
        if (isLightSurface) {
            null
        } else {
            Shadow(color = Color.Black.copy(alpha = 0.55f), offset = Offset(0f, 3f), blurRadius = 18f)
        }
    val heroTitleStyle =
        MaterialTheme.typography.displayMedium.copy(
            fontWeight = FontWeight(850),
            fontSize = if (useCompactControls) 40.sp else 54.sp,
            lineHeight = if (useCompactControls) 44.sp else 58.sp,
            letterSpacing = (-1).sp,
            shadow = textShadow,
        )

    Box(
        modifier = Modifier.fillMaxWidth().tvRevealWhole().heightIn(min = heroHeight),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = ContentMaxWidth)
                    .fillMaxWidth()
                    .padding(horizontal = if (useCompactControls) 16.dp else 32.dp)
                    .padding(top = if (useCompactControls) 56.dp else 72.dp, bottom = heroControlsBottomPadding(useCompactControls))
                    .graphicsLayer {
                        alpha = contentAlpha()
                        translationY = -(scrollCollapseProgress() * HeroContentLift.toPx())
                    }.focusProperties { canFocus = isHeroVisible }
                    .then(
                        if (!isHeroVisible) {
                            Modifier.clearAndSetSemantics { hideFromAccessibility() }
                        } else {
                            Modifier
                        },
                    ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val titleModifier = Modifier.onGloballyPositioned { onTitleTop(it.boundsInWindow().top) }
            val logoUrl = artistLogoUrl?.takeIf { !isLightSurface }
            var loadedLogoUrl by remember(logoUrl) { mutableStateOf<String?>(null) }
            val showLogo = logoUrl != null && loadedLogoUrl == logoUrl
            if (isPlaceholder && artist.title.isBlank()) {
                ArtistPlaceholderText(heroTitleStyle, titleModifier.loadingShimmer(), 0.45f)
            } else {
                Box(contentAlignment = Alignment.Center) {
                    if (!showLogo) {
                        Text(
                            text = artist.displayTitle,
                            modifier = titleModifier.then(if (isPlaceholder) Modifier.clearAndSetSemantics {} else Modifier),
                            style = heroTitleStyle,
                            color = heroTextColor,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (logoUrl != null) {
                        AsyncImage(
                            url = logoUrl,
                            contentDescription = artist.displayTitle.takeIf { showLogo && !isPlaceholder },
                            contentScale = ContentScale.Fit,
                            showPlaceholderBackground = false,
                            onImageLoaded = { loaded ->
                                loadedLogoUrl = if (loaded) logoUrl else null
                            },
                            modifier =
                                (if (showLogo) titleModifier else Modifier)
                                    .width(if (useCompactControls) 280.dp else 440.dp)
                                    .height(if (useCompactControls) 76.dp else 108.dp)
                                    .alpha(if (showLogo) 1f else 0f),
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            if (isPlaceholder) {
                ArtistPlaceholderText(MaterialTheme.typography.bodyLarge, Modifier.loadingShimmer(), 0.25f)
            } else {
                val subscriberText =
                    parseAudienceCount(artist.subscribers)?.withLabel { stringResource(Res.string.artist_subscriber_count, it) }
                val monthlyText =
                    artist.monthlyListeners?.let { monthlyAudienceText(it, stringResource(Res.string.monthly_audience_short)) }
                val audienceSummary = artistMetadata(subscriberText, monthlyText)
                if (audienceSummary.isNotBlank()) {
                    Text(
                        text = audienceSummary,
                        style = MaterialTheme.typography.bodyMedium.copy(shadow = textShadow),
                        color = heroSubColor,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            val isBlocked = BlockedContent.isArtistBlocked(artist.id)
            val pillContainer =
                if (isLightSurface) {
                    MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.85f)
                } else {
                    Color.White.copy(alpha = 0.16f)
                }
            val pillContent = if (isLightSurface) MaterialTheme.colorScheme.onSurface else Color.White
            val pillHeight = if (useCompactControls) 48.dp else 52.dp

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isBlocked) {
                    ArtistUnblockButton(
                        onClick = onUnblockClick ?: {},
                        horizontalPadding = 20.dp,
                        enabled = actionsEnabled && onUnblockClick != null,
                    )
                } else {
                    val pillPadding = if (useCompactControls) PaddingValues(horizontal = 12.dp) else ButtonDefaults.ContentPadding
                    val leadingToggleShapes = ButtonGroupDefaults.connectedLeadingButtonShapes().morphSafe()
                    val middleToggleShapes = ButtonGroupDefaults.connectedMiddleButtonShapes().morphSafe()
                    val trailingToggleShapes = ButtonGroupDefaults.connectedTrailingButtonShapes().morphSafe()
                    val leadingShapes =
                        ButtonDefaults.shapes(
                            shape = leadingToggleShapes.shape,
                            pressedShape = leadingToggleShapes.pressedShape,
                        )
                    val middleShapes =
                        ButtonDefaults.shapes(
                            shape = middleToggleShapes.shape,
                            pressedShape = middleToggleShapes.pressedShape,
                        )
                    val trailingShapes =
                        ButtonDefaults.shapes(
                            shape = trailingToggleShapes.shape,
                            pressedShape = trailingToggleShapes.pressedShape,
                        )
                    val subscribeLabel = stringResource(if (isSubscribed) Res.string.subscribed else Res.string.subscribe)
                    val playLabel = stringResource(Res.string.play)
                    val shuffleLabel = stringResource(Res.string.shuffle)
                    val radioLabel = stringResource(Res.string.radio)
                    val playShapes = if (showSubscribe) middleShapes else leadingShapes
                    val subscribeColors =
                        ButtonDefaults.filledTonalButtonColors(
                            containerColor = if (isSubscribed) MaterialTheme.colorScheme.primaryContainer else pillContainer,
                            contentColor = if (isSubscribed) MaterialTheme.colorScheme.onPrimaryContainer else pillContent,
                        )
                    val playColors =
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        )
                    val pillColors =
                        ButtonDefaults.filledTonalButtonColors(
                            containerColor = pillContainer,
                            contentColor = pillContent,
                        )
                    val subscribeIcon = if (isSubscribed) MetrolistIcons.Filled.Check else MetrolistIcons.Filled.Add

                    if (useCompactControls) {
                        // Phones get one row that always fits: the labeled actions share the free width
                        // and shuffle and radio stay icon-only, so nothing is pushed into an overflow menu.
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (showSubscribe) {
                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    FilledTonalButton(
                                        onClick = onSubscribeClick,
                                        enabled = actionsEnabled,
                                        modifier = Modifier.fillMaxWidth().height(pillHeight),
                                        contentPadding = pillPadding,
                                        shapes = leadingShapes,
                                        colors = subscribeColors,
                                    ) {
                                        ArtistPillLabel(subscribeIcon, subscribeLabel, FontWeight.SemiBold, fitWidth = true)
                                    }
                                    SubscribeConfetti(subscribeSuccessCount, Modifier.matchParentSize())
                                }
                            }
                            Button(
                                onClick = onPlayAllClick,
                                enabled = actionsEnabled,
                                modifier = Modifier.weight(1f).height(pillHeight),
                                contentPadding = pillPadding,
                                shapes = playShapes,
                                colors = playColors,
                            ) {
                                ArtistPillLabel(MetrolistIcons.Filled.PlayArrow, playLabel, FontWeight.Bold, fitWidth = true)
                            }
                            FilledTonalButton(
                                onClick = onShuffleClick,
                                enabled = actionsEnabled,
                                modifier = Modifier.size(pillHeight),
                                contentPadding = PaddingValues(0.dp),
                                shapes = middleShapes,
                                colors = pillColors,
                            ) {
                                Icon(
                                    imageVector = MetrolistIcons.Rounded.Shuffle,
                                    contentDescription = shuffleLabel,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            FilledTonalButton(
                                onClick = onMixClick,
                                enabled = actionsEnabled,
                                modifier = Modifier.size(pillHeight),
                                contentPadding = PaddingValues(0.dp),
                                shapes = trailingShapes,
                                colors = pillColors,
                            ) {
                                Icon(
                                    imageVector = MetrolistIcons.Outlined.Radio,
                                    contentDescription = radioLabel,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                    } else {
                        ButtonGroup(
                            overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
                            modifier = Modifier.weight(1f, fill = false).measureAtLookaheadSize(),
                            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (showSubscribe) {
                                customItem(
                                    buttonGroupContent = {
                                        val interactionSource = remember { MutableInteractionSource() }
                                        Box(contentAlignment = Alignment.Center) {
                                            FilledTonalButton(
                                                onClick = onSubscribeClick,
                                                enabled = actionsEnabled,
                                                interactionSource = interactionSource,
                                                modifier = Modifier.animateWidth(interactionSource).height(pillHeight),
                                                contentPadding = pillPadding,
                                                shapes = leadingShapes,
                                                colors = subscribeColors,
                                            ) {
                                                ArtistPillLabel(subscribeIcon, subscribeLabel, FontWeight.SemiBold)
                                            }
                                            SubscribeConfetti(subscribeSuccessCount, Modifier.matchParentSize())
                                        }
                                    },
                                    menuContent = {
                                        DropdownMenuItem(
                                            text = { Text(subscribeLabel) },
                                            onClick = onSubscribeClick,
                                            enabled = actionsEnabled,
                                        )
                                    },
                                )
                            }

                            customItem(
                                buttonGroupContent = {
                                    val interactionSource = remember { MutableInteractionSource() }
                                    Button(
                                        onClick = onPlayAllClick,
                                        enabled = actionsEnabled,
                                        interactionSource = interactionSource,
                                        modifier = Modifier.animateWidth(interactionSource).height(pillHeight),
                                        contentPadding = pillPadding,
                                        shapes = playShapes,
                                        colors = playColors,
                                    ) {
                                        ArtistPillLabel(MetrolistIcons.Filled.PlayArrow, playLabel, FontWeight.Bold)
                                    }
                                },
                                menuContent = {
                                    DropdownMenuItem(
                                        text = { Text(playLabel) },
                                        onClick = onPlayAllClick,
                                        enabled = actionsEnabled,
                                    )
                                },
                            )

                            customItem(
                                buttonGroupContent = {
                                    val interactionSource = remember { MutableInteractionSource() }
                                    FilledTonalButton(
                                        onClick = onShuffleClick,
                                        enabled = actionsEnabled,
                                        interactionSource = interactionSource,
                                        modifier = Modifier.animateWidth(interactionSource).height(pillHeight),
                                        contentPadding = pillPadding,
                                        shapes = middleShapes,
                                        colors = pillColors,
                                    ) {
                                        ArtistPillLabel(MetrolistIcons.Rounded.Shuffle, shuffleLabel, FontWeight.SemiBold)
                                    }
                                },
                                menuContent = {
                                    DropdownMenuItem(
                                        text = { Text(shuffleLabel) },
                                        onClick = onShuffleClick,
                                        enabled = actionsEnabled,
                                    )
                                },
                            )

                            customItem(
                                buttonGroupContent = {
                                    val interactionSource = remember { MutableInteractionSource() }
                                    FilledTonalButton(
                                        onClick = onMixClick,
                                        enabled = actionsEnabled,
                                        interactionSource = interactionSource,
                                        modifier = Modifier.animateWidth(interactionSource).height(pillHeight),
                                        contentPadding = pillPadding,
                                        shapes = trailingShapes,
                                        colors = pillColors,
                                    ) {
                                        ArtistPillLabel(MetrolistIcons.Outlined.Radio, radioLabel, FontWeight.SemiBold)
                                    }
                                },
                                menuContent = {
                                    DropdownMenuItem(
                                        text = { Text(radioLabel) },
                                        onClick = onMixClick,
                                        enabled = actionsEnabled,
                                    )
                                },
                            )
                        }
                    }
                }

                if (showInlineMenu && onMenuClick != null) {
                    FilledTonalIconButton(
                        onClick = onMenuClick,
                        enabled = isHeroVisible,
                        modifier = Modifier.size(pillHeight).navigationPopupSource(),
                        shape = CircleShape,
                        colors =
                            IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = pillContainer,
                                contentColor = pillContent,
                            ),
                    ) {
                        Icon(
                            imageVector = MetrolistIcons.Default.MoreVert,
                            contentDescription = stringResource(Res.string.artist_actions),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

// Longer than the image loader's 200 ms crossfade.
private val PhotoFadeInDuration = 300.milliseconds

@Composable
private fun ArtistHeaderImage(
    imageUrl: String?,
    square: Boolean,
    isWide: Boolean,
    headerVideoLayer: (@Composable (Modifier) -> Unit)?,
    modifier: Modifier,
) {
    val resolvedImageUrl = remember(imageUrl) { imageUrl?.let(::highResolutionArtworkUrl) }
    var currentUrl by remember { mutableStateOf(resolvedImageUrl) }
    var previousUrl by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(resolvedImageUrl) {
        if (resolvedImageUrl != currentUrl) {
            previousUrl = currentUrl
            currentUrl = resolvedImageUrl
        }
    }

    val imageAlignment =
        when {
            square -> Alignment.Center
            isWide -> BiasAlignment(0f, -0.35f)
            else -> BiasAlignment(0f, -0.65f)
        }
    val surface = MaterialTheme.colorScheme.surface
    // The square photo covers the whole header, so once it has faded in the blur below it is never seen.
    var photoLoaded by remember(currentUrl) { mutableStateOf(false) }
    val backdropCovered by produceState(false, square, photoLoaded) {
        value = false
        if (square && photoLoaded) {
            delay(PhotoFadeInDuration)
            value = true
        }
    }
    Box(modifier) {
        if (headerVideoLayer != null) {
            AsyncImage(
                url = currentUrl,
                previewUrl = previousUrl,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                alignment = imageAlignment,
            )
            headerVideoLayer.invoke(Modifier.fillMaxSize())
            if (isWide) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0f to surface.copy(alpha = 0.75f),
                                0.10f to Color.Transparent,
                                0.90f to Color.Transparent,
                                1f to surface.copy(alpha = 0.75f),
                            ),
                        ),
                )
            }
        } else {
            if (!backdropCovered) {
                BlurredArtworkBackground(
                    url = currentUrl,
                    modifier = Modifier.fillMaxSize(),
                    blurRadiusPx = with(LocalDensity.current) { 48.dp.toPx() },
                    verticalBias = if (isWide) -0.35f else -0.65f,
                )
            }
            Box(
                modifier =
                    Modifier
                        .align(Alignment.Center)
                        .widthIn(max = ContentMaxWidth)
                        .fillMaxHeight()
                        .then(if (square) Modifier else Modifier.bannerEdgeMask()),
            ) {
                AsyncImage(
                    url = currentUrl,
                    previewUrl = previousUrl,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    alignment = imageAlignment,
                    onImageLoaded = { photoLoaded = it },
                )
            }
        }
        if (!square && !isWide) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0f to Color.Black.copy(alpha = 0.6f),
                            0.15f to Color.Transparent,
                            0.85f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.6f),
                        ),
                    ),
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    if (square) {
                        // Blend the lower third into surface so overlaid hero text and pills remain legible.
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.25f),
                            0.20f to Color.Transparent,
                            0.56f to surface.copy(alpha = 0.28f),
                            0.80f to surface.copy(alpha = 0.80f),
                            1f to surface,
                        )
                    } else if (isWide) {
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.25f),
                            0.22f to Color.Transparent,
                            0.60f to surface.copy(alpha = 0.28f),
                            0.82f to surface.copy(alpha = 0.80f),
                            1f to surface,
                        )
                    } else {
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.25f),
                            0.3f to Color.Transparent,
                            0.6f to surface.copy(alpha = 0.5f),
                            0.85f to surface.copy(alpha = 0.88f),
                            1f to surface,
                        )
                    },
                ),
        )
    }
}

private fun Modifier.bannerEdgeMask(): Modifier =
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        .drawWithCache {
            val edgeMask =
                Brush.horizontalGradient(
                    0f to Color.Black,
                    0.12f to Color.Transparent,
                    0.88f to Color.Transparent,
                    1f to Color.Black,
                )
            onDrawWithContent {
                drawContent()
                drawRect(brush = edgeMask, blendMode = BlendMode.DstOut)
            }
        }

@Composable
private fun ArtistPillLabel(
    icon: ImageVector,
    label: String,
    fontWeight: FontWeight,
    fitWidth: Boolean = false,
) {
    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(20.dp))
    Spacer(Modifier.width(6.dp))
    Text(
        label,
        fontSize = 16.sp,
        fontWeight = fontWeight,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        autoSize = if (fitWidth) TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 16.sp) else null,
    )
}

@Composable
private fun ArtistUnblockButton(
    onClick: () -> Unit,
    horizontalPadding: Dp,
    enabled: Boolean = true,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.height(48.dp),
        contentPadding = PaddingValues(horizontal = horizontalPadding),
        shapes = ButtonDefaults.shapes(),
    ) {
        Icon(MetrolistIcons.Filled.Remove, null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.unblock), fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun ArtistSectionContent(
    sectionKey: String,
    items: List<YTItem>,
    currentSongId: String?,
    isPlaying: Boolean,
    isLatestRelease: Boolean,
    songRows: Int,
    isTopTracks: Boolean,
    isLibrary: Boolean,
    isVideo: Boolean,
    onItemsVisible: ((List<YTItem>) -> Unit)?,
    continuationContent: (@Composable () -> Unit)?,
    onItemClick: (YTItem) -> Unit,
    onVideoItemClick: (YTItem) -> Unit = onItemClick,
    onAlbumArtworkClick: ((AlbumItem, String) -> Unit)? = null,
    onItemLongClick: (YTItem) -> Unit,
    songContainer: @Composable (SongItem, @Composable () -> Unit) -> Unit,
    onPlayItem: ((YTItem) -> Unit)?,
    isSongLiked: ((String) -> Boolean)?,
    onLikeSong: ((SongItem) -> Unit)?,
    isWide: Boolean,
    isMedium: Boolean,
) {
    val isSpacious = isWide || isMedium
    val horizontalPadding = if (isWide) 24.dp else 16.dp
    val showReleaseType =
        remember(items) {
            items
                .filterIsInstance<AlbumItem>()
                .mapNotNull { it.type }
                .distinct()
                .size > 1
        }
    val isVideoShelf = remember(items, isVideo) { items.isVideoShelf(allowUntypedSongs = isVideo) }
    val isSongShelf = remember(items) { items.all { it is SongItem } }
    val release = (items.singleOrNull() as? AlbumItem)?.takeIf { isLatestRelease }
    if (release != null) {
        val menuLabel = stringResource(Res.string.more_options)
        val imageSize = if (isSpacious) 180.dp else 135.dp
        val token = "artist:$sectionKey:0"
        val artworkSource =
            AlbumArtworkSource(release, token) {
                onAlbumArtworkClick?.invoke(release, token) ?: onItemClick(release)
            }
        Surface(
            modifier = if (isWide) Modifier.padding(horizontal = 24.dp).fillMaxWidth() else artistCardModifier(false),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .navigationPageSource(token)
                        .artworkMenuActions({ onItemLongClick(release) }, menuLabel)
                        .tvRowActions()
                        .combinedClickable(
                            onClick = {
                                artworkSource.select()
                            },
                            onLongClick = { onItemLongClick(release) },
                            onLongClickLabel = menuLabel,
                        ).padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AsyncImage(
                    release.thumbnail.orEmpty(),
                    modifier = artworkSource.modifier(12.dp).size(imageSize),
                    contentScale = ContentScale.Crop,
                )
                Column(Modifier.height(imageSize).weight(1f)) {
                    Text(
                        release.title,
                        style = if (isSpacious) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (AlbumLikeState.isLikedAsState(release.id)) LikedBadge()
                        if (release.isExplicit) ExplicitBadge()
                        listOfNotNull(release.type, release.year).joinToString(" • ").takeIf(String::isNotBlank)?.let {
                            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (isWide) Arrangement.Start else Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (onPlayItem != null) {
                            Button(onClick = { onPlayItem(release) }, shapes = ButtonDefaults.shapes()) {
                                Icon(MetrolistIcons.Filled.PlayArrow, null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(Res.string.play))
                            }
                        }
                    }
                }
            }
        }
    } else if (isVideoShelf) {
        VideoShelf(
            items = items,
            onItemClick = onVideoItemClick,
            onItemLongClick = onItemLongClick,
            isWide = isSpacious,
            contentPadding = PaddingValues(horizontal = horizontalPadding),
            currentSongId = rememberUpdatedState(currentSongId),
            isPlaying = rememberUpdatedState(isPlaying),
            onItemsVisible = onItemsVisible,
            continuationContent = continuationContent,
        )
    } else if (isLibrary) {
        val carouselState = rememberCarouselState { items.size + if (continuationContent != null) 1 else 0 }
        // Material 3 1.13 defaults to one item per fling; keep capped momentum with snapping.
        val carouselFling = rememberGalleryFlingBehavior(CarouselDefaults.multiBrowseFlingBehavior(carouselState))
        HorizontalMultiBrowseCarousel(
            state = carouselState,
            flingBehavior = carouselFling,
            preferredItemWidth = CarouselItemSize,
            itemSpacing = CarouselItemSpacing,
            contentPadding = PaddingValues(0.dp),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding)
                    .clip(RoundedCornerShape(CarouselItemCornerRadius))
                    .carouselScroll(carouselState, carouselFling),
        ) { index ->
            if (index == items.size) {
                Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    continuationContent?.invoke()
                }
            } else {
                val item = items[index]
                if (item is SongItem) {
                    LaunchedEffect(item.id, item.duration) { onItemsVisible?.invoke(listOf(item)) }
                }
                YTGridItem(
                    item = item,
                    modifier = Modifier.tvCarouselItem(carouselState, index, carouselItemDrawInfo),
                    onClick = { onItemClick(item) },
                    onLongClick = { onItemLongClick(item) },
                    fillWidth = true,
                    squareArtwork = true,
                    artworkModifier = Modifier.maskClip(carouselArtworkShape(item)),
                    carouselItemDrawInfo = carouselItemDrawInfo,
                    isCurrent = item.id == currentSongId,
                    isPlaying = isPlaying && item.id == currentSongId,
                    clickableMetadata = isSpacious,
                )
            }
        }
    } else if (!isVideo && isSongShelf) {
        if (isTopTracks) {
            Column(Modifier.fillMaxWidth().padding(horizontal = horizontalPadding)) {
                ArtistSongRows(
                    songs = remember(items) { items.take(5) },
                    isWide = isWide,
                    isSpacious = isSpacious,
                    currentSongId = currentSongId,
                    isPlaying = isPlaying,
                    onItemsVisible = onItemsVisible,
                    onItemClick = onItemClick,
                    onItemLongClick = onItemLongClick,
                    songContainer = songContainer,
                    isSongLiked = isSongLiked,
                    onLikeSong = onLikeSong,
                )
            }
        } else {
            val pages = remember(items, songRows) { items.chunked(songRows) }
            val pagerState = rememberPagerState { pages.size + if (continuationContent != null) 1 else 0 }
            val flingBehavior = PagerDefaults.flingBehavior(pagerState)
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.heightIn(min = 56.dp * songRows).carouselScroll(pagerState, flingBehavior),
                contentPadding = PaddingValues(horizontal = horizontalPadding),
                pageSpacing = if (isWide) horizontalPadding else 8.dp,
                flingBehavior = flingBehavior,
                verticalAlignment = Alignment.Top,
            ) { page ->
                if (page == pages.size) {
                    Box(Modifier.fillMaxWidth().height(56.dp * songRows), contentAlignment = Alignment.Center) {
                        continuationContent?.invoke()
                    }
                } else {
                    ArtistSongRows(
                        songs = pages[page],
                        isWide = isWide,
                        isSpacious = isSpacious,
                        currentSongId = currentSongId,
                        isPlaying = isPlaying,
                        onItemsVisible = onItemsVisible,
                        onItemClick = onItemClick,
                        onItemLongClick = onItemLongClick,
                        songContainer = songContainer,
                        isSongLiked = isSongLiked,
                        onLikeSong = onLikeSong,
                    )
                }
            }
        }
    } else {
        val imageSize =
            if (isVideo) {
                if (isSpacious) 320.dp else 280.dp
            } else {
                CarouselItemSize
            }
        val carouselState = rememberCarouselState { items.size + if (continuationContent != null) 1 else 0 }
        // Material 3 1.13 defaults to one item per fling; keep capped momentum with snapping.
        val carouselFling = rememberGalleryFlingBehavior(CarouselDefaults.multiBrowseFlingBehavior(carouselState))
        HorizontalMultiBrowseCarousel(
            state = carouselState,
            flingBehavior = carouselFling,
            preferredItemWidth = imageSize,
            itemSpacing = if (isVideo) 12.dp else CarouselItemSpacing,
            contentPadding = PaddingValues(0.dp),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding)
                    .clip(RoundedCornerShape(CarouselItemCornerRadius))
                    .carouselScroll(carouselState, carouselFling),
        ) { index ->
            if (index == items.size) {
                Box(Modifier.fillMaxWidth().height(imageSize), contentAlignment = Alignment.Center) {
                    continuationContent?.invoke()
                }
            } else {
                val item = items[index]
                if (item is SongItem) {
                    LaunchedEffect(item.id, item.duration) { onItemsVisible?.invoke(listOf(item)) }
                }
                val token = "artist:$sectionKey:$index"
                val artworkSource =
                    (item as? AlbumItem)?.let { album ->
                        AlbumArtworkSource(album, token) { onAlbumArtworkClick?.invoke(album, token) ?: onItemClick(album) }
                    }
                Box(Modifier.fillMaxWidth().tvCarouselItem(carouselState, index, carouselItemDrawInfo)) {
                    YTGridItem(
                        item = item,
                        onClick = {
                            if (artworkSource != null) artworkSource.select() else onItemClick(item)
                        },
                        artwork = artworkSource,
                        onLongClick = { onItemLongClick(item) },
                        onShowMenu = onItemLongClick.takeIf { item is AlbumItem },
                        imageSize = imageSize,
                        fillWidth = true,
                        squareArtwork = true,
                        artworkModifier = Modifier.maskClip(carouselArtworkShape(item)),
                        carouselItemDrawInfo = carouselItemDrawInfo,
                        contentPadding = 0.dp,
                        isCurrent = item is SongItem && item.id == currentSongId,
                        isPlaying = isPlaying && item.id == currentSongId,
                        subtitleOverride =
                            when (item) {
                                is AlbumItem -> {
                                    listOfNotNull(
                                        item.type.takeIf { showReleaseType },
                                        item.year,
                                        item.songCount?.takeIf { it > 1 }?.let { pluralStringResource(Res.plurals.song_count, it, it) },
                                    ).joinToString(" • ")
                                }

                                is PlaylistItem -> {
                                    val count = item.songCount?.substringBefore(' ')?.toIntOrNull()
                                    when {
                                        count == null -> item.songCount.orEmpty()
                                        count > 1 -> pluralStringResource(Res.plurals.song_count, count, count)
                                        else -> ""
                                    }
                                }

                                else -> {
                                    null
                                }
                            },
                        clickableMetadata = isSpacious,
                    )
                }
            }
        }
    }
}

@Composable
private fun ArtistWideSpotlightSection(
    artistId: String,
    latestRelease: AlbumItem?,
    topTracksTitle: String?,
    topTrackItems: List<YTItem>?,
    topTracksBrowse: Pair<String?, String?>?,
    currentSongId: String?,
    isPlaying: Boolean,
    onItemsVisible: ((List<YTItem>) -> Unit)?,
    onItemClick: (String, YTItem) -> Unit,
    onAlbumArtworkClick: ((AlbumItem, String) -> Unit)?,
    onItemLongClick: (YTItem) -> Unit,
    songContainer: @Composable (SongItem, @Composable () -> Unit) -> Unit,
    onSectionClick: ((String, String?, String) -> Unit)?,
    onPlayItem: ((YTItem) -> Unit)?,
    isSongLiked: ((String) -> Boolean)?,
    onLikeSong: ((SongItem) -> Unit)?,
) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            modifier =
                Modifier
                    .widthIn(max = ContentMaxWidth)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (latestRelease != null) {
                Column(
                    modifier =
                        if (topTrackItems != null) {
                            Modifier.width(300.dp)
                        } else {
                            Modifier.fillMaxWidth()
                        },
                ) {
                    SectionTitle(
                        title = stringResource(Res.string.artist_latest_release),
                        isWide = true,
                    )
                    Spacer(Modifier.height(12.dp))
                    val menuLabel = stringResource(Res.string.more_options)
                    val token = "artist:$artistId:latest_release:0"
                    val artworkSource =
                        AlbumArtworkSource(latestRelease, token) {
                            onAlbumArtworkClick?.invoke(latestRelease, token) ?: onItemClick("latest_release", latestRelease)
                        }
                    val imageSize = 144.dp
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .navigationPageSource(token)
                                .artworkMenuActions({ onItemLongClick(latestRelease) }, menuLabel)
                                .tvRowActions()
                                .combinedClickable(
                                    onClick = { artworkSource.select() },
                                    onLongClick = { onItemLongClick(latestRelease) },
                                    onLongClickLabel = menuLabel,
                                ).padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AsyncImage(
                            latestRelease.thumbnail.orEmpty(),
                            modifier = artworkSource.modifier(12.dp).size(imageSize),
                            contentScale = ContentScale.Crop,
                        )
                        Column(
                            modifier = Modifier.height(imageSize).weight(1f),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                val meta = artistMetadata(latestRelease.type, latestRelease.year)
                                val isLiked = AlbumLikeState.isLikedAsState(latestRelease.id)
                                if (isLiked || latestRelease.isExplicit || meta.isNotBlank()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        if (isLiked) LikedBadge()
                                        if (latestRelease.isExplicit) ExplicitBadge()
                                        Text(
                                            text = meta,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Text(
                                    text = latestRelease.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (onPlayItem != null) {
                                FilledTonalIconButton(
                                    onClick = { onPlayItem(latestRelease) },
                                    modifier = Modifier.size(36.dp),
                                    shape = CircleShape,
                                ) {
                                    Icon(
                                        imageVector = MetrolistIcons.Filled.PlayArrow,
                                        contentDescription = stringResource(Res.string.play),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (topTrackItems != null && topTracksTitle != null) {
                val displaySongs = remember(topTrackItems) { topTrackItems.filterIsInstance<SongItem>().take(8) }
                LaunchedEffect(displaySongs) { onItemsVisible?.invoke(displaySongs) }
                val topTitle = stringResource(Res.string.top_tracks)
                val browseId = topTracksBrowse?.first
                Column(modifier = Modifier.weight(1f)) {
                    SectionTitle(
                        title = topTitle,
                        seeAllLabel = stringResource(Res.string.see_all),
                        showSeeAllLabel = false,
                        onClick =
                            if (browseId != null && onSectionClick != null) {
                                { onSectionClick(browseId, topTracksBrowse.second, topTitle) }
                            } else {
                                null
                            },
                        isWide = true,
                    )
                    Spacer(Modifier.height(10.dp))
                    val splitIndex = (displaySongs.size + 1) / 2
                    val leftSongs = displaySongs.take(splitIndex)
                    val rightSongs = displaySongs.drop(splitIndex)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        ArtistCompactSongColumn(
                            songs = leftSongs,
                            currentSongId = currentSongId,
                            isPlaying = isPlaying,
                            isSongLiked = isSongLiked,
                            onLikeSong = onLikeSong,
                            onSongClick = { onItemClick(topTracksTitle, it) },
                            onSongMenu = onItemLongClick,
                            songContainer = songContainer,
                            modifier = Modifier.weight(1f),
                        )
                        if (rightSongs.isNotEmpty()) {
                            ArtistCompactSongColumn(
                                songs = rightSongs,
                                currentSongId = currentSongId,
                                isPlaying = isPlaying,
                                isSongLiked = isSongLiked,
                                onLikeSong = onLikeSong,
                                onSongClick = { onItemClick(topTracksTitle, it) },
                                onSongMenu = onItemLongClick,
                                songContainer = songContainer,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistCompactSongColumn(
    songs: List<SongItem>,
    currentSongId: String?,
    isPlaying: Boolean,
    isSongLiked: ((String) -> Boolean)?,
    onLikeSong: ((SongItem) -> Unit)?,
    onSongClick: (SongItem) -> Unit,
    onSongMenu: (SongItem) -> Unit,
    songContainer: @Composable (SongItem, @Composable () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        for ((index, song) in songs.withIndex()) {
            key(song.id, index) {
                val isCurrent = song.id == currentSongId
                val isSongPlaying = isPlaying && isCurrent
                val isLiked = isSongLiked?.invoke(song.id) == true
                val row: @Composable () -> Unit = {
                    val colors = animateCurrentSongColors(isCurrent)
                    val artworkShape = animatedCurrentSongArtworkShape(isCurrent, RoundedCornerShape(6.dp))
                    val artworkRotation = rememberCurrentSongArtworkRotation(isCurrent, isSongPlaying)
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 54.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.container)
                                .currentSongSemantics(isCurrent, isSongPlaying)
                                .tvRowActions()
                                .clickable { onSongClick(song) }
                                .onSecondaryClick { onSongMenu(song) }
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .squareArtworkSlot(44.dp, if (isCurrent) 1f else song.previewAspectRatio)
                                .turn { artworkRotation.value }
                                .clip(artworkShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .graphicsLayer { rotationZ = -artworkRotation.value },
                            ) {
                                AsyncImage(
                                    url = song.previewThumbnailUrl,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            ListItemTitle(
                                text = song.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.content,
                                modifier = Modifier.fillMaxWidth(),
                                maxLines = if (Settings.shared.multilineSongTitles) 3 else 1,
                            )
                            val subtitle =
                                artistMetadata(
                                    song.album?.name?.takeIf(String::isNotBlank)
                                        ?: song.artists.displayNames().takeIf(String::isNotBlank),
                                    song.playCountText?.withoutPlaybackCountLabel()?.takeIf(String::isNotBlank)
                                        ?: song.duration?.let { formatDuration(it * 1000) },
                                )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ItemStatusBadges(song)
                                if (subtitle.isNotBlank()) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.subtitle,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (onLikeSong != null) {
                            IconButton(
                                onClick = { onLikeSong(song) },
                                modifier = Modifier.size(34.dp),
                                shapes = IconButtonDefaults.shapes(),
                            ) {
                                Icon(
                                    imageVector = if (isLiked) MetrolistIcons.Filled.Favorite else MetrolistIcons.Outlined.FavoriteBorder,
                                    contentDescription = stringResource(if (isLiked) Res.string.unlike else Res.string.action_like),
                                    tint =
                                        if (isCurrent) {
                                            colors.content
                                        } else if (isLiked) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        IconButton(
                            onClick = { onSongMenu(song) },
                            modifier = Modifier.size(34.dp).navigationPopupSource(),
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(
                                imageVector = MetrolistIcons.Default.MoreVert,
                                contentDescription = stringResource(Res.string.artist_actions),
                                tint = colors.subtitle,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                songContainer(song, row)
                if (index < songs.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 62.dp, end = 6.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ArtistSongRows(
    songs: List<YTItem>,
    isWide: Boolean,
    isSpacious: Boolean,
    currentSongId: String?,
    isPlaying: Boolean,
    onItemsVisible: ((List<YTItem>) -> Unit)?,
    onItemClick: (YTItem) -> Unit,
    onItemLongClick: (YTItem) -> Unit,
    songContainer: @Composable (SongItem, @Composable () -> Unit) -> Unit,
    isSongLiked: ((String) -> Boolean)?,
    onLikeSong: ((SongItem) -> Unit)?,
) {
    LaunchedEffect(songs) { onItemsVisible?.invoke(songs) }
    Column {
        songs.forEachIndexed { index, item ->
            key(item.id, index) {
                val song = item as? SongItem
                val row: @Composable () -> Unit = {
                    if (isWide && song != null) {
                        ArtistSongListItem(
                            song = song,
                            isCurrent = song.id == currentSongId,
                            isPlaying = isPlaying && song.id == currentSongId,
                            isLiked = isSongLiked?.invoke(song.id) == true,
                            onClick = { onItemClick(song) },
                            onLikeClick = onLikeSong?.let { onLike -> { onLike(song) } },
                            onMenuClick = { onItemLongClick(song) },
                        )
                    } else {
                        YTListItem(
                            item = item,
                            onClick = { onItemClick(item) },
                            onShowMenu = { onItemLongClick(item) },
                            clickableMetadata = isSpacious,
                            compactSongSubtitle = true,
                            isCurrent = item.id == currentSongId,
                            isPlaying = isPlaying && item.id == currentSongId,
                        )
                    }
                }
                if (song != null) songContainer(song, row) else row()
            }
        }
    }
}

@Composable
private fun ArtistSongListItem(
    song: SongItem,
    isCurrent: Boolean,
    isPlaying: Boolean,
    isLiked: Boolean,
    onClick: () -> Unit,
    onLikeClick: (() -> Unit)?,
    onMenuClick: () -> Unit,
) {
    val colors = animateCurrentSongColors(isCurrent)
    val contentColor = colors.content
    val subtitleColor = colors.subtitle
    val artworkShape = animatedCurrentSongArtworkShape(isCurrent, RoundedCornerShape(4.dp))
    val artworkRotation = rememberCurrentSongArtworkRotation(isCurrent, isPlaying)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(if (isCurrent) CircleShape else RoundedCornerShape(8.dp))
                .background(colors.container)
                .currentSongSemantics(isCurrent, isPlaying)
                .tvRowActions()
                .clickable(onClick = onClick)
                .onSecondaryClick(onMenuClick)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .squareArtworkSlot(40.dp, if (isCurrent) 1f else song.previewAspectRatio)
                .turn { artworkRotation.value }
                .clip(artworkShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { rotationZ = -artworkRotation.value },
            ) {
                AsyncImage(url = song.previewThumbnailUrl, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        Spacer(Modifier.width(16.dp))
        ListItemTitle(
            text = song.title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            modifier = Modifier.weight(1f),
            maxLines = if (Settings.shared.multilineSongTitles) 3 else 1,
        )
        Row(
            modifier = Modifier.weight(0.7f).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ItemStatusBadges(song)
            Text(
                text =
                    listOfNotNull(
                        song.artists.displayNames(),
                        song.duration?.let { formatDuration(it * 1000) },
                    ).joinToString(" • "),
                style = MaterialTheme.typography.bodyMedium,
                color = subtitleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FittingText(
            text = song.playCountText.orEmpty(),
            compactText = song.playCountText?.withoutPlaybackCountLabel().orEmpty(),
            modifier = Modifier.weight(0.4f).padding(horizontal = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = subtitleColor,
        )
        Text(
            text = song.album?.name.orEmpty(),
            modifier = Modifier.weight(0.8f).padding(horizontal = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = subtitleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (onLikeClick != null) {
            IconButton(onClick = onLikeClick, modifier = Modifier.size(48.dp), shapes = IconButtonDefaults.shapes()) {
                Icon(
                    imageVector = if (isLiked) MetrolistIcons.Filled.Favorite else MetrolistIcons.Outlined.FavoriteBorder,
                    contentDescription = stringResource(if (isLiked) Res.string.unlike else Res.string.action_like),
                    tint =
                        if (isCurrent) {
                            contentColor
                        } else if (isLiked) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        IconButton(onClick = onMenuClick, modifier = Modifier.size(48.dp).navigationPopupSource(), shapes = IconButtonDefaults.shapes()) {
            Icon(
                MetrolistIcons.Default.MoreVert,
                stringResource(Res.string.artist_actions),
                tint = subtitleColor,
            )
        }
    }
}

private fun artistCardModifier(isWide: Boolean): Modifier =
    if (isWide) {
        Modifier.fillMaxWidth().padding(horizontal = 24.dp)
    } else {
        Modifier.fillMaxWidth().padding(horizontal = 16.dp)
    }

@Composable
private fun ArtistAboutCard(
    artist: ArtistItem,
    description: String?,
    imageUrl: String?,
    isWide: Boolean,
    descriptionLines: Int,
    onClick: () -> Unit,
) {
    val navigating = isNavTransitionRunning()
    var displayedUrl by remember(artist.id) { mutableStateOf(imageUrl) }
    LaunchedEffect(imageUrl, navigating) {
        if (!navigating) displayedUrl = imageUrl
    }
    val photoUrl = displayedUrl
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(modifier = Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(top = 15.dp)) {
            SectionTitle(
                title = stringResource(Res.string.artist_about_title),
                modifier = Modifier.padding(horizontal = if (isWide) 24.dp else 16.dp),
                isWide = isWide,
            )
            Spacer(Modifier.height(10.dp))
            Surface(
                onClick = onClick,
                modifier = artistCardModifier(isWide).navigationPageSource(),
                shape = RoundedCornerShape(28.dp),
                color = if (photoUrl.isNullOrBlank()) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent,
            ) {
                Box(contentAlignment = Alignment.BottomStart) {
                    if (!photoUrl.isNullOrBlank()) {
                        val gradient by navGradientStrength(settled = 1f)
                        ArtistAboutPhoto(
                            url = photoUrl,
                            gradient = { gradient },
                            modifier = Modifier.artistPhotoNavTransition(photoUrl, RoundedCornerShape(28.dp)).fillMaxWidth().height(420.dp),
                            alignment = BiasAlignment(0f, -0.44f),
                        )
                    }
                    Row(
                        modifier = Modifier.artistPhotoNavOverlayContent().fillMaxWidth().padding(horizontal = 28.dp, vertical = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        ArtistAboutCardText(artist, description, descriptionLines, Modifier.weight(1f))
                        Icon(
                            MetrolistIcons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.padding(bottom = 2.dp).size(28.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistAboutCardText(
    artist: ArtistItem,
    description: String?,
    descriptionLines: Int,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            artist.displayTitle,
            style = MaterialTheme.typography.headlineMediumEmphasized,
            fontSize = 30.sp,
            lineHeight = 33.sp,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val monthlyAudience =
            artist.monthlyListeners
                ?.let { monthlyAudienceText(it, stringResource(Res.string.monthly_audience_short)) }
        if (monthlyAudience != null) {
            Text(monthlyAudience, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        }
        if (!description.isNullOrBlank()) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = descriptionLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
