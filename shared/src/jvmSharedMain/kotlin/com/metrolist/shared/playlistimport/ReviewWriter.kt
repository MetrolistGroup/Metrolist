package com.metrolist.shared.playlistimport

import com.metrolist.shared.api.PlaylistCreationRejectedException
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.api.playlistSongOccurrences
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.PlaylistSongMap
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.PlaylistChanges
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import com.metrolist.shared.playlistimport.PlaylistImportManager.ImportRecovery
import com.metrolist.shared.playlistimport.PlaylistImportManager.Resolution
import com.metrolist.shared.playlistimport.PlaylistImportManager.TrackResolution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.UUID

class ReviewWriter(
    private val database: MusicDatabase,
    private val repository: YouTubeRepository,
    file: File,
) {
    private val store = PendingImportReviewStore(file)
    private val manager = PlaylistImportManager(database, repository)

    suspend fun pending(): List<ReviewPlaylist> =
        store.locked {
            val reviews = read()
            var changed = false
            val pending = mutableListOf<ReviewPlaylist>()
            val account = reviewAccount()
            val provisional = provisionalReviewKeys()
            for (stored in reviews.values.toList()) {
                var item = stored
                if (item.account != account) {
                    if (item.account !in provisional) continue
                    item = item.copy(account = account)
                    reviews.replaceOrRemove(item)
                    changed = true
                }
                var current = item.playlistId?.let { database.dao().findPlaylistEntity(it) }
                if (item.creatingRemote && item.browseId != null && current == null) {
                    try {
                        current = recoverCreatedPlaylist(item)
                        item = item.copy(playlistId = current.id, browseId = current.browseId, creatingRemote = false)
                        reviews.replaceOrRemove(item)
                        changed = true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        pending += item.forReview(null).copy(blocked = true)
                        continue
                    }
                }
                // A cancelled first transaction can leave a journaled ID without a local playlist.
                // Only retry creation for a new destination, never for a deleted existing playlist.
                if (item.creatingLocal && current == null) {
                    val retry = item.copy(playlistId = null, writing = false, creatingLocal = false)
                    reviews.replaceOrRemove(retry)
                    pending += retry.forReview(null)
                    changed = true
                    continue
                }
                if (!item.remote && !item.favorites && item.saved.isNotEmpty() && item.destination(current) != null) {
                    val checked = item.checkLocalProgress(localRows(item))
                    if (checked !== item) {
                        item = checked
                        reviews.replaceOrRemove(item)
                        changed = true
                    }
                }
                val playlist = item.forReview(current)
                if (playlist.blocked || !item.writing) {
                    pending += playlist
                    continue
                }

                // The process may have died after a remote add but before its local row was committed.
                // Reconcile only, never send a network mutation while loading pending reviews.
                val remaining =
                    try {
                        val local = localRows(item)
                        val remote = if (item.remote) loadRemote(item) else null
                        val recovered = reconcile(item, local, remote, false)
                        when {
                            item.remote && item.saved.isNotEmpty() -> {
                                // A crash can occur after the remote add but before its local mapping. Keep
                                // the original baseline and wait for confirmation before any remote move.
                                item.copy(
                                    writing = false,
                                    revision = UUID.randomUUID().toString(),
                                    placing = (recovered.saved.drop(item.saved.size) + item.placing).distinctBy { it.index },
                                    remoteReceipts = item.remoteReceipts + recovered.remoteReceipts,
                                )
                            }

                            item.saved.isEmpty() || recovered.saved.size == item.saved.size -> {
                                recovered
                            }

                            else -> {
                                val inserted =
                                    recovered.saved
                                        .drop(item.saved.size)
                                        .mapNotNull { it.mappingId }
                                        .toSet()
                                val before = local.filter { row -> item.beforeMappings?.contains(row.id) ?: (row.id !in inserted) }
                                if (restorePlacement(database, repository, item, recovered.saved, before, local, null, null) !=
                                    ReviewPlacement.RETRY
                                ) {
                                    recovered
                                } else {
                                    item.copy(writing = false, revision = UUID.randomUUID().toString())
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        pending += playlist.copy(blocked = true)
                        continue
                    }
                changed = true
                reviews.replaceOrRemove(remaining)
                if (remaining.songs.isNotEmpty()) pending += remaining.forReview(current)
            }
            check(account == reviewAccount())
            if (changed) write(reviews)
            pending
        }

    /** Persist every confirmed group before writing the first one. A stale review cannot overwrite a newer one. */
    suspend fun stageBatch(
        playlists: List<ReviewPlaylist>,
        choices: List<List<ReviewChoice>>,
    ): List<ReviewPlaylist> =
        store.locked {
            require(playlists.size == choices.size)
            val reviews = read()
            val account = reviewAccount()
            val provisional = provisionalReviewKeys()
            val staged =
                playlists.mapIndexed { i, playlist ->
                    val decisions = choices[i]
                    if (playlist.blocked || playlist.tracks.isEmpty()) return@mapIndexed playlist
                    require(playlist.tracks.size == decisions.size)
                    check(playlist.account == account || playlist.account in provisional)
                    val old = playlist.pendingId?.let { reviews.getValue(it) }
                    check(old?.revision == playlist.revision)
                    if (old != null) {
                        check(old.account == account || old.account in provisional)
                        if (old.writing) {
                            check(old.creationUncertain && playlist.creationUncertain)
                            when (val target = playlist.destination) {
                                Destination.NewSynced -> {
                                    Unit
                                }

                                is Destination.EXISTING -> {
                                    val verified = database.dao().findPlaylistEntity(target.playlist.id)
                                    check(
                                        verified != null && verified.isEditable && !verified.isLocal &&
                                            verified.id == target.playlist.id && !verified.browseId.isNullOrBlank() &&
                                            verified.browseId == target.playlist.browseId,
                                    )
                                }

                                else -> {
                                    error("Invalid recovery destination")
                                }
                            }
                        }
                    }
                    val committed = old?.placing.orEmpty().associateBy { it.index }
                    val songs =
                        playlist.tracks.mapIndexedNotNull { index, track ->
                            val choice = decisions[index]
                            if (choice.skipped) return@mapIndexedNotNull null
                            val position = old?.songs?.get(index)?.index ?: index
                            if (position in committed || old?.remoteReceipts?.containsKey(position) == true) {
                                check(choice.selectedId == old?.songs?.get(index)?.selectedId)
                            }
                            // Link imports may include temporary or signed URLs. Persist metadata and local paths only.
                            val source =
                                if (track.isResolvedLocalReference) {
                                    track
                                } else {
                                    track.copy(
                                        directReference = null,
                                        searchAllowed = track.canSearchByMetadata,
                                        title = if (track.titleIsReference) track.videoId.orEmpty() else track.title,
                                        customTitle = track.reviewTitle(),
                                    )
                                }
                            val label =
                                choice.song?.takeUnless { it.isLocal }?.let { song ->
                                    listOf(
                                        song.canonicalTitle ?: song.title,
                                        song.artists.joinToString { it.name },
                                        song.album?.name.orEmpty(),
                                    ).filter(String::isNotBlank)
                                        .joinToString(" · ")
                                } ?: old
                                    ?.songs
                                    ?.get(index)
                                    ?.takeIf { it.selectedId == choice.selectedId }
                                    ?.selectedLabel
                            PendingSong(position, source, choice.selectedId, attempted = choice.song != null, selectedLabel = label)
                        }
                    val existing = (playlist.destination as? Destination.EXISTING)?.playlist
                    val retained = songs.mapTo(mutableSetOf()) { it.index }
                    val (placing, acceptedMoves) = committed.values.partition { it.index in retained }
                    // Skip accepts the current position. A skipped batch may never reach save().
                    val accepted =
                        if (old == null || old.remoteReceipts.isEmpty()) {
                            acceptedMoves
                        } else {
                            val skipped =
                                old.songs.filter {
                                    it.index !in retained && it.index !in committed &&
                                        it.index in old.remoteReceipts
                                }
                            acceptedMoves + acceptRemoteCopies(old.copy(account = account), skipped)
                        }
                    val snapshot =
                        PendingImport(
                            id = old?.id ?: UUID.randomUUID().toString(),
                            revision = UUID.randomUUID().toString(),
                            name = playlist.name,
                            account = account,
                            provider = playlist.provider,
                            favorites = playlist.destination == Destination.Favorites,
                            remote = playlist.destination.isRemote,
                            playlistId = existing?.id,
                            browseId = existing?.browseId,
                            songs = songs,
                            saved = old?.saved.orEmpty() + accepted,
                            beforeMappings = old?.beforeMappings?.plus(accepted.mapNotNull { it.mappingId }),
                            beforeRemote = old?.beforeRemote?.plus(accepted.mapNotNull { it.setVideoId }),
                            placing = placing,
                            remoteReceipts = old?.remoteReceipts.orEmpty().filterKeys { it in retained },
                            sourceYouTubePlaylistId =
                                playlist.sourceYouTubePlaylistId?.takeIf {
                                    old?.saved.isNullOrEmpty() && songs.size == playlist.tracks.size &&
                                        songs.all { row -> row.attempted && row.selectedId == row.source.videoId }
                                },
                        )
                    reviews.replaceOrRemove(snapshot)
                    playlist.copy(pendingId = snapshot.id, revision = snapshot.revision, account = account, creationUncertain = false)
                }
            check(account == reviewAccount())
            write(reviews)
            staged
        }

    suspend fun save(
        playlist: ReviewPlaylist,
        choices: List<ReviewChoice>,
        onProgress: (Int, Int, SongItem?) -> Unit = { _, _, _ -> },
    ): ReviewOutcome {
        var imported = 0
        val included = choices.count { !it.skipped }
        var pending = included
        return try {
            store.locked {
                val session = repository.playbackTrackingSession()
                val account = reviewAccount()
                check(!playlist.blocked && isCurrentReviewAccount(playlist.account))
                val selected =
                    choices.mapIndexedNotNull { index, choice ->
                        if (choice.skipped) return@mapIndexedNotNull null
                        choice.song?.let { TrackResolution.Matched(playlist.tracks[index], it.withSourceTitle(playlist.tracks[index])) }
                    }
                if (selected.isEmpty()) return@locked ReviewOutcome(0, choices.count { !it.skipped })
                val reviews = read()
                var snapshot = reviews.getValue(checkNotNull(playlist.pendingId))
                check(snapshot.revision == playlist.revision && !snapshot.writing && isCurrentReviewAccount(snapshot.account))
                snapshot = snapshot.copy(account = account)
                check(snapshot.songs.map { it.selectedId } == choices.filterNot { it.skipped }.map { it.selectedId })
                val current = snapshot.playlistId?.let { database.dao().findPlaylistEntity(it) }
                val destination = checkNotNull(snapshot.destination(current))
                if (playlist.name.isBlank()) throw ImportException(ImportErrorKey.EmptyInput)
                if (snapshot.remote && selected.any { it.song.isLocal }) {
                    throw ImportException(ImportErrorKey.LocalFilesRequireLocalPlaylist)
                }
                if (snapshot.remote) check(repository.canManagePlaylists())
                val restoring = snapshot.saved.isNotEmpty() && !snapshot.favorites
                val before =
                    if (restoring) {
                        val earlier = snapshot.beforeMappings
                        val outstanding = snapshot.placing.mapNotNullTo(mutableSetOf()) { it.mappingId }
                        localRows(snapshot).filter { earlier?.contains(it.id) ?: (it.id !in outstanding) }
                    } else {
                        emptyList()
                    }
                val serverBefore =
                    if (restoring && snapshot.remote) {
                        // A remote-only add awaiting a local retry is part of this batch, not an anchor.
                        val outstanding = snapshot.placing.mapNotNullTo(mutableSetOf()) { it.setVideoId } + snapshot.remoteReceipts.values
                        loadRemote(snapshot).filter { song ->
                            snapshot.beforeRemote?.contains(song.playlistSetVideoId) ?: (song.playlistSetVideoId !in outstanding)
                        }
                    } else {
                        null
                    }
                if (restoring) {
                    snapshot =
                        snapshot.copy(
                            beforeMappings = snapshot.beforeMappings ?: before.mapTo(mutableSetOf()) { it.id },
                            beforeRemote = snapshot.beforeRemote ?: serverBefore?.mapNotNullTo(mutableSetOf()) { it.playlistSetVideoId },
                        )
                }
                check(account == reviewAccount())

                fun checkpoint(next: PendingImport) {
                    snapshot = next
                    reviews.replaceOrRemove(next)
                    write(reviews)
                }

                // A session check may fail before any create request. Only journal an uncertain create at dispatch.
                if (destination != Destination.NewSynced) {
                    checkpoint(snapshot.copy(writing = true, creatingLocal = destination == Destination.NewLocal))
                }
                val committedFavorites = mutableSetOf<String>()
                val receipts = snapshot.remoteReceipts.toMutableMap()
                val positions = snapshot.songs.filter { it.attempted }.map { it.index }
                val recovery =
                    ImportRecovery(
                        onFavoriteStored = { committedFavorites.add(it) },
                        onRemoteAddFailed = { index ->
                            checkpoint(snapshot.copy(failedIndices = snapshot.failedIndices + positions[index]))
                        },
                        knownReceipt = { index -> snapshot.remoteReceipts[positions[index]] },
                        onRemoteAdded = { index, receipt ->
                            receipts[positions[index]] = receipt
                            // Deferred moves need durable identity before the local transaction starts.
                            if (restoring) checkpoint(snapshot.copy(remoteReceipts = receipts.toMap()))
                        },
                        onRemoteCreateStarted = {
                            checkpoint(snapshot.copy(writing = true, creatingRemote = true))
                            try {
                                repository.checkPlaylistSession(session)
                                check(account == reviewAccount())
                            } catch (failure: Exception) {
                                checkpoint(snapshot.copy(writing = false, creatingRemote = false))
                                throw failure
                            }
                        },
                        onRemotePlaylistStored = { checkpoint(snapshot.copy(creatingRemote = false)) },
                    ) { created ->
                        checkpoint(snapshot.copy(playlistId = created.id, browseId = created.browseId))
                    }
                val result =
                    manager.importResolvedTracks(
                        name = playlist.name,
                        resolution = Resolution(selected, session),
                        destination = destination,
                        provider = playlist.provider,
                        // A full reviewed source can use explicit batches of the approved video IDs.
                        sourceYouTubePlaylistId = snapshot.sourceYouTubePlaylistId,
                        coverUrl = playlist.coverUrl,
                        recovery = recovery,
                        completedOccurrences = snapshot.saved.groupingBy { it.songId }.eachCount(),
                        onProgress = { count, total, song ->
                            imported = count
                            pending = (included - count).coerceAtLeast(0)
                            onProgress(count, total, song)
                        },
                    )
                imported =
                    result.getOrNull()?.importedSongCount
                        ?: (result.exceptionOrNull() as? PlaylistImportManager.IncompleteImportException)?.importedSongCount ?: imported
                pending = (included - imported).coerceAtLeast(0)
                if (snapshot.remote && snapshot.playlistId == null) {
                    if (result.exceptionOrNull() is PlaylistCreationRejectedException) {
                        checkpoint(snapshot.copy(writing = false, creatingRemote = false))
                    }
                    // An ambiguous response stays blocked. Never guess by title or send another create.
                    return@locked ReviewOutcome(imported, snapshot.songs.size, result.exceptionOrNull())
                }
                if (snapshot.creatingRemote && result.isFailure) {
                    return@locked ReviewOutcome(imported, pending, result.exceptionOrNull())
                }
                if (snapshot.creatingLocal && result.isFailure &&
                    snapshot.playlistId?.let { database.dao().findPlaylistEntity(it) } == null
                ) {
                    checkpoint(snapshot.copy(playlistId = null, writing = false, creatingLocal = false))
                    return@locked ReviewOutcome(imported, snapshot.songs.size, result.exceptionOrNull())
                }
                if (result.isSuccess && !restoring && selected.size == snapshot.songs.size) {
                    pending = 0
                    checkpoint(snapshot.copy(songs = emptyList()))
                    return@locked ReviewOutcome(imported, 0)
                }
                snapshot = snapshot.copy(remoteReceipts = receipts)
                val after = localRows(snapshot)
                val serverAfter =
                    if (snapshot.remote) {
                        try {
                            loadRemote(snapshot)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // A failed post-write read cannot invalidate acknowledged additions.
                            if (result.isFailure) return@locked ReviewOutcome(imported, pending, e)
                            null
                        }
                    } else {
                        null
                    }
                repository.checkPlaylistSession(session)
                check(account == reviewAccount())
                val remaining = reconcile(snapshot, after, serverAfter, result.isSuccess, committedFavorites)
                pending = remaining.songs.size
                var keptPosition = false
                if (restoring && remaining.saved.size > snapshot.saved.size) {
                    // Persist source-to-occurrence identity before any move changes the order.
                    checkpoint(snapshot.copy(placing = remaining.saved.drop(snapshot.saved.size)))
                    val placement =
                        restorePlacement(
                            database,
                            repository,
                            snapshot,
                            remaining.saved,
                            before,
                            localRows(snapshot),
                            serverBefore,
                            serverAfter,
                            session,
                        )
                    keptPosition = placement == ReviewPlacement.KEEP_POSITION
                    if (placement == ReviewPlacement.RETRY) {
                        val retry = snapshot.copy(writing = false, revision = UUID.randomUUID().toString())
                        checkpoint(retry)
                        return@locked ReviewOutcome(imported, retry.songs.size, result.exceptionOrNull(), placementFailed = true)
                    }
                }
                checkpoint(remaining)
                ReviewOutcome(imported, pending, result.exceptionOrNull(), placementFailed = keptPosition)
            }
        } catch (e: CancellationException) {
            if (e is PlaylistImportManager.CancelledImportException) throw e
            currentCoroutineContext().ensureActive()
            ReviewOutcome(imported, pending, e)
        } catch (e: Exception) {
            ReviewOutcome(imported, pending, e)
        }
    }

    private suspend fun acceptRemoteCopies(
        item: PendingImport,
        skipped: List<PendingSong>,
    ): List<SavedOccurrence> {
        if (skipped.isEmpty()) return emptyList()
        val playlistId = checkNotNull(item.playlistId)
        val session = repository.playbackTrackingSession()
        val remote = loadRemote(item)
        val byToken = skipped.associateBy { item.remoteReceipts.getValue(it.index) }
        check(byToken.size == skipped.size)
        val confirmed =
            remote
                .mapNotNull { song ->
                    val token = song.playlistSetVideoId?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                    val row = byToken[token]?.takeIf { it.selectedId == song.id } ?: return@mapNotNull null
                    token to song.withSourceTitle(row.source)
                }.toMap()
        // A deleted copy no longer counts. Missing identities, however, require another read.
        val unidentified = remote.filter { it.playlistSetVideoId.isNullOrBlank() }.mapTo(mutableSetOf()) { it.id }
        check(byToken.none { (token, row) -> token !in confirmed && row.selectedId in unidentified })
        if (confirmed.isEmpty()) return emptyList()
        val accepted =
            database.withDatabaseTransaction {
                repository.checkPlaylistSession(session)
                check(item.account == reviewAccount())
                val dao = database.dao()
                val destination = checkNotNull(item.destination(dao.findPlaylistEntity(playlistId)) as? Destination.EXISTING)
                val local = localRows(item)
                val known = reconcileCopyIds(item, local, remote, confirmed.values.mapTo(mutableSetOf()) { it.id })
                val counts = local.groupingBy { it.songId }.eachCount().toMutableMap()
                val remoteCounts = remote.groupingBy { it.id }.eachCount()
                val reserved = (item.saved + item.placing).mapNotNullTo(mutableSetOf()) { it.mappingId }
                val inserted = mutableSetOf<String>()
                for ((token, song) in confirmed) {
                    val count = counts[song.id] ?: 0
                    if (token !in known) {
                        check(count < remoteCounts.getValue(song.id))
                        counts[song.id] = count + 1
                        inserted += token
                    }
                    manager.persistSong(destination.playlist, song, occurrence = counts.getValue(song.id), setVideoId = token)
                }
                val mappings = localRows(item).associateBy { it.setVideoId }
                // New copies are appended in server order. Only move those with a known successor.
                var successor: Int? = null
                for (song in remote.asReversed()) {
                    val token = song.playlistSetVideoId?.takeIf(String::isNotBlank) ?: continue
                    val mapping = mappings[token] ?: continue
                    if (mapping.songId != song.id || mapping.pendingAccountKey != null) continue
                    if (token in inserted) {
                        dao.moveMappingBefore(playlistId, mapping.id, successor ?: continue)
                    }
                    successor = mapping.id
                }
                repository.checkPlaylistSession(session)
                check(item.account == reviewAccount())
                confirmed.map { (token, song) ->
                    val row = byToken.getValue(token)
                    val mapping = mappings.getValue(token)
                    check(mapping.songId == song.id && mapping.pendingAccountKey == null && mapping.id !in reserved)
                    SavedOccurrence(row.index, song.id, mapping.id, token, row.source)
                }
            }
        PlaylistChanges.notifyChanged(checkNotNull(item.browseId))
        return accepted
    }

    // As in playlist sync, match known identities first, then pair the remaining copies of
    // each recording in playlist order only when both sides have the same number of them.
    private suspend fun reconcileCopyIds(
        item: PendingImport,
        local: List<PlaylistSongMap>,
        remote: List<SongItem>,
        songIds: Set<String>,
    ): Set<String> {
        val known = local.mapNotNullTo(mutableSetOf()) { it.setVideoId }
        val reserved = item.saved + item.placing
        val reservedMappings = reserved.mapNotNullTo(mutableSetOf()) { it.mappingId }
        val claimed = known + reserved.mapNotNull { it.setVideoId }
        val available =
            remote.filter { it.id in songIds && it.playlistSetVideoId !in claimed }.groupBy { it.id }
        val unidentified =
            local
                .filter {
                    it.songId in songIds && it.setVideoId.isNullOrBlank() && it.pendingAccountKey == null && it.id !in reservedMappings
                }.groupBy { it.songId }
        for ((id, rows) in unidentified) {
            val songs = available[id] ?: continue
            if (rows.size != songs.size) continue
            rows.forEachIndexed { index, row ->
                val token = songs[index].playlistSetVideoId?.takeIf(String::isNotBlank) ?: return@forEachIndexed
                check(known.add(token))
                database.dao().recordImportedOccurrence(row.playlistId, row.id, id, token)
            }
        }
        return known
    }

    private suspend fun reconcile(
        item: PendingImport,
        local: List<PlaylistSongMap>,
        server: List<SongItem>?,
        success: Boolean,
        committedFavorites: Set<String> = emptySet(),
    ): PendingImport {
        val needsTitle =
            if (success || item.favorites) {
                emptyList()
            } else {
                item.songs.mapNotNull { row ->
                    row.selectedId?.takeIf { row.attempted && row.source.reviewTitle() != null }
                }
            }
        // Existing membership predates this import. A missing title still needs its own transaction.
        val titled =
            database
                .dao()
                .getSongsByIds(
                    needsTitle,
                ).associate { it.id to it.song.customTitle }
        val reconciled = item.reconcileRows(local, server, success, committedFavorites, titled)
        if (item.remote && server != null) {
            val mappings = local.associateBy { it.id }
            val updates =
                reconciled.saved.drop(item.saved.size).filter { row ->
                    row.setVideoId != null && row.mappingId != null && mappings[row.mappingId]?.setVideoId.isNullOrBlank()
                }
            if (updates.isNotEmpty()) {
                database.withDatabaseTransaction {
                    check(item.account == reviewAccount())
                    for (row in updates) {
                        database.dao().recordImportedOccurrence(
                            checkNotNull(item.playlistId),
                            checkNotNull(row.mappingId),
                            row.songId,
                            checkNotNull(row.setVideoId),
                        )
                    }
                }
            }
        }
        return reconciled
    }

    private suspend fun recoverCreatedPlaylist(item: PendingImport): PlaylistEntity {
        val id = checkNotNull(item.playlistId)
        val browseId = checkNotNull(item.browseId)
        val songs = loadRemote(item)
        return database.withDatabaseTransaction {
            check(item.account == reviewAccount())
            val dao = database.dao()
            val existing = dao.findPlaylistEntity(browseId)
            if (existing != null) {
                check(!existing.isLocal && existing.isEditable && existing.browseId?.removePrefix("VL") == browseId.removePrefix("VL"))
                existing
            } else {
                check(dao.findPlaylistEntity(id) == null)
                val playlist =
                    PlaylistEntity(id = id, name = item.name, browseId = browseId, isAutoSync = true, remoteSongCount = songs.size)
                dao.insert(playlist)
                playlist
            }
        }
    }

    private suspend fun localRows(item: PendingImport): List<PlaylistSongMap> =
        item.playlistId?.let { database.dao().playlistSongMaps(it, Int.MIN_VALUE) }.orEmpty()

    private suspend fun loadRemote(item: PendingImport): List<SongItem> {
        check(item.account == reviewAccount() && repository.canManagePlaylists())
        val songs = mutableListOf<SongItem>()
        repository.getPlaylistPages(checkNotNull(item.browseId).removePrefix("VL"), applyContentFilters = false).collect { page ->
            check(!page.isOffline && item.account == reviewAccount())
            songs.addAll(page.sections.playlistSongOccurrences())
        }
        return songs
    }
}

// A database restore can roll back earlier additions without rolling back this journal.
// Reopen missing rows without approving them again, since the user may have removed them.
private fun PendingImport.checkLocalProgress(local: List<PlaylistSongMap>): PendingImport {
    val mappings = local.associate { it.id to it.songId }
    val (present, missing) = saved.partition { it.mappingId != null && mappings[it.mappingId] == it.songId }
    if (missing.isEmpty()) return this
    val reopened =
        missing.map { row ->
            // Older journals have no source metadata. A local URI must never become a video lookup.
            val source = row.source ?: CsvTrack(row.songId, "", UniversalPlaylistParser.extractVideoId(row.songId), searchAllowed = false)
            PendingSong(row.index, source, selectedId = null)
        }
    return copy(revision = UUID.randomUUID().toString(), songs = (songs + reopened).sortedBy { it.index }, saved = present)
}

private fun PendingImport.reconcileRows(
    local: List<PlaylistSongMap>,
    server: List<SongItem>?,
    success: Boolean,
    committedFavorites: Set<String>,
    titled: Map<String, String?>,
): PendingImport {
    val placed = placing.associateBy { it.index }
    val reservedLocal = (saved + placing).mapNotNullTo(mutableSetOf()) { it.mappingId }
    val reservedRemote = (saved + placing).mapNotNullTo(mutableSetOf()) { it.setVideoId }
    val localById = local.filterNot { it.id in reservedLocal || it.setVideoId in reservedRemote }.groupBy { it.songId }
    val localByMapping = local.associateBy { it.id }
    val remoteBySet = server.orEmpty().associateBy { it.playlistSetVideoId }
    val remoteById = server.orEmpty().filterNot { it.playlistSetVideoId in reservedRemote }.groupBy { it.id }
    // A missing acknowledgement may be recovered only from a single new, unclaimed
    // occurrence of this recording. Never choose between simultaneous copies by ordinal.
    val unclaimed =
        if (beforeRemote == null) {
            emptyMap()
        } else {
            val known = reservedRemote + remoteReceipts.values + local.mapNotNull { it.setVideoId }
            server
                .orEmpty()
                .filter { song ->
                    val token = song.playlistSetVideoId
                    !token.isNullOrBlank() && token !in beforeRemote && token !in known
                }.groupBy { it.id }
        }
    val counts = mutableMapOf<String, Int>()
    val completed = saved.toMutableList()
    val outstanding = remoteReceipts.toMutableMap()
    val remaining =
        songs.filter { row ->
            if (!row.attempted || row.index in failedIndices) return@filter true
            val id = row.selectedId ?: return@filter true
            // persistImportedTitle preserves any existing title, even if the source differs.
            if (!success && !favorites && row.source.reviewTitle() != null && titled[id] == null) return@filter true
            val recorded = placed[row.index]?.takeIf { it.songId == id }
            val occurrence = counts[id] ?: 0
            if (recorded == null) counts[id] = occurrence + 1
            val localRow =
                if (recorded != null) {
                    localByMapping[recorded.mappingId]?.takeIf { it.songId == id }
                } else {
                    localById[id]?.getOrNull(occurrence)
                }
            val acknowledged = recorded?.setVideoId ?: remoteReceipts[row.index] ?: localRow?.setVideoId?.takeIf(String::isNotBlank)
            val remoteRow =
                if (acknowledged != null) {
                    remoteBySet[acknowledged]?.takeIf { it.id == id }
                } else {
                    remoteById[id]?.getOrNull(occurrence)
                }
            val present =
                when {
                    success -> true

                    favorites -> id in committedFavorites

                    // A remote-only occurrence still needs its local mapping and any custom title.
                    remote -> remoteRow != null && localRow != null

                    else -> localRow != null
                }
            if (present && !favorites) {
                val remoteId =
                    acknowledged?.takeIf { server == null || remoteRow != null } ?: remoteRow?.playlistSetVideoId?.takeIf { token ->
                        beforeRemote == null || token in beforeRemote || unclaimed[id]?.singleOrNull()?.playlistSetVideoId == token
                    }
                completed += SavedOccurrence(row.index, id, localRow?.id, remoteId, row.source)
            } else if (remote && localRow == null && acknowledged == null) {
                // After a crash the network response may never have reached the journal.
                val candidate = unclaimed[id]?.singleOrNull()
                val token = candidate?.playlistSetVideoId
                if (!token.isNullOrBlank() && remoteRow == candidate) outstanding[row.index] = token
            }
            !present
        }
    val pendingIndices = remaining.mapTo(mutableSetOf()) { it.index }
    return copy(
        revision = UUID.randomUUID().toString(),
        songs = remaining,
        saved = completed,
        writing = false,
        creatingLocal = false,
        creatingRemote = false,
        failedIndices = emptySet(),
        beforeMappings = null,
        beforeRemote = null,
        placing = placing.filter { it.index in pendingIndices },
        remoteReceipts = outstanding.filterKeys { it in pendingIndices },
        sourceYouTubePlaylistId = null,
    )
}

private fun MutableMap<String, PendingImport>.replaceOrRemove(item: PendingImport) {
    if (item.songs.isEmpty()) remove(item.id) else put(item.id, item)
}

private fun CsvTrack.reviewTitle(): String? =
    customTitle?.takeUnless {
        it.isBlank() ||
            UniversalPlaylistParser.isReferenceTitle(it, it == title && canSearchByMetadata)
    }

private fun SongItem.withSourceTitle(source: CsvTrack): SongItem {
    val custom = source.reviewTitle() ?: return this
    return copy(title = custom, customTitle = custom, canonicalTitle = canonicalTitle ?: title)
}
