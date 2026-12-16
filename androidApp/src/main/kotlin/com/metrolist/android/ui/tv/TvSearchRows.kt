package com.metrolist.android.ui.tv

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.metrolist.android.R

/** One line of the search history and suggestion list. [id] is stable so DiffUtil keeps the focused view. */
internal sealed interface TvSearchRow {
    val id: String
    val text: String

    /** A non-focusable section title. */
    data class Header(
        override val id: String,
        override val text: String,
    ) : TvSearchRow

    /** A focusable query. [removable] queries are history entries that a long press or Menu can remove. */
    data class Query(
        override val id: String,
        override val text: String,
        val removable: Boolean,
    ) : TvSearchRow

    /** A focusable action that clears the whole history. */
    data class ClearHistory(
        override val id: String,
        override val text: String,
    ) : TvSearchRow
}

internal class TvSearchRowAdapter :
    ListAdapter<TvSearchRow, TvSearchRowAdapter.Holder>(
        object : DiffUtil.ItemCallback<TvSearchRow>() {
            override fun areItemsTheSame(
                oldItem: TvSearchRow,
                newItem: TvSearchRow,
            ) = oldItem.id == newItem.id

            override fun areContentsTheSame(
                oldItem: TvSearchRow,
                newItem: TvSearchRow,
            ) = oldItem == newItem
        },
    ) {
    var onClick: ((TvSearchRow) -> Unit)? = null
    var onMenu: ((TvSearchRow.Query) -> Unit)? = null

    override fun getItemViewType(position: Int) = if (getItem(position) is TvSearchRow.Header) TYPE_HEADER else TYPE_ROW

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): Holder {
        val layout = if (viewType == TYPE_HEADER) R.layout.tv_search_header else R.layout.tv_search_row
        return Holder(LayoutInflater.from(parent.context).inflate(layout, parent, false) as TextView)
    }

    override fun onBindViewHolder(
        holder: Holder,
        position: Int,
    ) {
        val row = getItem(position)
        val view = holder.text
        view.text = row.text
        if (row is TvSearchRow.Header) return
        view.setOnClickListener { onClick?.invoke(row) }
        val menu = (row as? TvSearchRow.Query)?.takeIf { it.removable }
        view.setOnLongClickListener { menu?.let { onMenu?.invoke(it) } != null }
        view.setOnKeyListener { _, keyCode, event ->
            if (menu != null && keyCode == KeyEvent.KEYCODE_MENU && event.action == KeyEvent.ACTION_UP) {
                onMenu?.invoke(menu)
                true
            } else {
                false
            }
        }
    }

    class Holder(
        val text: TextView,
    ) : RecyclerView.ViewHolder(text)

    private companion object {
        const val TYPE_HEADER = 0
        const val TYPE_ROW = 1
    }
}

/** The first focusable row of this list, or null before rows are laid out. */
internal fun RecyclerView.firstFocusableRow(): View? = (0 until childCount).map(::getChildAt).firstOrNull { it.isFocusable }
