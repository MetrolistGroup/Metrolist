# Android startup and playback binding

## Startup order

`App` installs crash handling before locale and normal startup. Pending fatal reports bypass normal initialization; see [crash recovery](crash-recovery.md). Each process initializes the Compose resource reader with its application context.

Backup restore finishes before infrastructure and database readers initialize. Keep legacy migration recovery and SQLite identity checks synchronous until a replacement preserves service binding. A detected legacy installation clears the onboarding-complete flag before playback services or database readers start, so replacing a library after setup still opens migration and recovery.

WorkManager opens on I/O after the pending restore check. Its database migration can otherwise hold Android's directory lock while the main thread checks for a restore. Initialize it even when the backup screen stays closed so it can recover scheduled work after a force-stop. Android can also start a scheduled job directly through the configuration provider on `App`.

`App.infrastructureReady` permits platform/session objects after DI, locale, migration checks and notification channels. `App.startup.await()` also waits for liked songs, saved accounts and database-dependent setup. Controllers, browsing, downloads, widgets and activity content must wait for completion.

Widget updates and post-restore refreshes stop when Android provides no app-widget service. Progress demand clears and playlist observation stops too. Playlist widgets wait for onboarding completion before observing the library. Widget broadcasts share one async completion handler. It finishes once after success, failure or cancellation, cancels unfinished work after eight seconds and tolerates a result Android has already finished.

Quick Settings recognition tile refreshes are optional. Android can reject a request when its context belongs to a different current user or its caller fails the package/profile ownership check. Handle those denials at `TileService.requestListeningState` so the status collector keeps running; log ownership denials without requesting cross-user access. See the [Android API contract](https://developer.android.com/reference/android/service/quicksettings/TileService#requestListeningState(android.content.Context,%20android.content.ComponentName)).

Saved account restoration runs on I/O. Apply its result only while the originating credentials and visitor data still match. Login, logout and account changes invalidate pending work.

Samsung's quick-panel "Play music" chooser sends `android.intent.action.MUSIC_PLAYER` in [decompiled SystemUI](https://github.com/488315/android_samsung_frameworks_base/blob/d7c13fe69a1ad46f8dff0254f1abd32596fef5cd/packages/SystemUI/src/com/android/systemui/media/PlayLastSongHelper.java#L109-L119). `MainActivity` accepts this action with `CATEGORY_DEFAULT` and opens the app without requesting playback.

## Service binding

Browsing creates `PlayerConnection` without `MusicService`. It restores paused metadata and a queue summary. The preview has no live occurrence keys; connect before exposing queue edits. Dismissal clears saved playback without starting the service.

Binding the service must not construct the YouTube stream resolver on the main thread. The video controller asks for it during recovery. Background warm-up waits for account restoration before choosing whether to load the player script.

Playback commands request one `BIND_AUTO_CREATE` connection and preserve their order until queue restoration finishes. Android Auto, Media3, room recovery and authenticated Device Connect peers can also require binding. Restoring a saved queue does not start playback by itself unless `resumeOnOpenMode` is `CONTINUE` and playback was active before the previous close (in `ASK` mode, the UI prompts before starting playback). When `MusicService` restores the queue before the activity binds, it preserves that saved resume intent until the UI consumes it or live playback changes.

Keep legacy browser connection authorization immediate. Those browsers can block the main thread waiting for a result; waiting on main-thread startup deadlocks. Wait for the saved queue in the asynchronous media item selection callback so early Android Auto requests can resolve queue entries. Modern connections retain their startup gate. Preserve pending widget and notification actions.

Read Listen Together guest-lock state without constructing its network manager. Create the manager for room screens, invitations or saved sessions. Position synchronization reads the player on demand rather than forwarding an idle UI clock.

## Background playback

Media3's [manifest media-button receiver](https://github.com/androidx/media/blob/1.12.0-rc02/libraries/session/src/main/java/androidx/media3/session/MediaButtonReceiver.java) and [paused-play notification actions](https://github.com/androidx/media/blob/1.12.0-rc02/libraries/session/src/main/java/androidx/media3/session/DefaultActionFactory.java) start `MusicService` as a foreground service. Initialize playback on the first bind or start. On a cold foreground start, post the notification before constructing the player and media session. Acknowledge repeated starts and rejected startup before dispatching commands or waiting for queue restoration. Media3 promotes the service before Android delivers its actionless self-start. Repeat promotion only if the service is cold or Media3 no longer reports foreground playback. Media-button starts still need their own acknowledgement. Reuse the current media notification when available, otherwise show a temporary app notification with the same ID. After ten seconds, let Media3 reconcile empty, idle or paused media-button requests and late idle self-starts. A prepared self-start keeps Media3's existing foreground lifetime.

When another app binds `MusicService`, `PlayerConnection` binds it as well. System media controls and cars can bind and unbind every few seconds, and without the app's own binding each round would create and destroy the player. The app lets go when the service stops itself.

Widget refreshes and Android Auto library refreshes use ordinary service starts. Widget playback binds through `PlayerConnection`; Android Auto and other controllers bind through Media3. There is no boot playback receiver. Keep these paths free of foreground-service starts until playback requires one. Preserve widget resume promotion before its playback command and the idle-notification suppression for browsing and restored queues.

Keep playback ownership in the service. Screen, activity and rendering visibility must not stop audio. Use the common player factory so primary, preloaded and replacement players retain noisy-audio handling.

Let Android place Previous and Next in the system media controls. Reserving those slots through Media3 can collapse the seek bar and overlap the timestamps on HyperOS as soon as a finger touches the bar. Only request explicit slots for **Replace Previous with Like**. When switching it off, clear the reservations and check that both the lock screen and notification shade still show the bar while dragging.

Android Auto projection disconnection pauses local playback and invalidates pending automotive playback requests, including track selections and resumptions waiting for startup or queue restoration. Playback resumptions and selections from controllers with library access or the system assistant supersede older requests before restoration finishes. Transport-only selections keep their arrival order and can supersede older requests after the saved queue confirms the selected entry. An explicit seek cancels pending selections. Applying an accepted selection preserves newer pending selections. Initial disconnected state and unavailable provider results do not pause. Cast and Device Connect remote playback retain their own ownership.

By default, Media3 manages audio focus. Transient loss suppresses playback until focus returns, and `MediaSessionPlayer` reports that suppression so Android Auto and system controls show the session as paused. Permanent loss clears playback intent and requires an explicit Play command. Screen state and the absence of other local music do not authorize a new focus request. Keep [audio output recovery](audio-processing.md#silence-and-recovery) separate from focus handling.

Under **Settings > Player and audio > General**, turn on **Play alongside other apps** to keep music playing while another app plays a video or uses the microphone. The switch takes effect immediately and applies across crossfades. It stays on this device and is excluded from backups. Metrolist skips audio focus requests while the switch is on or Android denies the app permission to take focus. On Android Automotive, and while Android Auto is connected, Metrolist requests focus even with the switch on, because the car only plays audio from the app that holds focus. Disconnecting headphones still pauses playback.

Android's Resume on Bluetooth connect setting is disabled by default. While `MusicService` is running, a newly connected Bluetooth audio output resumes a prepared, paused local queue. On Android 15 and later, Media3 must promote the service before requesting audio focus. If Android rejects the promotion in the background, the resume waits until the app is next started and is dropped when the idle service stops. Queue changes, playback commands, removal of the new outputs or remote playback ownership cancel a pending resume. Devices already connected when the service starts, input-only devices, Cast, Device Connect remote routes and Listen Together guests do not trigger playback. Bluetooth resume also respects the TV pause-on-background policy. The callback is released with the service and does not start a stopped app. Legacy migration and backup restore preserve the setting.

When the task is removed, `stopMusicOnTaskClear` stops playback immediately after its final checkpoint. Otherwise, an idle service stops after one minute without playback demand. Returning to the activity, resuming, preparing a track, an established Cast connection, a pending or active room, or a connected Device Connect peer cancels that shutdown. Queue restoration finishes before the lifetime observer starts. `PlayerConnection` releases its application binding when the service requests shutdown and binds again for the next command. Paused metadata remains available in the connection.

Service teardown waits up to three seconds in total for the final queue checkpoint, listening history and podcast progress before releasing playback.

Crossfade gain updates suspend while playback is paused or suppressed and continue the same fade on resume. Progress sampling covers requested buffering for output recovery, but stops for a suppressed ready player. The separate Android video clock starts only for requested playback and ends when the player becomes idle or reaches EOF. Listen Together hosts publish paused state changes without a periodic position timer; guests wait for readiness changes and keep the three-attempt recovery limit. Device Connect clocks tick during playback and use local playback events and completed loads to publish changes while paused. Required connection keepalives and bounded reconnect attempts remain active for established sessions.

Paused network recovery waits for playback or connectivity events. A connection change can restore the stream while keeping it paused; a failed paused attempt waits for another event instead of retrying indefinitely. Advancing playback retains its stall deadline and retry backoff. The animated-artwork watchdog samples only while playback is requested and its surface is attached. Pausing or detaching resets its stall deadline and stops its timer.

Pausing these timers must not change crossfade durations, gain curves, animated-cover fallback transitions or reduced-motion rules.

## Car lights

Open Integrations > Car lights on Android to enable this integration.

`App.onCreate` calls `CarLights.start` after Koin starts. It creates `CarLightsController` and observes the `carLights*` preferences. Nothing scans or follows the theme until `carLightsEnabled` is on. Theme tracking also waits for app startup to finish before resolving playback and artwork dependencies on the main thread. The controller reads the Bluetooth adapter only after the runtime permissions are granted: `BLUETOOTH_SCAN` and `BLUETOOTH_CONNECT` on Android 12 and later, `ACCESS_FINE_LOCATION` and the system Location switch on Android 11 and older.

With auto-connect on, the controller runs one low-power scan filtered to the saved address in the application scope and connects when the lights appear. It retries ten seconds after a disconnect or failed scan, and stops when the feature is disabled or Bluetooth turns off. On Android 10 and 11 a scan with the app in the background works only while `MusicService` runs as a foreground service. Scanning and connections require the app process to stay alive on every Android version, as described in [Android's BLE background guidance](https://developer.android.com/develop/connectivity/bluetooth/ble/background). The Car lights integration does not start the app after its process is killed.

The lights use GATT service `0000fff0-0000-1000-8000-00805f9b34fb` and write characteristic `0000fff3-0000-1000-8000-00805f9b34fb`. Supported advertised names:

- `HRS-MBLEM*` takes zoned frames `8E 07 05 03 RR GG BB 10 ZZ`, where `ZZ` is a zone mask (`10` console, `20` doors, `40` rear).
- `MELK-QA*` and `MHRS-QA*` take both the zoned frame and the plain frame `7E 07 05 03 RR GG BB 10 EF`.
- `MELK-O*` without a `W` takes the plain frame only.

The controller writes one frame at a time, at least 60 ms apart, retries rejected writes and response errors up to three times and sends the colors again after every reconnect. New colors and manual sends preserve the 150 ms delay after service discovery and the gap between writes. No-response writes advance on a timer; their callbacks never complete a later frame. A response timeout or no-response error closes the GATT session, and auto-connect retries when enabled. Permanently denied permissions get an Open settings action, and returning to the page refreshes permission state. Settings backups exclude the saved address and name.

## Background power checks

Idle work has no periodic timer:

- The AI translation shimmer runs only during translation with visible lyrics, a started lifecycle and a visible window. Reduced-motion and disabled-animation settings apply.
- Focus outlines invalidate drawing on focus and press events.
- Mini-player artwork progress interpolates only with visible, resumed UI and advancing playback. The wavy phase stops when its playback or visibility gate closes.
- Track artwork loading and prefetch cancel outside the resumed screen.
- Startup applies the saved volume once. App volume commands persist changes.
- System transport controls update commands and glyphs from session events, including below API 33.
- Storage audits and tracked-playlist reconciliation run at startup with freshness checks.
- Download workers drain requested work and stop their foreground service when no runnable downloads remain.
- Automatic caching uses playback targets and deferred captures. Network monitoring uses connectivity callbacks.

Media3 owns playback wake locks; native checks must confirm their release after pause and service shutdown. Playback CPU measurements do not establish idle behavior; measure each separately on the same device, settings, queue and network.

Use the installed package name, such as `com.metrolist.music`, in these commands:

```bash
adb shell dumpsys batterystats --reset
adb shell dumpsys batterystats com.metrolist.music > batterystats-before.txt
adb shell dumpsys activity services com.metrolist.music > services-before.txt
adb shell dumpsys power > power-before.txt
# Reproduce one scenario for at least 15 minutes, then collect the same snapshots.
adb shell dumpsys batterystats com.metrolist.music > batterystats-after.txt
adb shell dumpsys activity services com.metrolist.music > services-after.txt
adb shell dumpsys power > power-after.txt
adb bugreport background-power.zip
```

Measure cold browsing without playback, pause with the task retained, pause then remove the task, and remove the task while playing then pause through the notification. Repeat with stop-on-task-clear off and on. Also pause midway through a crossfade, load a video paused, finish a video, and background an active translation. Reopen and resume each case to check preserved artwork, volume and fade progress. Without a room, Cast connection, peer or external controller, the removed paused task should release MusicService after the one-minute grace period. A retained external binding may keep the service object alive.

Capture a Perfetto system trace with CPU scheduling, CPU frequency, process stats, power and Android view tracing, or the device's System Tracing app. Compare thread CPU time, wakeups, network traffic and wake-lock duration over the same interval. Paused crossfades must have no 16 ms gain updates, paused or finished video must have no 50 ms clock loop, and paused room/device sessions must have no periodic playback sampling. Disconnect the network during playback, pause, wait, then reconnect. Recovery must stay idle offline and restore the paused stream on the connection event. Paused or detached animated artwork must have no watchdog ticks. Repeat while playing to verify audio continuity, buffering recovery, offload and notification controls below and above API 33. Keep room keepalives and explicit downloads separate from the idle baseline. Backend checks do not establish battery savings or OEM service behavior.

## Deferred work

Keep credential decryption, file/font validation and large decoding off the main thread. Downloads restore on I/O before queue mutations. Successful storage and tracked-playlist reconciliation use their existing freshness intervals; failures do not advance them.

Cast discovery runs while the device picker is open and its activity is started. Stop discovery when hidden without disconnecting established playback. Cancel supported NSD resolutions and reject callbacks from an old discovery generation.

Preference writes update memory immediately and persist on one ordered worker. `Settings.flush()` waits for earlier writes and propagates persistence failures. Backup and restart use that boundary; crash handoff uses a bounded best-effort flush.
