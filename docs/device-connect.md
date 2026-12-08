# Device Connect

## Availability

Device Connect uses authenticated encrypted JSON under `shared/src/commonMain/kotlin/com/metrolist/shared/deviceconnect/`. It does not use Listen Together protobufs. The audible target owns playback; controllers send commands and display state.

Android and desktop expose it in Integrations and the player device picker. It defaults off. Disabling stops discovery, listeners, sessions and retries without deleting paired devices. iOS does not expose it because its cryptography is unimplemented.

Connection and pairing changes update the open settings page. Activate a paired device's row to forget it, including with a TV remote. Choose the playback target in the player device picker; pairing alone does not move audio.

A failed start retains the enable preference and offers retry. Discovery failures remain distinct from empty results. Discovery retries and automatic connections to offline paired devices back off from 30 seconds to 10 minutes. Each peer has its own connection delay, which resets after authentication or a network change. The first endpoint failure logs a warning; repeats log at debug level. Desktop uses the system hostname unless a custom device name is set.

Desktop renews mDNS sessions every 10 minutes, closing the old sockets and listeners before opening replacements. TXT lookups use a bounded worker queue and temporary resolvers. Discovery thread failures stop the session and report an error for retry.

Desktop opens at most one IPv4 and one IPv6 mDNS instance per LAN interface, preferring ULA over link-local IPv6. It excludes virtual, tunnel and peer-to-peer adapters. Each instance has a separate host and service name, including its address family. An incomplete record gets one fallback TXT lookup per service appearance. Later TXT updates still arrive through JmDNS's collector.

## Personal library synchronization (local fork)

While both clients are connected, a five-second debounce starts a library sync after collection, rating or listening-history records change. Pairing and reconnection also trigger a sync. The manual Sync library action remains available. Automatic observers stop with the connection and do not keep a closed Android app running.

Manual library synchronization can also transfer Metrolist listening events when **Include listening history** is enabled on both peers. Each event keeps a stable identity and the platform where it was recorded. Statistics offer Total, Phone and PC filters. Total combines measured listening time and play counts from Android and Windows. Plays imported from YouTube and Last.fm remain available through All sources. Existing local plays from older databases have unknown origin and appear in Total. Repeating a synchronization preserves event identities, and deleting a synchronized event leaves a deletion marker for the next exchange.

Android and Windows can manually exchange personal album collections and ratings through a paired Device Connect connection. Both apps must be open on the same reachable local network and support library synchronization. Enable Device Connect in Settings > Integrations, approve the matching pairing code on both devices, then choose Sync library beside the connected peer. This action does not transfer playback.

The exchange uses the existing authenticated encrypted transport and retains its account and pairing checks. It sends collection metadata and references, including remote playlists saved as collection entries, plus album/song ratings. Audio files, downloads, ordinary song playlists and account credentials are not synchronized. No cloud service is involved.

Collections have stable synchronization identities. Independently created collections with the same name remain separate. New memberships are combined; conflicting ratings, names and memberships use the newest change, with a stable tie-breaker. Conflicting order changes use the newest order and retain additional entries. Keep system clocks automatic on both devices. Deletions, including cleared ratings, are retained so reconnecting devices do not restore stale data.

Success requires remote persistence acknowledgement. A disconnect may leave only one side updated; retrying completes the exchange without duplicating entries. Older peers need an update before the action is enabled. Library sync is manual and does not run when either application is closed. Each snapshot is bounded by the existing Device Connect message limit; a library too large for one message reports an error instead of syncing.

## Direct connections

Connect by IP address accepts the listener's current ephemeral port with `IPv4:port` or `[IPv6]:port`. It supports private IPv4, shared IPv4 space `100.64.0.0/10` and local IPv6. Public addresses and hostnames are blocked. Multicast discovery is unnecessary, but the firewall/VPN must permit peer traffic. Re-enter the endpoint after losing a manual connection.

The same identity handshake, pairing proofs and encryption apply. A default playback device is used only when its authenticated connection is available and there is no active session. Unavailable defaults and local-file queues play locally. Cast and room ownership take precedence. Discovery alone never moves playback.

## Trust and playback ownership

Pairing is mutual and non-transitive. Each new pair needs approval, even within one account. Code-capable peers compare and approve the same code on both devices within a monotonic five-minute deadline. The account fingerprint is a discovery filter, not authorization.

Before transferring to a new target, release existing controllers. They retain paused queues and must connect directly to that target. Release messages apply only to their matching session. Pull-back replies must match the controller's current session in both the message and playback snapshot, so delayed replies cannot end a newer transfer to the same target.

Controllers stop local audio, video and preloads. Only the audible target records history/scrobbles and publishes external presence. Received state uses `setControllerPlayback` without loading media. Null exits controller mode paused and is a no-op on the target. Disconnect and rejected pull-back cannot start local audio.

Unconfirmed transfer failure restores the saved position without counting waiting time as playback. Keep speed and pitch consistent during transfer. Controllers retain their own local volume for later local playback; transfer preserves the new target's volume. Finite volume commands range from 0 to 1 and never reload audio.

## Compatibility and queues

Peers need playback version 5. Version 4 and earlier cannot join playback sessions. Version 5 adds REMOVE successor selection and RESTORE_QUEUE playback intent. Authenticated optional capabilities `supportsPlaybackClock` and `supportsPlaybackPitch` default false. Never infer them from unauthenticated state. Queue snapshots also preserve explicit Radio intent, so ordinary queues expanded by Auto Load More retain their repeat behavior.

Send `PITCH` only to a capable target. Snapshots and scalar updates may carry pitch from 0.5 to 2; absence preserves the receiver's pitch. Speed changes preserve pitch, and pitch does not affect the clock. Older peers ignore optional JSON fields without a version bump.

Capable peers can send scalar `UPDATE` against an accepted `queueRevision` and nonempty `queueStateId`. Cache misses request full `STATE`. New queues still require occurrence, shareability, scalar and transport-size validation. Preserve duplicate occurrences and revision checks for indexed commands.

Legacy peers receive full state on track/scrobble-session changes and one-second progress. Clock-capable peers use immediate changes and less frequent corrections. Clocks honor speed, pause, buffering and duration. Retain scrobble sessions for transfer.

`REORDER` sends a revision-checked permutation containing every queue index once. The target preserves the current occurrence, position and shuffle identity even if playback advances in transit. Android media-session bulk edits are rejected while following another device.

REMOVE may carry `advanceCurrentToSuccessor`, `successorIndex` and `expectedTrackRevision`. A removal with a stale expected track revision is rejected so an intervening track change cannot apply an obsolete successor. RESTORE_QUEUE accepts `startPlaying` to restore the playback intent captured when removing entries.

Radio replacement can set `preserveCurrentTrack`. A matching ready seed retains its instance and position; otherwise it starts at zero. Older targets ignore the flag and may reload using the supplied position. Queue replacement requires complete snapshots. Partial queues need negotiated continuation ownership, cancellation and acknowledgement before use.

A `REPLACE_QUEUE` command carries `recommendationsLocked` to keep a selected-song-only queue from expanding on targets that read the field. Those targets apply it before any bootstrap or auto-load and report it in snapshots; a later replacement clears it. Peers that predate the field ignore it and may expand the queue depending on the command's `finite` value and their auto-load setting. Android Auto Radio replacements send repeat OFF so the target and its controllers expand the seed instead of repeating it; a replacement without a repeat override preserves the target's repeat mode. A transient Radio seed lock stays local and is never persisted.

## Transport and account identity

Admission allows two unauthenticated incoming connections per source and four total. Preserve capacity for authenticated/outgoing peers. Discovery retains alternate endpoints and does not replace a live authenticated endpoint with advertisements.

Outgoing queues are bounded. Coalesce only adjacent redundant clock samples; preserve state, seek and command order. Assign encrypted sequence numbers and chunk under the send mutex. Disconnect stalled or overloaded peers. Local queue acceptance is not proof of remote delivery.

Normalize personal sync IDs `||account-id` to `account-id` and channel IDs `channel-id||account-id` to `channel-id`. Use one helper for login and pairing. Cache identity by exact cookie and data-sync ID; invalidate on logout or credential changes.

Login retains a valid identity extracted from the WebView. If it is missing, account discovery may recover the identity from exactly one account; multiple accounts require selection. Cookie-only sign-in and restored sessions may also recover the API's selected account. Windows uses the helper credentials for discovery before validating and saving the selected account. An empty selectable list after helper login may reuse its validated identity.

Unresolved account IDs cannot pair. Exchange the `resolved` flag without an account proof so peers can show identity recovery instead of a false account mismatch. Obtain fresh account identity by signing in and selecting the same channel. Never guess a channel or allow unresolved identities. Genuine mismatches stay blocked.

## Verification

Run affected [platform checks](checks.md#platform-checks), including Device Connect protocol, crypto, admission, outbox, chunk and controller tests. Native checks need two clients for mutual approval, reconnect, direct IP, transfer, pull-back, clock correction and queue reordering with duplicate songs. iOS stubs are not a working peer implementation.

The opt-in `DeviceDiscoveryCpuMeasurementTest` opens real multicast sockets. Set `METROLIST_MEASURE_DISCOVERY=1` and `JAVA_TOOL_OPTIONS=-Djava.awt.headless=true`, then run `:shared:desktopTest --tests '*DeviceDiscoveryCpuMeasurementTest'`. It samples JVM thread CPU time once per second for 25 seconds with discovery off and again after five seconds of discovery. It then checks that two desktop controllers resolve each other's TXT records. This measures discovery and registration without the UI, server or playback.

On a dual-stack LAN, set `METROLIST_TEST_IPV6_DISCOVERY=1` and run `:shared:desktopTest --tests '*DeviceDiscoveryIpv6InteropTest'` headless. This checks that a dual-stack controller and an IPv6-only peer resolve each other's IPv6 endpoints and TXT records through real multicast sockets.

Linux measurements on one Ethernet interface with IPv4, ULA and link-local IPv6, using the same sampler before and after the fix:

| Source | Discovery | mDNS instances | JVM threads | Thread CPU in 25 seconds | CPU, one core = 100% |
| --- | --- | --- | --- | --- | --- |
| `origin/main` at `36bb564b4` | Off | 0 | 9 | 6 ms | 0.0271% |
| `origin/main` at `36bb564b4` | On | 3 | 23 | 34,705 ms | 138.7905% |
| Fixed | Off | 0 | 9 | 7 ms | 0.0286% |
| Fixed | On | 2 | 19 | 6 ms | 0.0243% |

Fallback TXT lookups during startup and measurement fell from 127,294 to 2, one per address family. Before the fix, most CPU time came from JmDNS callbacks and the TXT-fetch worker. A fallback lookup starts another resolver even when data is cached, as shown in [JmDNS's lookup path](https://github.com/jmdns/jmdns/blob/v3.6.5/src/main/java/javax/jmdns/impl/JmDNSImpl.java#L761-L776). Limiting concurrent requests alone did not stop callbacks from starting another lookup after the previous one finished.

Windows and macOS idle CPU measurements remain unverified. The reporter will check the nightly Windows build.

Explicit Radio requests start a fresh seed batch even when the seed is unchanged. Transferring an already populated Radio queue preserves its songs. Queue edits do not restart Radio.

A seed-only explicit Radio transfer requests recommendations even when it replaces an existing Radio session. Desktop shuffle changes preserve an in-flight bootstrap while its session and seed remain the same.
