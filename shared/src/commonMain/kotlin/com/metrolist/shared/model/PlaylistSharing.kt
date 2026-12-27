package com.metrolist.shared.model

/** [collaborators] names the people on a collaborative playlist and is null while collaboration is off. */
data class PlaylistSharing(
    val isOwner: Boolean,
    val isPrivate: Boolean,
    val collaborators: String?,
)
