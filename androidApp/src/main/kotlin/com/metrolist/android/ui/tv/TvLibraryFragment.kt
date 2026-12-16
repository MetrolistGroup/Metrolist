package com.metrolist.android.ui.tv

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.metrolist.android.R
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.viewmodels.LibraryViewModel
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PlaylistSongSort
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.settings.ArtistNameAliases
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.HiddenLibraryItems
import com.metrolist.shared.settings.LibraryContentSort
import com.metrolist.shared.settings.LibraryFilterType
import com.metrolist.shared.settings.LibrarySorting
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.initialLibraryFilter
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.screens.LibraryFilter
import com.metrolist.shared.ui.screens.LibrarySortType
import com.metrolist.shared.ui.screens.defaultDirection
import com.metrolist.shared.ui.screens.isAvailableFor
import com.metrolist.shared.viewmodels.LibraryPresentationInput
import com.metrolist.shared.viewmodels.LibraryViewModel.LibraryUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.activityViewModel

/**
 * TV Library. It filters, sorts and hides items with the phone Library's [LibraryViewModel] and
 * presentation code, and shows them as rows of cards. Songs play as a queue; other item types need
 * detail screens that the TV interface does not have yet, so selecting them does nothing.
 */
class TvLibraryFragment : Fragment(R.layout.tv_library_fragment) {
    private val viewModel: LibraryViewModel by activityViewModel()
    private val playerConnection: PlayerConnection by inject()

    private lateinit var filterRow: LinearLayout
    private lateinit var sortButton: TextView
    private lateinit var orderButton: TextView
    private lateinit var shelfView: TvShelfView
    private lateinit var status: TextView
    private lateinit var defaultFocus: TvDefaultFocus

    private val filter = MutableStateFlow(initialFilter())
    private val sortRevision = MutableStateFlow(0)
    private val filterChips = LinkedHashMap<LibraryFilter, TextView>()
    private var displayedItems: List<YTItem> = emptyList()

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        filterRow = view.findViewById(R.id.tv_library_filters)
        sortButton = view.findViewById(R.id.tv_library_sort)
        orderButton = view.findViewById(R.id.tv_library_order)
        shelfView = view.findViewById(R.id.tv_library_shelves)
        status = view.findViewById(R.id.tv_library_status)
        defaultFocus = TvDefaultFocus(view)
        shelfView.onCardClick = ::onCardClick
        status.setOnClickListener { viewModel.shared.refresh() }
        sortButton.setOnClickListener { showSortDialog() }
        orderButton.setOnClickListener { reverseOrder() }
        buildFilterChips()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.shared.setActive(true)
                try {
                    val settingsChanges =
                        combine(HiddenLibraryItems.version, BlockedContent.version, sortRevision) { hidden, blocked, sort ->
                            Triple(hidden, blocked, sort)
                        }
                    combine(viewModel.shared.uiState, filter, SongLikeState.likedSongsFlow, settingsChanges) { state, selected, liked, _ ->
                        Snapshot(state, selected.takeUnless { it == LibraryFilter.PODCASTS && Settings.shared.hidePodcasts }, liked)
                    }.collectLatest(::render)
                } finally {
                    viewModel.shared.setActive(false)
                }
            }
        }
    }

    private class Snapshot(
        val state: LibraryUiState,
        val filter: LibraryFilter?,
        val likedSongs: List<SongItem>,
    )

    private suspend fun render(snapshot: Snapshot) {
        val selected = snapshot.filter
        val sorting = Settings.shared.librarySorting(selected.toFilterType())
        val sortType = LibrarySortType.valueOf(sorting.sort.name).takeIf { it.isSupported(selected) } ?: LibrarySortType.RECENTLY_ADDED
        updateControls(selected, sortType, sorting.direction)

        val state = snapshot.state
        val items = selected.sourceItems(state, snapshot.likedSongs)
        val playbackSort =
            when (sortType) {
                LibrarySortType.MOST_PLAYED -> PlaylistSongSort.MOST_PLAYED
                LibrarySortType.PLAYTIME -> PlaylistSongSort.LISTENING_TIME.takeIf { selected == LibraryFilter.TRACKS }
                LibrarySortType.LAST_USED -> PlaylistSongSort.LAST_USED
                else -> null
            }
        val artistAliases =
            if (sortType == LibrarySortType.NAME && (selected == null || selected == LibraryFilter.ARTISTS)) {
                ArtistNameAliases.aliases
            } else {
                emptyMap()
            }
        val input =
            LibraryPresentationInput(
                items = items,
                filter = selected,
                hiddenItemKeys = HiddenLibraryItems.keys(),
                sortType = sortType,
                sortDirection = sorting.direction,
                manualOrder = Settings.shared.libraryManualOrder,
                contentFilterVersion = BlockedContent.version.value,
                searchQuery = "",
                contentMatchedSongs = emptyList(),
                artistAliases = artistAliases,
                playbackValues = playbackSort?.let { SongMetadataState.playbackValuesSnapshot(it) }.orEmpty(),
                downloadedAlbumSongIds = state.downloadedAlbumSongIds,
            )
        val prepared = viewModel.shared.presentation.prepare(input)
        displayedItems = prepared
        shelfView.submitShelves(prepared.toRows())
        showStatus(state, hasContent = prepared.isNotEmpty())
        defaultFocus.onDataArrived(prepared.isNotEmpty(), shelfView::defaultFocusTarget)
    }

    private fun showStatus(
        state: LibraryUiState,
        hasContent: Boolean,
    ) {
        val message =
            when {
                hasContent -> null
                state.isLoading -> R.string.loading
                state.error -> R.string.library_load_failed
                else -> R.string.library_empty
            }
        val retryable = message == R.string.library_load_failed
        status.visibility = if (message == null) View.GONE else View.VISIBLE
        status.isFocusable = retryable
        status.isClickable = retryable
        if (message != null) status.setText(message)
    }

    private fun updateControls(
        selected: LibraryFilter?,
        sortType: LibrarySortType,
        direction: SortDirection,
    ) {
        filterChips.forEach { (option, chip) -> chip.isSelected = option == selected }
        sortButton.text = getString(R.string.tv_library_sort_by, sortLabel(sortType))
        orderButton.setText(
            if (direction == SortDirection.ASCENDING) R.string.tv_library_order_ascending else R.string.tv_library_order_descending,
        )
        // A manual order has no direction to reverse.
        val reversible = sortType != LibrarySortType.MANUAL
        orderButton.isEnabled = reversible
        orderButton.isFocusable = reversible
        orderButton.isClickable = reversible
    }

    private fun buildFilterChips() {
        val spacing = resources.getDimensionPixelSize(R.dimen.tv_tab_spacing)
        filterChipOptions().forEachIndexed { index, option ->
            val chip =
                TextView(requireContext(), null, 0, R.style.TvTab).apply {
                    id = View.generateViewId()
                    setText(filterLabel(option))
                    setOnClickListener { selectFilter(option) }
                }
            filterRow.addView(
                chip,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (index > 0) marginStart = spacing
                },
            )
            filterChips[option] = chip
        }
    }

    /** Same chips and order as the phone Library header. */
    private fun filterChipOptions(): List<LibraryFilter> =
        LibraryFilter.entries
            .filterNot { it == LibraryFilter.TRACKS || (it == LibraryFilter.PODCASTS && Settings.shared.hidePodcasts) } +
            LibraryFilter.TRACKS

    private fun selectFilter(option: LibraryFilter) {
        val next = option.takeUnless { it == filter.value }
        filter.value = next
        Settings.shared.libraryFilter = next.toFilterType()
    }

    private fun showSortDialog() {
        val selected = filter.value
        val currentSort = Settings.shared.librarySorting(selected.toFilterType())
        val current = currentSort.sort.name
        val options = LibrarySortType.entries.filter { it.isSupported(selected) }
        AlertDialog
            .Builder(requireContext())
            .setTitle(R.string.sort_options)
            .setSingleChoiceItems(options.map(::sortLabel).toTypedArray(), options.indexOfFirst { it.name == current }) { dialog, which ->
                val option = options[which]
                Settings.shared.setLibrarySorting(
                    selected.toFilterType(),
                    LibrarySorting(LibraryContentSort.valueOf(option.name), option.defaultDirection),
                )
                sortRevision.value++
                dialog.dismiss()
            }.show()
    }

    private fun reverseOrder() {
        val type = filter.value.toFilterType()
        val sorting = Settings.shared.librarySorting(type)
        val reversed = if (sorting.direction == SortDirection.ASCENDING) SortDirection.DESCENDING else SortDirection.ASCENDING
        Settings.shared.setLibrarySorting(type, sorting.copy(direction = reversed))
        sortRevision.value++
    }

    private fun onCardClick(
        shelfId: String,
        card: TvCard,
    ) {
        val song = card.payload as? SongItem ?: return
        val songs = displayedItems.filterIsInstance<SongItem>()
        playerConnection.playQueue(songs, songs.indexOfFirst { it.id == song.id }.coerceAtLeast(0))
    }

    /** Lays the items out as a grid: one shelf per row, as many cards as fit the content width. */
    private fun List<YTItem>.toRows(): List<TvShelf> {
        val columns = columnCount()
        return chunked(columns).mapIndexed { index, row ->
            TvShelf(
                id = "row_$index",
                title = null,
                cards = row.map { it.toTvCard(it.tvCardId(), enabled = !it.isUnavailable) },
            )
        }
    }

    private fun columnCount(): Int {
        val metrics = resources.displayMetrics
        val available =
            metrics.widthPixels - 2 * resources.getDimensionPixelSize(R.dimen.tv_safe_horizontal) -
                2 * resources.getDimensionPixelSize(R.dimen.tv_row_padding)
        val cell = resources.getDimensionPixelSize(R.dimen.tv_card_width) + resources.getDimensionPixelSize(R.dimen.tv_card_spacing)
        return (available / cell).coerceAtLeast(1)
    }

    /** The phone's per-filter item source: the album page, downloads, or liked songs replace the general list. */
    private fun LibraryFilter?.sourceItems(
        state: LibraryUiState,
        likedSongs: List<SongItem>,
    ): List<YTItem> =
        when (this) {
            LibraryFilter.ALBUMS -> {
                state.albums
            }

            LibraryFilter.DOWNLOADED -> {
                // downloadedAlbums includes partly downloaded albums, which keep isDownloaded false.
                val saved =
                    (state.items + state.albums).filter {
                        (it is AlbumItem && it.isDownloaded) || (it is PlaylistItem && it.isDownloaded)
                    }
                state.downloadedAlbums + saved + state.downloadedSongs
            }

            LibraryFilter.LIKED -> {
                val stored = (state.items.filterIsInstance<SongItem>() + state.downloadedSongs).associateBy(SongItem::id)
                likedSongs.map { stored[it.id] ?: it }
            }

            else -> {
                state.items
            }
        }

    /** Ordering by recent plays needs album and playlist play times that only the phone UI observes. */
    private fun LibrarySortType.isSupported(filter: LibraryFilter?) = this != LibrarySortType.RECENTLY_PLAYED && isAvailableFor(filter)

    private fun filterLabel(filter: LibraryFilter): Int =
        when (filter) {
            LibraryFilter.TRACKS -> R.string.tracks
            LibraryFilter.PLAYLISTS -> R.string.playlists
            LibraryFilter.ARTISTS -> R.string.artists
            LibraryFilter.ALBUMS -> R.string.albums
            LibraryFilter.PODCASTS -> R.string.podcasts
            LibraryFilter.DOWNLOADED -> R.string.filter_downloaded
            LibraryFilter.LIKED -> R.string.liked
        }

    private fun sortLabel(sort: LibrarySortType): String =
        getString(
            when (sort) {
                LibrarySortType.DOWNLOADED -> R.string.filter_downloaded
                LibrarySortType.RECENTLY_ADDED -> R.string.sort_by_create_date
                LibrarySortType.NAME -> R.string.sort_by_name
                LibrarySortType.LAST_UPDATED -> R.string.library_sort_updated
                LibrarySortType.ARTIST -> R.string.artist
                LibrarySortType.YEAR -> R.string.sort_by_year
                LibrarySortType.SONG_COUNT -> R.string.songs
                LibrarySortType.LENGTH -> R.string.duration
                LibrarySortType.PLAYTIME -> R.string.history_sort_listening_time
                LibrarySortType.MANUAL -> R.string.manual
                LibrarySortType.MOST_PLAYED -> R.string.collection_sort_most_played
                LibrarySortType.LAST_USED -> R.string.stored_sort_last_used
                LibrarySortType.RECENTLY_PLAYED -> R.string.recently_played
            },
        )

    private fun LibraryFilter?.toFilterType(): LibraryFilterType = this?.let { LibraryFilterType.valueOf(it.name) } ?: LibraryFilterType.ALL

    private companion object {
        fun initialFilter(): LibraryFilter? =
            when (val type = Settings.shared.initialLibraryFilter()) {
                LibraryFilterType.DEFAULT, LibraryFilterType.ALL -> null
                else -> LibraryFilter.valueOf(type.name)
            }
    }
}
