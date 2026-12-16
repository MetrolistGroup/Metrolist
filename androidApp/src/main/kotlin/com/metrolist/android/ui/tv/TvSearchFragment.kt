package com.metrolist.android.ui.tv

import android.app.AlertDialog
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.metrolist.android.R
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.ui.utils.playSong
import com.metrolist.android.viewmodels.SearchViewModel
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SearchSummary
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.filterAvailableSearchFilters
import com.metrolist.shared.model.toSongItem
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.viewmodels.SearchPresentation
import com.metrolist.shared.viewmodels.SearchViewModel.SearchUiState
import com.metrolist.shared.viewmodels.searchPresentation
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.activityViewModel

/**
 * TV Search. It uses the phone's [SearchViewModel] (shared per activity, so a query survives tab
 * switches). The input field does not open the keyboard when it gains focus: Center or Enter does.
 * History and suggestions are focusable rows, and results are shelves of cards. Songs and episodes
 * play as on the phone; other item types need detail screens that the TV interface does not have
 * yet, so selecting them does nothing.
 */
class TvSearchFragment : Fragment(R.layout.tv_search_fragment) {
    private val viewModel: SearchViewModel by activityViewModel()
    private val playerConnection: PlayerConnection by inject()

    private lateinit var input: EditText
    private lateinit var filtersScroll: HorizontalScrollView
    private lateinit var filters: LinearLayout
    private lateinit var rows: RecyclerView
    private lateinit var results: TvShelfView
    private lateinit var status: TextView
    private lateinit var defaultFocus: TvDefaultFocus
    private val rowAdapter = TvSearchRowAdapter()
    private var syncingInput = false
    private var shownFilters: List<SearchFilter> = emptyList()
    private var lastState = SearchUiState()
    private var wasSubmitted = false
    private var loadMoreFailedShown = false
    private var removeDialog: AlertDialog? = null

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        input = view.findViewById(R.id.tv_search_input)
        filtersScroll = view.findViewById(R.id.tv_search_filters_scroll)
        filters = view.findViewById(R.id.tv_search_filters)
        rows = view.findViewById(R.id.tv_search_rows)
        results = view.findViewById(R.id.tv_search_results)
        status = view.findViewById(R.id.tv_search_status)
        defaultFocus = TvDefaultFocus(view)

        setUpInput()
        rows.layoutManager = LinearLayoutManager(requireContext())
        rows.adapter = rowAdapter
        rowAdapter.onClick = ::onRowClick
        rowAdapter.onMenu = { confirmRemove(it.text) }
        results.onCardClick = ::onCardClick
        results.onNearEnd = ::onNearEnd

        viewModel.shared.refreshSearchHistory()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.shared.uiState.collect(::render)
            }
        }
    }

    override fun onDestroyView() {
        removeDialog?.dismiss()
        removeDialog = null
        hideKeyboard()
        super.onDestroyView()
    }

    private fun setUpInput() {
        // The system keyboard opens only on an explicit Center or Enter, so D-pad traversal through
        // the field never covers the screen.
        input.showSoftInputOnFocus = false
        input.doAfterTextChanged { if (!syncingInput) viewModel.shared.onQueryChange(it.toString()) }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                submit(input.text.toString())
                true
            } else {
                false
            }
        }
        input.setOnKeyListener { _, keyCode, event ->
            val select = keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
            if (select && !isKeyboardVisible()) {
                if (event.action == KeyEvent.ACTION_UP) showKeyboard()
                true
            } else {
                false
            }
        }
    }

    private fun isKeyboardVisible(): Boolean = ViewCompat.getRootWindowInsets(input)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    private fun showKeyboard() {
        requireContext().getSystemService(InputMethodManager::class.java)?.showSoftInput(input, 0)
    }

    private fun hideKeyboard() {
        requireContext().getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
    }

    private fun submit(query: String) {
        hideKeyboard()
        setInputText(query)
        viewModel.shared.searchQuery(query)
    }

    private fun setInputText(text: String) {
        if (input.text.toString() == text) return
        syncingInput = true
        input.setText(text)
        input.setSelection(text.length)
        syncingInput = false
    }

    private fun render(state: SearchUiState) {
        lastState = state
        setInputText(state.query)
        val presentation = searchPresentation(state.query, state.isQuerySubmitted)
        val submitted = presentation == SearchPresentation.RESULTS
        // A new submitted query takes focus to its results once; changing the filter keeps focus on the chip.
        if (submitted && !wasSubmitted) defaultFocus.reset()
        wasSubmitted = submitted

        when (presentation) {
            SearchPresentation.IDLE -> showRows(historyRows(state), emptyMessage = R.string.start_typing_to_search_music)
            SearchPresentation.SUGGESTIONS -> showRows(suggestionRows(state), emptyMessage = null)
            SearchPresentation.RESULTS -> showResults(state)
        }
        showFilters(if (submitted) availableFilters() else emptyList(), state.selectedFilter)
    }

    private fun showRows(
        list: List<TvSearchRow>,
        emptyMessage: Int?,
    ) {
        results.visibility = View.GONE
        results.submitShelves(emptyList())
        rows.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        setStatus(emptyMessage)
        val hadFocus = rows.hasFocus()
        rowAdapter.submitList(list) {
            if (hadFocus && !rows.hasFocus()) rows.firstFocusableRow()?.requestFocus()
        }
    }

    private fun historyRows(state: SearchUiState): List<TvSearchRow> {
        if (state.searchHistory.isEmpty()) return emptyList()
        return buildList {
            add(TvSearchRow.Header(ID_HISTORY_HEADER, getString(R.string.recent_searches)))
            state.searchHistory.forEach { add(TvSearchRow.Query("$ID_QUERY_PREFIX$it", it, removable = true)) }
            add(TvSearchRow.ClearHistory(ID_CLEAR_HISTORY, getString(R.string.clear_search_history)))
        }
    }

    private fun suggestionRows(state: SearchUiState): List<TvSearchRow> {
        val queries =
            state.searchSuggestions
                ?.queries
                .orEmpty()
                .ifEmpty { listOf(state.query) }
                .take(MAX_SUGGESTIONS)
        return buildList {
            add(TvSearchRow.Header(ID_SUGGESTIONS_HEADER, getString(R.string.suggestions)))
            queries.distinct().forEach { add(TvSearchRow.Query("$ID_QUERY_PREFIX$it", it, removable = false)) }
        }
    }

    private fun onRowClick(row: TvSearchRow) {
        when (row) {
            is TvSearchRow.Query -> submit(row.text)
            is TvSearchRow.ClearHistory -> confirmClearHistory()
            is TvSearchRow.Header -> Unit
        }
    }

    private fun confirmRemove(query: String) {
        showConfirmation(
            title = getString(R.string.remove_recent_search_question),
            message = getString(R.string.remove_recent_search_description, query),
            action = getString(R.string.remove),
        ) { viewModel.shared.removeSearchHistoryItem(query) }
    }

    private fun confirmClearHistory() {
        showConfirmation(
            title = getString(R.string.clear_recent_searches_question),
            message = getString(R.string.delete_all_recent_searches_question),
            action = getString(R.string.clear),
            onConfirm = viewModel.shared::clearSearchHistory,
        )
    }

    private fun showConfirmation(
        title: String,
        message: String,
        action: String,
        onConfirm: () -> Unit,
    ) {
        removeDialog?.dismiss()
        removeDialog =
            AlertDialog
                .Builder(requireContext())
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(action) { _, _ -> onConfirm() }
                .setNegativeButton(R.string.cancel, null)
                .show()
    }

    private fun showResults(state: SearchUiState) {
        rows.visibility = View.GONE
        rowAdapter.submitList(emptyList())
        val shelves = if (state.isSearching) emptyList() else resultShelves(state)
        results.visibility = if (shelves.isEmpty()) View.GONE else View.VISIBLE
        results.submitShelves(shelves)
        if (state.loadMoreFailed && !loadMoreFailedShown) {
            Toast.makeText(requireContext(), R.string.search_load_more_failed, Toast.LENGTH_SHORT).show()
        }
        loadMoreFailedShown = state.loadMoreFailed

        val loaded = if (state.selectedFilter == null) state.searchSummary != null else state.filteredResults != null
        val message =
            when {
                state.isSearching -> R.string.loading
                state.searchFailed -> R.string.search_online_failed
                shelves.isEmpty() && loaded -> R.string.search_no_results
                else -> null
            }
        setStatus(message, retryable = message == R.string.search_online_failed)
        defaultFocus.onDataArrived(shelves.isNotEmpty(), results::defaultFocusTarget)
    }

    private fun setStatus(
        message: Int?,
        retryable: Boolean = false,
    ) {
        status.visibility = if (message == null) View.GONE else View.VISIBLE
        status.isFocusable = retryable
        status.isClickable = retryable
        status.setOnClickListener { if (retryable) retrySearch() }
        if (message != null) status.setText(message)
    }

    private fun retrySearch() {
        selectFilter(lastState.selectedFilter)
    }

    private fun resultShelves(state: SearchUiState): List<TvShelf> {
        val filter = state.selectedFilter
        if (filter == null) {
            return state.searchSummary
                ?.summaries
                .orEmpty()
                .mapIndexed { index, summary -> TvShelf("$ID_SUMMARY_PREFIX$index", sectionTitle(summary), summary.items.toTvCards(null)) }
                .filter { it.cards.isNotEmpty() }
        }
        // A filtered search is one long list. It is split into rows so Up and Down move through it and reaching the end loads more.
        val cards =
            state.filteredResults
                ?.items
                .orEmpty()
                .toTvCards(null)
        return cards.chunked(CARDS_PER_ROW).mapIndexed { index, row ->
            TvShelf("$ID_RESULTS_PREFIX$index", if (index == 0) filterLabel(filter) else null, row)
        }
    }

    private fun onNearEnd() {
        val state = lastState
        if (state.selectedFilter == null || state.filteredResults?.continuation == null) return
        if (state.loadMoreFailed) viewModel.shared.retryLoadMoreFilteredResults() else viewModel.shared.loadMoreFilteredResults()
    }

    private fun onCardClick(
        shelfId: String,
        card: TvCard,
    ) {
        when (val item = card.payload) {
            is SongItem -> {
                hideKeyboard()
                viewModel.shared.addPlayedSearchSong(item)
                playSong(
                    item,
                    playerConnection,
                    viewLifecycleOwner.lifecycleScope,
                    startVideo =
                        lastState.selectedFilter == SearchFilter.VIDEO,
                )
            }

            is EpisodeItem -> {
                playSong(item.toSongItem(), playerConnection, viewLifecycleOwner.lifecycleScope)
            }

            else -> {
                Unit
            }
        }
    }

    private fun availableFilters(): List<SearchFilter> =
        SearchFilter.entries.toList().filterAvailableSearchFilters(Settings.shared.hideVideoSongs, Settings.shared.hidePodcasts)

    private fun selectFilter(filter: SearchFilter?) {
        if (filter == null) viewModel.shared.clearFilter() else viewModel.shared.searchFiltered(filter)
    }

    /** Rebuilds the chip row only when the available filters change, so a focused chip keeps its view. */
    private fun showFilters(
        available: List<SearchFilter>,
        selected: SearchFilter?,
    ) {
        filtersScroll.visibility = if (available.isEmpty()) View.GONE else View.VISIBLE
        if (available != shownFilters) {
            shownFilters = available
            filters.removeAllViews()
            val spacing = resources.getDimensionPixelSize(R.dimen.tv_tab_spacing)
            (listOf<SearchFilter?>(null) + available).forEachIndexed { index, filter ->
                val chip =
                    TextView(requireContext(), null, 0, R.style.TvTab).apply {
                        tag = filter
                        text = filter?.let(::filterLabel) ?: getString(R.string.filter_all)
                        setOnClickListener { selectFilter(filter) }
                    }
                filters.addView(
                    chip,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        if (index > 0) marginStart = spacing
                    },
                )
            }
        }
        for (index in 0 until filters.childCount) {
            val chip = filters.getChildAt(index)
            chip.isSelected = chip.tag == selected
        }
    }

    private fun filterLabel(filter: SearchFilter): String =
        getString(
            when (filter) {
                SearchFilter.SONG -> R.string.tracks
                SearchFilter.VIDEO -> R.string.filter_videos
                SearchFilter.ALBUM -> R.string.albums
                SearchFilter.ARTIST -> R.string.artists
                SearchFilter.FEATURED_PLAYLIST -> R.string.filter_featured_playlists
                SearchFilter.COMMUNITY_PLAYLIST -> R.string.filter_community_playlists
                SearchFilter.PODCAST -> R.string.podcasts
                SearchFilter.EPISODE -> R.string.filter_episodes
                SearchFilter.PROFILE -> R.string.profiles
            },
        )

    private fun sectionTitle(summary: SearchSummary): String? {
        val title = summary.title
        val res =
            when {
                summary.isTopResult -> R.string.top_results
                title.equals("Songs", ignoreCase = true) -> R.string.tracks
                title.equals("Videos", ignoreCase = true) -> R.string.filter_videos
                title.equals("Albums", ignoreCase = true) -> R.string.albums
                title.equals("Artists", ignoreCase = true) -> R.string.artists
                title.equals("Playlists", ignoreCase = true) -> R.string.playlists
                title.equals("Podcasts", ignoreCase = true) -> R.string.podcasts
                title.equals("Episodes", ignoreCase = true) -> R.string.filter_episodes
                title.equals("Browse", ignoreCase = true) -> R.string.browse
                title.equals("Verified Artists", ignoreCase = true) -> R.string.verified_artists
                else -> null
            }
        return res?.let(::getString) ?: title.takeIf(String::isNotBlank)
    }

    private companion object {
        const val MAX_SUGGESTIONS = 5
        const val CARDS_PER_ROW = 5
        const val ID_HISTORY_HEADER = "history_header"
        const val ID_SUGGESTIONS_HEADER = "suggestions_header"
        const val ID_CLEAR_HISTORY = "clear_history"
        const val ID_QUERY_PREFIX = "query_"
        const val ID_SUMMARY_PREFIX = "summary_"
        const val ID_RESULTS_PREFIX = "results_"
    }
}
