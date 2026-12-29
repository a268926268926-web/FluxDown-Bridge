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
| `MainActivity` | Official Material 3 Expressive home screen, token management, notification preferences, connection checks and recent handoffs |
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
4. One selector handles up to 12 active requests and 50 waiting sockets, including
   idle preconnections. Admitted probes and bounded status queries still run on
   the selector when the request slots are busy. Synchronous downloads keep a
   slot while waiting for launch results. An asynchronous batch reserves one of
   12 separate delivery slots before `202`; its HTTP slot ends with the reply.
   One sender takes one item per turn, returning an unfinished batch to the tail.
   An identical retry reuses the receipt without reserving another turn. The
   sender and request workers retire after ten idle seconds. HTTP worker
   creation tracks concurrent admitted clients, so a sequence of individual
   downloads can reuse one worker rather than grow the pool to twelve.
5. `onDestroy` closes the listener and clients, interrupts workers and cancels
   queued turns. Nothing is persisted or replayed on a new listener. An Android
   launch that already took effect cannot be undone.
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

### Field note: notification drawer (user screenshot, 2026-12-24)

The normal notification list contains a grouped **FluxDown** notification with
two `下载完成` entries. These are download-completion notices owned by FluxDown;
they do not report Bridge startup, listening state or handoff state. In the
separate **静音** section, an **Android 系统** notice says `某个应用仍在使用中`
and names `FluxDown Bridge`, warning that it may affect battery life. That card
is the system's visible foreground-app/battery notice, not Bridge's own
ongoing notification. The Bridge notification, whose configured title is
`FluxDown Bridge 正在运行`, is not visible in this capture.

This is consistent with a service notification hidden from the drawer while
Android still recognizes the foreground app, but the screenshot does not
include the OS/API level, Bridge build, app-notification permission or selected
channel importance. It cannot tell whether notifications were denied, the app
or channel was disabled, or an OEM UI made another visibility choice. The
system's `可能会影响电池续航时间` text is a warning, not a battery measurement.
The Android card does not verify that `127.0.0.1:17800` is accepting requests.
Match these settings in Bridge's **设置 → 服务通知** page, Android
app/channel settings and **活动应用** before diagnosing an incident.

Only the relevant observations were transcribed. The user-provided screenshot
also contains unrelated application notifications and was not copied into this
repository.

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
| Foreground, screen on | 27 | 2832.92 → 3084.55 ops/s (+8.88%) | 264.49 → 249.00 µs (-5.86%) | 671.98 → 563.61 µs (-16.13%) | 99 → 97 (-2.02%) |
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

All launches share a fair, interruptible gate. At the start of a burst (first
launch or at least three seconds since the last success), `am start -W` asks
Android for the launch state. After `LaunchState: COLD` the next launch waits
out a three-second interval instead of 250 ms, because the confirmation form
can still be loading after the first frame. An absent or unrecognized launch
state uses the normal interval. The gate sleeps only when there is another
item; it does not wake an idle service. An explicit `Status: timeout` is
ambiguous even with exit code zero; both `Status: timeout` and
`LaunchState: COLD` are detected during streaming output drain so truncation at
the 64 KiB display limit cannot hide them. Neither this heuristic nor `-W`
reports whether FluxDown actually consumed an intent.

In [FluxDown 0.6.14](https://github.com/zerx-lab/FluxDown/blob/v0.6.14/mobile/Android/app/src/main/java/com/fluxdown/app/ExternalDownloadActivity.kt),
`onNewIntent` enqueues work. Dispatch can still be waiting for internal host
state, and the confirmation form is updated separately. There is no external
per-link acknowledgement here. Even `Status: ok` and a three-second cold gap
have produced a missing URL in the form. Do not poll another app's UI or
replay a whole batch on that basis. A shared-text intent is not a batch
transport either: [the parser](https://github.com/zerx-lab/FluxDown/blob/v0.6.14/mobile/Android/core/src/main/java/com/fluxdown/core/capture/ExternalDownload.kt#L94-L98)
extracts only the first URL.

### Handoff measurements (2026-12-25)

The limiting step was the receiving form, not the `202`. The comparison uses
**two local builds**, not the published v2.0.0 APK: the request-logging candidate
above (`37fe369f…`, `before`/`base`) and the bounded sender with worker reuse
(`8bb2a9d7418fc266a04d1671fdf7b8fb10ed524b490c7fa7cbb0cc121cf370ab`, `lean`).
Both report 2.0.0 (15), have the same signer, permissions and size (1,404,611
bytes). One isolated Android 17/API 37 x86_64 emulator ran FluxDown 0.6.14 with
Root access for Bridge. An on-device loopback client reproduced extension HTTP
requests; this was not a live browser or a physical phone.

`Pulse` sent an 11-link batch at 0 ms, singles at 180/340/950/2550/5100 ms,
a byte-identical retry at 610 ms and a three-link batch at 1120 ms. Senders did
not wait for earlier replies. Maximum observed lateness was 20.2 ms. The only
status check was at 16 s. Each independent run used a fresh listener. Cold
runs stopped FluxDown first; hot runs primed the form with one excluded URL.
All six produced 19 Android launch events, five HTTP 200s, the same IDs on
retry, and 14 `accepted` receipts. The form did **not** always agree.

| Run (cold order: lean, base, base, lean) | Distinct URLs in form | First / last Android event, ms | Singles: HTTP latency in submission order, ms |
| --- | ---: | ---: | --- |
| lean cold 1 | 19/19 | 39 / 9664 | 3547, 3763, 3855, 2613, 761 |
| base cold 1 | 11/19 | 39 / 5132 | 260, 362, 104, 126, 108 |
| base cold 2 | 10/19 | 38 / 5133 | 223, 403, 104, 156, 103 |
| lean cold 2 | 19/19 | 34 / 9762 | 3636, 3823, 3572, 2698, 861 |
| base hot | 19/19 | 57 / 5133 | 120, 119, 123, 124, 113 |
| lean hot | 19/19 | 35 / 6376 | 275, 479, 567, 373, 288 |

Event times are relative to the client's start; event records do not identify
individual URLs. Two post-run form reads matched per run. We checked identities,
counts and within-batch order, not just the total. `lean1hot` in the archive is
a separate **replay control**: reusing the listener within the retry window
produced five new launches, not 19, despite 14 accepted receipts. Single-item
requests are not deduplicated. The independent hot run is `lean2hot`.

Additional trials:

- `Burst 18 135` submitted 18 singles 135 ms apart. With a warm FluxDown process
  but a new form, base showed 14/18 and lean 18/18. On an existing foreground
  form both showed 18/18, but the slowest response rose from 273 to 3799 ms.
  Even on an existing form, 24 unpaced direct `am` launches showed only 22 URLs
  in one trial. A direct probe pacing subsequent **starts** 250 ms apart lost
  the second URL in one of two warm-process runs. These probes bypassed Bridge;
  neither justifies dropping the gap. Waiting 500 ms unconditionally also lost
  three of 45 (`after40`). An earlier build using the same cold policy lost one
  of 19 (`altAdaptive`); no timer guarantees delivery.
- `Flow 12 4 200 extension 3` sent 12 four-link batches, three singles and one
  retry. Base rejected the singles and retry after about 3 s each; 40/48
  launched URLs appeared. Lean returned 200 for all three, reused IDs in
  10.2 ms, and showed 51/51. Status RPC p50/p95 was 23.1/74.7 ms (71 queries)
  vs 2.3/17.4 ms (105). **Per-item time from batch submission to first observed
  accepted status increased** from 7.69/15.83 to 13.07/20.86 s (48 items each).
  These are nearest ranks within one run, including polling delay, not
  independent trials. `Flow` waits between singles; use `Pulse` for tail latency.
- Unmarked `Flow 1 39 200 manual 0` remained synchronous: 15.09 s and 38/39 vs
  17.39 s and 39/39. A client can still time out. `Flow 1 40 200 manual 5`
  returned 202; base showed 42/45, lean 45/45. On lean, batch admission took
  6.5 ms, the first Android event 49 ms, first observed acceptance 990 ms and
  last observed acceptance 19.53 s. None is a file completion timestamp.
- `Flow 3 3 200 drop 1` closed the first socket without reading its response.
  After retry and confirmation, ten test files each had one GET on the local
  source and matched their expected 4096 bytes and SHA-256. Stopping with 48
  pending receipts left them `unknown` on restart; one Activity launch had
  already occurred. A thirteenth batch got 503, an unauthorized query 401.
- Eight serial hot singles reused one worker instead of growing from one to
  nine (`serialL` vs `serialA`, same pacing, 2.59 vs 2.61 s). In the two cold
  `Pulse` runs per build, process plus reaped-child CPU per visible URL was
  47/57 ms for base and 25/27 ms for lean (100 ticks/s, rounded). This ratio
  includes the cost of misses and excludes FluxDown and system processes.
  It is not a power measurement. In a separately sampled `Flow 4 6 400 extension 2`
  run all 26 appeared, file descriptors stayed at 114, sampled PSS was 34,964 KiB
  before, at most 34,857 KiB during and 34,521 KiB after idle. Workers retired;
  process CPU ticks were unchanged across 60 s awake idle, 90 s asleep and 30 s
  stopped. This cannot exclude short peaks, wakeups or real-device battery cost.

[Filtered records, client sources and offline checks](performance-evidence/2026-12-25-handoff.zip)
(SHA-256 `f172cb3abde43bb218027f2366a1d1d63361940b11d2cbb884e295ceab48e5ce`).
After extraction run `python3 pulse69/verify.py` for the comparisons and file
checks, or `python3 round68/compare.py` for the earlier controls. Times in
`.flow` are microseconds except the epoch anchor (ms). All URLs were synthetic.

## Security boundaries

- The bearer token is a 256-bit `SecureRandom` value encoded as unpadded Base64URL.
- `MessageDigest.isEqual` performs constant-time token comparison.
- Request headers are limited to 32 KiB and HTTP request bodies to 2 MiB
  (this bounds HTTP parsing only; encoded `su -c` command arguments have not
  been device-verified at 2 MiB).
- `Transfer-Encoding`, conflicting duplicate key headers, control characters,
  and malformed header lines are rejected with `400`.
- `BridgeConnectivityProbe` checks the `/ping` `app` identity, limits
  cumulative response headers to 32 KiB, and enforces a 4-second total deadline
  across both requests (a protocol compatibility check, not OS process
  authentication).
- Supported schemes are allowlisted.
- Headers and body share a three-second monotonic deadline from the first read.
  More bytes do not renew it. An idle preconnection has its own three-second limit.
- FluxDown launch commands are serialized and limited to 20 seconds. The Root
  self-check uses the same bounded subprocess reader but is an independent UI
  action.
- Backups are disabled in the manifest.
- The foreground notification satisfies Android's foreground-service contract;
  OS notification settings control whether it appears in the drawer.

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
