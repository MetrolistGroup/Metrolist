package com.metrolist.shared.ui.selection

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

@Stable
class SelectionState {
    var active by mutableStateOf(false)
        private set
    var selectedIds by mutableStateOf<Set<String>>(emptySet())
        private set
    private var anchorId: String? = null

    val count: Int get() = selectedIds.size

    fun isSelected(id: String): Boolean = id in selectedIds

    fun begin(id: String) {
        active = true
        selectedIds = selectedIds + id
        anchorId = id
    }

    fun selectRange(
        id: String,
        orderedIds: List<String>,
    ) {
        if (!active) {
            begin(id)
            return
        }
        val anchorIndex = anchorId?.let { orderedIds.indexOf(it) } ?: -1
        val targetIndex = orderedIds.indexOf(id)
        if (anchorIndex == -1 || targetIndex == -1) {
            selectedIds = selectedIds + id
            anchorId = id
            return
        }
        val start = minOf(anchorIndex, targetIndex)
        val end = maxOf(anchorIndex, targetIndex)
        selectedIds = selectedIds + orderedIds.subList(start, end + 1)
    }

    fun toggle(id: String) {
        if (id in selectedIds) {
            selectedIds = selectedIds - id
            if (anchorId == id) anchorId = null
        } else {
            selectedIds = selectedIds + id
            if (anchorId == null) anchorId = id
        }
    }

    fun allSelected(ids: Collection<String>): Boolean = ids.isNotEmpty() && selectedIds.containsAll(ids)

    fun toggleAll(ids: Collection<String>) {
        selectedIds = if (allSelected(ids)) selectedIds - ids.toSet() else selectedIds + ids
        if (anchorId != null && anchorId !in selectedIds) {
            anchorId = null
        }
    }

    fun retain(ids: Collection<String>) {
        val visible = ids.toSet()
        if (!visible.containsAll(selectedIds)) selectedIds = selectedIds.intersect(visible)
        if (anchorId != null && anchorId !in visible) {
            anchorId = ids.firstOrNull { it in selectedIds }
        }
    }

    fun replaceWith(ids: Set<String>) {
        selectedIds = ids
        if (anchorId != null && anchorId !in selectedIds) {
            anchorId = selectedIds.firstOrNull()
        }
    }

    fun exit() {
        active = false
        selectedIds = emptySet()
        anchorId = null
    }
}

@Composable
fun rememberSelectionState(vararg keys: Any?): SelectionState = remember(*keys) { SelectionState() }
