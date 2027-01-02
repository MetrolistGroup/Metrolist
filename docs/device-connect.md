# Device Connect

## Availability

Device Connect uses authenticated encrypted JSON under `shared/src/commonMain/kotlin/com/metrolist/shared/deviceconnect/`. It does not use Listen Together protobufs. The audible target owns playback; controllers send commands and display state.

Android, desktop and iOS expose it in Integrations and the player device picker. It defaults off. Disabling stops discovery, listeners, sessions and retries without deleting paired devices.

Connection and pairing changes update the open settings page. Activate a paired device's row to forget it, including with a TV remote. Choose the playback target in the player device picker; pairing alone does not move audio.

A failed start retains the enable preference and offers retry. Discovery failures remain distinct from empty results. Discovery retries and automatic connections to offline paired devices back off from 30 seconds to 10 minutes. A discovered endpoint and a saved address of the same device have separate delays. Delays reset after authentication, after a network change and when the user rescans or opens the Device Connect settings or the device picker. The first endpoint failure logs a warning; repeats log at debug level. Desktop uses the system hostname unless a custom device name is set.

Desktop renews mDNS sessions every 10 minutes, closing the old sockets and listeners before opening replacements. TXT lookups use a bounded worker queue and temporary resolvers. Discovery thread failures stop the session and report an error for retry.

Desktop opens at most one IPv4 and one IPv6 mDNS instance per LAN interface, preferring ULA over link-local IPv6. It excludes virtual, tunnel and peer-to-peer adapters. Each instance has a separate host and service name, including its address family. An incomplete record gets one fallback TXT lookup per service appearance. Later TXT updates still arrive through JmDNS's collector.

iOS publishes the same Bonjour service and TXT records with `NSNetService` and browses with `NWBrowser`. Registration, resolvers and the Network framework WebSocket listener stop when Device Connect is disabled or the app session closes, including before database restore. Pair grants stay in the existing Keychain-backed settings store. Session ECDH keys remain ephemeral and never enter preferences.

The native P-256, HKDF and AES-GCM implementation and interoperability fixtures derive from [Alessio Attilio's PR #5317](https://github.com/MetrolistGroup/Metrolist/pull/5317) at `439c4f7f8b35f63f79c20b1e3b005881dc6a7346`, under the project's GPL-3.0 license. iOS AES-GCM currently calls CommonCrypto's one-shot SPI through `deviceCrypto.def`. Simulator tests and a signed-device build must verify that these symbols link and authenticate the shared wire format.

## Pair with a phone

On a computer or Android TV, open Integrations, Device Connect, then Pair with a phone. A signed-out receiver offers two choices.

- **Sign in and pair** opens Google sign-in on the receiver. Select the same YouTube channel as on the phone, then show the QR code.
- **Pair for playback only** keeps the receiver signed out. Both devices can see the shared queue and control playback. The receiver gets no Google session or library copy.

On a signed-in Android phone or iPhone, open Integrations, Device Connect, then Scan QR code. Allow camera and local network access when prompted. Keep the code private. Close the dialog to cancel it. A code expires after five minutes or the first successful proof. Open a new code if the receiver changes networks.

The devices look for active playback after pairing. An idle device can follow the playing device. To move audio, choose the receiver in the device picker. Forget the device to revoke the saved pairing.

## Direct connections

Device Connect picks a TCP port automatically by default. To keep the same port across restarts, set Fixed server port to a value between 1024 and 65535. Clear the field or enter `0` to return to automatic selection. Changing the port disconnects peers and restarts the listener. If the port is busy, choose another port or free it and tap Retry.

Connect by IP address accepts `IPv4:port` or `[IPv6]:port`. It supports private IPv4, shared IPv4 space `100.64.0.0/10` and local IPv6. For a local tunnel, enter its loopback address and forwarded port. Public addresses and hostnames are blocked. Multicast discovery is unnecessary, but the firewall/VPN must permit peer traffic. The device that entered the address saves it with the pairing once the connection authenticates, and entering a new address replaces it. It then reconnects through that address after a disconnect, restart or network change, and never pairs with a different device that answers there. Forgetting the paired device deletes the address. The address includes the port, so set Fixed server port on the other device if it must stay reachable after that device restarts.

The same identity handshake, pairing proofs and encryption apply. A default playback device is used only when its authenticated connection is available and there is no active session. Unavailable defaults and local-file queues play locally. Cast and room ownership take precedence. Discovery alone never moves playback.

## Trust and playback ownership

Pairing is mutual and non-transitive. Pairing through discovery or direct entry requires approval on both devices, even within one account. Code-capable peers compare the same code within a monotonic five-minute deadline. The account fingerprint is a discovery filter, not authorization.

For QR pairing, showing and scanning the code replace manual approval. The QR contains the receiver ID, local endpoints and a random 256-bit secret. Both peers bind the invitation to the encrypted handshake and prove possession before saving the pairing. The receiver consumes the invitation once under the state lock. Peers reconnect with the saved pair secret scoped to the local identity and the original peer fingerprint. A signed-out receiver can only reconnect to that phone under the same signed-in identity. Signing in on the receiver changes its local identity and requires a new pairing.

Before transferring to a new target, release existing controllers. They retain paused queues and must connect directly to that target. Release messages apply only to their matching session. Pull-back replies must match the controller's current session in both the message and playback snapshot, so delayed replies cannot end a newer transfer to the same target.

Controllers stop local audio, video and preloads. An Android target keeps preloading, so crossfade and gapless transitions work during a session. It changes track locally and publishes the new state to its controllers. It plays each queue entry as shared and does not swap a music video for its audio track. Only the audible target records listening history and sends scrobbles. Desktop controllers with Discord Rich Presence enabled show the target's playback after it confirms the transfer. Received state uses `setControllerPlayback` without loading media. Null exits controller mode paused and is a no-op on the target. Disconnect and rejected pull-back cannot start local audio.

While an Android device follows another device, its media session reports remote playback, so the phone's volume keys send `VOLUME` commands in steps of the Cast volume setting. On Android 11 and later, `DeviceConnectMediaRouteService` also publishes the followed device as a media route and `DeviceConnectMediaRouter` transfers to it. The system media controls then show that device's name, and Android 14 and later also use an icon for its type. Choosing this phone in the system output switcher pulls playback back. Stopping the remote session there pauses the target and ends the session.

iOS publishes the followed song, artwork, duration, position, playback rate and queue occurrence to Now Playing without preparing local media. Lock-screen and Control Center commands use the followed queue, and Like applies to the followed song. Buffering and paused snapshots publish a zero playback rate. Retargeting replaces this metadata and cancels artwork requests for the previous song. CLEAR, follower exit and failed provisional transfers clear Now Playing; the existing queue restoration stays paused until local playback is requested.

On iOS, unconfirmed transfer failure restores the prior queue and saved position paused, without counting waiting time as playback. Switching remote targets captures the prior confirmed playback before applying provisional state. Progress updates and deferred pull snapshots cannot change that rollback checkpoint. Choosing this device before confirmation waits for the target's state, then requests a PULL using its confirmed session ID. Local audio resumes only after a matching handoff. If confirmation or handoff is unavailable, iOS retains its prior checkpoint paused. A failed handoff after confirmation attempts to release the confirmed session with playback paused. Late state from the failed target cannot restart following until another transfer to that device is requested or its connection closes. Keep speed and pitch consistent during transfer. Controllers retain their own local volume for later local playback; transfer preserves the new target's volume. Finite volume commands range from 0 to 1 and never reload audio.

Pending transfers remain provisional until the target confirms them, including during progress updates. Confirmation checkpoints the received queue once even if its playback fields are unchanged. A device that receives `STATE` for a session it does not follow answers with `RELEASE` for that session, so the sender drops it as a controller. Idle devices ask every connected peer for playback with an automatic `ATTACH`. A paused target asks only its controllers, because 14.1 and 14.2 peers never send that `RELEASE` and would otherwise stay listed. If a listed controller answers with its own `STATE`, the target removes it and follows its playback.

Starting or restoring a Listen Together room ends the Device Connect playback session and cancels pending transfers while retaining authenticated peer links for later use.

## Compatibility and queues

Peers need playback version 5 with both authenticated capabilities, `supportsPlaybackClock` and `supportsPlaybackPitch`. Every released version 5 app (14.1 and later) advertises both, and current versions must keep sending them. Version 4 and earlier, including 14.0, stay paired but cannot join playback sessions. Version 5 adds REMOVE successor selection and RESTORE_QUEUE playback intent. Never infer capabilities from unauthenticated state. Queue snapshots also preserve explicit Radio intent, so ordinary queues expanded by Auto Load More retain their repeat behavior.

Snapshots and scalar updates may carry pitch from 0.5 to 2; absence preserves the receiver's pitch. Speed changes preserve pitch. iOS Varispeed edits send `SPEED` followed by `PITCH`. Pitch does not affect the clock. Older peers ignore optional JSON fields without a version bump.

Targets send scalar `UPDATE` against an accepted `queueRevision` and nonempty `queueStateId`. Cache misses request full `STATE`. New queues still require occurrence, shareability, scalar and transport-size validation. Preserve duplicate occurrences and revision checks for indexed commands.

Targets include the latest explicit playback selection's revision in `STATE` and `UPDATE` for other controllers. A controller discards pending album playback when that revision is newer than its last accepted state. Automatic advances leave `selectionRevision` unchanged. Older targets omit the field, so their controllers cannot distinguish an explicit selection from automatic advancement.

Targets send changes immediately and correct the clock every 10 seconds while playing. Clocks honor speed, pause, buffering and duration. Retain scrobble sessions for transfer.

`REORDER` sends a revision-checked permutation containing every queue index once. The target preserves the current occurrence, position and shuffle identity even if playback advances in transit. Android media-session bulk edits are rejected while following another device.

REMOVE may carry `advanceCurrentToSuccessor`, `successorIndex` and `expectedTrackRevision`. A removal with a stale expected track revision is rejected so an intervening track change cannot remove a newly current occurrence or apply an obsolete successor. iOS retains consecutive removals for one Undo action and rejects unrelated queue edits or session changes. Removing again after an unrelated edit starts a new Undo batch and replaces the records offered by the UI. The first local removal after remote control also replaces the remote Undo records; later local removals share the local batch. RESTORE_QUEUE accepts `startPlaying` to restore the playback intent captured when removing entries. With `preserveCurrentTrack`, its `indices` identify the removed entries in the restored queue. The target validates the remaining queue and maps its live current occurrence into the restored order, retaining position, readiness and playing state even for duplicate songs. Older targets ignore this optional restore policy and may reselect the saved track.

SELECT, REPLACE_QUEUE and manual NEXT/PREVIOUS accept `startPlaying` to honor Keep Paused. Without it, selecting a new track still starts playback; natural advancement omits the field and starts playback. Retaining the ready current track also retains its playing state. Older targets may ignore manual skip intent. ADD and PLAY_NEXT carry `preventDuplicates`, which the target applies to its current queue. An omitted or false value allows duplicates. Older targets ignore the new optional field and may still insert duplicates; no playback version change is required. ADD also carries `addBeforeUpcoming`. It places the songs after the current song and the songs already added behind it. An omitted value means true. When false, the songs go before the first recommendation, or last if there is none. Older targets always append them.

With Keep Paused enabled, a backward artwork swipe sends SELECT with `preservePlaying`. The target keeps the playing state after processing earlier commands, even if the controller has yet to receive their updates. Older targets use the controller's `startPlaying` estimate.

When an Android user taps a suggestion, SELECT carries `promoteSuggestion` and the destination index. The target marks only that occurrence as manually added, even if playback has advanced since the tap. Ordinary selections leave the source unchanged. Older targets ignore the flag.

PREVIOUS wraps from the first to the last occurrence in Repeat All below the restart threshold. Restarting the current occurrence preserves its playback intent.

The iOS target publishes native readiness changes even while paused and cancels prepared transitions on session entry. It can extend a finite queue at natural completion or manual Next when its Auto Load More policy permits recommendations. Manual Next retains its supplied playback intent when selecting the recommendation. Its follower hides the local sleep timer, while the audible target retains it. Local audio-route changes and interruptions do not control the followed target; deliberate media commands still do. Untitled remote queues stay untitled in local checkpoints, and those checkpoints omit prior local radio context. Pairing approval inherits the mobile app theme on every route.

Optional `canExtendQueue`, default false, reports usable target recommendations under its queue policy. Followers use it to enable Next at the queue boundary without showing their own recommendation rows. When no usable recommendations remain, iOS waits for any active request. If no usable recommendations arrive, it bootstraps again when no continuation exists or requests the continuation otherwise. On Android, desktop and iOS, the staged append must pass shareability and the 8 MiB state limit before consuming suggestions or changing the queue. Android and desktop commit the continuation after acceptance. iOS may fetch suggestions and advance their continuation beforehand; a rejected append retains those suggestions and their successor cursor for retry. A rejected append retains the suggestions and reports the rejection; Next runs only after the extended queue is accepted into canonical state. An empty recommendation result remains separate from a rejected append. The extension handler reports loader exceptions as `UNAVAILABLE` and leaves Next uncommitted.

Optional `playbackError` reports a terminal target load failure for the current session and selected track. A failed selection stays paused with `ready = false`; the follower leaves loading, shows the playback error and can retry with Play. Ordinary paused buffering keeps `ready = false` without an error and remains loading. Replacing the session or selection discards obsolete failures.

When a track fails, the target first decides whether to skip it. Its own `autoSkipNextOnError`, sleep timer and network state count, because it is the device that plays; the protocol does not carry a controller's setting. Repeat mode comes from the session. An allowed skip advances the session queue and reaches controllers as an ordinary track change, and it can extend the queue with recommendations after the last song. The session counts consecutive skips itself, with the limit described in [playback.md](playback.md). When the target cannot skip, it stays on the failed track with `playbackError`. A failure reported for a track that is no longer current is ignored.

Radio replacement can set `preserveCurrentTrack`. A matching ready seed retains its instance and position; otherwise it starts at zero. Older targets ignore the flag and may reload using the supplied position. Queue replacement requires complete snapshots. Partial queues need negotiated continuation ownership, cancellation and acknowledgement before use.

`REPLACE_QUEUE` accepts `songsOnly`, defaulting to false for older senders, to restrict recommendations to songs. New shuffled queues use `preserveHistory = false` so every unselected occurrence remains upcoming. Shuffling an existing queue can still retain its played history.

A `REPLACE_QUEUE` command carries `recommendationsLocked` to keep a selected-song-only queue from expanding on targets that read the field. Those targets apply it before any bootstrap or auto-load and report it in snapshots; a later replacement clears it. Peers that predate the field ignore it and may expand the queue depending on the command's `finite` value and their auto-load setting. Android Auto Radio replacements send repeat OFF so the target and its controllers expand the seed instead of repeating it; a replacement without a repeat override preserves the target's repeat mode. A transient Radio seed lock stays local and is never persisted.

iOS Bonjour discovery admits at most 128 queued, resolving or resolved services, starts at most 32 resolvers at once, and starts queued services when a resolver finishes or is removed. The shared manager retains up to 128 unpaired peers without active connections. Paired peers and active sessions are preserved. Removing a peer releases its endpoint metadata, and callbacks from replaced resolvers cannot publish new results.

## Transport and account identity

Admission allows two unauthenticated incoming connections per source and four total. Preserve capacity for authenticated/outgoing peers. Discovery retains alternate endpoints and does not replace a live authenticated endpoint with advertisements.

Outgoing queues are bounded. Coalesce only adjacent redundant clock samples; preserve state, seek and command order. Assign encrypted sequence numbers and chunk under the send mutex. Disconnect stalled or overloaded peers. Local queue acceptance is not proof of remote delivery.

Normalize personal sync IDs `||account-id` to `account-id` and channel IDs `channel-id||account-id` to `channel-id`. Use one helper for login and pairing. Cache identity by exact cookie and data-sync ID; invalidate on logout or credential changes.

Login retains a valid identity extracted from the WebView. If it is missing, account discovery may recover the identity from exactly one account; multiple accounts require selection. Cookie-only sign-in and restored sessions may also recover the API's selected account. Windows uses the helper credentials for discovery before validating and saving the selected account. An empty selectable list after helper login may reuse its validated identity.

Unresolved account IDs cannot pair. Exchange the `resolved` flag without an account proof so peers can show identity recovery instead of a false account mismatch. Obtain fresh account identity by signing in and selecting the same channel. Never guess a channel or allow unresolved identities. Two different signed-in channels cannot pair. A signed-out receiver and a signed-in phone need a QR invitation or a saved grant from that flow.

## Opt-in network tests

The opt-in `DeviceDiscoveryCpuMeasurementTest` opens real multicast sockets. Set `METROLIST_MEASURE_DISCOVERY=1` and `JAVA_TOOL_OPTIONS=-Djava.awt.headless=true`, then run `:shared:desktopTest --tests '*DeviceDiscoveryCpuMeasurementTest'`. It samples JVM thread CPU time once per second for 25 seconds with discovery off and again after five seconds of discovery. It then checks that two desktop controllers resolve each other's TXT records. This measures discovery and registration without the UI, server or playback.

On a dual-stack LAN, set `METROLIST_TEST_IPV6_DISCOVERY=1` and run `:shared:desktopTest --tests '*DeviceDiscoveryIpv6InteropTest'` headless. This checks that a dual-stack controller and an IPv6-only peer resolve each other's IPv6 endpoints and TXT records through real multicast sockets.

## Radio

Explicit Radio requests start a fresh seed batch even when the seed is unchanged. Transferring an already populated Radio queue preserves its songs. Queue edits do not restart Radio.

A seed-only explicit Radio transfer requests recommendations even when it replaces an existing Radio session. Desktop shuffle changes preserve an in-flight bootstrap while its session and seed remain the same.
