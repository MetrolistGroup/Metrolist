# Remote API

Android and desktop can expose a local HTTP API so scripts and AI assistants can search songs, build playlists and control playback. The [Model Context Protocol](https://modelcontextprotocol.io) (MCP) is an optional adapter on top of the same operations. Both are off by default and live in Integrations > Remote API. iOS does not offer them.

The server runs inside the app process while the main UI exists, so it stops when Metrolist is closed. To reach the API from another device, use your own network, VPN or SSH tunnel. To reach the MCP adapter from ChatGPT, turn on the [public link](#public-link-for-chatgpt).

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

## Public link for ChatGPT

ChatGPT connects to MCP servers from the internet and cannot send custom headers, so it cannot reach the local server directly. "Public link for ChatGPT" routes the MCP adapter through an SSH reverse tunnel to [localhost.run](https://localhost.run). It is off by default, needs "Enable remote API" and "MCP adapter", and is not available on iOS.

### Enable and connect

1. Turn on "Public link for ChatGPT". The page shows "Connecting" and then the link as `https://<name>.lhr.life/mcp/…`. Choose Copy to put the whole link on the clipboard; the secret at its end is not shown on screen and the copy is marked sensitive on Android.
2. In ChatGPT, enable developer mode, add a custom MCP connector, paste the link as its server URL and choose "No authentication". The secret in the link is the authentication.

The provider assigns a new address when the tunnel reconnects (after a network change, or when it rotates the domain), so copy the link again and update the connector. Reconnects use a growing delay of up to a minute, and the page shows the error while the tunnel is down. Free localhost.run tunnels are rate limited by the provider.

### Authorization

Turning the link on creates a client named "ChatGPT (public link)" with a fresh random secret and revokes the previous one. It is listed under Clients with the other clients, only its hash is stored and the secret is not kept anywhere on the device; it exists only in the link. The secret is accepted only as the path of `POST /mcp/<secret>`, compared in constant time against the stored hashes, and is not a header token. Everything else on the link, including a wrong or revoked secret, returns `404`. The tunnel ends at its own loopback-only listener that serves nothing but that path, so link traffic is never treated as local and cannot reach `/api/v1/*`.

### What is encrypted

The app opens an SSH connection to `nokey@localhost.run` with rsa-sha2-256 host key checking against a pinned key (`SHA256:FV8IMJ4IYjYUTnd6on7PqbRjaZf4c1EhhEBgeUdE94I`); a different key ends the connection, and nothing is trusted on first use. Key exchange uses `diffie-hellman-group14-sha256` or stronger, AES-CTR and HMAC-SHA-256, all available on Android's crypto providers. Between ChatGPT and the provider the link is HTTPS. The provider terminates that TLS session and can see the requests and responses, including the secret. Treat the link like a password, and do not use it for anything you would not let the provider read.

### Disconnect

Turn the switch off, turn off the remote API or the MCP adapter, or close Metrolist. The tunnel closes and the link's client is revoked, so a copied link stops working at once. Choosing Revoke on "ChatGPT (public link)" under Clients also kills the link while the tunnel stays up.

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
| `list_playlists` | Library playlists with IDs, song counts and editability. |
| `get_playlist` | Songs stored for a library playlist. |
| `create_playlist` | New local playlist, or synced with `sync_to_youtube`. |
| `add_to_playlist` | Adds songs to an editable library playlist. |
| `play` | Replaces the queue with a playlist or video IDs, optionally shuffled. A newer playback change wins over a `play` still resolving songs. |
| `playback_control` | `pause`, `resume`, `toggle`, `next` or `previous`. `pause` and `resume` act on the playback intent, so they are safe while a track loads. |
| `now_playing` | Current song, play state, position and queue length. |

`create_playlist` and `add_to_playlist` accept `tracks` (objects with `video_id`, or `title` and `artist`) and `text`, which goes through the playlist file parser (`Artist - Title` lines, CSV, M3U, JSON). Unmatched tracks are returned. If an import stops part way, the error includes the `playlist` and `added_songs` so the client can finish it with `add_to_playlist`.

## MCP adapter

With the adapter on, `POST /mcp` speaks Streamable HTTP: each JSON-RPC request gets a JSON body, notifications get `202 Accepted`, and other methods get `405`. Supported protocol versions are `2025-06-18`, `2025-03-26` and `2024-11-05`. The tools are the operations above. Clients use the same tokens.

```sh
claude mcp add --transport http metrolist http://127.0.0.1:8765/mcp --header "Authorization: Bearer <token>"
```

Tool descriptions and errors are protocol text for the client and are not localized.
