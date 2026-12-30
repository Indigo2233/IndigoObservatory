# Validation sequence and exit criteria

[简体中文](../../remote-client/05-validation.md) | **English** · [Documentation](../INDEX.md)

[Remote client architecture](README.md) · This document defines the scope of verification, exit criteria, and how to rerun checks. Treat the mock Host, Android emulator, desktop Chromium, Playwright WebKit on Windows, and real equipment as distinct test environments. See [Consolidated acceptance results](#consolidated-acceptance-results) and [Final build and acceptance across three platforms](#final-build-and-acceptance-across-three-platforms). The tested revision was `HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`. Review `cr-20261221-150216-b1214b` ended on turn 3 with `completed` and `findings=[]`. This record includes the final acceptance results, signed artifacts, and Android emulator results.

## Verification scope

- Android and Wasm compilation, shared modules, and call sites.
- App and shared JVM tests, Android instrumentation, Chromium browser regressions, and hardware field acceptance.
- Exclusive control and viewer isolation, separate public `/live` broadcast and `indigo_live` sessions, a 20-viewer limit, 401 for old cookies, public allowlist and source isolation, pause, resume, code rotation, and stop.
- On-demand frame encoding with a 5-second demand window, conditional heartbeats every 2 seconds for visible previews, ETag 304, thermal throttling, one encode in flight per channel, per-source caching, monotonic frame sequences, and cleanup on revocation or navigation.
- Shared command retries with a stable `commandId`, `minimumClientVersion` and capability checks, and stopping retries on deterministic rejection or revocation.
- Sequence autofocus progress, history, and altitude curves, read-only altitude checks, rechecking advanced read responses, offline draft consistency on recovery, camera environment controls, virtual observing, remote Android media import, and web map preferences in `localStorage`.
- Target and media libraries, FITS sequence directories and batch actions, phone follow for browsing and optical path safety, inline site and time controls, slew rate capability checks, Host Rust calls for map FOV and rotator angles, compatibility with older Hosts, and device safety.

## Consolidated acceptance results

The final run passed all 62 Rust `observatory_domain` tests and the `remote-shared` and `app` JVM tests. Production Wasm files were `49f8c4114284a83ae13a.wasm` (12,298,361 bytes) and `bccfa839aa4b38489c76.wasm` (8,405,319 bytes). The final signed Release APK was 60,589,928 bytes with SHA-256 `da6878266a790a39077513d8460a246033e6206c113fbd7ea1f739d7a05a26a8`. Chromium under strict CSP passed 15/15 and Playwright WebKit 26.0 smoke passed 2/2. Android emulator results were Extra 76/76, Rest 117/117, Push 31/31, and Star 15/15. Of 52 navigation and lifecycle cases, 51 passed, one was skipped as expected, and none failed. Browser remote control and device scanning passed on an S22 running the release package. Real Safari and field equipment checks remain separate.

| Area | Checks | Regression tests | Result |
|---|---|---|---|
| Phone follow and slew rate | Pause on orientation samples older than 1 second, panning, or switching back to mount follow. Phone attitude cannot enable following an unverified optical path. Without `canSetSlewRate`, hide the rate menu and retain the readout, jogging, and stop on release. | `StarMapSlewRateGateTest`, `StarMapSlewRateGateWiringTest`, `CapturePageSharingTest`, `CapturePageStateTest`, `StarMapPanelInteractionTest` | JVM and Android emulator passed. |
| Site and time | All platforms use the inline `MountSiteTimePanel`. Read, Apply, Cancel, system Back, Escape, and all other actions work. Closing the panel preserves the primary semantics Owner. | `MountSiteTimeAccessibilityTest`, `scripts/remote_web/test_shared_navigation.py` | No JVM failures. `shared_navigation` counted in the 15/15 strict CSP result. |
| Media, import, and FITS | Individual JPG/JPEG/PNG/FIT/FITS files are editable. Local `onLocalEdit` opens editable JPGs. FTS has Host preview only. FITS directories hide single-file actions. Remote Android streams imports with `files.import` and supports cancellation. Local batch sharing, export, and trash actions depend on capability. | `MediaParityPolicyTest`, `MediaParityWiringTest`, `MediaSolveShareInstrumentedTest`, `RemoteClientProtocolTest`, `RemoteHttpServerTest` | JVM and Android emulator passed. |
| Offline sequences and telemetry | Added or edited exposures stay pending. Construct state in order from Host revision, original draft, and user edits. Retain offline and recheck consistency on return. Map Host `autofocus` progress, history, and `altitudeCurve` to the shared page. Missing fields on older Hosts remain empty or unavailable. Gate read-only altitude on `canControl && capabilities.sequence` and `actions.enabled`. Recheck session, revision, and mode on advanced reads. | `RemoteSequenceEditBindingTest`, `SequenceActionGuardTest`, `RemoteSequenceDraftTest`, `RemoteSequenceTelemetryTest`, `RemoteSequenceTelemetryWiringTest` | JVM passed with no failures. |
| Separate public Live | `/live` and `/live?code=...` use a separate `indigo_live` cookie. Check 15-second activity, 30-minute retention, 256 records, and 20 active viewers. Exercise `main`, `stack`, and `compare`, public fields, pause, resume, rotation, and stop. Old cookies return 401 after rotation or stop. Host capture continues with global STOP available. Live offers full screen, red light, and authorized preview saves without device controls. | `RemoteLiveBroadcastTest`, `RemoteLiveContractTest`, `RemoteLiveControllerConcurrencyTest`, `RemoteLiveBroadcastSettingsAdapterTest`, `RemoteLiveBroadcastUiStateTest`, `RemoteLiveBroadcastSettingsPanelInstrumentedTest`, `scripts/remote_web/test_live_public.py` | No JVM failures. `live_public` counted in 15/15 and included recovery after more than 15 seconds hidden. S22 release installation, browser remote control, and Android emulator checks passed. |
| Frame demand and thermal policy | Host 5-second demand window, first visible frame and 2-second conditional heartbeat, no repeated decoding on 304, no encoding for status polling, thermal throttling, Live at about 1 FPS with thermal limits, one encode in flight per channel, cache reuse, and stale frame rejection. | `RemoteFrameEncodingPolicyTest`, `RemoteWorkspaceFrameDemandTest`, `RemoteLiveBroadcastTest`, integration cases for `RemoteWorkspaceController` and `RemoteHttpServer` | JVM passed. |
| Command retries and gates | Retry transient transport failures and 408/425/429/500/502/503/504 with identical `commandId` and body. Recheck session, credential, and epoch after waiting. Stop retries and discard stale feedback on deterministic rejection, application failure, release, takeover, or revocation. Restrict features below `minimumClientVersion` or with missing capabilities. | `RemoteCommandRetryClientTest`, `RemoteProtocolTest`, `RemoteCapabilityGateClientTest`, `RemoteHttpServerTest` | JVM passed. |
| Camera environment and Host controls | Show heaters and fans only for `camera.environment` and actual channels. Limit levels to the Host maximum. Block writes without capability or in read-only mode. Check capability, control, and busy state for virtual observing. Confirm control reclamation from the running Host section. Check low storage at the actual storage root and display clear background restriction warnings. | `RemoteCameraEnvironmentTest`, `RemoteCapabilityGateClientTest`, `CaptureVirtualObservationStartTest`, `RemotePowerPolicyTest`, `RemotePowerWarningWiringTest`, `RemoteLiveBroadcastSettingsAdapterTest` | JVM and Android emulator passed. |
| Browser and WebKit | The 15 Chromium groups under strict CSP cover shared pages, Live, navigation, media, sequences, stacking, solving, solar, and map preferences. Playwright WebKit 26.0 smoke covers page loading, public Live, rendering, and basic read-only interaction under strict CSP. All 71 runtime files matched in production and emulator app packages. | `scripts/remote_web/run_strict_csp_suite.py`, `scripts/remote_web/test_webkit_smoke.py`, `scripts/verify_remote_web_bundle.py` | Strict CSP Chromium 15/15, including `live_public` resuming after more than 15 seconds hidden. WebKit smoke 2/2. WebKit 26.0 approximates Safari. Real iPhones and iPads still need testing. |
| Legacy page frame demand | pagehide clears requests. A non-persisted pageshow leaves them inactive. Returning from bfcache restores polling and frame demand. | `scripts/tests/remote-legacy-frame-demand.test.cjs` | Node passed. |

## Final build and acceptance across three platforms

The following table ties the reviewed revision, signed build, emulator results, and S22 checks to their evidence.

| Item | Final result | Evidence |
|---|---|---|
| Code and review | `HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`. Review `cr-20261221-150216-b1214b`, turn 3, status `completed`, `findings=[]`. | `git rev-parse HEAD`, `out/parity/mergeHorizonReview3.log` |
| Rust computation | `observatory_domain` passed 62, failed 0. | `out/parity/mergeHorizonRust.log` |
| Android debug and test build | JVM tests passed. Produced the final emulator app and instrumentation APKs. | `out/parity/mergeHorizon.log` |
| Signed Release build | `BUILD SUCCESSFUL in 9m 31s`, exit code 0. `Build.ps1 -Release -NonCommercial` verified the signing lineage, fingerprints, and package. | `out/parity/final-release-build.log` |
| Signed Release APK | `out/parity/final-release/IndigoObservatory_android_v1.2.0-build80.apk`, 60,589,928 bytes, SHA-256 `da6878266a790a39077513d8460a246033e6206c113fbd7ea1f739d7a05a26a8`. Package `com.indigo.mobileobservatory`, `versionCode=80`, `versionName=1.2.0`. | `out/parity/final-release/`, `out/parity/final-release-build.log` |
| Signing verification | Android 8 (SDK 26–27) verified with the legacy certificate `bc4b926780ae1826eb2b66c3c2bea99a546bac91f5bc9f6274547680cc86c374`. Android 9+ (SDK 28+) verified with the maintainer certificate `46a82d0f1ba2989f42448b7ef9845a8283a9a2cb8e8938bb49a7bae3a27aaa3a`. | `apksigner verify --min-sdk-version 26/28`, `out/parity/final-release/…build-info.txt` |
| Production Wasm | `49f8c4114284a83ae13a.wasm`, 12,298,361 bytes, SHA-256 `14ca74bbc330461590586f4c805036b022aaa2b8e447417d3b114f1ca8d2eb6e`. `bccfa839aa4b38489c76.wasm`, 8,405,319 bytes, SHA-256 `09ee5d3dcae24a6c90a811999dcc1287e8a669e2deed14e23c7ebd2068e8f73d`. | `remote-shared/build/dist/wasmJs/productionExecutable`, `out/parity/mergeHorizon-emulator-app-webreport.json` |
| Emulator app APK | 90,527,040 bytes, SHA-256 `b1090aaa08fe8048b567fbd428817b82a2007cbacb89ff049dfb688443550e67`. | `out/parity/mergeHorizon-emulator-app.apk`, `out/parity/mergeFinalHorizon-emulator-final-summary.txt` |
| Final instrumentation APK | 6,782,435 bytes, SHA-256 `8a264f43781baf99a4e6ff9a5fc1996d4ce77463c8e7365357efb115c596bf63`. | `out/parity/mergeFinalHorizon-androidTest.apk` |
| Bundle verification | All 71 runtime files matched between production and emulator app packages. None missing, extra, or mismatched. | `out/parity/mergeHorizon-emulator-app-webreport.json` |
| 15 Chromium groups under strict CSP | 15/15 passed, 0 failed. In `live_public` the existing cookie restored LIVE and obtained a fresh frame after more than 15 seconds hidden. | `out/parity/mergeHorizon2-strict-csp.log` |
| Playwright WebKit 26.0 smoke | 2/2 passed (live and workspace). All 14 checks passed. Loaded the 71-file distribution. | `out/parity/mergeHorizon-webkit-smoke.log`, `out/parity/mergeHorizon-webkit-smoke/summary.json`. Windows WebKit provides approximate coverage only. Apple Safari requires separate tests. |
| Android emulator groups | Extra 76/76, Rest 117/117, Push 31/31, Star 15/15. Star used the final test APK and took 98.103s. | `out/parity/mergeFinalHorizon-extra.log`, `out/parity/mergeFinalHorizonRest.log`, `out/parity/mergeFinalHorizonPush.log`, `out/parity/mergeFinalHorizonStar-gpu-final.log` |
| 52 Android navigation and lifecycle cases | Eight classes ran in separate instrumentation processes using the final test APK. 51 passed, 1 skipped by `Assume` (`nativeMapCanConfigureTheSameOpticalSetupWithoutStellarium` in a Stellarium-enabled build), 0 failed. | `out/parity/mergeFinalHorizon-nav-gpu-final-summary.txt`, `out/parity/finalNavBatches/` |
| S22 release installation | The final signed `com.indigo.mobileobservatory` package installed over the previous build80 and retained data. `versionCode=80`, `versionName=1.2.0`, `lastUpdateTime=2026-12-21 20:37:18`. | `out/parity/final-release/IndigoObservatory_android_v1.2.0-build80.apk`, `adb shell dumpsys package` |
| S22 browser remote control | Passed all five workspaces, claiming and releasing control, Back from media details, mount details within Equipment without redirecting to the map, explicit map navigation, and Tools. Device scanning produced no `command accepted` prompt. Equipment and Capture stayed usable. | `out/parity/s22-final-browser.log`, `out/parity/s22-final-scan.log` |
| Legacy page frame demand in Node | Passed. | `scripts/tests/remote-legacy-frame-demand.test.cjs` |
| Earlier 20-viewer Live load test | Historical Final10 at commit 21bb802e used 20 independent sessions with 0 failures. At capacity the service returned 503. Old cookies returned 401 after code rotation. This revision did not rerun the 20-viewer test. | `out/parity/s22-final10.log`, `load_live_broadcast.py` |

## Acceptance categories and priorities

| Category | Coverage | Pass criteria |
|---|---|---|
| Android and Wasm compilation | Shared pages, session adapters, platform slots, resources, new Live, sequence, environment, and media entries. | Signed Release build, emulator groups, and navigation checks pass. |
| JVM, protocol, and state tests | Control claim, release, takeover, read-only projections, command retries, frame demand and thermal policy, Live sessions, sources, allowlist, sequence telemetry and read-only altitude, camera environment, offline drafts, media, FITS and batch operations, target library, device settings, and confirmation invalidation. | `remote-shared` and `app` JVM tests pass with zero failures. |
| Live and concurrency isolation | Separate `indigo_live` cookie, 15-second activity, 30-minute retention, 256 records, 20 active viewers, capacity 503, pause 409, rotation/stop 401, public field allowlist, unpublished source 403, and continuing capture. | Unit and contract tests, `live_public` under strict CSP, and S22 release browser remote checks pass. Identify the 20-viewer result as evidence from an earlier commit. |
| Reliability and telemetry | 5-second demand, 2-second conditional heartbeat, 304, cleanup on navigation, backgrounding, and revocation, thermal throttling, one encode in flight, command retries and cancellation on revocation, `minimumClientVersion`, missing fields on older Hosts, clearing stale state on reconnect, and legacy bfcache demand recovery. | JVM and Node regressions and final emulator checks pass. |
| Android instrumentation | Shared page rendering, accessibility, hold-to-move stop, jog and status layout, lack of rate capability, target library, media and FITS batches, guiding, sequence, equipment, stacking, and map entries, Live settings, system permissions, and cache lifecycle. | Extra 76/76, Rest 117/117, Push 31/31, Star 15/15. Of 52 navigation cases, 51 pass, one expected skip, no failures. |
| Browser and web | Shared Compose Wasm, cookies and control, public Live, target library, authorized previews, downloads and uploads, guiding, sequences, stacking, map FOV, rotator angle, preferences, read-only restrictions, and hiding unavailable platform slots. | Strict CSP Chromium 15/15 and Playwright WebKit 26.0 smoke 2/2. WebKit 26.0 is approximate. Test Safari 18.2+ separately on real devices. |

## Rerunning checks

Run these commands sequentially from the Windows project root to prevent multiple Gradle processes from competing for Android libraries.

```powershell
.\gradlew.bat :remote-shared:compileKotlinWasmJs :remote-shared:compileDebugKotlinAndroid :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin
.\gradlew.bat :remote-shared:testDebugUnitTest :app:testDebugUnitTest
.\gradlew.bat :remote-shared:wasmJsBrowserDistribution
.\Build.ps1 -NonCommercial
python -B scripts/verify_remote_web_bundle.py --dist-dir remote-shared/build/dist/wasmJs/productionExecutable --report-out out/parity/bundle-verification.json
python -B scripts/remote_web/run_strict_csp_suite.py --logs-dir out/parity/mergeHorizon-strict-csp --artifacts-dir out/parity/mergeHorizon-strict-csp-artifacts
python -B scripts/remote_web/test_webkit_smoke.py --dist-dir remote-shared/build/dist/wasmJs/productionExecutable --mode both --artifacts-dir out/parity/mergeHorizon-webkit-smoke
python -B scripts/remote_web/load_live_broadcast.py --start-mock --duration 30 --rotate --json-out out/parity/mergeHorizon-live-load.json
```

Browser regressions use a mock Host with the production Wasm distribution. The 15 strict CSP Chromium groups are `mount`, `portrait`, `media_frames`, `capture_panel`, `media_upload`, `observing_tools`, `sequence_stack --safety`, `polar_samples`, `guide_stack_details`, `advanced_sequence`, `solar_reconstruction`, `idle_redraw`, `shared_navigation`, `live_public`, and `star_map_preferences`. All 15 passed with no failures. In `live_public`, the original session survived more than 15 seconds hidden, returned to LIVE, and fetched fresh frames.

Playwright WebKit 26.0 smoke checks public Live and shared workspace loading, rendering, accessibility locators, and basic read-only interactions under strict CSP. Both tests and all 14 checks passed. Windows Playwright WebKit 26.0 provides approximate evidence only. Safari 18.2+ still needs testing on real iPhones and iPads.

Android instrumentation passed. Coverage included shared screen entry points, read-only checks, Back and rotation recovery, stopping held motion, jog controls remaining in place and active when status hints appear, hiding the rate menu without `canSetSlewRate` while preserving jogging and stop on release, equipment navigation without accidental map redirects, valid Host preview frame requests, guide settings, simple and advanced sequence editing, device connections and file permissions, media and FITS sequences and batch operations, stacking panels, the target library, and rotator angle controls on the map.

The 52 navigation and lifecycle cases ran as eight classes in separate instrumentation processes. Of these, 51 passed, one was skipped by `Assume`, and none failed. The fix in `CapturePortraitInstrumentedTest` pauses the simulated camera and waits for the preview sequence to stabilize before checking overlays. This prevents background preview callbacks from driving Compose recomposition that creates a Dialog off the main thread. The original assertions remain. A person must supervise real equipment tests and be able to stop motion immediately. Hardware safety requires physical verification.

## Outstanding checks and field boundaries

- Verify Safari 18.2+ on real iPhones and iPads, other iOS browsers with WasmGC/Skia, the software keyboard, touch, background recovery, and saving previews. Windows Playwright WebKit 26.0 cannot substitute for Apple Safari.
- Test real cameras, mounts, guide cameras, filter wheels, focusers, rotators (including angle mapping and calibration migration), power boxes, solar equipment, and USB hub power.
- On real networks, test takeover, rejection of old commands, large files over weak connections, canceling downloads in flight, 6–8 hours with screen off, thermal stability, background restrictions, low storage on the actual media directory, and hotspot switching.
- Measure sustained Public Live viewing by 10–20 people with real telescopes and cameras, thermal throttling, and effects on capture, guiding, and disk writes. Historical Final10 at commit 21bb802e used virtual observing on a physical S22 for 20 concurrent viewers, code rotation, pause/resume, stop, and cleanup. It recorded 27 passes and 0 failures. This revision did not rerun that 20-viewer workload.
- Check graceful degradation for every local algorithm unavailable in browsers without Rust Wasm. Verify notices when older Hosts lack preview, focus, FOV, rotator angle, device settings, camera environment, media import, or sequence telemetry.
- Verify the legacy Android remote workbench and compatibility paths independently. Shared page coverage does not establish parity for every old route.

## Control ownership and fault test matrix

| Scenario | Expected behavior | Key evidence |
|---|---|---|
| Two eligible clients claim simultaneously or explicitly take over | Exactly one obtains control. Reject previous credentials and epochs. | Host control state, rejection codes, previous page reverting to read-only. |
| Multiple tabs share a cookie, or scanned connections and viewer sessions are mixed | Isolate tabs by instance. Viewers get only public data. | Instance IDs, filtered state projections. |
| Public Live codes, cookies, and private sessions are mixed | Create a separate `indigo_live` session without creating `indigo_remote`. Prevent access to control, files, and private state. | Cookie attributes, 401/403, public allowlist, request logs. |
| 20 concurrent viewers, exceeding capacity, or pausing | At most 20 active sessions. At capacity return 503. Pause retains sessions and returns 409. Resume restores viewing. | Concurrency unit tests, `load_live_broadcast.py`, state and frame responses. |
| Live code rotation, stop, or old cookies | Advance the generation and clear old sessions. Old cookies get 401 on state and frames. Host imaging continues and global STOP remains available. | Quiet window after rotation/stop, old-cookie probes, task state. |
| Frame demand expires, user navigates away, or page enters background | Status polling alone triggers no encoding. Use `frameSeq=0` for the first frame and renew with conditional heartbeats every 2 seconds. Skip decoding on 304. Cancel and release on exit. | `RemoteWorkspaceFrameDemandTest`, `RemoteFrameEncodingPolicyTest`, integrated Host. |
| Lost command response, 503, or retry during revocation | Execute the same `commandId` and body only once. No retry for deterministic rejection. Release, revocation, or session change stops retries without stale feedback. | `RemoteCommandRetryClientTest`, Host idempotency records. |
| Missing sequence telemetry, reconnection, or read-only mode | Leave absent fields null, empty, or unavailable. Clear old progress on disconnect, reconnect, or revocation. Disable altitude for viewers. Host rechecks permission. | `RemoteSequenceTelemetryTest`, `RemoteSequenceTelemetryWiringTest`, `SequenceActionGuardTest`. |
| Camera environment capability missing or read-only | Hide unsupported channels. Block writes in read-only mode, without control, or without `camera.environment`. Limit writes to Host maxima. | `RemoteCameraEnvironmentTest`, shared card and action tests. |
| Local Host reclaims remote control | Invalidate old credentials, renewals, and manual motion. Host imaging continues and global STOP remains available. | Settings confirmation, `revokeRemoteControl()`, rejection of old commands, device state. |
| Controller releases control, loses authorization, disconnects, or times out | Reject old writes and stop manual motion. Require a fresh claim to resume. | Authorization epoch, command audit, last valid heartbeat. |
| Host revision changes while a sequence draft is being edited | Invalidate old confirmation. The draft never implicitly overwrites the new revision. | `expectedRevision`, draft conflict warning, no implicit start. |
| Controller changes during guiding or a sequence | Host continues or pauses according to task policy. No repeated exposure or start. | Task ID, frame number, execution history. |
| Navigate away, lose focus, or disconnect while holding a direction button | Client stops renewing. Host independently stops manual motion. | Lease timing, stop command, and actual stop. |
| Star map or Capture lacks speed adjustment or is read-only | Hide the selectable speed menu. Show the current rate as read-only. Retain jogging and stop on release where motion is permitted. | `canSetSlewRate` gate, absence of menu and arrow, press and release callbacks. |
| Status message or global status change during manual motion | Direction controls stay in place. The active hold continues until release or cancellation, which stops motion. | Instrumented geometry checks, pointer presses, stop callbacks. |
| Mount entry and map quick panel | Mount entry opens Equipment controls. The map panel opens by explicit action. | Shared `ObservatoryNavigationCommands` and both return paths. |
| Open ordinary Host files and FITS sequence directories | Display files through `files.preview` with valid frame indices. Host returns 400 for invalid indices. No single-file actions on FITS sequence directories. | Status responses, frame counts, virtual directory menus, batch actions. |
| Viewer or controller opens FITS sequence or batch features | Viewers remain read-only. Batch archiving requires a local platform slot absent from the remote protocol. | Hidden actions, Host permission errors, file operation isolation. |
| Viewer requests preview, private fields, or a download | Omit private fields. Reject access to restricted endpoints. | HTTP bodies and headers, read-only explanation. |
| Control released after receiving an authorized original copy | Continue editing the downloaded copy locally. New reads require fresh authorization. | Single-use ticket, cache lifecycle, original file verification. |

## Reusable test locations

| Location | Coverage |
|---|---|
| `remote-shared/src/commonTest` | Protocol parsing, remote session projections, capability checks, Live contract and concurrency, sequence telemetry mapping, camera environment, device settings, media directory policy, shared component rules, and confirmation invalidation. |
| `app/src/test` | Local Android adapters, shared UI wiring, Live broadcast and settings adapters, frame demand and policy, command retries, power policy, sequence telemetry and offline drafts, camera environment, target library, media and FITS imports and batch operations, site and time, rate checks, permissions, and sessions. |
| `app/src/androidTest` | Shared rendering, accessibility, gestures and Back, stopping held motion, jog layout, phone follow and speed checks, Live settings, target library, guiding, sequence, equipment, media, stacking, and map entries. `CapturePortraitInstrumentedTest` retains the overlay race fix. |
| `scripts/remote_web` | Mock Host with 15 strict CSP Chromium groups, Playwright WebKit 26.0 smoke, 20-viewer Live load, shared navigation, and public Live regressions. See “Final build and acceptance across three platforms” for results. |
| `.github/workflows/wasm-web.yml`, `scripts/verify_remote_web_bundle.py` | Automation for production Wasm, JVM tests, bundle and APK hash matching, 15 browser groups, and WebKit smoke. In final acceptance, all 71 runtime files matched between production and emulator app packages with zero differences. |

## Measuring performance and extended operation

Measure local Android, one remote controller, a controller with one viewer, a controller with multiple viewers, and 20 Public Live viewers separately. Record device models, operating systems, browsers, networks, builds, and resource versions. Redact identifiers before storage.

Record cold and warm startup transfer volumes and time to first interaction. Measure median and P95 time from tap to command acceptance and device readback, and worst-case STOP latency. Capture Host CPU, memory, temperature, power, and disk writes. Track Live state and frame latency, consistency of viewer count and stacking statistics, energy efficiency, browser memory, and recovery after focus loss.

`load_live_broadcast.py` records per-client status and frame request results, total bytes, failures, RSS, capacity probes, 401 after rotation or stop, and the absence of fresh frames during the quiet window. The historical Final10 S22 run at commit 21bb802e passed the end-to-end test with 20 concurrent Live viewers. This revision did not repeat it. Sustained real-equipment load, thermal behavior, and power consumption still need field measurements. If viewer load increases, lower viewer refresh rates first to protect control and capture. Short emulator runs leave overnight screen-off operation, USB power, real equipment, and Safari on hardware unverified.
