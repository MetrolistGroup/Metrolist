package com.metrolist.android.ui.tv

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.metrolist.android.R
import com.metrolist.shared.model.LyricsEntry

/** Large lyric lines. The active line is fully opaque, the others are dimmed. */
internal class TvLyricsAdapter : RecyclerView.Adapter<TvLyricsAdapter.LineHolder>() {
    private var lines: List<LyricsEntry> = emptyList()
    private var active = NO_ACTIVE_LINE

    fun submit(newLines: List<LyricsEntry>) {
        if (newLines == lines) return
        lines = newLines
        active = NO_ACTIVE_LINE
        notifyDataSetChanged()
    }

    /** Marks line [index] as the sung line, or none for [NO_ACTIVE_LINE]. Returns whether it changed. */
    fun setActive(index: Int): Boolean {
        val line = if (index in lines.indices) index else NO_ACTIVE_LINE
        if (line == active) return false
        val previous = active
        active = line
        if (previous != NO_ACTIVE_LINE) notifyItemChanged(previous)
        if (line != NO_ACTIVE_LINE) notifyItemChanged(line)
        return true
    }

    override fun getItemCount() = lines.size

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ) = LineHolder(LayoutInflater.from(parent.context).inflate(R.layout.tv_lyrics_line, parent, false) as TextView)

    override fun onBindViewHolder(
        holder: LineHolder,
        position: Int,
    ) {
        holder.text.text = lines[position].text
        holder.text.alpha = if (active == NO_ACTIVE_LINE || position == active) 1f else DIMMED_ALPHA
    }

    class LineHolder(
        val text: TextView,
    ) : RecyclerView.ViewHolder(text)

    companion object {
        const val NO_ACTIVE_LINE = -1
        private const val DIMMED_ALPHA = 0.4f
    }
}
