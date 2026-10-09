package com.metrolist.shared.playback.automix

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.MusicQueueEntry
import com.metrolist.shared.playback.MusicQueueState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AutomixArtworkStateTest {
    private val outgoing = song("outgoing")
    private val incoming = song("incoming")
    private val queue =
        MusicQueueState(
            entries = listOf(MusicQueueEntry(10L, outgoing), MusicQueueEntry(11L, incoming)),
            currentIndex = 0,
        )
    private val artwork =
        AutomixArtworkState(
            transitionId = "7:11:incoming",
            outgoingSongId = outgoing.id,
            incomingSongId = incoming.id,
            outgoingArtworkUrl = outgoing.thumbnail,
            incomingArtworkUrl = incoming.thumbnail,
            positionMs = 10_000L,
            startMs = 30_000L,
            endMs = 44_000L,
            isPlaying = true,
        )

    @Test
    fun armedStateUsesMediaClockThroughPrerollPauseSeekAndFadeEnd() {
        val armed = arm()
        val paused = assertNotNull(armed.atPlayback(7L, queue, 27_600L, false, 0.8f))
        assertEquals(27_600L, paused.positionMs)
        assertEquals(false, paused.isPlaying)
        assertEquals(0.8f, paused.playbackSpeed)
        assertEquals(30_000L, paused.startMs)
        assertEquals(44_000L, paused.endMs)

        assertEquals(35_000L, armed.atPlayback(7L, queue, 35_000L, true, 1f)?.positionMs)
        // The audio splice stays armed across an Android seek; its visual clock must rewind too.
        assertEquals(5_000L, armed.atPlayback(7L, queue, 5_000L, false, 1f)?.positionMs)
        assertEquals(44_300L, armed.atPlayback(7L, queue, 44_300L, true, 1f)?.positionMs)
        assertNull(armed.atPlayback(8L, queue.copy(currentIndex = 1), 9_000L, true, 1f))
    }

    @Test
    fun restartingSameSongCannotReusePreviousPlaybackTransition() {
        val armed = arm()
        assertNull(armed.atPlayback(8L, queue, 28_000L, true, 1f))
        assertNull(armed.atPlayback(7L, queue, 28_000L, true, 1f))
    }

    @Test
    fun duplicateSongQueueReplacementInvalidatesWithoutResurrectingAfterUndo() {
        val armed = arm()
        val duplicateQueue = queue.copy(entries = listOf(queue.entries[0], MusicQueueEntry(12L, incoming)))
        assertNull(armed.atPlayback(7L, duplicateQueue, 28_000L, true, 1f))
        assertNull(armed.atPlayback(7L, queue, 28_000L, true, 1f))
    }

    @Test
    fun replacingSongAtRetainedOccurrenceKeyInvalidates() {
        val armed = arm()
        val replacement = queue.copy(entries = listOf(queue.entries[0], MusicQueueEntry(11L, song("replacement"))))
        assertNull(armed.atPlayback(7L, replacement, 28_000L, true, 1f))
    }

    @Test
    fun unrelatedQueueAppendAndMetadataUpdateKeepTheArmedPair() {
        val updated =
            queue.copy(
                entries =
                    listOf(
                        queue.entries[0].copy(song = outgoing.copy(title = "Updated title")),
                        queue.entries[1],
                        MusicQueueEntry(12L, song("later")),
                    ),
            )
        assertNotNull(arm().atPlayback(7L, updated, 28_000L, true, 1f))
    }

    @Test
    fun selectedAudioCounterpartKeepsItsArtworkWhileUsingOriginalQueueIdentity() {
        val selected = artwork.copy(incomingSongId = "audio-counterpart", incomingArtworkUrl = "audio-counterpart.jpg")
        val armed = ArmedAutomixArtwork(7L, 10L, 11L, selected, incomingQueueSongId = incoming.id)
        val state = assertNotNull(armed.atPlayback(7L, queue, 31_000L, true, 1f))
        assertEquals("audio-counterpart", state.incomingSongId)
        assertEquals("audio-counterpart.jpg", state.incomingArtworkUrl)
    }

    @Test
    fun invalidRenderedFadeWindowCannotAnimate() {
        val empty = ArmedAutomixArtwork(7L, 10L, 11L, artwork.copy(endMs = artwork.startMs))
        val reversed = ArmedAutomixArtwork(7L, 10L, 11L, artwork.copy(endMs = artwork.startMs - 1L))
        assertNull(empty.atPlayback(7L, queue, 30_000L, true, 1f))
        assertNull(reversed.atPlayback(7L, queue, 30_000L, true, 1f))
    }

    @Test
    fun acknowledgedHandoffSurvivesMissingFinalPositionTickAndPausesWithIncomingTrack() {
        val completed = CompletedAutomixArtwork(8L, artwork.copy(positionMs = 43_700L), 11L, 12_000L)
        val incomingQueue = queue.copy(currentIndex = 1)
        val paused = assertNotNull(completed.atPlayback(8L, incoming.id, false, 0.8f, incomingQueue, 12_000L))
        assertEquals(true, paused.isComplete)
        assertEquals(44_000L, paused.positionMs)
        assertEquals(false, paused.isPlaying)
        assertEquals(0.8f, paused.playbackSpeed)
        assertEquals(true, completed.atPlayback(8L, incoming.id, true, 1f, incomingQueue, 12_000L)?.isPlaying)

        val settled = assertNotNull(completed.atPlayback(8L, incoming.id, true, 1f, incomingQueue, 15_000L))
        assertEquals(47_000L, settled.positionMs)
        // Reopening the player or seeking backward must not replay a finish that already elapsed.
        assertEquals(47_000L, completed.atPlayback(8L, incoming.id, false, 1f, incomingQueue, 1_000L)?.positionMs)
    }

    @Test
    fun successfulHandoffKeepsTheSameTransitionVisibleAcrossTrackIdentityChange() {
        val outgoingFrame = assertNotNull(visibleAutomixArtwork(arm().atPlayback(7L, queue, 43_950L, true, 1f)))
        val completed = CompletedAutomixArtwork(8L, outgoingFrame, 11L, 12_000L)
        val incomingFrame =
            assertNotNull(
                visibleAutomixArtwork(completed.atPlayback(8L, incoming.id, true, 1f, queue.copy(currentIndex = 1), 12_000L)),
            )

        assertEquals(outgoingFrame.transitionId, incomingFrame.transitionId)
        assertEquals(outgoingFrame.incomingSongId, incomingFrame.incomingSongId)
        assertEquals(outgoingFrame.incomingArtworkUrl, incomingFrame.incomingArtworkUrl)
        assertEquals(outgoingFrame.endMs, incomingFrame.positionMs)
        assertEquals(true, incomingFrame.isComplete)
    }

    @Test
    fun completedHandoffCannotSurviveAReplacementPlaybackOrQueueOccurrence() {
        val incomingQueue = queue.copy(currentIndex = 1)
        val completed = CompletedAutomixArtwork(8L, artwork, 11L, 12_000L)
        assertNull(completed.atPlayback(9L, incoming.id, true, 1f, incomingQueue, 12_000L))
        assertNull(completed.atPlayback(8L, incoming.id, true, 1f, incomingQueue, 12_000L))

        val replaced = CompletedAutomixArtwork(8L, artwork, 11L, 12_000L)
        val replacementQueue = MusicQueueState(listOf(MusicQueueEntry(20L, incoming)), 0)
        assertNull(replaced.atPlayback(8L, incoming.id, true, 1f, replacementQueue, 12_000L))
    }

    @Test
    fun aLateHandoffPreservesElapsedFinishTimeInsteadOfRestartingIt() {
        val completed = CompletedAutomixArtwork(8L, artwork.copy(positionMs = 46_500L), 11L, 12_000L)
        val incomingQueue = queue.copy(currentIndex = 1)
        assertEquals(46_500L, completed.atPlayback(8L, incoming.id, true, 1f, incomingQueue, 12_000L)?.positionMs)
        assertEquals(47_500L, completed.atPlayback(8L, incoming.id, true, 1f, incomingQueue, 13_000L)?.positionMs)
        assertEquals(47_500L, completed.atPlayback(8L, incoming.id, true, 1f, incomingQueue, 1_000L)?.positionMs)
    }

    @Test
    fun newlyArmedNextPairWaitsForThePreviousHandoffToFinish() {
        val nextPair = artwork.copy(transitionId = "8:12:next", outgoingSongId = incoming.id, incomingSongId = "next")
        val nextPairVisible = nextPair.copy(positionMs = nextPair.startMs - AUTOMIX_ARTWORK_PREPARE_DURATION_MS)
        val settling = artwork.copy(positionMs = artwork.endMs + AUTOMIX_ARTWORK_SETTLE_DURATION_MS - 1L, isComplete = true)
        val settled = settling.copy(positionMs = artwork.endMs + AUTOMIX_ARTWORK_SETTLE_DURATION_MS)

        assertEquals(settling, selectAutomixArtwork(nextPair, settling))
        assertEquals(settling, selectAutomixArtwork(nextPairVisible, settling))
        assertEquals(settled, selectAutomixArtwork(nextPair, settled))
        assertEquals(settled, selectAutomixArtwork(nextPairVisible.copy(positionMs = nextPairVisible.positionMs - 1L), settled))
        assertEquals(nextPairVisible, selectAutomixArtwork(nextPairVisible, settled))
        assertEquals(settled, selectAutomixArtwork(null, settled))
        assertEquals(nextPair, selectAutomixArtwork(nextPair, null))
        assertNull(selectAutomixArtwork(null, null))
    }

    @Test
    fun visibilityStartsAtPrerollAndCompletedFrameStaysStableUntilInvalidation() {
        val activationMs = artwork.startMs - AUTOMIX_ARTWORK_PREPARE_DURATION_MS
        val before = artwork.copy(positionMs = activationMs - 1L)
        val active = artwork.copy(positionMs = activationMs)
        assertNull(visibleAutomixArtwork(null))
        assertNull(visibleAutomixArtwork(artwork.copy(positionMs = 0L)))
        assertNull(visibleAutomixArtwork(before))
        assertEquals(active, visibleAutomixArtwork(active))

        val finalFrame = artwork.copy(positionMs = artwork.endMs + AUTOMIX_ARTWORK_SETTLE_DURATION_MS - 1L, isComplete = true)
        val settledFrame = finalFrame.copy(positionMs = finalFrame.positionMs + 1L)
        assertEquals(finalFrame, visibleAutomixArtwork(finalFrame))
        assertEquals(settledFrame, visibleAutomixArtwork(settledFrame))
        assertEquals(settledFrame, visibleAutomixArtwork(finalFrame.copy(positionMs = finalFrame.positionMs + 60_000L)))
    }

    @Test
    fun outgoingTailKeepsIncomingArtworkWithoutPublishingUnchangingClockTicks() {
        val settled = artwork.copy(positionMs = artwork.endMs + AUTOMIX_ARTWORK_SETTLE_DURATION_MS)
        assertEquals(settled, visibleAutomixArtwork(settled))
        assertEquals(settled, visibleAutomixArtwork(settled.copy(positionMs = settled.positionMs + 1L)))
        assertEquals(settled, visibleAutomixArtwork(settled.copy(positionMs = settled.positionMs + 10_000L)))
    }

    private fun arm() = ArmedAutomixArtwork(7L, 10L, 11L, artwork)

    private fun song(id: String) = SongItem(id = id, title = id, thumbnail = "$id.jpg", artists = emptyList(), album = null)
}
