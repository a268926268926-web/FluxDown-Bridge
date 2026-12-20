# Contributing

Thanks for improving FluxDown Bridge.

## Before opening an issue

- Search existing issues first.
- Confirm the problem reproduces with the current `main` branch or latest
  release.
- Do not post the bridge token, browser cookies, private download URLs, Root
  manager credentials, or unredacted device identifiers.
- Include the Android version, device model, Root provider and version,
  FluxDown version, browser name/version, and the exact visible error.

## Development setup

Requirements:

- JDK 21
- Gradle Wrapper 9.9.3 (`./gradlew`; no system Gradle install)
- Android SDK Platform 37.2
- Android Build Tools 37.0.0
- A connected Android 8.0+ device for optional runtime testing

```bash
export JAVA_HOME=/path/to/jdk-21
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"

./gradlew :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest :app:lintDebug --no-daemon
```

To exercise navigation, start with Bridge installed and unlocked on an Android
emulator at the Home screen. Pass its serial and ADB server port explicitly:

```bash
python3 scripts/test-navigation.py --serial emulator-5554 --port 5037
```

The script uses the real controls and Android Back. It does not run the Root
self-check, change settings, or submit downloads.

## Publishing a signed build

Only maintainers should run **Publish signed release**. Bump `versionCode` and
`versionName` first. From a clean, reviewed `main` commit with passing Android
CI, build and sign locally as described in the [README](README.md#build-from-source).
Keep the signing key and its properties file outside GitHub.

1. Name the APK `FluxDown-Bridge-X.Y.Z.apk`. In its directory, run
   `sha256sum FluxDown-Bridge-X.Y.Z.apk > FluxDown-Bridge-X.Y.Z-SHA256SUMS.txt`.
2. From the checkout run `bash scripts/verify-release.sh vX.Y.Z SHA256 ASSET_DIR`,
   using the digest of the locally signed APK. The verifier checks the exact
   checksum file, APK signature, maintainer certificate, package and versions.
3. Create an unpublished, non-prerelease draft for `vX.Y.Z` with release notes
   and exactly those two assets. Target the **full commit SHA**, not `main`.
   GitHub may create the release tag with the draft; do not move it from the
   reviewed commit or reuse that tag.
4. Review the draft and manually dispatch the workflow from `main` with the tag
   and the local APK digest. It fails if the assets, notes, commit or CI checks
   no longer match. A push or tag alone never publishes a release.

The Gradle wrapper, Android SDK packages, Compose BOM, JSON parser, and Miuix UI
libraries are version-pinned in this repository. Miuix currently uses `0.9.5-rc06`,
the latest Maven Central preview. Keep its UI, symbol and preference artifacts on
one version. Before upgrading, check Maven Central metadata and changelogs, then run
the full Android CI. Stable releases are preferred once they meet the same API and
navigation requirements.

## Pull requests

- Keep changes focused on one behavior or documentation problem.
- Preserve the loopback-only security boundary.
- Do not add a second update path to FluxDown or its browser extension unless
  the PR explains why the existing adapter cannot be extended.
- Update `README.md`, `README.zh-CN.md`, `docs/PROTOCOL.md`, or
  `docs/ARCHITECTURE.md` when behavior changes.
- Run `assembleDebug`, `assembleRelease`, `testDebugUnitTest`, and `lintDebug`
  before opening a PR that changes application behavior.
- Describe runtime testing separately from build-only verification.

## Commit style

Clear imperative subjects are preferred, for example:

```text
Add batch handoff timeout
Fix quiet notification channel refresh
Document root troubleshooting
```

## License

By contributing, you agree that your contribution is licensed under the
repository's [MIT License](LICENSE).
