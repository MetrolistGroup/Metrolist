@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.screens

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.FilledTonalToggleButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.carousel.CarouselDefaults
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.shared.constants.CarouselItemCornerRadius
import com.metrolist.shared.constants.CarouselItemSize
import com.metrolist.shared.constants.CarouselItemSpacing
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_like
import com.metrolist.shared.generated.resources.album_type
import com.metrolist.shared.generated.resources.artist_about_title
import com.metrolist.shared.generated.resources.artist_actions
import com.metrolist.shared.generated.resources.artist_latest_release
import com.metrolist.shared.generated.resources.artist_play_all
import com.metrolist.shared.generated.resources.artist_refresh
import com.metrolist.shared.generated.resources.artist_subscriber_count
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.downloaded
import com.metrolist.shared.generated.resources.error_occurred
import com.metrolist.shared.generated.resources.error_unknown
import com.metrolist.shared.generated.resources.loading
import com.metrolist.shared.generated.resources.monthly_audience_short
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.radio
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.saved_to_library
import com.metrolist.shared.generated.resources.see_all
import com.metrolist.shared.generated.resources.show_less
import com.metrolist.shared.generated.resources.show_more
import com.metrolist.shared.generated.resources.shuffle
import com.metrolist.shared.generated.resources.song_count
import com.metrolist.shared.generated.resources.songs
import com.metrolist.shared.generated.resources.subscribe
import com.metrolist.shared.generated.resources.subscribed
import com.metrolist.shared.generated.resources.top_tracks
import com.metrolist.shared.generated.resources.unblock
import com.metrolist.shared.generated.resources.unlike
import com.metrolist.shared.generated.resources.wrapped_flex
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
import com.metrolist.shared.settings.displayName
import com.metrolist.shared.settings.displayTitle
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.components.BlurredArtworkBackground
import com.metrolist.shared.ui.components.CollectionPreviews
import com.metrolist.shared.ui.components.ExpandableText
import com.metrolist.shared.ui.components.ExplicitBadge
import com.metrolist.shared.ui.components.FittingText
import com.metrolist.shared.ui.components.ListItemTitle
import com.metrolist.shared.ui.components.LocalDownloadedSongIds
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
import com.metrolist.shared.ui.components.loadingShimmer
import com.metrolist.shared.ui.components.rememberCurrentSongArtworkRotation
import com.metrolist.shared.ui.components.squareArtworkSlot
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.icons.SongStatusIcons
import com.metrolist.shared.ui.menu.artworkMenuActions
import com.metrolist.shared.ui.menu.onSecondaryClick
import com.metrolist.shared.ui.navigation.AdaptiveWidthBreakpoint
import com.metrolist.shared.ui.navigation.AlbumArtworkSource
import com.metrolist.shared.ui.navigation.ContentMaxWidth
import com.metrolist.shared.ui.navigation.LocalNavSharedTransitionScope
import com.metrolist.shared.ui.navigation.navigationPageSource
import com.metrolist.shared.ui.navigation.navigationPopupSource
import com.metrolist.shared.ui.navigation.widthBreakpoint
import com.metrolist.shared.ui.theme.uiEnhanced
import com.metrolist.shared.ui.utils.DragScrollableColumn
import com.metrolist.shared.ui.utils.carouselScroll
import com.metrolist.shared.ui.utils.desktopArrowScroll
import com.metrolist.shared.ui.utils.rememberGalleryFlingBehavior
import com.metrolist.shared.utils.formatDuration
import com.metrolist.shared.utils.highResolutionArtworkUrl
import com.metrolist.shared.utils.isPullToRefreshSupported
import com.metrolist.shared.utils.monthlyAudienceText
import com.metrolist.shared.utils.parseAudienceCount
import com.metrolist.shared.utils.withoutPlaybackCountLabel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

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
                showSubscribe = showSubscribe,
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

        if (isPullToRefreshSupported) {
            var userRefreshing by remember { mutableStateOf(false) }
            val isLoadingNow by rememberUpdatedState(isLoading && hasContent)
            LaunchedEffect(userRefreshing) {
                if (!userRefreshing) return@LaunchedEffect
                withTimeoutOrNull(1_500L) { snapshotFlow { isLoadingNow }.first { it } }
                snapshotFlow { isLoadingNow }.first { !it }
                userRefreshing = false
            }
            val refreshState = rememberPullToRefreshState()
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
    val contentFocus = if (isTv) Modifier.focusRequester(contentFocusRequester).focusGroup() else Modifier
    BoxWithConstraints(
        modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.TopCenter,
    ) {
        val widthBreakpoint = maxWidth.widthBreakpoint
        val isWide = widthBreakpoint >= AdaptiveWidthBreakpoint.EXPANDED
        val isMedium = widthBreakpoint == AdaptiveWidthBreakpoint.MEDIUM
        // Phones show the whole square profile picture; wider layouts keep the banner strip.
        val squareHeader = !isWide && !isMedium
        val headerImageHeight =
            if (squareHeader) {
                minOf(maxWidth * 1.1f, maxHeight * 0.56f).coerceAtLeast(360.dp)
            } else if (isWide) {
                minOf(maxHeight * 0.78f, 640.dp).coerceAtLeast(440.dp)
            } else {
                minOf(maxHeight * 0.6f, 440.dp).coerceAtLeast(360.dp)
            }
        val actionSize =
            when {
                widthBreakpoint >= AdaptiveWidthBreakpoint.EXPANDED -> ArtistActionSize.Expanded
                widthBreakpoint == AdaptiveWidthBreakpoint.MEDIUM -> ArtistActionSize.Medium
                else -> ArtistActionSize.Compact
            }

        val titleBottom = remember { mutableFloatStateOf(Float.POSITIVE_INFINITY) }
        val surface = MaterialTheme.colorScheme.surface
        val headerTop = contentPadding.calculateTopPadding()
        val headerHeightPx = with(LocalDensity.current) { headerImageHeight.toPx() }.coerceAtLeast(1f)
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
        // The picture stays put while the list scrolls; the page content slides up over it.
        ArtistHeaderImage(
            imageUrl = if (squareHeader) artist.thumbnail ?: artist.banner else artist.banner ?: artist.thumbnail,
            square = squareHeader,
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
            state = listState,
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        // Items below the header gap are transparent, so paint the page behind them.
                        val coverTop =
                            if (listState.firstVisibleItemIndex == 0) {
                                (headerTop + headerImageHeight).toPx() - listState.firstVisibleItemScrollOffset
                            } else {
                                0f
                            }
                        val top = coverTop.coerceAtLeast(0f)
                        val featherPx = 56.dp.toPx()
                        val featherTop = (top - featherPx).coerceAtLeast(0f)
                        if (top > featherTop) {
                            drawRect(
                                brush =
                                    Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        1f to surface,
                                        startY = featherTop,
                                        endY = top,
                                    ),
                                topLeft = Offset(0f, featherTop),
                                size = Size(size.width, top - featherTop),
                            )
                        }
                        drawRect(
                            color = surface,
                            topLeft = Offset(0f, top),
                            size = Size(size.width, (size.height - top).coerceAtLeast(0f)),
                        )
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
                    imageHeight = headerImageHeight,
                    isWide = isWide,
                    isMedium = isMedium,
                    actionSize = actionSize,
                    isSubscribed = isSubscribed,
                    subscribeSuccessCount = subscribeSuccessCount,
                    showSubscribe = showSubscribe,
                    onMenuClick = onMenuClick,
                    onTitleBottom = { titleBottom.floatValue = it },
                    onPlayAllClick = onPlayAllClick,
                    onShuffleClick = onShuffleClick,
                    onMixClick = onMixClick,
                    onSubscribeClick = onSubscribeClick,
                    onUnblockClick = onUnblockClick,
                    onAboutClick = onAboutClick,
                    artistLogoUrl = artistLogoUrl,
                    description = description.takeIf { onAboutClick == null },
                    scrollCollapseProgress = heroCollapseProgress,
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
        val barMenuClick = onMenuClick.takeIf { actionSize == ArtistActionSize.Compact }
        if (onBackClick != null || barMenuClick != null || onRefreshClick != null) {
            val appBarBottom = remember { mutableFloatStateOf(0f) }
            val showAppBar by remember(listState, headerHeightPx) {
                derivedStateOf {
                    listState.firstVisibleItemIndex > 0 ||
                        titleBottom.floatValue <= appBarBottom.floatValue ||
                        heroCollapseProgress() > 0.55f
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
                        artist.displayTitle,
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
                        .onGloballyPositioned { appBarBottom.floatValue = it.boundsInWindow().bottom }
                        .drawBehind { drawRect(surface, alpha = progress) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                windowInsets = headerWindowInsets,
            )
        }
    }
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
                        ArtistPlaceholderBlock(Modifier.size(imageSize), RoundedCornerShape(uiEnhanced(6.dp, 12.dp)))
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
private fun ArtistHeader(
    artist: ArtistItem,
    isPlaceholder: Boolean,
    imageHeight: Dp,
    isWide: Boolean,
    isMedium: Boolean,
    actionSize: ArtistActionSize,
    isSubscribed: Boolean,
    subscribeSuccessCount: Int,
    showSubscribe: Boolean,
    onMenuClick: (() -> Unit)?,
    onTitleBottom: (Float) -> Unit,
    onPlayAllClick: () -> Unit,
    onShuffleClick: () -> Unit,
    onMixClick: () -> Unit,
    onSubscribeClick: () -> Unit,
    onUnblockClick: (() -> Unit)?,
    onAboutClick: (() -> Unit)?,
    artistLogoUrl: String? = null,
    description: String?,
    scrollCollapseProgress: () -> Float = { 0f },
) {
    ArtistWideHeroHeader(
        artist = artist,
        isPlaceholder = isPlaceholder,
        heroHeight = imageHeight,
        isCompact = !isWide,
        showInlineMenu = actionSize != ArtistActionSize.Compact,
        isSubscribed = isSubscribed,
        subscribeSuccessCount = subscribeSuccessCount,
        showSubscribe = showSubscribe,
        onMenuClick = onMenuClick,
        onTitleBottom = onTitleBottom,
        onPlayAllClick = onPlayAllClick,
        onShuffleClick = onShuffleClick,
        onMixClick = onMixClick,
        onSubscribeClick = onSubscribeClick,
        onUnblockClick = onUnblockClick,
        onAboutClick = onAboutClick,
        artistLogoUrl = artistLogoUrl,
        scrollCollapseProgress = scrollCollapseProgress,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArtistWideHeroHeader(
    artist: ArtistItem,
    isPlaceholder: Boolean,
    heroHeight: Dp,
    isCompact: Boolean = false,
    showInlineMenu: Boolean = true,
    isSubscribed: Boolean,
    subscribeSuccessCount: Int,
    showSubscribe: Boolean,
    onMenuClick: (() -> Unit)?,
    onTitleBottom: (Float) -> Unit,
    onPlayAllClick: () -> Unit,
    onShuffleClick: () -> Unit,
    onMixClick: () -> Unit,
    onSubscribeClick: () -> Unit,
    onUnblockClick: (() -> Unit)?,
    onAboutClick: (() -> Unit)?,
    artistLogoUrl: String? = null,
    scrollCollapseProgress: () -> Float = { 0f },
) {
    val isHeroVisible by remember(scrollCollapseProgress) {
        derivedStateOf { (1f - scrollCollapseProgress() * 1.45f) > 0f }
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
    val heroDisplayFont =
        Font(
            Res.font.wrapped_flex,
            FontWeight(850),
            variationSettings =
                FontVariation.Settings(
                    FontVariation.weight(850),
                    FontVariation.width(108f),
                    FontVariation.Setting("ROND", 100f),
                ),
        )
    val displayFont = remember(heroDisplayFont) { FontFamily(heroDisplayFont) }
    val heroTitleStyle =
        MaterialTheme.typography.displayMedium.copy(
            fontFamily = displayFont,
            fontWeight = FontWeight(850),
            fontSize = if (isCompact) 40.sp else 54.sp,
            lineHeight = if (isCompact) 44.sp else 58.sp,
            letterSpacing = (-1).sp,
            shadow = textShadow,
        )

    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = heroHeight),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = ContentMaxWidth)
                    .fillMaxWidth()
                    .padding(horizontal = if (isCompact) 20.dp else 32.dp)
                    .padding(top = if (isCompact) 56.dp else 72.dp, bottom = if (isCompact) 18.dp else 24.dp)
                    .graphicsLayer {
                        val p = scrollCollapseProgress()
                        alpha = if (isHeroVisible) (1f - p * 1.45f).coerceIn(0f, 1f) else 0f
                        translationY = -(p * 24.dp.toPx())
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
            val titleModifier = Modifier.onGloballyPositioned { onTitleBottom(it.boundsInWindow().bottom) }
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
                                    .width(if (isCompact) 260.dp else 380.dp)
                                    .height(if (isCompact) 56.dp else 74.dp)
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
                val audienceSummary = listOfNotNull(subscriberText, monthlyText).joinToString(" • ")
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
            val pillHeight = if (isCompact) 38.dp else 42.dp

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
                    val pillPadding = if (isCompact) PaddingValues(horizontal = 12.dp) else ButtonDefaults.ContentPadding
                    val leadingToggleShapes = ButtonGroupDefaults.connectedLeadingButtonShapes()
                    val middleToggleShapes = ButtonGroupDefaults.connectedMiddleButtonShapes()
                    val trailingToggleShapes = ButtonGroupDefaults.connectedTrailingButtonShapes()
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

                    ButtonGroup(
                        overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
                        modifier = Modifier.weight(1f, fill = false),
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
                                            colors =
                                                ButtonDefaults.filledTonalButtonColors(
                                                    containerColor =
                                                        if (isSubscribed) {
                                                            MaterialTheme.colorScheme.primaryContainer
                                                        } else {
                                                            pillContainer
                                                        },
                                                    contentColor =
                                                        if (isSubscribed) {
                                                            MaterialTheme.colorScheme.onPrimaryContainer
                                                        } else {
                                                            pillContent
                                                        },
                                                ),
                                        ) {
                                            Icon(
                                                imageVector = if (isSubscribed) MetrolistIcons.Filled.Check else MetrolistIcons.Filled.Add,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                subscribeLabel,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                            )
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
                                    colors =
                                        ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary,
                                        ),
                                ) {
                                    Icon(
                                        imageVector = MetrolistIcons.Filled.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(if (isCompact) 22.dp else 24.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        playLabel,
                                        fontSize = if (isCompact) 15.sp else 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                    )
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

                        if (isCompact) {
                            customItem(
                                buttonGroupContent = {
                                    SplitButtonLayout(
                                        spacing = ButtonGroupDefaults.ConnectedSpaceBetween,
                                        leadingButton = {
                                            val interactionSource = remember { MutableInteractionSource() }
                                            FilledTonalButton(
                                                onClick = onShuffleClick,
                                                enabled = actionsEnabled,
                                                interactionSource = interactionSource,
                                                modifier = Modifier.animateWidth(interactionSource).height(pillHeight),
                                                contentPadding = pillPadding,
                                                shapes = middleShapes,
                                                colors =
                                                    ButtonDefaults.filledTonalButtonColors(
                                                        containerColor = pillContainer,
                                                        contentColor = pillContent,
                                                    ),
                                            ) {
                                                Icon(
                                                    imageVector = MetrolistIcons.Rounded.Shuffle,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text(shuffleLabel, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                            }
                                        },
                                        trailingButton = {
                                            SplitButtonDefaults.TrailingButton(
                                                onClick = onMixClick,
                                                enabled = actionsEnabled,
                                                modifier = Modifier.height(pillHeight),
                                                shapes = SplitButtonDefaults.trailingButtonShapesFor(pillHeight),
                                                colors =
                                                    ButtonDefaults.filledTonalButtonColors(
                                                        containerColor = pillContainer,
                                                        contentColor = pillContent,
                                                    ),
                                            ) {
                                                Icon(
                                                    imageVector = MetrolistIcons.Outlined.Radio,
                                                    contentDescription = radioLabel,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        },
                                    )
                                },
                                menuContent = {
                                    DropdownMenuItem(
                                        text = { Text(shuffleLabel) },
                                        onClick = onShuffleClick,
                                        enabled = actionsEnabled,
                                    )
                                    DropdownMenuItem(
                                        text = { Text(radioLabel) },
                                        onClick = onMixClick,
                                        enabled = actionsEnabled,
                                    )
                                },
                            )
                        } else {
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
                                        colors =
                                            ButtonDefaults.filledTonalButtonColors(
                                                containerColor = pillContainer,
                                                contentColor = pillContent,
                                            ),
                                    ) {
                                        Icon(
                                            imageVector = MetrolistIcons.Rounded.Shuffle,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(shuffleLabel, fontWeight = FontWeight.SemiBold, maxLines = 1)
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
                                        colors =
                                            ButtonDefaults.filledTonalButtonColors(
                                                containerColor = pillContainer,
                                                contentColor = pillContent,
                                            ),
                                    ) {
                                        Icon(
                                            imageVector = MetrolistIcons.Outlined.Radio,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(radioLabel, fontWeight = FontWeight.SemiBold, maxLines = 1)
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
                        enabled = actionsEnabled,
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
            BlurredArtworkBackground(
                url = currentUrl,
                modifier = Modifier.fillMaxSize(),
                blurRadiusPx = with(LocalDensity.current) { 48.dp.toPx() },
                verticalBias = if (isWide) -0.35f else -0.65f,
            )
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ArtistHeaderDetails(
    artist: ArtistItem,
    isPlaceholder: Boolean,
    isWide: Boolean,
    isMedium: Boolean,
    actionSize: ArtistActionSize,
    isSubscribed: Boolean,
    subscribeSuccessCount: Int,
    showSubscribe: Boolean,
    onPlayAllClick: () -> Unit,
    onShuffleClick: () -> Unit,
    onMixClick: () -> Unit,
    onSubscribeClick: () -> Unit,
    onUnblockClick: (() -> Unit)?,
    onMenuClick: (() -> Unit)?,
    onTitleBottom: (Float) -> Unit,
    modifier: Modifier,
) {
    Column(modifier) {
        val titleStyle =
            MaterialTheme.typography.headlineLargeEmphasized.copy(
                fontSize =
                    if (isWide) {
                        44.sp
                    } else if (isMedium) {
                        32.sp
                    } else {
                        26.sp
                    },
            )
        val titleModifier = Modifier.onGloballyPositioned { onTitleBottom(it.boundsInWindow().bottom) }
        if (isPlaceholder && artist.title.isBlank()) {
            ArtistPlaceholderText(titleStyle, titleModifier.loadingShimmer(), 0.6f)
        } else {
            Text(
                text = artist.displayTitle,
                modifier = titleModifier.then(if (isPlaceholder) Modifier.clearAndSetSemantics {} else Modifier),
                style = titleStyle,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (isPlaceholder) {
            Column(Modifier.loadingShimmer().clearAndSetSemantics {}) {
                ArtistPlaceholderText(MaterialTheme.typography.bodyLarge, fraction = 0.4f)
                ArtistPlaceholderText(MaterialTheme.typography.bodyLarge, fraction = 0.55f)
            }
        } else {
            parseAudienceCount(artist.subscribers)?.let { count ->
                Text(
                    count.withLabel { stringResource(Res.string.artist_subscriber_count, it) },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val monthlyAudience =
                artist.monthlyListeners
                    ?.let { monthlyAudienceText(it, stringResource(Res.string.monthly_audience_short)) }
            if (monthlyAudience != null) {
                Text(monthlyAudience, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(16.dp))
        ArtistActionRow(
            isPlaceholder = isPlaceholder,
            size = actionSize,
            artist = artist,
            isSubscribed = isSubscribed,
            subscribeSuccessCount = subscribeSuccessCount,
            showSubscribe = showSubscribe,
            unblockPadding = if (isWide) 20.dp else 14.dp,
            onPlayAllClick = onPlayAllClick,
            onShuffleClick = onShuffleClick,
            onMixClick = onMixClick,
            onSubscribeClick = onSubscribeClick,
            onUnblockClick = onUnblockClick,
            onMenuClick = onMenuClick,
        )
    }
}

private enum class ArtistActionSize { Compact, Medium, Expanded }

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalSharedTransitionApi::class)
@Composable
private fun ArtistActionRow(
    isPlaceholder: Boolean,
    size: ArtistActionSize,
    artist: ArtistItem,
    isSubscribed: Boolean,
    subscribeSuccessCount: Int,
    showSubscribe: Boolean,
    unblockPadding: Dp,
    onPlayAllClick: () -> Unit,
    onShuffleClick: () -> Unit,
    onMixClick: () -> Unit,
    onSubscribeClick: () -> Unit,
    onUnblockClick: (() -> Unit)?,
    onMenuClick: (() -> Unit)?,
) {
    val compact = size == ArtistActionSize.Compact
    val rowHeight = 48.dp
    val subscribeLabel = stringResource(if (isSubscribed) Res.string.subscribed else Res.string.subscribe)
    val radioLabel = stringResource(Res.string.radio)
    val shuffleLabel = stringResource(Res.string.shuffle)
    val textStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val tonalColors = FilledTonalToggleButtonDefaults.colors()
    val subscribeColor by animateColorAsState(
        if (isSubscribed) MaterialTheme.colorScheme.primary else tonalColors.containerColor,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
    )
    val subscribeContentColor by animateColorAsState(
        if (isSubscribed) MaterialTheme.colorScheme.onPrimary else tonalColors.contentColor,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
    )
    // BoxWithConstraints composes at the lookahead width; keep ButtonGroup and its menu at that width in both passes.
    val actionSizing = LocalNavSharedTransitionScope.current?.run { Modifier.skipToLookaheadSize { true } } ?: Modifier
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().then(actionSizing),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val widths =
                    with(density) {
                        artistActionWidths(
                            availableWidth = constraints.maxWidth,
                            subscribeLabelWidth = textMeasurer.measure(subscribeLabel, textStyle).size.width,
                            radioLabelWidth = textMeasurer.measure(radioLabel, textStyle).size.width,
                            showSubscribe = showSubscribe,
                        )
                    }
                if (isPlaceholder) {
                    Row(
                        Modifier.loadingShimmer().clearAndSetSemantics {},
                        horizontalArrangement = Arrangement.spacedBy(widths.spacing),
                    ) {
                        if (showSubscribe) {
                            ArtistPlaceholderBlock(Modifier.width(widths.subscribeWidth).height(rowHeight), CircleShape)
                            Spacer(Modifier.width(widths.separation))
                        }
                        ArtistPlaceholderBlock(Modifier.width(widths.radioWidth).height(rowHeight), MaterialTheme.shapes.small)
                        ArtistPlaceholderBlock(Modifier.width(widths.shuffleWidth).height(rowHeight), MaterialTheme.shapes.small)
                        ArtistPlaceholderBlock(Modifier.width(widths.playWidth).height(rowHeight), MaterialTheme.shapes.small)
                    }
                } else {
                    ButtonGroup(
                        overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
                        expandedRatio = 1f,
                        horizontalArrangement = Arrangement.spacedBy(widths.spacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showSubscribe) {
                            customItem(
                                buttonGroupContent = {
                                    val interactionSource = remember { MutableInteractionSource() }
                                    Box(Modifier.animateWidth(interactionSource, 12.dp).width(widths.subscribeWidth).height(rowHeight)) {
                                        FilledTonalToggleButton(
                                            checked = isSubscribed,
                                            onCheckedChange = { onSubscribeClick() },
                                            interactionSource = interactionSource,
                                            modifier = Modifier.fillMaxSize(),
                                            shapes =
                                                FilledTonalToggleButtonDefaults.shapesFor(rowHeight).copy(
                                                    shape = MaterialTheme.shapes.small,
                                                    checkedShape = MaterialTheme.shapes.medium,
                                                ),
                                            contentPadding = PaddingValues(horizontal = 12.dp),
                                            colors =
                                                tonalColors.copy(
                                                    containerColor = subscribeColor,
                                                    contentColor = subscribeContentColor,
                                                    checkedContainerColor = subscribeColor,
                                                    checkedContentColor = subscribeContentColor,
                                                ),
                                        ) {
                                            Text(subscribeLabel, style = textStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        SubscribeConfetti(subscribeSuccessCount, Modifier.matchParentSize())
                                    }
                                },
                                menuContent = { DropdownMenuItem(text = { Text(subscribeLabel) }, onClick = onSubscribeClick) },
                            )
                        }
                        if (showSubscribe) {
                            customItem(
                                buttonGroupContent = { Spacer(Modifier.width(widths.separation)) },
                                menuContent = {},
                            )
                        }
                        listOf(radioLabel, shuffleLabel).forEachIndexed { index, label ->
                            val onClick = if (index == 0) onMixClick else onShuffleClick
                            val showLabel = index == 0 && widths.labelRadio
                            customItem(
                                buttonGroupContent = {
                                    val interactionSource = remember { MutableInteractionSource() }
                                    val shapes =
                                        if (index == 0) {
                                            ButtonGroupDefaults.connectedLeadingButtonShapes()
                                        } else {
                                            ButtonGroupDefaults.connectedMiddleButtonShapes()
                                        }
                                    FilledTonalButton(
                                        onClick = onClick,
                                        interactionSource = interactionSource,
                                        modifier =
                                            Modifier
                                                .animateWidth(interactionSource, 12.dp)
                                                .width(if (index == 0) widths.radioWidth else widths.shuffleWidth)
                                                .height(rowHeight),
                                        shapes = ButtonDefaults.shapes(shape = shapes.shape, pressedShape = shapes.pressedShape),
                                        contentPadding = PaddingValues(horizontal = if (showLabel) 12.dp else 0.dp),
                                    ) {
                                        Icon(
                                            if (index == 0) MetrolistIcons.Outlined.Sensors else MetrolistIcons.Rounded.Shuffle,
                                            if (showLabel) null else label,
                                            Modifier.size(24.dp),
                                        )
                                        if (showLabel) {
                                            Spacer(Modifier.width(8.dp))
                                            Text(label, style = textStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                },
                                menuContent = { DropdownMenuItem(text = { Text(label) }, onClick = onClick) },
                            )
                        }
                        customItem(
                            buttonGroupContent = {
                                val interactionSource = remember { MutableInteractionSource() }
                                val shapes = ButtonGroupDefaults.connectedTrailingButtonShapes()
                                Button(
                                    onClick = onPlayAllClick,
                                    interactionSource = interactionSource,
                                    modifier = Modifier.animateWidth(interactionSource, 12.dp).width(widths.playWidth).height(rowHeight),
                                    shapes = ButtonDefaults.shapes(shape = shapes.shape, pressedShape = shapes.pressedShape),
                                    contentPadding = PaddingValues(0.dp),
                                ) {
                                    Icon(MetrolistIcons.Default.PlayArrow, stringResource(Res.string.artist_play_all), Modifier.size(32.dp))
                                }
                            },
                            menuContent = {
                                DropdownMenuItem(text = { Text(stringResource(Res.string.artist_play_all)) }, onClick = onPlayAllClick)
                            },
                        )
                    }
                }
            }
            if (!compact && onMenuClick != null) {
                FilledTonalIconButton(
                    onClick = onMenuClick,
                    modifier = Modifier.size(rowHeight).navigationPopupSource(),
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(MetrolistIcons.Default.MoreVert, stringResource(Res.string.artist_actions), modifier = Modifier.size(24.dp))
                }
            }
        }
        if (!isPlaceholder && artist.isBlocked) {
            ArtistUnblockButton(
                onClick = onUnblockClick ?: {},
                horizontalPadding = unblockPadding,
                enabled = onUnblockClick != null,
            )
        }
    }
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
                    modifier = artworkSource.modifier(uiEnhanced(6.dp, 12.dp)).size(imageSize),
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
                Box(Modifier.fillMaxWidth()) {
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
                        onAlbumPlay = onPlayItem?.let { play -> { play(item) } }.takeIf { item is AlbumItem },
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
                            modifier = artworkSource.modifier(uiEnhanced(8.dp, 12.dp)).size(imageSize),
                            contentScale = ContentScale.Crop,
                        )
                        Column(
                            modifier = Modifier.height(imageSize).weight(1f),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOfNotNull(latestRelease.type, latestRelease.year)
                                    .joinToString(" • ")
                                    .takeIf(String::isNotBlank)
                                    ?.let { meta ->
                                        Text(
                                            text = meta,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = latestRelease.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (latestRelease.isExplicit) ExplicitBadge()
                                }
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
        songs.forEachIndexed { index, song ->
            key(song.id, index) {
                val isCurrent = song.id == currentSongId
                val isSongPlaying = isPlaying && isCurrent
                val isLiked = isSongLiked?.invoke(song.id) == true
                val row: @Composable () -> Unit = {
                    val colors = animateCurrentSongColors(isCurrent)
                    val artworkShape = animatedCurrentSongArtworkShape(isCurrent, RoundedCornerShape(6.dp))
                    val artworkRotation by rememberCurrentSongArtworkRotation(isCurrent, isSongPlaying)
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 54.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.container)
                                .currentSongSemantics(isCurrent, isSongPlaying)
                                .clickable { onSongClick(song) }
                                .onSecondaryClick { onSongMenu(song) }
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .squareArtworkSlot(44.dp, if (isCurrent) 1f else song.previewAspectRatio)
                                .graphicsLayer { rotationZ = artworkRotation }
                                .clip(artworkShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .graphicsLayer { rotationZ = -artworkRotation },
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
                            ArtistSongTitleRow(
                                song = song,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.content,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            val subtitle =
                                listOfNotNull(
                                    song.album?.name?.takeIf(String::isNotBlank)
                                        ?: song.artists.joinToString { it.displayName }.takeIf(String::isNotBlank),
                                    song.playCountText?.withoutPlaybackCountLabel()?.takeIf(String::isNotBlank)
                                        ?: song.duration?.let { formatDuration(it * 1000) },
                                ).joinToString(" • ")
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
    val artworkRotation by rememberCurrentSongArtworkRotation(isCurrent, isPlaying)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(if (isCurrent) CircleShape else RoundedCornerShape(8.dp))
                .background(colors.container)
                .currentSongSemantics(isCurrent, isPlaying)
                .clickable(onClick = onClick)
                .onSecondaryClick(onMenuClick)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .squareArtworkSlot(40.dp, if (isCurrent) 1f else song.previewAspectRatio)
                .graphicsLayer { rotationZ = artworkRotation }
                .clip(artworkShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { rotationZ = -artworkRotation },
            ) {
                AsyncImage(url = song.previewThumbnailUrl, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        Spacer(Modifier.width(16.dp))
        ArtistSongTitleRow(
            song = song,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            modifier = Modifier.weight(1f),
        )
        Text(
            text =
                listOfNotNull(
                    song.artists.joinToString { it.displayName },
                    song.duration?.let { formatDuration(it * 1000) },
                ).joinToString(" • "),
            modifier = Modifier.weight(0.7f).padding(horizontal = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = subtitleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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

@Composable
private fun ArtistSongTitleRow(
    song: SongItem,
    style: TextStyle,
    fontWeight: FontWeight,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        ListItemTitle(
            text = song.title,
            isExplicit = song.isExplicit,
            modifier = Modifier.weight(1f, fill = false),
            style = style,
            fontWeight = fontWeight,
            color = color,
            maxLines = if (Settings.shared.multilineSongTitles) 3 else 1,
        )
        if (SongMetadataState.isInLibraryAsState(song)) {
            Icon(
                imageVector = SongStatusIcons.Saved,
                contentDescription = stringResource(Res.string.saved_to_library),
                tint = Color.Unspecified,
                modifier = Modifier.padding(start = 8.dp).size(10.dp),
            )
        }
        if (song.id in LocalDownloadedSongIds.current) {
            Icon(
                imageVector = SongStatusIcons.Downloaded,
                contentDescription = stringResource(Res.string.downloaded),
                tint = Color.Unspecified,
                modifier = Modifier.padding(start = 8.dp).size(11.dp),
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

@Composable
private fun ArtistAbout(
    description: String,
    modifier: Modifier,
) {
    val cardColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f)
    val contentColor = MaterialTheme.colorScheme.onSurface
    val descriptionBringIntoViewRequester = remember { BringIntoViewRequester() }
    var descriptionExpanded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Surface(
        onClick = { descriptionExpanded = !descriptionExpanded },
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = cardColor,
        contentColor = contentColor,
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
            Text(
                stringResource(Res.string.artist_about_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = contentColor.copy(alpha = 0.85f),
            )
            Spacer(Modifier.height(6.dp))
            ExpandableText(
                text = description,
                modifier =
                    Modifier
                        .bringIntoViewRequester(descriptionBringIntoViewRequester),
                initiallyExpanded = descriptionExpanded,
                collapsedMaxLines = 3,
                showMoreText = stringResource(Res.string.show_more),
                showLessText = stringResource(Res.string.show_less),
                bodyColor = contentColor.copy(alpha = 0.82f),
                onExpandedChange = { descriptionExpanded = it },
                onExpansionFinished = { scope.launch { descriptionBringIntoViewRequester.bringIntoView() } },
            )
        }
    }
}
