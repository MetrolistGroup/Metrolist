package com.metrolist.shared.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.albumLastPlayTimes
import com.metrolist.shared.db.lastPlayTimes
import com.metrolist.shared.db.playlistLastPlayTimes
import com.metrolist.shared.db.visiblePlayCounts
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.PlaylistSongSort
import com.metrolist.shared.model.SongItem
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

internal data class SongDisplayMetadata(
    val canonicalTitle: String,
    val canonicalArtists: List<ArtistTiny>,
    val customTitle: String?,
    val customArtist: String?,
    val replacedCanonicalTitle: String? = null,
    val replacedCanonicalArtists: List<ArtistTiny>? = null,
)

object SongMetadataState {
    private data class MetadataSnapshot(
        val loaded: Boolean = false,
        val values: Map<String, SongDisplayMetadata> = emptyMap(),
        val durations: Map<String, Long> = emptyMap(),
        val librarySongIds: Set<String> = emptySet(),
    )

    private val mutableSnapshot = MutableStateFlow(MetadataSnapshot())
    private val snapshot: StateFlow<MetadataSnapshot> = mutableSnapshot.asStateFlow()
    private var snapshotState by mutableStateOf(MetadataSnapshot())
    private val boundDatabase = MutableStateFlow<MusicDatabase?>(null)

    private fun publishSnapshot(value: MetadataSnapshot) {
        mutableSnapshot.value = value
        Snapshot.withMutableSnapshot { snapshotState = value }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun playbackChanges(query: MusicDatabase.() -> Flow<Map<String, Long>>) =
        boundDatabase
            .transformLatest<MusicDatabase?, Map<String, Long>?> { database ->
                emit(null)
                if (database != null) emitAll(database.query())
            }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    private val listeningTimes =
        playbackChanges {
            dao().songPlayTimes().distinctUntilChanged().map { rows -> rows.associate { it.id to it.totalPlayTime } }
        }
    private val playCounts = playbackChanges { visiblePlayCounts() }
    private val lastUsed = playbackChanges { lastPlayTimes() }

    private fun playbackFlow(sort: PlaylistSongSort?) =
        when (sort) {
            PlaylistSongSort.LISTENING_TIME -> listeningTimes
            PlaylistSongSort.MOST_PLAYED -> playCounts
            PlaylistSongSort.LAST_USED -> lastUsed
            else -> null
        }

    // Null means the first query is pending. An empty map is a complete result.
    @Composable
    fun playbackValues(sort: PlaylistSongSort?): Map<String, Long>? {
        val flow = playbackFlow(sort) ?: return emptyMap()
        return key(flow) { flow.collectAsState(initial = null).value }
    }

    suspend fun playbackValuesSnapshot(sort: PlaylistSongSort): Map<String, Long> = playbackFlow(sort)?.filterNotNull()?.first().orEmpty()

    private val albumPlays = playbackChanges { albumLastPlayTimes() }
    private val playlistPlays = playbackChanges { playlistLastPlayTimes() }

    @Composable
    fun albumLastPlays(): Map<String, Long>? = albumPlays.collectAsState(initial = null).value

    @Composable
    fun playlistLastPlays(): Map<String, Long>? = playlistPlays.collectAsState(initial = null).value

    private val snapshotLock = SynchronizedObject()
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()
    private var database: MusicDatabase? = null
    private var collectionJob: Job? = null
    private var bindingGeneration = 0L

    fun bind(
        database: MusicDatabase,
        scope: CoroutineScope,
    ) {
        if (this.database === database && collectionJob?.isActive == true) return
        collectionJob?.cancel()
        val generation =
            synchronized(snapshotLock) {
                this.database = database
                publishSnapshot(MetadataSnapshot())
                boundDatabase.value = database
                ++bindingGeneration
            }
        collectionJob =
            // Desktop's application scope runs on Main; building these maps for a large library must not.
            scope.launch(Dispatchers.Default) {
                database
                    .dao()
                    .songMetadataValues()
                    .map { rows ->
                        val metadata = rows.filter { it.customTitle != null || it.customArtist != null }.groupBy { it.id }
                        val durations = hashMapOf<String, Long>()
                        val librarySongIds = hashSetOf<String>()
                        for (row in rows) {
                            if (row.duration > 0L) durations[row.id] = row.duration
                            if (row.inLibrary) librarySongIds.add(row.id)
                        }
                        MetadataSnapshot(
                            loaded = true,
                            values =
                                metadata.mapValues { (_, artists) ->
                                    val song = artists.first()
                                    SongDisplayMetadata(
                                        canonicalTitle = checkNotNull(song.title),
                                        canonicalArtists =
                                            artists.mapNotNull { artist ->
                                                artist.artistName?.let { name ->
                                                    ArtistTiny(
                                                        artist.artistId.takeUnless { artist.artistIsLocal == true },
                                                        name,
                                                        artist.artistThumbnail,
                                                    )
                                                }
                                            },
                                        customTitle = song.customTitle,
                                        customArtist = song.customArtist,
                                    )
                                },
                            durations = durations,
                            librarySongIds = librarySongIds,
                        )
                    }.distinctUntilChanged()
                    .collect { collected ->
                        synchronized(snapshotLock) {
                            if (generation != bindingGeneration || this@SongMetadataState.database !== database) return@synchronized
                            val reset =
                                snapshot.value.values.mapValues { (_, value) ->
                                    value.copy(customTitle = null, customArtist = null)
                                }
                            val updated = collected.copy(values = reset + collected.values)
                            if (snapshot.value != updated) {
                                publishSnapshot(updated)
                                _revision.value++
                            }
                        }
                    }
            }
        collectionJob?.invokeOnCompletion {
            synchronized(snapshotLock) {
                if (generation == bindingGeneration && this.database === database) {
                    this.database = null
                    publishSnapshot(MetadataSnapshot())
                    boundDatabase.value = null
                    _revision.value++
                }
            }
        }
    }

    fun publish(
        database: MusicDatabase,
        song: SongItem,
        replacedSong: SongItem? = null,
    ) {
        synchronized(snapshotLock) {
            if (this.database !== database) return@synchronized
            val previous =
                snapshot.value.values[song.id]
                    ?: replacedSong?.embeddedMetadata(replacedSong.customTitle, replacedSong.customArtist)
            val metadata = song.embeddedMetadata(song.customTitle, song.customArtist)
            val published =
                if (metadata.customTitle == null && metadata.customArtist == null && previous != null) {
                    val canonicalChanged =
                        previous.canonicalTitle != metadata.canonicalTitle ||
                            previous.canonicalArtists != metadata.canonicalArtists
                    metadata.copy(
                        replacedCanonicalTitle = if (canonicalChanged) previous.canonicalTitle else previous.replacedCanonicalTitle,
                        replacedCanonicalArtists = if (canonicalChanged) previous.canonicalArtists else previous.replacedCanonicalArtists,
                    )
                } else {
                    metadata
                }
            val next = mutableSnapshot.value.let { it.copy(values = it.values + (song.id to published)) }
            publishSnapshot(next)
            _revision.value++
        }
    }

    @Composable
    fun displayed(song: SongItem): SongItem =
        remember(song) {
            derivedStateOf { apply(song, snapshotState) }
        }.value

    fun apply(song: SongItem): SongItem = apply(song, synchronized(snapshotLock) { snapshot.value })

    private fun apply(
        song: SongItem,
        current: MetadataSnapshot,
    ): SongItem {
        val metadata =
            current.values[song.id]
                ?: song.embeddedMetadata(
                    customTitle = song.customTitle.takeUnless { current.loaded },
                    customArtist = song.customArtist.takeUnless { current.loaded },
                )
        val displayed = song.withStoredMetadata(metadata)
        val duration = song.duration?.takeIf { it > 0L } ?: current.durations[song.id]
        return if (displayed.duration == duration) displayed else displayed.copy(duration = duration)
    }

    @Composable
    fun isInLibraryAsState(song: SongItem): Boolean =
        remember(song.id, song.libraryRemoveToken) {
            derivedStateOf { isInLibrary(song, snapshotState) }
        }.value

    fun isInLibrary(song: SongItem): Boolean = isInLibrary(song, synchronized(snapshotLock) { snapshot.value })

    private fun isInLibrary(
        song: SongItem,
        current: MetadataSnapshot,
    ): Boolean {
        // History and playlist caching create rows without inLibrary, so only a saved row adds to the remote token.
        return song.id in current.librarySongIds || song.libraryRemoveToken != null
    }
}

private fun SongItem.embeddedMetadata(
    customTitle: String?,
    customArtist: String?,
): SongDisplayMetadata =
    SongDisplayMetadata(
        canonicalTitle = canonicalTitle ?: title,
        canonicalArtists = canonicalArtists ?: artists,
        customTitle = customTitle,
        customArtist = customArtist,
    )

internal fun SongItem.withStoredMetadata(metadata: SongDisplayMetadata): SongItem {
    if (metadata.customTitle == null && metadata.customArtist == null) {
        val incoming = embeddedMetadata(customTitle = null, customArtist = null)
        val isReplacedPayload =
            incoming.canonicalTitle == metadata.replacedCanonicalTitle &&
                incoming.canonicalArtists == metadata.replacedCanonicalArtists
        if (!isReplacedPayload) return withCustomMetadata(incoming)
    }
    return withCustomMetadata(metadata)
}

// Older library and queue entries can still contain a separator as a credit.
private fun List<ArtistTiny>.withoutArtistSeparators(): List<ArtistTiny> {
    fun isSeparator(artist: ArtistTiny) = artist.name.trim() == "&"
    return if (size > 1 && any(::isSeparator)) filterNot(::isSeparator) else this
}

internal fun SongItem.withCustomMetadata(metadata: SongDisplayMetadata): SongItem {
    val artistName = metadata.customArtist?.takeIf(String::isNotBlank)
    val title = metadata.customTitle?.takeIf(String::isNotBlank) ?: metadata.canonicalTitle
    val artists =
        artistName?.let { name ->
            listOf(metadata.canonicalArtists.firstOrNull()?.copy(name = name) ?: ArtistTiny(null, name))
        } ?: metadata.canonicalArtists.withoutArtistSeparators()
    if (this.title == title && this.artists == artists && customTitle == metadata.customTitle &&
        customArtist == metadata.customArtist && canonicalTitle == metadata.canonicalTitle &&
        canonicalArtists == metadata.canonicalArtists
    ) {
        return this
    }
    return copy(
        title = title,
        artists = artists,
        customTitle = metadata.customTitle,
        customArtist = metadata.customArtist,
        canonicalTitle = metadata.canonicalTitle,
        canonicalArtists = metadata.canonicalArtists,
    )
}
