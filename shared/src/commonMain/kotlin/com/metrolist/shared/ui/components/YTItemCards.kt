/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.carousel.CarouselItemDrawInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.shared.constants.CarouselItemCornerRadius
import com.metrolist.shared.constants.GridCaptionSafeSpace
import com.metrolist.shared.constants.ThumbnailCornerRadius
import com.metrolist.shared.constants.currentGridThumbnailHeight
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.album_type
import com.metrolist.shared.generated.resources.artist
import com.metrolist.shared.generated.resources.artist_list_ellipsis
import com.metrolist.shared.generated.resources.artist_list_separator
import com.metrolist.shared.generated.resources.artist_type
import com.metrolist.shared.generated.resources.browse
import com.metrolist.shared.generated.resources.episode
import com.metrolist.shared.generated.resources.monthly_audience_short
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.music_video_type
import com.metrolist.shared.generated.resources.n_track
import com.metrolist.shared.generated.resources.playlist
import com.metrolist.shared.generated.resources.podcast
import com.metrolist.shared.generated.resources.song_type
import com.metrolist.shared.generated.resources.video_type
import com.metrolist.shared.generated.resources.view_album
import com.metrolist.shared.generated.resources.view_artist
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.BrowseItem
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PodcastItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.displayThumbnailUrl
import com.metrolist.shared.model.isOfficialMusicVideo
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.isVideoSong
import com.metrolist.shared.model.previewAspectRatio
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.model.thumbnailAspectRatio
import com.metrolist.shared.settings.ArtistNameAliases
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.displayName
import com.metrolist.shared.settings.displayTitle
import com.metrolist.shared.state.AlbumLikeState
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.artworkMenuActions
import com.metrolist.shared.ui.menu.onSecondaryClick
import com.metrolist.shared.ui.navigation.AlbumArtworkSource
import com.metrolist.shared.ui.navigation.navigationPageSource
import com.metrolist.shared.ui.navigation.navigationPopupSource
import com.metrolist.shared.ui.navigation.rememberAlbumArtworkSource
import com.metrolist.shared.ui.theme.gridCellInset
import com.metrolist.shared.ui.theme.gridCellShape
import com.metrolist.shared.ui.tv.tvCaptionInset
import com.metrolist.shared.ui.tv.tvLinkContentColor
import com.metrolist.shared.ui.tv.tvLinkHighlight
import com.metrolist.shared.ui.tv.tvRowActions
import com.metrolist.shared.ui.utils.artistArtworkShape
import com.metrolist.shared.ui.utils.carouselCaption
import com.metrolist.shared.ui.utils.turn
import com.metrolist.shared.utils.formatDuration
import com.metrolist.shared.utils.monthlyAudienceText
import com.metrolist.shared.utils.withoutPlaybackCountLabel
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun MetadataLink(
    text: String,
    id: String?,
    onClick: ((String) -> Unit)?,
    style: TextStyle = MaterialTheme.typography.labelSmall,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    linkColor: Color = MaterialTheme.colorScheme.primary,
) {
    if (!enabled || id == null || onClick == null) {
        Text(text, modifier, color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    MetadataText(text, modifier.navigationPageSource(), style, color, linkColor, stringResource(Res.string.view_album)) {
        onClick(id)
    }
}

// Keep the cost of a single subtitle bounded even for unusually long artist credits.
private const val MAX_SUBTITLE_ARTISTS = 32

@Composable
fun ArtistSubtitle(
    artists: List<ArtistTiny>,
    onArtistClick: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelSmall,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    clickable: Boolean = true,
    linkColor: Color = MaterialTheme.colorScheme.primary,
) {
    val separator = stringResource(Res.string.artist_list_separator)
    val hasMore = artists.size > MAX_SUBTITLE_ARTISTS
    val shown = if (hasMore) artists.subList(0, MAX_SUBTITLE_ARTISTS) else artists
    if (!clickable || onArtistClick == null || shown.all { it.id.isNullOrBlank() }) {
        val suffix = if (hasMore) stringResource(Res.string.artist_list_ellipsis) else ""
        val text =
            remember(shown, ArtistNameAliases.aliases, separator, suffix) {
                shown.joinToString(separator, postfix = suffix) { it.displayName }
            }
        Text(text, modifier, color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    val viewArtist = stringResource(Res.string.view_artist)

    @Composable
    fun ArtistName(artist: ArtistTiny) {
        val id = artist.id
        if (id.isNullOrBlank()) {
            Text(artist.displayName, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            MetadataText(artist.displayName, Modifier, style, color, linkColor, viewArtist) {
                CollectionPreviews.record(artist)
                onArtistClick(id)
            }
        }
    }

    // Compose measures inline links during placement, which can skip lookahead when the window resizes.
    if (shown.size == 1) {
        Box(modifier, contentAlignment = if (style.textAlign == TextAlign.Center) Alignment.Center else Alignment.CenterStart) {
            ArtistName(shown.first())
        }
        return
    }
    Layout(
        modifier = modifier,
        content = {
            shown.forEachIndexed { index, artist ->
                if (index > 0) Text(separator, style = style, color = color, maxLines = 1, softWrap = false)
                ArtistName(artist)
            }
            Text(stringResource(Res.string.artist_list_ellipsis), style = style, color = color, maxLines = 1)
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val marker = measurables.last().measure(loose)
        val parts = measurables.subList(0, measurables.lastIndex)
        val widths = IntArray(parts.size) { parts[it].maxIntrinsicWidth(constraints.maxHeight) }
        val reserve = if (hasMore || widths.sum() > constraints.maxWidth) marker.width else 0
        var used = 0
        var end = parts.size
        var showMarker = hasMore
        val children =
            parts.mapIndexed { index, part ->
                val remaining = if (constraints.hasBoundedWidth) constraints.maxWidth - used else Constraints.Infinity
                var limit = remaining
                if (index < end && widths[index] > remaining - reserve) {
                    // A long name draws its own ellipsis. Stop before a separator or a name too short to truncate.
                    val fits = widths[index] <= remaining
                    showMarker = index % 2 == 1 || (fits && remaining - reserve < reserve)
                    end = if (showMarker) index else index + 1
                    if (fits) limit -= reserve
                }
                part.measure(loose.copy(maxWidth = if (index < end) limit else 0)).also { used += it.width }
            }
        if (showMarker) used += marker.width
        val width = constraints.constrainWidth(used)
        val height = constraints.constrainHeight(children.maxOf { it.height })
        val placeAll = isLookingAhead
        layout(width, height) {
            var x = if (style.textAlign == TextAlign.Center) (width - used) / 2 else 0
            children.forEachIndexed { index, child ->
                if (placeAll || index < end) child.placeRelative(x, (height - child.height) / 2)
                x += child.width
            }
            if (placeAll || showMarker) marker.placeRelative(x, (height - marker.height) / 2)
        }
    }
}

@Composable
private fun MetadataText(
    text: String,
    modifier: Modifier,
    style: TextStyle,
    color: Color,
    linkColor: Color,
    onClickLabel: String,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val highlighted = hovered || focused
    val tvFocused = focused && LocalIsTv.current
    var visible by remember { mutableStateOf(true) }
    val configuration = LocalViewConfiguration.current
    val linkConfiguration =
        remember(configuration) {
            object : ViewConfiguration by configuration {
                override val minimumTouchTargetSize = DpSize.Zero
            }
        }
    CompositionLocalProvider(LocalViewConfiguration provides linkConfiguration) {
        Text(
            text = text,
            modifier =
                modifier
                    .onSizeChanged { visible = it.width > 0 }
                    .focusProperties { canFocus = visible }
                    .tvLinkHighlight(tvFocused, linkColor)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = interactions,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = onClickLabel,
                        onClick = onClick,
                    ),
            style = style,
            color =
                when {
                    tvFocused -> tvLinkContentColor(linkColor)
                    highlighted -> linkColor
                    else -> color
                },
            textDecoration = if (highlighted && !tvFocused) TextDecoration.Underline else null,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongListItem(
    song: SongItem,
    onClick: () -> Unit,
    onShowMenu: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    index: Int? = null,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    isDownloaded: Boolean = false,
    onArtistClick: ((String) -> Unit)? = null,
    onAlbumClick: ((String) -> Unit)? = null,
    trailingContent: @Composable (() -> Unit)? = null,
    leadingContent: @Composable (() -> Unit)? = null,
    clickableMetadata: Boolean = true,
    showThumbnail: Boolean = false,
    showAlbum: Boolean = false,
    longClickEnabled: Boolean = true,
    enabled: Boolean = !song.isUnavailable,
) {
    val effectiveSong = SongMetadataState.displayed(song)
    val hasArtwork = song.thumbnail != null && (isCurrent || showThumbnail || leadingContent != null || index == null)
    val colors = animateCurrentSongColors(isCurrent)
    val contentColor = colors.content
    val subtitleColor = colors.subtitle
    val linkColor = colors.link
    val artworkShape = animatedCurrentSongArtworkShape(isCurrent, gridCellShape())
    val artworkRotation = rememberCurrentSongArtworkRotation(isCurrent, isPlaying)
    val numberedArtwork = index != null && !showThumbnail && leadingContent == null
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .alpha(if (enabled) 1f else 0.38f)
                .clip(if (isCurrent) CircleShape else gridCellShape())
                .background(colors.container)
                .focusOutline(if (isCurrent) CircleShape else gridCellShape())
                .currentSongSemantics(isCurrent, isPlaying)
                .tvRowActions()
                .combinedClickable(
                    onClick = {
                        if (enabled) {
                            onClick()
                        } else if (song.isUnavailable) {
                            UnavailableSongTaps.tapped()
                        }
                    },
                    onLongClick = if (longClickEnabled) onLongClick ?: onShowMenu else null,
                ).onSecondaryClick(onShowMenu)
                .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leadingContent?.let {
            Box(
                modifier = Modifier.width(36.dp),
                contentAlignment = Alignment.Center,
            ) {
                it()
            }
            Spacer(Modifier.width(8.dp))
        }

        if (leadingContent == null && (index != null || isCurrent) && !(isCurrent && hasArtwork)) {
            Box(
                modifier = Modifier.width(36.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (isCurrent && !hasArtwork) {
                    Icon(
                        imageVector = if (isPlaying) MetrolistIcons.Rounded.PlayArrow else MetrolistIcons.Default.Pause,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    Text(
                        text = "${index!! + 1}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
        }

        if (hasArtwork) {
            val hasRotation by remember(isCurrent, artworkRotation) { derivedStateOf { isCurrent || artworkRotation.value != 0f } }
            Box(
                modifier =
                    Modifier
                        .squareArtworkSlot(if (numberedArtwork) 36.dp else 48.dp, if (isCurrent) 1f else song.previewAspectRatio)
                        .then(if (hasRotation) Modifier.turn { artworkRotation.value } else Modifier)
                        .clip(artworkShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                val imageModifier =
                    if (hasRotation) {
                        Modifier.fillMaxSize().graphicsLayer { rotationZ = -artworkRotation.value }
                    } else {
                        Modifier.fillMaxSize()
                    }
                AsyncImage(
                    url = song.previewThumbnailUrl,
                    contentDescription = null,
                    modifier = imageModifier,
                    contentScale = ContentScale.Crop,
                )
            }
            Spacer(Modifier.width(if (numberedArtwork) 8.dp else 12.dp))
        }

        Column(modifier = Modifier.weight(1f)) {
            ListItemTitle(
                text = effectiveSong.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                color = contentColor,
                maxLines = if (!effectiveSong.isPodcast && Settings.shared.multilineSongTitles) 3 else 1,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                ItemStatusBadges(effectiveSong, isDownloaded)

                ArtistSubtitle(
                    artists = effectiveSong.artists,
                    onArtistClick = onArtistClick,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f, fill = false),
                    clickable = clickableMetadata,
                    color = subtitleColor,
                    linkColor = linkColor,
                )

                if (showAlbum && effectiveSong.album != null) {
                    Text(text = " • ", style = MaterialTheme.typography.bodySmall, color = subtitleColor)
                    MetadataLink(
                        text = effectiveSong.album.name,
                        id = effectiveSong.album.id,
                        onClick = onAlbumClick,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f, fill = false),
                        enabled = clickableMetadata,
                        color = subtitleColor,
                        linkColor = linkColor,
                    )
                }

                effectiveSong.duration?.let {
                    val mins = it / 60
                    val secs = it % 60
                    Text(
                        text = " • $mins:${secs.toString().padStart(2, '0')}",
                        style = MaterialTheme.typography.bodySmall,
                        color = subtitleColor,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (song.isPodcast) EpisodePlayedIndicator(song.id, song.duration)
        }

        if (trailingContent != null) {
            trailingContent()
        } else {
            IconButton(modifier = Modifier.navigationPopupSource(), onClick = onShowMenu, shapes = IconButtonDefaults.shapes()) {
                Icon(
                    MetrolistIcons.Default.MoreVert,
                    contentDescription = stringResource(Res.string.more_options),
                    tint = if (isCurrent) contentColor else LocalContentColor.current,
                )
            }
        }
    }
}

@Composable
fun ListItemTitle(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    fontWeight: FontWeight = FontWeight.Medium,
    color: Color = MaterialTheme.colorScheme.onSurface,
    maxLines: Int = 1,
) {
    Text(
        text = text,
        modifier = modifier,
        style = style,
        fontWeight = fontWeight,
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@OptIn(ExperimentalFoundationApi::class)
fun Modifier.squareArtworkSlot(
    size: Dp,
    aspectRatio: Float,
): Modifier = this.size(size).padding(vertical = maxOf(0.dp, size * (1f - 1f / aspectRatio) / 2))

@Composable
fun YTGridItem(
    item: YTItem,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onShowMenu: ((YTItem) -> Unit)? = null,
    onArtistClick: ((String) -> Unit)? = null,
    imageSize: Dp = currentGridThumbnailHeight(),
    imageShape: Shape? = null,
    artworkModifier: Modifier = Modifier,
    artworkAspectRatio: Float? = null,
    carouselItemDrawInfo: CarouselItemDrawInfo? = null,
    contentPadding: Dp = 0.dp,
    subtitleOverride: String? = null,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    fillWidth: Boolean = false,
    squareArtwork: Boolean = false,
    largeText: Boolean = false,
    clickableMetadata: Boolean = true,
    enabled: Boolean = !item.isUnavailable,
    menuActionLabel: String = stringResource(Res.string.more_options),
    showAlbumYear: Boolean = false,
    artwork: AlbumArtworkSource? = null,
    showDurationBadge: Boolean = false,
) {
    val displayedSong = (item as? SongItem)?.let { SongMetadataState.displayed(it) }
    val itemEnabled = enabled && !item.isUnavailable
    val pageArtwork = artwork ?: rememberAlbumArtworkSource(item, onClick)
    val onMenuClick = onShowMenu?.let { show -> { show(item) } } ?: onLongClick
    val baseLabelSmall = MaterialTheme.typography.labelSmall
    val subtitleStyle =
        remember(baseLabelSmall, largeText) {
            baseLabelSmall.copy(
                fontSize = if (largeText) 12.sp else 10.sp,
                lineHeight = if (largeText) 16.sp else 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    val artworkCornerRadius = if (carouselItemDrawInfo == null) 12.dp else CarouselItemCornerRadius
    val inset = if (carouselItemDrawInfo == null) gridCellInset() else 0.dp
    val artworkSize = (imageSize - inset * 2).coerceAtLeast(0.dp)
    val cellShape = gridCellShape()
    val shape =
        imageShape
            ?: when (item) {
                is ArtistItem -> artistArtworkShape(item.id)
                is PodcastItem -> CircleShape
                else -> cellShape
            }

    Column(
        modifier =
            modifier
                .alpha(if (itemEnabled) 1f else 0.38f)
                .clip(cellShape)
                .focusOutline(cellShape)
                .artworkMenuActions(onMenuClick, menuActionLabel)
                .then(if (pageArtwork != null) Modifier.navigationPageSource(pageArtwork.token) else Modifier)
                .combinedClickable(
                    enabled = itemEnabled || onMenuClick != null || item.isUnavailable,
                    onClick = {
                        if (itemEnabled && onClick != null) {
                            CollectionPreviews.record(item)
                            onClick()
                        } else if (item.isUnavailable) {
                            UnavailableSongTaps.tapped()
                        }
                    },
                    onLongClick = onLongClick ?: onMenuClick,
                    onLongClickLabel = menuActionLabel,
                ).padding(inset)
                .padding(contentPadding),
    ) {
        Box(
            modifier =
                (if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(artworkSize))
                    .aspectRatio(artworkAspectRatio ?: 1f)
                    .then(artworkModifier),
            contentAlignment = Alignment.Center,
        ) {
            val aspectRatio = if (squareArtwork) 1f else artworkAspectRatio ?: (item as? SongItem)?.previewAspectRatio ?: 1f
            val imageModifier =
                if (fillWidth) {
                    Modifier.fillMaxWidth().aspectRatio(aspectRatio)
                } else {
                    Modifier.width(artworkSize).aspectRatio(aspectRatio)
                }

            Box(
                modifier =
                    (pageArtwork?.modifier(artworkCornerRadius, carouselItemDrawInfo, includePageSource = false) ?: Modifier)
                        .then(imageModifier)
                        .clipToBounds()
                        .then(
                            if (pageArtwork == null && (item !is ArtistItem || carouselItemDrawInfo == null)) {
                                Modifier.clip(shape)
                            } else {
                                Modifier
                            },
                        ).background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (item is PlaylistItem) {
                    PlaylistCoverImage(item, Modifier.fillMaxSize())
                } else if (item.thumbnail != null) {
                    AsyncImage(
                        url = if (squareArtwork) item.thumbnail else item.displayThumbnailUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Icon(
                        imageVector =
                            when (item) {
                                is ArtistItem -> {
                                    MetrolistIcons.Outlined.AccountCircle
                                }

                                is PlaylistItem -> {
                                    MetrolistIcons.Outlined.LibraryMusic
                                }

                                is BrowseItem -> {
                                    when {
                                        item.id.startsWith("FEmusic_new_releases") -> MetrolistIcons.Outlined.NewReleases
                                        item.id.startsWith("FEmusic_charts") -> MetrolistIcons.Outlined.BarChart4Bars
                                        item.id.startsWith("FEmusic_moods_and_genres") -> MetrolistIcons.Outlined.Palette
                                        else -> MetrolistIcons.Outlined.MusicNote
                                    }
                                }

                                else -> {
                                    MetrolistIcons.Outlined.MusicNote
                                }
                            },
                        contentDescription = null,
                        modifier = Modifier.size(imageSize / 2),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                if (item is SongItem || item is EpisodeItem) {
                    SongThumbnailPlayOverlay(
                        isActive = isCurrent,
                        isPlaying = isPlaying,
                    )
                }
                val duration =
                    when (item) {
                        is SongItem -> item.duration
                        is EpisodeItem -> item.duration
                        else -> null
                    }
                if (showDurationBadge && duration != null && duration > 0) {
                    Surface(
                        modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.inverseSurface,
                    ) {
                        Text(
                            text = formatDuration(duration * 1000),
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                        )
                    }
                }
            }
            if (item is EpisodeItem) {
                EpisodePlayedIndicator(
                    item.id,
                    item.duration,
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.95f))
                        .padding(4.dp),
                    serverProgressPercent = item.playbackProgressPercent,
                )
            }
        }

        Column(Modifier.carouselCaption(carouselItemDrawInfo).tvCaptionInset()) {
            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = displayedSong?.title ?: item.displayTitle,
                color = MaterialTheme.colorScheme.onSurface,
                style = if (largeText) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                maxLines = if (item is SongItem && !item.isPodcast && Settings.shared.multilineSongTitles) 3 else 1,
                softWrap = item is SongItem && !item.isPodcast && Settings.shared.multilineSongTitles,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )

            val useRichArtistSubtitle =
                subtitleOverride == null &&
                    ((item is SongItem && (displayedSong ?: item).artists.isNotEmpty()) || (item is AlbumItem && item.artists.isNotEmpty()))
            val plainSubtitle =
                if (useRichArtistSubtitle) {
                    ""
                } else {
                    subtitleOverride ?: when (item) {
                        is SongItem -> {
                            ""
                        }

                        is AlbumItem -> {
                            item.year?.takeIf { showAlbumYear }.orEmpty()
                        }

                        is ArtistItem -> {
                            ""
                        }

                        is PlaylistItem -> {
                            listOfNotNull(item.author?.let { ArtistNameAliases.resolve(null, it) }, item.songCount)
                                .joinToString(" • ")
                                .ifEmpty { stringResource(Res.string.playlist) }
                        }

                        is PodcastItem -> {
                            stringResource(Res.string.podcast)
                        }

                        is EpisodeItem -> {
                            stringResource(Res.string.episode)
                        }

                        is BrowseItem -> {
                            item.subtitle ?: stringResource(Res.string.browse)
                        }
                    }
                }

            // Checked outside the subtitle guard so songs without artist metadata still get labeled.
            val aiLabeled = (displayedSong ?: item).isAiLabeled()
            val albumLiked = item is AlbumItem && AlbumLikeState.isLikedAsState(item.id)
            if (useRichArtistSubtitle || plainSubtitle.isNotEmpty() || aiLabeled || albumLiked) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = if (item is ArtistItem) Arrangement.Center else Arrangement.Start,
                ) {
                    ItemStatusBadges(displayedSong ?: item)
                    if (subtitleOverride != null) {
                        Text(
                            text = subtitleOverride,
                            style = subtitleStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else if (useRichArtistSubtitle) {
                        val subtitleColor = MaterialTheme.colorScheme.onSurfaceVariant

                        if (item is SongItem) {
                            SongSubtitle(
                                displayedSong ?: item,
                                onArtistClick,
                                clickableMetadata,
                                subtitleStyle,
                                Modifier.weight(1f),
                                showDuration = !showDurationBadge,
                            )
                        } else if (item is AlbumItem) {
                            val type = item.type ?: stringResource(Res.string.album_type)
                            val trackCount = item.songCount?.let { pluralStringResource(Res.plurals.n_track, it, it) }
                            val year = item.year?.takeIf { showAlbumYear }
                            val detail = if (year != null) listOfNotNull(year, trackCount).joinToString(" • ") else trackCount ?: item.year
                            SuffixedSubtitle(
                                fullSuffix = listOfNotNull(type, detail).joinToString(" • "),
                                compactSuffix = year ?: type,
                                style = subtitleStyle,
                                color = subtitleColor,
                                modifier = Modifier.weight(1f),
                            ) {
                                ArtistSubtitle(
                                    artists = item.artists,
                                    onArtistClick = onArtistClick,
                                    style = subtitleStyle,
                                    color = subtitleColor,
                                    clickable = clickableMetadata,
                                )
                            }
                        }
                    } else {
                        Text(
                            text = plainSubtitle,
                            style = subtitleStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(GridCaptionSafeSpace))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun YTListItem(
    item: YTItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onShowMenu: (() -> Unit)? = null,
    onArtistClick: ((String) -> Unit)? = null,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    trailingContent: @Composable (() -> Unit)? = null,
    clickableMetadata: Boolean = true,
    enabled: Boolean = !item.isUnavailable,
    compactSongSubtitle: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
) {
    val displayedSong = (item as? SongItem)?.let { SongMetadataState.displayed(it) }
    val pageArtwork = rememberAlbumArtworkSource(item, onClick)
    val itemEnabled = enabled && !item.isUnavailable
    val currentSong = isCurrent && (item is SongItem || item is EpisodeItem)
    val colors = animateCurrentSongColors(currentSong)
    val contentColor = colors.content
    val subtitleColor = colors.subtitle
    val linkColor = colors.link
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .alpha(if (itemEnabled) 1f else 0.38f)
                .clip(if (currentSong) CircleShape else gridCellShape())
                .background(colors.container)
                .focusOutline(if (currentSong) CircleShape else gridCellShape())
                .currentSongSemantics(currentSong, isPlaying)
                .then(if (pageArtwork != null) Modifier.navigationPageSource(pageArtwork.token) else Modifier)
                .tvRowActions()
                .combinedClickable(
                    enabled = itemEnabled || onLongClick != null || onShowMenu != null || item.isUnavailable,
                    onClick = {
                        if (itemEnabled) {
                            CollectionPreviews.record(item)
                            onClick()
                        } else if (item.isUnavailable) {
                            UnavailableSongTaps.tapped()
                        }
                    },
                    onLongClick = onLongClick ?: onShowMenu,
                ).onSecondaryClick(onLongClick ?: onShowMenu)
                .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shape =
            animatedCurrentSongArtworkShape(
                currentSong,
                if (item is ArtistItem) artistArtworkShape(item.id) else gridCellShape(),
            )
        val artworkRotation = rememberCurrentSongArtworkRotation(currentSong, isPlaying)
        val hasRotation by remember(currentSong, artworkRotation) { derivedStateOf { currentSong || artworkRotation.value != 0f } }

        Box(
            modifier =
                Modifier
                    .then(pageArtwork?.modifier(12.dp, includePageSource = false) ?: Modifier)
                    .squareArtworkSlot(48.dp, if (currentSong) 1f else item.thumbnailAspectRatio)
                    .then(if (hasRotation) Modifier.turn { artworkRotation.value } else Modifier)
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                    if (hasRotation) {
                        Modifier.fillMaxSize().graphicsLayer { rotationZ = -artworkRotation.value }
                    } else {
                        Modifier.fillMaxSize()
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (item is PlaylistItem) {
                    PlaylistCoverImage(item, Modifier.fillMaxSize())
                } else if (item.thumbnail != null) {
                    AsyncImage(
                        url = item.displayThumbnailUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            ListItemTitle(
                text = displayedSong?.title ?: item.displayTitle,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = contentColor,
                maxLines = if (item is SongItem && !item.isPodcast && Settings.shared.multilineSongTitles) 3 else 1,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ItemStatusBadges(displayedSong ?: item)

                if (item is SongItem || item is AlbumItem) {
                    val subtitleStyle = MaterialTheme.typography.labelSmall
                    if (item is SongItem) {
                        SongSubtitle(
                            displayedSong ?: item,
                            onArtistClick,
                            clickableMetadata,
                            subtitleStyle,
                            Modifier.weight(1f),
                            !compactSongSubtitle,
                            color = subtitleColor,
                            linkColor = linkColor,
                        )
                    } else if (item is AlbumItem) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            val type = item.type ?: stringResource(Res.string.album_type)
                            Text(
                                text = "$type • ",
                                style = subtitleStyle,
                                color = subtitleColor,
                                maxLines = 1,
                                softWrap = false,
                            )
                            ArtistSubtitle(
                                artists = item.artists,
                                onArtistClick = onArtistClick,
                                style = subtitleStyle,
                                color = subtitleColor,
                                modifier = Modifier.weight(1f, fill = false),
                                clickable = clickableMetadata,
                            )
                            val count = item.songCount?.let { pluralStringResource(Res.plurals.n_track, it, it) }
                            val detail = count ?: item.year
                            if (detail != null) {
                                Text(
                                    text = " • $detail",
                                    style = subtitleStyle,
                                    color = subtitleColor,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                } else {
                    val subtitle =
                        when (item) {
                            is ArtistItem -> {
                                monthlyAudienceText(item.monthlyListeners, stringResource(Res.string.monthly_audience_short))
                                    ?: item.subscribers
                                    ?: stringResource(Res.string.artist_type)
                            }

                            is PlaylistItem -> {
                                listOfNotNull(item.author?.let { ArtistNameAliases.resolve(null, it) }, item.songCount).joinToString(" • ")
                            }

                            is PodcastItem -> {
                                listOfNotNull(
                                    item.author?.let { ArtistNameAliases.resolve(null, it) },
                                    item.episodeCount,
                                ).joinToString(" • ")
                            }

                            is EpisodeItem -> {
                                listOfNotNull(
                                    item.author?.displayName,
                                    item.publishDateText,
                                    item.duration?.let { formatDuration(it * 1000) },
                                ).joinToString(" • ")
                            }

                            is BrowseItem -> {
                                item.subtitle ?: ""
                            }
                        }
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = subtitleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (item is EpisodeItem) EpisodePlayedIndicator(item.id, item.duration, serverProgressPercent = item.playbackProgressPercent)
        }

        if (trailingContent != null) {
            trailingContent()
        } else if (onShowMenu != null) {
            IconButton(modifier = Modifier.navigationPopupSource(), onClick = onShowMenu, shapes = IconButtonDefaults.shapes()) {
                Icon(
                    MetrolistIcons.Default.MoreVert,
                    contentDescription = stringResource(Res.string.more_options),
                    tint = if (currentSong) contentColor else LocalContentColor.current,
                )
            }
        }
    }
}

@Composable
private fun SongSubtitle(
    song: SongItem,
    onArtistClick: ((String) -> Unit)?,
    clickable: Boolean,
    style: TextStyle,
    modifier: Modifier,
    showCount: Boolean = true,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    linkColor: Color = MaterialTheme.colorScheme.primary,
    showDuration: Boolean = true,
) {
    val fullSuffix =
        song.duration?.takeIf { showDuration }?.let { formatDuration(it * 1000) } ?: song.playCountText.takeIf { showCount }.orEmpty()
    SuffixedSubtitle(fullSuffix, fullSuffix.withoutPlaybackCountLabel(), style, color, modifier) {
        if (song.artists.isNotEmpty()) {
            ArtistSubtitle(song.artists, onArtistClick, style = style, clickable = clickable, color = color, linkColor = linkColor)
        } else {
            Text(
                stringResource(
                    when {
                        song.isPodcast -> Res.string.episode
                        song.isOfficialMusicVideo -> Res.string.music_video_type
                        song.isVideoSong -> Res.string.video_type
                        else -> Res.string.song_type
                    },
                ),
                style = style,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SuffixedSubtitle(
    fullSuffix: String,
    compactSuffix: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier,
    artistLine: @Composable () -> Unit,
) {
    if (fullSuffix.isEmpty() && compactSuffix.isEmpty()) {
        Box(modifier) { artistLine() }
        return
    }
    if (fullSuffix == compactSuffix) {
        Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f, fill = false)) { artistLine() }
            Text(
                text = " • $fullSuffix",
                style = style,
                color = color,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
        return
    }
    Layout(
        modifier = modifier,
        content = {
            artistLine()
            Text(
                if (fullSuffix.isEmpty()) "" else " • $fullSuffix",
                style = style,
                color = color,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (compactSuffix.isEmpty()) "" else " • $compactSuffix",
                style = style,
                color = color,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val full = measurables[1].measure(loose.copy(maxWidth = Constraints.Infinity))
        val compact = measurables[2].measure(loose)
        val artistWidth = measurables[0].maxIntrinsicWidth(constraints.maxHeight)
        val fullFits = artistWidth.toLong() + full.width <= constraints.maxWidth
        val suffix = if (fullFits) full else compact
        val artist = measurables[0].measure(loose.copy(maxWidth = (constraints.maxWidth - suffix.width).coerceAtLeast(0)))
        val width = constraints.constrainWidth(artist.width + suffix.width)
        val height = constraints.constrainHeight(maxOf(artist.height, suffix.height))
        // The final width can select either suffix, so give both a lookahead position.
        val placeBoth = isLookingAhead
        layout(width, height) {
            artist.placeRelative(0, (height - artist.height) / 2)
            if (placeBoth || fullFits) full.placeRelative(artist.width, (height - full.height) / 2)
            if (placeBoth || !fullFits) compact.placeRelative(artist.width, (height - compact.height) / 2)
        }
    }
}

@Composable
fun GridCard(
    title: String,
    subtitle: String,
    thumbnail: String?,
    icon: ImageVector?,
    artistId: String? = null,
    artworkModifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    subtitleModifier: Modifier = Modifier,
    iconModifier: Modifier = Modifier,
    cover: DrawableResource? = null,
    localArtwork: List<String>? = null,
    artworkOverlay: (@Composable BoxScope.() -> Unit)? = null,
    artworkAspectRatio: Float = 1f,
    isPlaylistArtwork: Boolean = false,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    subtitleBadge: (@Composable () -> Unit)? = null,
) {
    val isArtist = artistId != null
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (isArtist) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            Artwork(
                thumbnail,
                icon,
                modifier = Modifier.fillMaxWidth().aspectRatio(artworkAspectRatio).then(artworkModifier),
                cover = cover,
                localArtwork = localArtwork,
                iconSize = 56.dp,
                cornerRadius = 12.dp,
                shape = artistId?.let { artistArtworkShape(it) } ?: RoundedCornerShape(12.dp),
                iconModifier = iconModifier,
                overlay = artworkOverlay,
                isPlaylistArtwork = isPlaylistArtwork,
                isCurrent = isCurrent,
                isPlaying = isPlaying,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 19.sp),
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = if (isArtist) TextAlign.Center else TextAlign.Start,
            modifier = titleModifier.tvCaptionInset(),
        )
        if (subtitleBadge != null) {
            Row(Modifier.tvCaptionInset(), verticalAlignment = Alignment.CenterVertically) {
                subtitleBadge()
                CardSubtitle(subtitle, subtitleModifier.weight(1f, fill = false))
            }
        } else if (subtitle.isNotEmpty()) {
            CardSubtitle(subtitle, subtitleModifier.tvCaptionInset(), if (isArtist) TextAlign.Center else TextAlign.Start)
        }
        Spacer(Modifier.height(GridCaptionSafeSpace))
    }
}

@Composable
fun ListCard(
    title: String,
    subtitle: String,
    thumbnail: String?,
    icon: ImageVector?,
    artistId: String? = null,
    artworkModifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    subtitleModifier: Modifier = Modifier,
    iconModifier: Modifier = Modifier,
    cover: DrawableResource? = null,
    localArtwork: List<String>? = null,
    artworkOverlay: (@Composable BoxScope.() -> Unit)? = null,
    artworkAspectRatio: Float = 1f,
    isPlaylistArtwork: Boolean = false,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    subtitleBadge: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            thumbnail,
            icon,
            modifier = Modifier.squareArtworkSlot(48.dp, artworkAspectRatio).then(artworkModifier),
            iconSize = 24.dp,
            cover = cover,
            localArtwork = localArtwork,
            cornerRadius = ThumbnailCornerRadius,
            shape = artistId?.let { artistArtworkShape(it) } ?: gridCellShape(),
            iconModifier = iconModifier,
            overlay = artworkOverlay,
            isPlaylistArtwork = isPlaylistArtwork,
            isCurrent = isCurrent,
            isPlaying = isPlaying,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 17.sp),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = titleModifier,
            )
            if (subtitleBadge != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    subtitleBadge()
                    CardSubtitle(subtitle, subtitleModifier.weight(1f, fill = false))
                }
            } else if (subtitle.isNotEmpty()) {
                CardSubtitle(subtitle, subtitleModifier)
            }
        }
    }
}

@Composable
private fun CardSubtitle(
    subtitle: String,
    modifier: Modifier,
    textAlign: TextAlign = TextAlign.Start,
) {
    Text(
        subtitle,
        style = MaterialTheme.typography.labelSmall.copy(lineHeight = 12.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = textAlign,
        modifier = modifier,
    )
}

@Composable
fun Artwork(
    thumbnail: String?,
    icon: ImageVector?,
    modifier: Modifier,
    iconSize: Dp,
    cornerRadius: Dp,
    shape: Shape = RoundedCornerShape(cornerRadius),
    iconModifier: Modifier = Modifier,
    cover: DrawableResource? = null,
    localArtwork: List<String>? = null,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
    isPlaylistArtwork: Boolean = false,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
) {
    val artworkShape = animatedCurrentSongArtworkShape(isCurrent, shape)
    val artworkRotation = rememberCurrentSongArtworkRotation(isCurrent, isPlaying)
    val hasRotation by remember(isCurrent, artworkRotation) { derivedStateOf { isCurrent || artworkRotation.value != 0f } }
    Box(modifier) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .then(if (hasRotation) Modifier.turn { artworkRotation.value } else Modifier)
                    .clip(artworkShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                    if (hasRotation) {
                        Modifier.fillMaxSize().graphicsLayer { rotationZ = -artworkRotation.value }
                    } else {
                        Modifier.fillMaxSize()
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (cover != null) {
                    Image(
                        painterResource(cover),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else if (localArtwork != null) {
                    LocalPlaylistArtwork(localArtwork, Modifier.fillMaxSize(), fallbackUrl = thumbnail)
                } else if (isPlaylistArtwork) {
                    PlaylistCoverImage(thumbnail, Modifier.fillMaxSize())
                } else if (thumbnail != null) {
                    AsyncImage(thumbnail, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else if (icon != null) {
                    Icon(
                        icon,
                        contentDescription = null,
                        modifier = Modifier.size(iconSize).then(iconModifier),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }
        overlay?.invoke(this)
    }
}

private val CarouselArtworkRoundedShape = RoundedCornerShape(CarouselItemCornerRadius)

@Composable
fun carouselArtworkShape(item: YTItem): Shape = if (item is ArtistItem) artistArtworkShape(item.id) else CarouselArtworkRoundedShape
