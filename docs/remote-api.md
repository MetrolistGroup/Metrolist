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

`create_playlist` and `add_to_playlist` accept a `tracks` array, playlist `text` (`Artist - Title` lines, CSV, M3U, JSON), or both. Each track object needs a valid `video_id` or a `title`. For title searches, include `artist`, `album` and `duration_seconds` (a positive integer) when available to distinguish recordings.

To retry unmatched songs, pass the response’s `unmatched_tracks` array as `tracks` to `add_to_playlist` with the destination `playlist_id`. The array retains the album and duration when supplied, including those parsed from playlist text. If an import stops part way, the error includes the `playlist` and `added_songs` so the client can finish it with `add_to_playlist`.

## MCP adapter

With the adapter on, `POST /mcp` speaks Streamable HTTP: each JSON-RPC request gets a JSON body, notifications get `202 Accepted`, and other methods get `405`. Supported protocol versions are `2025-06-18`, `2025-03-26` and `2024-11-05`. An unsupported `MCP-Protocol-Version` header returns `400` before the server runs the operation. The tools are the operations above. Clients use the same tokens.

```sh
claude mcp add --transport http metrolist http://127.0.0.1:8765/mcp --header "Authorization: Bearer <token>"
```

Tool descriptions and errors are protocol text for the client and are not localized.
