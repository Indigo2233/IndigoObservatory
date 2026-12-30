# Calibrating a pointing camera to the main telescope

[简体中文](../POINTING_CAMERA_CALIBRATION_DESIGN.md) | **English** · [Documentation](INDEX.md)

2026-10-14. Pre-implementation review of `main` at `5e1c136`. This design addresses the requested phone bracket, auxiliary camera and coordinate relationships. It builds on [observing workflows](OBSERVING_WORKFLOW_DESIGN.md), [coordinates and calibration](PHONE_PLATE_SOLVE_PLAN.md) and the [interaction guidelines](INTERACTION_GUIDELINES.md). The last section records implementation and automated evidence for each item. Nighttime accuracy and physical equipment movement require separate field acceptance. A working page or synthetic samples cannot establish either.

## 1. The problem

The earlier implementation could already solve rigid off-axis relationships. A phone could use a bright star or the main camera as a reference. The auxiliary camera had similar sampling, verification and saving. But they had separate screens, with the auxiliary path hidden under Other methods in the phone wizard. The bracket had just one “Locked” checkbox. Users could not tell how the phone related to the main telescope, how to handle an adjustable bracket or which device each coordinate represented.

Combine these paths into one task, **Calibrate pointing camera to main telescope**. A specific physical phone camera and an auxiliary camera on a guide scope or finder are two possible pointing sources. Both use the same main telescope reference options, mounting choices, sample progress, independent verification, saving and result summary. Camera focal length affects the field of view and solving conditions. It does not require another navigation hierarchy. The device drivers, phone Camera2/IMU and auxiliary USB capture retain responsibility for their own data.

The main entry is **Star map → Observing preparation → Pointing calibration**. Push-to opens the same task when it needs a missing relationship. The existing auxiliary shortcut also opens it with the auxiliary camera preselected and returns to the actual source page. Keep one calibration state. The first screen offers only three straightforward choices, “Use this camera to find the sky,” “On the main telescope” and “Camera bracket,” followed by one Next action. Collapse exposure/RAW format, mirror, tracking, manual centering error and coordinate details under Advanced or the overflow menu. For missing optical configuration, star catalogs, permissions or connections, give a single short message and an in-place recovery action. Keep diagnostics and tutorials out of the way.

## 2. Three choices determine the available paths

| Choice | What the user sees | What it determines |
|---|---|---|
| Pointing camera | Phone or auxiliary camera. Show the specific physical phone camera, or the connected auxiliary device and guide/finder optical train. | Which camera measures its celestial attitude and which capture and positioning settings apply |
| Main telescope reference | Eyepiece or main camera | A bright star centered by the user provides the main axis, or an independent main camera solve provides the axis and any available image roll. |
| Installation | Fixed, adjustable then lockable, or impossible to secure | Whether to establish and reuse a rigid camera-to-telescope relationship and offer optional axis alignment |

Ask only about physical relationships the app cannot infer. Fill in the identity of a connected main or auxiliary camera automatically. Its connection role alone cannot prove that it is mounted on the correct optical train. When the user switches physical phone lenses, auxiliary devices or main telescope references, discard incompatible task drafts. Retain identities and invalidation reasons for past relationships. Never combine old samples into a new relationship.

| Mounting status | First-screen action | What can be saved |
|---|---|---|
| Fixed | Confirm the installation is stable and the sky visible → Start calibration | A fixed relationship that has passed independent verification. The axes need not coincide. |
| Adjustable then lockable | Lock and start immediately, or select Adjust alignment (optional) before locking and calibrating. | A relationship sampled again and independently verified after locking |
| Impossible to secure | Briefly explain “Secure the camera before calibrating the telescope direction.” Return to phone browsing on the map or a camera-only fix. | No fixed relationship. The camera's own direction cannot establish telescope arrival. |

Confirming the lock means the user attests that the installation is secure. The software has not detected whether it is loose. Moving the entire telescope and camera together preserves their mounting relationship. Loosening, readjusting or remounting the camera relative to the telescope invalidates only the affected relationships.

### Make missing prerequisites visible and actionable

**2026-10-14 field UI feedback.** With location, permissions and bracket locking in place but the main optical train still unconfirmed, the old UI showed only a disabled Start calibration button and a plain Set main telescope optics action. Users could not tell what was missing. A phone and eyepiece require no external camera, mount connection or ASTAP catalog. After choosing the main telescope and eyepiece parameters, users must tap Use this setup in the optics panel. Closing the panel alone leaves the configuration unconfirmed.

Use the same prerequisite list to enable Start and show blockers in red. Place short, tappable red recovery actions such as Confirm main optics near Start. Remove them immediately when resolved. Surface errors in hidden advanced settings here as well. Require a connection only for the selected optical train. When disconnected, omit redundant RAW or exposure errors that cannot yet be checked. Emphasize Use this setup in the task's optics panel. Keep Advanced collapsed by default. Always show an expand/collapse arrow next to its label and expose expansion state to screen readers.

## 3. Axis alignment is optional

Even if a fixed camera points far away from the main telescope's axis, an actual camera attitude and telescope reference can determine that axis in camera coordinates. The two cameras need not see the same star field. They do need observations in a common celestial frame with adequate timing and stability. Calibration can proceed if the axes cannot be aligned. Keep the sky visible throughout the intended range of use.

On an adjustable bracket, Adjust alignment (optional) uses actual paired observations. The main view displays only the **angular separation** between the axes. Users can repeat the measurement to see if it approaches zero. Expand Measurement details for **horizontal and vertical offsets** and uncertainty. These components use camera optical coordinates normalized for mirror parity. Do not interpret them directly as left/right or up/down on the phone screen. They cannot tell users which screw to turn or which way to rotate an unknown mechanism.

1. When entering adjustment, explain that camera mounting will change. Revoke this source's old fixed relationship and current derived telescope position. Keep independent optical trains unchanged.
2. With an eyepiece, select a bright star and confirm it is centered in the main telescope. With a main camera, obtain an independent plate-solve reference. Measure the offset once settled.
3. After adjustment, wait for settling again and take a new measurement. Until then, never present an old reading as the current position.
4. Lock the bracket, leave adjustment and start standard calibration from scratch. Save only after independent verification in another direction.

Keep rough alignment samples out of both training and verification sets. The angular separation during adjustment is distinct from a calibration residual. Never assert that axes are aligned or calibration is complete based on preset numbers, a magnetic compass reading or an on-screen crosshair. Daytime targets at finite distance can introduce parallax. Daylight rough alignment cannot replace the celestial measurements in this task.

## 4. Shared sampling, verification and saving

| Main telescope reference | Initial pair | Independent verification in another direction |
|---|---|---|
| Eyepiece | Select a visible bright star. Pair confirmation of centering in the main telescope with a capture and solve by the pointing camera. | Choose another bright star meeting the separation requirement. Center it and take a new exposure without reusing the first. |
| Main camera | Capture and solve independently with the pointing and main cameras, then check timing and stability. | Move manually to another direction and pair again. Offer automatic sampling moves when GOTO conditions are met. |

The phone source retains physical lens, actual intrinsics and crop, timing, star-field attitude and available IMU data. The auxiliary source retains USB device and optical train, raw bit depth and format, reference pixel, conservative exposure time interval and optical stability evidence. Show the same progress and appropriate recovery actions to the user. The two sources can have different capture settings. A common UI must preserve each source's scientific requirements.

One valid pair establishes an initial axis relationship. Use another direction for independent verification. Standard mode retains the existing two-pair workflow. Phone IMU propagation with a mirror still requires three hand–eye training pairs and a fourth independent verification pair. Combining the pages must preserve these constraints. The auxiliary camera needs no phone camera permission, fixed phone or IMU. Respect existing ownership while guiding, recording, writing device settings, acquiring another scientific sample or completing motion. Wait or offer a recovery action without taking a device away from another task.

Failure or cancellation preserves earlier valid relationships. After a source change, displacement or reference train change, block saving the previous draft. Before saving, recheck device identity at each end, mounting and optics revisions, raw observation IDs, independence, geometry, clocks and the error budget. Write the relationship and its evidence atomically to the repository. Do not restore the current direction or an arrival confirmation directly from an old saved result.

## 5. Identify what was calibrated

By default, summarize only the selected camera and specific lens/device **→ main telescope** and the relationship's validity. On completion, offer Save and Continue observing. If the relationship is invalid, offer “Camera moved — recalibrate.” Keep one line for independent verification error. Carry the mounting choice over from setup. Put off-axis separation, the **telescope direction** or **telescope direction and image roll** model, and coordinates in expandable details. While calibrating, show only the purpose of this step and essential feedback. Beginners should be able to proceed without understanding offsets, roll or matrices.

A bright star in an eyepiece constrains only telescope axis direction. It cannot establish the main image plane's roll about the axis. Valid full WCS from the main camera can provide the full rotational relationship. This remains a direction/attitude calibration. It estimates no 3D translation between cameras and cannot provide full six-degree-of-freedom extrinsics.

Distinguish coordinates in sample and result details, keeping the default explanation brief.

| Object | Label and evidence | Invalid inference |
|---|---|---|
| Pointing camera | Camera measurement. Show phone lens or auxiliary device identity, capture time and pairing error budget in details. | Labeling it as the main telescope's coordinates before calibration |
| Main telescope | Centered bright star or main camera measurement. Label later estimates from a valid relationship as “Derived from calibration.” | Assuming it matches the phone center, auxiliary camera center or any arbitrary ROI center |
| Mount | Mount readback, retaining its original JNOW label. Show read capability in Advanced. Never invent a sample time the protocol lacks. | Using it as independent optical ground truth or proof of axis alignment or calibration accuracy |
| Target from the original push-to task | Selected target and coordinate epoch. Avoid repeating the target card in calibration details. | Using it as the current physical position or evidence of arrival |

Keep original solutions, inferred directions, target and mount readback separate. State the coordinate epoch and angular unit on every row. Optical results use J2000 and raw mount readback uses JNOW. Never compare them directly as an error at a common epoch. Preserve actual capture time in optical details. Opening a page, recomputing the relationship or propagating with the IMU must never refresh the timestamp of an absolute fix.

## 6. Mount actions follow actual capabilities

Users can calibrate a phone or auxiliary camera to the main telescope without a mount connection. Read-only coordinates allow comparison but cannot enable GOTO or SYNC. With a dual-camera reference, an available reference and source, and an idle GOTO-capable mount, phone and auxiliary sources can share automatic sampling moves. Show the motion plan first and require an explicit start. Use existing motion ownership and STOP at every step. Recheck conditions before each move.

Calibration establishes the camera-to-telescope relationship without automatically issuing SYNC. **Verify pointing, Sync mount and Move to target** are separate actions. Verification writes nothing. Sync requires an independent optical reference and actual SYNC capability. GOTO requires motion capability. If the existing Point & center task includes SYNC, explain movement and write-back at task start. Coordinates read immediately after writing cannot independently verify the same input.

Encoder assistance must respect the axis readout semantics, timing and model revision actually exposed by the protocol. A position counter or model name alone cannot justify a claim that an absolute encoder corrects phone pointing. The unified calibration page adds no unverified encoder fusion.

## 7. Implementation and acceptance record

This began as a design contract. The unified page and task are now connected. The record distinguishes implementation from verification. Completing a document or page alone cannot establish field acceptance.

| ID | Deliverable and check | Status |
|---|---|---|
| PC-01 | Select a physical phone lens or auxiliary device in one task. Legacy auxiliary entry preselects auxiliary and returns to the originating page. | Connected and automated checks passed. Field tests in PC-09. |
| PC-02 | Eyepiece/main camera and three mounting choices. Auxiliary requires no phone permission. An unsecured camera cannot save a relationship. | Connected and automated checks passed. Field tests in PC-09. |
| PC-03 | Optional axis alignment uses real pairs. Show overall angle by default and components and error in details. Invalidate after adjustment. Separate rough alignment from training. | Connected and automated checks passed. Field tests in PC-09. |
| PC-04 | Both sources support manual sampling and independent verification. Retain two standard pairs and four for a mirrored phone. | Connected and automated checks passed. Field tests in PC-09. |
| PC-05 | Recheck identity, version and independence on save. Show a clear result summary. Invalidate only affected relationships on movement. | Connected and automated checks passed. Field tests in PC-09. |
| PC-06 | Distinguish source measurement, measured or inferred main direction and mount readback in details. Keep sync and movement explicit. | Connected and automated checks passed. Field tests in PC-09. |
| PC-07 | Automatic sampling covers both phone and auxiliary dual-camera paths. Check prerequisites, STOP and task ownership. | Connected and automated checks passed. Field tests in PC-09. |
| PC-08 | Unit tests, Compose and actual shell navigation, Lint, standard noncommercial APK verification and PR | Automation passed. Standard APK and PR records below. |
| PC-09 | Nighttime tests with multiple physical phone lenses, narrow-field auxiliary cameras, fixed off-axis and adjusted then locked brackets, and actual equipment combinations | Field acceptance pending. |

**Implementation.** `PointingCameraCalibrationScreen.kt` unifies setup, rough adjustment, sampling, results and advanced settings/details. `PointingCalibrationTask.kt` shares the task generation, training and independent verification, saving and automatic sampling. `PointingCalibrationSetup.kt` restricts which mounting states allow calibration or adjustment. `CalibrationAlignmentOffset.kt` computes optical coordinate offsets from qualifying pairs. Both legacy phone and auxiliary routes in `ObservatoryShell.kt` open the same screen and task. `AuxiliaryCalibrationScreen.kt` is only a compatibility wrapper reusing recovery components. The former phone wizard no longer maintains parallel logic.

Carry the source and selected phone lens back into the actual push-to flow after saving. If a calibrated lens is unavailable, offer recovery. Never silently select another lens and continue using the previous relationship. The phone still implements its own short-term IMU propagation, and the auxiliary camera monitors optical motion. The shared calibration task and state make no assumption that a USB auxiliary camera has the phone's IMU.

**Minimum PC-09 coverage.** Check eyepiece without a mount, two cameras without a mount, and an auxiliary camera with eyepiece without starting phone capture. Include read-only, GOTO without SYNC and SYNC-capable mounts. Cover large fixed offsets, brackets locked after adjustment, unsecured installations, physical lens/USB device/ROI changes, screen rotation, busy capture, disconnection, cancellation, STOP, night red light, small landscape screens and 200% font size. Verify that actual push-to and telescope estimates consume the saved relationship. Checking buttons and result text alone is insufficient.

Automation and synthetic inputs establish engineering constraints and numerical paths only. Phone solve rates at night, accuracy across the sky, bracket rigidity and safe physical movement ranges still require independent WF-10/WF-11 field records.

### 2026-10-14 automation and delivery record

- Full `testDebugUnitTest` ran 986 tests with 0 failures, errors or skips. New cases covered off-axis angular separation, independent verification, separation of rough alignment and training, task generation on cancellation, invalidation before saving, interruption of automatic tasks, phone lens selection and restoration through navigation aliases.
- `lintDebug` reported 0 errors, 230 warnings and 13 informational findings. Warnings remained.
- API 34 x86_64 emulator, Stellarium enabled and sequences disabled. Merging the full run and final retest by test identity gave 44 passes out of 45 with 1 conditional skip for the native map only. The unified wizard's 8 tests checked sources, three bracket states, renewed lock confirmation, collapsed advanced settings, Back and saved-state restoration. Two selectors relying on previous wizard labels were updated. After an initial workspace switching failure, both isolated and combined retests passed. The Chinese UI also passed through the real shell. The optical-train selector assertion was limited to the dialog to avoid matching Guiding in the top status strip.
- Review of the actual shell screenshot in Chinese confirmed three first-screen choices and Advanced collapsed by default. Missing device connections or lenses did not falsely allow Start. The local screenshot is `build/tmp/pointing-camera-setup.png`.
- Detailed local report in `build/reports/wf/pointing-camera-verification.json`. Logs in `build/tmp/pointing-final-build.log`, `pointing-android-tests.log`, `pointing-android-retest.log` and `pointing-screenshot-test.log`. Keep these build artifacts out of source control.
- The standard APK uses `Build.ps1 -NonCommercial` and outputs `bin/Installer/IndigoObservatory_android.apk`. Use the adjacent `.build-info.txt` for commit and SHA-256. The delivery scope excludes merging the PR and publishing a Release. New physical lens, bracket and mount combinations remain under PC-09 field acceptance.

### Verification of the disabled-button feedback fix

**2026-10-14.** All 997 JVM tests passed. The new readiness model covered 196,608 prerequisite combinations while retaining existing capture requirements. All 12 related UI tests passed on the Chinese emulator. In the actual Shell/VM, the red blocker disappeared immediately after confirming the main telescope's eyepiece train. Tests also checked that phone + eyepiece had no external camera or ASTAP blocker, and verified the Advanced arrow and expanded state. Lint reported 0 errors. If an emulator lacked a lens with suitable manual controls, the actual missing-lens requirement remained visible without fabricating readiness. See the local report `build/reports/wf/pointing-blockers-verification.json` and screenshots `build/tmp/pointing-blockers.png` and `pointing-advanced-expanded.png`.
