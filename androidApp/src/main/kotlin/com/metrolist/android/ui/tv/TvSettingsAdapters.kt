package com.metrolist.android.ui.tv

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckedTextView
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.metrolist.android.R
import com.metrolist.shared.ui.settings.SettingsChoice
import com.metrolist.shared.ui.settings.SettingsPageId

/** Assigns each string id a stable long id, so RecyclerView can keep focus on a row across updates. */
private class StableIds {
    private val ids = HashMap<String, Long>()

    fun of(id: String): Long = ids.getOrPut(id) { ids.size.toLong() }
}

private fun <T> diff(
    old: List<T>,
    new: List<T>,
    id: (T) -> String,
) = DiffUtil.calculateDiff(
    object : DiffUtil.Callback() {
        override fun getOldListSize() = old.size

        override fun getNewListSize() = new.size

        override fun areItemsTheSame(
            oldItemPosition: Int,
            newItemPosition: Int,
        ) = id(old[oldItemPosition]) == id(new[newItemPosition])

        override fun areContentsTheSame(
            oldItemPosition: Int,
            newItemPosition: Int,
        ) = old[oldItemPosition] == new[newItemPosition]
    },
)

private const val VIEW_TYPE_HEADING = 0
private const val VIEW_TYPE_ENTRY = 1

private fun bindHeading(
    itemView: View,
    title: String,
    body: String?,
    titleSizeSp: Float,
) {
    itemView.findViewById<TextView>(R.id.tv_settings_heading_title).apply {
        text = title
        textSize = titleSizeSp
        visibility = if (title.isEmpty()) View.GONE else View.VISIBLE
    }
    itemView.findViewById<TextView>(R.id.tv_settings_heading_body).apply {
        text = body
        visibility = if (body.isNullOrBlank()) View.GONE else View.VISIBLE
    }
}

/**
 * Rows of one settings page. [onClick] receives the row id for Center and Enter. [onStep] receives the row
 * id and -1 or +1 when Left or Right is pressed on a slider row, and returns whether it handled the key.
 */
internal class TvSettingsRowsAdapter(
    private val onClick: (String) -> Unit,
    private val onStep: (String, Int) -> Boolean,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var rows: List<TvSettingsRow> = emptyList()
    private val stableIds = StableIds()

    init {
        setHasStableIds(true)
    }

    fun submit(new: List<TvSettingsRow>) {
        val result = diff(rows, new, TvSettingsRow::id)
        rows = new
        result.dispatchUpdatesTo(this)
    }

    fun isFocusableAt(position: Int) = rows.getOrNull(position)?.focusable == true

    fun positionOf(id: String) = rows.indexOfFirst { it.id == id }

    fun firstFocusablePosition() = rows.indexOfFirst { it.focusable }

    override fun getItemCount() = rows.size

    override fun getItemId(position: Int) = stableIds.of(rows[position].id)

    override fun getItemViewType(position: Int) = if (rows[position] is TvSettingsRow.Entry) VIEW_TYPE_ENTRY else VIEW_TYPE_HEADING

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_ENTRY) {
            EntryHolder(inflater.inflate(R.layout.tv_settings_row, parent, false))
        } else {
            object : RecyclerView.ViewHolder(inflater.inflate(R.layout.tv_settings_heading, parent, false)) {}
        }
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
    ) {
        when (val row = rows[position]) {
            is TvSettingsRow.Entry -> (holder as EntryHolder).bind(row)
            is TvSettingsRow.PageTitle -> bindHeading(holder.itemView, row.title, row.subtitle, PAGE_TITLE_SP)
            is TvSettingsRow.Heading -> bindHeading(holder.itemView, row.title, row.description, GROUP_TITLE_SP)
            is TvSettingsRow.Footer -> bindHeading(holder.itemView, "", row.text, GROUP_TITLE_SP)
        }
    }

    private inner class EntryHolder(
        view: View,
    ) : RecyclerView.ViewHolder(view) {
        private val title: TextView = view.findViewById(R.id.tv_settings_row_title)
        private val description: TextView = view.findViewById(R.id.tv_settings_row_description)
        private val value: TextView = view.findViewById(R.id.tv_settings_row_value)
        private val switch: Switch = view.findViewById(R.id.tv_settings_row_switch)
        private val chevron: ImageView = view.findViewById(R.id.tv_settings_row_chevron)
        private val slider: ProgressBar = view.findViewById(R.id.tv_settings_row_slider)

        init {
            view.nextFocusLeftId = R.id.tv_settings_pages
        }

        fun bind(row: TvSettingsRow.Entry) {
            title.text = row.title
            description.text = row.description
            description.visibility = if (row.description.isNullOrBlank()) View.GONE else View.VISIBLE
            value.text = row.value
            value.visibility = if (row.value.isNullOrBlank()) View.GONE else View.VISIBLE
            switch.visibility = if (row.kind == TvSettingsRow.Kind.SWITCH) View.VISIBLE else View.GONE
            switch.isChecked = row.checked
            chevron.visibility =
                if (row.kind == TvSettingsRow.Kind.NAVIGATION || row.kind == TvSettingsRow.Kind.VALUE) View.VISIBLE else View.GONE
            slider.visibility = if (row.kind == TvSettingsRow.Kind.SLIDER) View.VISIBLE else View.GONE
            slider.progress = row.progress
            itemView.alpha = if (row.enabled) 1f else DISABLED_ALPHA
            itemView.setOnClickListener { if (row.enabled) onClick(row.id) }
            itemView.setOnKeyListener(
                if (row.kind == TvSettingsRow.Kind.SLIDER) {
                    View.OnKeyListener { _, keyCode, event ->
                        val direction =
                            when (keyCode) {
                                KeyEvent.KEYCODE_DPAD_LEFT -> -1
                                KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                                else -> 0
                            }
                        // A disabled slider still swallows Left and Right so focus stays on it.
                        direction != 0 && (event.action != KeyEvent.ACTION_DOWN || !row.enabled || onStep(row.id, direction))
                    }
                } else {
                    null
                },
            )
        }
    }

    private companion object {
        const val PAGE_TITLE_SP = 32f
        const val GROUP_TITLE_SP = 20f
        const val DISABLED_ALPHA = 0.45f
    }
}

/** A row of the left-hand pane: a root group heading or a page. */
internal sealed interface TvSettingsPageRow {
    val id: String

    data class Group(
        override val id: String,
        val title: String,
    ) : TvSettingsPageRow

    data class Page(
        val pageId: SettingsPageId,
        val title: String,
        val subtitle: String?,
    ) : TvSettingsPageRow {
        override val id = pageId.name
    }
}

/** Pages of the left-hand pane. The page whose id equals [selectedPage] is shown as selected. */
internal class TvSettingsPagesAdapter(
    private val onPageFocused: (SettingsPageId) -> Unit,
    private val onPageClick: (SettingsPageId) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var rows: List<TvSettingsPageRow> = emptyList()
    private val stableIds = StableIds()

    var selectedPage: SettingsPageId? = null
        set(value) {
            if (field == value) return
            val previous = field
            field = value
            listOf(previous, value).forEach { page ->
                val position = rows.indexOfFirst { it is TvSettingsPageRow.Page && it.pageId == page }
                if (position >= 0) notifyItemChanged(position)
            }
        }

    init {
        setHasStableIds(true)
    }

    fun submit(new: List<TvSettingsPageRow>) {
        val result = diff(rows, new, TvSettingsPageRow::id)
        rows = new
        result.dispatchUpdatesTo(this)
    }

    fun isFocusableAt(position: Int) = rows.getOrNull(position) is TvSettingsPageRow.Page

    fun positionOf(page: SettingsPageId?) = rows.indexOfFirst { it is TvSettingsPageRow.Page && it.pageId == page }

    fun firstPage(): SettingsPageId? = rows.firstNotNullOfOrNull { (it as? TvSettingsPageRow.Page)?.pageId }

    override fun getItemCount() = rows.size

    override fun getItemId(position: Int) = stableIds.of(rows[position].id)

    override fun getItemViewType(position: Int) = if (rows[position] is TvSettingsPageRow.Page) VIEW_TYPE_ENTRY else VIEW_TYPE_HEADING

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_ENTRY) {
            PageHolder(inflater.inflate(R.layout.tv_settings_page_item, parent, false))
        } else {
            object : RecyclerView.ViewHolder(inflater.inflate(R.layout.tv_settings_heading, parent, false)) {}
        }
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
    ) {
        when (val row = rows[position]) {
            is TvSettingsPageRow.Page -> (holder as PageHolder).bind(row)
            is TvSettingsPageRow.Group -> bindHeading(holder.itemView, row.title, null, GROUP_TITLE_SP)
        }
    }

    private inner class PageHolder(
        view: View,
    ) : RecyclerView.ViewHolder(view) {
        private val title: TextView = view.findViewById(R.id.tv_settings_page_title)
        private val subtitle: TextView = view.findViewById(R.id.tv_settings_page_subtitle)

        init {
            view.nextFocusRightId = R.id.tv_settings_rows
        }

        fun bind(row: TvSettingsPageRow.Page) {
            title.text = row.title
            subtitle.text = row.subtitle
            subtitle.visibility = if (row.subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
            itemView.isSelected = row.pageId == selectedPage
            itemView.setOnClickListener { onPageClick(row.pageId) }
            itemView.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) onPageFocused(row.pageId) }
        }
    }

    private companion object {
        const val GROUP_TITLE_SP = 20f
    }
}

/** Choices of the picker dialog. The selected choice is checked. */
internal class TvSettingsChoiceAdapter(
    private val choices: List<SettingsChoice>,
    private val selectedId: String?,
    private val onChosen: (SettingsChoice) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    fun selectedPosition() = choices.indexOfFirst { it.id == selectedId }

    override fun getItemCount() = choices.size

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): RecyclerView.ViewHolder =
        object : RecyclerView.ViewHolder(
            LayoutInflater.from(parent.context).inflate(R.layout.tv_settings_choice_item, parent, false),
        ) {}

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
    ) {
        val choice = choices[position]
        (holder.itemView as CheckedTextView).apply {
            text = choice.label
            isChecked = choice.id == selectedId
            setOnClickListener { onChosen(choice) }
        }
    }
}
