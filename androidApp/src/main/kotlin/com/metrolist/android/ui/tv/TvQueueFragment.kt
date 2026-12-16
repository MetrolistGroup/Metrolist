package com.metrolist.android.ui.tv

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.metrolist.android.R
import com.metrolist.android.listentogether.AndroidListenTogetherManager
import com.metrolist.shared.ui.player.TvQueueMovement
import com.metrolist.shared.utils.formatQueueDuration
import com.metrolist.shared.viewmodels.PlayerViewModel
import com.metrolist.shared.viewmodels.PlayerViewModel.PlayerUiState
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * The playback queue with explicit grab-to-reorder. Center grabs the focused track, Up and Down move
 * it one place each, Center drops it and Back puts it back where it was. A long press on Center or
 * Menu plays the focused track. Moves are applied to the live queue through [PlayerViewModel], and
 * the position rules come from the shared [TvQueueMovement]. Listen Together guests cannot grab.
 */
class TvQueueFragment : Fragment(R.layout.tv_queue_fragment) {
    private val viewModel: PlayerViewModel by inject()

    private lateinit var list: RecyclerView
    private lateinit var hint: TextView
    private lateinit var status: TextView
    private lateinit var defaultFocus: TvDefaultFocus
    private val callbacks = TvQueueCallbacks()
    private val adapter = TvQueueAdapter(callbacks)

    private var movement = TvQueueMovement()
    private var originalIndex = -1
    private var movableKeys: List<Long> = emptyList()
    private var canMove = false
    private var moveInFlight = false
    private var focusedKey: Long? = null
    private var rows: List<TvQueueRow> = emptyList()

    private val cancelGrab =
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = cancelMove()
        }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        list = view.findViewById(R.id.tv_queue_list)
        hint = view.findViewById(R.id.tv_queue_hint)
        status = view.findViewById(R.id.tv_queue_status)
        defaultFocus = TvDefaultFocus(view)
        list.layoutManager = LinearLayoutManager(requireContext())
        list.adapter = adapter
        list.itemAnimator = null
        callbacks.onClick = ::onRowClick
        callbacks.onPlay = { viewModel.playQueueEntry(it.key) }
        callbacks.onMove = ::moveGrabbed
        callbacks.onFocused = { focusedKey = it.key }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, cancelGrab)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(viewModel.uiState, AndroidListenTogetherManager.isGuestPlaybackLockedFlow) { state, guest -> state to guest }
                    .collect { (state, guest) -> render(state, canReorder = !guest) }
            }
        }
    }

    private fun render(
        state: PlayerUiState,
        canReorder: Boolean,
    ) {
        canMove = canReorder
        val keys = state.queueEntryKeys
        movableKeys = keys.filter { it >= 0 }
        movement = if (canReorder) movement.reconcile(movableKeys) else TvQueueMovement()
        if (movement.grabbedEntryKey == null) originalIndex = -1
        moveInFlight = false
        cancelGrab.isEnabled = movement.grabbedEntryKey != null

        val grabbed = movement.grabbedEntryKey
        rows =
            state.queueItems.mapIndexedNotNull { index, item ->
                val key = keys.getOrNull(index) ?: return@mapIndexedNotNull null
                TvQueueRow(
                    key = key,
                    title = item.title,
                    artist = item.artists,
                    imageUrl = item.thumbnail,
                    duration = formatQueueDuration(item.duration),
                    isCurrent = index == state.currentQueueIndex,
                    isGrabbed = key == grabbed,
                )
            }
        hint.setText(if (grabbed != null) R.string.tv_queue_grabbed_hint else R.string.tv_queue_hint)
        hint.visibility = if (rows.isEmpty() || !canReorder) View.INVISIBLE else View.VISIBLE
        view?.findViewById<TextView>(R.id.tv_queue_title)?.text = state.queueTitle ?: getString(R.string.queue)
        status.visibility = if (rows.isEmpty() && state.isQueueLoading) View.VISIBLE else View.GONE
        status.setText(R.string.queue_loading)

        val hadFocus = list.hasFocus()
        adapter.submitList(rows) {
            val target = grabbed ?: focusedKey.takeIf { hadFocus }
            if (target != null) focusRow(target)
            defaultFocus.onDataArrived(rows.isNotEmpty()) { currentRowView(state.currentQueueIndex) }
        }
    }

    private fun onRowClick(row: TvQueueRow) {
        if (!canMove || row.key !in movableKeys) {
            viewModel.playQueueEntry(row.key)
            return
        }
        if (movement.grabbedEntryKey == null) {
            originalIndex = movableKeys.indexOf(row.key)
            movement = movement.grab(row.key)
        } else {
            movement = movement.place()
            originalIndex = -1
        }
        refreshRows()
    }

    private fun moveGrabbed(direction: Int) {
        val grabbed = movement.grabbedEntryKey ?: return
        if (moveInFlight) return
        val target = movement.target(movableKeys, direction) ?: return
        // The queue republishes after the move. Until then the keys are stale, so further presses wait.
        moveInFlight = viewModel.moveQueueEntry(grabbed, target)
    }

    private fun cancelMove() {
        val grabbed = movement.grabbedEntryKey ?: return
        val current = movableKeys.indexOf(grabbed)
        val restoreTo = movableKeys.getOrNull(originalIndex)
        movement = TvQueueMovement()
        if (restoreTo != null && current != originalIndex) viewModel.moveQueueEntry(grabbed, restoreTo)
        originalIndex = -1
        refreshRows()
    }

    /** Rebinds rows after a local grab state change, which the queue flow does not report. */
    private fun refreshRows() {
        val grabbed = movement.grabbedEntryKey
        rows = rows.map { it.copy(isGrabbed = it.key == grabbed) }
        cancelGrab.isEnabled = grabbed != null
        hint.setText(if (grabbed != null) R.string.tv_queue_grabbed_hint else R.string.tv_queue_hint)
        adapter.submitList(rows) { focusedKey?.let(::focusRow) }
    }

    private fun focusRow(key: Long) {
        val position = rows.indexOfFirst { it.key == key }
        if (position < 0) return
        list.scrollToPosition(position)
        list.post { list.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus() }
    }

    private fun currentRowView(index: Int): View? {
        val position = index.coerceIn(0, (rows.size - 1).coerceAtLeast(0))
        list.scrollToPosition(position)
        return list.findViewHolderForAdapterPosition(position)?.itemView
    }
}
