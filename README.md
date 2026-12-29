# FluxDown Bridge

[English](README.md) | [简体中文](README.zh-CN.md)

[![Android CI](https://github.com/a268926268926-web/FluxDown-Bridge/actions/workflows/android.yml/badge.svg)](https://github.com/a268926268926-web/FluxDown-Bridge/actions/workflows/android.yml)
[![Release](https://img.shields.io/github/v/release/a268926268926-web/FluxDown-Bridge)](https://github.com/a268926268926-web/FluxDown-Bridge/releases)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

FluxDown Bridge is a small, root-assisted Android utility that lets the
[FluxDown browser extension](https://github.com/zerx-lab/FluxDown) send downloads
to **FluxDown for Android** through a local HTTP handoff.

It solves a narrow Android problem: Chrome-family browsers show an extra
confirmation before opening a custom protocol such as `fluxdown://`. The bridge
receives the extension's existing remote-server request on device, then uses
root to open FluxDown's `ExternalDownloadActivity` directly.

> **Scope:** this project is an independent loopback adapter. It does not patch
> FluxDown, the browser extension, Chromium, or Android.

## Features

- Listens only on `127.0.0.1:17800`; it never binds to Wi-Fi or the LAN.
- Uses a 256-bit random bearer token for authenticated endpoints.
- Validates each whole batch before launch. Extension batches and batches of 40 or more receive per-item launch receipts, not download confirmations.
- Reports actual listener startup, stop, and failure states in the UI without polling.
- Shows the latest interface request and handoff result from process-local events.
- Updates access tokens in place without restarting the listener.
- Forwards filename, cookies, referrer, and request headers to FluxDown.
- Supports `http`, `https`, `ftp`, `magnet`, and `ed2k` links.
- Runs as an Android foreground service; Android settings control notification
  visibility, and opening the app does not request notification permission again.
- Lets you copy the address and token on the home screen without revealing the token. Resetting it requires confirmation in Settings.
- Can restore the service after reboot when the user has enabled it.
- Uses a pure official [Material 3 Expressive](https://m3.material.io/) control page with dark mode and optional Android dynamic colors.
- Uses a pure Kotlin Android implementation with no JNI or native-ABI matrix.
- Keeps FluxDown and the browser extension unchanged, so it does not add a
  second update-maintenance surface for either project.

## Requirements

| Requirement | Details |
| --- | --- |
| Android | Android 8.0 / API 26 or newer |
| FluxDown for Android | Must expose `com.fluxdown.app/.ExternalDownloadActivity` |
| Root | KernelSU, Magisk, or another manager that provides `su -c` |
| Browser | A Chromium-based browser capable of loading the FluxDown extension |
| Build tools | JDK 21, Gradle Wrapper 9.9.3, Android SDK Platform 37.2, Build Tools 37.0.0 |

Root is used only to launch FluxDown's exported intent without Chromium's
custom-protocol confirmation. The bridge does not request root for its HTTP
server or notification handling.

The UI uses official **Material 3 Expressive** via Compose BOM **2026.12.00**
(`androidx.compose.material3:material3:1.5.0`) and
`androidx.compose.material:material-icons-extended:1.7.8`. The repository also
uses `org.json:json` **20260814** and Gradle Wrapper **9.9.3**.

## Quick start

1. Install FluxDown for Android and the FluxDown browser extension.
2. Install the bridge APK from [Releases](https://github.com/a268926268926-web/FluxDown-Bridge/releases)
   or build it from source.
3. Open **FluxDown Bridge** and turn on the home status switch (from “已暂停” to “正在监听”). Listening is not proof of a working handoff.
4. Open **连接自检** to check the listener, token, Root access and FluxDown entry point. This may open a test link in FluxDown.
5. Return to the home screen to copy the address and token.
6. In the extension's remote-server settings, enter:
   - URL: `http://127.0.0.1:17800`
   - Token: tap the copy icon beside **访问令牌**
   - Download mode: `Always` or `Remote only`
7. Turn off the extension's **FluxDown custom protocol** option.
8. Start a normal HTTP or HTTPS download and confirm that FluxDown opens directly.

For per-item receipt polling, use FluxDown extension
[**v0.6.15-rc.1**](https://github.com/zerx-lab/FluxDown/releases/tag/v0.6.15-rc.1)
or a newer build. The stable **v0.6.14** extension does not poll the bridge receipt
API. Older builds still receive HTTP `202` for batches of 40 or more items, but
report admission rather than final launch status. RC source excerpts also track
manual batches with receipts in `notifyOnly` mode (no automatic fallback),
though live browser verification of the RC extension is still pending. After a
timeout or uncertain outcome, check Bridge activity and FluxDown before
deciding whether to retry.

If the OEM stops foreground services in the background, set FluxDown Bridge to
**Unrestricted** under Android battery settings.

If using a background freezer such as Freezer, add **FluxDown Bridge** to its
per-app whitelist/do-not-freeze list. An exemption that applies only while a
notification is visible will no longer protect it after notifications are hidden.

## How it works

```mermaid
flowchart LR
    A[FluxDown browser extension] -->|HTTP on 127.0.0.1:17800| B[BridgeServer]
    B -->|token check + request validation| C[RootLauncher]
    C -->|su -c am start| D[FluxDown ExternalDownloadActivity]
    B -->|foreground notification| E[BridgeService]
    E --> B
```

The HTTP server runs inside a foreground service. For each accepted request it
constructs a `fluxdown://download?...` URI and launches FluxDown through `su`.
See [Architecture](docs/ARCHITECTURE.md) and [Protocol](docs/PROTOCOL.md) for the
full design and endpoint contract.

## Build from source

```bash
git clone https://github.com/a268926268926-web/FluxDown-Bridge.git
cd FluxDown-Bridge

export JAVA_HOME=/path/to/jdk-21
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"

./build.sh
```

`build.sh` uses the checked-in Gradle wrapper and produces:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Other useful commands:

```bash
./gradlew :app:assembleRelease
./gradlew :app:lintDebug
```

On networks where Aliyun Maven is faster, append
`-PuseAliyunMirror=true` to a Gradle command. Official Google/Maven Central
repositories remain the default.

Official release APKs keep the original maintainer certificate so existing users
can update without uninstalling. Its subject still says `Android Debug` for
historical reasons; the private keystore is kept outside the repository and
backed up. Independently generated debug certificates are different identities.

To sign a release with a persistent key, set `FLUXDOWN_SIGNING_PROPERTIES` to an
external properties file containing `storeFile`, `storePassword`, `keyAlias`, and
`keyPassword`. Without it, local/CI builds use a local debug key and are test
builds, not interchangeable updates of the published APK.

Run the focused protocol regressions with `./gradlew :app:testDebugUnitTest`.
They cover buffered UTF-8 requests, live token changes, idle connections, and
batch validation/results without launching downloads or requesting Root.

## API summary

All download endpoints require:

```http
X-FluxDown-Token: <token shown in the Android app>
```

| Method | Path | Purpose | Authentication |
| --- | --- | --- | --- |
| `OPTIONS` | any | CORS preflight | No |
| `GET` | `/ping` | Service liveness and version | No |
| `GET` | `/api/v1/info` | Authenticated readiness check | Yes |
| `POST` | `/download` | Hand off one item | Yes |
| `POST` | `/download/batch` | Hand off multiple items | Yes |
| `POST` | `/download/status` | Look up batch handoff receipts | Yes |

After v2.0.0, extension batches and batches of 40 or more items return `202`
after validation. Admission is **not** a successful launch. Clients can poll the
returned `transactionIds`; with older extensions check Bridge history and
FluxDown before retrying. Receipts live only in the running listener.
A cold start can delay the next link by up to three extra seconds. Even a
successful launch can leave a link missing from the confirmation screen.
Compare the actual links, not just the count. Only byte-identical asynchronous
retries during delivery or within a minute of completion reuse the original
receipts. Do not blindly resubmit after a timeout or restart.

Minimal request:

```bash
curl http://127.0.0.1:17800/download \
  -H 'Content-Type: application/json' \
  -H 'X-FluxDown-Token: YOUR_TOKEN' \
  --data '{"url":"https://example.com/file.zip","filename":"file.zip"}'
```

The complete request and response schema is documented in
[docs/PROTOCOL.md](docs/PROTOCOL.md).

## Security model

- The listener is bound to the IPv4 loopback interface only.
- The token is generated with `SecureRandom`, stored in app-private
  `SharedPreferences`, and compared in constant time.
- Request headers are capped at 32 KiB and request bodies at 2 MiB.
- Sockets use a 3-second read timeout and the root launch command has a
  20-second timeout.
- Cookies and request headers are forwarded as part of the handoff URI because
  FluxDown needs them for authenticated downloads.
- Root access is powerful. Review the source and install only builds from a
  source or maintainer you trust.

Do not expose the port through a reverse proxy, `adb reverse`, port forward, or
LAN relay. The API is designed for the browser and FluxDown instance on the same
Android device.

Please report vulnerabilities according to [SECURITY.md](SECURITY.md).

## Compatibility and limitations

- The bridge itself supports Android 8.0 through Android 17 (API 26 through
  API 37). Versions newer than API 37 are not yet validated.
- The browser host has its own minimum. The Helium 155 build used during
  development requires Android 10 / API 29 or newer.
- The bridge depends on FluxDown's current package name and
  `ExternalDownloadActivity` component.
- Separate `audioUrl` tracks are rejected because the `fluxdown://` handoff URI
  cannot merge them.
- Some vendor ROMs aggressively stop foreground services. Battery
  unrestricted mode may be required.
- The browser extension must be able to reach the same device's loopback
  interface. Remote desktop browsers, phones used through ADB port forwarding,
  and browsers in another network namespace are out of scope.
- Pushes to `main` and pull requests build Debug and Release APKs, run the full
  JVM test suite and Android lint. CI success does not verify every device.
  Behavior varies by FluxDown version, Android release, Root implementation,
  browser, and OEM policy.

## Troubleshooting

**The extension says “not connected”**

1. Check the listener state in the bridge app; a startup failure now includes a reason.
2. Open `http://127.0.0.1:17800/ping` from a browser on the same device.
3. Re-copy the token from the app and test `/api/v1/info`.
4. If the interface and authentication work but the extension is disconnected,
   check its own background worker; disable and re-enable the extension if needed.
5. If the interface does not respond, check background-freezer and battery rules,
   then restart the service and test again.

The listener state only confirms that the local interface started. A successful
handoff means Android accepted the launch request, not that FluxDown created or
completed a download. Recent activity is retained only in the current process.

**The service starts but FluxDown does not open**

1. Check Root access under **连接自检** in the bridge app.
2. Confirm `com.fluxdown.app` and `.ExternalDownloadActivity` exist in the
   installed FluxDown build.
3. Review the Root manager's grant and log pages.
4. Ensure the extension's custom-protocol option is disabled.

**It works until the screen stays off for a while**

Check battery restrictions, autostart permissions, and background-freezer
exclusions. Hiding a notification differs from pressing **Stop** in Android's
Active apps panel, which stops the entire app.

**Hide notifications while continuing to receive requests**

Open **设置 → 服务通知** and turn off app notifications in Android settings. Android
13+ can hide foreground-service notifications from the drawer while continuing
to list the service in Active apps. Bridge does not stop its listener in response.

Exclude Bridge from third-party freezing rules first. A frozen process may still
be marked as a foreground service with an open port while being unable to answer
requests. Distinguish notification permission, channel importance, process
freezing, and extension-worker failures; validate channel-hiding behavior on other
Android versions and ROMs. In a user-provided notification-shade screenshot from
2026-12-24, a grouped **FluxDown** notification shows two `下载完成` entries; an
**Android 系统** card separately names FluxDown Bridge and warns of possible
battery impact. That is not Bridge's foreground notification or a battery
measurement. The screenshot does not establish which permission or channel
setting hid the Bridge notification or whether its listener answered requests.
See the [architecture field note](docs/ARCHITECTURE.md#field-note-notification-drawer-user-screenshot-2026-12-24).

For request-level diagnostics that contain no URLs, cookies, tokens, or bodies,
per-request entries are opt-in at DEBUG so normal operation does not write one
log record per request:

```bash
adb shell setprop log.tag.FluxDownBridge DEBUG
adb logcat -s FluxDownBridge:D
```

Set the tag back to `INFO` to suppress per-request entries. Startup and
operational warnings remain available at their normal levels.

## Maintenance, support and funding

Security fixes cover the latest release and `main`, as documented in
[SECURITY.md](SECURITY.md). There is no fixed response SLA. Report reproducible
bugs and compatibility issues in
[GitHub Issues](https://github.com/a268926268926-web/FluxDown-Bridge/issues);
use [GitHub Discussions](https://github.com/a268926268926-web/FluxDown-Bridge/discussions)
for questions and maintenance discussions. Older APKs do not receive a separate
backport commitment. Compatibility is limited to Android 8–17 and the FluxDown
interface documented above; newer Android releases and OEM-specific power
management need fresh verification.

No verified donation channel is configured for this repository today. No payment
through a third-party account is requested. Do not send money to accounts or links
that are not listed in the project's GitHub funding metadata. Until a funding
option is enabled there, issue reports, testing and focused patches are the
available ways to support maintenance.

## Contributing

Bug reports and focused pull requests are welcome. Read
[CONTRIBUTING.md](CONTRIBUTING.md) before opening a PR. For a behavior change,
include the affected browser, FluxDown version, Android release, Root provider,
and relevant sanitized logs.

## License

This project is available under the [MIT License](LICENSE).
