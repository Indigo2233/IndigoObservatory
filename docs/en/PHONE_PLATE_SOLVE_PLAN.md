# Pointing and calibration for phones, telescopes and mounts

[简体中文](../PHONE_PLATE_SOLVE_PLAN.md) | **English** · [Documentation](INDEX.md)

> 2026-10-13. Baseline checked on `main` at `7485d04`. Basic phone wide-field solving was in place. Full telescope calibration, pointing with multiple sources and reliable arrival confirmation were still pending. The feature was experimental.
> This document supersedes the earlier design that automatically stepped through L1–L5 and treated mount readback as ground truth. Follow the [observing workflow design](OBSERVING_WORKFLOW_DESIGN.md) for entry points and interaction. Track implementation under WF-05–WF-10 in the [task list](TODO.md). See the [wide-field solver plan](PHONE_WIDE_FIELD_SOLVER_IMPLEMENTATION.md) for algorithm details.

> 2026-10-14 implementation update. The status table below describes the 10-13 baseline. Work began on replacing the demonstration wizard and the old pointing source contract. See the [remaining workflow implementation record (Chinese)](../archive/2026-10-interaction/WF_REMAINING_IMPLEMENTATION.md) for evidence and gaps by item. Full WF acceptance was still pending.

> 2026-10-14 follow-up. By `5e1c136`, the app could pair real observations from phone or auxiliary cameras, establish rigid off-axis relationships for an axis or full orientation, verify them independently, persist them and use them. The user accepted the last test build and PR #8 merged into main. The new requirement was to combine both camera types in one calibration task and show mounting status and optional axis alignment explicitly. See [unified pointing camera calibration](POINTING_CAMERA_CALIBRATION_DESIGN.md) for the detailed contract and evidence. Acceptance and merge did not fill the gaps in historical field data or quantitative novice testing.

## 1. Goal and reference workflow

Once a user selects a target on the star map, the available equipment should let them push the telescope manually, run a regular GOTO or use Point & center with optical verification. The physical setup and device capabilities can differ. Share the target, calibration status, errors and return destination. Keep phone, camera, mount and accessory connections independent at all times.

Celestron StarSense Explorer offers a useful workflow. First establish the phone's relationship to the telescope, then select a target, follow the arrows, wait for the telescope to settle and use a star-field fix to confirm the target is in view. This goes beyond a compass arrow and differs from StarSense AutoAlign for motorized mounts. See the [official technology overview](https://www.celestron.com/pages/starsense-explorer-technology) and [app quick start guide](https://celestron-site-support-files.s3.us-east-1.amazonaws.com/support_files/StarSense_Explorer_App_QSG_5%20languages_2021.pdf). Multiple cameras, writing coordinates to the mount and arbitrary rigid mounting relationships are our own design extensions. We make no claim about SSE's internals.

## 2. Historical baseline and gaps on 2026-10-13

| Area | Code in place | Outstanding work |
|---|---|---|
| Phone capture | Camera2 lens and exposure capabilities, actual metadata, short-exposure bursts, star extraction and diagnostics | Night usability on multiple models, simultaneous internal/external camera operation and measured power consumption |
| Wide-field solving | Local bright-star triangle matching, runtime bucket index and cache, candidate verification, ambiguity rejection and optional IMU prior | Persistent index, on-demand loading, field success and false-solve rates, full attitude contract |
| Phone attitude | `TYPE_ROTATION_VECTOR`, attitude timeline, exposure midpoint sampling and single-direction plate-solve alignment | Full camera orientation relative to the telescope, relative gyro propagation and drift estimates. One direction cannot recover full attitude. |
| Push-to | `MotionGate`, real phone source, arrows/reticle and automatic capture scheduling | The page still constructed the source directly. Slow pushes, fine adjustment and cooldown retries had gaps. An old solve plus IMU could skip fresh arrival verification. |
| Calibration wizard | `CalibrationWizardScreen` shell for daylight, bright star and main camera steps | Sample collection, actual residuals, saving and using calibration. Demo values cannot establish completion. |
| Target library | Shared `AssetDeepSkyCatalog`, offline targets, aliases and visibility sorting | A common target and session for the main map and push-to. The native push-to map showed only a few fixed bright stars. |
| Motorized pointing | Existing GOTO, visual SYNC and main camera Point & center | Shared reference optical train and coordinate provenance. Existing precision centering does not establish automatic phone calibration. |
| Field and angle | Independent main and guide fields of view, sensor position angle and rotator calibration | Phone-to-telescope axis and guide-to-main relationships. Rotator angle calibration establishes neither. |

Review starting points include [SkyAttitudeSource](../../app/src/main/java/com/indigo/mobileobservatory/pointing/SkyAttitudeSource.kt), [PhoneSkyAttitudeSource](../../app/src/main/java/com/indigo/mobileobservatory/pointing/PhoneSkyAttitudeSource.kt), [WideFieldSolver](../../app/src/main/java/com/indigo/mobileobservatory/pointing/WideFieldSolver.kt), [PushToExperienceScreen](../../app/src/main/java/com/indigo/mobileobservatory/ui/screens/PushToExperienceScreen.kt), [CalibrationWizardScreen](../../app/src/main/java/com/indigo/mobileobservatory/ui/screens/CalibrationWizardScreen.kt) and [MountModule](../../app/src/main/java/com/indigo/mobileobservatory/mount/MountModule.kt).

At `7485d04`, the comment on `SkyAttitudeFix` described a calibrated telescope axis even though the phone implementation had yet to establish the mounting relationship. The `capabilityTier` field alone could not describe validity either. That review covered design documentation only. Refer to the latest updates above and the implementation record for subsequent work. These historical gaps do not describe the state at `5e1c136`.

## 3. Identify capabilities before recommending a path

A device's connection, ability to execute a command and trustworthiness as a coordinate source are separate questions. Keep protocol capabilities in the adapter. Ask the user to confirm physical mounting. A label like “USB main camera” or a model name cannot establish which optical train carries the camera.

| Dimension | What to establish | What it determines |
|---|---|---|
| Main telescope endpoint | Eyepiece or camera that can capture and solve. Does the reference center mean full frame, ROI or a specified optical-axis pixel? | Use a centered bright star or obtain a direct optical reference from the main telescope. |
| Pointing camera | Physical phone lens or specific auxiliary/guide device and optical train, capture and star-field solving capabilities, available sensors | Select the actual source in the same calibration task. Provide an absolute star-field fix and whatever attitude assistance that source supports. |
| Bracket | Fixed, adjustable then lockable, or impossible to secure. Can the camera keep the sky in view? | Whether calibration can be reused. A rigid off-axis mount is acceptable. Offer optional measured axis alignment for adjustable mounts. |
| Auxiliary optical train | Is the camera on the main telescope, guide scope, finder or another device? Is its relationship to the main telescope valid? | Use it as a source in the same task. Only a valid relationship allows an auxiliary solve to represent the main telescope. |
| Mount protocol | Support for connection, reading coordinates, GOTO, SYNC, tracking and manual control, each separately | Enable the corresponding actions individually. A single `connected` or `canControl` flag is insufficient. |
| Axis readout | Motor steps, position counters or auxiliary encoders, timestamps, resolution, zero position and model revision. Can it still detect motion with the clutch released? | Whether relative motion assistance is possible. These readings alone cannot establish absolute celestial accuracy. |
| Geometry and environment | Equatorial or alt-azimuth mode, site and time, active optical train, mounting revision and mechanical range | Coordinate conversion, guidance directions, validity and limits on automated sampling |

The AZ-EQ6 manual describes auxiliary encoders that can help record manual turns. The model name alone does not establish a high-precision absolute celestial reference. Check read access, enabled state, accuracy and coordinate continuity for the protocol in use. The current motor adapter queries axis positions, and SYNC can also rewrite the controller's position counters. These values cannot serve as independent encoder data. See the [AZ-EQ6 manual, §5.1](https://inter-static.skywatcher.com/upfiles/en_download_caty01353096919.pdf) and [SkyWatcherMotorAdapter](../../app/src/main/java/com/indigo/mobileobservatory/mount/SkyWatcherMotorAdapter.kt).

### Equipment combinations and recommended paths

| Current setup | Recommended preparation or calibration | Available guidance |
|---|---|---|
| Handheld phone or bracket that cannot lock | Browse the map or solve phone images without saving a fixed telescope relationship. | Phone direction assistance only. Cannot confirm that the telescope contains the target. |
| Eyepiece + fixed phone or auxiliary camera, no mount connection | Choose a source, pair a centered bright star with a camera solve and verify on another star. | Calibrated manual push-to, with phone attitude assistance as sensors permit. |
| Main camera + fixed phone or auxiliary camera, no mount connection | Choose a source, pair the two solves and point elsewhere manually to verify. | Automatic estimation of the mounting relationship, manual push-to and main camera verification. The auxiliary source works independently of the phone camera. |
| Adjustable phone or auxiliary camera bracket | Optionally measure offset or align the axes. Collect new samples and verify independently after locking. | Off-axis mounting works. Adjustment samples cannot replace calibration. An unsecured installation cannot save a relationship. |
| Any setup above + read-only mount | Keep independent optical calibration, then compare with mount readback. | Readback visualization and diagnostics. Relative assistance depends on axis telemetry. |
| Mount with GOTO and no SYNC | Move automatically for sampling or apply plate-solve corrections after GOTO. | Ordinary GOTO or applicable corrective centering. Hide write-back sync. |
| Mount with SYNC | Establish reference source, time and destination optical train before writing. | Update the mount model, then check with a separate independent observation. |
| Mount only, no verifiable optical source | Rely on initialization and alignment already completed on the mount. | Estimated mount pointing and ordinary GOTO. Do not display “Optically verified.” |

A camera may not be able to solve. SYNC support cannot guarantee mount initialization. Encoders may not report movement with the clutch released. If a prerequisite fails, offer one recovery action and keep the other available paths open.

## 4. Coordinates, observations and storage

Coordinates stored on a phone represent observations, relationships and estimates with provenance. They do not define a fourth physical coordinate system. Keep these concepts separate.

| Object | Meaning | Avoid |
|---|---|---|
| Phone camera celestial attitude | Camera center direction, image roll and mapping from pixel rays to the sky | Labeling this as the telescope axis before calibration |
| Telescope pointing direction | Optical axis of the working train, measured by the main telescope or inferred from a calibrated source | Equating it with the on-screen framing center or an arbitrary camera ROI center |
| Mount readback | Celestial coordinates calculated by the controller from its zero position and alignment model | Treating it as independent plate-solve ground truth |
| Target coordinates | Desired pointing position with epoch and object identity | Confusing it with the measured position or verified arrival |
| Calibration relationships | Intrinsics, camera-to-body relationship, phone-to-telescope axis, auxiliary-to-main train and mount model corrections | Collapsing all relationships to a constant RA/Dec offset |
| Current estimate | Direction, quality and provenance chain derived for a given instant | Overwriting raw observations or losing error and source age |

The following are design requirements. For current implementation and verification scope, see the latest implementation record.

- **Raw observation.** Capture observation ID, device/physical lens/optical train IDs, reference frame, units, exposure midpoint in UTC and corresponding monotonic time, location, actual intrinsics and crop, attitude or center, parity, quality and error. A main telescope reference must identify the optical-axis pixel. An ROI offset must never become a telescope offset.
- **Calibration relationship.** Store ID and revision, reference frames at both ends, model type (axis vector or full attitude transform), mounting/lens configuration fingerprint, input observation IDs, fit and independent validation residuals, range of applicability, validity state (valid, pending verification or invalid) and reason.
- **Current estimate.** Identify the optical train, estimate time, latest absolute observation time, relationship revisions, chain of optical/IMU/axis sources, estimated uncertainty and allowed uses. Short-term propagation must never reset the age of an absolute observation.
- **Mount capabilities and model.** Track individual commands, axis readout semantics and revisions of the model and zero position. SYNC, resetting zero or switching mode must stop relative-delta calculations that rely on an old revision.
- **Task.** Track the selected target, working optical train, execution mode and the sequence number of each move and verification. Stale asynchronous results cannot confirm an updated task.

Never write a fused estimate back into a raw observation. Reading the same coordinates from a mount after SYNC still depends on the original observation. It cannot validate that observation or the installation calibration. Averaging correlated sources as independent samples would overstate precision.

Plate solves and catalogs use J2000/ICRF. The unified mount API and current map interactions use JNOW. Adapters explicitly convert wire protocol differences at the boundary, including hand-controller paths. Alt/Az requires a time, site and refraction convention. Never mix RA hours and degrees. Propagate attitude on a monotonic clock and map it reliably to exposure time.

Choose sources by the optical train needed for the task, relationship validity, quality, age and cost. Avoid a fixed “main camera > guide camera > phone” priority. Surface conflicts and recheck them without silently switching or averaging. When recording, guiding or another operation owns the main camera, respect existing acquisition ownership. Offer to wait or choose an available reference.

## 5. What to calibrate between the pointing camera and the main telescope

Let `R_WC(t)` transform the camera's right-handed frame into the celestial reference frame at the same instant, after accounting for intrinsics, orientation and mirror parity. Let `d_W(t)` be the independently measured unit vector of the telescope's pointing direction.

```text
Main axis in camera coordinates: b_C = transpose(R_WC(t0)) × d_W(t0)
Subsequent main axis direction:  d_W(t) = R_WC(t) × b_C
```

The axis vector has only two degrees of freedom. One paired observation combining a full pointing camera attitude and a trustworthy telescope direction gives an initial solution. The camera may be a particular phone lens or an auxiliary/guide camera. Long focal lengths affect capture and solving conditions but leave the model unchanged. Use independent observations in other directions to verify errors, assess rigidity and detect flexure. The mathematics does not require three stars merely to obtain a solution.

The telescope axis by itself cannot constrain roll about the axis. To obtain a rectangular camera field's orientation or a full rotational relationship between cameras, also require full main camera WCS or equivalent attitude constraints. Two sets of RA/Dec without phone image roll cannot determine a complete all-sky transform for an arbitrary mounting angle. The shortest rotation between two vectors is insufficient as well.

Rigid off-axis installation is valid. The pointing and main cameras may image different star fields, provided their observations share a celestial reference frame and consistent timing. Lock adjustable brackets before calibration. Moving the camera relative to the telescope changes the relationship. Keep the sky visible over the intended push-to range, clear of the tube and ground. Optional axis alignment uses real paired directions to measure angular offset and components in normalized optical coordinates. Adjustment invalidates the old relationship. Sample again after locking. Do not substitute rough alignment samples for calibration and independent verification. This direction/attitude model estimates no 3D translation and cannot provide full six-degree-of-freedom extrinsics.

Reflection changes parity. An ordinary rotation or quaternion alone cannot account for it. Each ray path needs explicit reflection or parity handling. A distant daytime object can help with mounting and rough sight alignment. Independent night verification remains necessary because finite-distance objects introduce parallax and do not directly establish celestial attitude.

## 6. Guided calibration

### 6.1 Shared workflow

Enter from preparation on the star map or when starting guidance. Retain the target and return destination. Ask only about the pointing camera (physical phone lens or auxiliary camera), main telescope reference (eyepiece or main camera) and mounting (fixed, adjustable then lockable, or impossible to secure). Fill in known device and lens information automatically. The mount connection is always optional. Existing auxiliary shortcuts open this same task with the auxiliary source preselected, removing the need to find Other methods inside a phone wizard. An unsecured camera still supports its existing positioning or map browsing, without saving a telescope relationship.

The first screen offers “Use this camera to find the sky,” “On the main telescope” and “Camera bracket” with one Next action. Keep exposure/RAW format, mirror, tracking, centering error, coordinates, sample tables and matrices in advanced menus or details. Beginners should not need to choose an algorithm or understand extrinsics first. For missing optical configuration, catalogs or permissions, show a short message and an in-place action. Summarize the source → main telescope relationship and its validity directly. Expand for mounting, axis-only or roll-inclusive model and independent verification error. Distinguish “Calibrate camera to main telescope,” “Verify pointing,” “Sync mount” and “Move to target.” See [pointing camera calibration design](POINTING_CAMERA_CALIBRATION_DESIGN.md) for detailed steps and acceptance criteria.

### 6.2 Eyepiece and bright star, for either pointing source

1. Choose a currently visible bright star and have the user confirm it is centered in the eyepiece. Start at low power and use a reticle eyepiece for precise centering if needed.
2. Keep the chosen camera fixed. Once the telescope settles, capture the star field to obtain full camera attitude. Record the user's centering confirmation and exposure time. Compensate or resample if the telescope or object moves between them. Auxiliary USB capture uses its own timing bounds and optical stability checks without requiring phone sensor input.
3. After establishing the initial axis relationship, choose a bright star in a different direction. Independently check whether it is centered in the eyepiece. Save actual residuals, user-confirmed accuracy and configuration.

Optional daylight rough alignment helps with mounting only. Never imply precise completion using preset demonstration numbers. If the phone cannot capture a solvable star field, offer capture diagnostics or another reference path. A magnetic compass result cannot establish calibration.

### 6.3 Paired solves with main and pointing cameras

1. Confirm the main camera is physically on the main telescope, how the optical-axis reference pixel relates to the ROI and which lenses the two paths actually use.
2. Pair captures and solves with the telescope stable. Bring both exposure midpoints to a common time, accounting for tracking and Earth's rotation. Reject samples if the pairing error cannot be bounded.
3. Solve for the initial axis relationship and move manually to a new direction for independent verification. If GOTO and both actual references are available, offer automatic sampling moves for either a phone or auxiliary source. State the sampling range and keep STOP available throughout. Calibration never requires GOTO and must never silently SYNC.

A center-only main solve provides an axis reference only. A full rotational relationship requires valid WCS, image orientation and parity. Save match quality and independent verification with the record. Preserve the previous valid calibration on failure.

### 6.4 Auxiliary optics and mount

Select the finder or guide camera as the auxiliary source in the same wizard. Pair it with a centered bright star or main camera to establish an auxiliary camera → main telescope relationship. Users need not complete the phone path first. A successful auxiliary solve alone cannot establish main telescope arrival. Source acquisition adapters and device ownership remain independent. A shared workflow does not turn an auxiliary camera into a phone IMU source.

A mount can move between samples automatically and help track relative motion. After comparing independent optical results with mount readback, offer a separate sync action where supported. One SYNC normally corrects the model locally. It cannot replace polar alignment, a global multi-star pointing model or every hand-controller initialization step. Automatic alignment that removes manual multi-star alignment needs separate design and validation for each protocol's model.

The existing Point & center task name and instructions must make it clear that SYNC-capable adapters may write coordinates to the mount. Verify pointing alone never writes back. Explain motion and write-back behavior at the start of an automatic workflow. Avoid new confirmations at every already authorized sample point. Use an independent optical observation for final acceptance. Reading back the value just written is insufficient.

## 7. Calibration validity and selective invalidation

| Change | What remains valid | What to recalculate or verify |
|---|---|---|
| Move the telescope and phone as a unit | Rigid phone-to-telescope relationship | Current attitude and propagation error. Capture after settling as verification requires. |
| Phone loosens, shifts, is removed and remounted, or bracket is readjusted | Independent relationships such as the main camera's | Invalidate and recalibrate the phone installation. |
| Switch physical lens | Historical calibration for the previous lens | Use a verified relationship for the new lens or recalibrate. Never identify every lens only as sourceId=phone. |
| Change resolution, digital crop or ROI | Mechanical relationship may remain valid | Update intrinsics and the pixel-to-axis mapping. Withhold confirmation if metadata is insufficient. |
| Rotate the screen | Mechanical relationship and observations | Only update UI/display coordinate mapping. Do not require remounting or recalibration. |
| Change eyepiece focal length only, without changing the optical axis | Axis relationship | Update FOV, tolerances and any necessary centering checks. |
| Change star diagonal or camera mounting, add or rotate a mirror | Other unaffected optical trains | Reverify affected axis, roll and parity relationships. |
| Rotate only the camera | Ideally the axis may be unchanged | Update roll. Check the axis relationship if there is eccentricity or a shifted ROI center. |
| Absolute fix ages, sensors drift or the view is obstructed | Mounting calibration may remain valid | Downgrade the current estimate and get a fresh fix. Do not automatically delete mechanical calibration. |
| Change site/time, EQ/AZ mode, zero position, mount model or connection session | Mechanical relationships independent of the mount | Reassess celestial conversions and axis model validity. Isolate previous deltas. |
| SYNC or write axis counts | Independent optical observations and mounting relationships | Increment the model revision, prohibit differencing across revisions and verify independently. |

Report only the affected relationship and one recovery action, for example “Phone moved. Recalibrate.” Avoid making users reenter the entire setup. Persist configurations, but never automatically restore a previous arrival confirmation after a restart or unknown movement.

## 8. Guidance and arrival confirmation

Suggested states are unprepared → awaiting calibration/fix → ready to guide → moving → settled → verifying → arrival verified. Additional states cover provisional estimates and failure/retry. Show a short status and next action to the user. Keep internal state names out of the UI.

- During motion, propagate calibrated attitude briefly. The baseline phone path does not continuously capture star fields. Show the predicted direction and its confidence.
- Slow pushes, movement near the zenith and small corrections must all expire prior arrival confirmation. Do not rely solely on exceeding 1.2°/s or accumulating more than 0.8° of motion.
- Schedule a fresh observation whenever the telescope settles and verification is needed. If it stops during cooldown, wake and retry when cooldown expires, even if no further sensor event arrives.
- Require a fresh, valid, independent optical reference after this move to confirm arrival. Neither an IMU estimate near the target, an old `plateSolved` flag nor mount readback can skip verification.
- Reject exposures taken in motion, low-quality or ambiguous solves, results for a superseded task and stale observations. After failure, show a provisional estimate or retry, with backoff and limits on attempts and time.
- Compute angular separation with correct spherical geometry such as the angle between unit vectors. Avoid using `hypot(dAlt, dAz)` as an all-sky error. Direction hints must handle azimuth wrap, zenith degeneracy and the actual motion axes in EQ/AZ modes. Use hysteresis for arrival.
- Base the arrival threshold on the valid field, task requirements and total error budget. Test containment separately for circular eyepieces and rectangular camera fields. No fixed angle guarantees that every setup will include a target.
- Include at least solve error, mounting relationship error, manual centering or reference pixel error, time pairing, propagation drift and mechanical flexure. With unknown uncertainty, avoid spurious precision and green confirmation indicators.
- A stationary Dobsonian holds a horizontal direction. RA/Dec change over time and diurnal motion carries targets out of view. Capture less often if appropriate, but continue updating coordinates, separation and confirmation expiry. Never keep “Arrived” indefinitely.

## 9. Implementation order and earlier milestones

Unify navigation first, then establish the coordinate and capability contracts and real calibration that can run without a mount connection. Motorized mounts can speed up sampling. Their readback neither establishes independent accuracy nor forms a prerequisite for developing the manual Dobsonian path.

| Original milestone | Status at the design baseline | Follow-up |
|---|---|---|
| M0 Feasibility | Diagnostic capture in place. Night device matrix and field go/no-go still pending. | WF-10, solver plan P6 |
| M1 Phone capture | Basic dedicated Camera2 acquisition available without claiming the main imaging camera slot. | Metadata and concurrency ownership acceptance, WF-05/10 |
| M2 Wide-field solving | Basic implementation and runtime index present. Persistence and field data missing. | Solver plan P2–P4/P6 |
| M3 Attitude tracking | Rotation vector timeline and single-direction alignment present. Full attitude propagation incomplete. | WF-05/07 |
| M4 Calibration | Wizard shell only. No complete, usable mounting calibration workflow. | WF-06 |
| M5 Motorized automatic alignment | Existing main camera precision centering reusable. Automatic phone calibration and multi-star model not connected. | WF-08 |
| M6 Manual push-to | Arrows and automated capture in place. Telescope-axis semantics and reliable confirmation still needed. | WF-01/07/09 |
| M7 Target library | Shared offline catalog and basic sorting in place. | WF-01, improve the native map and selection context |
| M8 Multiple sources | Replace fixed L1–L5 priorities with selection by capability, relationship, quality and task. | WF-05/08/11 |

The earlier draft's 7–10 week commitment, guaranteed accuracy by equipment tier and assumption that any phone alone would work no longer apply. Actual paths depend on capture capabilities, a fixed installation and calibration evidence. Neither synthetic unit tests nor a UI shell can replace field acceptance.

## 10. Field images, accuracy and power acceptance

Use the [P6 field plan](PHONE_WIDE_FIELD_SOLVER_IMPLEMENTATION.md) and [dataset specification](phone-solve-dataset/README.md) for phone wide-field positioning. Real samples and performance baselines can be collected before a persistent index is ready.

| Item under test | Independent reference | What to record |
|---|---|---|
| Phone image attitude | Independent WCS covering direction, lens, crop and parity | Success, rejection and false-solve rates, center/rotation/scale errors and P50/P95 latency |
| Telescope calibration | Centered bright star or main telescope WCS withheld from fitting | Sample distribution, verification residuals and error versus altitude and mounting changes |
| IMU/axis propagation | A fresh independent optical observation after movement | Short-term drift, missed slow pushes, latency and continuity across model changes |
| Manual push-to | Actual eyepiece inclusion/centering and an available main telescope reference | First-attempt inclusion rate, overshoot, time and false arrival count |
| GOTO/SYNC | Another optical observation after write-back | Convergence, error, paths with and without SYNC, STOP and protocol initialization requirements |
| Power and concurrency | Fixed equipment and repeatable script | Camera/sensor active time, solve count, temperature, power use and impact on main imaging and guiding |

Collect at least 30 real sets covering multiple lenses, urban/suburban skies, moonlit and moonless conditions, and phones with limited exposures. Accept no incorrect solution in the validation set. Explicitly diagnosed failures are allowed. Telescope tests must also cover fixed off-axis installations, brackets locked after adjustment, invalidation after displacement, mirrors, different optical trains and read-only mounts.

Conserve power through events. Skip star-field capture while moving, verify on demand after settling, lower sensor frequency while idle and close the phone's Camera2 session when appropriate. Tune retention times and thresholds from measurements. Avoid fixed power promises without data. Time and error still constrain verified arrival. Do not retain a false confirmation to reduce captures.

**2026-10-14.** Phone IMU idle sampling was connected. After 5 consecutive stationary seconds, request a 100 ms period. Request 20 ms during motion and settling, explicit verification and the entire capture/solve task. Leave the slow listener active, adding or removing the fast listener as needed. Switching preserves extrinsics, the optical anchor, timeline and IMU session. Ignore transitional old samples from a different queue. A clock reversal within one queue or an actual sampling gap over 500 ms still invalidates the session. The 100 ms idle period stays within the existing 250 ms timeline limit. Slow pushes still use accumulated motion detection. All 8 new policy, timeline and attitude continuity regressions passed with the full JVM suite. Actual sample delivery, power and temperature effects still require measurement on fixed devices with a repeatable script.

Keep the repeatable script of finding 10 targets in 30 minutes followed by 20 minutes of stationary observation, then run a real 3-hour session. Cover LCD, AMOLED and lower-performance phones. Record device, brightness, temperature, charge status, battery metering availability and baseline. If no battery meter is available, avoid reporting falsely precise mAh figures. The aim is practical use throughout a night. Three hours without external power is a target for measurement, not an existing guarantee.

Screen-off voice guidance, low-power sensor wakeup and thermal fallback remain experiments. First validate Android lifecycle and camera constraints, voice accessibility and slow-push detection. Continuous guidance in the background or with the screen off is not currently promised. When capability falls, keep manual verification available and report confidence explicitly. Never silently treat a compass direction as precise arrival.

Follow the [app-wide interaction guidelines](INTERACTION_GUIDELINES.md) and use [UX-01–UX-13](OBSERVING_WORKFLOW_DESIGN.md) for acceptance. Record algorithm, hardware capability and novice usability evidence separately. Only mark the system complete when all three are complete.
