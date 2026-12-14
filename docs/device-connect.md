# Device Connect

## Availability

Device Connect uses authenticated encrypted JSON under `shared/src/commonMain/kotlin/com/metrolist/shared/deviceconnect/`. It does not use Listen Together protobufs. The audible target owns playback; controllers send commands and display state.

Android, desktop and iOS expose it in Integrations and the player device picker. It defaults off. Disabling stops discovery, listeners, sessions and retries without deleting paired devices.

Connection and pairing changes update the open settings page. Activate a paired device's row to forget it, including with a TV remote. Choose the playback target in the player device picker; pairing alone does not move audio.

A failed start retains the enable preference and offers retry. Discovery failures remain distinct from empty results. Discovery retries and automatic connections to offline paired devices back off from 30 seconds to 10 minutes. Each peer has its own connection delay, which resets after authentication or a network change. The first endpoint failure logs a warning; repeats log at debug level. Desktop uses the system hostname unless a custom device name is set.

Desktop renews mDNS sessions every 10 minutes, closing the old sockets and listeners before opening replacements. TXT lookups use a bounded worker queue and temporary resolvers. Discovery thread failures stop the session and report an error for retry.

Desktop opens at most one IPv4 and one IPv6 mDNS instance per LAN interface, preferring ULA over link-local IPv6. It excludes virtual, tunnel and peer-to-peer adapters. Each instance has a separate host and service name, including its address family. An incomplete record gets one fallback TXT lookup per service appearance. Later TXT updates still arrive through JmDNS's collector.

iOS publishes the same Bonjour service and TXT records with `NSNetService` and browses with `NWBrowser`. Registration, resolvers and the Network framework WebSocket listener stop when Device Connect is disabled or the app session closes, including before database restore. Pair grants stay in the existing Keychain-backed settings store. Session ECDH keys remain ephemeral and never enter preferences.

The native P-256, HKDF and AES-GCM implementation and interoperability fixtures derive from [Alessio Attilio's PR #5317](https://github.com/MetrolistGroup/Metrolist/pull/5317) at `439c4f7f8b35f63f79c20b1e3b005881dc6a7346`, under the project's GPL-3.0 license. iOS AES-GCM currently calls CommonCrypto's one-shot SPI through `deviceCrypto.def`. Simulator tests and a signed-device build must verify that these symbols link and authenticate the shared wire format.

## Direct connections

Device Connect picks a TCP port automatically by default. To keep the same port across restarts, set Fixed server port to a value between 1024 and 65535. Clear the field or enter `0` to return to automatic selection. Changing the port disconnects peers and restarts the listener. If the port is busy, choose another port or free it and tap Retry.

Connect by IP address accepts `IPv4:port` or `[IPv6]:port`. It supports private IPv4, shared IPv4 space `100.64.0.0/10` and local IPv6. For a local tunnel, enter its loopback address and forwarded port. Public addresses and hostnames are blocked. Multicast discovery is unnecessary, but the firewall/VPN must permit peer traffic. Re-enter the endpoint after losing a manual connection.

The same identity handshake, pairing proofs and encryption apply. A default playback device is used only when its authenticated connection is available and there is no active session. Unavailable defaults and local-file queues play locally. Cast and room ownership take precedence. Discovery alone never moves playback.

## Trust and playback ownership

Pairing is mutual and non-transitive. Each new pair needs approval, even within one account. Code-capable peers compare and approve the same code on both devices within a monotonic five-minute deadline. The account fingerprint is a discovery filter, not authorization.

Before transferring to a new target, release existing controllers. They retain paused queues and must connect directly to that target. Release messages apply only to their matching session. Pull-back replies must match the controller's current session in both the message and playback snapshot, so delayed replies cannot end a newer transfer to the same target.

Controllers stop local audio, video and preloads. Only the audible target records listening history and sends scrobbles. Desktop controllers with Discord Rich Presence enabled show the target's playback after it confirms the transfer. Received state uses `setControllerPlayback` without loading media. Null exits controller mode paused and is a no-op on the target. Disconnect and rejected pull-back cannot start local audio.

iOS publishes the followed song, artwork, duration, position, playback rate and queue occurrence to Now Playing without preparing local media. Lock-screen and Control Center commands use the followed queue, and Like applies to the followed song. Buffering and paused snapshots publish a zero playback rate. Retargeting replaces this metadata and cancels artwork requests for the previous song. CLEAR, follower exit and failed provisional transfers clear Now Playing; the existing queue restoration stays paused until local playback is requested.

On iOS, unconfirmed transfer failure restores the prior queue and saved position paused, without counting waiting time as playback. Switching remote targets captures the prior confirmed playback before applying provisional state. Progress updates and deferred pull snapshots cannot change that rollback checkpoint. Choosing this device before confirmation waits for the target's state, then requests a PULL using its confirmed session ID. Local audio resumes only after a matching handoff. If confirmation or handoff is unavailable, iOS retains its prior checkpoint paused. A failed handoff after confirmation attempts to release the confirmed session with playback paused. Late state from the failed target cannot restart following until another transfer to that device is requested. Keep speed and pitch consistent during transfer. Controllers retain their own local volume for later local playback; transfer preserves the new target's volume. Finite volume commands range from 0 to 1 and never reload audio.

Pending transfers remain provisional until the target confirms them, including during progress updates. Confirmation checkpoints the received queue once even if its playback fields are unchanged. Starting or restoring a Listen Together room ends the Device Connect playback session and cancels pending transfers while retaining authenticated peer links for later use.

## Compatibility and queues

Peers need playback version 5. Version 4 and earlier cannot join playback sessions. Version 5 adds REMOVE successor selection and RESTORE_QUEUE playback intent. Authenticated optional capabilities `supportsPlaybackClock` and `supportsPlaybackPitch` default false. Never infer them from unauthenticated state. Queue snapshots also preserve explicit Radio intent, so ordinary queues expanded by Auto Load More retain their repeat behavior.

Send `PITCH` only to a capable target. Snapshots and scalar updates may carry pitch from 0.5 to 2; absence preserves the receiver's pitch. Speed changes preserve pitch. iOS Varispeed edits send `SPEED` followed by `PITCH` when the target supports pitch. Targets without pitch support receive speed alone. Pitch does not affect the clock. Older peers ignore optional JSON fields without a version bump.

Capable peers can send scalar `UPDATE` against an accepted `queueRevision` and nonempty `queueStateId`. Cache misses request full `STATE`. New queues still require occurrence, shareability, scalar and transport-size validation. Preserve duplicate occurrences and revision checks for indexed commands.

Targets include the latest explicit playback selection's revision in `STATE` and `UPDATE` for other controllers. A controller discards pending album playback when that revision is newer than its last accepted state. Automatic advances leave `selectionRevision` unchanged. Older targets omit the field, so their controllers cannot distinguish an explicit selection from automatic advancement.

Legacy peers receive full state on track/scrobble-session changes and one-second progress. Clock-capable peers use immediate changes and less frequent corrections. Clocks honor speed, pause, buffering and duration. Retain scrobble sessions for transfer.

`REORDER` sends a revision-checked permutation containing every queue index once. The target preserves the current occurrence, position and shuffle identity even if playback advances in transit. Android media-session bulk edits are rejected while following another device.

REMOVE may carry `advanceCurrentToSuccessor`, `successorIndex` and `expectedTrackRevision`. A removal with a stale expected track revision is rejected so an intervening track change cannot remove a newly current occurrence or apply an obsolete successor. iOS retains consecutive removals for one Undo action and rejects unrelated queue edits or session changes. Removing again after an unrelated edit starts a new Undo batch and replaces the records offered by the UI. The first local removal after remote control also replaces the remote Undo records; later local removals share the local batch. RESTORE_QUEUE accepts `startPlaying` to restore the playback intent captured when removing entries. With `preserveCurrentTrack`, its `indices` identify the removed entries in the restored queue. The target validates the remaining queue and maps its live current occurrence into the restored order, retaining position, readiness and playing state even for duplicate songs. Older targets ignore this optional restore policy and may reselect the saved track.

SELECT, REPLACE_QUEUE and manual NEXT/PREVIOUS accept `startPlaying` to honor Keep Paused. Without it, selecting a new track still starts playback; natural advancement omits the field and starts playback. Retaining the ready current track also retains its playing state. Older targets may ignore manual skip intent. ADD and PLAY_NEXT carry `preventDuplicates`, which the target applies to its current queue. An omitted or false value allows duplicates. Older targets ignore the new optional field and may still insert duplicates; no playback version change is required.

When an Android user taps a suggestion, SELECT carries `promoteSuggestion` and the destination index. The target marks only that occurrence as manually added, even if playback has advanced since the tap. Ordinary selections leave the source unchanged. Older targets ignore the flag.

PREVIOUS wraps from the first to the last occurrence in Repeat All below the restart threshold. Restarting the current occurrence preserves its playback intent.

The iOS target publishes native readiness changes even while paused and cancels prepared transitions on session entry. It can extend a finite queue at natural completion or manual Next when its Auto Load More policy permits recommendations. Manual Next retains its supplied playback intent when selecting the recommendation. Its follower hides the local sleep timer, while the audible target retains it. Local audio-route changes and interruptions do not control the followed target; deliberate media commands still do. Untitled remote queues stay untitled in local checkpoints, and those checkpoints omit prior local radio context. Pairing approval inherits the mobile app theme on every route.

Optional `canExtendQueue`, default false, reports usable target recommendations under its queue policy. Followers use it to enable Next at the queue boundary without showing their own recommendation rows. When no usable recommendations remain, iOS waits for any active request. If no usable recommendations arrive, it bootstraps again when no continuation exists or requests the continuation otherwise. On Android, desktop and iOS, the staged append must pass shareability and the 8 MiB state limit before consuming suggestions or changing the queue. Android and desktop commit the continuation after acceptance. iOS may fetch suggestions and advance their continuation beforehand; a rejected append retains those suggestions and their successor cursor for retry. A rejected append retains the suggestions and reports the rejection; Next runs only after the extended queue is accepted into canonical state. An empty recommendation result remains separate from a rejected append. The extension handler reports loader exceptions as `UNAVAILABLE` and leaves Next uncommitted.

Optional `playbackError` reports a terminal target load failure for the current session and selected track. A failed selection stays paused with `ready = false`; the follower leaves loading, shows the playback error and can retry with Play. Ordinary paused buffering keeps `ready = false` without an error and remains loading. Replacing the session or selection discards obsolete failures.

Radio replacement can set `preserveCurrentTrack`. A matching ready seed retains its instance and position; otherwise it starts at zero. Older targets ignore the flag and may reload using the supplied position. Queue replacement requires complete snapshots. Partial queues need negotiated continuation ownership, cancellation and acknowledgement before use.

`REPLACE_QUEUE` accepts `songsOnly`, defaulting to false for older senders, to restrict recommendations to songs. New shuffled queues use `preserveHistory = false` so every unselected occurrence remains upcoming. Shuffling an existing queue can still retain its played history.

A `REPLACE_QUEUE` command carries `recommendationsLocked` to keep a selected-song-only queue from expanding on targets that read the field. Those targets apply it before any bootstrap or auto-load and report it in snapshots; a later replacement clears it. Peers that predate the field ignore it and may expand the queue depending on the command's `finite` value and their auto-load setting. Android Auto Radio replacements send repeat OFF so the target and its controllers expand the seed instead of repeating it; a replacement without a repeat override preserves the target's repeat mode. A transient Radio seed lock stays local and is never persisted.

iOS Bonjour discovery admits at most 128 queued, resolving or resolved services, starts at most 32 resolvers at once, and starts queued services when a resolver finishes or is removed. The shared manager retains up to 128 unpaired peers without active connections. Paired peers and active sessions are preserved. Removing a peer releases its endpoint metadata, and callbacks from replaced resolvers cannot publish new results.

## Transport and account identity

Admission allows two unauthenticated incoming connections per source and four total. Preserve capacity for authenticated/outgoing peers. Discovery retains alternate endpoints and does not replace a live authenticated endpoint with advertisements.

Outgoing queues are bounded. Coalesce only adjacent redundant clock samples; preserve state, seek and command order. Assign encrypted sequence numbers and chunk under the send mutex. Disconnect stalled or overloaded peers. Local queue acceptance is not proof of remote delivery.

Normalize personal sync IDs `||account-id` to `account-id` and channel IDs `channel-id||account-id` to `channel-id`. Use one helper for login and pairing. Cache identity by exact cookie and data-sync ID; invalidate on logout or credential changes.

Login retains a valid identity extracted from the WebView. If it is missing, account discovery may recover the identity from exactly one account; multiple accounts require selection. Cookie-only sign-in and restored sessions may also recover the API's selected account. Windows uses the helper credentials for discovery before validating and saving the selected account. An empty selectable list after helper login may reuse its validated identity.

Unresolved account IDs cannot pair. Exchange the `resolved` flag without an account proof so peers can show identity recovery instead of a false account mismatch. Obtain fresh account identity by signing in and selecting the same channel. Never guess a channel or allow unresolved identities. Genuine mismatches stay blocked.

## Verification

Run affected [platform checks](checks.md#platform-checks), including Device Connect protocol, crypto, admission, outbox, chunk and controller tests. Native checks need two clients for mutual approval, reconnect, direct IP, transfer, pull-back, clock correction and queue reordering with duplicate songs. On iOS, also check local-network permission denial, permission changes in system Settings, background suspension and foreground reconnect. iOS may suspend an idle controller in the background; the app restores discovery and authenticated links when it returns. A target that keeps playing uses the existing background audio session.

For iOS Now Playing, follow a target from a fresh launch with no prior local song, then repeat after playing a different local song. Check the lock screen and Control Center for the target's title, artist, artwork, duration, position, speed and queue occurrence. Exercise Play, Pause, toggle, seek, Next, Previous and Like. Pause and buffer the target, change its speed, and use duplicate queue entries. Keep the phone silent and confirm it records no followed listening time or history. Retarget while artwork is loading, including between targets with the same song ID but different metadata or artwork. The prior request must never replace the new artwork. Check CLEAR, disconnect, failed provisional transfer with both empty and populated prior queues, and matching pull-back. System metadata must clear on exit; restored queues stay paused until requested, and confirmed pull-back publishes the resulting local playback. Check a Cast session and a locked Listen Together guest afterward. Actual iPhone behavior for these scenarios remains unverified.

Also check remote removal followed by a local removal before Undo expires, a failed recommendation bootstrap at synced queue completion, and follower Next at a finite queue boundary with recommendations available only on the target. Reject an append that would exceed 8 MiB and confirm neither suggestions nor queue entries are consumed. Force a paused target load failure, retry it from the follower, and switch session or selection before an older load fails. Change speed with Varispeed on and off against targets with and without pitch support. These runtime cases remain unverified.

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
