package com.metrolist.shared.playlistimport

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaylistJsonNullTest {
    @Test
    fun amazonTracksUseAlbumAndDurationFromTheAvailableFields() {
        val publicTrack =
            Json
                .parseToJsonElement(
                    """{"name":"Friday","inAlbum":{"name":"Tally Of The Yes Men"},"durationSeconds":null,"duration":"PT4M48S"}""",
                ).jsonObject
                .amazonTrack()
        val libraryTrack =
            Json
                .parseToJsonElement(
                    """{"title":"Friday","albumName":"Tally Of The Yes Men","durationMs":288900}""",
                ).jsonObject
                .amazonTrack()
        assertEquals("Tally Of The Yes Men", publicTrack?.album)
        assertEquals(288L, publicTrack?.durationSeconds)
        assertEquals(publicTrack, libraryTrack)
    }

    @Test
    fun nullFieldsDoNotHideFallbackMetadataAndVideoReference() {
        val track =
            UniversalPlaylistParser
                .parse(
                    """[{"title":null,"name":"Song","artist":null,"artistName":"Artist","videoId":null,"url":"https://youtu.be/abcdefghijk"}]""",
                ).single()
        assertEquals("Song", track.title)
        assertEquals("Song", track.customTitle)
        assertEquals("Artist", track.artist)
        assertEquals("abcdefghijk", track.videoId)
    }

    @Test
    fun nullVideoIdDoesNotHideValidUrl() {
        val track =
            UniversalPlaylistParser
                .parse(
                    """[{"title":"Song","videoId":null,"url":"https://youtu.be/abcdefghijk"}]""",
                ).single()
        assertEquals("abcdefghijk", track.videoId)
    }

    @Test
    fun nullTitleDoesNotBecomeCustomTitle() {
        val track =
            UniversalPlaylistParser
                .parse(
                    """[{"title":null,"videoId":"abcdefghijk"}]""",
                ).single()
        assertEquals("", track.title)
        assertNull(track.customTitle)
    }

    @Test
    fun nullArtistsAreOmittedFromArrays() {
        val track =
            UniversalPlaylistParser
                .parse(
                    """[{"title":"Song","artists":[null,{"name":null},{"name":"Artist"},"Guest"]}]""",
                ).single()
        assertEquals("Artist, Guest", track.artist)
    }

    @Test
    fun literalNullTextIsPreserved() {
        val track =
            UniversalPlaylistParser
                .parse(
                    """[{"title":"null","artist":"null","videoId":"abcdefghijk"}]""",
                ).single()
        assertEquals("null", track.title)
        assertEquals("null", track.artist)
    }
}
