/**
 * Ganda Som (fork of Metrolist) (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.displayThumbnailUrl
import com.metrolist.shared.ui.components.AutoPlaylistThumbnail
import com.metrolist.shared.ui.components.CollectionPreviews
import com.metrolist.shared.ui.components.PlaylistCoverImage
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.components.isAutoPlaylistIcon
import com.metrolist.shared.ui.components.localizedBuiltinPlaylist

private const val SHORTCUT_COLUMNS = 2
private const val SHORTCUT_MAX_ITEMS = 8

/**
 * Ganda Som's phone Home opens with Spotify-style shortcuts: two columns of compact
 * cards (artwork on the left, title on the right) for the Speed Dial items.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeShortcutGrid(
    items: List<YTItem>,
    onItemClick: (YTItem) -> Unit,
    onItemLongClick: ((YTItem) -> Unit)?,
    currentSongId: State<String?>,
    isItemEnabled: (YTItem) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val shortcuts = items.take(SHORTCUT_MAX_ITEMS)
    if (shortcuts.isEmpty()) return
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        shortcuts.chunked(SHORTCUT_COLUMNS).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { item ->
                    HomeShortcutCard(
                        item = item,
                        isCurrent = currentSongId.value == item.id,
                        enabled = isItemEnabled(item),
                        onClick = { onItemClick(item) },
                        onLongClick = onItemLongClick?.let { { it(item) } },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size < SHORTCUT_COLUMNS) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeShortcutCard(
    item: YTItem,
    isCurrent: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val displayItem = if (item is PlaylistItem) localizedBuiltinPlaylist(item) else item
    val shape = RoundedCornerShape(6.dp)
    Row(
        modifier =
            modifier
                .height(56.dp)
                .graphicsLayer { alpha = if (enabled) 1f else 0.38f }
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .combinedClickable(
                    enabled = enabled,
                    onClick = {
                        CollectionPreviews.record(item)
                        onClick()
                    },
                    onLongClick = onLongClick,
                ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(56.dp)) {
            when {
                displayItem is PlaylistItem -> {
                    PlaylistCoverImage(displayItem, Modifier.fillMaxSize())
                }

                displayItem.thumbnail.isAutoPlaylistIcon() -> {
                    AutoPlaylistThumbnail(displayItem.thumbnail, Modifier.fillMaxSize())
                }

                else -> {
                    AsyncImage(
                        url = displayItem.displayThumbnailUrl,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = displayItem.title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 8.dp),
        )
    }
}
