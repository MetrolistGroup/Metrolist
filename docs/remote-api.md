# Remote API

Android and desktop can expose a local HTTP API so scripts and AI assistants can search songs, build playlists and control playback. The [Model Context Protocol](https://modelcontextprotocol.io) (MCP) is an optional adapter on top of the same operations. Both are off by default and live in Integrations > Remote API. iOS does not offer them.

The server runs inside the app process while the main UI exists, so it stops when Metrolist is closed. To reach the API from another device, use your own network, VPN or SSH tunnel.

## Structure

`RemoteApi` owns the operations (search, playlists, playback). `RemoteApiService` owns routing and authorization and is independent of the transport. The HTTP server only turns requests into `ApiRequest` objects. `/api/v1/*` runs operations directly, and `McpAdapter` maps MCP `tools/call` onto the same operations, so errors, limits and authorization behave the same on both.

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
| `list_playlists` | Local playlists and the active account's bookmarks, with IDs, song counts and editability. |
| `get_playlist` | Songs stored for a library playlist. |
| `analyze_playlists` | One row per editable playlist: size, liked songs, median position in Liked Songs, shared songs and samples. |
| `export_playlists` | Names and video IDs of the editable playlists, as a backup. |
| `compare_playlists` | Compares the library with an export and lists renamed, changed, reordered and missing playlists. |
| `analyze_listening` | Totals, top artists, liked songs by period, most played songs and songs that are in many playlists. |
| `get_guide` | Instructions for a larger task: `clean-up-library` or `listener-profile`. |
| `create_playlist` | New local playlist, or synced with `sync_to_youtube`. |
| `add_to_playlist` | Adds songs to an editable library playlist. Copies that are already there count, so list a song twice to have it twice. |
| `remove_from_playlist` | Removes every copy of up to 25 songs, given as `video_ids`, from an editable library playlist. |
| `rename_playlist` | Renames an editable library playlist. |
| `rename_playlists` | Renames up to 25 playlists. `dry_run` checks the list and reports duplicate names. |
| `delete_playlist` | Permanently deletes an editable library playlist. |
| `play` | Replaces the queue with a playlist or video IDs, optionally shuffled. The count excludes blocked and unavailable songs. A newer selection or stop cancels a pending request. Rejected requests leave pending playback alone. |
| `playback_control` | `pause`, `resume`, `toggle`, `next` or `previous`. `pause` and `resume` act on the playback intent, so they are safe while a track loads. |
| `now_playing` | Current song, play state, position and queue length. |

Creating, editing or deleting a synced playlist requires YouTube Music sign-in and also changes it on YouTube Music. Local playlists work while signed out.

`remove_from_playlist` returns `removed_video_ids`, `missing_video_ids`, `failed_video_ids` and `unconfirmed_video_ids`. A song that was not in the playlist is missing, not failed. Any failed or unconfirmed song returns an error even if others were removed. Failed songs can be retried. An unconfirmed removal may have reached YouTube Music although Metrolist could not finish it, for example because the connection broke. Check it in YouTube Music first, because `get_playlist` can still return the stored copy.

`rename_playlist` and `delete_playlist` also say in the error when a change may have reached YouTube Music.

`remove_from_playlist` and `delete_playlist` cannot be undone. If YouTube Music cannot find a synced playlist, removing songs, renaming and deleting return an error and leave the copy in the library as it is. `GET /api/v1/operations` marks them with `"destructive": true`, and the MCP adapter sends `destructiveHint` and `readOnlyHint` tool annotations, so clients can ask before running them. Metrolist does not ask itself: any client with a token can run every operation.

`create_playlist` and `add_to_playlist` accept a `tracks` array, playlist `text` (`Artist - Title` lines, CSV, M3U, JSON), or both. Supply a `video_id` to request a particular YouTube recording. For a search, give the `title` and include `artist`, `album` and `duration_seconds` when available. Duration is a non-negative integer in seconds. Zero, null and an omitted duration all mean unknown. The legacy sentinel `-1` also means unknown. The optional `custom_title` sets a display name after matching.

An unsupported provider link or malformed optional ID can be searched only when the playlist supplies both a title and an artist. Valid video IDs remain exact requests. A filename alone cannot start a search. Such entries carry `search_allowed: false` on retry without exposing the original path or URL. Supply a valid `video_id` to resolve one directly.

Check the import response for outstanding tracks and retry information. These arrays preserve recording details, including custom titles.

- `unmatched_tracks` lists entries without a confident match. Review the metadata or provide an exact video ID before retrying.
- `failed_tracks` lists lookups that could not finish after retries. Any such failure returns an HTTP error or MCP `isError: true`, even if other songs were saved.
- For an incomplete import, `retry_tracks` contains the full list in source order with exact video IDs for matched recordings. When a playlist is returned, pass this array as `tracks` to `add_to_playlist` with the returned `playlist.playlist_id`. Preserve duplicate entries. The importer compares recording counts with the copies already present. Replaying the original search text can select different recordings.

If no songs matched, the error includes the track arrays and no new playlist is created. Retry the original operation with the outstanding entries. If writing a playlist stops partway, the error includes `playlist`, `added_songs` and `failed_songs`. The latter counts write failures separately from lookup failures.

## Organize a library

`analyze_playlists` reads stored songs only, so it makes no request to YouTube Music. A row has `stored_songs` when some songs are not stored yet, and no `song_count` when the size is unknown. `median_liked_position` is 0 for the newest like. `include_saved` adds playlists saved from other people. `analyze_listening` also reads stored songs only, and `incomplete_playlists` counts the playlists it knows only in part. Its most played songs come from the listening history of this device, whichever account was signed in. Any client with a token can read this report, so give a token only to scripts and assistants that may see it.

`export_playlists` and `compare_playlists` load playlists that are not stored completely, and use the stored copy of the others. Save the export to a file before a large change and pass its `playlists` array back afterwards, in several calls if it is larger than the request limit of 4 MiB. `playlist_ids` limits an export to some playlists and reads the songs of the synced ones from YouTube Music again, so it can confirm before a deletion that the songs are elsewhere. The names are the stored ones. In a comparison, `added_video_ids` and `removed_video_ids` name a song once for each copy, and `reordered` covers the songs whose number of copies did not change. A playlist that cannot be read completely, for example while the device is offline or a song still waits to be sent, is listed in `unread_playlist_ids` instead of being exported or compared in part.

`rename_playlists` checks the whole list before the first rename. The result has the number `renamed`, or `would_rename` with `dry_run`, and `duplicate_names`, the new names that another playlist also has. If some renames fail, the operation returns an error with the same fields, although the other renames are applied. `failed_playlist_ids` can be retried. YouTube Music cannot find those in `missing_playlist_ids`, so a retry does not help. `unconfirmed_playlist_ids` may have been renamed, so check them first.

`get_guide` returns one of the [skill files](../shared/src/commonMain/composeResources/files/skills) in the [Agent Skills](https://agentskills.io) format, so people can also copy them into their assistant.

## MCP adapter

With the adapter on, `POST /mcp` speaks Streamable HTTP: each JSON-RPC request gets a JSON body, notifications get `202 Accepted`, and other methods get `405`. Supported protocol versions are `2025-06-18`, `2025-03-26` and `2024-11-05`. An unsupported `MCP-Protocol-Version` header returns `400` before the server runs the operation. The tools are the operations above. Clients use the same tokens.

```sh
claude mcp add --transport http metrolist http://127.0.0.1:8765/mcp --header "Authorization: Bearer <token>"
```

Tool descriptions and errors are protocol text for the client and are not localized.
