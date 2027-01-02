package com.metrolist.shared.musiclink

import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlistimport.importJson
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExternalMusicLinkTest {
    private val spotifyId = "7MXVkk9YMctZqd1Srtv4MB"

    @Test
    fun findsSpotifyLinks() {
        val song = ExternalMusicLink.Spotify(MusicLinkType.SONG, spotifyId)
        listOf(
            "https://open.spotify.com/track/$spotifyId?si=abc",
            "open.spotify.com/intl-de/track/$spotifyId",
            "https://open.spotify.com/embed/track/$spotifyId",
            "spotify:track:$spotifyId",
            "Listen to this: https://open.spotify.com/track/$spotifyId, it is good",
            "Listen to this: https://open.spotify.com/track/$spotifyId.",
            "[Starboy](https://open.spotify.com/track/$spotifyId)",
            "[Starboy](<https://open.spotify.com/track/$spotifyId>)",
            "([Starboy](https://open.spotify.com/track/$spotifyId)).",
            "metrolist://open?url=https%3A%2F%2Fopen.spotify.com%2Ftrack%2F$spotifyId",
        ).forEach { assertEquals(song, parseExternalMusicLink(it), it) }
        assertEquals(
            ExternalMusicLink.Spotify(MusicLinkType.PLAYLIST, spotifyId),
            parseExternalMusicLink("https://open.spotify.com/user/someone/playlist/$spotifyId"),
        )
        assertEquals(ExternalMusicLink.SpotifyShort("https://spotify.link/AbC123"), parseExternalMusicLink("https://spotify.link/AbC123"))
        assertEquals(ExternalMusicLink.SpotifyShort("https://spotify.link/AbC123"), parseExternalMusicLink("(https://spotify.link/AbC123)."))
        assertEquals(ExternalMusicLink.SpotifyShort("https://spotify.link/AbC123."), parseExternalMusicLink("<https://spotify.link/AbC123.>"))
        assertEquals(ExternalMusicLink.SpotifyShort("https://spotify.link/AbC123."), parseExternalMusicLink("[Starboy](<https://spotify.link/AbC123.>)"))
        assertEquals(ExternalMusicLink.SpotifyShort("https://spotify.link/Ab(C)123"), parseExternalMusicLink("([Starboy](https://spotify.link/Ab(C)123))."))
    }

    @Test
    fun findsAppleMusicLinks() {
        mapOf(
            "https://music.apple.com/us/album/starboy-feat-daft-punk/1440870373?i=1440870379" to
                ExternalMusicLink.AppleMusic(MusicLinkType.SONG, "1440870379", "us"),
            "https://music.apple.com/jp/album/夜に駆ける/1490256978" to
                ExternalMusicLink.AppleMusic(MusicLinkType.ALBUM, "1490256978", "jp"),
            "https://music.apple.com/de/song/starboy/1440870379" to
                ExternalMusicLink.AppleMusic(MusicLinkType.SONG, "1440870379", "de"),
            "Try this one: https://music.apple.com/de/song/starboy/1440870379!" to
                ExternalMusicLink.AppleMusic(MusicLinkType.SONG, "1440870379", "de"),
            "https://itunes.apple.com/gb/artist/queen/id3296287" to
                ExternalMusicLink.AppleMusic(MusicLinkType.ARTIST, "3296287", "gb"),
            "https://music.apple.com/playlist/todays-hits/pl.f4d106fed2bd41149aaacabb233eb5eb" to
                ExternalMusicLink.AppleMusic(MusicLinkType.PLAYLIST, "pl.f4d106fed2bd41149aaacabb233eb5eb", null),
        ).forEach { (link, expected) -> assertEquals(expected, parseExternalMusicLink(link), link) }
    }

    @Test
    fun leavesOtherTextToSearch() {
        listOf(
            "spotify",
            "https://open.spotify.com/",
            "https://open.spotify.com/track/short",
            "https://open.spotify.com/episode/$spotifyId",
            "https://example.com/track/$spotifyId?from=open.spotify.com",
            "https://music.apple.com/us/browse",
            "https://music.youtube.com/watch?v=34Na4j8AVgA",
        ).forEach { assertNull(parseExternalMusicLink(it), it) }
    }

    @Test
    fun readsSpotifyAndAppleMetadata() {
        val spotify =
            """{"type":"track","name":"Starboy","artists":[{"name":"The Weeknd"},{"name":"Daft Punk"}],"duration":230453,"isExplicit":true}"""
        assertEquals(
            MusicLinkMetadata(MusicLinkType.SONG, "Starboy", "The Weeknd, Daft Punk", durationSeconds = 230, isExplicit = true),
            spotifyLinkMetadata(MusicLinkType.SONG, importJson.parseToJsonElement(spotify).jsonObject),
        )
        val apple =
            """{"resultCount":1,"results":[{"wrapperType":"track","trackName":"Starboy","artistName":"The Weeknd & Daft Punk",
            "collectionName":"Starboy","trackTimeMillis":230453,"trackExplicitness":"explicit"}]}"""
        assertEquals(
            MusicLinkMetadata(MusicLinkType.SONG, "Starboy", "The Weeknd & Daft Punk", "Starboy", 230, true),
            appleLinkMetadata(MusicLinkType.SONG, apple),
        )
        assertNull(appleLinkMetadata(MusicLinkType.SONG, """{"resultCount":0,"results":[]}"""))
    }

    @Test
    fun picksTheLinkedRecording() {
        val remaster = MusicLinkMetadata(MusicLinkType.SONG, "Bohemian Rhapsody - Remastered 2011", "Queen", durationSeconds = 354)
        val live = song("live", "Bohemian Rhapsody (Live Aid)", "Queen", 354)
        val studio = song("studio", "Bohemian Rhapsody", "Queen", 355)
        assertEquals("studio", remaster.matchSong(listOf(live, studio))?.id)
        assertNull(remaster.matchSong(listOf(live, song("cover", "Bohemian Rhapsody", "Someone Else", 320))))
        assertNull(remaster.copy(title = "Bohemian Rhapsody - Live, Remastered 2011").matchSong(listOf(studio)))

        val explicit = MusicLinkMetadata(MusicLinkType.SONG, "Starboy", "The Weeknd, Daft Punk", durationSeconds = 230, isExplicit = true)
        val clean = song("clean", "Starboy (feat. Daft Punk)", "The Weeknd", 230)
        assertEquals("explicit", explicit.matchSong(listOf(clean, clean.copy(id = "explicit", isExplicit = true)))?.id)
        assertEquals("clean", explicit.matchSong(listOf(clean))?.id)

        val localized = MusicLinkMetadata(MusicLinkType.SONG, "First Love", "宇多田ヒカル", durationSeconds = 258)
        val top = song("top", "First Love", "Hikaru Utada", 257).copy(album = AlbumTiny(null, "First Love"))
        val alternate = song("other", "First Love", "Another Artist", 258)
        assertEquals(top, localized.matchSong(listOf(top)))
        assertEquals(top, localized.matchSong(listOf(live, top)))
        assertNull(localized.matchSong(listOf(top, alternate)))
        assertNull(localized.matchSong(listOf(alternate, top)))
        assertEquals(top, localized.matchSong(listOf(top, top.copy(id = "reissue", duration = 256))))
        assertNull(localized.matchSong(listOf(top, top.copy(id = "explicit", isExplicit = true))))
        assertNull(localized.copy(artist = "Someone Else").matchSong(listOf(song("top", "First Love", "Hikaru Utada", 257))))
        assertNull(remaster.matchSong(listOf(studio.copy(duration = null))))

        val translated = MusicLinkMetadata(MusicLinkType.SONG, "結び", "Ayumu Imazu", durationSeconds = 207)
        val liveTranslated = song("live", "結び - musubi (Live)", "Ayumu Imazu", 207)
        assertEquals("song", translated.matchSong(listOf(liveTranslated, song("song", "結び - musubi", "Ayumu Imazu", 207)))?.id)
        assertNull(translated.matchSong(listOf(liveTranslated)))

        val score =
            MusicLinkMetadata(
                MusicLinkType.SONG,
                "Hurricane (feat. SZA) [From GTAVI: Original Score]",
                "Justice, SZA",
                durationSeconds = 200,
            )
        assertEquals("Hurricane Justice", score.searchQueries.last())
        assertEquals("song", score.matchSong(listOf(song("song", "Hurricane (feat. SZA)", "Justice", 200)))?.id)
        assertNull(score.matchSong(listOf(song("other", "Hurricane (feat. Mira)", "Justice", 200))))
        assertEquals("Iron Man", MusicLinkMetadata(MusicLinkType.SONG, "Iron Man - 2012 - Remaster").searchQuery)
    }

    @Test
    fun linkRetriesKeepGuestsAndConflictingVersionDetails() {
        val score =
            MusicLinkMetadata(
                MusicLinkType.SONG,
                "Hurricane [From GTAVI: Original Score] (feat. SZA)",
                "Justice, SZA",
                durationSeconds = 200,
            )
        val duet = song("duet", "Hurricane (feat. SZA)", "Justice", 200)
        assertEquals(duet, score.matchSong(listOf(duet)))
        assertNull(score.matchSong(listOf(duet.copy(title = "Hurricane (feat. Mira)"))))
        val link = score.copy(title = "Song (2011 Remaster)", artist = "Mira", album = "Album (2011 Remaster)")
        val studio = song("studio", "Song", "Mira", 200)
        assertEquals(studio, link.matchSong(listOf(studio)))
        assertNull(link.matchSong(listOf(studio.copy(title = "Song (2015 Remaster)"))))
        assertNull(link.matchSong(listOf(studio.copy(album = AlbumTiny(null, "Album (2015 Remaster)")))))
        val localized = link.copy(title = "First Love", artist = "宇多田ヒカル", album = "First Love (Live)")
        assertNull(localized.matchSong(listOf(song("other", "First Love", "Hikaru Utada", 200))))
        assertNull(link.copy(durationSeconds = 0).matchSong(listOf(studio.copy(duration = 0))))
    }

    @Test
    fun picksTheLinkedAlbum() {
        val album = MusicLinkMetadata(MusicLinkType.ALBUM, "Blinding Lights - Single", "The Weeknd")
        val other = AlbumItem("other", "Blinding Lights", null, listOf(ArtistTiny(null, "Karaoke Band")))
        val match = AlbumItem("match", "Blinding Lights", null, listOf(ArtistTiny(null, "The Weeknd")))
        assertEquals("match", album.matchAlbum(listOf(other, match))?.id)
        assertNull(album.matchAlbum(listOf(other)))
    }

    private fun song(
        id: String,
        title: String,
        artist: String,
        duration: Long,
    ) = SongItem(id, title, null, listOf(ArtistTiny(null, artist)), null, duration)
}
