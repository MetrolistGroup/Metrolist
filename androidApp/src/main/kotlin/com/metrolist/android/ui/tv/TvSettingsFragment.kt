package com.metrolist.android.ui.tv

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.metrolist.android.R
import com.metrolist.shared.ui.settings.SettingsControl
import com.metrolist.shared.ui.settings.SettingsItemRegistration
import com.metrolist.shared.ui.settings.SettingsPageId

/**
 * TV Settings. The left pane lists the pages of the shared settings registry, the right pane lists the rows of
 * the selected page. The registry is the one the phone and desktop use, so every setting stays reachable.
 *
 * Switches toggle on Center. Choices, text and confirmations open focusable dialogs. Sliders step with Left and
 * Right. Rows with no XML equivalent (custom rows, and pages such as storage or backup) show their Compose
 * content in a dialog. Back leaves a sub-page, then returns focus from the rows to the page list.
 */
class TvSettingsFragment : Fragment(R.layout.tv_settings_fragment) {
    private val revision = mutableIntStateOf(0)
    private val model = mutableStateOf<TvSettingsModel?>(null)

    /** Pages shown in the right pane, root first. */
    private var stack: List<SettingsPageId> = emptyList()

    /** Row ids that opened each sub-page of [stack], so Back can focus the row again. */
    private var openedFrom: List<String> = emptyList()
    private val pendingSliders = HashMap<String, Float>()

    private lateinit var pagesView: TvSettingsRecyclerView
    private lateinit var rowsView: TvSettingsRecyclerView
    private lateinit var pagesAdapter: TvSettingsPagesAdapter
    private lateinit var rowsAdapter: TvSettingsRowsAdapter
    private lateinit var defaultFocus: TvDefaultFocus
    private var focusListener: ViewTreeObserver.OnGlobalFocusChangeListener? = null

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        pagesView = view.findViewById(R.id.tv_settings_pages)
        rowsView = view.findViewById(R.id.tv_settings_rows)
        defaultFocus = TvDefaultFocus(view)
        stack = emptyList()
        openedFrom = emptyList()

        pagesAdapter = TvSettingsPagesAdapter(onPageFocused = ::showRootPage, onPageClick = ::onPageClick)
        rowsAdapter = TvSettingsRowsAdapter(onClick = ::onRowClick, onStep = ::onSliderStep)
        setUpList(pagesView, pagesAdapter, pagesAdapter::isFocusableAt) { pagesAdapter.positionOf(stack.firstOrNull()) }
        setUpList(rowsView, rowsAdapter, rowsAdapter::isFocusableAt) { rowsAdapter.firstFocusablePosition() }

        val backCallback =
            object : OnBackPressedCallback(false) {
                override fun handleOnBackPressed() {
                    if (stack.size > 1) popPage() else pagesView.requestFocus()
                }
            }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)
        val listener = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ -> backCallback.isEnabled = rowsView.hasFocus() }
        focusListener = listener
        view.viewTreeObserver.addOnGlobalFocusChangeListener(listener)

        val registryView =
            createTvSettingsRegistryView(requireActivity(), revision) { published ->
                model.value = published
                render(published)
            }
        (view as FrameLayout).addView(registryView, ViewGroup.LayoutParams(0, 0))
    }

    override fun onDestroyView() {
        focusListener?.let { listener -> view?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnGlobalFocusChangeListener(listener) }
        focusListener = null
        super.onDestroyView()
    }

    private fun setUpList(
        list: TvSettingsRecyclerView,
        listAdapter: RecyclerView.Adapter<*>,
        focusableAt: (Int) -> Boolean,
        preferred: () -> Int,
    ) {
        list.layoutManager = LinearLayoutManager(requireContext())
        list.adapter = listAdapter
        list.isFocusableAt = focusableAt
        list.preferredPosition = preferred
        // A changed row keeps its view, so it keeps focus.
        (list.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
    }

    private fun render(published: TvSettingsModel) {
        val registry = published.registry
        val rootPages = registry.rootGroups.flatMap { it.pages }.filter { registry[it] != null }
        pagesAdapter.submit(
            registry.rootGroups.flatMap { group ->
                val pages = group.pages.mapNotNull(registry::get)
                if (pages.isEmpty()) {
                    emptyList()
                } else {
                    listOf<TvSettingsPageRow>(TvSettingsPageRow.Group("group:${group.title}", group.title)) +
                        pages.map { TvSettingsPageRow.Page(it.id, it.title, it.subtitle) }
                }
            },
        )
        if (stack.isEmpty() || stack.any { registry[it] == null }) {
            stack = listOfNotNull(rootPages.firstOrNull())
            openedFrom = emptyList()
        }
        pagesAdapter.selectedPage = stack.firstOrNull()
        pendingSliders.clear()
        renderRows()
        defaultFocus.onDataArrived(hasData = stack.isNotEmpty()) { pagesView.preferredFocusTarget() }
    }

    private fun TvSettingsRecyclerView.preferredFocusTarget(): View? =
        findViewHolderForAdapterPosition(pagesAdapter.positionOf(stack.firstOrNull()))?.itemView

    private fun renderRows() {
        val page = stack.lastOrNull()?.let { model.value?.registry?.get(it) } ?: return
        val hadFocus = rowsView.hasFocus()
        rowsAdapter.submit(buildTvSettingsRows(page, pendingSliders))
        // Rows can disappear, such as the groups under a main switch. Do not leave focus on nothing.
        if (hadFocus) rowsView.post { if (!rowsView.hasFocus()) focusRows() }
    }

    private fun showRootPage(pageId: SettingsPageId) {
        if (stack.firstOrNull() == pageId) return
        stack = listOf(pageId)
        openedFrom = emptyList()
        pagesAdapter.selectedPage = pageId
        pendingSliders.clear()
        renderRows()
        rowsView.scrollToPosition(0)
    }

    private fun onPageClick(pageId: SettingsPageId) {
        showRootPage(pageId)
        val page = model.value?.registry?.get(pageId)
        if (page?.custom == true) openCustomPage(pageId, restoreFocusTo = null) else rowsView.post { focusRows() }
    }

    private fun focusRows() {
        rowsView.requestFocus()
    }

    private fun pushPage(
        pageId: SettingsPageId,
        fromRowId: String,
    ) {
        stack = stack + pageId
        openedFrom = openedFrom + fromRowId
        pendingSliders.clear()
        renderRows()
        rowsView.scrollToPosition(0)
        rowsView.post { focusRows() }
    }

    private fun popPage() {
        val returnTo = openedFrom.lastOrNull()
        stack = stack.dropLast(1)
        openedFrom = openedFrom.dropLast(1)
        pendingSliders.clear()
        renderRows()
        returnTo?.let(::focusRow)
    }

    private fun focusRow(id: String) {
        val position = rowsAdapter.positionOf(id)
        if (position < 0) return focusRows()
        rowsView.scrollToPosition(position)
        rowsView.post { (rowsView.findViewHolderForAdapterPosition(position)?.itemView ?: return@post).requestFocus() }
    }

    private fun currentItem(rowId: String): SettingsItemRegistration? {
        val page = stack.lastOrNull() ?: return null
        return model.value?.item(page, rowId)
    }

    private fun bumpRevision() {
        revision.intValue++
    }

    private fun onRowClick(rowId: String) {
        val published = model.value ?: return
        val pageId = stack.lastOrNull() ?: return
        if (rowId == openPageRowId(pageId)) return openCustomPage(pageId, restoreFocusTo = rowId)
        val item = currentItem(rowId) ?: return
        val context = requireContext()
        val restoreFocus = { focusRow(rowId) }
        when (item.control) {
            SettingsControl.SWITCH, SettingsControl.MAIN_SWITCH -> {
                item.onCheckedChange?.invoke(item.checked != true)
                bumpRevision()
            }

            SettingsControl.CHOICE -> {
                TvSettingsDialogs
                    .choice(
                        context,
                        item.title,
                        item.choices,
                        item.selectedChoiceId,
                        onSelected = {
                            item.onChoiceSelected?.invoke(it)
                            bumpRevision()
                        },
                        onDismiss = restoreFocus,
                    ).show()
            }

            SettingsControl.TEXT -> {
                TvSettingsDialogs
                    .text(
                        context,
                        item,
                        onDone = {
                            item.onTextChanged?.invoke(it)
                            bumpRevision()
                        },
                        onDismiss = restoreFocus,
                    ).show()
            }

            SettingsControl.ACTION -> {
                if (item.confirmationMessage == null) {
                    item.onClick?.invoke()
                    bumpRevision()
                } else {
                    TvSettingsDialogs
                        .confirm(
                            context,
                            item.title,
                            item.confirmationMessage,
                            item.valueLabel ?: getString(R.string.clear),
                            onConfirm = {
                                item.onClick?.invoke()
                                bumpRevision()
                            },
                            onDismiss = restoreFocus,
                        ).show()
                }
            }

            SettingsControl.NAVIGATION -> {
                val destination = item.destination ?: return
                if (destination in published.host.externalPages) {
                    published.host.onOpenPage(destination)
                } else if (published.registry[destination]?.custom == true) {
                    openCustomPage(destination, restoreFocusTo = rowId)
                } else if (published.registry[destination] != null) {
                    pushPage(destination, rowId)
                }
            }

            SettingsControl.CUSTOM -> {
                showTvCustomItemDialog(
                    requireActivity(),
                    model,
                    pageId,
                    rowId,
                    onChanged = ::bumpRevision,
                    onDismiss = restoreFocus,
                )
            }

            SettingsControl.SLIDER -> {
                Unit
            }
        }
    }

    private fun openCustomPage(
        pageId: SettingsPageId,
        restoreFocusTo: String?,
    ) {
        val published = model.value ?: return
        if (pageId in published.host.externalPages) return published.host.onOpenPage(pageId)
        showTvCustomPageDialog(
            requireActivity(),
            model,
            pageId,
            onDismiss = {
                bumpRevision()
                if (restoreFocusTo != null) focusRow(restoreFocusTo) else pagesView.post { pagesView.requestFocus() }
            },
        )
    }

    /** Left and Right on a slider row. The new value applies at once, as on the phone's inline sliders. */
    private fun onSliderStep(
        rowId: String,
        direction: Int,
    ): Boolean {
        val item = currentItem(rowId) ?: return true
        val current = pendingSliders[rowId] ?: item.sliderValue ?: return true
        val next = item.steppedSliderValue(current, direction) ?: return true
        if (next == current) return true
        pendingSliders[rowId] = next
        item.onSliderChanged?.invoke(next)
        renderRows()
        bumpRevision()
        return true
    }
}
