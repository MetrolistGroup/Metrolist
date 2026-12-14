# Playback errors and timers

## Error policy

`Settings.autoSkipNextOnError` defaults to false. All players try bounded recovery first. A terminal failure pauses on the failed occurrence and keeps retry controls available, including for local or downloaded audio.

When enabled, automatic advance requires active playback intent, network availability and an eligible failure. Repeat-one, pause, offline state and network/timeout errors stop instead. `PlaybackFailureAutoSkip.kt` limits consecutive skips to three; 30 seconds of healthy media progress rearms the budget.

Room guests and Device Connect followers do not change the host queue after a local failure. Failed preloads and renewals preserve the current song. Android publishes a terminal media-session error only when playback stops so an allowed advance retains its notification.

Android and desktop begin bounded SABR recovery when the producer fails, while buffered audio can still play. Replacements warm up muted and follow the current position before handoff. SABR can continue with pending attestation while media arrives within InnerTubeX's protection retry limits. A terminal attestation failure excludes that profile through the same recovery policy.

When a SABR video bootstrap has no token, it reuses its audio token if present or starts immediately and attaches a late token from the shared supplier while streaming, matching SABR audio. If attestation still fails after a token is supplied, the recovery policy handles the failure.

Android's token service returns its Binder before creating a WebView. Attestation refresh can unbind and recreate the service without terminating its process during a replacement binding. WebViews are destroyed when their sessions close; Android reclaims the idle Chromium process. The application event log distinguishes binding and mint-reply timeouts and reports the failed mint stage without token or account data.

A CDN 403 on a tokenized profile first refreshes player configuration and attestation, then requests a fresh player response while keeping the profile eligible. A repeated rejection excludes the profile and allows other compatible clients. Both attempts share the existing two-refresh limit on Android, desktop and iOS. Explicitly untokenized profiles are excluded immediately.

Desktop direct-audio read ahead can renew a rejected URL without reopening the decoder when the replacement has the same media ID, known format and byte length. Direct renewal and normal stream recovery follow the same first-rejection policy and share the two-refresh limit, including replacement players. Network recovery uses a separate time-bounded retry path and can request fresh resources after that budget is exhausted. Renewal setup, including configuration refresh, has its own timeout before URL resolution starts. An admitted renewal uses the resolver's timeout to finish; cancelling or replacing the recovery attempt ends the wait. Desktop network recovery stops admitting candidate renewals at its 30-second attempt deadline, including candidates prepared later in that attempt. An admitted renewal can finish while the failed playback is still current, and the attempt then gets up to 20 seconds to hand off its result. The overall 120-second playback-stall limit can cancel the attempt during renewal or handoff. A committed replacement counts as recovered even if the attempt is cancelled afterwards. A failed or cancelled candidate leaves every resolved fallback on the failed player, and later attempts take them in the order they were stored. The progress watchdog defers recovery while that renewal runs, and retired players cannot start another renewal.

Active and preloaded players keep attached video metadata, request headers and video profile when only the audio URL changes. Recovery combines renewed audio with the video attached since then. A retained fallback keeps its own video unless the selected video changed after it was stored. A candidate's fallback compares with the video selected before the candidate started preparing, and a recovery commit keeps video selected while the candidate prepared. A video refresh merges into the latest audio resource only if the playback instance and video selection are unchanged. Video recovery uses the video's profile when reporting a profile failure. The video stall watchdog does not report profile failures. Aborting a crossfade retains the outgoing stream's renewed resource. Recovery waits for an admitted renewal before reporting refresh-budget exhaustion, subject to cancellation and the network recovery stall limit. It can prepare the renewal's result without another request. A replacement with a different format or transport is retained for normal recovery to prepare without another refresh request, even when the budget is exhausted. Video mode saves the latest original audio resource at handoff, and closing the viewer can restore a resolved fallback without another refresh.

If Android finds no playable replacement after that configuration refresh, it excludes the rejected profile and tries other compatible clients within the remaining recovery budget. A DevTools client override does not prevent this fallback.

Android video-mode switches use bounded recovery when replacement preparation fails. Stream recovery derives audio/video mode from the failed resource, so a failure before the video toggle finishes committing still requests video.

Client-health persistence is optional on every platform. Writes run in a process-owned IO scope and are serialized. Trackers using the same settings share the latest bounded snapshot until the setter completes off the main thread, where Android waits for blob storage. A failed write logs the storage error and retains the snapshot; later health updates retry it. A completed older write cannot clear a newer update, reset or forgiveness. Cancellation propagates within the writer without cancelling future writes. Health is excluded from backup export and restore.

On Android, the audio extractor reads local files, completed captures, SABR audio and HTTP range chunks through an 8 KiB buffer. This groups small WebM header reads without changing HTTP range sizes. Each open discards unread bytes so seeks start at the requested position.

Android checks the AudioTrack playback head once per second throughout offload sleep and switches to PCM after two seconds without observed progress. If an offloaded track starts playing but its position never advances, Media3 reports a stuck player after 10 seconds, before offload sleep begins, and Android disables offload and recovers on PCM. The 12-second playback watchdog remains the fallback for other output stalls.

Linux desktop prefers native PipeWire output. An unavailable library or daemon, a disconnected stream, or five seconds without consuming a full PCM ring selects Java Sound for the session and triggers one in-app notice. Output replacement retains unplayed PCM. Creation failures after fallback and drain failures use the existing audio-output error handling. See [Linux audio setup](desktop.md#linux-audio-setup) for routing and sandbox requirements.

## Android track transitions

When crossfade is disabled, or same-album gapless is enabled for consecutive tracks on one album, Android adds the resolved next audio source to the active ExoPlayer playlist before the current track ends. ExoPlayer handles the boundary without replacing the player or its audio session. Output volume applies user, sleep timer, crossfade and normalization attenuation gains, while `NormalizationAudioProcessor` handles boost on PCM. Offload requires gapless support only for queued same-album gapless transitions and stays disabled when either queued track needs normalization boost.

After a native handover, Android removes finished playlist items before queue promotion. The active player holds only the current source and, while preloading, the next source.

Cancellation after a native handover commits the playing track's identity, resource, reporter and queue occurrence together. Both normal promotion and cancellation preserve current queue title and artist edits. If that occurrence is no longer the intended next item, Android restores the previous track.

Other crossfades keep separate players and their gain ramps. All platforms use equal-power gains, so two unrelated songs keep constant loudness through the fade. On Android, the incoming song becomes current as soon as its player starts rendering. Next advances past it. If the outgoing player buffers, the new song returns to full gain. Video mode and fades involving podcast episodes keep the original handoff at the end of the fade. On that path, Next shortens the remaining fade to 300 ms and keeps the incoming position. Same-album gapless transitions use the playlist path and do not ramp, even when crossfade is enabled. Video, live streams and tracks restored at a nonzero position keep the separate-player preload path. Queue edits, repeat-one and end-of-song sleep timers cancel the queued source.

On Android, `MusicService.seekTo` cancels an active crossfade and leaves an unstarted preload queued. A ready preload is discarded before EOF or crossfade handoff if its requested audio/video mode no longer matches the current settings.

On iOS, a CarPlay route renders only the newest `AVPlayer` and ignores player volume, so two players cannot overlap there. On that route `MusicPlayer` renders the next song to a temporary PCM file whose start holds the outgoing song's tail, mixed with the same equal-power gains (`IosCrossfadeBridge.kt`), and queues the file behind the current item in the same `AVQueuePlayer`. `forwardPlaybackEndTime` ends the current item where the fade starts. Moving that end on a playing item stalls the audio, so the player sets it before the item starts, on a seek and on a route change. A fade with no planned end, such as crossfade switched on during the song, moves the end while the item plays and accepts one short stall. If no file is queued 1.5 seconds before the early end, the player removes the end and the song plays through, or moves it when a file is still rendering for a later switch. A pause or a seek inside the mixed start reloads the song's own stream, which drops the outgoing tail like a cancelled two-player fade. The song changes without a fade when the next song is longer than ten minutes, when less than 512 MB would stay free, or when the file is not ready in time. Other iOS routes keep the two-player fade.

## Bluetooth resume

Android and iOS share the disabled-by-default **Resume on Bluetooth connect** preference. On iOS, a new Bluetooth A2DP, HFP or LE output must become the active audio route while a prepared local queue is paused. Existing outputs at player startup, wired headphones, speakers, input-only devices and route overrides do not trigger playback. Detection reads the current route without activating the audio session or selecting an output.

An interruption, route change, queue change, playback command or resource replacement cancels a queued resume. Unprepared, failed and ended items, pending playback or video requests, Listen Together guests and remote playback owners cannot resume through this setting. The iOS controller's `isLocalPlaybackOwner` check must include pending and active Cast or Device Connect ownership when those integrations are bound.

On a real iPhone or iPad, verify the preference off and on with a paused prepared queue. Connect, disconnect and reconnect Bluetooth audio, start the app with it already connected, and switch between Bluetooth, wired headphones and speakers. Repeat during an interruption and while issuing Pause, changing tracks or leaving a Listen Together room. A restored queue without a prepared item must remain paused. Verify remote ownership with Cast and Device Connect after integration.

## Seek diagnostics

Export the playback log immediately after a jump. Android's 500-event buffer records `Android seek requested.` separately from `Android native position discontinuity.`. Compare source, player ID, queue request and playback instance with preparation and recovery events.

Lyrics taps include line indices, timestamps and offsets. Media-session seeks identify the command. Warm replacements remain muted until the outgoing player releases, while intentional crossfades keep their gain ramps.

Android keeps silent preloads out of system audio-effect session registration. A secondary player shares the primary player's session ID except on Xiaomi devices, where separate sessions prevent a muted preload from stalling background playback. It registers when overlap starts or when it becomes the primary player. Releasing the outgoing player keeps a shared session open; a separate session becomes the current ID on promotion. Silent preparation and cancellation send no effect-session broadcasts.

Separate-player next-track preloads that share the current session are skipped while offload is requested or active, so their PCM output cannot take effects away from the playing track. Queue advancement then prepares the next source normally. Shared-session secondary players also prevent the primary from switching to offload while they exist. Native gapless playlist preloads keep their offload support.

Seek-bar release requires a changed value and the same song and duration as the gesture. Track/duration changes cancel pending gestures. Unknown-duration and live tracks cannot use the shared scrubber.

## SponsorBlock

Android, desktop and iOS can skip promotional segments in podcast episodes when enabled in Playback settings. iOS schedules AVPlayer boundaries at segment starts so short segments can also be skipped in the background. Turning the setting off, changing the podcast or closing the playback scope cancels observation and clears those boundaries. Listen Together guests do not skip independently; hosts send their skip position to the room. Skip notices use the app's selected language.

The shared observer sends a four-character SHA-256 prefix to the [SponsorBlock API](https://wiki.sponsor.ajay.app/w/API_Docs#GET_/api/skipSegments/:sha256HashPrefix) and matches video IDs locally. Invalid ranges and non-skip actions are ignored. Network failure does not interrupt playback. [SponsorBlock data](https://sponsor.ajay.app/) uses [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/).

## Sleep timer

The shared dialog uses the Material 3 `ScrollField` wheels to pick a duration from one minute through 23 hours and 59 minutes. Selecting End of song or End of playlist dims the wheels and takes priority over them; turning a wheel or selecting the same button again returns to a duration. The dialog opens at the duration, finish-current-song and fade values stored by earlier versions, or at 15 minutes with both options off. Reset returns the wheels to that duration and clears the End of song or End of playlist choice. Closing the dialog keeps an active timer running; canceling stops it and restores gain.

End of playlist waits until the current song is the last queue entry that is not an autoplay recommendation and no playlist pages remain to load, then arms the end-of-song stop. Songs added or moved after the current one put it back to waiting. Starting it on the last song or a queue edit that makes the current song last cancels a prepared next track; advancing to the last song lets a running crossfade into it finish.

Finish current song arms an end-of-song stop when the countdown expires and cancels crossfade. Fade applies to the final song. Android samples an active end-of-song fade every 500 ms while playing, independently of background progress publishing. Unknown duration keeps full gain until a duration or end event is available. Desktop uses a wall-clock countdown, including suspension time.

## Network monitoring and casting

Desktop samples interface addresses, JVM proxy properties and the playback host every two seconds while the main window is shown or network playback is requested. These samples do no DNS lookup or route probing. A changed sample triggers a full DNS and UDP route snapshot; otherwise it runs after 20 seconds. Interface and explicit JVM proxy switches trigger a probe on the next sample. Routing-only VPN changes reach a full probe within 22 seconds plus snapshot execution time. DNS resolution retains the JVM cache policy.

Hidden, idle windows sample and probe every 60 seconds. Leaving the hidden, idle state triggers a full snapshot. Android keeps its connectivity callbacks.

Google Cast uses [receiver-pushed media status](https://developers.google.com/cast/docs/media/messages) and receiver volume status, with media and receiver status requests every 15 seconds as a fallback. Status requests pause while a LOAD is pending, and LOAD waits up to 25 seconds. The sender pings the receiver every five seconds, so idle background connections stay open and socket EOF or the 30-second read timeout still detect connection loss. Local position estimates update once per second only while playing without buffering; they never mark playback ended. Missing pushed state changes are recovered by the next fallback request. If the Default Media Receiver app stops between tracks, the next track relaunches it; if it stops during playback, the session ends.

Cast resolution first reuses the current, cached or downloaded file when the receiver can decode it (staging Android `content://` and `legacy-audio:` files into the app cast cache), then asks for a direct googlevideo stream with SABR and HLS disabled. When YouTube offers only SABR, the track is buffered to a temporary file in the app cache and served from disk; the proxy deletes it when the media is replaced or the session ends. DLNA and Sonos receive AAC (`audio/mp4`), MP3, FLAC or WAV only, never WebM/Opus. Proxy URLs end in the file extension for the content type, because DLNA TVs and older Sonos players check it.

DLNA and Sonos load media with full DIDL-Lite metadata, then minimal metadata, then none, until the renderer accepts one. Many renderers reject Seek while stopped (UPnP 701), so a handoff seek that fails before Play is retried after the renderer reports `PLAYING` (or saved until Play starts on a paused handoff); if that also fails, playback continues from the start. SOAP failures include the UPnP error code and description. DLNA and Sonos poll position and transport every second while playing or transitioning, and every five seconds while paused or stopped. External pause, resume and stop are reflected on the next poll, within five seconds plus request time. Volume is fetched every 15 seconds and immediately after a local volume command. Five consecutive failed state polls still disconnect the session, so idle failure detection takes longer than during playback. FCast continues to use receiver events.

Desktop cast discovery runs only while the device picker and its window are visible, including workspace and minimized state. Hiding or closing the picker stops discovery; showing it again starts a fresh pass. Explicit discovery calls remain available. Android's picker retains its lifecycle-based discovery control.

## Receivers and radio

FCast v3 subscribes to media-end events and matches their media URL to the loaded item before advancing the queue. Older receivers retain playback-update completion detection. Stop keeps late playback updates from reactivating the item; Play reloads stopped media at the latest requested seek position. Verify end-to-next, Stop then Play, and seeking before replay on a receiver.

The Android and desktop cast proxy checks upstream byte offsets and total size before sending success headers. A shorter 206 range, a chunked body or an interrupted read continues with a new request from the next byte. Rejected ranges, 5xx responses and connection errors are retried three times; a 401, 403 or 410 first resolves a fresh URL for the same rendition and size. If no byte arrives, the receiver gets HTTP 502. A complete HTTP 200 response is accepted only for requests starting at byte zero; the proxy forwards only the requested prefix.

Desktop Radio retains the initial page continuation and its recommendation mode for autoplay. Android persists explicit chip selection separately from the default selected chip, so restoring a queue keeps the chosen feed.

A seek during FCast startup updates the pending position used to accept receiver reports. This also applies when replay starts after Stop or an end event. If a v3 receiver omits the position, listening history waits for a playback report generated at or after the receiver's PlayUpdate for the loaded URL.
