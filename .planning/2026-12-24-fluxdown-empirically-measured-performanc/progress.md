# Progress — 24 Dec measurement-gated maintenance

- User correction: “实测” is a hard acceptance requirement, not a wording preference. Each target must be observed before it can become a code change.
- Recovered the 41-turn current-session history in four pages and the eight user messages in the earlier FluxDown handoff thread. Preserved old goals, safety limits, prior test/build records, screenshot observations, uncommitted files and known failed attempts in the plan/source ledger.
- Read the canonical X post in the real browser and through the status API; individually processed all user-listed X statuses, replies, external links and nine YouTube descriptions/captions. The X-native talk is the tenth video; its transcript and X article full bodies remain unavailable through the tested paths. See `source-ledger.md` for exact URLs, actual content and limits.
- Recovered and saved all seven user messages from the earlier “公益站会话提示词协调” source thread to `local://source-coordinator-history-users.json`; the thread contains the intent-alignment/hand-off discussion and the request to continue work without waiting on subagents.
- Confirmed `main`/`origin/main` starts at `8a5f2ab46edce35ff4f94b2679e11d9f2c23ad01`. Baseline release v2.0.0 SHA256 and source AVD timestamp/size recorded in `findings.md`.
- Existing screenshot-notification docs are uncommitted in README (EN/ZH) and architecture. Existing `gradlew.bat` line-ending-only difference is also uncommitted. Preserve them and list exact staged paths.
- The published v2.0.0 APK remains untouched at its separately checksummed `9255266c248152d7fb51d444d008510fc27369045c622330b516e556cd9d4bb7` hash. This run added the minimal `BridgeServer` request-log gate, `BridgeServerLoggingPropertyTest`, and documentation; the frozen pre-change source APK remains `d4f559f7993cb94459c395369b63668b083fa542fa55dee7c075833b6d85e517`, and the candidate APK is `9fa03d23fc6202f50bcf7f46e3877e38903dbe9b832080e2289ad231c7f5a2cd`.
- AVD source is the configured `AvdLiteWithKsu` (API 37.2/x86_64, display name BridgeAudit). Read-only metadata matches the earlier saved source image size/mtime. ADB port 5038 is empty. The next step is a fresh temporary QCOW2 COW overlay; no source AVD boot/write.
- Preliminary candidate only: per-request Android INFO logging in selector reply. This is now reproduced at runtime: the exact current-source APK emitted 7,500 `/ping` INFO records for the 5 × 3 × 500 request baseline. The first measurement direction is still unproven as a performance win; CPU/latency after an implementation change is required.
- Current-source Android baseline on the isolated COW AVD is stored under `/tmp/fluxdown-perf-20261224.Iksnhx/`. Foreground screen-on process: 5 × 3 × 500 valid serial loopback pings, median across 15 rounds 3,384.68 ops/s, p50 248.45 µs, p95 512.18 µs; range 2,355.13–3,874.76 ops/s. App CPU ticks 173→302, context switches 334/596→9,283/4,514, PSS 31,734→36,934 KiB. Background screen-on median 4,437.41 ops/s, p50 207.97 µs, p95 316.00 µs; screen-off/dozing median 4,529.82 ops/s, p50 203.69 µs, p95 307.94 µs. Each side has 15 rounds, all responses validated by the native harness. A 60-second idle window accumulated +3 CPU ticks screen-on and +2 ticks screen-off; process remained foreground with 24–25 threads. `simpleperf stat` was unavailable because emulator perf events are permission-denied, so no CPU-cycle profile is claimed. Host load was low during the measured rounds, but the emulator itself used substantial host CPU; results are emulator-only.

## Validation record

| Check | Input/command | Result |
|---|---|---|
| X source | public URL reader on supplied status | `Page not found`; rely solely on user-supplied summary |
| branch baseline | `git rev-parse HEAD origin/main` in project root | `8a5f2ab...` |
| signed release identity | SHA256 checksum with cwd set to `outputs/`; `apksigner verify` | existing 2.0.0 release verified; never overwrite |
| previous benchmark metadata | extract `measurements.json` from existing evidence ZIP | historical Android 17/API37 method available; prior runs are not current baseline |

The source gate and measurement gate are complete. The remaining work is final JVM/Lint/Debug/Release/signature validation, an evidence-focused review of the small diff, compatibility smoke checks that do not require Root/download, and selective delivery. The measured result is a repeatable same-emulator request-path improvement, not a 100× or battery claim.

## Final APK measurement record

- Final release candidate SHA-256 `37fe369f77df2a2c7b5ecf103f4c7bf10794a80b2750a2ad84dba858dd54dff8`; frozen baseline SHA-256 `d4f559f7993cb94459c395369b63668b083fa542fa55dee7c075833b6d85e517`.
- Three interleaved cycles per side in foreground screen-on, actual background with launcher top-resumed, and screen-off (Dozing/Asleep). Each cycle used 100 warmups plus 3 repeats × 3 rounds × 500 fresh serial localhost connections. Per state: 27 validated steady-state 500-request rounds per side. All responses passed HTTP status, content-length and JSON/pong validation.
- Foreground: throughput 3499.24→3756.21 ops/s (+7.34%), p50 242.92→225.13 µs (-7.32%), p95 469.25→429.81 µs (-8.40%), process CPU ticks 82→79.
- Background screen-on: throughput 3718.83→4156.00 ops/s (+11.76%), p50 229.78→202.14 µs (-12.03%), p95 462.95→398.52 µs (-13.92%), process CPU ticks 59→47.
- Screen off: throughput 3484.71→3864.19 ops/s (+10.89%), p50 233.12→220.72 µs (-5.32%), p95 501.10→392.73 µs (-21.63%), process CPU ticks 56→50.
- Baseline produced 4,500 INFO records per cycle; candidate produced none at INFO. Explicit DEBUG smoke logged 100 of 100 pings. The immutable published APK remained unchanged.
- Final runtime check confirmed the real foreground service at IMPORTANCE_NONE notification setting and port 17800 accepted requests. FluxDown itself was absent, so real Activity handoff/download completion was NOT RUN. This is an emulator proxy, not physical battery or ARM evidence.
- A full test run first revealed a constructor/trailing-lambda compatibility defect; the constructor API was restored and injection moved behind a named test factory. Focused and final full verification passed after correction. Independent review found no code-level issue; its factual doc/Chinese-help notes were corrected.
