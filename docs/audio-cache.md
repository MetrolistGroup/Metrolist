# Audio cache and downloads

## Ownership and publication

Playback captures, pre-cache and manual downloads share storage rules. Publish only validated complete audio. Keep temporary files separate from visible entries and replace metadata and files together. Cancellation, cache clear or disabling caching must invalidate pending publication.

Desktop Storage groups the music-video mapping cache with the other cache rows. This resolver cache holds song-to-video lookup records, not media files, so it shows a record count and a clear action rather than a byte limit.

Readers hold leases. Clearing a cache removes future lookup without deleting bytes still used by an attached player. Release the final owner before reclaiming its file. Failed conversion, tagging or replacement retains the existing entry for retry.

Android keeps readable cached and downloaded audio playable when the optional last-access update fails because the database is full. It records a warning and leaves the stored timestamp unchanged. Other database failures still propagate.

## Pre-cache

Pre-cache resolves up to two upcoming audio tracks without taking playback ownership and populates the temporary playback capture directory after 1.5 seconds of playback. On Android and desktop, pre-cache fetches only the first 1 MiB of those tracks' direct streams and skips SABR streams, so skipped tracks cost little data. On Android, a direct-stream track completes once it plays past one-third. Desktop persistent song caching is on by default, and a one-time settings migration turns it on for existing installs. On desktop, the active direct stream completes after 5 seconds (or one-third of shorter tracks); temporary session captures stay capped at 64 MiB while persistent song caching is off, trim back to that cap if persistent caching is turned off, and clear on exit or when the cache limit is zero. Completed captures play directly from leased local files both online and offline under the `AUTOMATIC` and `SABR_FIRST` client modes, bypass when a specific playback client is forced in developer tools, and promote into the persistent song cache only when played and persistent caching is enabled. Preserve queue occurrence identity, cancellation and the configured storage limit. A track change or reordered queue must not publish an obsolete next-track result.

While the song cache is enabled, Android fetches the missing ranges of the current direct-stream capture once playback passes one-third of the song's duration, in the stream's range chunks as playback does, so the song reaches the song cache before it ends while avoiding wasted caching on early skips. It stops on a track change, while offline and when clearing the cache discards the capture. Changing the cache limit keeps the captures that fit the new limit and lets caching under way finish, so the song that plays keeps filling and reaches the cache. Muxed video files and SABR streams are unchanged. In audio mode the buffered part of the seek bar shows how far the song can play without the network: the player's time-based buffer, or all of it once the capture is complete and for cached and downloaded audio. A partial capture does not extend it, because its ranges need not be contiguous and bytes do not map to playback time for variable-bitrate audio. Every seek bar style except Default draws it, as does the Vintage mini player. Default stays the stock Material 3 slider; Standard with buffer is that slider with the buffered part shaded in its own colors.

Mix needs complete songs for analysis, blends and the editor's preview. It reads the cached or downloaded song where there is one. Otherwise it copies a complete session capture, or downloads the current pair when network settings allow, into `automix-sources`, which keeps the four newest songs. A file only gets its final name once its byte count and container are verified. Blends themselves stay in memory.

The song cache total includes these copies, and clearing the song cache deletes them. A file the player still reads is deleted by a later cleanup. Saved transitions and song analyses stay intact. Mix activation and mobile data permission stay on the device when restoring a backup.

## Downloads

Restore download queues before accepting mutations or draining work. Retain completed files when a later transfer or metadata write fails. Preserve existing destinations during replacement and migration. Reconcile missing files without replacing complete remote playlist membership with an offline snapshot.

Android runs downloads in a foreground service that survives closing the activity. If Android kills the process, it can restart the service. When Android denies a start or ends background data sync, queued songs resume the next time the app comes to the foreground. Force-stopping the app requires opening it again.

iOS requests background time while the queue runs. When that time expires, the app cancels the current transfer and retries it on return. After termination, the app restores the queue on launch. Paused and cancelled songs stay stopped on both mobile platforms. An interrupted song can restart from the beginning.

Android downloads allow up to three resource attempts. Desktop also allows three, but a client that YouTube refuses for the first time does not count, so every remaining client gets a try. HTTP rejections reach the stream resolver so it can exclude failed profiles and refresh rejected attestation. SABR downloads on Android and desktop report every attestation rejection to the resolver, also for streams that never had a token, and invalidate attestation before returning the rejection to the retry loop. After a web-token rejection, Android retries use automatic client selection so tokenless audio remains reachable.

Android retries cancellation from an individual stream request while the download worker remains active. Exhausted attempts mark the song failed and let the queue continue. Pause and Cancel also interrupt pending stream resolution. The application event log records download starts and failures.

Playlist download subscriptions and download queues stay on each device. Restoring an older backup ignores its subscriptions and keeps any already on the destination.

The "Keep playlists downloaded" switch is off by default and stays on each device. Tapping Download queues the current songs. On Android and iOS, a manual download can use saved tracks when the remote playlist fails to load. Turning the switch on downloads missing songs from previously downloaded playlists and keeps up with later additions. If a playlist refresh fails, remote additions wait for the next successful refresh. Turning the switch off leaves downloaded files and queued requests in place. Auto download on like and Auto download saved albums and playlists work independently.

On Android, Cancel all in the notification or download queue stops pending downloads and their playlist subscriptions. The queue asks for confirmation first. Dismissing the dialog leaves the queue running. Stop downloading in a partially downloaded playlist keeps completed files and requests shared with other playlists or queued separately. Requests saved before the app recorded their source are treated as separate downloads.

Android remembers which playlists requested a failed song across later download batches. Earlier failures stay out of the current progress and notification counts. If another playlist retries the song, stopping that playlist leaves the original request intact.

Desktop saves audio before fetching optional artwork. If saving the artwork path fails with an I/O error, it logs a warning, retains the completed audio and its previous catalog entry, and attempts to delete the unreferenced thumbnail. Cancellation still stops enrichment and runs its cleanup.

Download queues stay on the device and are excluded from portable settings backups. Android stores the queue separately from the main settings file and migrates an existing queue on first use.

Android repairs missing downloaded artwork at startup and when connectivity returns. A full database or disk defers that optional repair until the next connected startup or reconnect, logs a warning and preserves existing downloads and retained covers. Cancellation and other database failures still propagate.

Desktop downloads run on their own threads. `Dispatchers.IO` has only eight threads on desktop, and the database, playback and the HTTP engine need them. Read response bodies with suspending calls there: a blocking read waits for bytes that need another thread from the same pool, so a few parallel downloads can stop the whole app.

Desktop appends each finished download to `downloads-journal.jsonl` instead of rewriting `downloads.json` for every song. The next start, exit or removal moves the journal into the catalog. Within ten seconds, songs that finish leave the saved queue and songs that fail are marked as failed in it, so Retry and Dismiss still work after a restart. After a crash in that time, the catalog keeps finished songs out of the queue and failed songs get another attempt.

When YouTube refuses the network with HTTP 429 or a block page, desktop downloads wait and try again every 15 seconds. The songs stay in the queue.

Desktop saves pending song requests before starting transfers. A normal exit waits for pending queue changes and cancels transfers. On restart, interrupted requests resume through the normal bounded retry path. Failed requests retain their Retry and Dismiss actions across restart only if they were saved; unsaved failures exist only in memory. Completed songs remain in the download catalog. Stop, Dismiss and removal clear the saved requests when their writes succeed. Stop still cancels work in the current process when writes fail, but requests may return after restart if both the queue rewrite and stopped-ID save fail. This preserves batch progress; an interrupted song's partial audio still downloads again from the beginning.

If the desktop queue JSON is malformed, the app preserves it as a unique `download-queue-unreadable-*.json` file beside the queue and logs the filename before starting a fresh queue. Failed reads or failed preservation still block queue changes.

If desktop cannot decode `downloads.json`, it saves the original bytes beside the catalog as `downloads-unreadable-*.json` before rewriting it. A retry reuses a byte-for-byte match. Recovery skips invalid records and keeps complete entries up to the first syntax error. It leaves audio files untouched. If the catalog cannot be read or backed up, changes stay blocked until a retry succeeds. The first successful load checks which songs already have audio so queued requests can skip them.

Android song-mode playback, preloading and returning from video mode keep the selected recording when its cached or downloaded audio is available, skipping the online counterpart lookup so cached playback starts immediately. Users can still switch between Video and Song mode manually.

Video mode on Android stays on across songs. While online, a downloaded music video or podcast episode still starts from its saved audio, and switching to video in the player streams the picture. Audio that only sits in the song cache gives way to the video stream.

Android and desktop downloaded collections can filter by a library playlist before search and sorting. Selection, playback and removal operate on visible results. Playlist download state uses stored membership, including entries the user has not opened in the current session.

Remote playlist download refreshes store every page of unfiltered membership. Offline playlist pages read those stored entries and list only songs with available audio, or every stored song when none has any. They never send a request. Failed and offline refreshes keep the previous membership.

Album browses store the album description and other editions with the tracks. An album opens from storage without a network request once the last save loaded every track page, every stored track is available offline and that header metadata is cached. Downloaded tracks returned after a failed playlist request are not saved over the album. Albums saved before version 68 of the database refresh once to fill it.

Online album pages also show complete stored metadata before refreshing when some tracks have no offline audio. The refresh loads every track page before replacing that snapshot. A failed refresh keeps the stored page visible and reports the error. Offline opening still lists only tracks with available audio.

## Moving Opus downloads

On the destination device, open Storage and choose **Import Opus downloads**. Select the copied files, even if they already sit in the download folder. Metrolist validates each Ogg stream and saves its own copy. Removing the download leaves the selected file alone. Existing downloads with the same ID are skipped.

New shared Android exports and desktop exports carry a YouTube Music URL in both the comment and PURL tags. Older Android files with the Metrolist vendor and no source URL import as local songs. Their file digest identifies repeat copies. A filename or title alone cannot identify a recording.

Android and desktop keep the Ogg bytes. On iOS 17 and later the importer accepts up to 32 MiB per file and remuxes the Opus packets into MP4 for AVPlayer. The importer does not handle M4A, private WebM files or cache fragments.

## Android v13 recovery

v13.7.0 stored downloads in `files/download` with no eviction and streamed audio in `files/exoplayer` with the configured LRU limit. Both caches used `StandaloneDatabaseProvider` and `databases/exoplayer_internal.db`. `MediaItemExt` and `DownloadUtil` used the song ID as the custom cache key. The download index can also map a custom key back to its request ID. Recovery uses that mapping rather than guessing IDs from suffixes or URLs.

Each cache has a hexadecimal `<uid>.uid` file. Its `ExoPlayerCacheIndex<uid>` table maps numeric content IDs to keys and serialized content metadata, including `exo_len`. Spans live in numbered subdirectories as `<content-id>.<position>.<timestamp>.v3.exo`. `ExoPlayerCacheFileMetadata<uid>` records each span's name, length and last-touch time. The shared `ExoPlayerDownloads` table records request IDs, URIs, custom cache keys, state, start/update times, content length, downloaded bytes, progress and failure/stop reasons. Its states are queued `0`, stopped `1`, downloading `2`, completed `3`, failed `4`, removing `5` and restarting `7`.

v14 lists and offline lookup read Room's `cached_audio` table, not the old cache directories or the song flags alone. The original importer only opened `files/download`. It removed entries even when it skipped them for an unknown length, incomplete coverage or a missing Room song. It did not consult the download index, use Room format lengths or import `files/exoplayer`. It required a full extra copy plus 16 MiB free. A failed song left the startup audit pending; a recent successful audit could postpone a new recovery. Opening SimpleCache with a missing or different content index could itself delete spans before import. `7a760cbf4` repaired download dates; recovery keeps that repair.

Startup now runs recovery after library migration, even if an earlier audit succeeded recently. Recovery reads the Media3 database read-only and atomically writes small span manifests under `files/legacy-audio`. Room indexes complete audio in place, so recovery copies no audio and needs no second file's worth of free space. Playback seeks across spans; cache promotion and folder exports read the same spans in order. A completed download-index entry remains a download even when its audio is in the player cache. Length comes from cache metadata, the download index, Room's format, or the downloaded byte count of a completed request. Coverage must start at zero and reach that length with no gaps, and source file lengths must match the index.

Titles, ordered artists, albums and artwork URLs come from migrated Room songs. Both collections retain the old `dateDownload`; missing dates use the request start time or the span timestamp. Import does not fetch metadata or artwork from the network. Artwork embedded in exported files remains a separate concern.

Recovery never opens SimpleCache or removes legacy audio. Missing indexes, unreadable metadata and failed Room writes retain all spans and keep recovery pending. Other songs still import when one entry fails. Partial, gapped, unknown-length, unmapped and removing/restarting entries remain on disk without being published. Repeated runs preserve existing v14 audio and its dates. Normal removal, eviction or a successful folder export can later reclaim indexed spans. An empty manifest records a handled song so another audit cannot restore audio the user removed. Files already deleted by an earlier app version cannot be recovered here.

If legacy audio is removed after lookup and before a new player opens its spans, source construction reports a preparation failure through the normal bounded recovery path. Recovery resolves remote audio instead of retrying the removed manifest. A player that already opened the spans can keep reading them after cache clear.

Storage screens count indexed audio once. Clearing the song cache removes indexed cache entries, including their legacy spans, and preserves downloaded entries in either old directory. It leaves unclassified legacy files intact. Android system backups exclude legacy audio and recovery manifests, as they do current audio storage.

## Formats

Android shared-folder exports remux WebM/Opus to tagged Ogg Opus and AAC to tagged M4A without re-encoding. New exports embed the retained PNG artwork when it is available, along with title, artist and album tags. Conversion or tagging failure must not publish raw source files. Private storage keeps the original representation. Shared-cache migrations retain originals until replacement files and format metadata commit.

Desktop downloads stream-copy Opus to tagged Ogg Opus and AAC to tagged M4A. Other codecs or failed copies fall back to AAC/M4A transcoding. Temporary JavaCPP tag strings, rational values and frame views are released at their call sites; partially initialized encoders and metadata dictionaries also have cleanup owners.

SABR downloads and incomplete playback captures use validated transfers. Tokenless downloads renew sessions after 45 seconds of media and resume at a segment boundary. A download reads on from its current stream when renewal fails or returns another encoded representation. Reject gaps, changed bytes and incomplete transfers; see [SABR constraints](innertube.md#sabr).

iOS capture validates URLs, redirects, response ranges and lengths. Captures retain session ownership through preloads and crossfades. Cache clear prevents publication while allowing attached readers to finish. Startup removes abandoned session files.

For fragmented AAC with an empty sample table, iOS clears container durations that AVFoundation would count twice. Files with samples in `moov` remain unchanged. Saved catalog duration takes precedence over an inflated file timeline. See [iOS Opus](ios-opus.md) for remux limits and offline priority.

## Animated artwork

Desktop stores media in `animated_artwork_cache` under its data directory and uses the shared disk-cache wrapper. `animatedArtworkCacheSize` defaults to 2048 MiB; zero disables retention.

Finite MP4/WebM files and supported finite HLS playlists have a 32 MiB per-file limit and a 15-second transfer deadline. Live, encrypted, discontinuous and cross-origin playlists keep native URL playback. Active snapshots survive cache clearing until their last reader closes. Session files remain temporary when retention is disabled.

## Desktop auto-download

On desktop, Auto download saved albums and playlists starts downloads only after saving succeeds. Albums finish loading their remaining tracks first. Playlists use complete stored membership or load all pages, and downloads continue after leaving the collection page. Unavailable and blocked songs are filtered through the normal download path.
