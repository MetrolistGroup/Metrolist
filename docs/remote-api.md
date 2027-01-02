# Remote API

Android and desktop can expose a local HTTP API so scripts and AI assistants can control playback, the queue, the library, downloads and a few settings. The [Model Context Protocol](https://modelcontextprotocol.io) (MCP) is an optional adapter on top of the same operations. Both are off by default and live in Integrations > Remote API. iOS does not offer them.

The server runs inside the app process while the main UI exists, so it stops when Metrolist is closed. To reach the API from another device, use your own network, VPN or SSH tunnel.

## Structure

`RemoteApi` holds the search and playlist operations and collects the ones in `PlaybackOperations`, `LibraryOperations`, `DownloadOperations` and `SettingOperations`. `RemoteApiService` owns routing and authorization and is independent of the transport. The HTTP server only turns requests into `ApiRequest` objects. `/api/v1/*` runs operations directly, and `McpAdapter` maps MCP `tools/call` onto the same operations, so errors, limits and authorization behave the same on both.

To add an operation, add an `ApiOperation` to the list of its area and call the function that the app's own screens use. Its `effect` states whether it reads, changes or deletes data. Prefer an operation that returns plain data over one that builds a report, because an assistant can combine small operations itself. Keep the description short: MCP clients load every description into the model's context.

## Playback adapters

HTTP and MCP share one `RemotePlayer` per API host. Use it for user commands, including explicit pause and resume. It resolves queue entry IDs on the player thread and checks the selection generation after song lookups. Its snapshot reads the live queue, speed and timer without waiting for a screen to collect state. Cast position, duration, volume and play state belong to the matching queue entry. After a cast command, the API waits up to 300 ms for a receiver update. A slower receiver can still report the old state in that reply.

The Kotlin interfaces live in `shared.playback.remote`. `RemotePlayback` reads status and controls playback, position in milliseconds and volume between 0 and 1. `VariableSpeedPlayback` adds speed and `QueuePlayback` adds skips. [Device Connect](device-connect.md) and [Listen Together](listen-together.md) apply incoming commands through their own implementations. Routing those commands back through the user controls would send them to the peer again.

A `PlaybackReceiver` loads a `ReceiverMedia` with a session URL and display metadata. The cast proxy owns the source and handles GET, HEAD and single byte ranges. FCast, Google Cast, DLNA and Sonos fetch that URL. [Sendspin](sendspin.md) decodes it on the sender. The JVM proxy stages a new URL until the receiver accepts the track. The [iOS proxy](ios-casting.md) retires the previous URL immediately. Neither HTTP API responses nor MCP tools expose the stream URL.

## Enable, authenticate and disconnect

1. Turn on "Enable remote API". Turn on "MCP adapter" only if an assistant needs it.
2. Under Clients choose "Add client", enter a name and copy the token. It is shown once; only a hash is stored. Give each script or assistant its own client.
3. Send `Authorization: Bearer <token>` with every request.
4. To disconnect a client, choose Revoke next to it. Its next request is rejected. The list shows when each client last used the API.

The listener can fail to start, for example when the port is taken. The page then shows the error and the app keeps running.

Credentials are kept in the secure settings (platform secret store on desktop) and are not included in backups. Requests that carry an `Origin` header are refused, which keeps web pages and DNS-rebinding attacks away.

## Network access

By default the server listens on `127.0.0.1` and rejects every non-loopback request. "Allow other devices" binds all IPv4 interfaces; a request from another device is then accepted only with a valid client token. The default port is 8765.

LAN access is plain HTTP. The token is sent in clear text, so do not use it over an untrusted network. Use a VPN such as WireGuard or Tailscale, or an SSH tunnel (`ssh -L 8765:127.0.0.1:8765 phone`) and keep the server on loopback.

## HTTP endpoints

Request bodies are JSON objects of at most 4 MiB; larger ones, including chunked ones, get `413`. Errors are `{"error": "..."}` with status `400` for rejected input, `404` for unknown operations, `401` without a valid token, `403` for `Origin` or disallowed remote requests and `500` with a fixed message for unexpected failures (details go to the app log).

```sh
curl -H "Authorization: Bearer <token>" http://127.0.0.1:8765/api/v1/operations
curl -H "Authorization: Bearer <token>" -d '{"query":"Daft Punk One More Time"}' http://127.0.0.1:8765/api/v1/search_songs
```

`GET /api/v1/operations` lists the operations with their input schemas. `POST /api/v1/<operation>` runs one.

| Operation | Purpose |
| --- | --- |
| `search_songs` | YouTube Music song search; returns video IDs. |
| `search_catalog` | YouTube Music album or artist search, by `type`. |
| `get_album` | An album and its songs. |
| `list_playlists` | Local playlists and the active account's bookmarks, with IDs, song counts and editability. |
| `get_playlist` | Songs stored for a library playlist. |
| `get_playlists` | Songs of several library playlists, or of all of them. |
| `create_playlist` | New local playlist, or synced with `sync_to_youtube`. |
| `add_to_playlist` | Adds songs to an editable library playlist. |
| `remove_from_playlist` | Removes every copy of the songs in `video_ids` from an editable library playlist. |
| `rename_playlist` | Renames an editable library playlist. |
| `delete_playlist` | Permanently deletes an editable library playlist. A synced one must belong to the signed-in account. |
| `play` | Replaces the queue with a playlist or video IDs, optionally shuffled. The count excludes blocked and unavailable songs. A newer selection or stop cancels a pending request. Rejected requests leave pending playback alone. |
| `playback_control` | `pause`, `resume`, `toggle`, `next` or `previous`. `pause` and `resume` act on the playback intent, so they are safe while a track loads. |
| `set_playback` | Any of `position_seconds`, `volume` (0 to 100), `speed` (0.5 to 2), `shuffle` and `repeat` (`off`, `all`, `one`). |
| `set_sleep_timer` | `minutes`, where 0 turns the timer off, or `after` with `current_song` or `queue`. Fading out and finishing the song follow the timer defaults in the app. |
| `start_radio` | Replaces the queue with a radio of `video_id` or of the current song. |
| `now_playing` | Current song, play state, position, volume, speed, shuffle, repeat, sleep timer and queue length. |
| `get_queue` | Queue entries with their `entry_id`, and the index of the current song. |
| `add_to_queue` | Adds songs with `position` `next` or `end` without interrupting the current song. |
| `remove_from_queue` | Removes the entries in `entry_ids`. |
| `move_in_queue` | Moves an entry to an `index`. |
| `play_from_queue` | Jumps to an entry and plays it. |
| `clear_queue` | Removes every song except the current one. |
| `list_library` | Liked songs, saved albums or followed artists, newest first, by `type`. |
| `like_songs` | Likes songs, or unlikes them with `liked: false`. |
| `save_album` | Saves an album, or removes it with `saved: false`. |
| `follow_artist` | Follows an artist, or unfollows with `followed: false`. |
| `get_history` | Played songs, the last played first. Each song appears once, with its last play. |
| `get_listening_stats` | Plays, listening time and the most played songs, artists and albums of the last `days` or of the whole history. |
| `get_lyrics` | Lyrics of `video_id` or of the current song, with start times when they are synced. |
| `list_downloads` | Downloads with their state: `downloading`, `queued`, `paused`, `failed` or `downloaded`. |
| `download_songs` | Queues songs for download. |
| `retry_downloads` | Retries the failed downloads in `video_ids`, or all of them. |
| `cancel_downloads` | Cancels the unfinished and failed downloads in `video_ids`, or all of them. |
| `remove_downloads` | Deletes finished downloads from the device. |
| `get_settings` | The settings that `change_settings` accepts. |
| `change_settings` | Changes some queue, playback, history and theme settings. |

Lists take `offset` and `limit` and answer with `next_offset` until the last page. `get_playlists` pages by playlist instead: each answer has whole playlists with up to 500 songs in total, and at least one. A playlist that could not be read has an `error` and does not fail the request.

The queue operations use entry IDs, because the same song can be in the queue twice. Read the queue again after it was replaced or the app was restarted. `add_to_queue` with `end` works like Add to queue in the app: with the setting `add_to_queue_before_upcoming` on, which is the default, the songs come before the upcoming ones that were not added by hand. A Listen Together guest cannot change the queue; the room host controls it.

Likes, saved albums and followed artists also change on YouTube Music while an account is signed in. Metrolist sends likes in the background, so `like_songs` does not wait for YouTube Music.

`SettingOperations` lists the settings by hand. Add only settings that take effect when their property is set, and never accounts, credentials, paths, addresses, proxy settings or the settings of the remote API.

Creating, editing or deleting a synced playlist requires YouTube Music sign-in and also changes it on YouTube Music. Local playlists work while signed out.

`remove_from_playlist` removes all the songs in one edit and returns `removed_video_ids`, plus `missing_video_ids` for songs that were not in the playlist. If YouTube Music does not confirm an edit, the request fails and Metrolist keeps its copy. Retrying `rename_playlist`, `remove_from_playlist` or `delete_playlist` is safe.

`remove_from_playlist`, `delete_playlist`, `clear_queue` and `remove_downloads` cannot be undone through the API. `GET /api/v1/operations` marks them with `"destructive": true`, and the MCP adapter sends the `destructiveHint` and `readOnlyHint` tool annotations, so clients can ask before running them. Metrolist does not ask itself: any client with a token can run every operation.

`create_playlist` and `add_to_playlist` accept a `tracks` array, playlist `text` (`Artist - Title` lines, CSV, M3U, JSON), or both. Supply a `video_id` to request a particular YouTube recording. For a search, give the `title` and include `artist`, `album` and `duration_seconds` when available. Duration is a non-negative integer in seconds. Zero, null and an omitted duration all mean unknown. The legacy sentinel `-1` also means unknown. The optional `custom_title` sets a display name after matching.

An unsupported provider link or malformed optional ID can be searched only when the playlist supplies both a title and an artist. Valid video IDs remain exact requests. A filename alone cannot start a search. Such entries carry `search_allowed: false` on retry without exposing the original path or URL. Supply a valid `video_id` to resolve one directly.

Check the import response for outstanding tracks and retry information. These arrays preserve recording details, including custom titles.

- `unmatched_tracks` lists entries without a confident match. Review the metadata or provide an exact video ID before retrying.
- `failed_tracks` lists lookups that could not finish after retries. Any such failure returns an HTTP error or MCP `isError: true`, even if other songs were saved.
- For an incomplete import, `retry_tracks` contains the full list in source order with exact video IDs for matched recordings. When a playlist is returned, pass this array as `tracks` to `add_to_playlist` with the returned `playlist.playlist_id`. Preserve duplicate entries. The importer compares recording counts with the copies already present. Replaying the original search text can select different recordings.

If no songs matched, the error includes the track arrays and no new playlist is created. Retry the original operation with the outstanding entries. If writing a playlist stops partway, the error includes `playlist`, `added_songs` and `failed_songs`. The latter counts write failures separately from lookup failures.

## MCP adapter

With the adapter on, `POST /mcp` speaks Streamable HTTP: each JSON-RPC request gets a JSON body, notifications get `202 Accepted`, and other methods get `405`. Supported protocol versions are `2025-06-18`, `2025-03-26` and `2024-11-05`. An unsupported `MCP-Protocol-Version` header returns `400` before the server runs the operation. The tools are the operations above. Clients use the same tokens.

```sh
claude mcp add --transport http metrolist http://127.0.0.1:8765/mcp --header "Authorization: Bearer <token>"
```

Tool descriptions and errors are protocol text for the client and are not localized.
