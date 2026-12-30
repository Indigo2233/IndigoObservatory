# Indigo Observatory task tracker

[简体中文](../../TODO.md) | **English** · [Documentation](INDEX.md)

The [Chinese tracker](../../TODO.md) is authoritative. Test results below apply to the builds and milestones cited.

## Iris (铱) in the app and remote workspace (2026-12-23)

See the [Iris integration plan (Chinese)](../IRIS_APP_INTEGRATION_PLAN.md) for scope, permissions, dependencies and acceptance cases. For current features, see the [field assistant](IRIS_FIELD_ASSISTANT.md).

- [x] **I1 Contracts, common computation layer and coverage.** The shared module defines features, resources, actions, kernels, compositions, result evidence and interfaces for discovery, reads, computation, preflight, submission and tracking. Registry audits catch missing handlers and references. The in-memory dispatcher checks permissions, field filtering, I/O types, evidence and asynchronous task ownership. Mock module tests passed without a model or hardware. The [coverage baseline](IRIS_CAPABILITY_INVENTORY.md) lists 20 actual features.
- [x] **I2 Reads and navigation.** Android generates localized help, navigation and direct links to settings sections from the shared catalog of 20 features. `read_state` uses the common resource dispatcher. All 11 read-only resource types apart from `current_draft` are visible on the host, remote Android and Web. They cover the star map, capture, equipment, environment, remote access, sequences, guiding, stacking, mount, solar scans and plate solving. Reads from 10 subsystems return typed field projections, resource IDs and content revisions. `PAGE` and pages without a separate structured inventory still supply text context. Resource, field allowlist and remote privacy tests passed.
- [x] **I3 Common kernels and composition.** Rust `observatory_domain::computation` registers 16 kernels with types, units, errors, composition graphs, input revisions, budgets, 2D flat-frame measurements and fixed thresholds under `indigo.flat.illumination` v1. `image.flat.measure` and `flat.policy.assess` check the center, four edges, four corners, optional annuli, saturation, low clipping, metadata completeness, insufficient signal and standard version. The shared dispatcher caches results by revision and lets callers observe and cancel asynchronous tasks. `IrisPolicyCatalog` rejects model-invented policy IDs, sources and thresholds. `RustObservatoryComputationExecutor` rechecks registered policies before JNI. `list_computations` returns kernels, policies, schemas for 12 read-only resource types and binding aliases. `compute` runs registered plans only. File-based flat reads and device latency await field validation.
- [x] **I4 Local actions.** The shared contract supports 13 actions covering exposure, gain, single capture, applying a sequence draft, sequence start/pause/resume/stop, guiding start/stop and live stacking start/pause/reset. Each requires preflight, confirmation in the same panel, a 60-second proposal lifetime and state revision checks. Asynchronous sequence and guiding starts return observable, cancellable tasks. Sequence stop tracks the task to a terminal state. Confirmation credentials and file paths stay out of model context. Failed preflight, rejection, revision changes, timeouts and missing devices return stable errors. Record cancellation, duplicate submission, global STOP and actual behavior on hardware.
- [~] **I5 Remote reads and Q&A.** The host enforces a 60-second viewer cooldown, deduplication scoped by session/broadcast and role, signed anonymous cookies, 4 concurrent slots (1 reserved for the active controller), a 90-second model timeout, cancellation and a disable switch. Shared `RemoteIrisOverlay` supports questions, polling, cancellation, countdown and confirmation cards in remote workspaces and public Live. All three host settings default to off. The active controller can read live resources, run registered computations and create host-owned write proposals. `/api/v1/iris/action/confirm` rechecks the control lease and epoch before submission. `/api/v1/iris/action/cancel` discards the proposal. Admission tests with 20 concurrent viewers verified 3 viewer slots and the controller reservation. Real models, physical browsers, network latency and field telemetry with 20 viewers await validation.
- [~] **I6 Remote actions and extension testing.** Remote writes initially allow synchronous actions for exposure, gain, single capture, sequence pause/resume, stopping guiding and controlling live stacking. Confirmation credentials never return to clients or models. Replaying a `commandId` is idempotent, with HTTP 409 for conflicting content. Control epoch or owner changes invalidate old proposals, observation and cancellation. Disabling the assistant clears pending proposals. Computations, resources and actions share the same contracts and evidence assembly. Extensions use the same registry and dispatcher. Hardware tests, independent field integration, reconnect recovery and load records remain open.

## Remote observing P0–P2

See [remote client architecture](remote-client/README.md) for shared pages, host authority and platform limits, and [remote observing](REMOTE_OBSERVATORY.md) for the field test scope. Final revision `HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d` passed the third review `cr-20261221-150216-b1214b` with `completed` and `findings=[]`. [Validation order and exit criteria](remote-client/05-validation.md) record final acceptance, signing and S22 results. Signed Release APK size was 60,589,928 bytes, SHA-256 `da6878266a790a39077513d8460a246033e6206c113fbd7ea1f739d7a05a26a8`. Android emulator results were Extra 76/76, Rest 117/117, Push 31/31, Star 15/15 and 52 navigation/lifecycle cases with 51 passes, one expected skip and zero failures. Browser control and device scans passed on the S22 after installing the release.

- [~] **P0 · Host lifecycle with the screen off.** Implemented the remote foreground service, wake lock, thermal/battery/background restrictions, low-storage warnings and Samsung One UI keep-alive compatibility. Backgrounding the Activity leaves host live stacking running. Storage checks follow the actual media roots from `recordings` and `captures` to internal storage. Background restrictions and low-storage warnings appear in Settings and on the shared host status card. USB hub power and 6–8 hours in the background still need field tests.
- [~] **P1 · LAN service and shared workspace.** The host serves Compose Wasm and `/api/v1`. Remote Android and the browser share `RemoteWorkspaceNavigation`, `ObservatoryWorkspaceRouting`, five workspaces, state/action contracts and `ObservatoryWorkspaceFrame`. Local, remote and star-map target selection use `ObservatoryTargetLibraryPage`. The old `ObservatoryTargetLibraryDialog` is gone.
- [~] **P2 · Remote control, authorized APIs and computation.** The host maintains one active controller and filters read-only data. It supports authorized previews at `/api/v1/files/{id}/preview?frame=N` (valid frame indices, HTTP 400 on invalid queries), separate single-use tickets, `GET /api/v1/focus/preview` (Rust `planetary_stack`), `POST /api/v1/star-map/fov` (Rust `observatory_domain`, active controller only, same-origin JSON, 8,192-character limit, `optics.computeFov` and `optics.computeSensorAngle` with `operation:"sensorAngle"`), device settings and camera environment projections. Host Rust maps and calibrates rotator angles via JNI on local Android and host RPC on remote Android and Web. Web has no local fallback or Rust Wasm build. Controls are unavailable with older hosts lacking support.
- [~] **Protocol, reliability and viewer isolation.** Implemented protocol version 2, `minimumClientVersion` checks, capability gates, cookie sessions, explicit `POST /api/v1/control` (`claim/heartbeat/release/takeover`), a 30-second exclusive lease, in-memory instance credentials, authorization epochs, isolation across tabs sharing cookies, command idempotency (409 for different requests with one ID), viewer field filtering, guiding permissions and 60-second single-use download tickets. Shared `RemoteApi` reuses the `commandId` and body for one logical command. It retries only transient exceptions or retryable HTTP responses and rechecks session, credentials and epoch after waiting. Definitive rejection or revocation ends retries. Frames use on-demand encoding with a 5-second demand window. Visible previews renew at 2 seconds with conditional requests. `If-None-Match` reuses the ETag and 304 skips decoding. The host keeps frame numbers monotonic and discards stale frames and state on target change, clear, session or permission change. Long heartbeats, handoff and device loss need real network tests.
- [~] **P4 · Separate public Live broadcast.** Host routes `/live`, `/live?code=...`, `/api/v1/live/state` and `/api/v1/live/frame.jpg` use an independent `indigo_live` HttpOnly cookie isolated from control sessions. Activity window is 15 seconds, retention is 30 minutes, with at most 256 retained entries and 20 active viewers. Public sources `main`, `stack` and `compare` have source validation and an allowlist of status fields. Pause preserves sessions but blocks frames. Resume restores them. Code rotation and stop advance the generation and clear existing sessions. Old cookies receive 401. Host capture continues and global STOP remains available. Live supports fullscreen, red mode and authorized preview saving without controls. Host settings offer configuration, start, pause, resume, stop, code rotation and confirmation before reclaiming control. Historical Final10 (commit 21bb802e) passed 27 S22 Live end-to-end tests with 0 failures, including 20 concurrent viewers, code rotation, pause/resume, stop and cleanup (`out/parity/s22-final10.log`, not rerun here). Final Android emulator checks passed (`out/parity/mergeFinalHorizon-emulator-final-summary.txt`). Long hardware tests are tracked separately.
- [~] **Shared UI and feature access.**
  - **Capture and slew speed.** Local `CameraScreen` and remote `ObservatoryCaptureScreen` use `ObservatoryCapturePage` with platform slots only in `CapturePagePlatform`. Capture and star-map speed selection require `canSetSlewRate`. Without it, the menu is hidden but the current rate, manual jog and release-to-stop remain. Status hints cannot shift the direction pad or cancel a hold early. Release, cancellation and leaving the page stop movement. Successful commands need no extra notification.
  - **Star map and orientation.** Shared `ObservatoryStarMapScreen`, `StarMapPage`, `StarMapHud` and `StarMapFovSheet` use independent `StarMapPhoneOrientation` for client browsing only. Samples older than 1 second, dragging or switching to mount follow pause or disable it. Phone orientation cannot establish optical pointing. Unverified optical paths cannot enable mount follow. `StarMapPanelInteractionTest` isolates emulator orientation timing and `scripts/tests/star-map-interaction.test.cjs` covers stale samples and mutual exclusion. `StarMapPreferenceStore` persists only allowed keys and values to browser `localStorage`, handles failures safely and keeps preferences separate from the host site. Final validation passed strict-CSP Chromium 15/15 (`out/parity/mergeHorizon2-strict-csp.log`), WebKit smoke 2/2 (`out/parity/mergeHorizon-webkit-smoke.log`) and Android emulator tests (`out/parity/mergeFinalHorizon-emulator-final-summary.txt`).
  - **Guiding.** Local `GuideScreen` and remote `ObservatoryGuideScreen` share `GuideWorkspace`/`GuidePage`, `GuideWorkbench`, `SharedGuideImage`, `SharedGuidePlots` and `SharedGuideSettingsDialog`. Local slots provide preview/thumbnail and Rust RMS. Remote slots use host `GuideVisuals`/RMS. Viewers cannot see private markers or write actions.
  - **Sequences.** Local `SequenceScreen` and remote `ObservatorySequenceScreen` share `SequenceWorkspace`/`SequencePage`, simple editing, `SharedSequenceAdvancedEditor`, run status, confirmation, history and charts. Confirmation binds session, control epoch, revision, draft, locks and apply conditions. Changes invalidate old confirmations and every action rechecks them. Remote advanced trees require explicit application. Local file import/export and sharing stay in Android slots. Adding or editing exposures in simple remote sequences retains the pending draft and host baseline. `pendingSimpleEdit` preserves the host baseline and user draft argument order. Offline prompts indicate retention. Reconnect checks the same revision, original draft and user edits. A changed host revision or draft invalidates old edits. Shared pages map and display top-level host `autofocus` progress, sequence history and `altitudeCurve`. Missing fields on older hosts remain null, empty or unavailable. Only active controllers receive private telemetry. Reconnects and revocation clear stale progress. The read-only altitude button requires `canControl && capabilities.sequence`. The shared tree still requires `actions.enabled`. Altitude and advanced-read callbacks check request token, session, control epoch, revision, mode, coordinates and acceptable state.
  - **Equipment and settings.** Shared `ObservatoryEquipmentScreen`, `ObservatoryEquipmentSettingsPage`, `SharedMountControlScreen`, inline `MountSiteTimePanel` and host projections. Site/time supports read, apply, cancel, system Back, Escape and all capability gates without a modal dialog. The mount opens in Equipment. An explicit action opens the star-map quick panel. Rotator settings save and read back in stages, showing partial results on failure, device change, disconnect or revocation. Shared `CameraEnvironmentCard` displays and limits heaters/fans using host `camera.environment`, supported channels and maximum levels. It never fabricates channels and disallows writes without capability or in read-only mode. System USB, Bluetooth, location and notification permissions stay on the platform or host.
  - **Media and FITS.** Shared `ObservatoryMediaScreen`, `ObservatoryMediaDetailScreen`, `ObservatoryMediaDetailModels`, `ObservatoryMediaPlayer` and `MediaParityPolicy` replace `MediaFileBrowser` and `MediaBatchActions`. With active control and `files.import`, remote Android streams media from the system picker to the host with progress, cancellation, failure and page-exit cleanup. Browsers keep their picker and upload path. Non-directory JPG/JPEG/PNG/FIT/FITS files support editing. Local Android `onLocalEdit` opens editable JPGs. FTS supports host preview only. Ordinary files retain preview, download, solve and platform editing. Local Android also supports single-file sharing. FITS sequence directories appear as `scope=fits-sequence` virtual entries, hiding single-file sharing, rename, edit, download and solve. Local Android uses `AndroidMediaWorkspace`, `LocalMediaDetailAdapter` and `MediaBatchViewModel` for frame review, FITS stacking and batch share/export/trash. The remote protocol has no batch slot. Web has no editing or post-stacking slot.
  - **Rotator calibration across clients.** Shared `SensorAngleRuntime.kt`, `rememberSensorAngleUiResult`, `rememberSensorAngleAdjuster` and `StarMapPageSensorAngle` use Rust `optics.computeSensorAngle` for angle mapping, error, calibration and mechanical angle conversion. Local Android calls JNI. Remote Android and Web use `sensorAngle` on `POST /api/v1/star-map/fov`. Web has no local Rust path. Remote session, host connection or controller changes clear earlier results. Older hosts without support disable the controls.
  - **Stacking, solving, polar alignment, solar scans, Push-To and site.** `SharedStackWorkflowScreen`, `SharedPlateSolvePage`, `SharedPolarWorkflowPage`, `ObservatorySolarScanScreen`, `ObservatoryMainCameraPushToScreen`/`ObservatoryUnsupportedPushToScreen`, `ObserverSiteDialog` and `ObservatoryStarMapScreen` share pages and state. The host owns hardware, jobs, algorithms and observing site. Local Android supports phone location. Remote/Web use manual client sites without phone location. The browser has no local Rust, orientation sensors, online surveys or image cache. The host solves main-camera Push-To. Auxiliary-camera Push-To is explicitly unsupported.
- [~] **Shared scope and remaining platform code.** Shared pages cover the main observing workflows and state/action contracts. Independent code remains for the Android `ObservatoryShell`/`CameraScreen` shell, legacy remote compatibility, host drivers/endpoints/services, Android WebView/files/permissions/notifications and Web iframe/download/upload.
- [~] **Final acceptance (HEAD 8b67033f, review turn 3 passed).** At `HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`, review `cr-20261221-150216-b1214b` reported `completed`, `findings=[]` (`out/parity/mergeHorizonReview3.log`). Rust `observatory_domain` passed 62 tests (`out/parity/mergeHorizonRust.log`). `remote-shared` and `app` JVM tests passed. The signed Release build (`out/parity/final-release-build.log`) reported `BUILD SUCCESSFUL in 9m 31s` and produced `out/parity/final-release/IndigoObservatory_android_v1.2.0-build80.apk` (60,589,928 bytes, SHA-256 `da6878266a790a39077513d8460a246033e6206c113fbd7ea1f739d7a05a26a8`, Android 8 legacy certificate `bc4b…c374`, Android 9+ maintainer certificate `46a8…a3a`). The emulator app APK was 90,527,040 bytes (SHA-256 `b1090aaa08fe8048b567fbd428817b82a2007cbacb89ff049dfb688443550e67`) and instrumentation APK 6,782,435 bytes (SHA-256 `8a264f43781baf99a4e6ff9a5fc1996d4ce77463c8e7365357efb115c596bf63`). Extra 76/76, Rest 117/117, Push 31/31, Star 15/15. The 8 classes ran in separate processes for 52 navigation/lifecycle cases, with 51 passes, 1 `Assume` skip and 0 failures (`out/parity/mergeFinalHorizon-emulator-final-summary.txt`). All 71 runtime files matched in production and emulator APKs. Strict-CSP Chromium passed 15/15 and Playwright WebKit 26.0 smoke passed 2/2. S22 browser acceptance after release installation (`lastUpdateTime=2026-12-21 20:37:18`) passed (`out/parity/s22-final-browser.log`, `out/parity/s22-final-scan.log`). Mount details open in Equipment and device scans omit the `command accepted` toast. Historical Final10 evidence for 20 concurrent Live viewers belongs to an earlier commit and was not rerun. See [validation order and exit criteria](remote-client/05-validation.md).
- [ ] **Hardware and field validation.** Real cameras, mounts, guiding and solar equipment, USB hub power, safe stop and takeover after connection loss, large files on weak networks, Safari and 6–8 hours of screen-off operation.

## Planetary capture tracking

- [~] Capture supports fixed acquisition bounds, a moving recording frame and optional mount-assisted centering. Compare localization intervals, frames actually recorded, temperature rise and image quality during pulses on real captures. See [field checks](PLANET_CAPTURE_TRACKING.md#field-checks).

## Solar line scanning, first implementation (2026-11-27)

- [~] Slit drift correction supports Off, Detect only and Auto recenter. Check declination direction, backlash in both directions, residual error after correction and STOP with matching real SER footage and an OnStep mount. See [operation and troubleshooting](SOLAR_SCAN_IMPLEMENTATION.md#slit-centering).
- [~] Implemented manual SER spectral line fitting, suggested ROI, reconstruction to display PNG/linear PNG/linear FITS, bidirectional scan simulation, atomic task manifests and original-file policies (keep, seven-day trash or delete immediately), with background cleanup of expired trash. See [solar line scanning](SOLAR_SCAN_IMPLEMENTATION.md) for implementation and acceptance scope.
- [ ] Calibrate bidirectional scan rates on hardware. Use a dedicated RA motion session on a validated mount, wait for settling at each end, accelerate and decelerate off the solar disk, handle disconnects and global STOP, and log command and coordinate times. Simulation alone is insufficient.
- [~] Added the MJSol'Ex Rust submodule pinned to `2b047d9e7f87b28c0800dadeafebd94b08544552` and a cancellable JNI executor. Removed Kotlin line fitting and reconstruction. Compare output pixel by pixel with desktop processing of the same real SER and disable the BASS2000 atlas in commercial builds.
- [ ] Long-running archive recovery. Kill the process mid-save, after commit and before/after moving or deleting originals. Verify publication happens once and recovery never repeats original-file handling.

## Capture adjustments from field use (2026-11-02)

- [~] Live stacking is independent of Capture. Capture always previews camera frames. Live stacking moved out of the preview menu into Tools, and workspaces dropped their live stacking status bars. Leaving Tools pauses the session and preserves the accumulated result.
- [~] Tap a stack to enter fullscreen preview with pinch zoom, pan, rotation, double-tap reset and a separate 90° rotation button. Android Back exits fullscreen.
- [~] RGB24/RGB48 auto white balance gains are computed before the pixel loop and take effect on the same frame. FITS and JPG saves use the displayed frame with its preview white balance, stretch window and LP700 settings. Long exposures no longer save unrelated frames. The bottom left of Capture displays only successful saves and filenames for 3 seconds. Other device messages use brief notifications.
- [~] 2026-11-03. `WhiteBalanceFrameInstrumentedTest` covers same-frame white balance, and `FullscreenImageViewerInstrumentedTest` covers fullscreen preview. The saved frame is retained in one locked read to avoid mismatched geometry and metadata across frames.
- [~] 2026-11-03. Saving holds a snapshot request slot (`FrameSnapshotRequests.hold`) without waiting for another frame when one is displayed. Conflicting paths such as polar alignment solves can detect the busy slot. StateFlow exposes even short saves. Fullscreen preview has its own enlarge button and hides the device strip and bottom navigation. `StackingFullscreenViewerInstrumentedTest` and `FullscreenImageViewerInstrumentedTest` cover entry, Back and gestures.
- [~] 2026-11-03. Failures saving FITS, in-camera single JPGs or displayed-frame JPGs again post device messages shown by Toast. Fullscreen preview also hides the navigation rail on wide screens. `ObservingUiWiringTest` covers both fixes.

## Field positioning and polar alignment feedback (2026-10-28)

- [~] 2026-10-31. Reproduced and fixed an ASTAP output thread exception on cancelling an imported image solve. Polar alignment can abandon and retry a solve while keeping successful points and originals and offering a nearby retry. Removed the duplicate stop action in GoTo and Center. [Polar alignment diagnostics](POLAR_ALIGNMENT_DIAGNOSTICS.md) tracks automation, signed test APKs and field retests separately.

- [~] Centering now supports independent single exposures, task settings, blind solving the same frame, recapture, a location image and failure details. Polar alignment has continuous automatic updates, retries at the current position, monochrome preview by default, correction lines on the current image and east/west/up/down hints. [Polar alignment diagnostics](POLAR_ALIGNMENT_DIAGNOSTICS.md) separates code/regression results from device acceptance. Local builds stay at build 59. The image workflow and actual camera/mount timing await hardware testing.
- [ ] Limit continuous sampling cache growth. Temporary FITS files now accumulate frame by frame under `cacheDir/polar_align`. Add capacity and reference protection for the three samples, current adjustment frame, failure diagnostics and images being viewed. Cover long runs and cleanup after stopping.

## P0 product focus · App-wide interaction and observing workflow (2026-10-13)

Baseline reviewed at `main` / `7485d04`. Prioritize feature discovery, grouping, Back and task continuity before adding entry points. Device safety, crashes, data loss and scientific correctness can take precedence. Batch 0 baseline and Batch 1 code landed on 2026-10-14. See [WF acceptance (Chinese)](../archive/2026-10-interaction/WF_PHASE_0_1_ACCEPTANCE.md). First-use discovery, hardware and edge gesture tests remain open. Historical `[x]` items do not certify the new workflows.

All new and changed screens follow the [interaction guidelines](INTERACTION_GUIDELINES.md), beginning with [observing workflows](OBSERVING_WORKFLOW_DESIGN.md). [Coordinates and calibration](PHONE_PLATE_SOLVE_PLAN.md) and [design decisions](DESIGN_NOTES.md) constrain individual capabilities. Avoid using extra Tools pages or long instructions to compensate for confusing organization.

### Batch 0 · Shared guidelines and an end-to-end prototype

- [~] **WF-00 · P0 · Establish the interaction baseline.** Documented IG-01–IG-10, four-workspace organization and step budgets for common paths. Completed the 40-item entry/Back/state checklist and interactive offline prototype (18 DOM walkthroughs passed). First-time discovery tests with people remain open. For each entry record a single owner, prerequisites, return destination and retained state. Track design, code and hardware separately. Documentation alone does not complete the interaction changes. Acceptance UX-11/12.

### Batch 1 · P0 entry points, hierarchy and daily tasks

- [~] **WF-01 · P0 · Unify four workspaces and observing tasks.** Star Map, Capture, Media and Equipment own tasks. The 2026-10-14 user request restored a top-level Tools shortcut page. Multiple entries may share a task and its state. Preserve themes, adaptive layout and Capture as the starting page. Keep full mount control in Equipment with common controls nearby. Star Map shares search, target library, recommendations, Push-To and GOTO. Polar and pointing calibration belong to observing preparation. Media offers recent captures and processing by source type. Share target, optical path, task and source without changing a running target. Complete the path without Stellarium. Acceptance UX-01/09/10/11/12, with calibration dependencies tested in later batches.
- [~] **WF-02 · P0 · Operate devices in context.** Keep the top status strip. Tapping the filter wheel, focuser or another device opens quick controls or a targeted connection if disconnected. Continue the original task afterward. Full Equipment uses list → detail with no second navigation row for all devices. Quick controls and details share state, components and physical identity. Acceptance UX-02/05/12.
- [~] **WF-03 · P0 · One back stack.** Edge gestures, three-button Back and toolbar Back unwind the keyboard, topmost overlay, fullscreen, step and subpage in order. Remove the hard-coded return from Star Map to Mount. Only system Back at the starting root exits. Toolbar Up never exits. Follow platform Back/Up exceptions for external files. Cancelling predictive Back leaves state intact. Cover full pages, sheets, settings, players and rotation recovery. Back must preserve connections and results. Acceptance UX-03/05/10/13.
- [~] **WF-04 · P0 · Empty map areas and panels.** Separate selection from card visibility. Tapping empty sky immediately hides normal controls, cards and panels. Tap again to restore controls, keeping target and task without passing through taps or reopening cards. Distinguish internal taps, drags, zoom and edge Back. The lower-left lock pauses auto-hide and unlocking restarts the timer. Manual dismissal and STOP stay available. Acceptance UX-04/10/13, with field checks open.
- [~] **WF-12 · P0 · Common interactions and app-wide audit.** Share rules and suitable components for close/Back, edit/save, contextual device control, task summaries and recovery, empty, busy and failed states. Audit camera, EAA, post-processing, Media, Equipment and Settings against IG-01–IG-10 and record gaps by task. Migrate common paths first and move other entries incrementally. Acceptance UX-09–13.

Batch 1 delivered four workspaces, native target library, quick device sheets and list/detail, per-page return origins, independent selection and card state, recent media categories, preview/full-image Back, draft preservation on overwrite, and pause for hidden players and phone guidance. Sharing a candidate target leaves active capture naming and tasks intact. See [Batch 1 results (Chinese)](../archive/2026-10-interaction/WF_PHASE_0_1_ACCEPTANCE.md) and [remaining batches (Chinese)](../archive/2026-10-interaction/WF_REMAINING_IMPLEMENTATION.md) for real calibration, settings drafts and source integration. Missing user and hardware evidence stays open even when code exists.

2026-10-14. Work on the [remaining batches (Chinese)](../archive/2026-10-interaction/WF_REMAINING_IMPLEMENTATION.md) began. Reproduced and fixed the reported S23 Ultra camera/cooler entry crash on an emulator. The same three regressions passed. Physical-device confirmation remains open.

2026-10-16. Compact Capture removes the second top bar and duplicate live stacking entry on the right. Target and format now share one compact bottom row. The global status strip is shorter. Target, current-frame solve and LP700 preview mapping moved to the preview menu, removing duplicate global night mode, file browsing and regular offline solving entries. Current-frame solving fills in focal length, captures a temporary FITS and opens the full result. Update after automation and emulator layout checks. Small landscape screens, 200% text and real camera solving still require hardware tests.

### Batch 2 · Trustworthy coordinates, real calibration and guidance

- [~] **WF-05 · P1 · Coordinate, source and capability contracts.** Keep phone image attitude, telescope axis, mount model readback, target coordinates and current estimate distinct. Record epoch/units, exposure midpoint, physical lens/path identity, intrinsics/crop/parity, relationship version, quality and age. Model mount reads, GOTO, SYNC, tracking and observable axis motion separately. Avoid fixed L1–L5 progression and never count immediate post-SYNC readback as independent evidence. Test source changes, clock/epoch, wrong roles and model changes.
- [~] **WF-06 · P1 · Calibrate the pointing camera against the telescope.** Requires WF-05. Real sampling, non-coaxial relations and independent verification exist. The 2026-10-14 addition merges phone lens and auxiliary (guide) camera into one task. Reference options are a bright star centered in the eyepiece or the main camera, both usable without a mount. Distinguish fixed, adjustable then locked and unsecured mounting. Optional alignment shows the measured paired angular offset and optical coordinate components. Adjustment invalidates the relationship. Coarse samples never train calibration. Fixed non-coaxial rigs can sample directly. Unsecured rigs cannot save relationships. Report camera → telescope, mounting, axis-only or including roll, and independent error. Invalidate affected records after movement, lens, device or optical path changes. Preserve valid results on failure and retain mirror hand–eye constraints. See [calibration design and PC-01–09](POINTING_CAMERA_CALIBRATION_DESIGN.md). Acceptance UX-06/08. Record integration and field evidence separately.
- [~] **WF-07 · P1 · Verify arrival after every push.** Requires WF-05/06. Integrate full attitude and relative propagation into one session. Correct spherical separation and handle slow pushes, fine movements, timed retries after settling, movement during exposure, stale asynchronous results and backoff. Earlier solves or IMU predictions cannot replace independent verification after movement. Tolerance includes FOV and total error. A stationary Dobsonian still updates time and celestial direction. Acceptance UX-07 plus slow/small-motion state regressions.
- [~] **WF-09 · P1 · Match FOV to pointing source.** Requires WF-05/06 and joins WF-07. Preserve independent main/guide configurations and position angles. Use a valid path estimate with source and age for the current frame. Without one, show only a clearly labeled framing preview. Phone center, mount readback and telescope direction are distinct. Anchor the target frame to target coordinates. Without a target label it as framing. Acceptance UX-08.

2026-10-14. The unified page/task now covers physical phone lenses, auxiliary devices, eyepiece/main references, three bracket states, actual coarse measurements, independent verification and saving. Advanced and coordinate details start collapsed. Push-To uses the saved source/lens and never substitutes an unavailable selected lens automatically. PC-01–07 passed their automated checks (986 JVM tests, 44 emulator passes and one mode-based skip). [Calibration records](POINTING_CAMERA_CALIBRATION_DESIGN.md) contain test, standard APK and PR evidence. PC-09 night/hardware acceptance remains separate.

### Batch 3 · Motor assistance and full acceptance

- [~] **WF-08 · P1 · Integrate reference camera, GOTO, SYNC and axis readings.** Requires WF-05/06/07. Reuse precision centering and `MountMotionRunner`, choose the reference path correctly and coordinate acquisition ownership. Handle read-only, GOTO without SYNC, SYNC-capable and observable manual axis motion combinations. Explain automatic motion and writeback before sampling and allow STOP. Check actual protocol support for auxiliary encoders on mounts such as AZ-EQ6 rather than inferring it from model names. Isolate old axis deltas on SYNC/zero changes. Verify writeback optically and independently. A single sync does not establish global alignment. Acceptance UX-05/06/10.
- [~] **WF-10 · P2 · Real imagery and resource baseline.** Follow the solving plan for persistent wide-field indices, on-demand loading, device compatibility, power and concurrent capture. Start recording real captures without waiting for index optimization. Record ≥30 independent WCS references, false solves, telescope verification residuals, P95 latency, power by state, temperature and impact on capture/guiding. Test screen-off voice and low-power wake separately. Make no unverified accuracy or battery claims.
- [ ] **WF-11 · P0 · Interaction acceptance in each batch and end-to-end first use.** Check UX-01–UX-13 by batch. Start with independent discovery, control, Back and result retrieval. UX-06–08 must await real calibration dependencies. At least two newcomers outside development should find Push-To, accessories, calibration and media without directions, then complete visual or EAA workflows as features become available. Record first entry, taps, detours, accidental exits, state loss and requests for help. Separate automation, prototypes and physical-device evidence. Avoid general success-rate claims from small samples.

Order of work is WF-00 → WF-03/04 and WF-02 shortcuts → WF-01/12 grouping and app-wide checks. WF-11 contributes to completion decisions every batch. Then WF-05 → WF-06 → WF-07/09 → WF-08, with WF-10 continuing independently. Fix Back and device controls while phone algorithms mature. Never show artificial calibration results to ship an entry point.

## Camera color and SER CFA (2026-10-14)

- [x] Visible light no longer defaults to LP700. Large-image downsampling and software binning preserve CFA phase. Preview/MP4 use explicit bit depth and alignment. One-shot AWB applies to the same frame. See [color fixes](CAMERA_COLOR_AND_SER_CFA.md).
- [x] SER/PSER post-processing allows Auto, monochrome, RGGB, BGGR, GRBG and GBRG. Keep DDFAPD/VNG/bilinear. Update rereads, reanalysis, export provenance and effective calibration pattern compatibility together while preserving original input.
- [ ] Retest AE676C using the same color chart, light, exposure/gain/HCG and white balance. Synthetic emulator samples cannot replace physical color calibration.
- [ ] 2026-10-15. The Galactic center looks redder with LP700 than on desktop. Obtain the same raw FITS, desktop formula/settings and reference image for a real-image regression. See [color fixes](CAMERA_COLOR_AND_SER_CFA.md) for processing paths and evidence gaps. Verify credit and homepage link changes separately. Keep color matrix and white balance unchanged.

## Editing single images in the album (2026-10-25)

- [~] The solve page can select photos, stacks and individual FITS sequence frames in the app. The album list shares single files. The viewer shares originals or displayed PNG previews. Added regressions for picker cancellation, state restoration, Back from solving and read-only URI grants. Android execution and third-party receiving apps await device acceptance. See [album editing](ALBUM_IMAGE_EDITING.md).
- [~] The viewer supports LP700, auto/manual white balance, EV, black/white levels and gamma curves. Save a full-resolution copy as JPG/PNG/FIT (16-bit PNG/FIT in this workspace) with three RGB planes for color Bayer/RGB. Includes original protection, processing records, viewing after save, unsaved changes prompts and rotation continuity. Released v1.0.9 / build 50 predates the 16-bit work. See [album editing](ALBUM_IMAGE_EDITING.md) for compilation and automation. Hardware acceptance and release are pending.
- [~] Added zoom and 1:1 pixels, before/after comparison, RGB display histograms and highlight hints, per-gesture undo/redo, saved recipes restored from originals, related media groups, multiselect ZIP export and system sharing. Parameter files move to trash with the image and restore to the original location. See [album editing](ALBUM_IMAGE_EDITING.md) for tests and limitations. Region reads, 16-bit working buffers and streaming PNG/FIT exports are in place. Device gestures, rotation, system save/share and peak memory await testing.

## Deep-sky and planetary stacking

- [x] 2026-10-25. Final PNGs encode in strips at 16 bits per channel. Stage complete FITS/PNG/JSON before publishing and roll back on failure or cancellation. Result cards and album stack previews open the linear FITS for editing. Regressions cover code-value precision, incomplete output, conflicts, cancellation and source resolution. Device peak memory, touch and real output have separate acceptance. See [album editing](ALBUM_IMAGE_EDITING.md).
- [x] 2026-10-14 additions and automated acceptance. Live and post-stacking each have planetary and deep-sky tabs. Media import is separate from post-stacking. Capture’s overflow menu allows explicit CFA application. Also delivered landscape layout, simulated landscape/compass browsing, unified hiding, protection during More-panel actions and removal of duplicate night mode. See [update notes](STACKING_AND_SKY_INTERACTION_UPDATE.md) for builds, regressions and the test APK. Field acceptance was deferred by request and is outside this item.
- 2026-10-14 follow-up. Compared entries with v1.0.7. Restored the Tools tab/page as requested and kept solving and D20/D50 offline catalog paths inside the workspace. See [release entry audit](FEATURE_ENTRY_AUDIT.md). The same fix delivered immediate hide on blank sky, the lock and compact red site button. Missing field evidence remains open.

- [x] Beginner media library, direct viewing after save, one-time EAA auto stretch, large-image viewing, capture pause and return to workspace. See `docs/STACKING_USABILITY.md`.
- [ ] Have actual beginners connect, focus, observe with EAA, save and retrieve results.

- [x] Deep-sky live stacking and planetary post-processing implemented and APK checked. 599 JVM and 6 Android tests passed. Standard ARM64 APK generated. Hardware and real captures are separate. See `docs/STACKING_IMPLEMENTATION.md`.
- [x] Linear high-bit-depth reads, Bayer/ROI phase, SER/PSER/RGB and large-file offsets, independent floating-point FITS readback.
- [x] Star translation/rotation, per-pixel weights and online outlier rejection. Planetary quality analysis, global/multipoint alignment and seam/double-edge tests.
- [x] Three reversible processing states, background masking and gradient model, reproducible parameters and end-to-end synthesis tests with real files.
- [ ] Long device runs. Record model, actual resolution/FPS, Java/native peak memory, queue drops while recording, USB reconnects and temperature rise.
- [ ] Real captures. Test alt-az field rotation, clouds/trails, faint nebulae and galaxy outskirts, and seeing sequences for Jupiter, Saturn’s rings and the Moon.
- [x] Optional BIAS/DARK/FLAT library, sensor-domain calibration and three-step capture guide. Build masters from SER/PSER, check compatibility, clean up cancellation, persist and retain export provenance. See `docs/STACKING_CALIBRATION.md`.
- [x] Default automatic GC, manual DBE samples, magnified point adjustment, protection boxes and reproducible recipes. Keep dark/red themes and layered entry points.
- [ ] Import/export FITS masters, dark flats, bad-pixel masks and robust master combination. Current masters use a memory-bounded arithmetic mean.
- [ ] Support industrial software long-exposure composites with complete exposure provenance. Live stacking currently rejects synthesized exposures beyond hardware limits.
- [ ] Drizzle, planetary derotation, advanced deconvolution, batch scheduling and more video formats.

## WandererAstro / Oasis accessories

- [~] WandererRotator Mini / Lite V1 / Lite V2 USB-serial code landed. Hardware acceptance is open. See `docs/wanderer-support-plan.md`.
- [ ] WandererCover V3 / V4-EC / V4 Pro-EC cover and flat-panel support.
- [ ] Wanderer Snowflake filter wheel serial protocol adapter.
- [ ] WandererBox Plus V3 / Pro V3 power, USB, PWM and environment controller.
- [~] Oasis USB HID. Second-generation Rose focuser passed on hardware. First-generation focuser and two filter wheels await testing. See `docs/OASIS_ACCESSORY_INTEGRATION_PLAN.md`.

> Follow the interaction batches above. Other priorities reflect risk and benefit. Schedule them around dependencies.
>
> `[ ]` planned, `[~]` in progress, `[x]` complete, `[-]` deferred.

## Decisions

Next product priorities are listed below. Device safety, crashes, data loss and scientific correctness fixes may come first.

| Order | Item | Decision or notes |
|---:|---|---|
| 1 | WF-00 | Guidelines, entry inventory and prototype exist. First-use discovery tests remain open. |
| 2 | WF-03/04, WF-02 | Code landed. Complete emulator/device and gesture checks per acceptance records. |
| 3 | WF-01/12 | Four workspaces, targets and media integrated. Continue complex editor and field interaction tests. |
| 4 | WF-05 → WF-06/07/09 → WF-08 | Add real calibration and motor assistance under existing guidelines without separate entries. |
| Ongoing | WF-11, WF-10 | Check interaction each batch, collect real imagery/performance separately and test with beginners before the final version. |

---


## P0 · Device safety and connection reliability

### [x] 1. Cancellable mount tasks and safe stop

**Affected modules**

- `MountMotionRunner` manages the motion lifecycle.
- `CameraViewModel` handles GOTO, home, fixed-distance RA, manual motion and disconnection.
- `Lx200MountController` implements protocol-level all-axis stop.
- `CameraScreen` hosts global STOP.

**Completed**

- Structured `MountMotionState` allows only one active motion at a time.
- Star-map GOTO, home, fixed-distance RA and manual motion share one runner.
- User stop cancels the local task first and immediately sends an all-axis stop in a non-cancellable context.
- Motion errors trigger an all-axis stop attempt. Normal completion sends no spurious stop.
- Disconnect stops active motion first. App teardown attempts to stop before closing the transport.
- A prominent global STOP and STOPPING state remain on every page during GOTO, home and fixed-distance RA. Manual direction keys omit global STOP to prevent an overlay interrupting touch.
- Conflicting motions are rejected. Releasing a direction key cannot inadvertently stop a GOTO after a rejected request.
- Star-map GOTO polls coordinates and uses spherical angular separation. It finishes after two consecutive readings within 0.05°.
- Homing checks coordinate stability. GOTO and home time out after 5 minutes.

**Acceptance results**

- [x] Fixed-distance motion stops immediately and never changes to “complete” afterward.
- [x] STOP is available throughout star-map GOTO and home.
- [x] STOP stays visible across pages during GOTO, home and fixed-distance moves. Manual controls omit global STOP.
- [x] Disconnect cancels active motion and sends stop.
- [x] Cancellation and exception paths make one best-effort all-axis stop attempt.
- [x] Conflicting motion commands cannot run concurrently.
- [x] Automated tests cover stop, exceptions, concurrent rejection and normal completion.
- [ ] Validate GOTO tolerance and stop response on real OnStep, iOptron and SkyWatcher mounts.
- [x] Hardware checks confirmed global STOP responds across pages and above WebView.

**Risk and cost.** Implementation complete. Multiple protocols still need hardware checks.

---

### [x] 2. OnStep Bluetooth timeout and RFCOMM fallback

**Affected modules**

- `Lx200MountController.connectBluetooth()`
- Bluetooth transport adapter
- Mount connection status UI

**Original state**

- Only `createRfcommSocketToServiceRecord(SPP_UUID)` was used.
- `BluetoothSocket.connect()` had no explicit, user-visible application timeout.
- Some HC-05, HC-06 or OnStep Bluetooth modules may require insecure RFCOMM.
- There was no cancellation or stage-by-stage status during connection.

**Proposal**

- Set a 10–15 second timeout.
- Try `createInsecureRfcommSocketToServiceRecord()` after the first failure.
- Evaluate reflection for RFCOMM channel 1 only if specific hardware requires it. Avoid reflection by default.
- Close the connecting socket on cancellation or timeout.
- Distinguish standard connection, retry in compatibility mode, cancellation and timeout in the UI.
- Log connection stages and failure causes while limiting data collection and protecting sensitive device information.

**Acceptance criteria**

- [x] Unresponsive devices cannot leave the UI stuck indefinitely.
- [x] Users can cancel a connection attempt.
- [x] Standard RFCOMM failure can automatically fall back to insecure RFCOMM.
- [x] Success, timeout, permission denial, Bluetooth off and unpaired devices have distinct messages.
- [ ] Verify connection and coordinate readback on at least one real OnStep Bluetooth module.

**Dependency.** Design alongside cancellable mount tasks.

**Risk and cost.** Medium.

---

### [x] 3. Deterministic device cleanup on app teardown

**Affected modules**

- `CameraViewModel.onCleared()`
- Camera, mount, guiding and accessory managers/controllers

**Original problem**

- `onCleared()` launched asynchronous disconnects in a soon-to-be-cancelled `viewModelScope`, so completion was uncertain.
- Explicit jobs, writers and device connections had no shared shutdown order.

**Completed**

- Cancel all ViewModel children and explicitly retained background jobs together.
- Finish recording threads synchronously and close SER, PSER and MP4 writers.
- Unregister receivers and close all managers, controllers and transports synchronously.
- Use one ordered, idempotent cleanup routine that isolates exceptions.

**Acceptance results**

- [x] Teardown cancels all child tasks and explicit Jobs.
- [x] Recording threads finish and writers close synchronously.
- [x] Camera, guide camera, accessory and mount transports close synchronously.
- [x] Repeated cleanup avoids double releases. One failure cannot block later steps.
- [x] Automation covers order, exception isolation and idempotency.
- [ ] Verify reconnection after Activity recreation on real devices.

**Implementation notes**

- Cancel mount-specific tasks, stop immediately and close the mount transport → cancel remaining ViewModel children and explicit Jobs → unregister owned receivers → finish recording threads and close writers → close camera, guide camera and accessories.
- `Lx200MountController.close()` ends the lifecycle synchronously and idempotently, independently of `viewModelScope`. Normal disconnection still uses suspending `disconnect()`.
- Teardown no longer starts MP4 gallery copies in a scope about to be cancelled. Original recordings stay in the app directory.
- The controller owns pending TCP, USB and Bluetooth connections from creation. Teardown can close the underlying resources to unblock them.

**Risk and cost.** Complete. Activity recreation and vendor SDK reconnection need hardware checks.

---

## P1 · Android compatibility and star-map experience

### [ ] 4. Upgrade `targetSdk` in stages

**Affected modules**

- `app/build.gradle.kts`
- Android manifest and runtime permissions
- Vendor camera SDKs, file storage, WebView and Bluetooth

**Baseline**

- `compileSdk = 34` and `targetSdk = 28`.
- Lint disables `ExpiredTargetSdkVersion`.
- Bluetooth, storage, notifications, WebView and background behavior on modern Android differ substantially from API 28.

**Proposal**

- Plan migrations by behavior change at API 29, 31, 33 and 34/35 before increasing the version.
- Prioritize scoped storage, Nearby Devices permissions, USB, WebView, foreground/background transitions and vendor native SDKs.
- Remove obsolete permissions and lint exemptions.
- Build a hardware/emulator compatibility matrix for Android 12–15.

**Acceptance criteria**

- [ ] Target API meets current requirements for the intended distribution channel.
- [ ] Smoke-test cameras, mounts, file saving and star map on Android 12, 13, 14 and 15.
- [ ] Re-enable `ExpiredTargetSdkVersion`.
- [ ] Provide clear recovery instructions after denial or “Don’t ask again.”
- [ ] Retain support for the Android baseline required by `minSdk`.

**Risk and cost.** Medium to high. Third-party camera SDKs need close testing.

---

### [x] 5. Auto-hide star-map overlays and make them more compact

This records the original auto-hide work. Later WF-03/04 added dismissal on empty-sky taps, target-card visibility and layered Back, with automated regressions in two build variants. Field acceptance remains open. See [remaining batches (Chinese)](../archive/2026-10-interaction/WF_REMAINING_IMPLEMENTATION.md). This `[x]` applies only to the original scope.

**Affected modules**

- `StarMapScreen`
- Stellarium WebView overlays

**Completed**

- The target card initially shows the name and GOTO. Tap the name for coordinates and connection hints.
- Atmosphere and overlay lock moved to the upper-right settings menu.
- When Ready, nonessential overlays fade after roughly 4 seconds of inactivity. Tap empty sky to hide immediately and again to restore. Selecting a target brings them back.
- Back retains an accessible name. WF-03/04 integrate navigation and restoration with the shared shell and panel dismissal rules. The WF ledger tracks field status.
- The lower-left lock pins controls or resumes auto-hide. Manual blank-sky dismissal remains available and the lock setting survives restoration.

**Acceptance results**

- [x] Nonessential controls auto-hide without a target.
- [x] A selected target defaults to one compact row (name + GOTO).
- [x] Tapping the map restores hidden overlays.
- [ ] Check overlap and clipping at multiple landscape resolutions on hardware.
- [x] Back, Settings and GOTO have accessible names.

**Risk and cost.** Low to medium. Verify multiple resolutions on physical devices.

---

### [x] 6. Star-map WebView load failure, timeout and crash recovery

**Affected modules**

- `StarMapScreen`
- `StarMapLoadRules`
- Stellarium asset loader

**Completed**

- Handle main-frame `onReceivedError()`, HTTP errors and `onRenderProcessGone()`.
- After a 45-second engine startup timeout, enter a retryable error state.
- The error card offers “Reload star map.” Destroy the old WebView/JS bridge and advance the session before retrying.
- Extracted `StarMapLoadRules` for ready/failure/timeout transitions and added unit tests.
- Late failures cannot overwrite Ready.

**Acceptance results**

- [x] Missing or corrupt resources and load timeouts produce understandable errors and a retry action.
- [x] Users can retry in place without restarting the app.
- [x] A renderer crash enters a reloadable error state.
- [x] Retry rebuilds WebView with a session key to avoid duplicate bridges.
- [x] Unit tests cover success, failure and timeout transitions.
- [ ] Verify actual missing-resource and timeout messages on hardware.

**Risk and cost.** Medium. Confirm WebView and resource paths on devices.

---

### [x] 6b. Closed-loop GoTo and Center on the star map (solve → sync → GOTO again)

**Affected modules**

- `MountModule.startPrecisionGoto` / `PrecisionGotoMath`
- `CameraViewModel.captureAndSolveForPrecisionGoto`
- Star-map GoTo and Center button and progress text

**Completed**

- Select a target and start GoTo and Center. GOTO → wait for a frame and capture → solve with ASTAP → center the map on the solution → if outside tolerance, sync (or apply a corrective SkyWatcher GOTO) → point again. Up to 5 rounds.
- Target, solve, sync and map center use JNOW. Precess ASTAP J2000 results before comparison.
- Default stop tolerance is **6′**, adjustable in star-map observing tools (`star_map_precision_tolerance_arcmin`, 1′–30′). A successful round still writes the solved position if sync is supported.
- Visual Sync and single GOTO remain available. Center Field / Center on Mount moved into expanded details. The default row shows target name, GoTo and Center and GOTO.

**Acceptance criteria**

- [x] Unit tests cover angular separation, correction, JNOW/J2000 mixing and the 6′ default.
- [ ] Real OnStep/iOptron hardware converges to the configured tolerance.
- [ ] SkyWatcher correction works without sync.
- [ ] Missing camera or D50 catalog produces clear guidance.

**Risk and cost.** Requires exposure, catalog and focal-length guidance. Long exposures must wait for a fresh frame.

---

### [~] 6c. Show camera and eyepiece field of view on the map

**Affected modules**

- `StarMapScreen` field settings
- Stellarium `MercStarMap` / `fov-current` / `fov-target`
- Camera focal length, pixel size and ROI, eyepiece focal length and field angle

**Completed (initial version and M1a dual paths)**

- Follow Mount defaults to off. Dragging pauses follow. Re-enable it or choose Center on Mount as needed. Removed the screen-center crosshair.
- Main and guide optics have separate configurations. The yellow dashed outline anchors to the selected target’s sky coordinates or frames the screen center without a target. WF-09 connects the current frame and follow to a valid optical source on that path. Mount readback remains diagnostic and cannot substitute for the telescope axis. See the remaining-batches record for validation.
- Switch paths in the observing tools panel. The FOV settings header independently selects the path to edit, so the secondary path can be edited without changing the display.
- Assign a connected camera to either path. Legacy `star_map_*` keys migrate to the main path. The guide path displays by default.
- FOV settings write plate-solving focal length only for a guide path configured as a camera. See `docs/DESIGN_NOTES.md` and the [`docs/STAR_MAP_DUAL_FOV_PLAN.md`](STAR_MAP_DUAL_FOV_PLAN.md).

**Pending**

- Eyepiece preset library.
- WF-09 distinction between trusted current frame and composition, plus main, auxiliary and phone calibration integration.

**Acceptance criteria**

- [x] Follow mount pointing on demand. Off by default and paused by dragging.
- [x] Eyepiece mode displays a circle from the entered field angle.
- [x] Camera mode displays a rectangle from angular width and height.
- [x] Estimate FOV automatically from connected camera and focal length (enter missing focal length manually).
- [x] Main/guide paths are independent and only one displays at a time.
- [x] Without follow, anchor the current frame to mount sky coordinates. Project the target frame on the selected object or use center framing without a target.

**Risk and cost.** Low. Automatic estimates require vendor-reported `pixelSizeUm` and user-supplied focal length.

---

### [x] 13. Star-map direction pad and finer slew rates

**Affected modules**

- `StarMapScreen` overlays
- `MountModule` / `CameraViewModel` manual motion and stop
- `MountSlewRate` and protocol adapters (OnStep/LX200, iOptron, SkyWatcher)
- Existing `MountControlScreen` / `ControlPanel` rate selection

**Completed**

- A lower-left direction button stays gray and disabled without a mount. Once connected it opens a compact pad.
- North/south/east/west (hold to move, release to stop) and Stop use `MountMotionRunner` manual motion.
- Overlays stay visible while the pad is open. Disconnect closes it.
- `MountSlewRate` supports ten OnStep rates `:R0#`…`:R9#` (0.25×…Max). Guiding still uses 1× (formerly `:RG#`).
- iOptron maps to `:SR1#`…`:SR9#` and SkyWatcher to fixed-rate 0…9. Legacy Guide/Center/Move/Slew preferences can migrate.
- Star map, mount page and camera control panel share `mountSlewRate`. Rate chips scroll horizontally.

**Acceptance results**

- [x] The direction button is disabled without a mount and opens the pad when connected.
- [x] The pad supports north/south/east/west and Stop with the manual conflict checks from item 1.
- [x] Ten OnStep `0.25×…Max` rates have explicit iOptron/SkyWatcher mappings.
- [x] Rate selection stays synchronized across star map, mount and camera panel.
- [x] Direction and rate controls have accessible names. `MountSlewRate` has unit tests.
- [ ] Check each speed with a real OnStep and verify small landscape layouts.

**Risk and cost.** Code complete. Hardware checks remain for cross-protocol motion feel and small screens.

---

### [x] 14b. Move serial-number-locked builds into this repository

**Completed**

- Ported the Android-only version of merc `BuildLocked.ps1` as `BuildLocked.ps1`.
- Temporarily write hashes into `License.kt` → `assembleDebug` → output `bin/Installer/IndigoObservatory_<SN>_android.apk` → restore source.
- Added usage to `AGENTS.md`. The industrial camera path keeps `License.checkSerial`.

**Acceptance criteria**

- [x] Development defaults to unlocked `arrayOf()`.
- [ ] Build with a real Daheng serial number and verify unauthorized serials cannot open the camera.

---

### [~] 14. Match NINA TPPA for three-point polar alignment (field acceptance pending)

2026-10-25 field feedback. Fixed FOV validation before the actual frame dimensions were known, Stop failing to cancel the workflow and sampling continuing after axis motion timed out. Added per-point stages, failure explanations, originals/thumbnails, full ASTAP logs, single-point retries and recovery plans. See [three-point diagnostics](POLAR_ALIGNMENT_DIAGNOSTICS.md) for code and tests. Existing field logs confirm only USB reconnection and Player One capture errors. The new build must record the specific cause and pixel evidence. Full hardware acceptance remains open.

2026-10-25 interaction update. Added a persistent sample image with in-page fullscreen zoom, exposure in seconds passed through to the SDK, independent test capture and a main area showing failure category, star count and raw summary. Exposure and primary action precede advanced settings. The same diagnostics document records full-page regression and candidate build validation. Real camera and sky tests remain open.

2026-10-25 results update. After three points, project the azimuth/altitude adjustment parallelogram and target onto the image and show total error and components prominently. Bind WCS to each image. Continuous adjustment updates residuals while retaining the last valid result. The primary action opens continuous adjustment directly, followed by details and sample history. See the same diagnostics for math and end-to-end success tests. Field acceptance remains open.

**Affected modules**

- New `astro` package with `AstroTime`, `Precession`, `Nutation`, `Refraction`, `CoordinateTransform` and `AstroMath`
- `polar` with `PolarAlignmentCalculator` (rewritten as `PolarErrorDetermination`), `PolarVector3` and `ContinuousPolarErrorEstimator`
- `astrometry` with `FitsHeaderReader` (exposure midpoint) and `FitsWcsParser`
- `recording/FITSWriter` sets `DATE-OBS` to exposure start
- `PolarAlignmentScreen` workflow and results

**Completed**

- Implemented forward and inverse apparent position reduction from ICRS/J2000 → precession/nutation (IAU 2006/1980) → annual and diurnal aberration → GAST → horizontal coordinates → refraction.
  Previously ASTAP J2000 results were treated as apparent positions of date, introducing systematic errors up to tens of arcseconds.
- Ported SOFA `iauRefco` and the Green model for refraction with pressure, temperature, humidity and wavelength. Use standard atmospheric pressure for the altitude fallback.
- `PolarErrorDetermination` matches NINA with true/refracted pole references, warnings for too little declination span, large initial error,
  adjustment fields near due east/west, and correction target coordinates.
- Ported `ContinuousPolarErrorEstimator` with damped Gauss–Newton residual estimation. During adjustment the reading tracks the actual error without mirrored amplification.
- Matched the workflow. Manual mode awaits confirmation before each next shot. Automatic mode waits for mount motion to finish. Warn on insufficient movement, wait for settling
  and finish automatically after two consecutive readings within tolerance.
- Derive the exposure midpoint from FITS `DATE-OBS` and `EXPOSURE`. Previously manually loaded images used open time, adding 15 arcseconds of error per second.
- Unit tests. `CoordinateTransformTest` compares with ERFA `atco13`/`atoc13` within 1 arcsecond.
  `PolarErrorDeterminationTest` uses NINA’s Astropy values. `ContinuousPolarErrorEstimatorTest` reproduces NINA regressions in both hemispheres.

**Acceptance results**

- [x] Transformations match ERFA within 1 arcsecond for true and refracted pole modes.
- [x] Three-point solutions agree with NINA/Astropy regardless of sample order.
- [x] Live residuals converge within 0.1 arcsecond in both hemispheres. Readings decrease as alignment improves.
- [x] FITS headers provide exposure time, removing time error from manually loaded historical images.
- [ ] Test automatic/manual modes, continuous correction and automatic tolerance completion end to end on hardware.

**Risk and cost.** Code and tests complete. Check actual exposure, mount rotation and solve latency on hardware.

---

### [x] 15. Track the libusb Android FD patch and expose guiding minimum movement

**Completed**

- Exported Android FD changes to the submodule’s `linux_usbfs.c` as `patches/libusb-android-fd.patch`.
- `Build.ps1` / `BuildLocked.ps1` / Gradle `applyLibusbAndroidFdPatch` apply it idempotently before native compilation. Documented in `AGENTS.md`.
- Reduced the guiding minimum movement slider maximum from 5 px to 1 px with a persisted default of 0.15 px. Localized algorithm names.
- Changed hysteresis retention from 0.25 to 0.10, closer to PHD2.

**Acceptance results**

- [x] `Apply-LibusbAndroidFdPatch.ps1` applies on a clean submodule and skips repeat runs.
- [x] Minimum movement ranges from 0.05–1.00 px in the UI.
- [x] Guiding unit tests pass.

---

### [~] 16. Improve guiding algorithms and closed-loop control to match common PHD2 features

The baseline loop runs calibration matrix → projected error → deadband → filtering → pulse. Verify field behavior per device. Item 15 fixed MinMove range and hysteresis. This item covers the next algorithms and UX. On 2026-10-25 the scope grew to include cancellation, cleanup on physical stop, frame freshness, star quality gating and OnStep controller-timed pulses. See [OnStep USB guiding validation (Chinese)](../archive/2026-10-regressions/GUIDING_FIELD_TEST.md).

**Affected modules**

- `guide/GuideModule` for filtering, matching, centroiding and quality
- `CameraViewModel` guiding loop for pulse gating, calibration and historical RMS
- `GuideScreen` for settings groups and status

**Separate branch work on 2026-10-25**

2026-10-26 update. `return@Column` with no stars on wide screens caused a Compose group mismatch. A forced wide-screen test reproduced the crash. After the fix, 1,166 JVM and 16 Android regressions passed and signed build 54 was generated. The branch started from main build 53. Hardware retesting remains open. See [guiding workspace](GUIDING_WORKBENCH.md#wide-screen-entry-crash-fix-2026-10-26).

`codex/guiding-phd2` added adaptive step fitting over at least 7 steps / 15 px, backlash clearing and return measurement, and optional DEC reversal compensation. Exposure can start/stop. Parameter writes serialize with stop requests. Camera bit depth and readout mode appear in split settings. Four actions sit at the top. Image and markers share transforms. The workspace shows star cutouts, energy distribution/HFR, error and correction plots and scatter over fixed windows of 50/100/200 points. Effective focal length and pixel size drive arcsecond display. See [guiding workspace](GUIDING_WORKBENCH.md) for scope. Code merged into main. Hardware acceptance remains open. Replaying real IMX585 FITS also fixed missed saturation inside the measurement aperture, clipped stars, false CFA background detections and HFR bias. Tests share production correction policies with raw crops and closed-loop regressions for four algorithms. See [replay evidence (Chinese)](../validation/guiding-imx585/README.md).

**Under evaluation or implementation**

- [x] **Independent RA/DEC MinMove.** Since 2026-10-27, each axis persists algorithm, deadband, strength and filter settings separately. See [alignment records](GUIDING_PHD2_ALIGNMENT.md) for the pinned PHD2 source, calibration/exposure exclusion and seven algorithms. Field tests are separate.
- [~] **Declination backlash compensation.** Track DEC command direction and limit optional compensation to measured backlash. Mechanical overshoot, directional asymmetry and the cap need field tests.
- [~] **Star quality gating.** On 2026-10-27 aligned annular background, flux centroid/SNR, HFD, on-demand Bayer luminance reconstruction and 45-second primary star flux history with PHD2. Outlier frames preserve the accepted position and filter model. [82 star references (Chinese)](../validation/guiding-color/README.md) and [1,786 flux references and profile optimization (Chinese)](../validation/guiding-quality/README.md) cover numerical behavior. Continue verifying distance recovery, oscillation and field thresholds.
- [~] **Guiding ROI / local centroid.** Measure selected stars independently. Conservative RAW prefiltering and local reconstruction reduce full-frame QLR work. Persistent local tracking, the default 15 px search region and reacquisition remain open.
- [ ] **Exposure and gain suggestions.** Recommend longer/shorter exposure from star SNR. Short exposures are dominated by sampling noise and long exposures lag wind disturbances.
- [~] **Robust calibration.** Bind to actual captured frames, wait for a full new exposure after motion, check normalized axis angles and handle cancellation and lost connections. Added multistep forward fitting, return backlash assessment and return convergence checks. Save/restore, rotation awareness and field validation remain open.
- [x] **Adjustable filters.** On 2026-10-27 replaced simplified filters with upstream Hysteresis coefficient, Lowpass slope weight, ResistSwitch fast reversal, Z-filter exposure factor and PPEC prediction weight/period/automatic period estimation.
- [~] **Arcsecond display.** Convert curves, scatter, RMS and HFR to arcseconds when guide focal length and pixel size are valid. Otherwise use px. Check optical scale in the field.
- [x] **Synthetic regressions.** On 2026-10-27 compiled upstream C++ for 196 per-sample reference values. Regressions include native PPEC periodic replay, natural drift calibration and all seven algorithms in IMX585 closed-loop tests.

**Acceptance criteria after implementation**

- [x] Set and persist RA/DEC MinMove independently.
- [ ] DEC reversals avoid obvious overshoot on mounts with backlash.
- [ ] Low-quality frames issue no pulses and logs/status report skips.
- [ ] After lock, CPU/time drops noticeably or at least avoids linear degradation with full frame size.
- [x] Algorithm regressions run without hardware.

**Risk and cost.** Medium. Backlash and quality gates need hardware tests. ROI offers a small initial change with clear benefits.

---

### [~] 17. Phone plate-solving pointing system (StarSense Explorer reference)

**Plan.** [Phone, telescope and mount pointing and calibration](PHONE_PLATE_SOLVE_PLAN.md) retains M0–M8 status mapping. WF-05–10 now track implementation.

**Progress.** Camera2, short-exposure bursts, local wide-field solving, persistent bucketed indices, full attitude and mirror hand–eye, real phone/main and auxiliary/main relationships and independent arrival verification after settling are implemented. Continue integrating regressions and measuring actual resource limits. At least 30 independent real WCS captures, hardware concurrency/power and two beginner acceptance runs are missing. Access moved to Star Map and observing preparation. See [remaining batches (Chinese)](../archive/2026-10-interaction/WF_REMAINING_IMPLEMENTATION.md).

**Intended paths.** Center a bright star for eyepiece + fixed phone. Use dual solves for main camera + phone. A finder camera needs a relationship to the telescope. Add mount capabilities separately for reading, GOTO, SYNC and relative axis motion. A phone need not be coaxial but must retain its calibrated mounting relationship during use.

**Key corrections.** Phone center and telescope axis are distinct. Mount readback does not establish optical truth. Single-point SYNC cannot establish polar alignment or global automatic alignment. Choose sources by optical path, validity, quality and freshness, independent of hardware tier. RA/Dec changes with time on a stationary Dobsonian. Power savings must preserve valid arrival status.

**Acceptance scope.** Mount-free paths must work independently. Use real samples and independent verification for accuracy. Check actual sky coverage, total error, slow pushes, power and first use together. Avoid untested accuracy promises and timeline claims.

---

## P2 · More camera brands

### [~] 18. DSLR / mirrorless support (Canon / Nikon / Sony PTP)

**Plan.** `docs/DSLR_MIRRORLESS_CAMERA_PLAN.md`. Reuse the gain model for ISO controls (`docs/archive/CAMERA_NATIVE_GAIN_AND_ISO_PLAN.md`).

**Relationship to item 17**

- Item 17 uses `PhoneCamera` for Camera2 phone plate solving and pointing.
- This item connects interchangeable-lens bodies over USB PTP and vendor variants as primary imagers in the existing `Camera` stack.

**Planned modules**

- USB enumeration and permissions. Add Canon, Nikon, Sony and other VIDs to `DahengCameraManager` / `CameraBrand`.
- New `camera/dslr/` adapter for PTP sessions, Live View streaming, single exposures, ISO, shutter and aperture.
- Gain reuses `GainControlKind.ISO`, `GainValueNormalizer.isoCapability()`, discrete sliders and FITS `ISOSPEED`.
- The current `Camera` interface assumes continuous streams and microsecond exposures. DSLRs need separate Live View and still paths.

**Gain model review (2026-08)**

The unified model covers **existing astronomy cameras (ToupTek / ZWO / Player One / QHY plus the industrial overlay)** and **standard numeric ISO steps**. DSLR/mirrorless support still requires body protocols and changes to `Camera` streaming assumptions. Keep the existing gain UI.

**Ready for reuse**

- `GainControlKind.ISO` + `allowedValues` support 1/3 stops (100/125/160/200…) and whole stops (100/200/400…).
- Discrete sliders use a step index instead of a linear ISO range.
- AE snaps `current × 2^stops` to the nearest allowed value. If unchanged, advance one step in the requested direction to avoid stalling.
- `gain_value` stores native ISO. With `kind == ISO`, FITS uses only `ISOSPEED` and omits astronomy `GAIN`.
- Re-read capabilities after changing pixel format or readout mode. Live View vs still and extended ISO lists can share that synchronization.
- `gainWriteInProgress` covers slow PTP ISO writes.
- `GainPreset` can label recommended settings such as unity gain or expose common ISO chips.

**Remaining integration gaps**

- **Auto ISO.** `allowedValues` accepts positive numbers only and lacks automatic mode. Add a model or adapter state for AUTO instead of using `0` or `min==max`.
- **Extended sensitivity such as Hi1 / Hi2 / Lo1.** Capabilities use `List<Float>` while body menus have names. Map to equivalent ISO plus a `GainPreset` label temporarily, or extend discrete entries with a display name.
- **Temporary locks.** `GainCapability.writable` is implemented, with `isReadOnly == !writable || min == max`. Recheck ISO lists after Live View switches on hardware.
- **`Camera` interface.** `startCapture` / `setExposureTime(us)` / ROI / pixel formats assume an astronomy stream. Mechanical shutter tables, bulb mode, mirror lock-up, silent shutter and still RAW require interface extensions independent of gain.
- **Two sources.** Maintain `gainRange` and `gainCapability` together in ISO adapters to keep sliders and older callers consistent.
- **Brand enum.** The public tree includes `NIKON/CANON/SONY`. Canon/Sony backends remain open. Sync Nikon into the industrial overlay’s `CameraBrand` as well or the full local build loses DSLR enumeration.

**Recommendations**

1. Reuse `isoCapability()` for DSLR ISO with the existing gain controls.
2. Begin with one reference body (originally Nikon D5100). Enumerate → connect via PTP → read ISO list/current value → write ISO → stream Live View → capture a single RAW/JPEG.
3. Expose Auto ISO and Hi/Lo as adapter capabilities. Add `writable` and optional display names to `GainCapability` if needed. Never write AUTO to FITS `ISOSPEED`.
4. Exposure (shutter steps) and aperture need separate controls outside Gain.
5. The gain PR excludes this item. After merging M1–M4, leave it `[-]` / `[ ]`.

**Acceptance criteria once work begins**

- [ ] Enumerate, authorize, connect and disconnect at least one Nikon / Canon / Sony body.
- [ ] UI ISO matches the body menu and offers only reported valid steps.
- [ ] Live View feeds the existing preview pipeline, allowing lower resolution or a fallback format.
- [ ] Save a still to the gallery with correct FITS or EXIF ISO and no astronomy `GAIN` card.
- [ ] Auto exposure changes manual ISO by legal steps and avoids gain writes with Auto ISO.
- [ ] Avoid competing for the default camera with item 17’s Camera2 path.

**Risk and cost.** High. PTP dialects, USB reliability, Live View bandwidth and still formats require more work than ISO controls. The gain model is sufficient to proceed.

---

## P1 · Performance and architecture

### [x] 7. Split the oversized `CameraViewModel`

**Affected modules**

- `CameraViewModel` page aggregation
- `MountModule` mount domain
- `GuideModule` guiding algorithms
- `PreviewPipeline` live preview
- Camera, Mount, Guide and Accessories adapters

**Completed**

- Moved mount state, connection parameters, USB permission receiver, transport lifecycle, connection job, coordinate polling and motion runner into `MountModule`.
- `CameraViewModel` no longer owns `Lx200MountController` directly. Compatible delegates keep the shared aggregation layer and hide protocol details from Compose.
- Moved star detection, multistar matching, calibration projection, guide filters and RMS into a pure Kotlin `GuideModule` for hardware-free tests at this milestone.
- Moved latest-frame backpressure, refresh limits, Bitmap handling and performance metrics into `PreviewPipeline`.
- Preserved independent main camera, guide camera, mount and accessory connections and unified UI state through the aggregate ViewModel.
- Reduced `CameraViewModel` from roughly 2,900 to 1,860 lines while preserving the public UI API for incremental rollback.
- Moved main preview subscriptions to the preview subtree, preventing video frames from repeatedly recomposing the entire camera page.

**Acceptance results**

- [x] Mount, Guide and Preview modules have explicit state/event interfaces and centralized implementations.
- [x] UI does not access mount protocols or transports directly.
- [x] High-frequency main preview updates avoid broad recomposition of controls and unrelated pages.
- [x] Main camera, guide camera, mount and accessories still connect independently.
- [x] Interface-level unit tests cover guiding, preview backpressure, mount motion and cleanup.
- [x] All unit tests, full noncommercial APK build and static compilation passed.
- [ ] Check independent connection combinations with real main/guide cameras, mount and accessories.

**Implementation notes**

- Split by vertical workflow, retaining existing camera, recording and cooling paths.
- Recording and gallery saving remain in the camera aggregation layer. Extract a deeper boundary once a second adapter or independent test needs one, avoiding a pass-through module for one caller.

**Risk and cost.** Split complete. Real multi-device regression remains open.

---

### [x] 8. Live preview memory and rendering performance

**Affected modules**

- `LivePreview`
- `PreviewPipeline`
- `LatestFrameSlot`
- `CameraViewModel` main and guide previews
- `FrameProcessor`

**Completed**

- `LatestFrameSlot` provides a lock-free single slot. Slow processing drops older frames and renders only the newest, preventing a preview backlog.
- Main preview caps at 30 FPS and guide preview at 12 FPS. UI refresh limits leave acquisition and raw recording rates intact.
- `FrameProcessor` reuses pixel arrays, three Bitmaps and histogram scratch arrays to reduce large per-frame allocations.
- Stretching still uses every frame’s histogram, but UI publication caps at 5 Hz and copies bins only when publishing to reduce page recompositions.
- `LivePreview` caches the `ImageBitmap` adapter by Bitmap identity instead of converting on every Canvas draw.
- A separate Compose subtree subscribes to main preview Bitmap state so controls do not recompose for each video frame.
- JPG snapshots use a separate `FrameProcessor` to avoid preview buffer contention or tearing.
- Log received/rendered/dropped frames, render FPS, mean processing time, Java/native heap and GC count every second for repeatable measurements.
- Backpressure tests cover dropping old frames while retaining the latest, and timely consumption without counted drops.

**Acceptance results**

- [x] Repeatable runtime performance metrics go to `Preview baseline` in Logcat.
- [x] Removed major repeated per-frame allocations of Bitmaps, pixel arrays, histogram bins and ImageBitmap adapters.
- [x] Zoom, rotation, horizontal/vertical flip and focus assist interfaces stay unchanged.
- [x] Triple buffering separates processing from the UI/GPU frame, with a dedicated snapshot buffer.
- [x] Automation, full APK build and static compilation passed.
- [ ] Compare allocations, GC, frame times and temperatures before/after using real cameras.
- [ ] Verify no added frame loss, input lag or visible tearing on lower-end Android devices.

**Implementation notes**

- Keep Compose Canvas until hardware measurements identify it as the remaining bottleneck. `SurfaceView`/`TextureView` would add lifecycle complexity.
- Performance data includes counts and memory only. It excludes image content and sensitive device information.

**Risk and cost.** Code complete. Quantify lower-end device behavior and heat over long runs.

---

### [~] 8b. Push-To guidance and retained page responsiveness

**Issue record.** `docs/PERFORMANCE_RESPONSIVENESS_REMEDIATION.md`

**Baseline**

- On vivo V2324HA, the idle Push-To page had a 27 ms median frame time and missed 26.32% of system deadlines.
- Dragging the exposure slider missed 20.29% of deadlines and produced 606 slow UI-thread frames.
- A second tap did not reliably dismiss the lens menu. Landscape still used a single column and clipped content.
- Retained pages collected Flows independently of lifecycle, allowing hidden preview and equipment pages to recompose.

**Implementation and acceptance**

- [x] Slider drag updates memory only. Persist on drag end or task boundaries.
- [x] Close the lens menu on second tap, Back, outside tap or selection. Distinguish duplicate lens names.
- [x] Use two columns on short, wide screens. Keep the primary action and settings reachable after rotation.
- [x] Maintain attitude computation rate while limiting UI publication and isolating dynamic guidance.
- [x] Pause UI Flow collection on hidden pages. Restore latest state and previous drafts/results on return.
- [ ] Automated compilation, unit tests, lint and full noncommercial APK build passed. Run instrumentation and compare before/after metrics on vivo hardware.

---

### [~] 8c. FITS browser and LP700 switching performance

**Issue record.** PERF-04 in `docs/PERFORMANCE_RESPONSIVENESS_REMEDIATION.md`.

- [x] Read-only mapped integer FITS samples directly by output CFA phase, eliminating duplicate whole-file heap allocation and full-resolution scans.
- [x] Cache RGB before the display curve plus normal and LP700 Bitmaps. Switching on the same file no longer repeats parsing, downsampling or demosaicing.
- [x] Numerical regressions confirm parity with previous downsampling and no contamination of normal preview after toggling LP700.
- [ ] Compare latency, memory and images on vivo V2324HA with old/new builds. Track Galactic center color differences separately in the color document.

---

### [x] 9. Localization and accessibility

**Completed**

- Moved fixed text for mount, star map, guiding, polar alignment, image solving, accessories, player and compact camera controls into string resources.
- Localized camera, guiding, recording and capture status from CameraViewModel. Preserve raw vendor SDK details with a localized application prefix.
- Matched English and Simplified Chinese resource keys and repaired corrupted Chinese text for `plate_solve`.
- Added accessible names to star-map Back, GOTO confirmation, mount directions, Stop, focus, cooling duration, ROI fine adjustment and other independent controls.
- Extracted production Compose components for star-map Back and GOTO safety confirmation to test TalkBack semantics independently.
- Added tests for resource parity, readable Chinese core flows, 200% font, Bluetooth cancellation, star-map Back and GOTO confirmation.
- Preserved technical protocol names, direction abbreviations, units, device names and raw SDK errors.

**Acceptance results**

- [x] Nearly all fixed user-facing Kotlin text is gone. Technical symbols, units and dynamic device data remain.
- [x] Standalone clickable icons and custom direction controls have accessible names. Decorative button icons avoid duplicate speech.
- [x] Compose instrumentation covers core Bluetooth Cancel and GOTO confirmation controls with 200% font.
- [x] TalkBack can access production semantics for Bluetooth Cancel, star-map Back and GOTO confirmation.
- [x] Chinese and English keys match and core operations have translations.

**Remaining device validation**

- [ ] Run instrumentation on hardware or an emulator and check entire pages for clipping and overlap at 200% font.
- [ ] Use TalkBack for end-to-end Bluetooth connection, star-map Back and GOTO confirmation.
- [ ] Check text and focus indicator contrast in red night mode.

**Risk and cost.** Code and automated coverage complete. Remaining work needs Android hardware and manual accessibility testing.

---

## P2 · Tests, size and release quality

### [x] 10. Automate protocol, permission and UI tests

**Completed**

- Added a production LX200/iOptron codec boundary and unit tests for protocols and the SkyWatcher adapter.
- Tested Bluetooth permission policy by Android version.
- Tested the mount connection UI reducer and semantics of production Compose action buttons.
- Added device-free CI for unit tests, instrumentation APK compilation, debug APK compilation and lint.
- Added a hardware smoke matrix for cameras, mounts, Bluetooth, guiding, lifecycle and accessibility.
- CI compiles Compose instrumentation. Execution requires an Android device or emulator.

**Acceptance criteria**

- [x] Stable unit tests cover protocol parsers/adapters.
- [x] Regressions cover critical cancellation, timeout, cleanup and safe-stop paths.
- [x] CI completes core verification without an Android device.
- [x] Hardware test steps are documented.

**Remaining hardware validation**

- [ ] Run Compose instrumentation on an Android device or emulator.
- [ ] Complete applicable hardware smoke checks before release.

**Risk and cost.** Implemented. Remaining checks depend on hardware.

---

### [~] 11. Manage APK and repository size

**Baseline**

- The APK including Stellarium was about 59.6 MB with both `arm64-v8a` and `x86_64`.
- `x86_64/libtoupcam.so` was about 60.5 MB, above GitHub’s suggested 50 MB per file.
- Large prebuilt SDKs are stored directly in Git.
- **Decision.** Keep one APK supporting all cameras and devices without per-vendor product flavors.

**Completed**

- Release and debug APKs use only `arm64-v8a` in `ndk.abiFilters`, excluding `x86_64` native libraries.
- The repository can retain `jniLibs/x86_64` for local emulator experiments outside the APK.

**Remaining proposals**

- Consider AAB or ABI splits as optional distribution formats. The default remains a full-featured APK.
- Use Git LFS for required large binaries or fetch them from controlled sources during the build.
- Add root `.gitattributes` to define binary and line ending policies.
- Before LFS migration, evaluate history rewriting and impact on contributors and releases.

**Acceptance criteria**

- [x] User releases include only the required ABI (`arm64-v8a`).
- [x] Recorded APK size before and after removing `x86_64`, roughly 59.9 MB → 43.1 MB (about 16.8 MB smaller).
- [ ] Eliminate GitHub large-file warnings. Large shared objects in the tree still require LFS or external hosting.
- [ ] Build from a clean clone following the instructions.
- [x] All devices remain in one APK without camera-specific flavors.
- [ ] Keep Stellarium AGPL source delivery instructions in sync.

**Risk and cost.** Medium. LFS history migration may affect existing clones. Emulators need an arm64 image or temporarily restored abiFilters.

---

### [~] 12. Production release signing, versioning and R8

**Affected modules**

- `app/build.gradle.kts`
- `Build.ps1`
- `proguard-rules.pro`
- Release documentation and CI secrets

**Progress**

- Release builds fail without a separate key. Debug signing fallback is disabled.
- CI compiles the release APK with a temporary non-debug certificate and verifies signing identity.
- `Build.ps1` outputs a versioned APK, SHA-256, build information and an AGPL source archive.
- The maintainer still needs to complete production keystore setup, upgrade installation checks and key backup.
- `isMinifyEnabled = false`. R8 waits for the vendor SDK/JNI hardware matrix to pass.

**Recommendations**

- Use a separate release keystore. Never commit keys or passwords.
- Supply signing parameters through environment variables, CI secrets or untracked local configuration.
- Check that release builds reject debug certificates.
- Enable R8 and resource shrinking incrementally. Add keep rules for vendor SDKs, JNI and reflection.
- Use a monotonically increasing `versionCode` and traceable version names.
- Output APK/AAB checksums and build information.

**Acceptance criteria**

- [x] Release builds accept only separate non-debug signing configuration.
- [x] Inject signing keys from local environment variables or the GitHub `release` environment.
- [ ] Verify upgrades over released builds with the same signature.
- [ ] R8 builds pass all device and protocol smoke tests.
- [x] Release artifacts include version, commit and SHA-256.

**Dependency.** Settle automation and ABI/flavor strategy before enabling R8.

**Risk and cost.** Medium. Incorrect keep rules can break vendor SDKs/JNI.

---

## Completed changes awaiting device confirmation

### [x] In-app fullscreen star map and compact GOTO UI

- Hide the app tab bar and page header when entering Stellarium.
- Fill the app content area with the map.
- Keep a compact Back button, atmosphere switch and target/GOTO card up to 320dp wide.
- Builds without Stellarium assets retain top tab navigation.

**Device checks**

- [ ] Overlay position and touch usability on small landscape screens.
- [ ] Layout at different system font scales.

### [x] Android 12+ Bluetooth Nearby Devices permission fix

- Manifest declares `BLUETOOTH_SCAN`.
- Request `BLUETOOTH_CONNECT` and `BLUETOOTH_SCAN` together at runtime.
- Gate both scanning and connection on permissions.
- The controller rechecks permission before `cancelDiscovery()`.

**Device checks**

- [ ] Initial grant, refusal and reauthorization on Android 12–15.
- [ ] Scan, connect and read coordinates with a real OnStep Bluetooth device.

---

## Suggested dependencies (order subject to change)

```mermaid
flowchart TD
    A[1 Cancellable mount tasks] --> B[3 Deterministic cleanup]
    A --> C[2 Bluetooth timeout and RFCOMM fallback]
    A --> D[10 Automated tests]
    C --> D
    E[6 Star-map load recovery] --> D
    A --> F[7 Split CameraViewModel]
    B --> F
    D --> G[4 Upgrade targetSdk]
    D --> H[12 Release signing and R8]
    I[11 APK and repository size] --> H
    J[5 Star-map overlays]
    A --> M[13 Map direction pad and rates]
    J --> M
    K[8 Preview performance]
    L[9 Localization and accessibility]
```

## Optional implementation batches

### Batch A · Device safety

- Item 1. Cancellable mount tasks and safe stop.
- Item 3. Deterministic resource cleanup.
- Item 10. Corresponding automated tests.

### Batch B · OnStep Bluetooth reliability

- Item 2. Timeout, cancellation and RFCOMM fallback.
- Item 10. Bluetooth transport tests.

### Batch C · Star-map experience

- Item 5. Original auto-hide implemented. WF-01/03/04 continue entry, Back, empty-sky dismissal and cross-page state fixes.
- Item 6. Loading failure and recovery (code complete, device paths pending).
- Item 6c. Camera/eyepiece FOV overlays.
- Item 9. Map accessibility and string resources (complete).
- Item 13. Map direction pad and finer slew rates (code complete, OnStep hardware pending).

### Batch D · Platform and release

- Item 4. Upgrade `targetSdk`.
- Item 11. ABI, AAB/flavors and Git LFS (x86_64 removed from APK, no camera flavors).
- Item 12. Production signing, versioning and R8.

### Batch E · Long-term architecture and performance

- Item 7. Split `CameraViewModel`.
- Item 8. Optimize preview performance.
- Item 10. Complete module/interface tests.

### Batch F · Closed-loop guiding

- Item 15. MinMove UI and libusb patch (complete).
- Item 16. Independent RA/DEC deadbands, backlash, quality gates, ROI centroiding and regressions.
- Start with ROI and quality gating, then backlash and dual-axis MinMove.

### Batch G · Phone plate-solving pointing

- Item 17 and WF-05–10. Coordinate/capability contracts → actual mounting calibration → Push-To verification and FOV → optional motor/axis readout assistance.
- Bright-star or dual-camera calibration works without a motorized mount. Use a mount for movement and comparison, and independent optical observations for accuracy.
- Continue wide-field persistent indices, full attitude, real captures and power measurements. Navigation and device interactions can proceed independently.
- The end-to-end workflow also depends on WF-01–04/11. Verify entry, state, coordinates and calibration together per the two unified design documents.

### Batch H · DSLR / mirrorless

- Item 18. Canon / Nikon / Sony bodies. See `docs/DSLR_MIRRORLESS_CAMERA_PLAN.md`.
- Reference body Nikon D5100. M0 decides USB PTP feasibility. Reuse existing gain/ISO model and UI.
- Keep a separate adapter from item 17 Camera2 plate solving. Exclude DSLRs from guide camera lists.

## Portrait capture and simulated camera (2026-10-15)

- [x] Removed the duplicate red mode entry in Capture. Support portrait and landscape, prioritizing full-width portrait preview. Exposure/gain readouts open individual adjustments. Stretch toggles directly. Capture settings list only capture, image and crop. Photo/video controls stay at the bottom. See `docs/DESIGN_NOTES.md`.
- [x] Manually start/stop a simulated test camera with preview, exposure/gain, ROI, format and pause. Simulated stills/recordings show status and limits only. They write no files, never join real recording queues and cannot supply scientific frames. Exit releases the session.
- [x] On Android 13+, settings panels and overflow menus handle system Back in their own windows. Closing, typing and rotating preserve current settings. Added simulator buffer/ROI/CFA/lifecycle unit tests and actual preview UI automation.
- [x] Automated validation passed 1,009 JVM tests and 12 Chinese UI regressions on an API 34 emulator. Coverage includes full-width preview, Back from format/limit menus, typing, rotation persistence, system 2× font and red mode, simulated recording without disk writes, and existing camera/cooler/CFA entries.
- [ ] S23 Ultra hardware regression. Connect real cameras in portrait and landscape, run long previews/recordings and test gesture Back and cancellation, keyboard and large fonts. Emulation cannot verify USB acquisition or actual performance.

## MP4 and stacking startup regressions (2026-10-17)

- [x] Fixed ByteBuffer access invalidating MP4 input Images, UV/VU plane writes, swallowed errors and misclassified empty recordings. Display MP4 accepts RGB/Live View. Scientific formats still validate provenance.
- [x] Check dimensions and memory at processing entry, keeping large SER headers readable. Flag excess before live stacking and suggest full-frame hardware binning on eligible cameras. Calibration frames stay optional. Do not silently disable calibration or crop the field.
- [x] Passed 1,034 JVM tests and 11 Android encoding/stacking/calibration regressions. Covered actual MP4 writes/readback, field dimensions of 3856×2180 RAW16 and current Player One CFA declaration limits. Lint had no errors.
- [x] Added exportable recording/stacking diagnostics from build 47 Uranus-C PRO logs, including actual encoded dimensions, first-frame planes, failure stacks and SDK binning capabilities. Fixed aspect ratio errors across multiple encoder downsizing stages.
- [ ] Test the S23 Ultra hardware encoder and actual camera binning factors. Algorithm budgets remain. The uniform 4 MP cap ended on 2026-10-18, but high-resolution SERs above memory or representation limits still cannot stack at full frame.

## Stacking budget and maximum ROI (2026-10-18)

- [x] Traced the original 2^22 pixel limit to a manual safeguard in `65d8dea` and documented RGB/scratch array accounting. Live, post-processing and calibration build/load now admit by bytes while retaining representation and input-byte limits.
- [x] Capture Settings → Crop and Live Stacking → Stack Region share maximum ROI planning with hardware/software Bin, original/1:1/4:3/16:9 ratios, current solid and maximum dashed outlines, tap positioning and explicit apply. Advanced estimates start collapsed. Manual crop expands.
- [x] Use the same budget function at startup and planning. Recheck camera, layout and task before applying. Never apply stale regions to changed configurations, clear calibration automatically or bypass unknown CFA.
- [x] JVM regressions cover maximum limits, alignment/offsets, interactions among Bin, algorithm and calibration, and actual decoding/master creation above 4 MP. Android tests confirmed 2056² MONO8 with software Bin 4 enters live accumulation, both UI entries, crop writeback, stale-plan rejection, portrait/landscape, large text and red mode.
- [ ] Recheck SDK crop readback and runtime peaks on S23 Ultra + 585C. Tiled calibration/demosaicing and processing Bin arrived in post-processing on 2026-10-19 and live stacking on 2026-10-31. Full-resolution accumulation still requires sufficient budget. See `docs/STACKING_CALIBRATION.md`.

## Recording and ROI boundary fixes (2026-10-19)

- [x] Stop recording returns immediately while the writer drains and closes. The bottom bar shows finalization and blocks duplicate starts. Removed false timeouts from a 3-second UI wait.
- [x] End the previous MP4/SER/PSER/FITS recording before pixel format, readout mode, Bin or ROI changes. SDK writes wait in the background for completion to avoid mixing bit depths or layouts.
- [x] The ROI planner shows applying, success and failure, preserving settings for retry. Recheck task state at write time and verify SDK readback.
- [x] All 1,042 local JVM tests passed. Android instrumentation sources compiled and `lintDebug` passed. New Android cases were not executed on a device this round.
- [ ] Run the recording/ROI instrumentation on compatible arm64 hardware. The connected 32-bit J7 cannot install the app. See `docs/CAMERA_COLOR_AND_SER_CFA.md` for reproduction and test boundaries.

## Large recording usability and post-processing memory (2026-10-19)

- [x] Large SER/PSER files display a bounded full-field preview before scientific memory checks, fixing a blank screen that prevented selection. The target ROI now determines the actual read/output region.
- [x] Tiled read → raw-coordinate calibration → demosaicing with neighboring pixels → software Bin. Planetary and deep-sky workflows share processing Bin, budget hints and recovery actions to retain the field or crop. Preserve original files.
- [x] Removed the fixed 256 MiB cap. Display actual app heap limit and 40% budget (60% since 2026-10-20, see below). Offline deep-sky estimates exclude live queues and concurrent snapshots, retaining separate safeguards.
- [x] Numerical regressions cover CFA, crop parity, tile seams, calibration order, Bin, PSER rows across byte boundaries, bit alignment and byte order. Exports preserve source region/binning metadata.
- [x] Passed 1,048 JVM tests and 17 API 34 Android regressions without skips or lint errors. Under roughly 76.8 MiB, synthetic 3856×2180 RAW16 recordings verified full-field Bin 4 planetary/deep-sky stacking, actual crop and planetary FITS/PNG export.
- [ ] Validate with original field recordings on S23 Ultra/testers’ phones. Measure actual app heap, GC, RSS and sustained performance independently of advertised RAM or emulator samples.

## Reuse buffers in planetary post-stacking (2026-10-19)

- [x] SER/PSER quality analysis writes directly to a reusable luminance plane. Registration keeps only reference luminance. Selected frames share one RGB input and final normalization transfers the result in place.
- [x] Preserve independently owned reads, resolution/FOV, calibration and demosaicing order, Double accumulation, frame selection, registration and exposure semantics. Regressions cover retry after cancellation and independence of old results.
- [x] Reuse the offline shift grid, fix native tile read size and borrow DDFAPD tile output to reduce edge reallocations. Generic sources keep their previous budgets.
- [x] Estimated full-frame 3856×2180 RAW16 Bin 1 + DDFAPD working set without calibration masters fell from about 682.6 → 398.0 MiB. A 512 MiB desktop heap stacked three synthetic frames of this size. Phone peak usage remains unmeasured.
- [x] All 1,052 JVM tests passed without failures, errors or skips. Android test sources compiled. Lint reported 0 errors and 246 warnings. See `docs/STACKING_CALIBRATION.md` for numerical parity, ownership and allocation measurements.
- [ ] Validate full-frame processing, actual app heap, peak/RSS, GC and speed with field SERs on vivo/S23 Ultra. No repackaging, installation or release in this round.

## Planetary registration search convergence (2026-10-20)

- [x] Global coarse search now scans ±maxGlobalShift at twice the stride, then refines around the winner at the original stride. An edge winner falls back to the full window to preserve candidates.
- [x] Local search uses temporal consistency. Store the prior frame’s per-point deformations relative to global shift to center a ±1 integer window. Invalid hints fall back to the previous bounded full window without increasing evaluation count.
- [x] Replace the full 5×5 refinement grid with center plus eight neighbors. Keep the 0.125 px minimum and halve the step after at most three rounds per level.
- [x] The accumulation loop reuses grid interpolation indices and weights by row/column, removing per-pixel Double division and boundary tests. Check interpolated values for non-finite results. RGB coverage decisions stay unchanged.
- [x] Hoist shift-grid invariants (correlation to the fourth power, support radius and shift relative to global) outside the node loop. Reuse geometry-index tables across offline and live paths.
- [x] Global shifts and correlations per frame stayed bit-identical on fixed fixtures, with mean correlation 0.999804990. Among 312 local shifts, 4 differed by one 0.125 px refinement step. Relative image sum difference was 3.9e-6 and weight sum difference 9.3e-5 (edge coverage).
- [x] Correlation evaluations on 2048×1152, 6 frames with local alignment fell from 39,610 → 15,399 (−61%), samples from 54.1M → 21.8M (−60%) and global-only evaluations from 1,650 → 735 (−55%). Build switches isolated two-stage coarse search and hints, with compass refinement in both variants. Its separate reduction from 25 to at most 8 evaluations per level is excluded from these percentages.
- [x] All 1,056 JVM tests passed without failures, errors or skips. Android test sources compiled. PlanetarySearchRegressionTest fixes per-frame baselines and checks hint/fallback equivalence, bit-identical grid tables and bit-identical accumulation with non-finite pixels.
- [ ] Measure registration time, GC and peak heap on vivo/S23 Ultra. Evaluation totals are deterministic desktop counts. Phone measurements remain open.

## SER decoding (2026-10-20)

- [x] Read native strips by output row, one read per strip covering all tiles in that row. Native row reads per frame fell from 204,960 → 3,360 (BAYER) / 2,240 (MONO).
- [x] OfflineRegionPlan.bandRegion defines strip geometry for decoding and memory accounting, preventing underestimated strip buffers.
- [x] Added SerRegionDecoder.Workspace. Each worker owns and reuses strip bytes, sensor tiles, calibration output, demosaiced RGB tiles and DDFAPD scratch space.
- [x] BILINEAR/VNG and DDFAPD share a caller-owned RGB buffer. Public demosaic calls still return independently owned data.
- [x] Region calibration can borrow output to avoid one FloatArray per tile.
- [x] At 3856×2180 RAW16 full-frame Bin 1 + DDFAPD, allocations per frame fell 441.5 → 1.06 MiB (BAYER) and 81.4 → 0.85 MiB (MONO). Decoding took 1977 → 1717 ms (BAYER, dominated by DDFAPD reconstruction) and 439 → 138 ms (MONO). Estimated working sets fell 683 → 399 MiB (BAYER) and 297 → 205 MiB (MONO). These are desktop JVM measurements. Phone peak use remains unmeasured.
- [x] All 1,057 JVM tests passed without failures, errors or skips. Android test sources compiled. Lint reported 0 errors and 246 warnings. New cases cover strip read counts and zero reallocation at steady state.
- [ ] Measure decode time, GC count and peak heap on vivo/S23 Ultra. BAYER DDFAPD reconstruction remains the dominant cost and was unchanged this round.

## App heap limit and stacking budget (2026-10-20)

- [x] Manifest declares android:largeHeap, raising the app heap limit from dalvik.vm.heapgrowthlimit (256 MiB) to dalvik.vm.heapsize (512 MiB on the test device).
- [x] StackMemoryBudget rose from 40% to 60% of the heap limit with no absolute cap. Budget scales with available heap. Locally, 102.4 → 307.2 MiB admitted a previously rejected 130.6 MiB estimate for 1630×1607.
- [x] Updated Chinese and English UI to 60%. Regression tests lock down 128/256/512/1024 MiB limits.
- [x] All 1,057 JVM tests passed without failures, errors or skips.
- [ ] Verify displayed heap limit after largeHeap, peak heap/RSS/PSS, GC pauses and sustained processing on vivo hardware. Process termination is a greater risk than OutOfMemoryError. Confirm it remains acceptable.

## Post-stack result out of sync with selection (2026-10-20)

- [x] Root cause. Planetary results cleared only on Analyze. Changing the selection, processing Bin or local alignment retained planetaryProduct and displayed stale results under new settings, violating IG-06/IG-07.
- [x] OfflineStackControls reports a mismatch between analyzedConfig and currentConfig. With a mismatch and existing result, show the source preview and selection rectangle with a reanalysis hint underneath. Retain the result for saving/export.
- [x] Reset mismatch state on clearing the offline result or changing source. Added Chinese and English prompts to offline_region.xml.
- [ ] Reproduce and verify on vivo hardware. Changing selection after stacking should restore source preview with a hint. Reanalysis should display the new result.

## Deep-sky post-processing buffer reuse and stage budgets (2026-10-23)

- [x] Deep-sky SER/PSER post-processing reuses caller-owned input. Complete star registration and accumulation synchronously per frame before overwriting the input. Generic sources retain independent reads.
- [x] Transfer mean image and weights at completion, releasing M2 and scratch space. Live snapshots still copy independently. Numerical regressions cover existing results, cancellation and retry, source data and exposure/rejection statistics.
- [x] Admit based on the peak of stacking, preview and export. Include calibration masters throughout and decoding scratch only during stacking. Planning, startup checks, statistics and export metadata use one model, including simultaneous sharpening and local contrast.
- [x] For 3856×2180 RAW16 + DDFAPD without calibration masters, full-frame Bin 1 estimates fell 683.3 → 330.5 MiB and Bin 2 fell 180.3 → 92.1 MiB. Live decoding and budget ratios stayed unchanged. Expanded live ROI help now reflects the 60% policy.
- [x] Desktop cumulative allocations over six 1024×768 RGB frames fell 116.3 → 50.7 MiB with matching pixel and weight sums. Three 3856×2180 RGB frames completed on a 512 MiB desktop heap. Synthetic data and desktop counts only. See `docs/STACKING_CALIBRATION.md`.
- [x] Passed 1,063 JVM tests and 17 API 34 Android regressions with no lint errors. A new three-frame, 585-size full-frame Bin 2 deep-sky workflow checks budget/statistics consistency, dual-filter preview, FITS/PNG export and stage metadata.
- [ ] Use field SERs on vivo/S23 Ultra to verify app heap, GC, peak/RSS, continuous processing and filtered PNG export. Full-size processing must fit the budget. The 90% desktop test allowance is unsuitable as a phone default.

## Color Bin2 and live stacking memory (2026-10-31)

- [x] Even hardware binning on color cameras falls back to native Bin 1 if output CFA is unconfirmed. Software processing preserves the requested total Bin. Check on connection and reselection of an existing Bin. Retain native restoration errors.
- [x] Live processing reuses tiled decoding in the order raw calibration → demosaicing → RGB Bin. Keep only one queued or in-process raw copy and count excess drops.
- [x] Cap live preview snapshots at 768 on the long edge. The scientific worker exports full accumulated results serially, releasing decode buffers in advance and restoring input afterward. Block reset while saving. Failures and cancellation clear the input pause.
- [x] Budget limit is 80% of app heap. At startup check current usage and reserve garbage collection headroom. Record estimated scientific working sets and sampled peaks separately.
- [x] For 585 RAW16/DDFAPD without masters, full-resolution live deep-sky estimates fell 1491.1 → 376.8 MiB and software Bin2 fell 709.5 → 124.2 MiB. Both ran stacking, dual-filter FITS/PNG export and resumed stacking on a 512 MiB desktop heap.
- [x] Passed 511 JVM tests and 33 API 34 Android regressions with no lint errors. On a 576 MiB heap emulator, sampled Java heap peaked near 402.4 MiB for full live processing and 142.2 MiB for software Bin2 in a separate process. Coverage includes full-resolution post-processing, resuming after save, CFA fallback and exact 16-bit PNG values.
- [ ] Check a real 585 color camera for Bin2 connection/switching, continuous full-resolution stacking, pause/save/resume, SDK raw buffers and actual heap/RSS peaks.
