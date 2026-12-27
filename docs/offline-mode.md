# Offline mode

Offline mode is in the account menu on every platform. "Wi-Fi only" blocks mobile data, and "No internet" blocks every connection. Desktop offers only "No internet" because it does not detect mobile data. The setting stays on the device and is left out of settings backups.

`PlaybackNetworkStateStore` combines the device's network with the setting. While the setting blocks the network, `state` reports no connection, so screens, playback and background work that already handle a lost connection need no extra check. Read `blocked` only where the cause matters, such as sign-in pages and paused downloads. Until the platform reports its first network, "Wi-Fi only" treats it as mobile data.

## Adding network code

Requests are also refused at the transport, so a missed check cannot use data:

- OkHttp clients derived from `SharedHttp` are guarded. A separate client needs `refuseInOfflineMode()` and an `OfflineModeCallTracker`, which ends calls that are open when blocking starts.
- Other Ktor clients install `OfflineModeGuard`.
- Media3 HTTP sources on Android are wrapped in `OfflineModeDataSourceFactory`.
- WebViews, embedded browsers, FFmpeg URLs, AVPlayer and Sentry load data themselves. Check `blocked` before starting them.

Loopback and local network addresses stay reachable, so Device Connect, casting and local AI servers keep working.

## Home and playback

`forOfflineMode()` limits Home to songs, albums, artists and playlists with audio on the device. On Android and iOS, Quick picks also draws from saved songs. Desktop Home has no library sections, so it points to the library when nothing is left. A lost connection does not hide anything.

Next, Previous and the end of a song move to the nearest saved song in the queue. When there is none, Next and Previous on desktop keep the current song.

The desktop token page is unloaded when blocking starts, but its WebKit process can keep an idle connection open until the server closes it.

## Downloads and lyrics

Queued downloads wait while the internet is blocked and continue afterwards. An interrupted transfer returns to the queue without counting as a failure. Android can still turn a song in the cache into a download.

The offline mode dialog can download lyrics for all downloaded and cached songs. It skips songs that already have lyrics and needs a connection, so run it before turning offline mode on.
