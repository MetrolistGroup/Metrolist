package com.metrolist.shared.deviceconnect

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.MusicQueueSnapshot
import com.metrolist.shared.playback.QUEUE_SOURCE_ADDED_MANUALLY
import com.metrolist.shared.playback.QUEUE_SOURCE_RECOMMENDED
import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceConnectPitchCodecTest {
    @Test
    fun pitchSurvivesCommandsSnapshotsTransfersAndScalarUpdates() {
        val command = DcPlaybackCommand(DcPlaybackAction.PITCH, pitch = 0.75f)
        val snapshot =
            DcPlaybackSnapshot(
                "session",
                1,
                1,
                1,
                DcLocalPlaybackState(speed = 1.25f, pitch = 0.75f, canExtendQueue = true, playbackError = DcSyncError.UNAVAILABLE),
            )
        val messages =
            listOf(
                DcSyncMessage(DcSyncMessageType.COMMAND, command = command),
                DcSyncMessage(DcSyncMessageType.STATE, snapshot = snapshot, selectionRevision = 1L),
                DcSyncMessage(DcSyncMessageType.TRANSFER, snapshot = snapshot),
                DcSyncMessage(
                    DcSyncMessageType.UPDATE,
                    revision = 3L,
                    selectionRevision = 2L,
                    speed = 1.25f,
                    pitch = 0.75f,
                    canExtendQueue = true,
                    playbackError = DcSyncError.UNAVAILABLE,
                ),
            )
        for (message in messages) {
            assertEquals(message, DcJson.decodeFromString<DcSyncMessage>(DcJson.encodeToString(message)))
        }
    }

    @Test
    fun absentPitchAndCapabilityKeepLegacyDefaults() {
        val info =
            DcJson.decodeFromString<DeviceInfoPayload>(
                """{"deviceId":"old","deviceName":"Old","model":"desktop","playbackVersion":4}""",
            )
        assertFalse(info.supportsPlaybackPitch)
        assertNull(DcJson.decodeFromString<DcLocalPlaybackState>("""{"speed":1.25}""").pitch)
        assertNull(DcJson.decodeFromString<DcSyncMessage>("""{"type":"UPDATE","speed":1.25}""").pitch)
        val legacyState = DcJson.decodeFromString<DcLocalPlaybackState>("""{"ready":false}""")
        val legacyUpdate = DcJson.decodeFromString<DcSyncMessage>("""{"type":"UPDATE","ready":false}""")
        assertFalse(legacyState.canExtendQueue)
        assertFalse(legacyUpdate.canExtendQueue)
        assertEquals(0L, legacyUpdate.selectionRevision)
        assertNull(legacyState.playbackError)
        assertNull(legacyUpdate.playbackError)
        val command = DcJson.decodeFromString<DcPlaybackCommand>("""{"action":"SPEED","speed":1.25}""")
        assertNull(command.pitch)
        assertEquals(0.75f, reduceDcPlayback(DcLocalPlaybackState(pitch = 0.75f), command)!!.playback.pitch)
    }

    @Test
    fun legacyReadersIgnorePitchAndCapabilityFields() {
        val state = DcLocalPlaybackState(speed = 1.25f, pitch = 0.75f, canExtendQueue = true, playbackError = DcSyncError.UNAVAILABLE)
        assertEquals(1.25f, DcJson.decodeFromString<LegacyPlayback>(DcJson.encodeToString(state)).speed)
        val update =
            DcSyncMessage(
                DcSyncMessageType.UPDATE,
                selectionRevision = 1L,
                speed = 1.5f,
                pitch = 0.75f,
                canExtendQueue = true,
                playbackError = DcSyncError.UNAVAILABLE,
            )
        assertEquals(1.5f, DcJson.decodeFromString<LegacyPlayback>(DcJson.encodeToString(update)).speed)
        val info = DeviceInfoPayload("new", "New", "desktop", playbackVersion = 4, supportsPlaybackPitch = true)
        assertEquals(4, DcJson.decodeFromString<LegacyDeviceInfo>(DcJson.encodeToString(info)).playbackVersion)
    }

    @Serializable
    private data class LegacyPlayback(
        val speed: Float = 1f,
    )

    @Serializable
    private data class LegacyDeviceInfo(
        val playbackVersion: Int = 0,
    )

    private val seed = SongItem("seed", "Seed", null, emptyList(), null)

    @Test
    fun replaceQueueCarriesRecommendationLockAndExplicitRepeat() {
        val state = DcLocalPlaybackState(repeatMode = DcRepeatMode.ALL)
        val command =
            DcPlaybackCommand(
                DcPlaybackAction.REPLACE_QUEUE,
                songs = listOf(seed),
                index = 0,
                finite = true,
                recommendationsLocked = true,
                repeatMode = DcRepeatMode.OFF,
            )

        val next = reduceDcPlayback(state, command)!!.playback

        assertTrue(next.recommendationsLocked)
        assertEquals(DcRepeatMode.OFF, next.repeatMode)
    }

    @Test
    fun radioQueueClearsLockAndKeepsRepeatWhenNoOverrideIsSent() {
        val state = DcLocalPlaybackState(recommendationsLocked = true, repeatMode = DcRepeatMode.ALL)
        val command =
            DcPlaybackCommand(
                DcPlaybackAction.REPLACE_QUEUE,
                songs = listOf(seed),
                index = 0,
                finite = false,
                explicitRadioQueue = true,
                recommendationsLocked = false,
            )

        val next = reduceDcPlayback(state, command)!!.playback

        assertFalse(next.recommendationsLocked)
        assertEquals(DcRepeatMode.ALL, next.repeatMode)
    }

    @Test
    fun queueReplacementCarriesSongsOnlyThroughCommandsAndSnapshots() {
        val command =
            DcPlaybackCommand(
                DcPlaybackAction.REPLACE_QUEUE,
                songs = listOf(seed),
                index = 0,
                songsOnly = true,
            )
        val wire = DcJson.encodeToString(command)
        val received = DcJson.decodeFromString<DcPlaybackCommand>(wire)
        val next = reduceDcPlayback(DcLocalPlaybackState(), received)!!.playback
        val message = DcSyncMessage(DcSyncMessageType.STATE, snapshot = DcPlaybackSnapshot("session", 1, 1, 1, next.forWire()))
        val followed = DcJson.decodeFromString<DcSyncMessage>(DcJson.encodeToString(message)).snapshot!!.playback

        assertTrue(followed.queue.recommendationsSongsOnly)
        assertEquals(command.songs, DcJson.decodeFromString<LegacyQueueCommand>(wire).songs)
        val legacy =
            DcJson.decodeFromString<DcPlaybackCommand>(
                """{"action":"REPLACE_QUEUE","songs":${DcJson.encodeToString(listOf(seed))},"index":0}""",
            )
        assertFalse(reduceDcPlayback(next, legacy)!!.playback.queue.recommendationsSongsOnly)
    }

    @Test
    fun lockSurvivesWireRoundTripAndOlderPeersDefaultToUnlocked() {
        val state = DcLocalPlaybackState(recommendationsLocked = true, repeatMode = DcRepeatMode.OFF)
        val message = DcSyncMessage(DcSyncMessageType.STATE, snapshot = DcPlaybackSnapshot("session", 1, 1, 1, state.forWire()))

        assertEquals(message, DcJson.decodeFromString<DcSyncMessage>(DcJson.encodeToString(message)))
        assertFalse(DcJson.decodeFromString<DcLocalPlaybackState>("""{"finite":true}""").recommendationsLocked)
    }

    @Test
    fun remoteSelectionPromotesOnlyTheChosenSuggestion() {
        val suggested = seed.copy(id = "suggested", queueSourceTitle = QUEUE_SOURCE_RECOMMENDED)
        val chosen = suggested.copy(playlistOccurrenceId = "chosen")
        val queued = seed.copy(id = "queued")
        val promoted = chosen.copy(queueSourceTitle = QUEUE_SOURCE_ADDED_MANUALLY)
        val cases =
            listOf(
                listOf(seed, queued, suggested, chosen) to listOf(seed, promoted, queued, suggested),
                listOf(seed, chosen, suggested) to listOf(seed, promoted, suggested),
            )
        for ((songs, expected) in cases) {
            val queue = MusicQueueSnapshot(displayedItems = songs, originalItems = songs, currentIndex = 0)
            val state = DcLocalPlaybackState(queue = queue, canExtendQueue = true)
            val command = DcPlaybackCommand(DcPlaybackAction.SELECT, index = songs.indexOf(chosen), toIndex = 1, promoteSuggestion = true)
            val received = DcJson.decodeFromString<DcPlaybackCommand>(DcJson.encodeToString(command))
            val advanced = reduceDcPlayback(state, DcPlaybackCommand(DcPlaybackAction.NEXT))!!.playback
            val selected = reduceDcPlayback(advanced, received)!!.playback
            val previous = reduceDcPlayback(selected, DcPlaybackCommand(DcPlaybackAction.PREVIOUS))!!.playback
            val next = reduceDcPlayback(previous, DcPlaybackCommand(DcPlaybackAction.NEXT))!!.playback

            assertEquals(1, selected.queue.currentIndex)
            assertEquals(0, previous.queue.currentIndex)
            assertEquals(expected, previous.queue.displayedItems)
            assertEquals(promoted, next.queue.displayedItems[next.queue.currentIndex])
            assertTrue(next.canExtendQueue)
        }
    }

    @Test
    fun ordinarySelectionLeavesTheSourceIntactAndInvalidPromotionIsRejected() {
        val songs = listOf(seed, seed.copy(id = "suggested", queueSourceTitle = QUEUE_SOURCE_RECOMMENDED))
        val state = DcLocalPlaybackState(queue = MusicQueueSnapshot(displayedItems = songs, originalItems = songs, currentIndex = 0))
        val select = DcJson.decodeFromString<DcPlaybackCommand>("""{"action":"SELECT","index":1,"toIndex":1}""")

        assertEquals(songs, reduceDcPlayback(state, select)!!.playback.queue.displayedItems)
        assertNull(reduceDcPlayback(state, select.copy(index = 0, toIndex = 0, promoteSuggestion = true)))
    }

    @Test
    fun selectionCommandsCarryPausedIntentWithoutChangingNaturalAdvance() {
        val nextSong = seed.copy(id = "next")
        val songs = listOf(seed, nextSong)
        val state =
            DcLocalPlaybackState(
                queue = MusicQueueSnapshot(displayedItems = songs, originalItems = songs, currentIndex = 0),
                ready = true,
            )
        for (playing in listOf(false, true)) {
            val swipe = DcPlaybackCommand(DcPlaybackAction.SELECT, index = 0, startPlaying = !playing, preservePlaying = true)
            val received = DcJson.decodeFromString<DcPlaybackCommand>(DcJson.encodeToString(swipe))
            val action = if (playing) DcPlaybackAction.PLAY else DcPlaybackAction.PAUSE
            val before = state.copy(queue = state.queue.copy(currentIndex = 1), playing = !playing)
            val updated = reduceDcPlayback(before, DcPlaybackCommand(action))!!.playback
            val previous = reduceDcPlayback(updated, received)!!.playback
            assertEquals(0, previous.queue.currentIndex)
            assertEquals(playing, previous.playing)
        }
        for (action in listOf(DcPlaybackAction.SELECT, DcPlaybackAction.REPLACE_QUEUE)) {
            for (startPlaying in listOf(false, true, null)) {
                val command = DcPlaybackCommand(action, songs = songs, index = 1, startPlaying = startPlaying)
                val received = DcJson.decodeFromString<DcPlaybackCommand>(DcJson.encodeToString(command))
                val next = reduceDcPlayback(state, received)!!.playback

                assertEquals("next", next.queue.displayedItems[next.queue.currentIndex].id)
                assertEquals(startPlaying != false, next.playing)
                assertFalse(next.ready)
            }
        }
        for (startPlaying in listOf(false, true, null)) {
            for (action in listOf(DcPlaybackAction.NEXT, DcPlaybackAction.PREVIOUS)) {
                val command = DcPlaybackCommand(action, startPlaying = startPlaying)
                val received = DcJson.decodeFromString<DcPlaybackCommand>(DcJson.encodeToString(command))
                val initial = state.copy(queue = state.queue.copy(currentIndex = if (action == DcPlaybackAction.NEXT) 0 else 1))
                val selected = reduceDcPlayback(initial, received)!!.playback
                assertEquals(startPlaying != false, selected.playing)
                assertEquals(if (action == DcPlaybackAction.NEXT) 1 else 0, selected.queue.currentIndex)
            }
        }
        val advanced = reduceDcPlayback(state, DcJson.decodeFromString<DcPlaybackCommand>("""{"action":"NEXT"}"""))!!.playback
        assertTrue(advanced.playing)
        assertEquals(1, advanced.queue.currentIndex)
        val previous = DcJson.decodeFromString<DcPlaybackCommand>("""{"action":"PREVIOUS","startPlaying":false}""")
        val wrapped = reduceDcPlayback(state.copy(positionMs = 1_000L, repeatMode = DcRepeatMode.ALL), previous)!!.playback
        assertEquals(1, wrapped.queue.currentIndex)
        assertFalse(wrapped.playing)
        val restarted =
            reduceDcPlayback(
                state.copy(positionMs = 4_000L, playing = true, repeatMode = DcRepeatMode.ALL),
                previous,
            )!!.playback
        assertEquals(0, restarted.queue.currentIndex)
        assertEquals(0L, restarted.positionMs)
        assertTrue(restarted.playing)
        assertTrue(restarted.ready)
        for (playing in listOf(false, true)) {
            for (startPlaying in listOf(false, true)) {
                val command =
                    DcPlaybackCommand(
                        DcPlaybackAction.REPLACE_QUEUE,
                        songs = songs,
                        index = 0,
                        preserveCurrentTrack = true,
                        startPlaying = startPlaying,
                    )
                val received = DcJson.decodeFromString<DcPlaybackCommand>(DcJson.encodeToString(command))
                val retained = reduceDcPlayback(state.copy(playing = playing), received)!!.playback
                assertEquals(playing, retained.playing)
                assertTrue(retained.ready)
            }
        }
    }

    @Test
    fun removalUndoPreservesTheLiveOccurrenceAndPlaybackThroughTheWire() {
        val songs = listOf(seed, seed.copy(id = "removed"), seed, seed.copy(id = "also-removed"))
        val original =
            MusicQueueSnapshot(
                displayedItems = songs,
                originalItems = listOf(songs[1], seed, songs[3], seed),
                currentIndex = 0,
                isShuffled = true,
                originalIndices = listOf(1, 0, 3, 2),
            )
        val command =
            DcPlaybackCommand(
                DcPlaybackAction.RESTORE_QUEUE,
                queue = original,
                indices = setOf(1, 3),
                preserveCurrentTrack = true,
                startPlaying = true,
            )
        val received = DcJson.decodeFromString<DcPlaybackCommand>(DcJson.encodeToString(command))
        for (playing in listOf(false, true)) {
            val live =
                DcLocalPlaybackState(
                    queue =
                        MusicQueueSnapshot(
                            displayedItems = listOf(seed, seed),
                            originalItems = listOf(seed, seed),
                            currentIndex = 1,
                            isShuffled = true,
                            originalIndices = listOf(0, 1),
                        ),
                    positionMs = 4_200L,
                    durationMs = 9_000L,
                    playing = playing,
                    ready = true,
                )
            val restored = reduceDcPlayback(live, received)!!
            assertEquals(songs, restored.playback.queue.displayedItems)
            assertEquals(original.originalItems, restored.playback.queue.originalItems)
            assertEquals(original.originalIndices, restored.playback.queue.originalIndices)
            assertTrue(restored.playback.queue.isShuffled)
            assertEquals(2, restored.playback.queue.currentIndex)
            assertEquals(4_200L, restored.playback.positionMs)
            assertEquals(9_000L, restored.playback.durationMs)
            assertEquals(playing, restored.playback.playing)
            assertTrue(restored.playback.ready)
            assertFalse(restored.trackChanged)
            val unrelated =
                live.copy(
                    queue =
                        live.queue.copy(
                            displayedItems = listOf(seed),
                            originalItems = listOf(seed),
                            currentIndex = 0,
                            originalIndices = listOf(0),
                        ),
                )
            assertNull(reduceDcPlayback(unrelated, received))
        }
        val cleared = reduceDcPlayback(DcLocalPlaybackState(queue = original), DcPlaybackCommand(DcPlaybackAction.CLEAR))!!.playback
        val populated = reduceDcPlayback(cleared, DcPlaybackCommand(DcPlaybackAction.ADD, songs = songs))!!.playback
        val removed = reduceDcPlayback(populated, DcPlaybackCommand(DcPlaybackAction.REMOVE, index = 1))!!.playback
        val restoreUnselected =
            DcPlaybackCommand(
                DcPlaybackAction.RESTORE_QUEUE,
                queue = populated.queue,
                indices = setOf(1),
                preserveCurrentTrack = true,
                startPlaying = true,
            )
        val restored =
            reduceDcPlayback(removed, DcJson.decodeFromString<DcPlaybackCommand>(DcJson.encodeToString(restoreUnselected)))!!
        assertEquals(populated.queue.displayedItems, restored.playback.queue.displayedItems)
        assertEquals(-1, restored.playback.queue.currentIndex)
        assertFalse(restored.playback.playing)
        assertFalse(restored.trackChanged)
        val selected = reduceDcPlayback(removed, DcPlaybackCommand(DcPlaybackAction.SELECT, index = 0))!!.playback
        val resumedUndo =
            reduceDcPlayback(selected, DcJson.decodeFromString<DcPlaybackCommand>(DcJson.encodeToString(restoreUnselected)))!!
        assertEquals(populated.queue.displayedItems, resumedUndo.playback.queue.displayedItems)
        assertEquals(0, resumedUndo.playback.queue.currentIndex)
        assertTrue(resumedUndo.playback.playing)
        assertEquals(selected.positionMs, resumedUndo.playback.positionMs)
        assertFalse(resumedUndo.trackChanged)
    }

    @Test
    fun queueInsertionsApplyTheSendersDuplicatePolicyToTheReceiversQueue() {
        val nextSong = seed.copy(id = "next")
        val songs = listOf(seed, nextSong, seed.copy(id = "other"), nextSong)
        val state = DcLocalPlaybackState(queue = MusicQueueSnapshot(displayedItems = songs, originalItems = songs, currentIndex = 0))
        for (action in listOf(DcPlaybackAction.ADD, DcPlaybackAction.PLAY_NEXT)) {
            for (preventDuplicates in listOf(false, true)) {
                val command = DcPlaybackCommand(action, songs = listOf(seed, nextSong, nextSong), preventDuplicates = preventDuplicates)
                val wire = DcJson.encodeToString(command)
                val received = DcJson.decodeFromString<DcPlaybackCommand>(wire)
                val next = reduceDcPlayback(state, received)!!.playback
                val expected =
                    if (preventDuplicates) {
                        listOf("seed", "next", "other")
                    } else {
                        listOf("seed", "seed", "next", "next", "next", "other", "next")
                    }

                assertEquals(expected, next.queue.displayedItems.map { it.id })
                assertEquals(0, next.queue.currentIndex)
                assertEquals(command.songs, DcJson.decodeFromString<LegacyQueueCommand>(wire).songs)
            }
        }
    }

    @Test
    fun addedSongsKeepTheirOrderAheadOfTheUpcomingQueueUnlessTheSenderOptsOut() {
        val songs = listOf(seed, seed.copy(id = "album"), seed.copy(id = "radio", queueSourceTitle = QUEUE_SOURCE_RECOMMENDED))
        for (beforeUpcoming in listOf(true, false)) {
            var state = DcLocalPlaybackState(queue = MusicQueueSnapshot(displayedItems = songs, originalItems = songs, currentIndex = 0))
            for (id in listOf("first", "second")) {
                val command =
                    DcPlaybackCommand(DcPlaybackAction.ADD, songs = listOf(seed.copy(id = id)), addBeforeUpcoming = beforeUpcoming)
                val received = DcJson.decodeFromString<DcPlaybackCommand>(DcJson.encodeToString(command))
                state = reduceDcPlayback(state, received)!!.playback
            }
            val expected =
                if (beforeUpcoming) {
                    listOf("seed", "first", "second", "album", "radio")
                } else {
                    listOf("seed", "album", "first", "second", "radio")
                }
            assertEquals(expected, state.queue.displayedItems.map { it.id })
        }
    }

    @Serializable
    private data class LegacyQueueCommand(
        val action: DcPlaybackAction,
        val songs: List<SongItem>,
    )
}
