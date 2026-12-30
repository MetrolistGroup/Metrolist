# InnerTube integration

## Dependency development

`innerTubeXVersion` in `gradle.properties` pins the hosted artifact from [InnerTubeX](https://github.com/MetrolistGroup/innertubex). App builds do not need its source checkout.

For dependency development, choose one substitution:

- `-PuseLocalInnerTubeX` uses the sibling `../innertubex` composite build.
- `-PuseMavenLocalInnerTubeX -PinnerTubeXVersion=<local-version>` uses Maven local.

These flags do not alter hosted pins. QuackJS handles signature and throttling transforms separately from PO-token attestation.

## Content locale

`GlobalYouTube.contentLocale` retains the resolved content language, including region and script subtags. Shazam, Paxsenix lyrics, subtitle preferences and Last.fm use it. Subtitle selection tries the exact tag, then its primary language, while preserving the preference for manual captions over automatic captions. Saved `lastResolvedContentLanguage` also retains this tag for artwork and artist lookups.

When YouTube Music does not serve the system region, `closestContentCountry` picks the alphabetically first served region with a locale in the same language, preferring the same script. If no served region uses that language, it sends `US`, as the maintainer decided in [#5150](https://github.com/MetrolistGroup/Metrolist/issues/5150).

Only the InnerTube locale maps the language to a YouTube-accepted `hl`, trying the full tag, its first two subtags and then the primary language. The isolated song-details request applies the same mapping. YouTube response date parsing, Home cache signatures, playback diagnostics and search suggestions use the request locale. Discord labels and display number/date formats use the app or system locale.

If no tag is accepted, `hl` is blank and InnerTubeX v0.13.1 or later leaves it out of the request context, so YouTube picks the language from the IP address and request headers.

## AI-generated music

When Hide AI-generated music is on, Metrolist checks visible songs in the background. Search and batch queue responses omit the label. An anonymous Android Music `next` request asks only for the current video ID and the disclosure links on player badges. Metrolist checks the ID and YouTube's audio disclosure link, which stays the same across languages.

YouTube's badge reads "This audio was altered or fully generated using AI", and music partners use it for both fully and partly generated tracks, so the label is not proof that a song is fully generated. `BlockedContent.feedSnapshot()` hides labeled songs from feeds: Home and browse sections, Speed Dial, radio and autoplay additions, search suggestions, playlist suggestions and the queue's suggested tracks. `BlockedContent.snapshot()` leaves them in the user's playlists, liked songs, library, history, statistics, queue, album and artist pages (including their browse pages and "See all" lists) and search results, where song rows show an AI badge. A song the user picks to start a radio stays in that radio.

A tagged song can appear briefly in a feed before the check finishes. The app remembers tagged songs for the session and caches negative results for an hour. If a check fails, the song stays visible. The app retries once after a minute if the row is still on screen. The separate AiSList artist cache still works offline and hides those artists everywhere. The Library keeps every playlist the user created or saved, because YouTube gives only the creator's display name and the user's own name can equal a listed handle. Editable playlists are exempt from the list on every page. Turning the switch off disables both filters and the badge.

## Pagination

App callers use `shared/src/commonMain/kotlin/com/metrolist/shared/api/YouTubeRepository.kt`.

- Playlist page flows are cold and emit deltas without prefetch. `first()` must not request continuations. Resume from the saved cursor and preserve duplicates by song ID plus playlist occurrence ID.
- Generated mix continuations have no final page. Whole-playlist actions use the loaded pages as a finite snapshot, and a cache refresh replaces the previous batch. Normal playlists and albums still load every page.
- Consumers sharing a playlist cursor reuse successful deltas. Failure or cancellation leaves it retryable. Keep account/session checks around reused results.
- Playlist cursors retain the first response's visitor for continuation requests, including during a region override. This visitor stays with the cursor and does not replace the global session visitor.
- Podcast pagination follows distinct continuation branches and deduplicates episode IDs. Retain sibling tokens and failed cursors. Playlist, playlist-suggestion, album and podcast cursors accept the selected account's delegated page when discovery finishes, while other session changes cancel pagination. Whole-podcast actions need every episode.
- Interactive browse/Home shelf loaders request first pages with `loadAllPages = false`. Resume shelf cursors before outer cursors, preserve response order and retain failures for retry.
- `PlaylistPage.isOffline` marks an incomplete local snapshot. It cannot replace full stored membership, remote counts or account likes. Liked-song sync disables offline fallback.
- Signing out keeps likes on saved library songs and local files. Only the same account can sync pending votes and edits made while signed out. A first login still imports guest likes.
- Playlist queues finish continuations before recommendations. Full-queue consumers, including synchronized playback, need complete snapshots. Respect cancellation and Auto load more when accepting in-flight results.

Artist failures retain available offline data. Without it, propagate the original error and log the response stage/status without bodies or credentials.

Greyed browse rows with a title and duration remain eligible for playback, including rows whose title opens a Premium dialog. That restriction describes the browse client; the stream resolver can try other clients. Deleted and private placeholders without playable metadata stay unavailable.

## Search

All and Tracks use the public YouTube Music catalog with the selected content locale. Signed-in results can omit original recordings even with a fresh visitor ID. When a signed-in user records search history, Metrolist also submits the query to their account in parallel. It uses that response only if the catalog request fails. Pausing history skips the account request. History refresh and deletion wait for pending account requests even after search stops waiting for fallback results. If the HTTP request times out, only YouTube Music knows whether it recorded the query.

Tracks pages reuse the catalog visitor and continuation token without changing the account session. Loading another page does not submit the query again. Other filters still use the account when history is on. After a content-region change clears the visitor ID, those filters fetch a replacement before searching.

Home and submitted searches distinguish HTTP failures from transport failures. InnerTube HTTP errors show the response status without connection advice; I/O failures and request timeouts keep connection advice. Other failures use a generic retry message. Home and Search retain an error category and format its text when displayed, so changing app language does not require another request. Search keeps local fallback results alongside the online error. HTTP 400 alone does not establish that the selected content country is unsupported, so these messages do not diagnose a region or change content settings.

A failed Home load keeps the content already shown. The inline error appears only when the feed is empty, and a manual refresh that fails over existing content reports it in a toast or snackbar on mobile. `HomeViewModel` retries a failed load up to five times over about two minutes, and again when the mobile app returns to the foreground or the network reconnects.

Playlist imports look up YouTube IDs directly. If the requested recording is unavailable, the importer leaves it unmatched. For tracks without an ID, the importer searches by title and any artist and album information available. It can retry without the album and with simplified credits. Each search checks the original title, artist credits and recording version. When both durations are known, they must agree within five seconds.

Without an artist, the importer accepts only one distinct exact title match across all searches. An unsupported link needs both a supplied title and artist. The importer skips titles inferred from URLs and paths, including on retry.

The matcher reads version labels in the title and album together. For example, `2011 Remaster` and `2011 Remastered` describe the same edition. A missing or conflicting year, venue or remixer leaves a requested version unmatched. YouTube Music often omits remaster labels, so an unlabeled recording can stand in for a requested remaster when both lengths are known and agree within two seconds.

Each song starts checked. Search filters the visible tracks by title, artist or album. **Select all results** changes only the visible rows. In account imports, playlist checkboxes toggle whole playlists and the footer counts all selected entries. Empty selections are excluded. Deselecting even one track disables whole-playlist copying.

**Select missing** compares the source against the destination by ID, or by recording when the source gives a title and artist. It uses the same version checks as matching. For a synced destination the comparison requires a live playlist response. In a batch, the option appears only for one editable playlist of the same name and destination type, with no duplicate source name. Confirm the update to add the selected tracks there. **Undo** restores the previous selection and the default of creating a new playlist.

When a playlist of the same name exists, you can continue into it if it is editable and matches the chosen destination type (local or synced). After a restart, the importer checks matches saved in `import_track_match` for that provider and playlist. It reuses a recording without searching when the credits, version, explicit rating and duration still agree.

Each source entry keeps its own outcome. An offline copy can satisfy an explicit YouTube ID only if the ID matches. Other failed lookups remain separate from searches that completed without a match. The importer saves successful matches in source order and creates no playlist if none matched. Cancellation and account changes stop the import.

Reviewed synced playlist imports keep the first selected occurrence of each YouTube Music recording and skip subsequent copies automatically. Repeats alone do not open review. During review, choose **Change** to use a different recording. Matching the same recording in different playlists does not trigger a warning. Local playlists retain repeated entries.

Synced imports send up to 100 distinct recordings per edit. Each repeated ID starts a new edit to preserve its position. Whole-playlist copies require a fresh source list matching the selected IDs in order.

For a temporary failure the importer respects the server’s retry delay, up to 15 minutes. When a save fails or has incomplete receipts, the importer checks the destination online and counts each occurrence. It retries only missing recordings, splitting rejected groups to isolate individual failures. If verification fails or five individual songs fail consecutively, it stops sending edits for that playlist. Confirmed songs are saved even on cancellation. When every unconfirmed entry is an extra copy of a confirmed recording, the message identifies those repeats separately. The import details show confirmed and unconfirmed counts. On desktop and Android, open the missing songs list to see affected tracks when available.

Reviewed imports use the existing YouTube Music visitor for song searches with account history off. Automatic text searches run one at a time across imports. Spacing starts at 350 ms and gradually increases to 950 ms during sustained searches. Following a block, searches start 2 to 5 seconds apart and gradually speed up as requests succeed. On transient failures the matcher retries after half a second and then one second.

HTTP 429 and Google's HTTP 403 page about automated queries pause automatic searches. Other 403 responses affect only the current lookup. Pauses start at 30 seconds and increase to five minutes on repeated refusals. A longer server-provided `Retry-After` takes precedence. Direct ID lookups have a separate limit.

If any selected tracks still need a match, **Review matches** opens after the initial pass. **Needs review**, **Ready** and **Skipped** separate unresolved songs, accepted recordings and exclusions. **Skip** can be undone from **Skipped**. Songs interrupted by a limit or a lost connection stay checked. Matching resumes in the background when the pause ends and the network is available, even if the review is hidden. Repeated refusals eventually stop automatic retries. **Retry** checks only selected unresolved songs. You can stop retries, choose recordings, uncheck songs or import the ready songs at any time. Late results preserve manual choices. The review waits for confirmation before saving. Fully matched selections proceed directly to saving.

Before a playlist has been saved, reopening the same import can still reuse successful automatic matches. The device stores up to 1,000 matches for 24 hours, saving every 20 new matches and at the end of each pass. Reuse requires the same source metadata, account and locale. Direct references, failed searches and manual choices stay out of this cache. It is excluded from backups.

Opening **Choose** or **Change** shows the recordings found during matching. Submitting a manual search uses the Songs tab’s account and search history settings. It can show matching offline recordings if the online request fails. The picker keeps the original suggestions available and leaves the import cooldown unchanged. Automatic matching never records searches in the listener’s history.

Previews play on the device where the listener opens the picker. Normal local playback pauses and resumes. When another device, a listening room or a sleep timer controls playback, the picker temporarily silences the local player while its timeline continues. It sends no pause or resume command to the session.

Android runs the import in a foreground service. Desktop and iOS use the app scope. iOS can suspend the app after its background time expires. Closing the app stops the import. Spotify imports without interactive review use one ordered queue and save after every 100 source entries. The queue reports checked and saved counts and keeps committed batches on interruption. Reviewed imports wait to save until the user has finished choosing recordings.

An album match takes priority, followed by the explicit label of the source, when it has one, and the closest duration. If several results still tie, the importer checks whether their credits, track numbers, explicit labels and durations are consistent with copies of the same recording. It leaves ambiguous versions unmatched.

Android, desktop and iOS request suggestions while the user types and load results on submit. `SearchSuggestionLoader` starts at most one request every 300 ms, keeps at most two in flight and always requests the latest text. Failures double the interval up to 9.6 seconds. Text already requested since the field was last empty or submitted comes from memory. Only an empty field shows the search start page. Nonempty input keeps the suggestions page, which never lists the typed text itself. Existing suggestions stay visible while their replacement loads or fails. Clearing, submission and edits shorter than two characters discard remote suggestions; cancelled requests cannot publish old suggestions, and a late response never replaces a newer one.

Desktop inline search uses the shared loader and does not start a separate preview search.

### Spotify and Apple Music links

`parseExternalMusicLink` finds a Spotify or Apple Music link in search text, a shared message or an opened URL. Episodes, shows and other link types stay ordinary searches. `MusicLinkResolver` reads the title, artist, duration and explicit flag without an account. Spotify data comes from the public embed page that playlist import also uses, and `spotify.link` addresses are followed first. Apple Music data comes from the iTunes Lookup API with the link's storefront, or the content country when the link has none.

The resolver then searches YouTube Music. A song opens only when its title and artist match and its duration is within five seconds, with the source's explicit flag preferred. Guest credits, soundtrack names and edition suffixes such as "Remastered 2011" and "Deluxe" may differ, but live, remix and other versions may not. YouTube Music adds a translation to titles in other scripts, such as "結び - musubi", and the resolver ignores it. The services can also spell an artist in different scripts. Then only the top result can match, with the same title and a duration within two seconds. The user's content filters apply to the results before matching. Without a match, the app searches for the title and artist instead of guessing.

Pasting a link shows the match in the suggestions, and submitting it opens the match. Playlist links go to the playlist importer through `PendingPlaylistImport`. On Android the user must allow these domains in the system's link settings, because only their owners can verify them.

## Home

Home projects API renderers through shared models. Preserve shelf order, header endpoints, subtitles, durations and continuation ownership. Card shelves retain parent collections and child tracks through existing cards. Rich preview layouts need matching response data before implementation.

Home shelf pages use two columns for collections and artists, full-width 16:9 cards for video shelves, and rows for songs or mixed content. They retain the shelf items while loading its continuation or browse endpoint. Android and the shared mobile host retain page loaders with their navigation entries; paging failures keep the cursor for retry. Page identity includes the feed endpoint, chip parameters and shelf identity. Shelf More endpoints take precedence over header links. Artist header links never replace shelf contents with an artist page; a filtered shelf without its own endpoint parameters or cursor shows its existing items.

Quick picks reuses a source shelf's browse endpoint and continuation only when that shelf contains every displayed pick. Local recommendations that only overlap an API shelf keep their existing songs when expanded. Without an endpoint or continuation, the page ends without a network request. Songs present in the "Heard in Shorts" shelf are always excluded from Quick picks while remaining in the "Heard in Shorts" shelf when it is visible.

Signed-in, unfiltered Home fetches only missing moods and genres from Explore after its last continuation. Existing main-feed moods skip that request. The moods shelf stays at the end of the main feed, before any separately appended feeds. No other Explore shelves enter signed-in Home.

Mobile API library shelves show saved music albums while podcast shelves remain separate. Filter by browse ID and shared model type, never translated titles. Desktop excludes library/local-only sections under the [agent rule](../AGENTS.md#implementation-rules). Speed Dial is allowed.

Home cache identity respects account, locale and browse policy. Visitor publication must pass InnerTubeX's session compatibility check before accepting an in-flight response.

Authenticated Home, playlist, shelf and podcast requests reject signed-out responses before publishing or caching their content. YouTube Music can report this through `responseContext.serviceTrackingParams`, with `GFEEDBACK`'s `logged_in` set to `0`, without the older `mainAppWebResponseContext.loggedOut` field. A rejected response rechecks the account menu. Every signed-in request that gets a 401 uses the same verification policy, including the account list, votes and playlist edits. The account menu must return a 401 or an explicit signed-out response twice, one second apart, before Metrolist ends the active session. An unavailable account check or a 403 keeps the session. YouTube can deny a request while the account is still signed in. The stored credentials stay in place until the user signs in again or signs out. Intentionally anonymous browsing still accepts signed-out feeds.

Home diagnostics record HTTP status, whether login was requested, credential and visitor presence, region override and shelf counts. They omit credentials and content. A generic feed alone does not establish that YouTube treated a request as signed out.

On mobile, signed-out users and users with Classic recommendations enabled get unfiltered Home Quick picks from local listening history: songs related to recently played tracks plus a few forgotten favourites, stripped of blocked entries, non-musical videos and podcasts before sampling. Filtered Home shelves and their continuations keep API-first selection. Qualified local plays fetch related music for these picks, and new history results rebuild the shelf without a Home reload. API picks remain the fallback until local recommendations are available. When local recommendations are active, unfiltered Home continuations retain the current Quick picks, using API picks only if the current list is empty. Restored snapshots rebuild picks for the current mode, falling back to the snapshot's saved picks when its shortened feed has no API shelf. Signed-out recommendation selection does not enable Classic radio. Desktop Home keeps its API-only discovery selection.

Legacy settings migration and backup imports convert `SYSTEM_DEFAULT` and lowercase `system` to `SYSTEM` for app language, content language and content country. Invalid saved content languages and countries return to the system locale before requests, including settings already migrated to v14. Language validation uses the platform locale catalog and bundled resource tags. Imports also clear v13's literal `null` visitor data without discarding valid session values. Failed restores keep their exact settings snapshot.

Artist subscriber and monthly-audience counts use the same extractor without consulting the app or content locale. It preserves YouTube's digits, separators and compact unit, including counts after a translated label. Unknown or ambiguous formats retain YouTube's full text and omit the app's audience label. The shared Compose artist page, About view, menus and song details use that distinction on Android, desktop and iOS. Captured request pairs and refresh instructions are in [test fixtures](test-fixtures.md#artist-audience-counts).

## Brand-account sessions

Sign-in validates the selected channel with the page ID from the account picker and stores both together in secure settings. Desktop uses that saved session for the first sync. If the page is still unknown after sign-in or restore, library and history refreshes can retry discovery in the background. History retries once if the brand page or initial visitor data arrives during a sync. The library also retries when the initial visitor data arrives.

Playback reports wait for discovery and restart with fresh tracking data when the page becomes available. Paused sessions keep their queued reports until playback can start a replacement or ends. Installing the page also refreshes Home and the library. Signed-in search requests and initial album, artist, playlist and podcast requests retry when visitor publication or brand-page installation cancels them before publication. Account information, user-playlist discovery and song-album lookup use the same bounded recovery. Stream resolution accepts an intervening visitor bootstrap and retries within its existing retry and timeout limits; account switches and caller cancellation still cancel playback requests. JSON mutations already identify the selected account through `context.user.onBehalfOfUser` and do not wait for page discovery.

Resolved streams retain the account identity from extraction start. Playback fetches new tracking when that identity changes before the first sample, including for prefetched streams.

Queued listens remain stored until their replacement Start is acknowledged or atomically queued. The pending drain holds replay during that handoff. Pausing reporting discards the same account's held predecessors along with its replacement.

With offline queuing disabled, unresolved discovery suppresses the reporting attempt after its bounded wait. A later playback sample can start another attempt; the timeout never selects the personal account.

Account discovery accepts the initial visitor-data publication while rejecting account and credential changes. Queued pings survive a same-account delegation change that cancels their tracking request.

Session restoration reads and publishes the stored page under discovery's installation lock. The library forces a refresh for an already installed page when its observer starts, as well as for later page changes.

Cookie-only restores recover their account identity in the background. Resolving a personal account preserves cookie-scoped likes, pending votes and custom ordering, then refreshes likes for the resolved session.

Isolated playlist edits and search-history clearing retain the selected account when delegation installs. Completed edits stay successful, without retrying their writes, and membership caches use the accepted session. Duplicate checks retry their membership read once after that installation. Playlist deletion uses the isolated edit path so a successful remote deletion can complete local cleanup.

## Publisher-hosted podcast episodes

YouTube Music hides publisher-hosted podcasts from signed-out users. It answers HTTP 200 without `contents`, the same as for a podcast that does not exist. `YouTubePodcastParser` returns no page for this response, and the repository throws `PodcastUnavailableException` without caching it. Signed-out users see that some podcasts only load when they are signed in.

For signed-in Android playback, the player requests the episode through WEB_REMIX with the watch page signature timestamp while normal extraction runs. If YouTube Music returns publisher audio for that episode, Media3 streams it over HTTPS without YouTube cookies. The player checks each redirect and requires public addresses. Publishers that ignore range requests can still play, but resuming may require reading the skipped audio.

Android skips automatic caching for publisher audio. Casting and downloads still require supported YouTube streams or local files.

## Audio counterparts

Video-to-audio results stay in memory for five minutes when found and seven days when missing. Failed counterpart or metadata lookups do not create missing entries. Changes to the account, content locale or content filters invalidate these track results.

Video-to-audio lookup prefers YouTube's explicit counterpart and rejects changes between studio and alternate versions. Search fallback requires the complete title after artist-prefix and presentation-decorator removal and an exact artist name or shared artist ID. Known durations use the existing music-video ratio and intro/outro limits; the audio track may exceed the video's duration by at most 30 seconds. Matching tracks rank by shared artist ID, audio type, closest known duration and search order. The selected video stays when the title names a live performance, remix or other alternate version. Title normalization preserves Unicode combining marks. Audio-to-video selection rules and counterpart position maps remain unchanged. With music videos off, Android plays the video's own audio. The player can still look for a matching track to get metadata. With videos on, Song mode can use a matching audio track. A video with a live type and no positive duration skips the audio track lookup. Recordings with a positive duration keep the usual matching rules.

## History and uploads

Imported history keeps localized absolute date-bucket labels and server row order. Refresh repairs matched remote rows without overwriting measured local timestamps. Date buckets count in daily/total statistics, not hourly charts. Preserve offline labels and cancellation during synchronization.

Uploads require authenticated identity propagation through browse and playback. Local parser fixtures cannot establish live account response shapes or immediate upload visibility. Upload tests mutate the account; run them only with explicit authorization.

## PO tokens

Web SABR requires video-bound GVS attestation from the current watch page. Pair its challenge and `EVENT_ID` from that page. Player attestation uses a separate visitor-bound token. Redirects stay disabled; page-bound watch requests use `app=desktop`.

Providers advertise capabilities. Do not substitute a token minted outside a real page for webpage attestation, because YouTube's media servers refuse it.

A CDN 403 for an explicitly untokenized `_nopo` profile excludes that profile without discarding unrelated cached attestation. Tokenized or unidentified profiles invalidate attestation. Retain provider cooldowns, bounded mint deadlines and account/visitor validation.

Android and desktop start audio with VISIONOS 0.1, which plays complete songs without a PO token. It is anonymous, so a signed-in account that may have Premium starts with the web clients, where it can get a higher bitrate, unless its audio quality is Low. iOS also starts with the web clients, because YouTube refuses visionOS requests on reused connections and InnerTubeX cannot close them on iOS. `TokenlessStreamRenewal` does not replace a VISIONOS 0.1 stream.

Each account refresh reads the membership from YouTube Music's account menu. An entry that opens `/music_premium` is the "Get Music Premium" offer and means a free account, also for Premium Lite, which does not include music. "Paid memberships" (`SPmemberships`) without any Premium offer means Music Premium. Anything else stays unknown and plays like Premium, because calling a Premium account free would lower its bitrate. The result is saved with the session's fingerprint, so another account or brand page starts as unknown. A new subscription counts from the next account refresh. YouTube served the offer in this form in December 2026. The "Paid memberships" entry comes from other public clients, and nobody has checked it on a Premium account yet. The playback log shows the result as `musicMembership`. Do not pass it to `ContentHints.withPremium`: that hint skips PO tokens, and YouTube cuts the stream short when the account has no Premium after all.

After a web-token rejection, audio requests try tokenless VISIONOS 0.1 first on every platform. If a tokenized or SABR profile was already rejected for the same song, they try `IOS_PRODUCER` next, because the remaining web clients carry the same rejected token. A failed probe continues through the normal clients. Video and YouTube canvas requests keep their video requirement and skip this audio-only preference.

If the preferred clients fail for any reason, including a redirected watch page or a transport error, automatic playback still tries the deferred visionOS clients. They can request a stream without the watch configuration. Rate limits still stop extraction.

`ExtractionCooldown` pauses extraction after HTTP 429, and after repeated 408 or 5xx answers. It watches responses on the shared engine, because InnerTubeX sends anonymous requests through clients that inherit the engine but not our plugins. Requests that never got an answer do not count, because they point at the connection and not at YouTube.

A 403 pauses extraction only when a player request gets Google's HTML page about automated queries. The pause is 30 seconds, then 60 seconds after each further refusal, and the first song resolved after it clears it. Any other 403 can concern one song, the session or a PO token, so it keeps its normal fallbacks. A blocked search does not pause playback, because YouTube can block searches alone.

The client attempts in a playback report are not a count of requests. An extraction makes several passes, and a pass that would repeat a failed request records the earlier failure again without sending it.

Stream URLs carry their deadline in server time. InnerTubeX converts it with the `Date` header of the player response, so `PlaybackResource.expiresAt` is on the device's clock. Compare it with the device clock and do not correct it again.

Android and desktop playback allow InnerTubeX's progressive transport, which iOS, downloads and canvas requests do not. `IOS_PRODUCER` needs no PO token, but YouTube only returns muxed 360p itag 18 for it, so selection tries it after every other healthy client. `PlaybackResource.isMuxedProgressive` keeps those files out of the persistent song caches, so a later play resolves a full-quality stream again.

iOS playback capabilities exclude WebM video for AVPlayer. The format constraint applies before ranking and cipher processing, so a WebM stream cannot displace compatible MP4 video when available. HLS remains available, and video selection does not change the active audio stream's quality.

YouTube Music video canvas over SABR plays from the start only. Short-clip seeks and clip preparation stay disabled for SABR because mid-video requests often stay on protection status 2 with no media and fail as `ATTESTATION_REQUIRED`. Direct video canvas can still use short clips.

InnerTubeX runs the attestation. The app supplies only the page it runs in: `MetrolistPoTokenService` on Android, `IosPageBoundTokenRuntime` on iOS and `DesktopPageBoundTokenRuntime` on desktop.

With crash reporting enabled, `PlaybackClientStats` counts resolve outcomes per client profile and playback successes and failures by category. It stores only catalog profile IDs and counters, never video IDs. Every fifth launch Android and desktop send one Sentry log per profile and reset the counts; sum `playback.play.ok` and `playback.play.fail.*` by `playback.profile` in Sentry Logs to compare clients. iOS counts locally but does not send them yet.

## SABR

`SabrAudioStream` can mint alongside an untokenized bootstrap. Later requests attach the ready token in streamer-context field 2. Before requesting beyond 80 seconds of media, or after PENDING/REQUIRED protection status, wait within the mint's 30-second bound. Failure retains attestation recovery.

Playback validates overlapping ranges against emitted bytes. Identical repeats after seeks are valid; changed bytes fail. Forward and backward discontinuities are allowed. One response without media progress or safe readahead is allowed for initial server backoff; repeated lack of progress triggers recovery. Video and download streams have separate limits.

`shareCachedDataFrom` requires an unopened replacement with the same encoded representation. Reference-counted storage is shared, but each stream owns its cursor, producer and failure state. Gaps are incomplete streams, not EOF. Normal producer completion must cover the expected duration when timestamps are available.

Android closes storage off the playback thread. Video hiding must wait until the initial container probe completes. Reattachment resumes from the audio clock with seek preroll and retained bytes. See [cache transfer rules](audio-cache.md#formats), [iOS preparation](ios-opus.md#capture-limits) and [error policy](playback.md#error-policy).

## Live stream classification

Player metadata uses current-live flags or an HLS-only response without a finite duration. For queue, browse and search songs, a live badge takes priority when the parsed duration is missing or zero. `isLiveContent` alone does not mark an active stream. Recordings with a finite duration keep seeking and the normal client fallback, including saved songs with a live performance type. Confirmed live playback clears the song duration so extraction and player controls use the same classification.

Stream resolution uses the same rule for Android HLS responses. Extracted streams retain finite durations from client metadata, SABR or the queued song. Playback resources carry the resolver's classification; client profiles and URL markers alone do not mark a song live.

## Live tests

`Live*` tests under `shared/src/desktopTest/kotlin/com/metrolist/shared/youtube/innertube/` contact YouTube. They require explicit opt-in and never run in CI. Supply `INNERTUBE_TOKEN_BASE64` through the environment or untracked `local.properties` for signed-in probes. Never commit credentials or unsanitized traces.

Run `./gradlew :shared:desktopTest --tests '*<suite>' <flags>`.

| Suite | Enable flags |
| --- | --- |
| `LiveInnerTubeClientMatrixTest` | `-DrunLiveInnerTubeClientTests=true`; add `-DfailLiveInnerTubeClientFailures=true` for per-client failures |
| `LiveYouTubeRepositorySmokeTest` | `-DrunLiveInnerTubeClientTests=true` |
| `LiveInnerTubeClientBenchmarkTest` | `-DrunLiveInnerTubeClientBenchmarks=true -DinnerTubeBenchmarkIterations=5` |
| `LiveInnerTubePlaybackMatrixTest` | `-DrunLiveInnerTubePlaybackMatrix=true` |
| `LiveIosSabrAudioTest` | `-DrunLiveDesktopSabrPlaybackTest=true` |
| `LiveSignedOutPlaybackMatrixTest` | `-DrunLiveSignedOutPlaybackMatrix=true` |
| `LiveUploadedSongTest` | `-DliveUploadFile=<local-file>`; uploads, decodes and deletes that track |

For signed-out runs, use `-DinnerTubeSignedOut=true`. Upload probes need a new file at least 30 seconds long. Preserve minimum probe delays. Reports go to `shared/build/reports/live-innertube/`; playback reports include sanitized HAR output. A player response alone does not verify audible playback.

## Backend verification

Run affected [platform checks](checks.md#platform-checks). Relevant suites are the parser tests beside changed code. Fixture sources and limits are in [test fixtures](test-fixtures.md).
