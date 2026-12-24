# Architecture

## Context

FluxDown's browser extension can hand downloads to a remote FluxDown instance
over HTTP. On Android, Chromium-based browsers still show an additional
confirmation when a page or extension tries to open a custom protocol.

FluxDown Bridge places a small remote endpoint on the Android device and uses
Root to start FluxDown's exported activity directly. The browser extension and
FluxDown APK remain unchanged.

## Components

| Component | Responsibility |
| --- | --- |
| `MainActivity` | Miuix home screen, token management, notification preferences, connection checks and recent handoffs |
| `BridgeService` | Foreground service lifecycle, notification channels, and service restart policy |
| `BridgeServer` | Loopback HTTP server, token checks, request parsing, CORS, and URI construction |
| `RootLauncher` | Runs `su -c` commands with a timeout and opens `ExternalDownloadActivity` |
| `BridgePrefs` | App-private token, enabled state, and quiet-notification preference |
| `BootReceiver` | Restarts the service after boot only when the user left it enabled |

## Implementation language

The Android application is implemented entirely in Kotlin:

- Compose UI, lifecycle, service controls, preferences, and platform
  integration use Kotlin.
- The compact HTTP server and root-process adapter use Kotlin with JDK sockets,
  executors, and process APIs rather than an additional framework or runtime.

Rust is not used in the bridge itself. A Rust rewrite would still require the
JVM/Compose process for Android UI and service APIs, while adding JNI/NDK build
variants, binary size, lifecycle bridging, and crash-debugging complexity for a
workload that handles only a few short loopback requests.

Rust becomes appropriate if FluxDown Bridge later grows a portable, CPU-heavy
download engine, protocol parser, hashing pipeline, or shared desktop/mobile
core. That component should then be isolated behind a stable native interface;
the Android service and notification layer should remain Kotlin.

## Request flow

```mermaid
sequenceDiagram
    participant Ext as Browser extension
    participant Srv as BridgeServer
    participant Root as RootLauncher
    participant FD as FluxDown Android

    Ext->>Srv: POST /download + X-FluxDown-Token
    Srv->>Srv: Validate method, token, JSON, URL scheme
    Srv->>Root: fluxdown://download?... URI
    Root->>FD: su -c am start -n com.fluxdown.app/.ExternalDownloadActivity
    FD-->>Root: process exit status
    Root-->>Srv: success or failure
    Srv-->>Ext: JSON response
```

For a single item or synchronous batch, the HTTP response reflects the launch
command result. For [asynchronous batches](PROTOCOL.md#asynchronous-admission-after-v200),
`202` confirms validation and admission only. Each item has a receipt that
clients can query separately. A successful launch does not confirm that
FluxDown created or completed a download.

## Server lifecycle

1. The user enables the service from the UI.
2. `BridgeService` calls `startForeground` before accepting traffic.
3. `BridgeServer` binds to `127.0.0.1:17800`.
4. One selector handles socket events. Up to 12 active slots cover reading and
   handoff, with 50 more sockets allowed to wait, including idle preconnections.
   A `202` does not free a slot until delivery finishes. While the 12 slots are
   busy, admitted probes and bounded status queries still run on the selector.
   Workers validate downloads and launch activities, retiring after ten idle seconds.
5. `onDestroy` closes the listening socket, releases clients and interrupts workers.
6. `START_STICKY` allows Android to recreate the service when appropriate.
7. A process-local StateFlow publishes listener lifecycle events to the UI; the
   stored enabled preference represents user intent, not proof of a live port.
8. The service observes access-token preference changes and updates the existing
   server in place. No UI timer or service restart is involved.
9. A second process-local StateFlow stores the last 50 events, latest request
   and handoff, and cumulative counters. It contains no request content. It
   resets on explicit clear or process exit; the UI observes changes without polling.

Android still receives the notification required by `startForeground`. On
Android 13+, denying notification permission hides it from the notification
drawer while foreground-service notices remain in Active apps. Opening Bridge
does not request that permission again. A third-party freezer can still suspend
the process, including when it exempts only apps with visible notifications;
Bridge must be excluded from that freezing policy for continuous reception.

### Measured request-path optimization (2026-12-24)

The frozen baseline release build emitted one INFO request record for each
validated `/ping` request. The minimal change in `BridgeServer` keeps startup
and operational warnings, but moves the per-request record behind
`Log.isLoggable("FluxDownBridge", DEBUG)` and emits it at DEBUG. With the tag at
its default INFO level, the candidate emitted zero per-request records; setting
`log.tag.FluxDownBridge` to DEBUG restored the diagnostic record without
changing the HTTP response. `BridgeServerLoggingPropertyTest` covers the
response/logging contract, and the final Android run verified both filter
states.

The same native client (100 warmups, then 3 repeats × 3 rounds × 500 fresh
serial loopback connections) was run in three interleaved cycles per side for
foreground screen-on, actual background (launcher top-resumed), and screen-off
(Dozing/Asleep). Each reported side therefore has 27 validated steady-state
rounds after excluding its 100-request warmup per cycle. Baseline was the
frozen current-source APK
`d4f559f7993cb94459c395369b63668b083fa542fa55dee7c075833b6d85e517`; candidate
was the final current-source release build
`37fe369f77df2a2c7b5ecf103f4c7bf10794a80b2750a2ad84dba858dd54dff8`. Both ran
on the same temporary COW AVD: Android 17/API 37, x86_64, SwiftShader,
1080×2400/420 dpi, serial `emulator-5582`. The candidate SHA includes the
constructor-compatibility fix; the table below was remeasured against that
exact APK. It is not the immutable published v2.0.0 asset (SHA-256
`9255266c248152d7fb51d444d008510fc27369045c622330b516e556cd9d4bb7`). Every
native-client response passed HTTP status, content-length and JSON/pong checks.

| State | Valid rounds/side | Throughput median | p50 median | p95 median | App CPU ticks median |
| --- | ---: | ---: | ---: | ---: | ---: |
| Foreground, screen on | 27 | 3499.24 → 3756.21 ops/s (+7.34%) | 242.92 → 225.13 µs (-7.32%) | 469.25 → 429.81 µs (-8.40%) | 82 → 79 (-3.66%) |
| Background, screen on | 27 | 3718.83 → 4156.00 ops/s (+11.76%) | 229.78 → 202.14 µs (-12.03%) | 462.95 → 398.52 µs (-13.92%) | 59 → 47 (-20.34%) |
| Background, screen off (Dozing/Asleep) | 27 | 3484.71 → 3864.19 ops/s (+10.89%) | 233.12 → 220.72 µs (-5.32%) | 501.10 → 392.73 µs (-21.63%) | 56 → 50 (-10.71%) |

These are emulator CPU/timing proxies, not a physical battery measurement or
ARM result. PSS deltas varied between runs and are not claimed as an
improvement. The final APK was confirmed as an active foreground service while
the app notification setting was IMPORTANCE_NONE; loopback still accepted
requests. The isolated AVD did not have `com.fluxdown.app` installed, so actual
FluxDown Activity handoff/download completion was NOT RUN. `simpleperf` was
unavailable because emulator perf events were denied. The raw client rounds,
process counters and filtered logcat captures are archived in
[`docs/performance-evidence/2026-12-24-request-log-differential.zip`](performance-evidence/2026-12-24-request-log-differential.zip)
(SHA-256 `7af62d8f6a03a43a67c0f7affbd663f322a815bdf926c3b0bc598a50c689e59b`).

The service never binds to `0.0.0.0` and has no LAN discovery mechanism.

## Intent handoff

The generated URI has this shape:

```text
fluxdown://download?url=...&filename=...&cookies=...&referrer=...&headers=...
```

Every component is URL-encoded as UTF-8. A literal single quote is encoded before
the URI is included in the shell command, and the complete URI is quoted inside
the root command.

## Security boundaries

- The bearer token is a 256-bit `SecureRandom` value encoded as unpadded Base64URL.
- `MessageDigest.isEqual` performs constant-time token comparison.
- Request headers are limited to 32 KiB and bodies to 2 MiB.
- Supported schemes are allowlisted.
- Headers and body share a three-second monotonic deadline from the first read.
  More bytes do not renew it. An idle preconnection has its own three-second limit.
- FluxDown launch commands are serialized and limited to 20 seconds. The Root
  self-check uses the same bounded subprocess reader but is an independent UI
  action.
- Backups are disabled in the manifest.
- The foreground notification provides a visible reminder while the server runs.

## Deliberate trade-offs

- **Local HTTP instead of native messaging:** the Android Chromium environment
  does not offer the same desktop native-messaging bridge.
- **Root for launch:** this avoids maintaining a patched FluxDown APK or Xposed
  module and preserves FluxDown's normal update path.
- **Small server implementation:** only the routes used by the extension are
  implemented, which keeps the attack surface and dependency count low.
- **No remote multi-device proxy:** exposing the service beyond loopback would
  change the trust model and require TLS, user provisioning, and stronger
  authorization.
