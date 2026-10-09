package com.metrolist.desktop.state.playback

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.MusicQueueEntry
import com.metrolist.shared.playback.MusicQueueState
import com.metrolist.shared.playback.automix.AUTOMIX_ARTWORK_PREPARE_DURATION_MS
import com.metrolist.shared.playback.automix.AutomixArtworkState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopAutomixArtworkTest {
    private val outgoing = song("outgoing")
    private val incoming = song("incoming")
    private val queue =
        MusicQueueState(
            entries = listOf(MusicQueueEntry(10L, outgoing), MusicQueueEntry(11L, incoming)),
            currentIndex = 0,
        )
    private val handoffQueue = queue.copy(currentIndex = 1)
    private val artwork =
        AutomixArtworkState(
            transitionId = "7:1",
            outgoingSongId = outgoing.id,
            incomingSongId = incoming.id,
            outgoingArtworkUrl = outgoing.thumbnail,
            incomingArtworkUrl = incoming.thumbnail,
            positionMs = 43_900L,
            startMs = 30_000L,
            endMs = 44_000L,
            isPlaying = true,
        )

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun naturalHandoffCompletesBetweenPositionSamplesAndFollowsIncomingPause() =
        runTest {
            val state = DesktopAutomixArtwork()
            state.arm(artwork, 7L, queue)
            val emissions = mutableListOf<AutomixArtworkState?>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                state.state.toList(emissions)
            }
            state.complete(8L, handoffQueue, 5_000L, true, 1f)
            val completed = assertNotNull(state.state.value)
            assertEquals(true, completed.isComplete)
            assertEquals(44_000L, completed.positionMs)

            state.update(8L, incoming.id, handoffQueue, 5_000L, false, 0.8f)
            val paused = assertNotNull(state.state.value)
            assertEquals(44_000L, paused.positionMs)
            assertEquals(false, paused.isPlaying)
            assertEquals(0.8f, paused.playbackSpeed)
            state.update(8L, incoming.id, handoffQueue, 7_000L, true, 1f)
            assertEquals(46_000L, state.state.value?.positionMs)
            assertTrue(emissions.none { it == null })
            assertEquals(artwork.transitionId, emissions.first()?.transitionId)
            assertEquals(true, emissions.last()?.isComplete)
        }

    @Test
    fun cancelledMixCannotCompleteFromALateHandoff() {
        val state = DesktopAutomixArtwork()
        state.arm(artwork, 7L, queue)
        state.clear()
        state.complete(8L, handoffQueue, 5_000L, true, 1f)
        assertNull(state.state.value)
    }

    @Test
    fun armingTheNextMixDoesNotInterruptTheCurrentFinish() {
        val third = song("third")
        val extended = handoffQueue.copy(entries = queue.entries + MusicQueueEntry(12L, third))
        val state = DesktopAutomixArtwork()
        state.arm(artwork, 7L, queue)
        state.complete(8L, extended, 5_000L, true, 1f)
        val next =
            artwork.copy(
                transitionId = "8:2",
                outgoingSongId = incoming.id,
                incomingSongId = third.id,
                outgoingArtworkUrl = incoming.thumbnail,
                incomingArtworkUrl = third.thumbnail,
                positionMs = 5_100L,
            )
        state.arm(next, 8L, extended)
        assertEquals(artwork.transitionId, state.state.value?.transitionId)
        assertEquals(true, state.state.value?.isComplete)
        state.update(8L, incoming.id, extended, 7_000L, true, 1f)
        assertEquals(artwork.transitionId, state.state.value?.transitionId)
        assertEquals(true, state.state.value?.isComplete)
        val preparationStart = next.startMs - AUTOMIX_ARTWORK_PREPARE_DURATION_MS
        state.update(8L, incoming.id, extended, preparationStart - 1L, true, 1f)
        assertEquals(artwork.transitionId, state.state.value?.transitionId)
        state.update(8L, incoming.id, extended, preparationStart, true, 1f)
        assertEquals(next.transitionId, state.state.value?.transitionId)
        assertEquals(false, state.state.value?.isComplete)
    }

    @Test
    fun completedMixCannotAttachToAReplacementOccurrenceOfTheSameSong() {
        val state = DesktopAutomixArtwork()
        state.arm(artwork, 7L, queue)
        state.complete(8L, handoffQueue, 5_000L, true, 1f)
        val replacement =
            handoffQueue.copy(entries = listOf(queue.entries[0], MusicQueueEntry(12L, incoming)))
        state.update(8L, incoming.id, replacement, 5_000L, true, 1f)
        assertNull(state.state.value)
        state.update(8L, incoming.id, handoffQueue, 5_000L, true, 1f)
        assertNull(state.state.value)
    }

    private fun song(id: String) = SongItem(id = id, title = id, thumbnail = "$id.jpg", artists = emptyList(), album = null)
}
