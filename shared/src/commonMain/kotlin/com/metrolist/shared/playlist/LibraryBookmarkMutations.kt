package com.metrolist.shared.playlist

import com.metrolist.innertubex.InnerTube
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.librarySearchKey
import com.metrolist.shared.state.GlobalInnerTube
import com.metrolist.shared.viewmodels.currentLibraryAccountKey
import com.metrolist.shared.viewmodels.libraryAccountKey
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
    private var choicesSnapshot: LibraryBookmarkSnapshot? = null
    private val choices = mutableMapOf<String, Choice>()

    private fun LibraryBookmarkSnapshot.samePlaylistAccount(previous: LibraryBookmarkSnapshot): Boolean {
        if (accountKey != previous.accountKey || session.authUser != previous.session.authUser ||
            session.dataSyncId != previous.session.dataSyncId || session.delegatedSessionId != previous.session.delegatedSessionId
        ) {
            return false
        }
        if (session.cookie == previous.session.cookie) return true
        // The account index alone cannot identify the user after a cookie change.
        val tube = GlobalInnerTube.instance
        return accountKey != libraryAccountKey("", "", session.authUser) &&
            tube.hasSapCookieAuth(previous.session) && tube.hasSapCookieAuth(session)
    }

    private fun currentSnapshot(): LibraryBookmarkSnapshot {
        val current = LibraryBookmarkSnapshot(currentLibraryAccountKey(), revision, GlobalInnerTube.instance.sessionSnapshot())
        val previous = choicesSnapshot
        if (previous != null && (previous.session != current.session || previous.accountKey != current.accountKey)) {
            if (current.samePlaylistAccount(previous)) {
                choices.keys.retainAll { it.startsWith("playlist:") }
            } else {
                choices.clear()
            }
        }
        choicesSnapshot = current
        return current
    }

    fun capture(): LibraryBookmarkSnapshot = synchronized(lock) { currentSnapshot() }

    fun choice(key: String): Boolean? =
        synchronized(lock) {
            currentSnapshot()
            choices[key]?.bookmarked
        }

    fun record(
        accountKey: String,
        key: String,
        bookmarked: Boolean,
    ) = synchronized(lock) {
        if (currentSnapshot().accountKey == accountKey) {
            choices[key] = Choice(++revision, bookmarked)
        }
    }

    fun newerChoices(snapshot: LibraryBookmarkSnapshot): Map<String, Boolean> =
        synchronized(lock) {
            val current = currentSnapshot()
            if (!current.samePlaylistAccount(snapshot)) return@synchronized emptyMap()
            choices
                .filter { (key, choice) ->
                    choice.revision > snapshot.revision && (snapshot.session == current.session || key.startsWith("playlist:"))
                }.mapValues { it.value.bookmarked }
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
