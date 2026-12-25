package com.metrolist.shared.playback

/** Consecutive queue removals that one Undo action restores, on this device or on a Device Connect target. */
data class QueueUndo(
    val removals: List<QueueRemoval>,
    val before: MusicQueueSnapshot,
    val after: MusicQueueSnapshot,
    val sessionId: String?,
    val queueRevision: Long?,
) {
    fun isCurrent(
        queue: MusicQueueSnapshot,
        sessionId: String?,
        queueRevision: Long?,
    ): Boolean =
        this.sessionId == sessionId && after.currentIndex == queue.currentIndex &&
            if (sessionId == null) after == queue else this.queueRevision == queueRevision

    /** Maps each removal, whose indices assume the earlier ones already happened, back to [before]. */
    fun originalRemovalIndices(): Set<Int> {
        val remaining = before.displayedItems.indices.toMutableList()
        return buildSet {
            removals.forEach { removal ->
                removal.items.sortedByDescending { it.index }.forEach { add(remaining.removeAt(it.index)) }
            }
        }
    }

    fun append(
        removal: QueueRemoval,
        before: MusicQueueSnapshot,
        after: MusicQueueSnapshot,
        sessionId: String?,
        currentRevision: Long?,
        resultingRevision: Long? = currentRevision,
    ): QueueUndo =
        if (isCurrent(before, sessionId, currentRevision)) {
            copy(removals = removals + removal, after = after, queueRevision = resultingRevision)
        } else {
            QueueUndo(listOf(removal), before, after, sessionId, resultingRevision)
        }
}
