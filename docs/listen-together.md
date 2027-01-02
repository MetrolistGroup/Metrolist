# Listen Together

## Protocol

Coordinate schema changes upstream. Do not modify `metroproto` here. Keep these representations synchronized:

1. `.proto` definitions in `metroproto/`.
2. JVM generation in `listenTogetherProto`.
3. Shared models and validation in `shared/src/commonMain/kotlin/com/metrolist/shared/listentogether/network/Protocol.kt`.
4. JVM `MessageCodec.kt` and common `PortableMessageCodec.kt`.

Import shared network models rather than generated JVM types. Native targets use the hand-written portable codec. It rejects more than 16,384 fields per protobuf object. Room-entry state must have matching room identifiers.

Both codecs reject negative playback positions, revisions outside the shared signed range and non-finite or out-of-range volume values before applying server state. Clock samples reject server processing times longer than the observed round trip, and position projection saturates before clamping to the track duration.

`ProtocolFeatures.supported` advertises capabilities; the server returns the enabled subset. Older servers enable none. Preserve that path.

| Capability | Contract |
| --- | --- |
| `request_id` | Correlate responses. Log automatic-traffic errors without clearing rooms or showing user errors. Retry `sync_rate_limited` after a second; report `queue_too_large`. |
| `origin_tag` | Ignore echoed host edits that would revert newer state. |
| `host_sequence` | Prevent old observations from overriding a seek. |
| `drift_report` | Supply timeline correction. |
| `desync_canary` | Request full state for track/queue hash disagreement. |
| `server_restarting` | Retain playback and reconnect after the announced delay plus jitter without spending a failure attempt. |
| `replace_queue` | Replace complete queue state, including empty queues. |
| `track_revision` | Acknowledge track changes. |
| `suggestion_ack` | Track guest suggestion IDs and confirmation. |

Encode on `Dispatchers.Default` in send order, capturing negotiated compression. Decode sequentially off the caller dispatcher. Discard results after a connection-generation change before updating room or playback state.

Empty legacy pongs confirm transport liveness without calibrating the clock. Host queue imports wait for the track prepared by the platform after filtering and audio counterpart selection; failed preparation keeps the import available for retry. Guests still require the host's exact track. Cancel stops the job belonging to the displayed pending import. Dismissing a newer import leaves an earlier import running.

## Host transfer

The host can tap or long-press a connected guest and choose **Transfer host**. Both clients keep their roles until the server sends `host_changed`. If the guest leaves first, the host stays in the room even on servers without `request_id`.

The new host loads the room track and syncs playback even when paused. A transfer keeps the current position. If loading fails, Retry and reconnect both try the room track again. If the new host chooses another song during the transfer, that choice survives a reconnect as host of the same room. Idle rooms stay idle until the new host starts playback.

## Queue and recovery

Retain the committed queue and station metadata until room audio preparation succeeds. Prepare remote queues paused. Guests resume after synchronization; host imports explicitly start playback. Failed or canceled loads preserve committed state. Recovery stays paused even if the host sends play. Empty sync snapshots cancel pending loads and pause without discarding the loaded track. A confirmed idle room with an empty queue clears upcoming entries and, when no track is loaded, the saved Android queue.

Read the player's queue snapshot and current occurrence for publication. Hosts publish at most 1,000 upcoming tracks within metroserver's 200 KiB queue estimate, so every snapshot fits the 256 KiB envelope; later tracks stay in the host's local queue. Serialize server updates with host publication and preserve unpublished host edits. Preserve duplicate occurrences, canonical upcoming order and empty replacements. Consume legacy host queue acknowledgements once.

Publish host track changes when the player's current song changes. Keep periodic timeline updates. Coalesce newer observations while a publication waits for delivery, and record its result before publishing again. Guests reuse matching tracks from the player queue with the host's metadata before requesting metadata for an unfamiliar track, and still wait for buffer synchronization before playing.

Removing the final host track pauses guests and clears the upcoming queue. The server retains last-track metadata because `change_track` requires a track; clearing it needs an upstream action.

Pending joins can be canceled and resubmitted after reconnect. Keep approval rows until acknowledgement, and failed decisions until retry. With `suggestion_ack`, retry unacknowledged guest sends after authentication; coalesce repeated taps. Guests can resend a submitted suggestion, and the server answers with the pending suggestion's ID, so a lost decision never blocks the track. `duplicate_suggestion` confirms an existing pending send on older servers. Leaving clears unsent suggestions.

Notify hosts of automatic approvals only after confirmation. Rejection, manual decisions, leaving or host-role loss discard pending automatic feedback. Guest volume and mute are local; Sync host volume controls whether host volume overrides them.

Leaving unlocks local playback. Retry after connection exhaustion resumes transport; Leave Room exits it. Reconcile disconnected queue/volume edits before republishing. Changing servers cancels pending requests and clears the old room/session rather than transferring it.

A saved room session ends when the server rejects it. Servers that advertise `track_revision` hand a live seat to the newest connection, so their first `session_not_found` is final. Older servers also send it while they still hold the previous connection, so the client clears the session only when they still reject it a minute after the first rejection. Any final rejection clears the session, tells the user that the room has ended and allows creating or joining another room. While a saved room is being restored, **Leave** stops the attempt.

The WebSocket handshake, the capability reply and the reconnect reply have time limits. Passing one spends a retry instead of ending the room. When the network returns, a waiting or failed room session reconnects at once. When the network changes under an open connection, the client sends a ping and reconnects if no pong arrives within 10 seconds. An error while applying a server message is logged and keeps the connection. Connection logs name the reason for every dropped connection and the delay before each retry.

If the server does not answer a tracked ping for 45 seconds, reconnect through the normal retry path and retain the room session. A matching pong confirms transport liveness even when its timing sample is unsuitable for clock calibration.

## Video in a room

A room shares one track ID and position, and a song's music video has another ID and often another length. Desktop and iOS therefore keep the shared track's audio and show the video as a silent local picture that follows it through the counterpart position map. Opening or closing it is a local choice for hosts and guests. It never pauses, seeks or replaces what the room hears, and lyrics stay timed to the audio.

On desktop, a host who already plays a song with its video's audio returns to the song's own audio when the room starts, and the picture continues. If that audio cannot be loaded, even from a fresh source, the song stops with the normal playback error. YouTube omits the map for some songs, and recordings of equal length can still be more than a second apart. A desktop host then shows the video by making it the room's track, and a guest gets an error. Tracks that are videos themselves need no map. The mobile player still hides the video switch for guests.

## Integration setting

Custom server addresses require `wss://` for public hosts. LAN IP addresses and loopback hosts also accept `ws://` after a warning and explicit confirmation when adding or selecting the server. Plain WebSockets expose room credentials and playback controls to anyone who can inspect or change the network traffic, so use them only on trusted networks. Canceling the warning preserves the entered address. Desktop legacy import preserves custom server entries but does not automatically select an unencrypted server. Invalid addresses keep the add-server dialog open and show an error.

Custom servers have an Edit server details action for a local name and maintainer. Editing these labels leaves the URL, connection and remote server metadata unchanged. Removing the server also removes its saved labels.

The master switch defaults on. Disabling it disconnects, cancels requests/retries and clears the saved room session. It blocks creation, joining, restore and invitation entry. Re-enabling does not rejoin. The Integrations setting remains available.

Server connections open when creating or joining a room, or recovering a saved room session. Opening Listen Together or its settings does not connect. Rejected joins, terminal room errors and kicks close the idle connection and stop pings and retries. Changing servers disconnects and waits for a new Create or Join action. Active rooms retain automatic reconnection.

Settings and server management require the switch but not a username. Creating or joining requires a username. Guest preferences do not change the active host's moderation rules. On Android, guest-lock reads must not construct the manager; [playback binding](android-startup.md#service-binding) happens on demand.

## Invitation links

Room invitations use `https://metrolist.cc/listen?code=<code>` or `https://metrolist.cc/party?r=<code>`. Media share and copy actions use `https://music.youtube.com` through `ShareUrls`. With **Song links** set to song.link in Content settings, song shares use `https://song.link/y/<videoId>`; timestamped links, podcast episodes and Show in YouTube Music keep YouTube Music URLs. Loopback and Workers preview hosts do not open media or room invitations.

Android video start positions are read from the normalized media target, including timestamps inside Metrolist `/open?url=` wrappers. A wrapper-level timestamp does not override the target. Direct Metrolist `/watch` links retain `#t=` fragments.

Android and iOS validate eight-character room codes in HTTPS invitations and `metrolist://listen-together/<code>`. Android also accepts shared text. Active-room changes require confirmation; dismissing keeps the current room. Invitations prefill the join form.

Packaged Windows launches register `metrolist://` per user and forward URLs to an existing instance. Both `metrolist://listen?code=ABCDEFGH` and `metrolist://listen-together/ABCDEFGH` reach the invitation handler. Development runs do not register. Relaunch after moving a portable directory to update its path. Installer registration and uninstall cleanup need companion MetrolistManager support.

HTTPS handoff requires a website link to the custom scheme. iOS entitlements request `applinks:metrolist.cc`; delivery also requires the domain's Apple App Site Association document and a matching signing-team application identifier/provisioning profile. Independently re-signed IPAs are not automatically covered. Test cold and running-app delivery on native platforms.
