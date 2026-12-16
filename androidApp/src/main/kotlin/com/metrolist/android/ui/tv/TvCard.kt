package com.metrolist.android.ui.tv

/**
 * One card in a [TvShelf]. [id] must be stable and unique within its shelf: it drives DiffUtil and
 * focus restoration. [payload] carries the caller's model back through click and menu callbacks.
 */
data class TvCard(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val imageUrl: String? = null,
    val enabled: Boolean = true,
    val payload: Any? = null,
)

/** A titled horizontal row of cards. [id] must be stable and unique among the shelves of one screen. */
data class TvShelf(
    val id: String,
    val title: String?,
    val cards: List<TvCard>,
)
