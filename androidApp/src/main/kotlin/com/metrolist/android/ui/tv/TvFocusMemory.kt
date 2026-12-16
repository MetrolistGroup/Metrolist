package com.metrolist.android.ui.tv

/** Remembers which card was last focused in each row and which row was focused last. */
class TvFocusMemory {
    private class RowFocus(
        val cardId: String,
        val index: Int,
    )

    private val rows = HashMap<String, RowFocus>()

    var lastRowId: String? = null
        private set

    fun record(
        rowId: String,
        cardId: String,
        index: Int,
    ) {
        rows[rowId] = RowFocus(cardId, index)
        lastRowId = rowId
    }

    /** The position to focus when focus enters [rowId]: the remembered card by id, else its old index, else 0. */
    fun preferredIndex(
        rowId: String,
        cards: List<TvCard>,
    ): Int {
        val remembered = rows[rowId] ?: return 0
        val byId = cards.indexOfFirst { it.id == remembered.cardId }
        return if (byId >= 0) byId else remembered.index.coerceIn(0, (cards.size - 1).coerceAtLeast(0))
    }

    fun cardId(rowId: String): String? = rows[rowId]?.cardId

    fun retainRows(rowIds: Set<String>) {
        rows.keys.retainAll(rowIds)
        if (lastRowId !in rowIds) lastRowId = null
    }
}
