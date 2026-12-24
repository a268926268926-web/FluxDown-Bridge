# FluxDown Bridge measurable optimization

## Goal
Use reproducible before/after measurements on the same app build, Android 17 emulator image, serial localhost workload and UI state to improve a verified bottleneck, while preserving release v2.0.0, foreground notification semantics, request/receipt behavior and old clients.

## Next Step
The exact current source APK remains frozen at `/tmp/fluxdown-perf-baseline.hUCNbfE2/main-8a5f2ab-release.apk` (SHA-256 `d4f559f7993cb94459c395369b63668b083fa542fa55dee7c075833b6d85e517`). The published v2.0.0 checksum is independently verified and remains a separate immutable APK. The measured log-gated candidate is `/tmp/fluxdown-perf-20261224.Iksnhx/candidate-8a5f2ab-log-gated-release.apk` (SHA-256 `9fa03d23fc6202f50bcf7f46e3877e38903dbe9b832080e2289ad231c7f5a2cd`). Finish project checks, review, and selective delivery; do not replace the official v2.0.0 APK.

## Current Phase
Phase 0 — complete source reconciliation; no code edits until the source ledger is finished.

## Phases

### Phase 0: User's required source dossier (blocking gate before implementation)
- [x] Paginate early-to-late through this T3 session's full user/assistant history and the source thread; preserve decisions, corrections, failures, baseline, outputs and unresolved risks without copying unrelated/private chat content.
- [x] Read the canonical X post itself; then read every text entry from the supplied X links individually against the exact row/summary in poteto.fyi sources/prompts/articles/interviews/pstack/facts/glossary. Keep URL→access method→observed title/content→consistency→project mapping.
- [x] Read every listed YouTube description and obtainable transcript/subtitle; count the supplied URLs accurately and explicitly identify any missing supposed tenth video and the native-X video.
- [x] Inspect the pstack repository/README and x.ai plugin URI. Read every listed X reply individually. If blocked, try one documented accessible method and record the specific failure; never mark it as read.
- [x] Record direct evidence separately from organizer/author claims; only extract ideas compatible with this repo's true JVM/Android measurements.
- **Status:** complete

### Phase 1: Requirements & source reconciliation
- [x] Verify `main` at `8a5f2ab46edce35ff4f94b2679e11d9f2c23ad01`, the prior 84-test/Lint/Release evidence, the original signed v2.0.0 hash, same-load fixture and Android 17 emulator dimensions.
- [x] Start the current exact-source baseline only after the original X, its source map and all linked evidence have been read; the source gate is complete and the exact APK is frozen.
- **Status:** complete

### Phase 2: Real-host baseline and bottleneck decision
- [x] Freeze the exact current release build as the main-commit baseline; do not overwrite it.
- [x] Copy the actual Android 17 x86_64 source AVD into a unique temporary AVD and use a copy-on-write user-data overlay; never boot the user's source AVD for writing.
- [x] Verify emulator/API/name, package/cert/build, system time, UI/app state, notification/channel state and serial loopback before measuring.
- [x] Capture existing release-level request INFO log lines, `/proc` process CPU at the measured tick rate, server response validation, p50/p95 latency, throughput and memory using the same bounded input before/after.
- [x] The INFO-log bottleneck reproduced: 7,500 validated baseline pings produced 7,500 INFO records, and the same-host candidate showed lower request latency/CPU-tick proxies.
- **Status:** complete; details in `findings.md` and `docs/ARCHITECTURE.md`.

### Phase 3: Regression constraint and minimal implementation
- [x] Added `BridgeServerLoggingPropertyTest` before accepting the implementation; it asserts unchanged HTTP 200/pong output and opt-in log behavior.
- [x] Implemented only the measured INFO-to-opt-in-DEBUG change; operational WARN/ERROR diagnostics remain unchanged.
- [x] Verified default INFO filtering and explicit DEBUG diagnostics on the isolated Android 17 emulator; no URL, token or body is logged.
- **Status:** complete; final project checks remain.

### Phase 4: Same-fixture differential and adversarial verification
- [x] Ran the exact 100-warmup + 3 repeats × 3 rounds × 500 fresh serial localhost ping workload in interleaved baseline/candidate cycles on the same API 37 COW overlay; raw logs, APK SHAs, process counters and log counts are under `/tmp/fluxdown-perf-20261224.Iksnhx/`.
- [x] Reverse-checked opt-in logging, pings, normal unauthorized/error paths, batch/receipt behavior, concurrency/queue invariants and the older `BridgeServer(token) { launcher }` call pattern through final JVM tests; final Android foreground service stayed live at app notification IMPORTANCE_NONE and port 17800 accepted validated pings.
- [x] Confirmed `com.fluxdown.app` is absent from the isolated AVD; actual FluxDown Activity handoff/download completion is explicitly NOT RUN. Do not infer real-phone battery or ARM performance from an x86 emulator.
- [x] Compared current source against the immutable official v2.0.0 APK; the original release attachment/hash remains untouched.
- **Status:** differential and compatibility checks complete; FluxDown intent handoff/download could not run because the APK is absent from the isolated AVD.

### Phase 5: Project validation and delivery
- [x] After the final code edit, `./gradlew --no-daemon --max-workers=1 testDebugUnitTest lintDebug assembleDebug assembleRelease` completed successfully. `BridgeServerTest` plus `BridgeServerLoggingPropertyTest` focused suite also passed. The release APK signature/cert was checked; the immutable official APK SHA file passed.
- [x] Independent evidence-focused review returned no code-level findings. It identified stale candidate-vs-final APK perf hash wording and missing Chinese DEBUG instructions; both were corrected and the final APK was remeasured.
- [x] Updated product docs with the measured logging behavior, comparison table, screenshot limitation and explicit emulator-only/NOT RUN limits.
- [ ] Selectively commit/push only this verified optimization and its tests/docs. Confirm the main CI result and exact v2.0.0 assets/hash.
- [x] Archived sanitized round/counter/logcat evidence at `docs/performance-evidence/2026-12-24-request-log-differential.zip`; remove this run's 1.3 GiB emulator/temp area and the planning dossier after recording validation here. Preserve the pre-existing README/notification field note and the `gradlew.bat` line-ending difference.
- **Status:** validation complete; selective commit/push complete; scoped cleanup remains.

## User constraints / non-goals
- No performance claim without commands, inputs, Android build, APK SHA, raw result and comparison method.
- No real-phone control, remote Root, service toggles on user device, actual FluxDown downloads, fabricated before/after, noisy aggregate, or broad undocumented change.
- Preserve `/ping`, authorization, loopback-only binding, body/header limits, batch admission/replay windows, `pending`/`accepted`/`failed`/`uncertain`/`unknown`, active/queued accounting, notification channels and start/stop lifecycle, AIDL/export behavior, current Miuix UI and old extension behavior.
- Original published v2.0.0 APK is immutable. New code may update `main`, but does not replace or republish v2.0.0.
- Preserve existing uncommitted README/notification field-note changes and `gradlew.bat` EOL difference; inspect before staging.

## Current measured baseline before this run (not a substitute for today's baseline)
The preceding entry remains historical only. Current exact-source release build identity is SHA-256 `d4f559f7993cb94459c395369b63668b083fa542fa55dee7c075833b6d85e517` (1,404,611 bytes, package `com.galbrena.fluxdownbridge`, versionCode 15/versionName 2.0.0, targetSdk 37/minSdk 26, signer cert SHA-256 `035566fd7e2cd0dd3fa707ba347c79f2b0509c8a622f6cfc97f27640ce816996`). `app/build/outputs/apk/release/app-release.apk` and the existing temp copy compare byte-for-byte. Published `outputs/FluxDown-Bridge-2.0.0.apk` is separately verified at `9255266c248152d7fb51d444d008510fc27369045c622330b516e556cd9d4bb7`; its SHA file passes. Do not replace either.
Saved three-variant Android experiment: BridgeAudit Android 17 / API 37 x86_64 / 16KiB pages, SwiftShader / 1080×2400, 100 warmup + 3×500 serial connections per foreground/background state, nine rotated installs per variant, saved at `outputs/FluxDown-Bridge-2.0.0-performance-evidence.zip`. Previous experimental Kotlin APK SHA was `2bce2a6796ba75599d5257ac206c6e1c912c05ebad37d1b880680f7b1759b9c3`, 1,338,516 bytes; it is not the published v2.0.0 APK. Previous foreground throughput compared different experimental builds, not today's exact source baseline.

## Files
- Source access/content/cross-check record: `source-ledger.md` in this planning directory.
- The source AVD is AVD ID `AvdLiteWithKsu` under `/home/galbrena/RestoredData/DebianMigration-20261008/40-Identities/linux/android/avd/AvdLiteWithKsu.avd`; config is API 37.2, x86_64, 1080×2400/420 dpi. Historical `avd-display.txt` calls its Android device name `BridgeAudit`. Source `userdata-qemu.img.qcow2` baseline is mtime epoch `1796150806`, 7,147,225,088 bytes; do not boot it for writes. The 5038 ADB server currently reports no devices.
- Run outputs belong only under a new `/tmp/fluxdown-perf-<unique>/`.
- Never put a user's full serial number or unrelated notifications into repository evidence.
- Project's already-published APK/checksum and existing `README*`, `docs/ARCHITECTURE.md`, and `gradlew.bat` are preserved.
