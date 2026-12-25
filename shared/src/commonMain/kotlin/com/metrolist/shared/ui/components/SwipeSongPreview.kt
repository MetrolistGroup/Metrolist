/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.viewmodels.PlayerViewModel

// Above this luminance, light text on the card drops below a 4.5:1 contrast ratio.
private const val MAX_CARD_LUMINANCE = 0.18f

/** Title and artists of the song an artwork swipe is heading to, on a card tinted with its cover color. */
@Composable
internal fun SwipeSongPreview(
    song: PlayerViewModel.QueueItemUiModel,
    coverColor: Color?,
    horizontalAlignment: Alignment.Horizontal,
    isDownloaded: Boolean,
    modifier: Modifier = Modifier,
) {
    var container = coverColor ?: Color.DarkGray
    while (container.luminance() > MAX_CARD_LUMINANCE) {
        container = lerp(container, Color.Black, 0.1f)
    }
    val content = lerp(container, Color.White, 0.9f)
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        horizontalAlignment = horizontalAlignment,
        modifier =
            modifier
                .padding(16.dp)
                .widthIn(min = 148.dp, max = 200.dp)
                .background(container, RoundedCornerShape(16.dp))
                .padding(16.dp),
    ) {
        Text(
            text = song.title,
            style = MaterialTheme.typography.titleMedium,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.singleLineMarquee(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            song.song?.let { ItemStatusBadges(SongMetadataState.displayed(it), isDownloaded) }
            Text(
                text = song.artists,
                style = MaterialTheme.typography.bodyMedium,
                color = content.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
