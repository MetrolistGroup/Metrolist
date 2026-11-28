# MCP server

Android and desktop can expose a [Model Context Protocol](https://modelcontextprotocol.io) server so AI assistants and scripts can search songs, build playlists and control playback. It is off by default and lives in Integrations > MCP server. iOS does not offer it.

The server runs inside the app process while the main UI exists, so it stops when Metrolist is closed. It uses the Streamable HTTP transport on `POST /mcp`, answers each JSON-RPC request with a JSON body and accepts notifications with `202 Accepted`. It never pushes messages, so `GET` and `DELETE` return `405`. Supported protocol versions are `2025-06-18`, `2025-03-26` and `2024-11-05`.

## Access

Every request needs `Authorization: Bearer <token>`. The token is 32 random bytes, created when the server is first enabled, stored with the other secure settings and excluded from backups. Generating a new token restarts the server. Requests that carry an `Origin` header are refused, which keeps web pages, including DNS-rebinding attacks, away from the endpoint.

By default the server listens on `127.0.0.1`. "Allow other devices" binds all IPv4 interfaces so a computer on the LAN or a VPN such as Tailscale can reach a phone. The settings page lists the reachable addresses. The port defaults to 8765.

Claude Code example:

```sh
claude mcp add --transport http metrolist http://192.168.1.20:8765/mcp --header "Authorization: Bearer <token>"
```

## Tools

| Tool | Purpose |
| --- | --- |
| `search_songs` | YouTube Music song search; returns video IDs. |
| `list_playlists` | Library playlists with IDs, song counts and editability. |
| `get_playlist` | Songs stored for a library playlist. |
| `create_playlist` | New local playlist, or synced with `sync_to_youtube`. |
| `add_to_playlist` | Adds songs to an editable library playlist. |
| `play` | Replaces the queue with a playlist or video IDs, optionally shuffled. |
| `playback_control` | `pause`, `resume`, `toggle`, `next` or `previous`. |
| `now_playing` | Current song, play state, position and queue length. |

`create_playlist` and `add_to_playlist` accept `tracks` (objects with `video_id`, or `title` and `artist`) and `text`, which goes through the same parser as playlist file imports, so lines such as `Artist - Title`, CSV, M3U and JSON all work. Tracks without a video ID are matched the same way as the playlist importer, and unmatched tracks are returned to the client.

Tool descriptions and tool errors are protocol text for the client's model and are not localized.
