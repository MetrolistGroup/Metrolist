package com.metrolist.shared.playlistimport

import androidx.room3.immediateTransaction
import androidx.room3.useWriterConnection
import com.metrolist.shared.api.PlaylistAddHttpException
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.api.YouTubeRepository.PlaybackTrackingSession
import com.metrolist.shared.api.playlistSongOccurrences
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.ArtistEntity
import com.metrolist.shared.db.entities.ImportTrackMatch
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.PlaylistSongMap
import com.metrolist.shared.db.entities.SongArtistMap
import com.metrolist.shared.db.entities.SongEntity
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.favorites
import com.metrolist.shared.generated.resources.import_source_youtube_music
import com.metrolist.shared.generated.resources.imported_playlist
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.artworkExplicitness
import com.metrolist.shared.model.toEntity
import com.metrolist.shared.playlist.PlaylistChanges
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.youtube.playback.RequestRetryAfter
import com.metrolist.shared.youtube.playback.innerTubeFailure
import com.metrolist.shared.youtube.playback.retryAfterDelayMs
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.io.IOException
import org.jetbrains.compose.resources.getString
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class PlaylistImportManager(
    private val database: MusicDatabase,
    private val repository: YouTubeRepository,
) {
    sealed interface TrackResolution {
        val track: CsvTrack

        class Matched(
            override val track: CsvTrack,
            val song: SongItem,
        ) : TrackResolution

        class Unmatched(
            override val track: CsvTrack,
        ) : TrackResolution

        class Failed(
            override val track: CsvTrack,
            val errorKey: ImportErrorKey,
        ) : TrackResolution

        val isSearchLimited: Boolean get() = (this as? Failed)?.errorKey == ImportErrorKey.SearchLimited
    }

    class Resolution internal constructor(
        val outcomes: List<TrackResolution>,
        internal val session: PlaybackTrackingSession,
    ) {
        val matches = outcomes.mapNotNull { if (it is TrackResolution.Matched) it.track to it.song else null }
        val unresolved get() = outcomes.mapNotNull { if (it is TrackResolution.Matched) null else it.track }
        val unmatched get() = outcomes.mapNotNull { (it as? TrackResolution.Unmatched)?.track }
        val failed get() = outcomes.mapNotNull { (it as? TrackResolution.Failed)?.track }
        val hasFailures get() = outcomes.any { it is TrackResolution.Failed }

        /** YouTube refused searches until the pauses ran out, so another import can find more. */
        val searchLimited get() = outcomes.any(TrackResolution::isSearchLimited)

        /** Why nothing could be imported, once [matches] is empty. */
        val errorKey: ImportErrorKey
            get() =
                when {
                    searchLimited -> ImportErrorKey.SearchLimited
                    hasFailures -> ImportErrorKey.ResolutionFailed
                    else -> ImportErrorKey.NoLibraryMatches
                }
    }

    private class Limiters(
        onPaused: (Boolean) -> Unit,
        paced: Boolean = false,
    ) {
        // One of them can still be waiting when the other one continues.
        val search: SearchLimiter = searchLimits.forImport(paced) { onPaused(paused) }
        val lookup: SearchLimiter = lookupLimits.forImport(paced) { onPaused(paused) }
        val paused: Boolean get() = search.paused || lookup.paused
    }

    fun importSession(): PlaybackTrackingSession = repository.playbackTrackingSession()

    private suspend fun cachedMatches(
        destination: Destination?,
        provider: ImportSourceType?,
    ): Map<String, SongItem> {
        val playlist = (destination as? Destination.EXISTING)?.playlist ?: return emptyMap()
        if (provider == null) return emptyMap()
        val matches = database.importTrackMatchDao().importTrackMatches(playlist.id, provider.name)
        val songs = database.dao().getSongsByIds(matches.map(ImportTrackMatch::songId)).associateBy { it.id }
        return matches
            .mapNotNull { match ->
                songs[match.songId]?.let { match.trackKey to it.toSongItem() }
            }.toMap()
    }

    /** Keep one ordered queue and one destination while searches pause and completed batches commit. */
    internal suspend fun importSpotify(
        name: String,
        tracks: List<CsvTrack>,
        destination: Destination,
        coverUrl: String?,
        session: PlaybackTrackingSession,
        onProgress: (ImportProgressState.Importing) -> Unit,
    ): ImportProgressState.Completed {
        if (tracks.size > MAX_PLAYLIST_TRACKS) throw ImportException(ImportErrorKey.TooManyTracks)
        val provider = ImportSourceType.SPOTIFY
        val cached = cachedMatches(destination, provider)
        val pending = mutableListOf<Pair<CsvTrack, SongItem>>()
        val unresolved = mutableListOf<CsvTrack>()
        val failedWrites = mutableListOf<CsvTrack>()
        var firstFailure: Throwable? = null
        var target = destination
        var playlist: PlaylistEntity? = null
        var checked = 0
        var saved = 0
        var matched = 0
        var failedSearches = 0
        var hadSearchFailure = false
        var limited = false

        fun report(paused: Boolean = false) = onProgress(ImportProgressState.Importing(checked, tracks.size, saved, paused))

        val limiters = Limiters(::report, paced = true)
        val writes = PlaylistWrites(::report)

        suspend fun flush() {
            if (pending.isEmpty()) return
            repository.checkPlaylistSession(session)
            val result =
                try {
                    writeSongs(name, pending.map { it.second }, target, null, coverUrl, session, writes) { _, _, _ -> }
                } catch (error: CancelledImportException) {
                    if (target != Destination.Favorites) {
                        withContext(NonCancellable) { storeMatches(error.playlist, provider, pending) }
                    }
                    throw error
                }
            val partial = result.exceptionOrNull() as? IncompleteImportException
            val completed =
                partial?.let {
                    if (firstFailure == null) firstFailure = it.cause
                    failedWrites += it.missingTracks.ifEmpty { pending.drop(it.importedSongCount).map { pair -> pair.first } }
                    if (it.missingTracks.isEmpty()) writes.stopped = true
                    ImportResult(it.playlist, it.importedSongCount)
                } ?: result.getOrThrow()
            playlist = completed.playlist
            saved += completed.importedSongCount
            val committed = pending.toList()
            pending.clear()
            if (destination != Destination.Favorites) {
                target = Destination.EXISTING(completed.playlist)
                storeMatches(completed.playlist, provider, committed, allSaved = partial == null)
            }
            report()
        }

        report()
        try {
            for (track in tracks) {
                currentCoroutineContext().ensureActive()
                repository.checkPlaylistSession(session)
                val result = resolveOccurrence(track, cached[track.matchKey()], limiters)
                checked++
                if (result !is TrackResolution.Failed) failedSearches = 0
                when (result) {
                    is TrackResolution.Matched -> {
                        pending += track to result.song
                        matched++
                    }

                    is TrackResolution.Unmatched -> {
                        unresolved += track
                    }

                    is TrackResolution.Failed -> {
                        unresolved += track
                        failedSearches++
                        hadSearchFailure = true
                        limited = result.isSearchLimited
                    }
                }
                report()
                // A failed search has already waited through the network retries. Don't repeat that for every song offline.
                if (limited || failedSearches >= 3) break
                if (checked % REMOTE_ADD_BATCH == 0) flush()
                if (writes.stopped) break
            }
            flush()
            unresolved += tracks.subList(checked, tracks.size)
        } catch (error: CancellationException) {
            val partial = error as? CancelledImportException
            val current = partial?.playlist ?: playlist ?: throw error
            throw CancelledImportException(current, saved + (partial?.importedSongCount ?: 0), error)
        } catch (error: Exception) {
            val current = playlist ?: throw error
            val missing = failedWrites + unresolved + pending.map { it.first } + tracks.drop(checked)
            throw IncompleteImportException(current, saved, missing.size, error, missing)
        }

        if (playlist == null) {
            throw ImportException(
                when {
                    limited -> ImportErrorKey.SearchLimited
                    hadSearchFailure -> ImportErrorKey.ResolutionFailed
                    else -> ImportErrorKey.NoLibraryMatches
                },
            )
        }
        if (failedWrites.isNotEmpty() || (failedSearches >= 3 && !limited)) {
            val cause = firstFailure ?: if (failedSearches >= 3) ImportException(ImportErrorKey.ResolutionFailed) else null
            throw IncompleteImportException(requireNotNull(playlist), saved, failedWrites.size, cause, failedWrites)
                .withUnresolved(unresolved)
        }
        val destinationName = if (destination == Destination.Favorites) getString(Res.string.favorites) else requireNotNull(playlist).name
        return ImportProgressState.Completed(name, tracks.size, matched, saved, destinationName, unresolved, limited)
    }

    suspend fun resolveImportTracks(
        tracks: List<CsvTrack>,
        destination: Destination?,
        provider: ImportSourceType?,
        onSearchPaused: (Boolean) -> Unit = {},
        session: PlaybackTrackingSession = importSession(),
        onProgress: (resolved: Int, total: Int, currentTrack: CsvTrack?) -> Unit = { _, _, _ -> },
    ): Resolution =
        coroutineScope {
            if (tracks.size > MAX_PLAYLIST_TRACKS) throw ImportException(ImportErrorKey.TooManyTracks)
            val limiters = Limiters(onSearchPaused)
            repository.checkPlaylistSession(session)
            val cached = cachedMatches(destination, provider)
            val progressMutex = Mutex()
            var completed = 0
            var nextIndex = 0
            val results = arrayOfNulls<TrackResolution>(tracks.size)
            List(minOf(RESOLVE_CONCURRENCY, tracks.size)) {
                async {
                    while (true) {
                        ensureActive()
                        val index = progressMutex.withLock { nextIndex++ }
                        if (index >= tracks.size) break
                        repository.checkPlaylistSession(session)
                        val track = tracks[index]
                        results[index] = resolveOccurrence(track, cached[track.matchKey()], limiters)
                        progressMutex.withLock {
                            completed++
                            onProgress(completed, tracks.size, track)
                            // A lookup that was already on its way can finish during a pause.
                            if (limiters.paused) onSearchPaused(true)
                        }
                    }
                }
            }.awaitAll()
            repository.checkPlaylistSession(session)
            Resolution(results.requireNoNulls().asList(), session)
        }

    private suspend fun resolveOccurrence(
        track: CsvTrack,
        cached: SongItem?,
        limiters: Limiters,
    ): TrackResolution {
        val song =
            try {
                resolveTrack(track, cached, limiters) ?: return TrackResolution.Unmatched(track)
            } catch (error: ImportException) {
                if (error.errorKey != ImportErrorKey.ResolutionFailed && error.errorKey != ImportErrorKey.SearchLimited) throw error
                // A failed request is different from a successful lookup with no recording.
                track.videoId?.let { repository.getOfflineSongForImport(it) } ?: return TrackResolution.Failed(track, error.errorKey)
            }
        val customTitle = track.customTitle?.takeIf(String::isNotBlank)
        val selected =
            if (customTitle == null) {
                song
            } else {
                song.copy(title = customTitle, customTitle = customTitle, canonicalTitle = song.canonicalTitle ?: song.title)
            }
        return TrackResolution.Matched(track, selected)
    }

    suspend fun importResolvedTracks(
        name: String,
        resolution: Resolution,
        destination: Destination,
        provider: ImportSourceType?,
        sourceYouTubePlaylistId: String? = null,
        coverUrl: String? = null,
        onProgress: (imported: Int, total: Int, currentSong: SongItem?) -> Unit = { _, _, _ -> },
    ): Result<ImportResult> {
        repository.checkPlaylistSession(resolution.session)
        val matches = resolution.matches
        val songs = matches.map { it.second }
        val result =
            try {
                importVerbose(name, songs, destination, sourceYouTubePlaylistId, coverUrl, resolution.session, onProgress)
                    .recoverCatching { throw (it as? IncompleteImportException)?.withUnresolved(resolution.unresolved) ?: it }
            } catch (error: CancelledImportException) {
                withContext(NonCancellable) { storeMatches(error.playlist, provider, matches) }
                throw error
            }
        val playlist = result.getOrNull()?.playlist ?: (result.exceptionOrNull() as? IncompleteImportException)?.playlist
        if (playlist != null) storeMatches(playlist, provider, matches)
        return result
    }

    /** Lets a later import into [playlist] continue without searching for the songs it already has. */
    private suspend fun storeMatches(
        playlist: PlaylistEntity,
        provider: ImportSourceType?,
        matches: List<Pair<CsvTrack, SongItem>>,
        allSaved: Boolean = false,
    ) {
        if (provider == null) return
        val importedIds = if (allSaved) null else database.dao().playlistSongMaps(playlist.id, 0).mapTo(mutableSetOf()) { it.songId }
        database.importTrackMatchDao().upsert(
            matches
                .filter { importedIds == null || it.second.id in importedIds }
                .map { (track, song) ->
                    ImportTrackMatch(playlist.id, provider.name, track.matchKey(), song.id)
                }.distinctBy(ImportTrackMatch::trackKey),
        )
    }

    private fun CsvTrack.matchKey(): String {
        val identity = listOfNotNull(title.trim().lowercase(), artist.trim().lowercase(), directReference.orEmpty(), videoId)
        val albumIdentity = album.trim().lowercase().takeIf(String::isNotEmpty)
        return (identity + if (albumIdentity == null) emptyList() else listOf("album", albumIdentity)).joinToString("\u0000")
    }

    suspend fun prepareFromInput(
        input: String,
        fallbackTitles: PlaylistImportFallbackTitles? = null,
        onProgress: (loaded: Int, total: Int?) -> Unit = { _, _ -> },
    ): Result<ImportedPlaylistData> =
        try {
            val trimmed = input.trim()
            val data =
                if (UnifiedPlaylistImporter.isYouTubePlaylistInput(trimmed)) {
                    val (title, songs, coverUrl) = loadYouTubePlaylist(trimmed, fallbackTitles?.importedPlaylist).getOrThrow()
                    ImportedPlaylistData(
                        title = title,
                        tracks =
                            songs.map { song ->
                                CsvTrack(song.title, song.artists.joinToString { it.name }, song.id)
                            },
                        source = getString(Res.string.import_source_youtube_music),
                        sourceYouTubePlaylistId = parsePlaylistId(trimmed),
                        coverUrl = coverUrl,
                    )
                } else {
                    UnifiedPlaylistImporter.parseFromInput(trimmed, fallbackTitles, onProgress).getOrThrow()
                }
            if (data.tracks.size > MAX_PLAYLIST_TRACKS) throw ImportException(ImportErrorKey.TooManyTracks)
            if (data.csv == null && data.tracks.isEmpty()) throw ImportException(ImportErrorKey.NoTracksToImport)
            Result.success(data)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }

    suspend fun loadYouTubePlaylist(
        input: String,
        fallbackTitle: String? = null,
    ): Result<Triple<String, List<SongItem>, String?>> =
        try {
            val playlistId = parsePlaylistId(input) ?: throw ImportException(ImportErrorKey.InvalidYouTubeUrl)
            val sections = repository.getPlaylist(playlistId, applyContentFilters = false)
            val items = sections.values.flatten()
            val title =
                items.filterIsInstance<PlaylistItem>().firstOrNull()?.title ?: fallbackTitle ?: getString(Res.string.imported_playlist)
            val coverUrl = items.filterIsInstance<PlaylistItem>().firstOrNull()?.thumbnail
            val songs = sections.playlistSongOccurrences()
            if (songs.isEmpty()) throw ImportException(ImportErrorKey.NoTracksToImport)
            Result.success(Triple(title, songs.take(MAX_PLAYLIST_TRACKS), coverUrl))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }

    suspend fun import(
        name: String,
        songs: List<SongItem>,
        destination: Destination,
        onProgress: (imported: Int, total: Int) -> Unit = { _, _ -> },
    ): Result<ImportResult> = importVerbose(name, songs, destination) { imp, tot, _ -> onProgress(imp, tot) }

    suspend fun importVerbose(
        name: String,
        songs: List<SongItem>,
        destination: Destination,
        sourceYouTubePlaylistId: String? = null,
        coverUrl: String? = null,
        session: PlaybackTrackingSession = repository.playbackTrackingSession(),
        onProgress: (imported: Int, total: Int, currentSong: SongItem?) -> Unit = { _, _, _ -> },
    ): Result<ImportResult> = writeSongs(name, songs, destination, sourceYouTubePlaylistId, coverUrl, session, onProgress = onProgress)

    private class PlaylistWrites(
        val onPaused: (Boolean) -> Unit,
    ) {
        val requestedCounts = mutableMapOf<String, Int>()
        var remoteCounts: MutableMap<String, Int>? = null
        var stopped = false

        suspend fun pause(
            attempt: Int,
            retryAfterMs: Long?,
        ): Boolean {
            val backoff = REMOTE_RETRIES.getOrNull(attempt) ?: return false
            val wait = maxOf(backoff, (retryAfterMs ?: 0L).milliseconds)
            if (wait > MAX_IMPORT_RETRY_AFTER) return false
            onPaused(true)
            delay(wait)
            onPaused(false)
            return true
        }
    }

    private suspend fun writeSongs(
        name: String,
        songs: List<SongItem>,
        destination: Destination,
        sourceYouTubePlaylistId: String?,
        coverUrl: String?,
        session: PlaybackTrackingSession,
        writes: PlaylistWrites = PlaylistWrites {},
        onProgress: (imported: Int, total: Int, currentSong: SongItem?) -> Unit,
    ): Result<ImportResult> {
        val importSongs = if (destination == Destination.Favorites) songs.distinctBy { it.id } else songs
        var createdRemotePlaylistId: String? = null
        var importedSongCount = 0
        var resumablePlaylist: PlaylistEntity? = null
        return try {
            if (name.isBlank()) throw ImportException(ImportErrorKey.EmptyInput)
            if (songs.isEmpty()) throw ImportException(ImportErrorKey.NoTracksToImport)
            if (destination is Destination.EXISTING && !destination.playlist.isEditable) {
                throw ImportException(ImportErrorKey.Generic)
            }
            val now = Clock.System.now().toLocalDateTime(TimeZone.UTC)
            if (destination.isRemote && importSongs.any(SongItem::isLocal)) {
                throw ImportException(ImportErrorKey.LocalFilesRequireLocalPlaylist)
            }

            if (destination == Destination.Favorites) {
                val playlist =
                    PlaylistEntity(
                        id = "favorites",
                        name = name.ifBlank { getString(Res.string.favorites) },
                        isLocal = true,
                    )
                resumablePlaylist = playlist
                val account = SongLikeState.activateCurrentAccount()
                val voteSession = SongLikeState.voteSession(repository, account)
                return SongLikeState.withImportVoteSync {
                    val appendLikes = SongLikeState.captureLikeImporter()
                    if (SongLikeState.activateCurrentAccount() != account) throw CancellationException("YouTube account changed")
                    val songsToLike = importSongs.filterNot { SongLikeState.isLiked(it.id) }

                    val persistedLikes = mutableListOf<SongItem>()
                    try {
                        suspend fun persistLikedSong(song: SongItem) {
                            database.useWriterConnection { connection ->
                                connection.immediateTransaction { persistSongToFavorites(song, now, isNewLike = true) }
                            }
                            importedSongCount++
                            persistedLikes += song
                            onProgress(importedSongCount, importSongs.size, song)
                        }

                        val pendingIds = songsToLike.mapTo(mutableSetOf(), SongItem::id)
                        importSongs.filter { it.id !in pendingIds }.forEach { song ->
                            database.useWriterConnection { connection ->
                                connection.immediateTransaction { persistSongToFavorites(song, now, isNewLike = false) }
                            }
                        }
                        val remoteSongs = songsToLike.filterNot(SongItem::isLocal)
                        val remoteById = remoteSongs.associateBy(SongItem::id)
                        if (SongLikeState.activateCurrentAccount() != account) throw CancellationException("YouTube account changed")
                        val voteResult =
                            repository.likeVideos(remoteSongs.map(SongItem::id), voteSession) { id ->
                                remoteById[id]?.let { persistLikedSong(it) }
                            }
                        if (!voteResult.authenticated) remoteSongs.forEach { persistLikedSong(it) }
                        songsToLike.filter(SongItem::isLocal).forEach { persistLikedSong(it) }
                        val failedSongCount = if (voteResult.authenticated) remoteSongs.size - voteResult.succeededIds.size else 0
                        if (failedSongCount > 0) {
                            return@withImportVoteSync Result.failure(
                                IncompleteImportException(
                                    playlist,
                                    importedSongCount,
                                    failedSongCount,
                                    null,
                                    remoteSongs.filter { it.id !in voteResult.succeededIds }.map(::missingTrack),
                                ),
                            )
                        }
                        Result.success(ImportResult(playlist, importedSongCount))
                    } finally {
                        appendLikes(persistedLikes)
                    }
                }
            }

            val firstThumbnail = importSongs.firstOrNull { !it.thumbnail.isNullOrBlank() }?.thumbnail
            var playlist =
                when (destination) {
                    Destination.NewLocal -> {
                        PlaylistEntity(
                            name = name.trim(),
                            isLocal = true,
                            bookmarkedAt = now,
                            createdAt = now,
                            lastUpdateTime = now,
                            thumbnailUrl = coverUrl?.takeIf(String::isNotBlank) ?: firstThumbnail,
                            customThumbnailUrl = coverUrl?.takeIf(String::isNotBlank),
                            remoteSongCount = importSongs.size,
                        )
                    }

                    Destination.NewSynced -> {
                        repository.checkPlaylistSession(session)
                        val remoteId = repository.createPlaylist(name).getOrThrow().removePrefix("VL")
                        repository.checkPlaylistSession(session)
                        createdRemotePlaylistId = remoteId
                        PlaylistEntity(
                            name = name.trim(),
                            browseId = remoteId,
                            bookmarkedAt = now,
                            createdAt = now,
                            lastUpdateTime = now,
                            isEditable = true,
                            isAutoSync = true,
                            isLocal = false,
                            thumbnailUrl = coverUrl?.takeIf(String::isNotBlank) ?: firstThumbnail,
                            customThumbnailUrl = coverUrl?.takeIf(String::isNotBlank),
                            remoteSongCount = 0,
                        )
                    }

                    is Destination.EXISTING -> {
                        destination.playlist
                    }

                    Destination.Favorites -> {
                        error("Favorites handled above")
                    }
                }

            suspend fun currentDestination(): PlaylistEntity =
                database.dao().findPlaylistEntity(playlist.id)?.takeIf {
                    it.id == playlist.id && it.isEditable && it.isLocal == playlist.isLocal && it.browseId == playlist.browseId
                } ?: throw ImportException(ImportErrorKey.Generic)

            val remoteId = playlist.browseId?.removePrefix("VL")?.takeUnless { playlist.isLocal }
            resumablePlaylist = playlist.takeIf { remoteId != null || destination is Destination.EXISTING }
            val remoteCounts =
                writes.remoteCounts ?: (
                    if (shouldLoadRemotePlaylistSongs(remoteId, createdRemotePlaylistId)) {
                        remoteSongCounts(requireNotNull(remoteId), session, writes).toMutableMap()
                    } else {
                        mutableMapOf<String, Int>()
                    }
                ).also { writes.remoteCounts = it }
            val requestedCounts = writes.requestedCounts

            fun nextOccurrence(song: SongItem): Int = (requestedCounts.getOrElse(song.id) { 0 } + 1).also { requestedCounts[song.id] = it }
            if (remoteId == null) {
                val batchSize = 250
                importSongs.chunked(batchSize).forEachIndexed { batchIndex, chunk ->
                    var committedCount = 0
                    database.useWriterConnection { connection ->
                        connection.immediateTransaction {
                            // Matching can outlive a rename or deletion. Never write the original destination back.
                            if (destination is Destination.EXISTING) {
                                playlist = currentDestination()
                            } else if (batchIndex == 0) {
                                database.dao().upsert(playlist)
                            }
                            var nextPosition = database.dao().nextPlaylistPosition(playlist.id)
                            chunk.forEach { song ->
                                if (persistSong(playlist, song, nextPosition, nextOccurrence(song))) {
                                    committedCount++
                                    nextPosition++
                                }
                            }
                        }
                    }
                    importedSongCount += committedCount
                    resumablePlaylist = playlist
                    onProgress(importedSongCount, importSongs.size, chunk.lastOrNull())
                }
            } else {
                if (destination is Destination.EXISTING) {
                    playlist = currentDestination()
                } else {
                    database.dao().upsert(playlist)
                }
                val originalRemoteCounts = importSongs.associate { it.id to (remoteCounts[it.id] ?: 0) }
                val selectedIds = importSongs.map { it.id }
                if (sourceYouTubePlaylistId != null && selectedIds.none { it in remoteCounts }) {
                    val sourceSongs = mutableListOf<SongItem>()
                    try {
                        repository.getPlaylistPages(sourceYouTubePlaylistId, applyContentFilters = false).collect { page ->
                            sourceSongs.addAll(page.sections.playlistSongOccurrences())
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        sourceSongs.clear()
                    }
                    if (sourceSongs.map { it.id } == selectedIds) {
                        val copied = repository.addPlaylistToPlaylist(remoteId, sourceYouTubePlaylistId, session)
                        if (copied.isSuccess) {
                            remoteCounts.putAll(selectedIds.groupingBy { it }.eachCount())
                        } else {
                            remoteCounts.clear()
                            remoteCounts.putAll(remoteSongCounts(remoteId, session, writes))
                        }
                    }
                }
                val failedSongs = mutableListOf<SongItem>()
                var firstFailure: Throwable? = null
                var failuresInARow = 0

                suspend fun addBatch(batch: List<Occurrence>) {
                    val missing = batch.filterTo(mutableSetOf()) { remoteCounts.getOrElse(it.song.id) { 0 } < it.number }

                    fun recordFailure(error: Throwable?) {
                        failuresInARow++
                        if (firstFailure == null) firstFailure = error
                    }

                    suspend fun send(songs: List<Occurrence>) {
                        var attempt = 0
                        while (true) {
                            repository.checkPlaylistSession(session)
                            val remaining = songs.filter { it in missing }
                            if (remaining.isEmpty()) return
                            val result = repository.addSongsToPlaylist(remoteId, remaining.map { it.song.id }, session)
                            val error = result.exceptionOrNull()
                            if (error == null) {
                                failuresInARow = 0
                                remaining.forEach { remoteCounts[it.song.id] = it.number }
                                missing.removeAll(remaining.toSet())
                                return
                            }

                            val http = error as? PlaylistAddHttpException
                            val status = http?.status?.value ?: error.innerTubeFailure()?.status?.value
                            val retryAfter = retryAfterDelayMs(http?.retryAfter, Clock.System.now().toEpochMilliseconds())
                            val transient =
                                retryAfter != null || status in TRANSIENT_IMPORT_STATUSES ||
                                    error is IOException || error is HttpRequestTimeoutException
                            if (retryAfter != null && retryAfter.milliseconds > MAX_IMPORT_RETRY_AFTER) {
                                writes.stopped = true
                                return recordFailure(error)
                            }
                            // A generic rejection can also be temporary. Give the batch one more chance before trying individual songs.
                            val retryBatch = remaining.size > 1 && attempt == 0 && (status == null || status == 403)
                            val retry = (transient || retryBatch) && writes.pause(attempt++, retryAfter)
                            // A lost response can hide a committed edit. Never replay it against an offline or unreadable playlist.
                            val counts =
                                try {
                                    remoteSongCounts(remoteId, session, writes)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    writes.stopped = true
                                    return recordFailure(failure)
                                }
                            remoteCounts.clear()
                            remoteCounts.putAll(counts)
                            if (missing.removeAll { (remoteCounts[it.song.id] ?: 0) >= it.number }) failuresInARow = 0
                            if (remaining.none { it in missing }) return
                            if (retry) continue
                            if (transient) {
                                writes.stopped = true
                                return recordFailure(error)
                            }
                            if (remaining.size == 1) recordFailure(error)
                            return
                        }
                    }

                    suspend fun addMissing() {
                        if (missing.isEmpty() || writes.stopped) return
                        if (missing.size > 1) send(missing.toList())
                        // A single unavailable song can cause YouTube to reject a whole batch.
                        for (occurrence in missing.toList()) {
                            if (writes.stopped) return
                            send(listOf(occurrence))
                            if (failuresInARow >= REMOTE_ADD_FAILURE_LIMIT) writes.stopped = true
                        }
                    }

                    suspend fun saveAdded() {
                        val added = batch.filterNot { it in missing }
                        if (added.isEmpty()) return
                        var committedCount = 0
                        database.useWriterConnection { connection ->
                            connection.immediateTransaction {
                                if (destination is Destination.EXISTING) playlist = currentDestination()
                                for ((song, number) in added) {
                                    val persisted = persistSong(playlist, song, occurrence = number)
                                    if (persisted || originalRemoteCounts.getOrElse(song.id) { 0 } < number) committedCount++
                                }
                                database.dao().updateRemoteSongCount(playlist.id, remoteCounts.values.sum())
                            }
                        }
                        importedSongCount += committedCount
                    }

                    try {
                        addMissing()
                    } finally {
                        // YouTube already has these songs, so a cancellation must not leave them out of the library.
                        withContext(NonCancellable) { saveAdded() }
                    }
                    missing.mapTo(failedSongs) { it.song }
                    onProgress(importedSongCount, importSongs.size, batch.lastOrNull()?.song)
                }

                var batch = mutableListOf<Occurrence>()
                val batchIds = mutableSetOf<String>()
                for (song in importSongs) {
                    // A repeated song starts a new request, so that YouTube receives each copy in order.
                    if (batch.size == REMOTE_ADD_BATCH || !batchIds.add(song.id)) {
                        addBatch(batch)
                        batch = mutableListOf()
                        batchIds.clear()
                        batchIds += song.id
                    }
                    batch += Occurrence(song, nextOccurrence(song))
                }
                addBatch(batch)
                if (failedSongs.isNotEmpty()) {
                    return Result.failure(
                        IncompleteImportException(
                            playlist = playlist,
                            importedSongCount = importedSongCount,
                            failedSongCount = failedSongs.size,
                            cause = firstFailure,
                            missingTracks = failedSongs.map(::missingTrack),
                        ),
                    )
                }
            }
            Result.success(ImportResult(playlist, importedSongCount))
        } catch (error: CancellationException) {
            val partial = resumablePlaylist
            if (partial != null) throw CancelledImportException(partial, importedSongCount, error)
            throw error
        } catch (error: Exception) {
            val partial = resumablePlaylist
            Result.failure(
                if (partial != null && error !is IncompleteImportException) {
                    IncompleteImportException(
                        playlist = partial,
                        importedSongCount = importedSongCount,
                        failedSongCount = (importSongs.size - importedSongCount).coerceAtLeast(1),
                        cause = error,
                    )
                } else {
                    error
                },
            )
        } finally {
            // Earlier batches stay committed even if a later batch fails or the import is cancelled.
            val local = resumablePlaylist
            if (local?.isLocal == true && importedSongCount > 0) {
                withContext(NonCancellable) { PlaylistChanges.notifyChanged(local.id) }
            }
        }
    }

    private suspend fun resolveTrack(
        track: CsvTrack,
        cached: SongItem?,
        limiters: Limiters,
    ): SongItem? {
        if (track.isResolvedLocalReference) {
            val uri = track.directReference ?: return null
            return SongItem(
                id = uri,
                title = track.title,
                thumbnail = null,
                artists =
                    track.artist
                        .takeIf(String::isNotBlank)
                        ?.let { listOf(ArtistTiny(null, it)) }
                        .orEmpty(),
                album = null,
                endpointParams = uri,
                isLocal = true,
            )
        }
        if (cached != null && isStoredTrackMatch(track, cached) && BlockedContent.filterItems(listOf(cached)).isNotEmpty()) return cached
        if (track.videoId == null) return recentMatches.getOrFind(track, cached?.id) { findTrack(track, cached, limiters) }
        return findTrack(track, cached, limiters)
    }

    private suspend fun findTrack(
        track: CsvTrack,
        cached: SongItem?,
        limiters: Limiters,
    ): SongItem? =
        matchPlaylistTrack(
            source = track,
            cached = cached,
            lookup = { id -> limiters.lookup.run { repository.getSongMetadataForImport(id) } },
            search = { query ->
                limiters.search.run {
                    val page = repository.searchFiltered(query, SearchFilter.SONG, allowOfflineFallback = false)
                    if (page.onlineSearchFailed) throw ImportException(ImportErrorKey.ResolutionFailed)
                    page.items.filterIsInstance<SongItem>()
                }
            },
        )

    private data class Occurrence(
        val song: SongItem,
        val number: Int,
    )

    private suspend fun remoteSongCounts(
        playlistId: String,
        session: PlaybackTrackingSession,
        writes: PlaylistWrites,
    ): Map<String, Int> {
        var attempt = 0
        while (true) {
            val counts = mutableMapOf<String, Int>()
            val retryAfter = RequestRetryAfter()
            try {
                repository.checkPlaylistSession(session)
                withContext(retryAfter) {
                    repository.getPlaylistPages(playlistId, applyContentFilters = false).collect { page ->
                        if (page.isOffline) throw ImportException(ImportErrorKey.IncompleteSource)
                        page.sections.playlistSongOccurrences().forEach { song -> counts[song.id] = counts.getOrElse(song.id) { 0 } + 1 }
                    }
                }
                repository.checkPlaylistSession(session)
                return counts
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val status = error.innerTubeFailure()?.status?.value
                if (status != null && status !in TRANSIENT_IMPORT_STATUSES) throw error
                if (!writes.pause(attempt++, retryAfter.delayMs)) throw error
            }
        }
    }

    private suspend fun persistSong(
        playlist: PlaylistEntity,
        song: SongItem,
        nextPosition: Int? = null,
        occurrence: Int,
    ): Boolean {
        val dao = database.dao()
        val existing = persistImportedTitle(song)
        if (dao.checkInPlaylist(playlist.id, song.id) >= occurrence) return false
        if (existing == null) {
            dao.upsert(song.toEntity())
            storeMissingArtists(song)
        }
        dao.insert(
            PlaylistSongMap(
                playlistId = playlist.id,
                songId = song.id,
                position =
                    nextPosition ?: dao.nextPlaylistPosition(playlist.id),
            ),
        )
        dao.updatePlaylistLastUpdated(playlist.id)
        return true
    }

    private suspend fun persistImportedTitle(song: SongItem): SongEntity? {
        val dao = database.dao()
        val existing = dao.getSongById(song.id)?.song ?: return null
        val customTitle = song.customTitle?.takeIf(String::isNotBlank)
        return if (existing.customTitle == null && customTitle != null) {
            existing.copy(customTitle = customTitle).also { dao.upsert(it) }
        } else {
            existing
        }
    }

    private suspend fun persistSongToFavorites(
        song: SongItem,
        now: LocalDateTime,
        isNewLike: Boolean,
    ) {
        val dao = database.dao()
        val existing = persistImportedTitle(song)
        val entity =
            existing?.copy(
                title = song.canonicalTitle ?: song.title,
                duration = song.duration?.toInt() ?: existing.duration,
                thumbnailUrl = song.thumbnail ?: existing.thumbnailUrl,
                albumId = song.album?.id ?: existing.albumId,
                albumName = song.album?.name ?: existing.albumName,
                explicit = song.isExplicit,
                explicitness = song.artworkExplicitness,
                inLibrary = if (isNewLike) now else existing.inLibrary ?: now,
                liked = true,
                likedDate = if (isNewLike) now else existing.likedDate ?: now,
                isLocal = song.isLocal,
            ) ?: song.toEntity().copy(
                inLibrary = now,
                liked = true,
                likedDate = now,
            )
        dao.upsert(entity)
        storeMissingArtists(song)
    }

    private suspend fun storeMissingArtists(song: SongItem) {
        val dao = database.dao()
        song.artists.forEachIndexed { index, artist ->
            val artistId = artist.id ?: ArtistEntity.generateArtistId()
            if (dao.getArtistById(artistId) == null) {
                dao.upsert(
                    ArtistEntity(id = artistId, name = artist.name, thumbnailUrl = artist.thumbnail, isLocal = artist.id == null),
                )
            }
            dao.upsert(SongArtistMap(song.id, artistId, index))
        }
    }

    sealed interface Destination {
        val isRemote: Boolean get() = this == NewSynced || (this is EXISTING && !playlist.isLocal)

        data object NewLocal : Destination

        data object NewSynced : Destination

        data object Favorites : Destination

        data class EXISTING(
            val playlist: PlaylistEntity,
        ) : Destination
    }

    data class ImportResult(
        val playlist: PlaylistEntity,
        val importedSongCount: Int,
    )

    class CancelledImportException(
        val playlist: PlaylistEntity,
        val importedSongCount: Int,
        override val cause: CancellationException,
    ) : CancellationException("Playlist import cancelled")

    class IncompleteImportException(
        val playlist: PlaylistEntity,
        val importedSongCount: Int,
        val failedSongCount: Int,
        cause: Throwable?,
        /** The songs that are known to be missing, for the user to look at. */
        val missingTracks: List<CsvTrack> = emptyList(),
        val unresolvedCount: Int = 0,
    ) : Exception(cause?.message, cause) {
        internal fun withUnresolved(tracks: List<CsvTrack>) =
            IncompleteImportException(playlist, importedSongCount, failedSongCount, cause, missingTracks + tracks, tracks.size)
    }

    data class CsvTrack(
        val title: String,
        val artist: String,
        val videoId: String?,
        val directReference: String? = null,
        val isResolvedLocalReference: Boolean = false,
        val album: String = "",
        val durationSeconds: Long? = null,
        val isExplicit: Boolean? = null,
        val customTitle: String? = null,
        val searchAllowed: Boolean = true,
    ) {
        internal val titleIsReference: Boolean
            get() =
                title == directReference ||
                    UniversalPlaylistParser.isReferenceTitle(
                        title,
                        artist.isNotBlank() && (directReference == null || !isLocalReference(directReference)),
                    )

        val canSearchByMetadata: Boolean
            get() =
                searchAllowed && title.isNotBlank() && !titleIsReference &&
                    (directReference == null || (artist.isNotBlank() && !isLocalReference(directReference)))
    }

    companion object {
        /** YouTube limits searches by network address, so every import shares what the last one learned. */
        private val searchLimits = SearchLimits()
        private val lookupLimits = SearchLimits()
        private val recentMatches = RecentMatches()

        const val MAX_CSV_CHARACTERS = 50 * 1024 * 1024
        const val MAX_PLAYLIST_TRACKS = 100_000
        private const val RESOLVE_CONCURRENCY = 4
        private const val REMOTE_ADD_BATCH = 100
        private const val REMOTE_ADD_FAILURE_LIMIT = 5
        private val REMOTE_RETRIES = listOf(5.seconds, 30.seconds, 2.minutes, 5.minutes)

        private fun missingTrack(song: SongItem) = CsvTrack(song.title, song.artists.joinToString { it.name }, song.id)

        internal fun shouldLoadRemotePlaylistSongs(
            remoteId: String?,
            createdRemotePlaylistId: String?,
        ): Boolean = remoteId != null && createdRemotePlaylistId == null

        fun parsePlaylistId(input: String): String? {
            val trimmed = input.trim()
            val fromQuery = Regex("[?&]list=([^&#]+)").find(trimmed)?.groupValues?.get(1)
            return (fromQuery ?: trimmed.takeIf { it.matches(Regex("[A-Za-z0-9_-]{10,}")) })?.removePrefix("VL")
        }

        fun isLocalReference(input: String): Boolean {
            val value = input.trim()
            if (value.startsWith("//") || value.startsWith("\\\\") || value.startsWith("/") || value.startsWith("\\")) {
                return true
            }
            if (value.length >= 3 && value[0].isLetter() && value[1] == ':' && value[2] in setOf('\\', '/')) return true
            val scheme = uriScheme(value)
            return scheme == null || scheme.equals("file", ignoreCase = true)
        }

        fun parseCsv(
            text: String,
            resolveLocalReference: (String) -> String? = { null },
        ): List<CsvTrack> {
            val csv = CsvPlaylist.parse(text)
            return if (csv.rows.isEmpty()) emptyList() else csv.tracks(csv.guessMapping(), resolveLocalReference)
        }
    }
}
