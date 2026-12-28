package com.metrolist.shared.db

import androidx.compose.runtime.snapshotFlow
import androidx.room3.RoomRawQuery
import androidx.room3.useWriterConnection
import com.metrolist.shared.api.isAlbumBrowseId
import com.metrolist.shared.api.lastfm.LastFmListen
import com.metrolist.shared.db.entities.HistoryStatExclusion
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.model.HistorySortMode
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.model.filterAndSortHistory
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.utils.WHITESPACE_REGEX
import com.metrolist.shared.utils.md5Hex
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Instant

/** A Statistics row. Every list ranks through [rankedByPlays] or [rankedByListeningTime], so equal rows keep one order everywhere. */
interface RankedHistoryStat {
    val playCount: Int
    val playTimeMs: Long
    val lastPlayedAt: Long
    val rankingKey: String
}

// Synced YouTube plays can share a timestamp, so only the key makes the order total.
private val BY_LAST_PLAYED = compareByDescending<RankedHistoryStat> { it.lastPlayedAt }.thenBy { it.rankingKey }

internal fun <T : RankedHistoryStat> List<T>.rankedByPlays(): List<T> =
    sortedWith(compareByDescending<T> { it.playCount }.thenByDescending { it.playTimeMs }.then(BY_LAST_PLAYED))

internal fun <T : RankedHistoryStat> List<T>.rankedByListeningTime(): List<T> =
    sortedWith(compareByDescending<T> { it.playTimeMs }.thenByDescending { it.playCount }.then(BY_LAST_PLAYED))

data class HistoryStatGroup(
    val songId: String,
    val title: String,
    val artists: String,
    val artistNamesJson: String?,
    val album: String?,
    val albumId: String?,
    val thumbnailUrl: String?,
    val hasSnapshot: Boolean,
    override val playCount: Int,
    override val playTimeMs: Long,
    override val lastPlayedAt: Long,
    val lastEventId: Long,
    val duration: Long?,
    val measuredPlayCount: Int = 0,
) : RankedHistoryStat {
    override val rankingKey: String get() = songId
}

/** Last.fm-only rows have no local song to play or open. */
val HistoryStatGroup.isPlayable: Boolean get() = !songId.startsWith("lastfm:")

data class HistoryArtistCredit(
    val songId: String,
    val id: String,
    val name: String,
    val thumbnailUrl: String?,
)

data class HistoryBucket(
    val bucket: String,
    val playCount: Int,
)

data class HistoryPlay(
    val timestamp: Long,
    val playTime: Long,
)

data class HistorySession(
    val startMs: Long,
    val playCount: Int,
    val playTimeMs: Long,
)

data class HistoryArtistStatistic(
    val name: String,
    override val playCount: Int,
    override val playTimeMs: Long,
    val thumbnailUrl: String?,
    val id: String? = null,
    override val lastPlayedAt: Long,
) : RankedHistoryStat {
    override val rankingKey: String get() = id ?: name
}

data class HistoryAlbumStatistic(
    val name: String,
    val artists: String,
    val thumbnailUrl: String?,
    override val playCount: Int,
    override val playTimeMs: Long,
    val id: String? = null,
    val artistNames: List<String> = emptyList(),
    override val lastPlayedAt: Long,
) : RankedHistoryStat {
    override val rankingKey: String get() = id ?: "$name\n$artists"
}

private const val HISTORY_LOCAL_DAY = "strftime('%Y-%m-%d', e.timestamp / 1000, 'unixepoch', 'localtime')"

/**
 * True when the `song` row `s` is a podcast episode. 13.x stored episodes played from a queue without the flag and never
 * corrected them, but kept the show's browse ID as the album or artist. Only episodes have a saved playback position.
 */
internal const val IS_EPISODE_SONG =
    "(s.isEpisode = 1 OR s.playbackPosition IS NOT NULL OR COALESCE(s.albumId, '') GLOB 'MPSP*' OR " +
        "EXISTS (SELECT 1 FROM song_artist_map p WHERE p.songId = s.id AND p.artistId GLOB 'MPSP*'))"

private fun historyStatsQuery(
    select: String,
    sinceMs: Long,
    untilMs: Long,
    catalogArtistIds: Boolean,
    suffix: String = "",
    songIds: List<String>? = null,
    suffixArgs: List<String> = emptyList(),
    mergeSourcesByDay: Boolean = false,
    includeExcluded: Boolean = false,
    includePodcasts: Boolean = true,
): RoomRawQuery {
    val args = mutableListOf<Any>(sinceMs, untilMs)
    val filters = mutableListOf("e.timestamp BETWEEN ? AND ?")
    if (!includeExcluded) {
        filters += "NOT EXISTS (SELECT 1 FROM history_stat_exclusion b WHERE b.kind = 'song' AND b.value = e.songId)"
        filters +=
            "NOT EXISTS (SELECT 1 FROM history_stat_exclusion b WHERE b.kind = 'snapshot-name:' || e.songId AND b.value = COALESCE(h.artistNamesJson, h.artists))"
        if (catalogArtistIds) {
            filters +=
                "NOT EXISTS (SELECT 1 FROM history_stat_exclusion b WHERE b.kind = 'snapshot-id:' || e.songId AND b.value = COALESCE(h.artistNamesJson, h.artists))"
            filters += """NOT (h.eventId IS NULL AND EXISTS (
            SELECT 1 FROM song_artist_map m JOIN history_stat_exclusion b ON b.kind = 'artist' AND b.value = m.artistId
            WHERE m.songId = e.songId))"""
        } else {
            filters +=
                "NOT (h.eventId IS NULL AND EXISTS (SELECT 1 FROM history_stat_exclusion b WHERE b.kind = 'catalog-name' AND b.value = e.songId))"
        }
    }
    if (!includePodcasts) filters += "NOT $IS_EPISODE_SONG"
    if (songIds != null) {
        filters += "e.songId IN (${songIds.joinToString { "?" }})"
        args.addAll(songIds)
    }
    args.addAll(suffixArgs)
    val where = filters.joinToString(" AND ")
    val tables = "JOIN song s ON s.id = e.songId LEFT JOIN history_snapshot h ON h.eventId = e.id"
    val sql =
        if (mergeSourcesByDay) {
            // YouTube's date groups cannot identify individual local plays. Keep the larger count without deleting either source.
            // Android's system SQLite on API 24 does not support window functions.
            "WITH eligible AS (SELECT e.*, $HISTORY_LOCAL_DAY AS localDay FROM event e $tables WHERE $where), " +
                "local_counts AS (SELECT songId, localDay, COUNT(*) AS playCount FROM eligible " +
                "WHERE source != 'YOUTUBE' GROUP BY songId, localDay), " +
                "merged AS (SELECT e.* FROM eligible e LEFT JOIN local_counts l ON l.songId = e.songId AND l.localDay = e.localDay " +
                "WHERE e.source != 'YOUTUBE' OR l.playCount IS NULL OR " +
                "(SELECT COUNT(*) FROM eligible r WHERE r.songId = e.songId AND r.localDay = e.localDay AND r.source = 'YOUTUBE' AND " +
                "(r.timestamp > e.timestamp OR (r.timestamp = e.timestamp AND " +
                "(r.remoteOrder > e.remoteOrder OR (r.remoteOrder = e.remoteOrder AND r.id >= e.id))))) > l.playCount) " +
                "$select FROM merged e $tables $suffix"
        } else {
            "$select FROM event e $tables WHERE $where $suffix"
        }
    return RoomRawQuery(sql) { statement ->
        args.forEachIndexed { index, value ->
            when (value) {
                is Long -> statement.bindLong(index + 1, value)
                is String -> statement.bindText(index + 1, value)
            }
        }
    }
}

@Serializable
private data class HistoryExclusionScope(
    val sinceMs: Long,
    val untilMs: Long,
    val blocklist: String,
)

private data class HistoryOrderCacheKey(
    val database: MusicDatabase,
    val sinceMs: Long?,
    val untilMs: Long?,
    val before: HistoryCursor?,
    val catalogArtistIds: Boolean,
    val accountKey: String,
    val query: String,
    val sortMode: HistorySortMode,
    val direction: SortDirection,
    val generation: Long,
)

private val historyOrderCacheLock = SynchronizedObject()
private var historyOrderGeneration = 0L
private var cachedHistoryOrder: Pair<HistoryOrderCacheKey, List<Long>>? = null

internal suspend fun MusicDatabase.installHistoryExclusionInvalidation() {
    useWriterConnection { connection ->
        val installed =
            connection.usePrepared(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name GLOB 'history_exclusion_*'",
            ) {
                it.step()
                it.getLong(0) == 15L
            }
        if (installed) return@useWriterConnection
        for (sql in HISTORY_EXCLUSION_TRIGGERS.values) {
            connection.usePrepared("CREATE TRIGGER IF NOT EXISTS" + sql.removePrefix("CREATE TRIGGER")) { it.step() }
        }
    }
}

// Values match SQLite's stored sqlite_master.sql text, so backup restore can accept exactly these triggers.
internal val HISTORY_EXCLUSION_TRIGGERS: Map<String, String> =
    listOf("event", "history_snapshot", "song", "song_artist_map", "artist")
        .flatMap { table ->
            listOf("INSERT", "UPDATE", "DELETE").map { operation ->
                val name = "history_exclusion_${table}_$operation"
                name to
                    "CREATE TRIGGER $name AFTER $operation ON $table " +
                    "BEGIN DELETE FROM history_stat_exclusion WHERE kind = 'prepared'; END"
            }
        }.toMap()

private suspend fun <T> MusicDatabase.withHistoryStatExclusions(
    sinceMs: Long = Long.MIN_VALUE,
    untilMs: Long = Long.MAX_VALUE,
    block: suspend () -> T,
): T =
    withDatabaseTransaction {
        installHistoryExclusionInvalidation()
        val artists = BlockedContent.artists()
        val songIds = BlockedContent.songIds()
        val blocklist = Json.encodeToString(listOf(Json.encodeToString(artists), Json.encodeToString(songIds.sorted())))
        val prepared = dao().historyExclusionScope()?.let { Json.decodeFromString<HistoryExclusionScope>(it) }
        if (prepared != null && prepared.blocklist == blocklist && prepared.sinceMs <= sinceMs && prepared.untilMs >= untilMs) {
            return@withDatabaseTransaction block()
        }
        val names = artists.map { it.name.trim() }.filter(String::isNotBlank)
        val entries =
            (
                songIds.map { HistoryStatExclusion("song", it) } +
                    artists.map { HistoryStatExclusion("artist", it.id) }
            ).toMutableList()
        if (artists.isNotEmpty()) {
            val blockedCredits =
                artists
                    .map { it.id }
                    .chunked(500)
                    .flatMap { dao().historyBlockedArtistCredits(it, sinceMs, untilMs) }
                    .groupBy({ it.songId }, { it.name })
            // Resolve distinct credits with Kotlin case folding; SQLite lower() only folds ASCII.
            dao().historySnapshotCredits(sinceMs, untilMs).forEach { credit ->
                val credits = credit.artistNamesJson?.let { Json.decodeFromString<List<String>>(it) } ?: listOf(credit.artists)
                val key = credit.artistNamesJson ?: credit.artists
                if (credits.any { candidate -> names.any { it.equals(candidate.trim(), ignoreCase = true) } }) {
                    entries += HistoryStatExclusion("snapshot-name:${credit.songId}", key)
                }
                if (credits.any { it in blockedCredits[credit.songId].orEmpty() }) {
                    entries += HistoryStatExclusion("snapshot-id:${credit.songId}", key)
                }
            }
            dao().historyCatalogNames(sinceMs, untilMs).forEach { credit ->
                if (names.any { it.equals(credit.artists.trim(), ignoreCase = true) }) {
                    entries += HistoryStatExclusion("catalog-name", credit.songId)
                }
            }
        }
        entries += HistoryStatExclusion("prepared", "scope", Json.encodeToString(HistoryExclusionScope(sinceMs, untilMs, blocklist)))
        dao().clearHistoryStatExclusions()
        entries.chunked(250).forEach { dao().insertHistoryStatExclusions(it) }
        synchronized(historyOrderCacheLock) {
            historyOrderGeneration++
            cachedHistoryOrder = null
        }
        block()
    }

private suspend fun MusicDatabase.statGroups(
    sinceMs: Long,
    untilMs: Long,
    catalogArtistIds: Boolean,
    songsOnly: Boolean = false,
    groupByDay: Boolean = false,
    includeExcluded: Boolean = false,
    includePodcasts: Boolean = true,
): List<HistoryStatGroup> =
    run {
        dao().historyStatGroups(
            historyStatsQuery(
                """SELECT e.songId, COALESCE(h.title, s.title) AS title,
                COALESCE(h.artists, (SELECT GROUP_CONCAT(name, ', ') FROM (SELECT a.name FROM song_artist_map m JOIN artist a ON a.id = m.artistId WHERE m.songId = e.songId ORDER BY m.position)), '') AS artists,
                h.artistNamesJson, h.eventId IS NOT NULL AS hasSnapshot,
                CASE WHEN h.eventId IS NOT NULL THEN h.album ELSE s.albumName END AS album,
                CASE WHEN h.eventId IS NOT NULL THEN h.albumId ELSE s.albumId END AS albumId,
                CASE WHEN h.eventId IS NOT NULL THEN h.thumbnailUrl ELSE s.thumbnailUrl END AS thumbnailUrl,
                CASE WHEN h.eventId IS NOT NULL THEN h.duration ELSE s.duration END AS duration,
                COUNT(*) AS playCount, SUM(CASE WHEN e.playTimeKnown THEN e.playTime ELSE 0 END) AS playTimeMs,
                SUM(CASE WHEN e.playTimeKnown AND e.playTime > 0 THEN 1 ELSE 0 END) AS measuredPlayCount,
                MAX(e.id) AS lastEventId, MAX(e.timestamp) AS lastPlayedAt""",
                sinceMs,
                untilMs,
                catalogArtistIds,
                if (songsOnly) {
                    "GROUP BY e.songId ORDER BY playCount DESC, playTimeMs DESC, lastPlayedAt DESC, e.songId"
                } else {
                    "GROUP BY e.songId, h.title, h.artists, h.artistNamesJson, h.album, h.albumId, h.thumbnailUrl, h.duration, " +
                        "(h.eventId IS NOT NULL)" +
                        (if (groupByDay) ", strftime('%Y-%m-%d', e.timestamp / 1000, 'unixepoch', 'localtime')" else "") +
                        " ORDER BY lastPlayedAt DESC, lastEventId DESC"
                },
                // Statistics and Wrapped share one play count, so a local play and its synced YouTube copy count once.
                mergeSourcesByDay = true,
                includeExcluded = includeExcluded,
                includePodcasts = includePodcasts,
            ),
        )
    }

suspend fun MusicDatabase.historySongStatistics(
    sinceMs: Long,
    untilMs: Long,
    catalogArtistIds: Boolean = false,
): List<HistoryStatGroup> = withHistoryStatExclusions(sinceMs, untilMs) { statGroups(sinceMs, untilMs, catalogArtistIds, songsOnly = true) }

private fun HistoryStatGroup.names(credits: Map<String, List<String>>): List<String> =
    (artistNamesJson?.let { Json.decodeFromString<List<String>>(it) } ?: credits[songId]?.takeUnless { hasSnapshot } ?: listOf(artists))
        .map(String::trim)
        .filter(String::isNotBlank)
        .distinct()

suspend fun MusicDatabase.historyArtistStatistics(
    sinceMs: Long,
    untilMs: Long,
    catalogArtistIds: Boolean = false,
): List<HistoryArtistStatistic> =
    withHistoryStatExclusions(sinceMs, untilMs) {
        val groups = statGroups(sinceMs, untilMs, catalogArtistIds)
        artistStatistics(groups, artistMetadata(groups)).rankedByPlays()
    }

private suspend fun MusicDatabase.artistMetadata(groups: List<HistoryStatGroup>): List<HistoryArtistCredit> =
    groups
        .map { it.songId }
        .distinct()
        .chunked(500)
        .flatMap { dao().historyArtistCredits(it) }

private fun HistoryStatGroup.credits(metadata: Map<String, List<HistoryArtistCredit>>): List<HistoryArtistCredit> {
    val catalog =
        metadata[songId].orEmpty().map { credit ->
            if (credit.id.startsWith("LH:") || credit.id.startsWith("LA") || credit.id == "unknown") {
                credit.copy(id = "history-artist:${credit.name}")
            } else {
                credit
            }
        }
    if (!hasSnapshot) return catalog
    return names(emptyMap()).flatMap { name ->
        catalog.filter { it.name == name }.ifEmpty { listOf(HistoryArtistCredit(songId, "history-artist:$name", name, null)) }
    }
}

private fun artistStatistics(
    groups: List<HistoryStatGroup>,
    artistMetadata: List<HistoryArtistCredit>,
): List<HistoryArtistStatistic> {
    val metadata = artistMetadata.groupBy { it.songId }
    return groups
        .flatMap { group -> group.credits(metadata).distinctBy { it.id }.map { it to group } }
        .groupBy { it.first.id }
        .map { (id, plays) ->
            HistoryArtistStatistic(
                plays.first().first.name,
                plays.sumOf { it.second.playCount },
                plays.sumOf { it.second.playTimeMs },
                plays.firstNotNullOfOrNull { it.first.thumbnailUrl } ?: plays.first().second.thumbnailUrl,
                id.takeUnless { it.startsWith("history-artist:") || it.startsWith("LA") },
                lastPlayedAt = plays.maxOf { it.second.lastPlayedAt },
            )
        }
}

private fun albumStatistics(
    groups: List<HistoryStatGroup>,
    credits: Map<String, List<String>>,
    catalogArtistIds: Boolean,
): List<HistoryAlbumStatistic> {
    return groups
        .filter { !it.album.isNullOrBlank() }
        .groupBy { it.albumId to it.album.takeIf { _ -> it.albumId == null } }
        .values
        .flatMap { albumGroups ->
            if (albumGroups.first().albumId != null) return@flatMap listOf(albumGroups)
            val leads = albumGroups.map { it.names(credits).firstOrNull() ?: it.artists }.toSet()
            val aliases =
                leads.associateWith { lead ->
                    var end = lead.indexOf(", ")
                    while (end >= 0 && lead.substring(0, end) !in leads) end = lead.indexOf(", ", end + 2)
                    if (end >= 0) lead.substring(0, end) else lead
                }
            albumGroups.groupBy { aliases.getValue(it.names(credits).firstOrNull() ?: it.artists) }.values
        }.map { plays ->
            val latest = plays.first()
            HistoryAlbumStatistic(
                requireNotNull(latest.album),
                if (catalogArtistIds) latest.names(credits).joinToString(", ") else latest.artists,
                latest.thumbnailUrl,
                plays.sumOf { it.playCount },
                plays.sumOf { it.playTimeMs },
                // Foreign backups can carry release IDs that aren't YouTube browse IDs.
                id = latest.albumId?.takeIf { it.isAlbumBrowseId() || it.startsWith("FEmusic_library_privately_owned_release") },
                artistNames = latest.names(credits),
                lastPlayedAt = plays.maxOf { it.lastPlayedAt },
            )
        }
}

// YouTube's date groups and legacy imports without measured playback do not establish an hour or a day.
private const val PRECISE_TIME_FILTER = "AND e.remoteDateLabel IS NULL AND (e.source != 'YOUTUBE' OR e.playTimeKnown = 1)"

/**
 * Formats when a play happened in the zone it was recorded in. Plays without a recorded offset use the current zone.
 * Matching plays across sources keeps `'localtime'`, because YouTube days and Last.fm scrobbles have no offset.
 * The period is selected in the current zone, so a recorded day outside [days] also uses the current zone,
 * which keeps every counted play on a day the period shows.
 */
private fun playedLocalTime(
    format: String,
    days: ClosedRange<LocalDate>? = null,
): String {
    val recordedDay = "date(e.timestamp / 1000 + e.utcOffsetMinutes * 60, 'unixepoch')"
    val outside = days?.let { " OR $recordedDay NOT BETWEEN '${it.start}' AND '${it.endInclusive}'" }.orEmpty()
    return "CASE WHEN e.utcOffsetMinutes IS NULL$outside THEN strftime('$format', e.timestamp / 1000, 'unixepoch', 'localtime') " +
        "ELSE strftime('$format', e.timestamp / 1000 + e.utcOffsetMinutes * 60, 'unixepoch') END"
}

/** The current zone's days from [sinceMs] to [untilMs]: the days the heatmap and Wrapped draw for the period. */
private fun periodDays(
    sinceMs: Long,
    untilMs: Long,
): ClosedRange<LocalDate> {
    val zone = TimeZoneContext.System.currentTimeZone()

    fun day(epochMs: Long) = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone).date
    return day(sinceMs)..day(untilMs)
}

/** A pause longer than this between plays ends a listening session. */
private const val SESSION_GAP_MS = 15 * 60_000L

private suspend fun MusicDatabase.timeBuckets(
    sinceMs: Long,
    untilMs: Long,
    hourly: Boolean,
    localTime: Boolean,
    catalogArtistIds: Boolean,
    includePodcasts: Boolean = true,
): List<HistoryBucket> {
    val format = if (hourly) "%H" else "%Y-%m-%d"
    val bucket =
        if (localTime) {
            playedLocalTime(format, periodDays(sinceMs, untilMs).takeUnless { hourly })
        } else {
            "strftime('$format', e.timestamp / 1000, 'unixepoch')"
        }
    val precisionFilter = if (hourly) PRECISE_TIME_FILTER else ""
    return run {
        dao().historyStatBuckets(
            historyStatsQuery(
                "SELECT $bucket AS bucket, COUNT(*) AS playCount",
                sinceMs,
                untilMs,
                catalogArtistIds,
                "$precisionFilter GROUP BY bucket ORDER BY bucket",
                mergeSourcesByDay = !hourly,
                includePodcasts = includePodcasts,
            ),
        )
    }
}

/** Finds the music session with the most measured listening time, splitting plays at pauses longer than [SESSION_GAP_MS]. */
private suspend fun MusicDatabase.longestSession(
    sinceMs: Long,
    untilMs: Long,
    catalogArtistIds: Boolean,
): HistorySession? {
    val plays =
        dao().historyPlays(
            historyStatsQuery(
                "SELECT e.timestamp AS timestamp, e.playTime AS playTime",
                sinceMs,
                untilMs,
                catalogArtistIds,
                "$PRECISE_TIME_FILTER AND e.playTimeKnown = 1 AND e.playTime > 0 ORDER BY e.timestamp",
                includePodcasts = false,
            ),
        )
    val sessions = mutableListOf<MutableList<HistoryPlay>>()
    for (play in plays) {
        val previous = sessions.lastOrNull()?.last()
        // Plays are recorded when they finish, so a play started its listening time before its timestamp.
        if (previous == null || play.timestamp - play.playTime - previous.timestamp > SESSION_GAP_MS) {
            sessions += mutableListOf(play)
        } else {
            sessions.last() += play
        }
    }
    return sessions
        .maxByOrNull { session -> session.sumOf { it.playTime } }
        ?.let { session ->
            HistorySession(session.first().let { it.timestamp - it.playTime }, session.size, session.sumOf { it.playTime })
        }
}

/** Adds Last.fm plays to day buckets keyed like the SQL `strftime('%Y-%m-%d')` buckets. */
private fun List<HistoryBucket>.withPlays(
    playTimes: List<Long>,
    localTime: Boolean,
): List<HistoryBucket> {
    if (playTimes.isEmpty()) return this
    val zone = if (localTime) TimeZoneContext.System.currentTimeZone() else TimeZone.UTC
    val counts = associate { it.bucket to it.playCount }.toMutableMap()
    for (time in playTimes) {
        val key =
            Instant
                .fromEpochMilliseconds(time)
                .toLocalDateTime(zone)
                .date
                .toString()
        counts[key] = (counts[key] ?: 0) + 1
    }
    return counts.entries.sortedBy { it.key }.map { HistoryBucket(it.key, it.value) }
}

/**
 * Local day buckets for Wrapped from plays with a real local time. YouTube's week and month groups are skipped,
 * so scrobbles are not deduplicated against them: each song keeps its larger stored or scrobbled count per day.
 * Stored and scrobbled plays are matched on the current zone's day, and stored plays are shown on the day they were recorded.
 */
private suspend fun MusicDatabase.wrappedDays(
    sinceMs: Long,
    untilMs: Long,
    catalogArtistIds: Boolean,
    scrobbles: List<Pair<String, Long>>,
): List<HistoryBucket> {
    val zone = TimeZoneContext.System.currentTimeZone()
    // Keys end in two dates, which have no spaces, so song IDs with spaces still split correctly.
    val stored =
        dao()
            .historyStatBuckets(
                historyStatsQuery(
                    "SELECT e.songId || ' ' || strftime('%Y-%m-%d', e.timestamp / 1000, 'unixepoch', 'localtime') || ' ' || " +
                        "${playedLocalTime("%Y-%m-%d", periodDays(sinceMs, untilMs))} AS bucket, COUNT(*) AS playCount",
                    sinceMs,
                    untilMs,
                    catalogArtistIds,
                    "$PRECISE_TIME_FILTER GROUP BY bucket",
                    includePodcasts = false,
                ),
            )
    val days = mutableMapOf<String, Int>()
    val storedPlays = mutableMapOf<String, Int>()
    for ((key, plays) in stored) {
        val day = key.substringAfterLast(' ')
        days[day] = (days[day] ?: 0) + plays
        val match = key.substringBeforeLast(' ')
        storedPlays[match] = (storedPlays[match] ?: 0) + plays
    }
    val scrobbled =
        scrobbles.groupingBy { (songId, time) -> "$songId ${Instant.fromEpochMilliseconds(time).toLocalDateTime(zone).date}" }
    for ((key, plays) in scrobbled.eachCount()) {
        val extra = plays - (storedPlays[key] ?: 0)
        if (extra > 0) {
            val day = key.substringAfterLast(' ')
            days[day] = (days[day] ?: 0) + extra
        }
    }
    return days.entries.sortedBy { it.key }.map { HistoryBucket(it.key, it.value) }
}

data class HistoryStatisticsSnapshot(
    val songs: List<HistoryStatGroup>,
    val artists: List<HistoryArtistStatistic>,
    val albums: List<HistoryAlbumStatistic>,
    val totals: HistoryTotals,
    val daily: List<HistoryBucket>,
    val hourly: List<HistoryBucket>,
    val songItems: List<SongItem> = emptyList(),
    val lastFmPlays: Int = 0,
    val lastFmAmbiguousPlays: Int = 0,
    val longestSession: HistorySession? = null,
)

suspend fun MusicDatabase.historyStatisticsSnapshot(
    sinceMs: Long,
    untilMs: Long,
    catalogArtistIds: Boolean = false,
    localTime: Boolean = true,
    lastFm: List<LastFmListen> = emptyList(),
): HistoryStatisticsSnapshot = statisticsSnapshot(sinceMs, untilMs, catalogArtistIds, localTime, wrapped = false, lastFm = lastFm)

/** Wrapped is a year in music, so podcast episodes count towards none of its numbers, including the listening time. */
suspend fun MusicDatabase.wrappedStatisticsSnapshot(
    sinceMs: Long,
    untilMs: Long,
    lastFm: List<LastFmListen> = emptyList(),
): HistoryStatisticsSnapshot =
    statisticsSnapshot(sinceMs, untilMs, catalogArtistIds = true, localTime = true, wrapped = true, lastFm = lastFm)

private suspend fun MusicDatabase.statisticsSnapshot(
    sinceMs: Long,
    untilMs: Long,
    catalogArtistIds: Boolean,
    localTime: Boolean,
    wrapped: Boolean,
    lastFm: List<LastFmListen> = emptyList(),
): HistoryStatisticsSnapshot =
    withContext(Dispatchers.Default) {
        withHistoryStatExclusions(sinceMs, untilMs) {
            val includePodcasts = !wrapped
            val stored =
                statGroups(sinceMs, untilMs, catalogArtistIds, groupByDay = lastFm.isNotEmpty(), includePodcasts = includePodcasts)
            val storedMetadata = artistMetadata(stored)
            val allGroups = if (lastFm.isEmpty()) stored else statGroups(sinceMs, untilMs, catalogArtistIds, includeExcluded = true)
            val visibleGroups =
                if (lastFm.isEmpty()) stored else statGroups(sinceMs, untilMs, catalogArtistIds, includePodcasts = includePodcasts)
            val excludedNames =
                when {
                    lastFm.isEmpty() -> emptySet()

                    includePodcasts -> excludedLastFmNames()

                    // A scrobbled episode without a stored play would otherwise come back as a song.
                    else -> excludedLastFmNames() + dao().episodeNames().map { it.title to it.artist }
                }
            // Excluded songs need their own artist credits so a scrobble naming one guest artist still matches them.
            val allMetadata = if (lastFm.isEmpty()) storedMetadata else artistMetadata(allGroups)
            val merged = mergeLastFmHistory(stored, lastFm, storedMetadata, allMetadata, allGroups, visibleGroups, excludedNames)
            val groups = merged.groups
            val knownArtists = storedMetadata.groupBy { it.name.trim().lowercase() }
            val metadata =
                storedMetadata +
                    groups.filter { it.songId.startsWith("lastfm:") }.distinctBy { it.songId }.flatMap { group ->
                        knownArtists[group.artists.trim().lowercase()]
                            .orEmpty()
                            .distinctBy { it.id }
                            .singleOrNull()
                            ?.let { listOf(it.copy(songId = group.songId, name = group.artists)) }
                            .orEmpty()
                    }

            // Wrapped ranks by listening time, so plays without measured playback (YouTube history, imports) cannot outrank real listening.
            fun <T : RankedHistoryStat> List<T>.ranked() = if (wrapped) rankedByListeningTime() else rankedByPlays()

            val songs =
                groups
                    .groupBy { it.songId }
                    .values
                    .map { plays ->
                        plays.maxBy { it.lastPlayedAt }.copy(
                            thumbnailUrl = plays.sortedByDescending { it.lastPlayedAt }.firstNotNullOfOrNull { it.thumbnailUrl },
                            playCount = plays.sumOf { it.playCount },
                            playTimeMs = plays.sumOf { it.playTimeMs },
                            measuredPlayCount = plays.sumOf { it.measuredPlayCount },
                        )
                    }.ranked()
            val artists = artistStatistics(groups, metadata).ranked()
            val albums = albumStatistics(groups, metadata.groupBy({ it.songId }, { it.name }), catalogArtistIds).ranked()
            HistoryStatisticsSnapshot(
                songs,
                artists,
                albums,
                HistoryTotals(groups.sumOf { it.playCount }, groups.sumOf { it.playTimeMs }),
                if (wrapped) {
                    wrappedDays(sinceMs, untilMs, catalogArtistIds, merged.includedPlays)
                } else {
                    timeBuckets(sinceMs, untilMs, false, localTime, catalogArtistIds).withPlays(merged.addedPlayTimes, localTime)
                },
                // Hourly stays local: merged plays are matched per day, so their hour cannot be told apart from a local play's.
                timeBuckets(sinceMs, untilMs, true, localTime, catalogArtistIds, includePodcasts),
                songItems = statisticsSongs(songs.filterNot { it.songId.startsWith("lastfm:") }.take(500)).distinctBy { it.id },
                lastFmPlays = merged.included,
                lastFmAmbiguousPlays = merged.ambiguous,
                longestSession = if (wrapped) longestSession(sinceMs, untilMs, catalogArtistIds) else null,
            )
        }
    }

data class HistorySongCount(
    val songId: String,
    val playCount: Int,
)

data class EpisodeName(
    val title: String,
    val artist: String,
)

private suspend fun MusicDatabase.excludedLastFmNames(): Set<Pair<String, String>> {
    val blockedIds = BlockedContent.songIds()
    if (blockedIds.isEmpty()) return emptySet()
    return buildSet {
        for (song in dao().getSongsByIds(blockedIds.toList())) {
            for (artist in song.artists) add(song.title to artist.name)
            add(song.title to song.artists.joinToString(", ") { it.name })
        }
        // Last.fm can retain an earlier title or credit from a play outside the selected period.
        for (snapshot in dao().excludedHistorySnapshotNames()) {
            add(snapshot.title to snapshot.artists)
            snapshot.artistNamesJson?.let { names ->
                for (artist in Json.decodeFromString<List<String>>(names)) add(snapshot.title to artist)
            }
        }
    }
}

private data class LastFmMerge(
    val groups: List<HistoryStatGroup>,
    val included: Int,
    val ambiguous: Int,
    val addedPlayTimes: List<Long> = emptyList(),
    val includedPlays: List<Pair<String, Long>> = emptyList(),
)

private fun mergeLastFmHistory(
    stored: List<HistoryStatGroup>,
    listens: List<LastFmListen>,
    metadata: List<HistoryArtistCredit>,
    unfilteredMetadata: List<HistoryArtistCredit>,
    unfiltered: List<HistoryStatGroup>,
    visibleGroups: List<HistoryStatGroup>,
    excludedNames: Set<Pair<String, String>>,
): LastFmMerge {
    if (listens.isEmpty()) return LastFmMerge(stored, 0, 0)

    fun normalize(value: String) = value.trim().lowercase().replace(WHITESPACE_REGEX, " ")

    fun key(
        title: String,
        artist: String,
    ) = normalize(title) to normalize(artist)
    val names = metadata.groupBy({ it.songId }, { it.name })
    val unfilteredNames = unfilteredMetadata.groupBy({ it.songId }, { it.name })
    val albums =
        visibleGroups
            .filter { it.albumId != null && !it.album.isNullOrBlank() }
            .flatMap { group -> (group.names(names) + group.artists).map { key(checkNotNull(group.album), it) to group.albumId } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, ids) -> ids.distinct().singleOrNull() }

    fun keys(
        group: HistoryStatGroup,
        credits: Map<String, List<String>> = names,
    ) = (group.names(credits) + group.artists).map { key(group.title, it) }
    val candidates = visibleGroups.flatMap { group -> keys(group).map { it to group } }.groupBy({ it.first }, { it.second })
    val visible = visibleGroups.map { listOf(it.songId, it.title, it.artists, it.artistNamesJson) }.toSet()
    val excluded =
        excludedNames.map { key(it.first, it.second) }.toSet() +
            unfiltered
                .filter { listOf(it.songId, it.title, it.artists, it.artistNamesJson) !in visible }
                .flatMap { keys(it, unfilteredNames) }
                .toSet()
    val blockedArtists = BlockedContent.artists().map { normalize(it.name) }.toSet()
    val zone = TimeZoneContext.System.currentTimeZone()

    fun day(timestamp: Long) = Instant.fromEpochMilliseconds(timestamp).toLocalDateTime(zone).date
    val result = stored.toMutableList()
    val resolved = mutableMapOf<String, Pair<HistoryStatGroup, MutableList<LastFmListen>>>()
    val dailyCounts = stored.groupBy { it.songId to day(it.lastPlayedAt) }.mapValues { (_, groups) -> groups.sumOf { it.playCount } }
    var included = 0
    var ambiguous = 0
    val addedPlayTimes = mutableListOf<Long>()
    val includedPlays = mutableListOf<Pair<String, Long>>()
    for ((identity, tracks) in listens.groupBy { key(it.title, it.artist) }) {
        if (identity in excluded || identity.second in blockedArtists) continue
        val matches = candidates[identity].orEmpty().distinctBy { it.songId }
        if (matches.size > 1) {
            ambiguous += tracks.size
            continue
        }
        included += tracks.size
        val latest = tracks.maxBy { it.timestampMs }
        val template =
            matches.singleOrNull() ?: HistoryStatGroup(
                songId = "lastfm:${md5Hex(Json.encodeToString(listOf(identity.first, identity.second)))}",
                title = latest.title,
                artists = latest.artist,
                artistNamesJson = Json.encodeToString(listOf(latest.artist)),
                album = latest.album,
                albumId = latest.album?.let { albums[key(it, latest.artist)] },
                thumbnailUrl = latest.thumbnail,
                hasSnapshot = true,
                playCount = 0,
                playTimeMs = 0,
                lastPlayedAt = latest.timestampMs,
                lastEventId = -1,
                duration = null,
            )
        resolved.getOrPut(template.songId) { template to mutableListOf() }.second.addAll(tracks)
        includedPlays += tracks.map { template.songId to it.timestampMs }
    }
    for ((template, tracks) in resolved.values) {
        for ((date, plays) in tracks.groupBy { day(it.timestampMs) }) {
            val extra = (plays.size - (dailyCounts[template.songId to date] ?: 0)).coerceAtLeast(0)
            if (extra > 0) {
                val added = plays.sortedByDescending { it.timestampMs }.take(extra)
                addedPlayTimes += added.map { it.timestampMs }
                for ((album, albumPlays) in added.groupBy { it.album }) {
                    val latest = albumPlays.maxBy { it.timestampMs }
                    result +=
                        template.copy(
                            album = album,
                            albumId = album?.let { albums[key(it, latest.artist)] },
                            thumbnailUrl =
                                latest.thumbnail ?: template.thumbnailUrl.takeIf {
                                    album?.let(::normalize) == template.album?.let(::normalize)
                                },
                            playCount = albumPlays.size,
                            playTimeMs = 0,
                            measuredPlayCount = 0,
                            lastPlayedAt = latest.timestampMs,
                        )
                }
            }
        }
    }
    return LastFmMerge(result.sortedByDescending { it.lastPlayedAt }, included, ambiguous, addedPlayTimes, includedPlays)
}

fun MusicDatabase.historyChanges(includeSongMetadata: Boolean = true): Flow<Unit> =
    combine(
        invalidationTracker.createFlow(
            *(listOf("event", "history_snapshot", "song_artist_map", "artist") + if (includeSongMetadata) listOf("song") else emptyList())
                .toTypedArray(),
        ),
        BlockedContent.version,
    ) { _, _ -> }

data class LocalPlay(
    val songId: String,
    val playedAt: Long,
)

data class LastPlay(
    val id: String,
    val playedAt: Long,
)

internal fun MusicDatabase.lastPlayTimes(): Flow<Map<String, Long>> =
    visibleSongStats("SELECT e.songId AS id, MAX(e.timestamp) AS playedAt") { query ->
        dao().lastPlays(query).associate { it.id to it.playedAt }
    }

internal fun MusicDatabase.albumLastPlayTimes(): Flow<Map<String, Long>> =
    visibleSongStats(
        select = "SELECT e.songId, MAX(e.timestamp) AS playedAt",
        changes = combine(historyChanges(), invalidationTracker.createFlow("song_album_map")) { _, _ -> Unit },
    ) { latest ->
        val query =
            RoomRawQuery(
                "SELECT m.albumId AS id, MAX(l.playedAt) AS playedAt FROM (${latest.sql}) l JOIN " +
                    "(SELECT id AS songId, albumId FROM song WHERE albumId IS NOT NULL " +
                    "UNION ALL SELECT songId, albumId FROM song_album_map) m ON m.songId = l.songId GROUP BY m.albumId",
                latest.getBindingFunction(),
            )
        dao().lastPlays(query).associate { it.id to it.playedAt }
    }

internal fun MusicDatabase.visiblePlayCounts(): Flow<Map<String, Long>> =
    visibleSongStats(
        select = "SELECT e.songId, MAX(SUM(e.source != 'YOUTUBE'), SUM(e.source = 'YOUTUBE')) AS dailyCount",
        groupBy = "e.songId, $HISTORY_LOCAL_DAY",
    ) { daily ->
        val query =
            RoomRawQuery(
                "SELECT songId, SUM(dailyCount) AS playCount FROM (${daily.sql}) GROUP BY songId",
                daily.getBindingFunction(),
            )
        dao().historySongCounts(query).associate { it.songId to it.playCount.toLong() }
    }

private fun MusicDatabase.visibleSongStats(
    select: String,
    groupBy: String = "e.songId",
    changes: Flow<Unit> = historyChanges(includeSongMetadata = false),
    read: suspend (RoomRawQuery) -> Map<String, Long>,
): Flow<Map<String, Long>> =
    combine(
        changes,
        GlobalYouTubeRepository.instance.sessionFlow,
        snapshotFlow { Settings.shared.ytmSync && !Settings.shared.pauseListenHistory },
    ) { _, _, _ ->
        withHistoryStatExclusions {
            read(
                historyStatsQuery(
                    select,
                    Long.MIN_VALUE,
                    Long.MAX_VALUE,
                    true,
                    "AND (e.source != 'YOUTUBE' OR e.remoteAccountKey = ?) GROUP BY $groupBy",
                    suffixArgs = listOf(visibleHistoryAccountKey()),
                ),
            )
        }
    }

internal fun MusicDatabase.playlistLastPlayTimes(): Flow<Map<String, Long>> =
    historyChanges(includeSongMetadata = false).map {
        withHistoryStatExclusions {
            dao()
                .lastPlays(
                    historyStatsQuery(
                        "SELECT e.playlistId AS id, MAX(e.timestamp) AS playedAt",
                        Long.MIN_VALUE,
                        Long.MAX_VALUE,
                        true,
                        "AND e.source = 'LOCAL' AND e.playlistId IS NOT NULL GROUP BY e.playlistId",
                    ),
                ).associate { it.id to it.playedAt }
        }
    }

fun MusicDatabase.collectionPlayCounts(songIds: List<String>? = null): Flow<Map<String, Int>> =
    historyChanges(includeSongMetadata = false)
        .map {
            val ids = songIds
            withHistoryStatExclusions {
                val batches = ids?.distinct()?.chunked(500) ?: listOf(null)
                batches
                    .flatMap { batch ->
                        dao().historySongCounts(
                            historyStatsQuery(
                                "SELECT e.songId, COUNT(*) AS playCount",
                                Long.MIN_VALUE,
                                Long.MAX_VALUE,
                                true,
                                "GROUP BY e.songId",
                                batch,
                            ),
                        )
                    }.associate { it.songId to it.playCount }
            }
        }.distinctUntilChanged()
        .flowOn(Dispatchers.Default)

/** Merges each song's groups, keeping the first group's metadata. */
private fun List<HistoryStatGroup>.songsByListeningTime(): List<HistoryStatGroup> =
    groupBy { it.songId }
        .values
        .map { plays ->
            plays.first().copy(
                playCount = plays.sumOf { it.playCount },
                playTimeMs = plays.sumOf { it.playTimeMs },
                lastPlayedAt = plays.maxOf { it.lastPlayedAt },
            )
        }.rankedByListeningTime()

suspend fun MusicDatabase.mobileHistoryStatisticsSnapshot(
    sinceMs: Long,
    untilMs: Long,
): HistoryStatisticsSnapshot =
    withContext(Dispatchers.Default) {
        withHistoryStatExclusions(sinceMs, untilMs) {
            val groups = statGroups(sinceMs, untilMs, true).sortedByDescending { it.lastEventId }
            val metadata = artistMetadata(groups).groupBy { it.songId }

            val songs = groups.songsByListeningTime()
            val artists = artistStatistics(groups, metadata.values.flatten()).rankedByListeningTime()
            val albums =
                groups
                    .filter { it.albumId != null || !it.album.isNullOrBlank() }
                    .groupBy { group ->
                        Triple(
                            group.albumId,
                            group.album.takeIf { group.albumId == null },
                            group.credits(metadata).firstOrNull()?.id.takeIf {
                                group.albumId ==
                                    null
                            },
                        )
                    }.mapNotNull { (_, plays) ->
                        val latest = plays.first()
                        latest.album?.let { name ->
                            HistoryAlbumStatistic(
                                name,
                                plays.flatMap { it.credits(metadata) }.distinctBy { it.id }.joinToString(", ") { it.name },
                                latest.thumbnailUrl,
                                plays.sumOf { it.playCount },
                                plays.sumOf { it.playTimeMs },
                                latest.albumId,
                                artistNames = plays.flatMap { it.credits(metadata) }.distinctBy { it.id }.map { it.name },
                                lastPlayedAt = plays.maxOf { it.lastPlayedAt },
                            )
                        }
                    }.rankedByListeningTime()
            HistoryStatisticsSnapshot(
                songs,
                artists,
                albums,
                HistoryTotals(groups.sumOf { it.playCount }, groups.sumOf { it.playTimeMs }),
                timeBuckets(sinceMs, untilMs, false, true, true),
                timeBuckets(sinceMs, untilMs, true, true, true),
                statisticsSongs(songs.take(100)),
            )
        }
    }

suspend fun MusicDatabase.statisticsSongs(groups: List<HistoryStatGroup>): List<SongItem> =
    withContext(Dispatchers.Default) {
        groups.chunked(500).flatMap { batch ->
            val rows = dao().historyEventsById(batch.map { it.lastEventId }).associateBy { it.event.id }
            batch.mapNotNull { rows[it.lastEventId]?.withHistoricalMetadata()?.song?.toSongItem() }
        }
    }

suspend fun MusicDatabase.historySong(eventId: Long): SongItem? =
    dao()
        .historyEventsById(listOf(eventId))
        .firstOrNull()
        ?.withHistoricalMetadata()
        ?.song
        ?.toSongItem()

fun MusicDatabase.mostPlayedHistorySongs(
    limit: Int = 100,
    sinceMs: Long = Long.MIN_VALUE,
): Flow<List<SongItem>> =
    historyChanges()
        .map {
            withHistoryStatExclusions {
                val songs =
                    statGroups(sinceMs, Long.MAX_VALUE, true)
                        .sortedByDescending { it.lastEventId }
                        .songsByListeningTime()
                        .take(limit)
                statisticsSongs(songs)
            }
        }.flowOn(Dispatchers.Default)

private fun visibleHistoryAccountKey(): String =
    GlobalYouTubeRepository.instance.let { repository ->
        if (repository.isHistorySyncEnabled()) repository.playbackReportingAccountKey().orEmpty() else ""
    }

internal fun latestHistorySongFilter(
    sinceMs: Long?,
    untilMs: Long?,
): String =
    "AND (e.source != 'YOUTUBE' OR e.remoteAccountKey = ?) " +
        "AND e.id = (SELECT latest.id FROM event latest WHERE latest.songId = e.songId " +
        "AND (latest.source != 'YOUTUBE' OR latest.remoteAccountKey = ?) " +
        "AND latest.timestamp BETWEEN ${sinceMs ?: Long.MIN_VALUE} AND ${untilMs ?: Long.MAX_VALUE} " +
        "ORDER BY latest.timestamp DESC, latest.remoteOrder DESC, latest.id DESC LIMIT 1)"

internal suspend fun MusicDatabase.visibleHistoryRows(
    limit: Int,
    sinceMs: Long?,
    untilMs: Long?,
    before: HistoryCursor?,
    catalogArtistIds: Boolean,
    query: String = "",
    sortMode: HistorySortMode = HistorySortMode.DATE_LISTENED,
    direction: SortDirection = SortDirection.DESCENDING,
    offset: Int = 0,
    preserveUnicodeOrder: Boolean = false,
): List<StoredHistoryRow> {
    require(limit >= 0 && offset >= 0)
    if (limit == 0) return emptyList()
    return withContext(Dispatchers.Default) {
        withHistoryStatExclusions(sinceMs ?: Long.MIN_VALUE, untilMs ?: Long.MAX_VALUE) {
            // Values here are typed integers; keep the range explicit so SQLite seeks to the cursor.
            val cursor =
                before
                    ?.let {
                        "AND e.timestamp <= ${it.playedAt} AND (e.timestamp < ${it.playedAt} OR e.remoteOrder < ${it.remoteOrder} OR (e.remoteOrder = ${it.remoteOrder} AND e.id < ${it.id}))"
                    }.orEmpty()
            val accountKey = visibleHistoryAccountKey()
            val distinctSongs = latestHistorySongFilter(sinceMs, untilMs)
            val context = currentCoroutineContext()
            val pageIds =
                if (query.isNotBlank() ||
                    (preserveUnicodeOrder && (sortMode != HistorySortMode.DATE_LISTENED || direction != SortDirection.DESCENDING))
                ) {
                    val generation = synchronized(historyOrderCacheLock) { historyOrderGeneration }
                    val cacheKey =
                        HistoryOrderCacheKey(
                            database = this@visibleHistoryRows,
                            sinceMs = sinceMs,
                            untilMs = untilMs,
                            before = before,
                            catalogArtistIds = catalogArtistIds,
                            accountKey = accountKey,
                            query = query,
                            sortMode = sortMode,
                            direction = direction,
                            generation = generation,
                        )
                    val allIds =
                        synchronized(historyOrderCacheLock) {
                            cachedHistoryOrder?.takeIf { it.first == cacheKey }?.second
                        } ?: dao()
                            .historyOrderRows(
                                historyStatsQuery(
                                    "SELECT e.id, $HISTORY_TITLE AS title, COALESCE($HISTORY_ARTISTS, '') AS artists, " +
                                        "$HISTORY_ALBUM AS album, " +
                                        "e.timestamp AS playedAt, CASE WHEN e.playTimeKnown THEN e.playTime ELSE NULL END AS playTimeMs, e.remoteOrder",
                                    sinceMs ?: Long.MIN_VALUE,
                                    untilMs ?: Long.MAX_VALUE,
                                    catalogArtistIds,
                                    "$cursor $distinctSongs ORDER BY e.timestamp DESC, e.remoteOrder DESC, e.id DESC",
                                    suffixArgs = listOf(accountKey, accountKey),
                                ),
                            ).filterAndSortHistory(
                                query,
                                sortMode,
                                HistoryOrderRow::title,
                                HistoryOrderRow::artists,
                                HistoryOrderRow::album,
                                HistoryOrderRow::playedAt,
                                HistoryOrderRow::playTimeMs,
                                checkCancelled = { context.ensureActive() },
                                direction = direction,
                                extractRemoteOrder = HistoryOrderRow::remoteOrder,
                            ).map { it.id }
                            .also { ids ->
                                synchronized(historyOrderCacheLock) {
                                    if (historyOrderGeneration == generation) {
                                        cachedHistoryOrder = cacheKey to ids
                                    }
                                }
                            }
                    allIds.drop(offset).take(limit)
                } else {
                    null
                }
            if (pageIds != null && pageIds.isEmpty()) return@withHistoryStatExclusions emptyList()
            val search = if (pageIds == null) "" else "AND e.id IN (${pageIds.joinToString()})"
            val order = historyOrder(sortMode, direction)
            dao()
                .historyRowsPage(
                    historyStatsQuery(
                        "SELECT e.*, s.title AS title, s.albumName AS album, s.duration AS duration, s.thumbnailUrl AS thumbnailUrl, " +
                            "(SELECT GROUP_CONCAT(name, ', ') FROM (SELECT a.name FROM song_artist_map m JOIN artist a ON a.id = " +
                            "m.artistId WHERE m.songId = e.songId ORDER BY m.position)) AS artists," +
                            "h.eventId AS snapshotEventId, h.title AS snapshotTitle, h.artists AS snapshotArtists, h.album AS " +
                            "snapshotAlbum," +
                            "h.duration AS snapshotDuration, h.thumbnailUrl AS snapshotThumbnailUrl, h.remoteFeedbackToken AS " +
                            "snapshotToken," +
                            "h.artistNamesJson AS snapshotArtistNamesJson, h.albumId AS snapshotAlbumId, s.albumId AS catalogAlbumId",
                        sinceMs ?: Long.MIN_VALUE,
                        untilMs ?: Long.MAX_VALUE,
                        catalogArtistIds,
                        "$cursor $distinctSongs $search ORDER BY $order LIMIT $limit OFFSET ${if (pageIds == null) offset else 0}",
                        suffixArgs = listOf(accountKey, accountKey),
                    ),
                ).map { it.toStoredHistoryRow() }
                .let { rows ->
                    if (pageIds == null) rows else rows.sortedBy { pageIds.indexOf(it.id) }
                }
        }
    }
}

private const val HISTORY_TITLE = "CASE WHEN h.eventId IS NOT NULL THEN h.title ELSE s.title END"
private const val HISTORY_ARTISTS =
    "CASE WHEN h.eventId IS NOT NULL THEN h.artists ELSE " +
        "(SELECT GROUP_CONCAT(name, ', ') FROM (SELECT a.name FROM song_artist_map m JOIN artist a ON a.id = m.artistId " +
        "WHERE m.songId = e.songId ORDER BY m.position)) END"
private const val HISTORY_ALBUM = "CASE WHEN h.eventId IS NOT NULL THEN h.album ELSE s.albumName END"

private fun historyOrder(
    sortMode: HistorySortMode,
    direction: SortDirection,
): String {
    val column =
        when (sortMode) {
            HistorySortMode.DATE_LISTENED -> "e.timestamp"
            HistorySortMode.TITLE -> "$HISTORY_TITLE COLLATE NOCASE"
            HistorySortMode.ARTIST -> "$HISTORY_ARTISTS COLLATE NOCASE"
            HistorySortMode.PLAY_TIME -> "CASE WHEN e.playTimeKnown = 1 THEN e.playTime ELSE 0 END"
        }
    val order = if (direction == SortDirection.ASCENDING) "ASC" else "DESC"
    val dateOrder = if (sortMode == HistorySortMode.DATE_LISTENED) order else "DESC"
    return "$column $order, e.timestamp DESC, e.remoteOrder $dateOrder, e.id DESC"
}

suspend fun MusicDatabase.visibleHistoryPage(
    limit: Int,
    offset: Int,
    query: String,
    sortMode: HistorySortMode,
    direction: SortDirection,
    catalogArtistIds: Boolean = false,
    preserveUnicodeOrder: Boolean = false,
): List<StoredHistoryRow> =
    visibleHistoryRows(limit, null, null, null, catalogArtistIds, query, sortMode, direction, offset, preserveUnicodeOrder)

suspend fun MusicDatabase.visibleHistoryIds(
    query: String,
    catalogArtistIds: Boolean = false,
): Set<Long> =
    withContext(Dispatchers.Default) {
        withHistoryStatExclusions {
            val accountKey = visibleHistoryAccountKey()
            val context = currentCoroutineContext()
            if (query.isNotBlank()) {
                return@withHistoryStatExclusions dao()
                    .historyOrderRows(
                        historyStatsQuery(
                            "SELECT e.id, $HISTORY_TITLE AS title, COALESCE($HISTORY_ARTISTS, '') AS artists, " +
                                "$HISTORY_ALBUM AS album, " +
                                "e.timestamp AS playedAt, CASE WHEN e.playTimeKnown THEN e.playTime ELSE NULL END AS playTimeMs, e.remoteOrder",
                            Long.MIN_VALUE,
                            Long.MAX_VALUE,
                            catalogArtistIds,
                            latestHistorySongFilter(null, null),
                            suffixArgs = listOf(accountKey, accountKey),
                        ),
                    ).filterAndSortHistory(
                        query,
                        HistorySortMode.DATE_LISTENED,
                        HistoryOrderRow::title,
                        HistoryOrderRow::artists,
                        HistoryOrderRow::album,
                        HistoryOrderRow::playedAt,
                        HistoryOrderRow::playTimeMs,
                        checkCancelled = { context.ensureActive() },
                    ).mapTo(mutableSetOf()) { it.id }
            }
            dao()
                .historyIds(
                    historyStatsQuery(
                        "SELECT e.id",
                        Long.MIN_VALUE,
                        Long.MAX_VALUE,
                        catalogArtistIds,
                        latestHistorySongFilter(null, null),
                        suffixArgs = listOf(accountKey, accountKey),
                    ),
                ).toSet()
        }
    }

suspend fun MusicDatabase.historyHasRemoteTokens(ids: Set<Long>): Boolean =
    ids.chunked(500).any { dao().historyTokens(it).any(String::isNotBlank) }

data class HistorySnapshotCredit(
    val songId: String,
    val artists: String,
    val artistNamesJson: String?,
)

data class HistorySnapshotNames(
    val title: String,
    val artists: String,
    val artistNamesJson: String?,
)

data class HistoryCatalogNames(
    val songId: String,
    val artists: String,
)

data class HistoryOrderRow(
    val id: Long,
    val title: String,
    val artists: String,
    val album: String?,
    val playedAt: Long,
    val playTimeMs: Long?,
    val remoteOrder: Int,
)
