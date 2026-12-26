package com.metrolist.shared.playlistimport

import androidx.room3.immediateTransaction
import androidx.room3.useWriterConnection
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
import com.metrolist.shared.db.withDatabaseTransaction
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
import com.metrolist.shared.state.SongLikeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.getString
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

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

    private inner class Limiters(
        onPaused: (Boolean) -> Unit,
    ) {
        // One of them can still be waiting when the other one continues.
        val search: SearchLimiter = searchLimits.forImport { onPaused(paused) }
        val lookup: SearchLimiter = lookupLimits.forImport { onPaused(paused) }
        val paused: Boolean get() = search.paused || lookup.paused

        suspend fun lookupRecording(id: String): SongItem? =
            try {
                lookup.run { repository.getSongMetadataForImport(id) }
            } catch (error: ImportException) {
                if (error.errorKey != ImportErrorKey.ResolutionFailed && error.errorKey != ImportErrorKey.SearchLimited) throw error
                repository.getOfflineSongForImport(id) ?: throw error
            }

        suspend fun searchRecordings(query: String): List<SongItem> =
            search.run {
                val page = repository.searchFiltered(query, SearchFilter.SONG, allowOfflineFallback = false)
                if (page.onlineSearchFailed) throw ImportException(ImportErrorKey.ResolutionFailed)
                page.items.filterIsInstance<SongItem>()
            }
    }

    suspend fun resolveImportTracks(
        tracks: List<CsvTrack>,
        destination: Destination?,
        provider: ImportSourceType?,
        onSearchPaused: (Boolean) -> Unit = {},
        onProgress: (resolved: Int, total: Int, currentTrack: CsvTrack?) -> Unit = { _, _, _ -> },
    ): Resolution {
        val session = repository.playbackTrackingSession()
        return Resolution(resolveRows(tracks, destination, provider, session, onSearchPaused, onProgress, ::resolveOccurrence), session)
    }

    /** Read-only matching. Keep misses, failures and repeated occurrences in their original order. */
    suspend fun resolveForReview(
        tracks: List<CsvTrack>,
        destination: Destination,
        provider: ImportSourceType?,
        selectedIds: List<String?> = emptyList(),
        onSearchPaused: (Boolean) -> Unit = {},
        onProgress: (resolved: Int, total: Int, currentTrack: CsvTrack?) -> Unit = { _, _, _ -> },
    ): List<TrackReview> {
        require(selectedIds.isEmpty() || selectedIds.size == tracks.size)
        val requests =
            tracks.mapIndexed { index, track ->
                val id = selectedIds.getOrNull(index) ?: return@mapIndexed track
                if (track.isResolvedLocalReference &&
                    (id == track.directReference || id.startsWith("file:") || id.startsWith("content:"))
                ) {
                    track.copy(directReference = id)
                } else {
                    track.copy(videoId = id, directReference = null, isResolvedLocalReference = false)
                }
            }
        return resolveRows(
            requests,
            destination,
            provider,
            repository.playbackTrackingSession(),
            onSearchPaused,
            onProgress,
        ) { track, cached, limiters ->
            if (track.isResolvedLocalReference) {
                TrackReview.direct(track, resolveTrack(track, cached, limiters))
            } else {
                reviewTrack(track, cached, limiters::lookupRecording, limiters::searchRecordings)
            }
        }.mapIndexed { index, review -> review.copy(source = tracks[index]) }
    }

    internal suspend fun existingRecordingIds(review: ReviewPlaylist): Set<String> {
        val destination = review.destination as Destination.EXISTING
        check(isCurrentReviewAccount(review.account))
        val playlist = currentDestination(destination.playlist)
        val ids =
            if (playlist.isLocal) {
                database.dao().playlistMembersByIds(listOf(playlist.id)).mapTo(mutableSetOf()) { it.songId }
            } else {
                check(repository.canManagePlaylists())
                repository.playlistSongIds(
                    checkNotNull(playlist.browseId).removePrefix("VL"),
                    allowOfflineFallback = false,
                    refresh = true,
                )
            }
        check(isCurrentReviewAccount(review.account))
        return ids
    }

    // Only a confirmed create whose first local write failed can restore a missing playlist.
    // A normal existing destination may have been deliberately deleted.
    internal suspend fun recoverCreatedPlaylist(creation: PendingCreation): Destination.EXISTING {
        val playlist = creation.playlist
        val browseId = checkNotNull(playlist.browseId)
        repository.checkPlaylistSession(creation.session)
        check(repository.canManagePlaylists())
        val size = remoteSongCounts(browseId).values.sum()
        return database.withDatabaseTransaction {
            repository.checkPlaylistSession(creation.session)
            val dao = database.dao()
            val existing = dao.findPlaylistEntity(browseId)
            val target =
                if (existing == null) {
                    check(dao.findPlaylistEntity(playlist.id) == null)
                    dao.insert(playlist.copy(remoteSongCount = size))
                    currentDestination(playlist)
                } else {
                    check(existing.isEditable && !existing.isLocal && existing.browseId?.removePrefix("VL") == browseId)
                    existing
                }
            repository.checkPlaylistSession(creation.session)
            Destination.EXISTING(target)
        }
    }

    private suspend fun currentDestination(playlist: PlaylistEntity): PlaylistEntity =
        database.dao().findPlaylistEntity(playlist.id)?.takeIf {
            it.id == playlist.id && it.isEditable && it.isLocal == playlist.isLocal && it.browseId == playlist.browseId
        } ?: throw ImportException(ImportErrorKey.Generic)

    private suspend fun <T : Any> resolveRows(
        tracks: List<CsvTrack>,
        destination: Destination?,
        provider: ImportSourceType?,
        session: PlaybackTrackingSession,
        onSearchPaused: (Boolean) -> Unit,
        onProgress: (Int, Int, CsvTrack?) -> Unit,
        resolve: suspend (CsvTrack, SongItem?, Limiters) -> T,
    ): List<T> =
        coroutineScope {
            if (tracks.size > MAX_PLAYLIST_TRACKS) throw ImportException(ImportErrorKey.TooManyTracks)
            val limiters = Limiters(onSearchPaused)
            val playlist = (destination as? Destination.EXISTING)?.playlist
            val cached =
                if (playlist != null && provider != null) {
                    val matches = database.importTrackMatchDao().importTrackMatches(playlist.id, provider.name)
                    database
                        .dao()
                        .getSongsByIds(matches.map(ImportTrackMatch::songId))
                        .associateBy { it.id }
                        .let { songs ->
                            matches
                                .mapNotNull { match ->
                                    songs[match.songId]?.let { match.trackKey to it.toSongItem() }
                                }.toMap()
                        }
                } else {
                    emptyMap()
                }
            val progressMutex = Mutex()
            var completed = 0
            var nextIndex = 0
            val results = MutableList<T?>(tracks.size) { null }
            List(minOf(RESOLVE_CONCURRENCY, tracks.size)) {
                async {
                    while (true) {
                        ensureActive()
                        val index = progressMutex.withLock { nextIndex++ }
                        if (index >= tracks.size) break
                        repository.checkPlaylistSession(session)
                        val track = tracks[index]
                        val result = resolve(track, cached[track.matchKey()], limiters)
                        progressMutex.withLock {
                            results[index] = result
                            completed++
                            onProgress(completed, tracks.size, track)
                            // A lookup that was already on its way can finish during a pause.
                            if (limiters.paused) onSearchPaused(true)
                        }
                    }
                }
            }.awaitAll()
            repository.checkPlaylistSession(session)
            results.requireNoNulls()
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
                return TrackResolution.Failed(track, error.errorKey)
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
        recovery: ImportRecovery? = null,
        completedOccurrences: Map<String, Int> = emptyMap(),
        onProgress: (imported: Int, total: Int, currentSong: SongItem?) -> Unit = { _, _, _ -> },
    ): Result<ImportResult> {
        repository.checkPlaylistSession(resolution.session)
        val matches = resolution.matches
        val songs = matches.map { it.second }
        val result =
            importVerbose(
                name,
                songs,
                destination,
                sourceYouTubePlaylistId,
                coverUrl,
                resolution.session,
                recovery,
                completedOccurrences,
                onProgress,
            )
        val playlist = result.getOrNull()?.playlist ?: (result.exceptionOrNull() as? IncompleteImportException)?.playlist
        if (provider != null && playlist != null) {
            val importedIds = database.dao().playlistSongMaps(playlist.id, 0).mapTo(mutableSetOf()) { it.songId }
            database.importTrackMatchDao().upsert(
                matches
                    .filter { it.second.id in importedIds }
                    .map { (track, song) ->
                        ImportTrackMatch(playlist.id, provider.name, track.matchKey(), song.id)
                    }.distinctBy(ImportTrackMatch::trackKey),
            )
        }
        return result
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
        recovery: ImportRecovery? = null,
        completedOccurrences: Map<String, Int> = emptyMap(),
        onProgress: (imported: Int, total: Int, currentSong: SongItem?) -> Unit = { _, _, _ -> },
    ): Result<ImportResult> {
        val importSongs = if (destination == Destination.Favorites) songs.distinctBy { it.id } else songs
        var createdRemotePlaylistId: String? = null
        var importedSongCount = 0
        var remoteBatchChanged = false
        var resumablePlaylist: PlaylistEntity? = null
        var pendingCreation: PendingCreation? = null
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
                            recovery?.onFavoriteStored?.invoke(song.id)
                            onProgress(importedSongCount, importSongs.size, song)
                        }

                        val pendingIds = songsToLike.mapTo(mutableSetOf(), SongItem::id)
                        importSongs.filter { it.id !in pendingIds }.forEach { song ->
                            database.useWriterConnection { connection ->
                                connection.immediateTransaction { persistSongToFavorites(song, now, isNewLike = false) }
                            }
                            recovery?.onFavoriteStored?.invoke(song.id)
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
                                IncompleteImportException(playlist, importedSongCount, failedSongCount, null),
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
                        recovery?.onRemoteCreateStarted?.invoke()
                        val remoteId = repository.createPlaylist(name).getOrThrow().removePrefix("VL")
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
                            remoteSongCount = importSongs.size,
                        )
                    }

                    is Destination.EXISTING -> {
                        destination.playlist
                    }

                    Destination.Favorites -> {
                        error("Favorites handled above")
                    }
                }

            val remoteId = playlist.browseId?.removePrefix("VL")?.takeUnless { playlist.isLocal }
            if (destination !is Destination.EXISTING) recovery?.onPlaylistCreated?.invoke(playlist)
            resumablePlaylist = playlist.takeIf { remoteId != null || destination is Destination.EXISTING }
            if (destination == Destination.NewSynced && recovery == null) pendingCreation = PendingCreation(playlist, session)
            val remoteTokens = if (recovery != null && remoteId != null) mutableMapOf<String, String>() else null
            val remoteCounts =
                if (shouldLoadRemotePlaylistSongs(remoteId, createdRemotePlaylistId)) {
                    remoteSongCounts(requireNotNull(remoteId), remoteTokens).toMutableMap()
                } else {
                    mutableMapOf()
                }
            // A later review may contain only the second occurrence of an already imported recording.
            val requestedCounts = completedOccurrences.toMutableMap()

            fun nextOccurrence(song: SongItem): Int = (requestedCounts.getOrElse(song.id) { 0 } + 1).also { requestedCounts[song.id] = it }
            if (remoteId == null) {
                val batchSize = 250
                importSongs.chunked(batchSize).forEachIndexed { batchIndex, chunk ->
                    var committedCount = 0
                    database.useWriterConnection { connection ->
                        connection.immediateTransaction {
                            // Matching can outlive a rename or deletion. Never write the original destination back.
                            if (destination is Destination.EXISTING) {
                                playlist = currentDestination(playlist)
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
                    playlist = currentDestination(playlist)
                } else {
                    database.dao().upsert(playlist)
                    pendingCreation = null
                    recovery?.onRemotePlaylistStored?.invoke()
                }
                val originalRemoteCounts = remoteCounts.toMap()
                val selectedIds = importSongs.map { it.id }
                val batchReceipts = mutableMapOf<Int, String>()
                if (recovery != null && sourceYouTubePlaylistId != null && selectedIds.size > 1 &&
                    requestedCounts.isEmpty() && selectedIds.none { it in remoteCounts } && selectedIds.distinct().size == selectedIds.size
                ) {
                    // A source playlist can change after confirmation. Send only approved IDs, in order.
                    var offset = 0
                    for (ids in selectedIds.chunked(100)) {
                        val result = repository.addReviewedSongs(remoteId, ids, session)
                        if (result.isFailure) {
                            // The provider may already have applied some or all of the batch.
                            remoteCounts.clear()
                            remoteCounts.putAll(remoteSongCounts(remoteId, remoteTokens))
                            if (ids.any { it in remoteCounts }) remoteBatchChanged = true
                            break
                        }
                        // The batch is already on YouTube even if the checkpoint or local insert fails.
                        remoteBatchChanged = true
                        val receipts = result.getOrThrow()
                        if (receipts.size == ids.size) {
                            receipts.forEachIndexed { i, token ->
                                if (token.isNotBlank()) {
                                    batchReceipts[offset + i] = token
                                    recovery.onRemoteAdded(offset + i, token)
                                }
                            }
                        }
                        ids.forEach { remoteCounts[it] = 1 }
                        offset += ids.size
                    }
                } else if (recovery == null && requestedCounts.isEmpty() && sourceYouTubePlaylistId != null &&
                    selectedIds.none { it in remoteCounts }
                ) {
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
                            remoteCounts.putAll(remoteSongCounts(remoteId))
                        }
                    }
                }
                var failedSongCount = 0
                var firstFailure: Throwable? = null
                importSongs.forEachIndexed { index, song ->
                    val occurrence = nextOccurrence(song)
                    val addedRemotely = remoteCounts.getOrElse(song.id) { 0 } < occurrence
                    // A removed copy can be replaced by the same video without changing its count.
                    var setVideoId =
                        batchReceipts[index] ?: recovery?.knownReceipt?.invoke(index)?.takeIf { remoteTokens?.get(it) == song.id }
                    if (addedRemotely) {
                        val addResult = addRemoteSong(remoteId, song.id, occurrence, session)
                        if (addResult.isFailure) {
                            // A failed occurrence must not consume the next copy of this recording.
                            requestedCounts[song.id] = occurrence - 1
                            recovery?.onRemoteAddFailed?.invoke(index)
                            failedSongCount++
                            if (firstFailure == null) firstFailure = addResult.exceptionOrNull()
                            onProgress(importedSongCount, importSongs.size, song)
                            return@forEachIndexed
                        }
                        setVideoId = addResult.getOrNull()?.takeIf(String::isNotBlank)
                        remoteCounts[song.id] = occurrence
                        if (setVideoId != null) recovery?.onRemoteAdded?.invoke(index, setVideoId)
                    }
                    val persisted =
                        database.useWriterConnection { connection ->
                            connection.immediateTransaction {
                                if (destination is Destination.EXISTING) playlist = currentDestination(playlist)
                                persistSong(
                                    playlist,
                                    song,
                                    occurrence = occurrence,
                                    setVideoId = setVideoId,
                                )
                            }
                        }
                    if (persisted || originalRemoteCounts.getOrElse(song.id) { 0 } < occurrence) importedSongCount++
                    onProgress(importedSongCount, importSongs.size, song)
                }
                if (failedSongCount > 0) {
                    return Result.failure(
                        IncompleteImportException(
                            playlist = playlist,
                            importedSongCount = importedSongCount,
                            failedSongCount = failedSongCount,
                            cause = firstFailure,
                        ),
                    )
                }
            }
            Result.success(ImportResult(playlist, importedSongCount))
        } catch (error: CancellationException) {
            val partial = resumablePlaylist
            if (partial != null) throw CancelledImportException(partial, importedSongCount, error, pendingCreation)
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
                        pendingCreation = pendingCreation,
                    )
                } else {
                    error
                },
            )
        } finally {
            // Earlier batches stay committed even if a later batch fails or the import is cancelled.
            val saved = resumablePlaylist
            if (saved != null && (importedSongCount > 0 || remoteBatchChanged) && (saved.isLocal || recovery != null)) {
                val key = if (saved.isLocal) saved.id else saved.browseId
                if (key != null) withContext(NonCancellable) { PlaylistChanges.notifyChanged(key) }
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
            lookup = limiters::lookupRecording,
            search = limiters::searchRecordings,
        )

    private suspend fun remoteSongCounts(
        playlistId: String,
        tokens: MutableMap<String, String>? = null,
    ): Map<String, Int> {
        tokens?.clear()
        val counts = mutableMapOf<String, Int>()
        repository.getPlaylistPages(playlistId, applyContentFilters = false).collect { page ->
            check(!page.isOffline)
            page.sections.playlistSongOccurrences().forEach { song ->
                counts[song.id] = counts.getOrElse(song.id) { 0 } + 1
                song.playlistSetVideoId?.let { tokens?.put(it, song.id) }
            }
        }
        return counts
    }

    private suspend fun addRemoteSong(
        playlistId: String,
        songId: String,
        occurrence: Int,
        session: PlaybackTrackingSession,
    ): Result<String?> {
        var failure = repository.addPlaylistOccurrence(playlistId, songId, session = session)
        repeat(REMOTE_ADD_RETRIES) { attempt ->
            if (failure.isSuccess) return failure
            val remoteCounts =
                try {
                    Result.success(remoteSongCounts(playlistId))
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Result.failure(error)
                }
            if ((remoteCounts.getOrNull()?.get(songId) ?: 0) >= occurrence) return Result.success(null)
            if (!shouldRetryRemoteAdd(attempt, remoteCounts.isSuccess)) return failure
            delay((REMOTE_ADD_RETRY_DELAY_MILLIS * (attempt + 1)).milliseconds)
            failure = repository.addPlaylistOccurrence(playlistId, songId, session = session)
        }
        return failure
    }

    internal suspend fun persistSong(
        playlist: PlaylistEntity,
        song: SongItem,
        nextPosition: Int? = null,
        occurrence: Int,
        setVideoId: String? = null,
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
                setVideoId = setVideoId,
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

    class PendingCreation internal constructor(
        internal val playlist: PlaylistEntity,
        internal val session: PlaybackTrackingSession,
    )

    class CancelledImportException(
        val playlist: PlaylistEntity,
        val importedSongCount: Int,
        override val cause: CancellationException,
        internal val pendingCreation: PendingCreation? = null,
    ) : CancellationException("Playlist import cancelled")

    class IncompleteImportException(
        val playlist: PlaylistEntity,
        val importedSongCount: Int,
        val failedSongCount: Int,
        cause: Throwable?,
        internal val pendingCreation: PendingCreation? = null,
    ) : Exception(cause?.message, cause)

    class ImportRecovery(
        val onRemoteCreateStarted: () -> Unit,
        val onRemotePlaylistStored: () -> Unit,
        val onRemoteAddFailed: (Int) -> Unit,
        val knownReceipt: (Int) -> String? = { null },
        val onRemoteAdded: (Int, String) -> Unit = { _, _ -> },
        val onFavoriteStored: (String) -> Unit,
        val onPlaylistCreated: suspend (PlaylistEntity) -> Unit,
    )

    @Serializable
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
        private const val REMOTE_ADD_RETRIES = 2
        private const val REMOTE_ADD_RETRY_DELAY_MILLIS = 500L

        internal fun shouldRetryRemoteAdd(
            attempt: Int,
            verificationSucceeded: Boolean,
        ): Boolean = verificationSucceeded && attempt < REMOTE_ADD_RETRIES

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
