package com.metrolist.shared.ui.menu

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.SpeedDialItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.speedDialItemId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SpeedDialToggle(
    val isPinned: Boolean,
    scope: CoroutineScope,
    write: suspend () -> Unit,
    val moves: SpeedDialPinMoves = SpeedDialPinMoves(),
) {
    val toggle: () -> Unit = scope.nonCancellableWrite(write)
}

/** Menu actions that move a pinned item one step through the Speed Dial order; null where the pin cannot move that way. */
data class SpeedDialPinMoves(
    val earlier: (() -> Unit)? = null,
    val later: (() -> Unit)? = null,
) {
    companion object {
        fun of(
            pinnedIds: List<String>,
            id: String,
            moveEarlier: (String) -> Unit,
            moveLater: (String) -> Unit,
        ): SpeedDialPinMoves {
            val index = pinnedIds.indexOfFirst { speedDialItemId(it) == speedDialItemId(id) }
            if (index == -1) return SpeedDialPinMoves()
            return SpeedDialPinMoves(
                earlier = { moveEarlier(id) }.takeIf { index > 0 },
                later = { moveLater(id) }.takeIf { index < pinnedIds.lastIndex },
            )
        }
    }
}

@Composable
fun rememberSpeedDialToggle(
    item: YTItem,
    database: MusicDatabase,
): SpeedDialToggle {
    val dao = remember(database) { database.speedDialDao() }
    val pinnedItems by remember(dao) { dao.getAll() }.collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    val pinnedIds = remember(pinnedItems) { pinnedItems.map { it.id } }
    val isPinned = pinnedIds.any { speedDialItemId(it) == speedDialItemId(item.id) }
    return remember(item, pinnedIds, dao, scope) {
        SpeedDialToggle(
            isPinned = isPinned,
            scope = scope,
            write = { if (isPinned) dao.unpin(item.id) else dao.pin(SpeedDialItem.fromYTItem(item)) },
            moves =
                SpeedDialPinMoves.of(
                    pinnedIds = pinnedIds,
                    id = item.id,
                    moveEarlier = { id -> scope.nonCancellableWrite { dao.moveEarlier(id) }() },
                    moveLater = { id -> scope.nonCancellableWrite { dao.moveLater(id) }() },
                ),
        )
    }
}

private fun CoroutineScope.nonCancellableWrite(write: suspend () -> Unit): () -> Unit =
    {
        launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { write() }
        }
    }
