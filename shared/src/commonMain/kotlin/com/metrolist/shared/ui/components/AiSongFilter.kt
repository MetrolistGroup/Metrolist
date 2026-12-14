package com.metrolist.shared.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.metrolist.shared.backup.isYouTubeVideoId
import com.metrolist.shared.model.SearchSuggestions
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.settings.AiSongLabels
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.navigation.LocalContentObscured
import com.metrolist.shared.ui.navigation.LocalRootContentActive
import kotlinx.coroutines.delay

@Composable
fun SearchSuggestions.visibleRecommendations(): List<YTItem> {
    val hidden = AiSongLabels.hiddenIds
    return remember(recommendedItems, hidden) {
        if (hidden.isEmpty()) recommendedItems else recommendedItems.filterNot { it is SongItem && it.canCheckAiLabel && it.id in hidden }
    }
}

private val SongItem.canCheckAiLabel get() = !isLocal && !isUploaded && !isUnavailable && !isPodcast

@Composable
fun YTItem.isHiddenByAiLabel(): Boolean {
    if (this !is SongItem || !canCheckAiLabel) return false
    return isHiddenByAiLabel(id)
}

@Composable
internal fun isHiddenByAiLabel(id: String): Boolean {
    if (!Settings.shared.blockAiSlopArtists || !isYouTubeVideoId(id)) return false
    if (id in AiSongLabels.hiddenIds) return true
    if (!LocalRootContentActive.current || LocalContentObscured.current) return false
    val visible by LocalVisualWorkActive.current.collectAsState()
    if (visible) {
        LaunchedEffect(id) {
            // Skip rows that scroll past before the user stops.
            delay(300)
            AiSongLabels.checkVisibleSong(id)
        }
    }
    return false
}
