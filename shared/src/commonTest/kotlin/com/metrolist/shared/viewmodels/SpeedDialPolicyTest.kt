package com.metrolist.shared.viewmodels

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.canonicalHomeItemId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpeedDialPolicyTest {
    private fun song(id: String): YTItem = SongItem(id = id, title = id, thumbnail = null, artists = emptyList(), album = null)

    private val listenAgainGate = SpeedDialGate("keep_listening", "Keep listening")
    private val otherGate = SpeedDialGate("section:other", "Other")

    private fun pool(
        listenAgain: List<String> = emptyList(),
        other: List<String> = emptyList(),
    ) = SpeedDialPool(
        listenAgain = listOf(SpeedDialShelf(listenAgain.map(::song), listOf(listenAgainGate))),
        otherShelves = listOf(SpeedDialShelf(other.map(::song), listOf(otherGate))),
    )

    private fun SpeedDialPool.pick(
        hidden: Set<String> = emptySet(),
        hiddenGates: Set<SpeedDialGate> = emptySet(),
        excluded: Set<String> = emptySet(),
    ) = eligible(
        isGateVisible = { it !in hiddenGates },
        hiddenItemIds = hidden,
        isExcluded = { it.id in excluded },
    )

    private fun merged(
        candidates: List<YTItem>,
        pinned: List<YTItem> = emptyList(),
    ) = mergeSpeedDialItems(pinned, candidates).map { it.id }

    @Test
    fun hiddenCandidateIsReplacedByNextEligibleOne() {
        val ids = (1..SPEED_DIAL_ITEM_LIMIT + 4).map { "s$it" }
        val pool = pool(listenAgain = ids)

        val shown = merged(pool.pick(hidden = setOf("s3"), excluded = setOf("s5")))

        assertEquals(SPEED_DIAL_ITEM_LIMIT - 1, shown.size)
        assertTrue("s3" !in shown && "s5" !in shown)
        assertEquals("s1", shown.first())
        assertEquals("s${SPEED_DIAL_ITEM_LIMIT + 1}", shown.last())
    }

    @Test
    fun reEnablingAShelfRestoresItsRecommendations() {
        val pool = pool(listenAgain = listOf("a", "b"), other = listOf("x", "y"))

        assertEquals(listOf("x", "y"), pool.pick(hiddenGates = setOf(listenAgainGate)).map { it.id })
        assertEquals(listOf("a", "b", "x", "y"), pool.pick().map { it.id })
        assertEquals(listOf("a", "b"), pool.pick(hiddenGates = setOf(otherGate)).map { it.id })
    }

    @Test
    fun hiddenShelfItemsAreNotKeptByAnotherShelf() {
        val pool = pool(listenAgain = listOf("a", "dup"), other = listOf("dup", "y"))

        assertEquals(listOf("y"), pool.pick(hiddenGates = setOf(listenAgainGate)).map { it.id }.filter { it != "dup" })
        assertTrue("dup" !in pool.pick(hiddenGates = setOf(listenAgainGate)).map { it.id })
    }

    @Test
    fun pinnedCandidateKeepsItsPriorityAcrossRefreshShuffle() {
        val ids = (1..SPEED_DIAL_ITEM_LIMIT + 6).map { "s$it" }
        val candidates = pool(listenAgain = ids).pick()
        val pinnedIds = setOf("s2")

        repeat(20) { seed ->
            val shuffled = candidates.shuffledWithinSpeedDial(pinnedIds, Random(seed))

            assertEquals(candidates.size, shuffled.size)
            assertEquals(1, shuffled.indexOfFirst { it.id == "s2" })
            val visible = SPEED_DIAL_ITEM_LIMIT - 1 - pinnedIds.size
            val unpinnedBefore = candidates.filter { it.id !in pinnedIds }
            val unpinnedAfter = shuffled.filter { it.id !in pinnedIds }
            assertEquals(unpinnedBefore.take(visible).map { it.id }.toSet(), unpinnedAfter.take(visible).map { it.id }.toSet())
        }
    }

    @Test
    fun unpinningDoesNotPromoteFiller() {
        val ids = (1..SPEED_DIAL_ITEM_LIMIT + 6).map { "s$it" }
        val pinned = listOf(song("s2"))
        val shuffled = pool(listenAgain = ids).pick().shuffledWithinSpeedDial(setOf("s2"), Random(7))

        val whilePinned = merged(shuffled, pinned)
        val afterUnpin = merged(shuffled)

        // The unpinned item returns at its own place instead of leaving room for lower-priority filler.
        assertTrue("s2" in whilePinned && "s2" in afterUnpin)
        val promoted = afterUnpin.toSet() - whilePinned.toSet()
        assertEquals(emptySet(), promoted - setOf("s2"), "unexpected tiles after unpin: $promoted")
        assertEquals(canonicalHomeItemId(song("s2")), canonicalHomeItemId(shuffled[1]))
    }
}
