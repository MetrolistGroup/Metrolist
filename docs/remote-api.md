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
| `create_playlist` | New local playlist, or synced with `sync_to_youtube`. |
| `add_to_playlist` | Adds songs to an editable library playlist. |
| `play` | Replaces the queue with a playlist or video IDs, optionally shuffled. The count excludes blocked and unavailable songs. A newer selection or stop cancels a pending request. Rejected requests leave pending playback alone. |
| `playback_control` | `pause`, `resume`, `toggle`, `next` or `previous`. `pause` and `resume` act on the playback intent, so they are safe while a track loads. |
| `now_playing` | Current song, play state, position and queue length. |

Creating or editing a synced playlist requires YouTube Music sign-in. Local playlists work while signed out.

`create_playlist` and `add_to_playlist` accept a `tracks` array, playlist `text` (`Artist - Title` lines, CSV, M3U, JSON), or both. Supply a `video_id` to request a particular YouTube recording. For a search, give the `title` and include `artist`, `album` and `duration_seconds` when available. Duration is a non-negative integer in seconds. Zero, null and an omitted duration all mean unknown. The legacy sentinel `-1` also means unknown. The optional `custom_title` sets a display name after matching.

An unsupported provider link or malformed optional ID can be searched only when the playlist supplies both a title and an artist. Valid video IDs remain exact requests. A filename alone cannot start a search. Such entries carry `search_allowed: false` on retry without exposing the original path or URL. Supply a valid `video_id` to resolve one directly.

Check the import response for outstanding tracks and retry information. These arrays preserve recording details, including custom titles.

- `unmatched_tracks` lists entries without a confident match. Review the metadata or provide an exact video ID before retrying.
- `failed_tracks` lists lookups that could not finish after retries. Any such failure returns an HTTP error or MCP `isError: true`, even if other songs were saved.
- For an incomplete import, `retry_tracks` contains the full list in source order with exact video IDs for matched recordings. When a playlist is returned, pass this array as `tracks` to `add_to_playlist` with the returned `playlist.playlist_id`. Preserve duplicate entries. The importer compares recording counts with the copies already present. Replaying the original search text can select different recordings.

If no songs matched, the error includes the track arrays and no new playlist is created. Retry the original operation with the outstanding entries. If writing a playlist stops partway, the error includes `playlist`, `added_songs` and `failed_songs`. The latter counts write failures separately from lookup failures.

## Command line

`metrolist api` calls the same endpoints from a terminal or script. It connects to a Metrolist that is already running and prints the JSON answer, so an assistant with a shell can filter a large result before reading it.

```sh
export METROLIST_API_TOKEN=<token>
metrolist api
metrolist api search_songs --query "Daft Punk One More Time" --limit 3
metrolist api list_playlists | jq -r '.[] | select(.song_count < 10) | .name'
echo '{"name":"Test","text":"Daft Punk - One More Time"}' | metrolist api create_playlist --json -
```

`metrolist api --help` explains the setup and lists the operations, and `--help` after an operation lists its options. Both lists come from `/api/v1/operations`, so a new operation needs no CLI change. Option names are the argument names with hyphens. Repeat an array option for each item. Set `METROLIST_API_URL` for a port other than 8765 or another device. The CLI refuses to send the token to another device over HTTP, because others on the network could read it. Use an SSH tunnel, or set `METROLIST_API_ALLOW_HTTP=1` if the connection runs through a VPN. See [Network access](#network-access).

Programs that you start from the same shell can read an exported token. To avoid that, set it for one command only, as in `METROLIST_API_TOKEN=<token> metrolist api list_playlists`.

An operation that the API marks as destructive needs `--yes`.

Errors go to standard error. The exit code is `1` when the API cannot be reached or rejects the request, and `2` when the command is wrong. If the connection breaks before the answer arrives, the error says that the operation may have run, so check the result before you repeat it. Use the path of the executable or AppImage if `metrolist` is not on your `PATH`. The Windows app has no console, so redirect or pipe its output there and start it with `Start-Process -Wait` if you need the exit code.

## MCP adapter

With the adapter on, `POST /mcp` speaks Streamable HTTP: each JSON-RPC request gets a JSON body, notifications get `202 Accepted`, and other methods get `405`. Supported protocol versions are `2025-06-18`, `2025-03-26` and `2024-11-05`. An unsupported `MCP-Protocol-Version` header returns `400` before the server runs the operation. The tools are the operations above. Clients use the same tokens.

```sh
claude mcp add --transport http metrolist http://127.0.0.1:8765/mcp --header "Authorization: Bearer <token>"
```

Tool descriptions and errors are protocol text for the client and are not localized.
