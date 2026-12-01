package com.metrolist.shared.playlist

import com.metrolist.innertubex.InnerTube
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.librarySearchKey
import com.metrolist.shared.state.GlobalInnerTube
import com.metrolist.shared.viewmodels.currentLibraryAccountKey
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class LibraryBookmarkSnapshot(
    val accountKey: String,
    val revision: Long,
    val session: InnerTube.SessionSnapshot,
)

internal object LibraryBookmarkMutations {
    private data class Choice(
        val revision: Long,
        val bookmarked: Boolean,
    )

    private val lock = SynchronizedObject()
    private val mutationMutex = Mutex()
    private var revision = 0L
    private var choicesSession: InnerTube.SessionSnapshot? = null
    private val choices = mutableMapOf<String, MutableMap<String, Choice>>()

    private fun currentSnapshot(): LibraryBookmarkSnapshot {
        val session = GlobalInnerTube.instance.sessionSnapshot()
        if (choicesSession != session) {
            choices.clear()
            choicesSession = session
        }
        return LibraryBookmarkSnapshot(currentLibraryAccountKey(), revision, session)
    }

    fun capture(): LibraryBookmarkSnapshot = synchronized(lock) { currentSnapshot() }

    fun choice(key: String): Boolean? =
        synchronized(lock) {
            choices[currentSnapshot().accountKey]?.get(key)?.bookmarked
        }

    fun record(
        accountKey: String,
        key: String,
        bookmarked: Boolean,
    ) = synchronized(lock) {
        if (currentSnapshot().accountKey == accountKey) {
            choices.getOrPut(accountKey) { mutableMapOf() }[key] = Choice(++revision, bookmarked)
        }
    }

    fun newerChoices(snapshot: LibraryBookmarkSnapshot): Map<String, Boolean> =
        synchronized(lock) {
            val current = currentSnapshot()
            if (snapshot.accountKey != current.accountKey || snapshot.session != current.session) return@synchronized emptyMap()
            choices[snapshot.accountKey].orEmpty().filterValues { it.revision > snapshot.revision }.mapValues { it.value.bookmarked }
        }

    fun filterRemoved(
        items: List<YTItem>,
        snapshot: LibraryBookmarkSnapshot,
    ): List<YTItem> {
        val newer = newerChoices(snapshot)
        return items.filterNot { newer[it.librarySearchKey()] == false }
    }

    suspend fun <T> withLock(block: suspend () -> T): T = mutationMutex.withLock { block() }
}
