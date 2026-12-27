package com.metrolist.shared.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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

// Search suggestions are a feed, so labeled songs stay out of them.
@Composable
fun SearchSuggestions.visibleRecommendations(): List<YTItem> = recommendedItems.withoutAiLabeled()

/** Drops songs labeled after the feed loaded. Feeds filter known labels earlier through BlockedContent.feedSnapshot. */
@Composable
fun <T : YTItem> List<T>.withoutAiLabeled(): List<T> {
    val labeled = aiLabeledIds()
    return remember(this, labeled) {
        if (labeled.isEmpty()) this else filterNot { it is SongItem && it.canCheckAiLabel && it.id in labeled }
    }
}

@Composable
internal fun aiLabeledIds(): Set<String> =
    if (Settings.shared.blockAiSlopArtists) AiSongLabels.labels.collectAsState().value else emptySet()

private val SongItem.canCheckAiLabel get() = !isLocal && !isUploaded && !isUnavailable && !isPodcast

/**
 * Whether YouTube Music labels this song as AI-generated. Starts a background check while the row is visible.
 * Feeds hide labeled rows; the user's own collections and search results show them with [AiBadge].
 */
@Composable
fun YTItem.isAiLabeled(): Boolean {
    if (this !is SongItem || !canCheckAiLabel) return false
    return isAiLabeled(id)
}

@Composable
internal fun isAiLabeled(id: String): Boolean {
    if (!Settings.shared.blockAiSlopArtists || !isYouTubeVideoId(id)) return false
    val labels = AiSongLabels.labels.collectAsState()
    if (remember(id, labels) { derivedStateOf { id in labels.value } }.value) return true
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
