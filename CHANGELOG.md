# Changelog

All notable changes are documented here.

## [2.1.1] - 2026-12-29

- Redesign the adaptive launcher icon (`ic_launcher_foreground` /
  `ic_launcher_monochrome`) and status-bar notification icon (`ic_notification`)
  around a dual-stream converging bridge arrow above an equal-weight receiving
  bar, calibrated to golden-ratio proportions with a true transparent gap at
  the merge point.
- Lock the adaptive launcher background across API 31+ to the brand teal-blue
  (`#134257`) so the icon stays clearly distinct from FluxDown; wallpaper-based
  theming continues to use the `monochrome` layer on Android 13+.

## [2.1.0] - 2026-12-29

- Return per-item receipts for extension batches and batches of at least 40
  items. FluxDown extension v0.6.15-rc.1 polls `/download/status` for automatic
  browser interceptions; the stable v0.6.14 extension does not.
- Retries with the same asynchronous body reuse its receipt IDs during execution
  and for one minute after completion.
- Let up to 12 asynchronous batches take turns without tying up HTTP slots
  after the reply. Keep each batch ordered, limit it to 1,024 items and reject
  new batches when delivery or receipt capacity is full.
- Reuse an HTTP worker for serial submissions while allowing concurrent
  downloads to occupy separate slots.
- Space launches across requests and allow extra time after an Android cold
  start. This can delay the next link; a launch receipt is still not proof
  that FluxDown added it. Treat an Activity Manager timeout as uncertain, and
  parse `Status: timeout` / `LaunchState: COLD` during streaming drain so output
  truncation past 64 KiB cannot mask them.
- Make receipt admission check reclaimable capacity before evicting settled
  batches, make batch completion idempotent and publish activity counts before
  terminal receipts, and mark ambiguous synchronous launch failures as
  `LAUNCH_UNCERTAIN` (`code: "launch_uncertain"`).
- Harden `BridgeConnectivityProbe` (`/ping` `app` identity, 32 KiB cumulative
  header limit, 4-second total deadline) and reject `Transfer-Encoding`,
  conflicting duplicate key headers, control characters, and malformed header
  lines with `400`.
- Recompute and correct the 2026-12-24 foreground differential benchmark row
  from the archived logs.
- Replace Miuix with pure official Material 3 Expressive (`material3:1.5.0`,
  `material-icons-extended:1.7.8`), including segmented lists, flexible top
  app bar, expressive motion and shapes, dark launch theme, and narrow/large-font
  stacking. Disable plain-text token selection copy so clipboard copies keep the
  API 33+ sensitive flag.

## [2.0.0] - 2026-12-20

### Interface and navigation

- Rebuild the Android interface as a single Miuix home screen, with the listener
  status and switch, browser address, access token, local connection check, and
  recent request and handoff activity together. Move less frequent options into
  a settings page opened from the top bar.
- Add an activity history with request and successful-handoff counts. Keep URLs,
  tokens, cookies, and request bodies out of the history.
- Group controls for notification visibility and channel style, startup restore,
  battery restrictions, dynamic color, help, and token reset in focused pages.
  Keep token reset behind a confirmation.
- Use the same Miuix Symbol family for copy, show/hide, back, and settings
  actions. Preserve Miuix colors and dynamic Monet color support.
- Animate forward navigation and back-stack pops. Edge-aware predictive-back
  animations follow the user's gesture; a cancelled gesture leaves the current
  page open, while Home passes back handling to Android.

### Loopback server and protocol

- Replace per-socket blocking reads with event-driven loopback I/O. Keep at most
  12 requests active and queue at most 50 additional sockets; close excess
  connections. `/ping` and read-only status requests do not need a download
  worker, and idle download workers retire after ten seconds.
- Apply a three-second monotonic deadline while reading active request headers
  and bodies. Bound headers to 32 KiB and request bodies to 2 MiB; partial reads
  cannot extend the deadline.
- Require unsigned decimal `Content-Length`, reject conflicting duplicates,
  truncated bodies, and invalid lengths before dispatch. Treat JSON `null` in
  optional fields the same as an omitted field.
- Validate the complete batch before handing off any item. Report the count
  actually sent if launch fails or the service stops, and retain the 250 ms
  interval required by FluxDown's current intake behavior.
- Strengthen local self-checks: verify the framed `/ping` response before sending
  the token to `/api/v1/info`; distinguish an unavailable listener, a token
  mismatch, and an invalid response.

### Service and diagnostics

- Track listener lifecycle and request/handoff results as structured runtime
  state. Keep the foreground notification available in standard, quiet, or
  system-hidden modes, and restore only the listener that was enabled before
  restart.
- Drain Root command output concurrently, retain at most 64 KiB for display,
  detect failure markers split across read chunks, and bound process and reader
  timeouts.
- Narrow home-screen recomposition so incoming requests update the activity
  area without rebuilding the full page.

### Compatibility and verification

- Keep Android 8.0–17 (API 26–37), the existing launcher artwork, the loopback
  address, and the FluxDown handoff scheme.
- Run 78 JVM tests covering protocol boundaries, batch failures, lifecycle,
  notification policy, runtime state, navigation routes, and Root output.

## [1.8.0] - 2026-11-12

### Changed

- Stop requesting notification permission automatically when the app opens.
  Notification visibility remains controlled by Android's app notification settings.
- Distinguish notification visibility from channel style and report the actual
  channel importance chosen in system settings.
- Simplify the home screen, collapse connection setup, and confirm token resets
  before invalidating existing extension credentials.
- Show the latest interface request and handoff result from in-memory events,
  without polling or retaining URLs, tokens, cookies, or request bodies.
- Clarify that a running listener does not establish extension health, and that
  a successful handoff does not confirm creation or completion of a download.
- Document background-freezer exclusions for notification-hidden operation.
  The Android foreground service and existing HTTP contract are retained.

### Tests

- Add regression coverage for request activity and handoff-result classification,
  including authentication failures, invalid requests, and partial batch handoffs.

## [1.7.0] - 2026-10-25

### Changed

- Show actual listener lifecycle states and startup failures instead of treating
  the saved enabled preference as a successful connection.
- Reload access tokens without stopping the server or relying on a UI timer.
- Distinguish a missing notification channel from a disabled one; route settings
  to the application or channel as appropriate and make the quiet row toggleable.
- Buffer HTTP request reads and validate complete batches before dispatch.
- Report batch progress and the failed item while preserving the intake interval.
- Support an external release signing configuration while preserving the
  existing maintainer certificate and upgrade compatibility.
- Add focused protocol regression tests to CI.

### Known limitations

- Large batches can still exceed the extension's 15-second timeout. The 250 ms
  intake interval is retained until FluxDown provides an acknowledged batch API.

## [1.6.1] - 2026-10-23

### Changed

- Moved the Root channel card before the service-notification card so the core
  handoff prerequisite appears before notification preferences.

## [1.6.0] - 2026-10-23

### Changed

- Migrated the remaining Java components to Kotlin, including the HTTP server,
  foreground service, preferences, Root launcher, and boot receiver.
- Preserved the loopback protocol, 12-worker concurrency limit, three-second
  idle timeout, request logging, notification behavior, and Root command path.
- Documented the rationale for Kotlin on Android and the boundary where Rust
  could become appropriate for a future portable engine.

## [1.5.2] - 2026-10-23

### Added

- Detect when Android notifications or the active bridge notification channel
  are disabled and show an in-app troubleshooting hint.
- Log whether the foreground notification is enabled without recording message
  contents or credentials.

### Changed

- Present notification visibility as a diagnostic choice rather than a hard
  requirement: standard notification, quiet notification, or system-disabled.

## [1.5.1] - 2026-10-23

### Fixed

- Prevented idle Chromium preconnections from exhausting the four old request
  workers and causing occasional `/ping` and download timeouts.
- Increased the bounded request worker pool to 12 and reduced idle socket reads
  to 3 seconds.
- Added request timing, status, and active-client logs without recording URLs,
  cookies, tokens, or request bodies.

### Compatibility

- Documented Android 8.0 through Android 17 / API 26 through API 37 as the
  current configured range.

## [1.5.0] - 2026-10-22

### Added

- Official Material 3 Expressive theme and motion scheme.
- Compact section grouping for connection, app settings, and first-time setup.
- Project documentation, protocol reference, architecture notes, and CI.

### Changed

- Status animations now use the app's Material motion scheme.
- Buttons use native Material 3 Expressive shapes and state motion.
- The header hierarchy is more compact on narrow screens.
- The server version now comes from `BuildConfig.VERSION_NAME`.
- Gradle uses the standard wrapper distribution and official repositories.

### Security

- Disabled Android backups and documented the loopback trust boundary.

## [1.4.0] - 2026-10-22

### Added

- Dynamic notification color and Lawnicons-style monochrome artwork.
- Quiet foreground-notification channel.

### Fixed

- Background service and notification behavior on newer Android releases.
