package com.metrolist.shared.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import kotlinx.coroutines.flow.collectLatest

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
    if (remember(id) { derivedStateOf { id in AiSongLabels.hiddenIds } }.value) return true
    if (AiSongLabels.isFreshlyChecked(id)) return false
    if (!LocalRootContentActive.current || LocalContentObscured.current) return false
    val visualWork = LocalVisualWorkActive.current
    LaunchedEffect(id, visualWork) {
        visualWork.collectLatest { visible ->
            if (!visible) return@collectLatest
            // Skip rows that scroll past before the user stops.
            delay(300)
            AiSongLabels.checkVisibleSong(id)
        }
    }
    return false
}
