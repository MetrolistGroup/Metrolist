package com.metrolist.shared.api.listenbrainz

import kotlin.test.Test
import kotlin.test.assertEquals

class ListenBrainzPlaylistParsingTest {
    @Test
    fun createdForPlaylistsReadsAlgorithmMarkerAndModificationTime() {
        val refs =
            ListenBrainz.parseCreatedForPlaylists(
                """{"count":25,"offset":0,"playlist_count":2,"playlists":[
                    {"playlist":{"creator":"SolidSquib","date":"2026-12-21T14:39:15.679060+00:00","extension":{"https://musicbrainz.org/doc/jspf#playlist":{"additional_metadata":{"algorithm_metadata":{"source_patch":"weekly-exploration"},"expires_at":"2026-12-28T00:27:54.705922+00:00"},"creator":"SolidSquib","last_modified_at":"2026-12-21T14:39:15.679060+00:00","public":true}},"identifier":"https://listenbrainz.org/playlist/c27d7def-b2e9-4d99-b28c-f23ec2a11c6c","title":"Weekly Exploration for SolidSquib, week of 2026-12-21 Mon","track":[]}},
                    {"playlist":{"creator":"SolidSquib","date":"2026-12-21T00:08:03.261194+00:00","extension":{"https://musicbrainz.org/doc/jspf#playlist":{"additional_metadata":{"algorithm_metadata":{"source_patch":"weekly-jams"}},"creator":"SolidSquib","last_modified_at":"2026-12-21T00:08:03.261194+00:00","public":true}},"identifier":"https://listenbrainz.org/playlist/8cd9c3ef-6460-49d3-89c6-62ecc4b0e7d6","title":"Weekly Jams for SolidSquib, week of 2026-12-21 Mon","track":[]}}
                ]}""",
            )
        assertEquals(2, refs.size)
        val exploration = refs[0]
        assertEquals("c27d7def-b2e9-4d99-b28c-f23ec2a11c6c", exploration.mbid)
        assertEquals("weekly-exploration", exploration.sourcePatch)
        assertEquals("2026-12-21T14:39:15.679060+00:00", exploration.lastModifiedAt)
        assertEquals("Weekly Exploration for SolidSquib, week of 2026-12-21 Mon", exploration.title)
        assertEquals("weekly-jams", refs[1].sourcePatch)
    }

    @Test
    fun playlistTracksReadsJspfNamesAndSkipsUntitledTracks() {
        val tracks =
            ListenBrainz.parsePlaylistTracks(
                """{"playlist":{"creator":"SolidSquib","identifier":"https://listenbrainz.org/playlist/c27d7def-b2e9-4d99-b28c-f23ec2a11c6c","title":"Weekly Exploration for SolidSquib, week of 2026-12-21 Mon","track":[
                    {"album":"Inside In/Inside Out","creator":"The Kooks","duration":204000,"extension":{"https://musicbrainz.org/doc/jspf#track":{"added_at":"2026-12-21T00:27:56.144495+00:00","added_by":"listenbrainz","additional_metadata":{"artists":[{"artist_credit_name":"The Kooks","artist_mbid":"f82f3a3e-29c2-42ca-b589-bc5dc210fa9e","join_phrase":""}],"caa_id":6079781756},"artist_identifiers":["https://musicbrainz.org/artist/f82f3a3e-29c2-42ca-b589-bc5dc210fa9e"]}},"identifier":["https://musicbrainz.org/recording/32c2aff2-2eef-4578-a7f3-a48f94658c94"],"title":"Naïve"},
                    {"creator":"No Title","duration":100000,"identifier":["https://musicbrainz.org/recording/00000000-0000-0000-0000-000000000000"]},
                    {"album":"Some Album","creator":"An Artist","duration":180000,"identifier":[],"title":"Second Song"}
                ]}}""",
            )
        assertEquals(2, tracks.size)
        val first = tracks[0]
        assertEquals("Naïve", first.title)
        assertEquals("The Kooks", first.artist)
        assertEquals("Inside In/Inside Out", first.album)
        assertEquals(204000L, first.durationMs)
        assertEquals("Second Song", tracks[1].title)
        assertEquals(180000L, tracks[1].durationMs)
    }
}
