package com.metrolist.shared.playlistimport

import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.MUSIC_VIDEO_TYPE_LIVE
import com.metrolist.shared.model.MUSIC_VIDEO_TYPE_OMV
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.settings.Settings
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class UniversalPlaylistParserTest {
    @Test
    fun additionalQueriesPreserveVersionAndDoNotOverrideAmbiguityOrDirectIds() =
        runTest {
            val source = CsvTrack("Signal (feat. Rio)", "Mira, Rio", null, album = "Collection")
            val exact = song("studio", "Signal (feat. Rio)")
            val remix = song("remix", "Signal (Remix)")
            val live = song("live", "Signal (Live)")
            val first = "Signal (feat. Rio) Mira, Rio Collection"
            val second = "Signal (feat. Rio) Mira, Rio"
            val third = "Signal Mira"
            val results = mapOf(first to listOf(remix), second to listOf(remix, live), third to listOf(exact))
            val resolved = reviewTrack(source, null, { null }) { results.getValue(it) }
            assertEquals("studio", resolved.match?.id)
            assertEquals(setOf("studio", "remix", "live"), resolved.candidates.map { it.id }.toSet())
            assertEquals(3, resolved.candidates.size)

            val firstOnly = reviewTrack(source, null, { null }) { mapOf(first to listOf(exact)).getValue(it) }
            assertEquals("studio", firstOnly.match?.id)
            val variants = reviewTrack(source, null, { null }) { listOf(live, remix) }
            assertNull(variants.match)
            assertEquals(MatchReason.VERSION, variants.reason)
            val tie = reviewTrack(source, exact.copy(id = "cached"), { null }) { listOf(exact) }
            assertNull(tie.match)
            assertEquals(MatchReason.AMBIGUOUS, tie.reason)

            val direct = source.copy(videoId = "studio", customTitle = "Local name")
            val found = reviewTrack(direct, null, { exact }) { emptyList() }
            assertEquals("studio", found.match?.id)
            assertEquals("Local name", found.source.customTitle)
            val missing = reviewTrack(direct, null, { null }) { listOf(exact.copy(id = "different")) }
            assertEquals(MatchReason.MISSING, missing.reason)
            val outage = reviewTrack(direct, null, { throw ImportException(ImportErrorKey.ResolutionFailed) }) { emptyList() }
            assertEquals(MatchReason.FAILED, outage.reason)
            assertNull(missing.match)
            assertEquals("different", missing.candidates.single().id)
            val noResults = reviewTrack(source, null, { null }) { emptyList() }
            assertEquals(MatchReason.MISSING, noResults.reason)

            val failed = reviewTrack(source, null, { null }) { error("Offline") }
            assertNull(failed.match)
            assertEquals(MatchReason.FAILED, failed.reason)
            val offline = reviewTrack(source, exact, { null }) { error("offline") }
            assertNull(offline.match)
            assertEquals(listOf(exact), offline.candidates)
            val cancelled = runCatching { reviewTrack(source, null, { null }) { throw CancellationException() } }
            assertTrue(cancelled.exceptionOrNull() is CancellationException)

            val liveAlbum = exact.copy(album = AlbumTiny(null, "Live at the Garden"))
            val concert = reviewTrack(source, null, { null }) { listOf(liveAlbum) }
            assertEquals(MatchReason.VERSION, concert.reason)
            assertNull(concert.match)
        }

    private suspend fun match(
        source: CsvTrack,
        results: List<SongItem>,
        cached: SongItem? = null,
    ) = matchPlaylistTrack(source, cached, { null }) { results }

    @Test
    fun importsOnlyTheRequestedRecordingAndCredits() =
        runTest {
            val source = CsvTrack("Signal", "Mira", null)
            val studio = song("studio")
            val guest = song("guest", "Signal (feat. Rio)")
            val duet = source.copy(artist = "Mira, Rio")
            val other = song("other", artist = "Other").copy(artists = listOf(ArtistTiny(null, "Other"), ArtistTiny(null, "Rio")))
            assertEquals(guest, match(duet, listOf(other, studio, guest)))
            assertNull(match(duet, listOf(other, studio, song("wrong", "Signal (feat. Tom)"))))
            val collaboration = studio.copy(artists = listOf(ArtistTiny(null, "Mira"), ArtistTiny(null, "Rio")))
            val reversed = collaboration.copy(artists = collaboration.artists.reversed())
            assertEquals(reversed, match(duet, listOf(reversed)))
            assertNull(match(source.copy(artist = "Mira feat. Rio"), listOf(reversed)))
            assertNull(match(source.copy(title = "Signal (feat. Rio)"), listOf(reversed)))
            for (title in listOf("Don't Stop", "Don’t Stop")) {
                val track = studio.copy(title = title)
                assertEquals(track, match(source.copy(title = "Dont Stop"), listOf(track)))
                assertNull(match(source.copy(title = "Don T Stop"), listOf(track)))
            }
            for (artists in listOf("Mira / Rio", "Mira+Rio", "Mira and Rio", "Mira&Rio", "Mira & Rio")) {
                assertEquals(collaboration, match(source.copy(artist = artists), listOf(studio, other, collaboration)))
            }
            assertNull(match(source, listOf(studio.copy(isUnavailable = true))))
            assertNull(match(source, listOf(studio.copy(album = AlbumTiny(null, "Live at the Garden")))))
            val live = song("live", "Signal (Live)")
            assertEquals(live, match(source.copy(title = "Signal - Live"), listOf(studio, live)))
            assertEquals(studio, match(source.copy(title = "Signal!"), listOf(studio, studio)))
            assertNull(match(source.copy(title = "Café"), listOf(song("other", "Cafe"))))
            val cafe = song("cafe", "Cafe\u0301")
            assertEquals(cafe, match(source.copy(title = "Café"), listOf(cafe)))
            val day = song("day", "दिन")
            assertEquals(day, match(source.copy(title = "दिन"), listOf(song("night", "दीन"), day)))
        }

    @Test
    fun guestCreditCanMoveBetweenTitleAndArtistListOnDuplicateReleases() =
        runTest {
            val source = CsvTrack("Signal", "Mira, Rio", null)
            val titleOnly = song("a", "Signal (feat. Rio)").copy(album = AlbumTiny(null, "Collection"), duration = 180)
            val both = titleOnly.copy(id = "b", artists = titleOnly.artists + ArtistTiny("rio", "Rio"))
            val artistsOnly = both.copy(id = "c", title = source.title)
            val releases = listOf(titleOnly, both, artistsOnly)
            for (results in listOf(releases, releases.reversed())) {
                assertEquals(titleOnly, match(source, results))
            }
            val edit = artistsOnly.copy(title = "Signal (Radio Edit)")
            val withSuffix = source.copy(title = "Signal feat. Rio - Radio Edit", artist = "Mira")
            assertEquals(edit, match(withSuffix, listOf(artistsOnly, edit)))
            val differentGuest = artistsOnly.copy(artists = titleOnly.artists + ArtistTiny("other", "Rio"))
            assertNull(match(source, listOf(titleOnly, both, differentGuest)))
        }

    @Test
    fun tiedBandAndDuetCreditsAreDifferentRecordings() =
        runTest {
            val source = CsvTrack("Signal", "Mira&Rio", null, album = "Signal", durationSeconds = 180)
            val band =
                song("band").copy(
                    artists = listOf(ArtistTiny("band-id", "Mira&Rio")),
                    album = AlbumTiny(null, source.album),
                    duration = 180,
                )
            val duet = band.copy(id = "duet", artists = listOf(ArtistTiny("mira", "Mira"), ArtistTiny("rio", "Rio")))
            assertEquals(duet, match(source, listOf(duet)))
            assertEquals(band, match(source, listOf(band, band.copy(id = "reissue"))))
            assertNull(match(source, listOf(band, duet)))
            assertNull(match(source, listOf(duet, band)))
            val unlinked = duet.copy(artists = listOf(ArtistTiny(null, "Mira"), ArtistTiny(null, "Rio")))
            assertNull(match(source, listOf(unlinked, band)))
        }

    @Test
    fun titleOnlyFilesRequireOneDistinctExactRecording() =
        runTest {
            val inputs =
                listOf(
                    PlaylistImportManager.parseCsv("Title\nSignal").single(),
                    UniversalPlaylistParser.parse("""[{"title":"Signal"}]""").single(),
                    UniversalPlaylistParser.parse("Signal").single(),
                )
            val exact = song("studio").copy(album = AlbumTiny(null, "Collection"), duration = 180)
            val otherArtist = exact.copy(id = "other", artists = listOf(ArtistTiny(null, "Other")))
            val duet = exact.copy(id = "duet", artists = listOf(ArtistTiny(null, "Other"), ArtistTiny(null, "Rio")))
            val remix = song("remix", "Signal (Remix)")
            for (track in inputs) {
                assertEquals(exact, match(track, listOf(remix, exact, exact)))
                assertEquals(duet, match(track, listOf(duet)))
                assertNull(match(track, listOf(duet, exact)))
                assertNull(match(track, listOf(remix)))
                assertNull(match(track, listOf(exact, otherArtist)))
                assertNull(match(track, emptyList(), cached = exact))
            }
            val withGuest = inputs.first().copy(title = "Signal (feat. Rio)")
            assertEquals(duet, match(withGuest, listOf(exact, duet)))
            assertNull(match(withGuest, listOf(exact)))
            assertNull(match(withGuest.copy(title = "Signal (feat. Tom)"), listOf(duet)))
            val withAlbum = inputs.first().copy(album = "Collection")
            val ambiguous =
                matchPlaylistTrack(withAlbum, null, { null }) { query ->
                    if ("Collection" in query) listOf(exact) else listOf(otherArtist)
                }
            assertNull(ambiguous)
            val inferred = UniversalPlaylistParser.parse("https://example.invalid/Signal.mp3").single()
            assertNull(match(inferred, listOf(exact)))

            val supplied = UniversalPlaylistParser.parse("#EXTM3U\n#EXTINF:180,Mira - Signal\nhttps://example.invalid/file").single()
            assertEquals(exact, match(supplied, listOf(exact)))
            assertNull(match(supplied, listOf(exact.copy(duration = 200))))
            val blocked = UniversalPlaylistParser.parse("""[{"title":"Signal","artist":"Mira","search_allowed":false}]""").single()
            val invalid = UniversalPlaylistParser.parse("""[{"title":"Signal","artist":"Mira","video_id":"invalid"}]""").single()
            val filename = UniversalPlaylistParser.parse("Signal.mp3").single()
            for (track in listOf(blocked, invalid, inferred, filename, supplied.copy(title = "https://example.invalid/file"))) {
                assertNull(matchPlaylistTrack(track, null, { error("No ID") }) { error("No search metadata") })
            }
        }

    @Test
    fun albumOnlyEditsAndMixesCannotReplaceTheOriginal() =
        runTest {
            val source = CsvTrack("Signal", "Mira", null)
            val original = song("original").copy(album = AlbumTiny(null, "Collection"))
            for (version in listOf("Radio Edit", "Extended Version", "Mono Mix")) {
                val album = "Signal ($version)"
                val edited = song("edit").copy(album = AlbumTiny(null, album))
                val request = source.copy(album = album)
                assertNull(match(request, listOf(original)))
                assertNull(match(source, listOf(edited)))
                assertEquals(edited, match(request, listOf(original, edited)))
            }
            val stereo = original.copy(album = AlbumTiny(null, "Signal (Stereo Mix)"), duration = 181)
            assertNull(match(source.copy(album = "Signal (Mono Mix)", durationSeconds = 180), listOf(stereo)))
            val concert = source.copy(album = "Signal (Live)", durationSeconds = 180)
            val studio = original.copy(duration = 180)
            val live = song("live").copy(album = AlbumTiny(null, concert.album), duration = 181)
            assertNull(match(concert, listOf(studio)))
            assertNull(match(source, listOf(live)))
            assertEquals(live, match(concert, listOf(studio, live)))
            val longLive = studio.copy(album = AlbumTiny(null, "Long Live"))
            assertEquals(longLive, match(source, listOf(longLive)))
            assertEquals(studio, match(source.copy(album = "Long Live"), listOf(studio)))
            val compilation = studio.copy(id = "reissue", album = AlbumTiny(null, "Anthology"))
            assertNotNull(match(source.copy(durationSeconds = 180), listOf(compilation, longLive)))
            for (album in listOf("Live", "Live!", "Signal (Live!)", "Signal [Live]", "Signal - LIVE", "Live at the Garden")) {
                val recording = studio.copy(album = AlbumTiny(null, album))
                assertNull(match(source, listOf(recording)))
                assertNull(match(source.copy(album = album), listOf(studio)))
            }
            val video = CsvTrack("Video", "India.Arie", null)
            val acousticSoul = song("video", video.title, video.artist).copy(album = AlbumTiny(null, "Acoustic Soul"))
            assertEquals(acousticSoul, match(video, listOf(acousticSoul)))
            for (album in listOf("MTV Unplugged", "Acoustic Sessions, Vol. 1", "Unplugged (Deluxe Edition)")) {
                val alternate = studio.copy(album = AlbumTiny(null, album))
                assertNull(match(source, listOf(alternate)))
                assertNull(match(source.copy(album = album), listOf(studio)))
                assertEquals(alternate, match(source.copy(album = album), listOf(alternate)))
            }
        }

    @Test
    fun versionsCanMoveBetweenTitleAndAlbumWithoutLosingRecordingDetails() =
        runTest {
            val source = CsvTrack("Signal", "Mira", null, album = "Collection (2011 Remastered)", durationSeconds = 180)
            val remaster = song("a").copy(album = AlbumTiny(null, "Collection (2011 Remaster)"), duration = 181)
            val onTitle = song("b", "Signal - Remastered 2011").copy(album = AlbumTiny(null, "Collection"), duration = 181)
            val wrongYear = song("c").copy(album = AlbumTiny(null, "Collection (2015 Remaster)"), duration = 180)
            val missingYear = song("d").copy(album = AlbumTiny(null, "Collection (Remaster)"), duration = 180)
            val results = listOf(remaster, onTitle, wrongYear, missingYear)
            val sameYear = onTitle.copy(title = "Signal - Remastered in 2011")
            assertEquals(sameYear, match(source, listOf(sameYear, wrongYear, missingYear)))
            assertNull(match(source, listOf(wrongYear, missingYear)))
            assertEquals(remaster, match(source, results))
            assertEquals(remaster, match(source, results.reversed()))
            for (edition in listOf("Digital Remaster", "Digitally Remastered", "Remastered Edition")) {
                val request = source.copy(album = "Collection 2011 $edition")
                assertEquals(remaster, match(request, listOf(remaster)))
                assertEquals(remaster, match(source.copy(album = "Collection (2011 $edition)"), listOf(remaster)))
                assertNull(match(request, listOf(missingYear, wrongYear)))
                val wrong = remaster.copy(album = AlbumTiny(null, "Collection 2015 $edition"))
                assertNull(match(request, listOf(wrong)))
            }

            val remix = source.copy(title = "Signal (Rio Remix)", album = "Signal (Remixes)")
            val named = song("named", remix.title).copy(duration = 180)
            assertEquals(named, match(remix, listOf(named)))
            assertNull(match(remix, listOf(song("anonymous", "Signal (Remix)"), song("other", "Signal (Tom Remix)"))))
            val live = source.copy(title = "Signal (Live)", album = "Live at the Garden")
            val concert = song("live", "Signal - Live at the Garden").copy(duration = 180)
            assertEquals(concert, match(live, listOf(concert)))
            assertNull(match(live, listOf(song("live", "Signal (Live)"), song("other", "Signal (Live at Wembley)"))))
        }

    @Test
    fun combinedLabelsPreserveYearsVenuesAndFeaturedArtists() =
        runTest {
            val source = CsvTrack("Signal (Live) (2011 Remaster)", "Mira", null)
            val combined = song("live", "Signal (Live, 2011 Remaster)")
            assertEquals(combined, match(source, listOf(combined)))
            assertNull(match(source, listOf(song("wrong", "Signal (Live, 2015 Remaster)"), song("missing", "Signal (Live)"))))
            val concert = source.copy(title = "Signal (Live in Austin, TX) (2011 Remaster)")
            val venue = song("concert", "Signal (Live in Austin, TX, 2011 Remaster)")
            assertEquals(venue, match(concert, listOf(venue)))
            assertNull(match(concert, listOf(combined, song("other", "Signal (Live in Austin, MN, 2011 Remaster)"))))

            val duet = source.copy(title = "Signal (Live) (feat. Rio)")
            val guest = song("duet", "Signal (Live, feat. Rio)")
            assertEquals(guest, match(duet, listOf(guest)))
            val creditFirst = song("first", "Signal (feat. Rio, Live)")
            assertEquals(creditFirst, match(duet, listOf(creditFirst)))
            for (delimiter in listOf(" - ", " – ", " — ", " / ")) {
                val remaster = source.copy(title = "Signal (feat. Rio${delimiter}2011 Remaster)")
                val exact = song("exact", "Signal (feat. Rio) (2011 Remaster)")
                assertEquals(exact, match(remaster, listOf(exact)))
                assertNull(
                    match(remaster, listOf(song("wrong", "Signal (feat. Rio) (2015 Remaster)"), song("plain", "Signal (feat. Rio)"))),
                )
            }
            val creditBetween = song("between", "Signal (Live, feat. Rio, 2011 Remaster)")
            assertEquals(creditBetween, match(source.copy(artist = "Mira, Rio"), listOf(creditBetween)))
            assertNull(match(duet, listOf(song("solo", "Signal (Live)"), song("other", "Signal (Live, feat. Tom)"))))
        }

    @Test
    fun bareLabelsNeedExplicitEvidenceAndLiveVideosNeedMatchingVersions() =
        runTest {
            val source = CsvTrack("Signal", "Mira", null)
            for (label in listOf("Remix", "Live", "Acoustic")) {
                val marked = song("a", "Signal ($label)").copy(album = AlbumTiny(null, "Collection"), duration = 180)
                val bare = marked.copy(id = "b", title = "Signal $label")
                assertEquals(bare, match(source.copy(title = marked.title), listOf(bare)))
                assertEquals(marked, match(source.copy(title = bare.title), listOf(marked)))
                assertEquals(marked, match(source.copy(title = marked.title), listOf(bare, marked)))
                assertNull(match(source, listOf(bare)))
            }
            assertNull(match(source.copy(title = "Signal (Rio Remix)"), listOf(song("generic", "Signal Remix"))))
            val ordinary = song("studio", "Long Live")
            val liveVideo = song("live", "Signal Live").copy(musicVideoType = MUSIC_VIDEO_TYPE_LIVE)
            assertEquals(liveVideo, match(source.copy(title = "Signal (Live)"), listOf(liveVideo)))
            assertEquals(ordinary, match(source.copy(title = ordinary.title), listOf(ordinary)))
            assertNull(match(source.copy(title = ordinary.title), listOf(ordinary.copy(musicVideoType = MUSIC_VIDEO_TYPE_LIVE))))
            val performance = ordinary.copy(title = "Long (Live)", musicVideoType = MUSIC_VIDEO_TYPE_LIVE)
            assertNull(match(source.copy(title = ordinary.title), listOf(performance)))

            val live = source.copy(title = "Signal (Live at Wembley)")
            val concert = song("concert", live.title).copy(musicVideoType = MUSIC_VIDEO_TYPE_LIVE)
            assertEquals(concert, match(live, listOf(concert)))
            assertNull(match(source, listOf(concert)))
            assertNull(match(live, listOf(concert.copy(title = "Signal (Live)"))))
            assertNull(match(live, listOf(concert.copy(musicVideoType = MUSIC_VIDEO_TYPE_OMV))))
        }

    @Test
    fun broaderSearchPreservesCreditsAndEarlierAmbiguities() =
        runTest {
            val track = CsvTrack("Signal (feat. Rio)", "Mira, Rio", null, album = "Collection")
            val exact = song("track", "Signal (feat. Rio)")
            val remix = song("remix", "Signal (Remix)")
            val live = song("live", "Signal (Live)")
            val results =
                mapOf(
                    "Signal (feat. Rio) Mira, Rio Collection" to listOf(remix),
                    "Signal (feat. Rio) Mira, Rio" to listOf(live),
                    "Signal Mira" to listOf(exact),
                )
            assertEquals(exact, matchPlaylistTrack(track, null, { null }) { results[it].orEmpty() })
            val ambiguous =
                matchPlaylistTrack(track, null, { null }) { query ->
                    if (query.endsWith("Collection")) listOf(exact, exact.copy(id = "other")) else listOf(exact)
                }
            assertNull(ambiguous)
            val cancelled = runCatching { matchPlaylistTrack(track, null, { null }) { throw CancellationException() } }
            assertTrue(cancelled.exceptionOrNull() is CancellationException)
        }

    @Test
    fun equivalentAlbumReleasesAgreeButCompetingVersionsStayUnmatched() =
        runTest {
            val source = CsvTrack("Blackest Eyes", "Porcupine Tree", null)
            val original =
                song("album-a", source.title, source.artist).copy(
                    artists = listOf(ArtistTiny("porcupine-tree", source.artist)),
                    album = AlbumTiny("release-a", "In Absentia"),
                    duration = 265,
                )
            val reissue = original.copy(id = "album-b", album = AlbumTiny("release-b", "In Absentia"), duration = 264)
            val otherArtist = song("other", source.title, "Apache").copy(duration = 263)
            val acoustic = song("acoustic", "Blackest Eyes (acoustic fragmented version)", "Laura Rue")
            val results = listOf(original, reissue, otherArtist, acoustic)

            val selected = match(source, results)
            assertEquals(original, selected)
            assertEquals(selected, match(source, results.reversed()))
            assertEquals(reissue, match(source.copy(durationSeconds = 264), results))
            assertEquals(reissue, match(source, listOf(reissue), cached = original))
            assertEquals(reissue, match(source, results, cached = reissue))
            assertEquals(original, match(source.copy(durationSeconds = 265), results, cached = reissue))
            assertNull(match(source, listOf(original, reissue.copy(duration = 280)), cached = reissue))
            assertNull(match(source, emptyList(), cached = original))

            val copies = List(5) { original.copy(id = "copy-$it") }
            val conflicts =
                listOf(
                    reissue.copy(album = AlbumTiny(null, "In Absentia (Remastered)")),
                    reissue.copy(album = null),
                    reissue.copy(duration = null),
                    reissue.copy(duration = 270),
                    reissue.copy(isExplicit = true),
                    reissue.copy(artists = listOf(ArtistTiny("different-artist", source.artist))),
                    reissue.copy(isUploaded = true),
                )
            for (conflict in conflicts) {
                assertNull(match(source, copies + conflict.copy(id = "last")))
            }
            val differentTracks = listOf(original.copy(trackNumber = 1), reissue.copy(trackNumber = 2))
            assertNull(match(source, differentTracks))
            val spread = listOf(original, reissue.copy(duration = 263), reissue.copy(id = "album-c", duration = 266))
            assertNull(match(source, spread))
        }

    @Test
    fun distinguishesRecordingsBySourceLengthAndRecognizesCopiesAcrossAlbums() =
        runTest {
            val friday = CsvTrack("Friday", "Goldspot", null)
            val original =
                song("original", friday.title, friday.artist).copy(
                    album = AlbumTiny(null, "Tally Of The Yes Men"),
                    duration = 288,
                    trackNumber = 3,
                )
            val duplicate = original.copy(id = "reissue", album = AlbumTiny(null, "Tally of the Yes Men"))
            val collection = original.copy(id = "compilation", album = AlbumTiny(null, "Act to Change"), duration = 289, trackNumber = 7)
            val releases = listOf(collection, original, duplicate, song("unrelated", "Friday", "Outtake of Evil"))
            for (results in listOf(releases, releases.reversed())) {
                val selected = match(friday, results)
                assertEquals(original.id, selected?.id)
                assertEquals(collection.id, match(friday.copy(album = "Act to Change"), results)?.id)
            }
            assertNull(match(friday, listOf(collection, original), cached = duplicate))
            assertNull(match(friday, releases + collection.copy(id = "longer", duration = 320)))

            val juliet = CsvTrack("Check Yes Juliet", "We The Kings", null)
            val full = song("full", "Check Yes, Juliet", juliet.artist).copy(album = AlbumTiny(null, "We The Kings"), duration = 221)
            val short = song("short", juliet.title, juliet.artist).copy(album = AlbumTiny(null, "Check Yes Juliet"), duration = 193)
            val versions = listOf(short, full)
            assertEquals(full, match(juliet.copy(durationSeconds = 220), versions))
            assertEquals(short, match(juliet.copy(durationSeconds = 193), versions.reversed()))
            assertEquals(full, match(juliet.copy(album = "We The Kings"), versions))
            assertNull(match(juliet, versions))

            val land = CsvTrack("This Land Is Your Land", "Woody Guthrie", null, durationSeconds = 139)
            val first = song("first", land.title, land.artist).copy(album = AlbumTiny(null, "American Country Celebration"), duration = 139)
            val second = first.copy(id = "second", album = AlbumTiny(null, "Hard Travelin'"))
            val longer = first.copy(id = "long", album = AlbumTiny(null, "The Asch Recordings"), duration = 166)
            val other = first.copy(id = "other", album = AlbumTiny(null, "Anthology"), duration = 168)
            val songs = listOf(other, second, longer, first)
            assertEquals(first, match(land, songs))
            assertEquals(first, match(land, songs.reversed()))
            val differentAlbum = land.copy(album = "Missing collection")
            val tied = listOf(first.copy(duration = 138), second.copy(duration = 140))
            assertNull(match(differentAlbum, tied))
            assertNull(match(differentAlbum, tied.reversed()))
            assertEquals(second, match(land.copy(album = "Hard Travelin'"), songs))
            assertEquals(longer, match(land.copy(durationSeconds = 166), songs))
            assertNull(match(land.copy(durationSeconds = null), songs))
            val acoustic = second.copy(album = AlbumTiny(null, "Acoustic Sessions"))
            assertNull(match(land, listOf(first, acoustic)))
            val closeVersions = listOf(first.copy(duration = 140), acoustic)
            assertNull(match(land, closeVersions))
            assertEquals(acoustic, match(land.copy(album = "Acoustic Sessions"), closeVersions))
            assertNull(match(land.copy(album = "Acoustic Sessions"), listOf(first)))
            val remaster = land.copy(title = "This Land Is Your Land - Remastered 2011", artist = "The Woody Guthrie")
            assertEquals(first, match(remaster, listOf(longer, first)))
            assertNull(match(remaster, listOf(first.copy(duration = 143))))
            assertNull(match(remaster, listOf(first.copy(title = "This Land Is Your Land (Remastered 1999)"))))
            val explicit = second.copy(isExplicit = true)
            assertNull(match(land, listOf(first, explicit)))
            assertEquals(explicit, match(land.copy(isExplicit = true), listOf(first, explicit)))
            assertEquals(first, match(land.copy(isExplicit = false), listOf(explicit, first)))
        }

    private fun song(
        id: String,
        title: String = "Signal",
        artist: String = "Mira",
    ) = SongItem(id, title, null, listOf(ArtistTiny(null, artist)), null)

    @Test
    fun fileImportsKeepDurationUnitsForMatching() {
        val csv =
            PlaylistImportManager.parseCsv(
                "Track Name,Artist,Duration (ms)\nCheck Yes Juliet,We The Kings,221700\nFriday,Goldspot,-1",
            )
        assertEquals(listOf(221L, null), csv.map { it.durationSeconds })
        val clocks =
            PlaylistImportManager.parseCsv(
                "Title,Artist,Duration\nFriday,Goldspot,4:48\nOther,Goldspot,3:67\nMore,Goldspot,288000",
            )
        assertEquals(listOf(288L, null, null), clocks.map { it.durationSeconds })
        val uneven =
            PlaylistImportManager.parseCsv(
                "Title,Artist,Duration,Duration (ms)\nShort,Mira\nTwo,Mira,2:30,165000\nFallback,Mira,,91000",
            )
        assertEquals(listOf(null, 150L, 91L), uneven.map { it.durationSeconds })
        val tracks =
            UniversalPlaylistParser.parse(
                """[{"title":"Friday","album":{"name":"Tally Of The Yes Men"},"duration_ms":288500},
                   {"title":"This Land Is Your Land","album":"Hard Travelin'","durationSeconds":139},
                   {"title":"Other","album":null,"durationMs":{}}]""",
            )
        assertEquals(listOf("Tally Of The Yes Men", "Hard Travelin'", ""), tracks.map { it.album })
        assertEquals(listOf(288L, 139L, null), tracks.map { it.durationSeconds })
    }

    @Test
    fun onlyExplicitFileTitlesBecomeCustomMetadata() {
        val inputs =
            listOf(
                """[{"title":"Renamed song","videoId":"abcdefghijk"},{"videoId":"bcdefghijkl"}]""",
                "title,url\nRenamed song,abcdefghijk\n,bcdefghijkl",
                "#EXTM3U\n#EXTINF:-1,Artist - Renamed song\nhttps://youtu.be/abcdefghijk\nhttps://youtu.be/bcdefghijkl",
            )
        for (input in inputs) {
            val tracks = UniversalPlaylistParser.parse(input)
            assertEquals(listOf("Renamed song", null), tracks.map { it.customTitle })
        }
        val text = UniversalPlaylistParser.parse("Artist - Renamed song\nhttps://youtu.be/abcdefghijk\nbcdefghijkl")
        assertEquals(listOf("Renamed song", null, null), text.map { it.customTitle })
        val local = UniversalPlaylistParser.parse("#EXTM3U\nfile:///music/filename.mp3")
        assertNull(local.single().customTitle)
    }

    @Test
    fun parsesJsonTrackList() {
        val jsonInput =
            """
            [
                {"title": "Bohemian Rhapsody", "artist": "Queen"},
                {"name": "Hotel California", "artist": "Eagles", "videoId": "abcdefghijk"},
                {"trackName": "Stairway to Heaven", "artists": [{"name": "Led Zeppelin"}]}
            ]
            """.trimIndent()

        val tracks = UniversalPlaylistParser.parse(jsonInput)
        assertEquals(3, tracks.size)
        assertEquals("Bohemian Rhapsody", tracks[0].title)
        assertEquals("Queen", tracks[0].artist)
        assertEquals("Hotel California", tracks[1].title)
        assertEquals("abcdefghijk", tracks[1].videoId)
        assertEquals("Stairway to Heaven", tracks[2].title)
        assertEquals("Led Zeppelin", tracks[2].artist)
    }

    @Test
    fun parsesM3uFileWithExtInf() {
        val m3uInput =
            """
            #EXTM3U
            #EXTINF:354,Queen - Bohemian Rhapsody
            https://music.youtube.com/watch?v=fJ9rUzIMcZQ
            #EXTINF:390,Eagles - Hotel California
            /storage/emulated/0/Music/hotel_california.mp3
            """.trimIndent()

        val tracks = UniversalPlaylistParser.parse(m3uInput)
        assertEquals(2, tracks.size)
        assertEquals(listOf(354L, 390L), tracks.map { it.durationSeconds })
        assertEquals("Bohemian Rhapsody", tracks[0].title)
        assertEquals("Queen", tracks[0].artist)
        assertEquals("fJ9rUzIMcZQ", tracks[0].videoId)
        assertEquals("Hotel California", tracks[1].title)
        assertEquals("Eagles", tracks[1].artist)
    }

    @Test
    fun parsesM3uBomUtf16AndDoesNotTreatLocalNamesAsVideoIds() {
        val input =
            "#EXTM3U\r\n#EXT-X-VERSION:3\r\n#EXTINF:-1,Custom title\r\n" +
                "../Music/abcdefghijk.mp3\r\n#EXTINF:-1,Artist - YouTube song\r\n" +
                "https://www.youtube.com/watch?list=PL1234567890&v=dQw4w9WgXcQ\r\n"
        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + input.toByteArray(Charsets.UTF_16LE)

        val tracks = UniversalPlaylistParser.parse(readPlaylistText(ByteArrayInputStream(utf16)))

        assertEquals(2, tracks.size)
        assertEquals("Custom title", tracks[0].title)
        assertNull(tracks[0].videoId)
        assertEquals("YouTube song", tracks[1].title)
        assertEquals("Artist", tracks[1].artist)
        assertEquals("dQw4w9WgXcQ", tracks[1].videoId)
        assertNull(UniversalPlaylistParser.extractVideoId("https://example.invalid/watch?v=dQw4w9WgXcQ"))
        assertNull(UniversalPlaylistParser.extractVideoId("file://youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(UniversalPlaylistParser.extractVideoId("http:/watch?v=dQw4w9WgXcQ"))

        val csv = UniversalPlaylistParser.parse("title,artist,url\nLocal song,Local artist,file:///music/song.mp3?v=dQw4w9WgXcQ")
        assertEquals(1, csv.size)
        assertNull(csv.single().videoId)

        val relative = UniversalPlaylistParser.parse("#EXTM3U\nrelative/my+song.mp3")
        assertEquals("my+song", relative.single().title)
    }

    @Test
    fun resolvesM3uFilesWithoutSearchingForLookalikeYouTubeIds() {
        val tracks =
            UniversalPlaylistParser.parse(
                "#EXTM3U\n#EXTINF:-1,Local song\n../music/abcdefghijk.mp3\nfile:///music/dQw4w9WgXcQ.flac",
            ) { reference ->
                "file:///resolved/${reference.substringAfterLast('/')}"
            }

        assertEquals(2, tracks.size)
        assertNull(tracks[0].videoId)
        assertEquals("file:///resolved/abcdefghijk.mp3", tracks[0].directReference)
        assertTrue(tracks[0].isResolvedLocalReference)
        assertNull(tracks[1].videoId)
        assertTrue(tracks[1].isResolvedLocalReference)
    }

    @Test
    fun boundedReaderHandlesUtf16WithoutBomAndRejectsMalformedOrOversizedInput() {
        val utf16 = "#EXTM3U\nArtist - Song".toByteArray(Charsets.UTF_16LE)
        assertEquals("#EXTM3U\nArtist - Song", readPlaylistText(ByteArrayInputStream(utf16)))

        org.junit.Assert.assertThrows(Exception::class.java) {
            readPlaylistText(ByteArrayInputStream(byteArrayOf(0xC3.toByte(), 0x28)))
        }
        org.junit.Assert.assertThrows(Exception::class.java) {
            readPlaylistText(ByteArrayInputStream("too long".toByteArray()), maxCharacters = 3)
        }
    }

    @Test
    fun parsesPlainTextTracklist() {
        val textInput =
            """
            1. Queen - Bohemian Rhapsody
            2. "Hotel California" by Eagles
            3. Pink Floyd - Comfortably Numb
            4. https://music.youtube.com/watch?v=dQw4w9WgXcQ
            5. AC/DC - Thunderstruck
            6. Performer - Love/Hate
            """.trimIndent()

        val tracks = UniversalPlaylistParser.parseImportable(textInput)
        assertEquals(6, tracks.size)
        assertEquals("Bohemian Rhapsody", tracks[0].title)
        assertEquals("Queen", tracks[0].artist)
        assertEquals("Hotel California", tracks[1].title)
        assertEquals("Eagles", tracks[1].artist)
        assertEquals("Comfortably Numb", tracks[2].title)
        assertEquals("Pink Floyd", tracks[2].artist)
        assertEquals("dQw4w9WgXcQ", tracks[3].videoId)
        assertEquals("AC/DC", tracks[4].artist)
        assertEquals("Thunderstruck", tracks[4].title)
        assertEquals("Performer", tracks[5].artist)
        assertEquals("Love/Hate", tracks[5].title)
    }

    @Test
    fun retainsProviderReferencesAndTheirSearchMetadata() {
        val tracks =
            UniversalPlaylistParser.parse(
                "title,artist,uri\n" +
                    "Spotify song,Spotify artist,spotify:track:abc123\n" +
                    "Apple song,Apple artist,https://music.apple.com/us/song/example/123\n" +
                    "Deezer song,Deezer artist,https://www.deezer.com/track/456",
            )

        assertEquals(listOf("Spotify song", "Apple song", "Deezer song"), tracks.map { it.title })
        assertEquals(listOf("Spotify artist", "Apple artist", "Deezer artist"), tracks.map { it.artist })
        assertEquals(
            listOf(
                "spotify:track:abc123",
                "https://music.apple.com/us/song/example/123",
                "https://www.deezer.com/track/456",
            ),
            tracks.map { it.directReference },
        )
        assertTrue(tracks.none { it.isResolvedLocalReference })
    }

    @Test
    fun parsesTabAndSemicolonDelimitedLists() {
        val tsvInput =
            """
            Track	Artist
            Song A	Artist A
            Song B	Artist B
            """.trimIndent()

        val tsvTracks = UniversalPlaylistParser.parse(tsvInput)
        assertEquals(2, tsvTracks.size)
        assertEquals("Song A", tsvTracks[0].title)
        assertEquals("Artist A", tsvTracks[0].artist)

        val csvSemicolon =
            """
            Song X;Artist X
            Song Y;Artist Y
            """.trimIndent()

        val semiTracks = UniversalPlaylistParser.parse(csvSemicolon)
        assertEquals(2, semiTracks.size)
        assertEquals("Song X", semiTracks[0].title)
        assertEquals("Artist X", semiTracks[0].artist)
    }

    @Test
    fun detectsProviderUrlsCorrectly() {
        assertEquals(
            ImportSourceType.SPOTIFY,
            UnifiedPlaylistImporter.detectSource("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"),
        )
        assertEquals(
            ImportSourceType.APPLE_MUSIC,
            UnifiedPlaylistImporter.detectSource("https://music.apple.com/us/playlist/todays-hits/pl.f4d106fed2bd41149aaacabb233eb5eb"),
        )
        assertEquals(
            ImportSourceType.DEEZER,
            UnifiedPlaylistImporter.detectSource("https://www.deezer.com/playlist/3155776842"),
        )
        assertEquals(
            ImportSourceType.YOUTUBE,
            UnifiedPlaylistImporter.detectSource("https://music.youtube.com/playlist?list=RDCLAK5uy_kset8DisdE7LSD4TNjEVvrKRTmG7a56sY"),
        )
        assertEquals(
            ImportSourceType.TIDAL,
            UnifiedPlaylistImporter.detectSource("https://tidal.com/browse/playlist/12345"),
        )
        assertEquals(
            ImportSourceType.AMAZON,
            UnifiedPlaylistImporter.detectSource("https://music.amazon.com/playlists/B012345"),
        )
    }

    @Test
    fun extractsAppleMusicUserTokenFromCookieHeader() {
        val cookie1 = "media-user-token=AgAAAA...xyz; other-cookie=123"
        assertEquals("AgAAAA...xyz", AppleMusicPlaylistImporter.extractAppleMusicUserToken(cookie1))

        val cookie2 = "itunes=test; media-user-token=token_abc_123"
        assertEquals("token_abc_123", AppleMusicPlaylistImporter.extractAppleMusicUserToken(cookie2))

        val cookieNone = "session=xyz; token=abc"
        assertEquals(null, AppleMusicPlaylistImporter.extractAppleMusicUserToken(cookieNone))

        assertEquals(null, AppleMusicPlaylistImporter.extractAppleMusicUserToken(null))
        assertEquals(null, AppleMusicPlaylistImporter.extractAppleMusicUserToken(""))
    }

    @Test
    fun handlesLargeTracklistSafely() {
        val largeBuilder = StringBuilder()
        for (i in 1..15_000) {
            largeBuilder.append("Artist $i - Song $i\n")
        }
        val tracks = UniversalPlaylistParser.parse(largeBuilder.toString())
        assertEquals(15_000, tracks.size)
        assertEquals("Song 10000", tracks[9999].title)
        assertEquals("Artist 10000", tracks[9999].artist)
    }

    @Test
    fun amazonEmbedListsEveryTrackOrFails() =
        runTest {
            val requests = mutableListOf<String>()
            var html = AMAZON_EMBED
            val client =
                HttpClient(
                    MockEngine(
                        MockEngineConfig().apply {
                            dispatcher = StandardTestDispatcher(testScheduler)
                            addHandler { request ->
                                requests += request.url.toString()
                                val curated = "B0DH4YKZRJ" in request.url.toString()
                                if (curated && request.url.parameters["musicTerritory"] != "DE") {
                                    respond("", HttpStatusCode.NotFound)
                                } else {
                                    respond(html)
                                }
                            }
                        },
                    ),
                )
            Settings.replaceSharedForTest(Settings(MapSettings()))
            AmazonMusicPlaylistImporter.resetClientForTests(client)
            try {
                val user = "https://music.amazon.com/user-playlists/c7620e5f5d2a45b69af35dff06e3ef4dc2a0"
                val playlist = AmazonMusicPlaylistImporter.loadPlaylist(user).getOrThrow()
                assertEquals("90s HITS | R&B", playlist.title)
                assertEquals("https://m.media-amazon.com/images/I/cover._SY176_.jpg", playlist.coverUrl)
                assertEquals(
                    listOf("No Scrubs" to "TLC", "Don't Let Go (Love)" to "En Vogue & Friends"),
                    playlist.tracks.map { it.title to it.artist },
                )
                assertEquals(listOf(true, null), playlist.tracks.map { it.isExplicit })
                assertEquals("https://music.amazon.com/embed/c7620e5f5d2a45b69af35dff06e3ef4dc2a0", requests.single())

                val curated = "https://music.amazon.de/playlists/B0DH4YKZRJ?musicTerritory=US"
                assertEquals(playlist.tracks, AmazonMusicPlaylistImporter.loadPlaylist(curated).getOrThrow().tracks)

                val album = AmazonMusicPlaylistImporter.loadPlaylist("https://music.amazon.com/albums/B0025ZS3YS").getOrThrow()
                assertEquals(setOf("90s HITS | R&B"), album.tracks.map { it.album }.toSet())

                html = AMAZON_EMBED.replace("aria-setsize=\"2\"", "aria-setsize=\"3\"")
                val incomplete = AmazonMusicPlaylistImporter.loadPlaylist(user).exceptionOrNull()
                assertEquals(ImportErrorKey.IncompleteSource, (incomplete as ImportException).errorKey)
            } finally {
                AmazonMusicPlaylistImporter.resetClientForTests()
                Settings.replaceSharedForTest(null)
                client.close()
            }
        }

    private companion object {
        // Reduced from music.amazon.com/embed, December 2026.
        val AMAZON_EMBED =
            """
            <img id="_tracking_pix" src="https://example.invalid/noImg.png">
            <img src="https://m.media-amazon.com/images/I/cover._SY176_.jpg" class="" alt="Cover Art">
            <a id="contentTitle" href="https://music.amazon.com/x" class="refLink white">90s HITS | R&amp;B</a>
            <ul id="tracksContainer" role="list" aria-label="Songs">
            <li class="trackItem albumTrackItem trackList" data-asin="B0" id="trackId_0" aria-setsize="2">
              <div class="trackContent container truncate">
                <div class="trackListTitle truncate">
                  <a href="https://music.amazon.com/albums/B0?trackAsin&#x3D;B0&amp;ref&#x3D;x" target="_blank" class="refLink white" aria-label="song">
                    No Scrubs [Explicit]
                  </a>
                </div>
                <div class="trackListArtist truncate">
                  <a href="https://music.amazon.com/artists/B1" target="_blank" class="refLink grey" aria-label="artist">
                    TLC
                  </a>
                </div>
              </div>
            </li>
            <li class="trackItem albumTrackItem trackList" data-asin="B1" id="trackId_1" aria-setsize="2">
              <div class="trackContent container truncate">
                <div class="trackListTitle truncate">
                  <a href="https://music.amazon.com/albums/B0?trackAsin&#x3D;B1&amp;ref&#x3D;x" target="_blank" class="refLink white" aria-label="song">
                    Don&#x27;t Let Go (Love)
                  </a>
                </div>
                <div class="trackListArtist truncate">
                  <a href="https://music.amazon.com/artists/B1" target="_blank" class="refLink grey" aria-label="artist">
                    En Vogue &amp; Friends
                  </a>
                </div>
              </div>
            </li>
            </ul>
            """.trimIndent()
    }
}
