# Loopback Protocol

The bridge implements the subset of FluxDown's remote-server contract needed by
the browser extension. It listens on:

```text
http://127.0.0.1:17800
```

## Common behavior

- Request and response bodies use UTF-8 JSON.
- `X-FluxDown-Token` is required for every route except `OPTIONS` and `/ping`.
- `Origin` is mirrored in `Access-Control-Allow-Origin`. Requests without an
  `Origin` header receive `*`.
- The server closes the connection after each response and sends
  `Cache-Control: no-store`.
- Header blocks are limited to 32 KiB.
- `Content-Length` is required for request bodies. It must be unsigned decimal,
  at most 2 MiB (bounding HTTP parsing only; device command-argument limits for
  encoded `su -c` handoffs are not proven at 2 MiB). Conflicting lengths,
  `Transfer-Encoding`, conflicting duplicate key headers, control characters, and
  malformed header lines return `400` before any handoff.
- Supported item URL schemes are `http`, `https`, `ftp`, `magnet`, and `ed2k`.

## `OPTIONS` — CORS preflight

```http
OPTIONS /download HTTP/1.1
Origin: chrome-extension://example
```

Returns `204` with CORS headers.

## `GET /ping` — liveness

Authentication is not required.

```http
GET /ping HTTP/1.1
```

```json
{
  "success": true,
  "message": "pong",
  "app": "FluxDown Android Bridge",
  "version": "2.0.0"
}
```

The version is read from the installed APK's build metadata.

## `GET /api/v1/info` — authenticated readiness

```http
GET /api/v1/info HTTP/1.1
X-FluxDown-Token: REDACTED
```

Success:

```json
{
  "success": true,
  "message": "ready"
}
```

An invalid or missing token returns `401`.

## `POST /download` — single item

Request:

```http
POST /download HTTP/1.1
Content-Type: application/json
X-FluxDown-Token: REDACTED
```

```json
{
  "url": "https://example.com/archive.zip",
  "filename": "archive.zip",
  "cookies": "session=REDACTED",
  "referrer": "https://example.com/",
  "headers": {
    "User-Agent": "Example browser"
  }
}
```

Only `url` is required. `filename`, `cookies`, `referrer`, and `headers` are
optional. A JSON `null` for an optional field is treated as an omitted field.

Success:

```json
{
  "success": true,
  "message": "sent to FluxDown"
}
```

`audioUrl` is accepted as a field by the parser but rejected when non-empty,
because the custom-protocol handoff cannot merge separate audio and video
tracks.

## `POST /download/batch` — multiple items

```json
{
  "items": [
    {
      "url": "https://example.com/one.zip",
      "filename": "one.zip"
    },
    {
      "url": "magnet:?xt=urn:btih:EXAMPLE",
      "filename": "example"
    }
  ]
}
```

Bridge validates all 1–1,024 items before the first launch. An invalid batch
returns `400` with `sent: 0` and `total`. A bad item adds a one-based
`failedIndex`; a malformed, empty or oversized batch has no item index. Launches
within a batch run in order, at least 250 ms apart, stopping at the first failure.
Different batches can interleave. After Android reports a cold start, the next
launch waits for a longer intake interval. Neither interval guarantees that the
recipient has added the previous link to its form.

### Synchronous result

Batches with fewer than 40 items and no `X-FluxDown-Client: extension` header
wait for the launch commands. A successful `200` response looks like this:

```json
{
  "success": true,
  "message": "2 item(s) sent to FluxDown",
  "sent": 2,
  "total": 2
}
```

A launch failure returns `400` with `sent`, `total`, and `failedIndex`.
When the failing launch outcome is ambiguous (for example timeout code `124`,
negative exit code, or launcher exception), the response also includes
`code: "launch_uncertain"` so callers do not treat it as a clean refusal.
`sent` counts successful launch commands, not created or completed downloads.
A failed command cannot undo earlier launches.

### Asynchronous admission (after v2.0.0)

FluxDown extension `v0.6.15-rc.1` or newer polls receipts for batches with
transaction IDs (`v0.6.14` does not poll this HTTP endpoint). RC source
excerpts allow tracking manual batches in `notifyOnly` mode (without automatic
fallback); live browser verification of the RC extension remains pending.
Send `X-FluxDown-Client: extension` for a receipt even on small batches. Batches
of 40 or more items use receipts regardless of that header. Waiting for 100
launches would take at least 24.75 seconds, longer than the 15-second timeout
of the v0.5.9 extension. Instead, HTTP `202` means **accepted for processing**:

```json
{
  "success": true,
  "message": "accepted for handoff",
  "data": { "transactionIds": ["batch-id-0", "batch-id-1"], "pendingCount": 2 }
}
```

IDs are opaque and follow input order. Retry an asynchronous submission with the
**same body bytes** while it is running or within 60 seconds of termination to get
the original IDs without launching it again. A replay can omit `pendingCount`;
query the IDs for actual results. A different serialization, a new listener, or a
later retry can launch the items again. Synchronous submissions have no replay
protection. There is no persistent queue.

At most 12 asynchronous batches can be live at once, independently of the 12
active HTTP slots. A new batch that cannot reserve delivery or receipt capacity
gets `503` before launch. A matching retry does not need a free delivery slot.
A full set of *synchronous* requests can still delay admission at the HTTP layer.

## `POST /download/status` — batch receipt lookup

Send the same token header as for downloads. The body is limited to 64 KiB and
must contain 1–256 nonblank string IDs, each at most 128 characters. Split
longer lists across requests. Invalid queries return `400`, bad tokens `401`.

```json
{"transactionIds": ["batch-id-0", "batch-id-1"]}
```

```json
{
  "success": true,
  "message": "status",
  "data": { "statuses": { "batch-id-0": "accepted", "batch-id-1": "pending" } }
}
```

- `pending`: not yet resolved. Poll again later.
- `accepted`: the Android launch command succeeded, not proof of a download.
- `failed`: the command reported failure or the item was not attempted after an
  earlier failure. The extension can recover that item without replaying
  successfully launched items.
- `uncertain`: the launch outcome is ambiguous, for example after a timeout.
- `unknown`: no matching or retained receipt. Check FluxDown before resubmitting.

Only the current listener remembers receipts (up to 4,096 items). A command
whose result is ambiguous, such as a timeout, returns `uncertain` and is not
replayed automatically. A completed batch expires after 30 minutes and can be
evicted sooner under pressure once its 60-second replay window has passed.
Stopping the listener interrupts unfinished handoffs and clears lookup state.
Status checks are not downloads and do not appear in the activity history.

## Error responses

Errors use this JSON shape:

```json
{
  "success": false,
  "message": "remote_auth_failed"
}
```

| Status | Meaning |
| --- | --- |
| `400` | Invalid JSON, request size, header framing, URL scheme, missing URL, or failed/uncertain Root launch (`code: "launch_uncertain"` when ambiguous) |
| `401` | Missing or incorrect `X-FluxDown-Token` |
| `404` | Unknown route |
| `503` | `code: "queue_full"`: a queued request reached its read deadline or delivery/receipt capacity is full |

Common error messages include:

- `remote_auth_failed`
- `missing url`
- `unsupported URL scheme: <scheme>`
- `separate audioUrl is not supported by protocol handoff`
- `items array required`
- `root launch failed`

## Trust boundary

This protocol is intended only for a browser and FluxDown instance on the same
Android device. Do not expose it through port forwarding, `adb reverse`, a
reverse proxy, or a LAN-accessible tunnel. The token protects local endpoints;
it does not turn the service into a safe remote API.
