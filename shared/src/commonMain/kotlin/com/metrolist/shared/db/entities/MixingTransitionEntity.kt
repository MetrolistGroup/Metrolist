package com.metrolist.shared.db.entities

import androidx.room3.ColumnInfo
import androidx.room3.Entity

/** A Custom Mixing transition, applied while [fromSongId] is followed by [toSongId] in [playlistId]. */
@Entity(tableName = "mixing_transition", primaryKeys = ["playlistId", "fromSongId", "toSongId"])
data class MixingTransitionEntity(
    val playlistId: String,
    val fromSongId: String,
    val toSongId: String,
    val outgoingStartMs: Long,
    val incomingStartMs: Long,
    val bars: Int,
    val presetId: String,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "1")
    val beatMatch: Boolean = true,
    /** Native style ids replacing the preset's own volume, EQ, filter or effect; null keeps the preset's. */
    val volumeStyle: Int? = null,
    val eqStyle: Int? = null,
    val filterStyle: Int? = null,
    val fxStyle: Int? = null,
    /** The ingredients drawn by hand, as JSON; null for none. */
    val customCurves: String? = null,
)
