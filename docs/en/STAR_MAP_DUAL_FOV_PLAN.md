# Star map fields of view and pointing sources

[简体中文](../STAR_MAP_DUAL_FOV_PLAN.md) | **English** · [Documentation](INDEX.md)

> Baseline reviewed on 2026-10-13 at `7485d04`. Dual optics configurations, celestial projection of current and target fields, sensor position angle and mosaics were implemented. This plan supersedes the M1a/M1b options. Track sources and calibration in [TODO](TODO.md) item 6c and WF-06/09. See the [remote client architecture](remote-client/README.md) for platform boundaries.
>
> See [observing workflows](OBSERVING_WORKFLOW_DESIGN.md) for ownership and interaction, and the [pointing plan](PHONE_PLATE_SOLVE_PLAN.md) for phone and auxiliary optics.

## 1. Existing conventions

| Item | Rule |
|---|---|
| Optical paths | Main and guide scopes each have their own focal length and detector or eyepiece. Either path may use a camera or eyepiece. |
| Active display | Show one current/target pair for the active path only. Default to the guide path and preserve saved preferences. |
| Shape | Circles for eyepieces, rectangles for cameras. Line style distinguishes current from target. |
| Style | Solid green for current and dashed yellow for target, using identical geometry per path. Color denotes role and cannot certify accuracy. |
| Position angle | Keep the WCS/sensor position angle convention, celestial corner projection, mosaics and rotator calibration. |
| Settings | Switch the active path in observing tools. Field settings can edit the other path without switching the display. Do not add a third circular map button. |
| Labels | Keep Main/Guide and the telescope plus camera or eyepiece name. Distinguish current field, target field, framing and pointing source. |
| Solver focal length | Write `plate_focal_length_mm` only when explicitly editing the field focal length for a guide path with a camera. Bulk preference saves leave it alone. |
| Behavior | Changing the displayed path preserves the target and capture settings and sends no GoTo or SYNC. Explicitly select and verify any new physical reference. |

[StarMapOpticsTrain](../../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/astro/StarMapOpticsTrain.kt) represents field settings. Host Rust operation `optics.computeSensorAngle` maps and calibrates rotator angles. [SensorAngleRuntime.kt](../../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/astro/SensorAngleRuntime.kt) and [SensorAngleUiHost.kt](../../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SensorAngleUiHost.kt) handle shared requests and UI evaluation. Local Android calls JNI. Remote Android and Web use `POST /api/v1/star-map/fov` with `operation:"sensorAngle"`. Field configuration and rotator calibration alone cannot establish coaxial alignment or a phone-to-telescope relationship.

## 2. Current field, target field and framing preview

Use a fresh, qualified optical fix for the active path when available. If only a connected mount’s valid readback is available, show the configured field as a mount estimate. With no camera angle measurement, draw it at position angle 0° and label it north up with angle unmeasured. Retain the reference label when crop or geometry is unconfirmed.

Evaluate field display, optical following and target verification separately. Drawing a field cannot validate an optical relationship or arrival. Celestial coordinates can be drawn without an observing site. Optical following requires a valid site and optical source. Project the target field at the selected object or show a framing preview at the screen center when nothing is selected. Use these rules in WF-09 field tests.

| Situation | Current field | Target or framing field |
|---|---|---|
| Fresh, qualified optical observation on this path | Use its reference optical axis and show source and validity. | Anchor to the selected celestial target. |
| Valid mounting relationship and attitude propagation | Show the estimated telescope direction, status and age. | Same anchor. Proximity alone cannot confirm arrival. |
| Mount readback alone | Label the mount estimate. Never claim optical verification or attribute it to an unknown optical axis. | Keep the target independent. |
| Uncalibrated phone center only | An explicit phone marker is allowed. Do not label it as the telescope’s current field. | Offer phone-to-telescope calibration. |
| No valid current direction | Omit the green current field and retain access to a new fix or calibration. | Allow browsing and framing. |
| No target selected | Depends on source availability. | Label the screen-center preview as framing. It implies neither selection nor arrival. |

Dragging moves only the map. Sky anchors stay fixed. Following is off by default. A one-finger drag pauses it. Zooming need not disable it and pointing refreshes never force a recenter. Without a valid direction, explain the missing condition when the user tries to follow or center. Never record the map center as a measurement.

Arrival requires fresh verification and a target within the effective field after allowing for the error budget. The style of the current outline does not express arrival.

## 3. Connecting optical paths and calibrations (planned)

- The working path determines which telescope to guide. Changing the display must not modify running tasks. Save the planned target, execution target and current estimate separately.
- Bind the main camera center to the actual optical-axis pixel and ROI. An auxiliary solve requires a valid relationship to the main telescope to confirm arrival there.
- Off-axis phone installations require a valid full attitude and telescope-axis relationship. Never place the main outline directly at the phone’s RA/Dec.
- Do not assume unknown centers coincide. Allow independent field planning first, then establish a relationship using a bright star or paired solves. Switching paths cannot create a calibration.
- Manage sensor roll, rotator zero offset, guide scope offset and phone mounting separately. Position angle calibration cannot substitute for axis calibration.
- Invalidate only affected relationships after a source switch, lens or mounting change, or stale fix. Update labels, current outline and Push-to together to prevent conflicting arrival and calibration states.

## 4. Preferences and compatibility

Keep `star_map_fov_mode`, `star_map_telescope_id`, eyepiece, sensor and custom keys for the main path. The secondary path keeps `star_map_secondary_*` and the active display uses `star_map_active_train`. Preserve user choices, the equipment library, position angle and mosaic settings during migration.

Version new calibration, source and quality data separately and bind them to device and optical-path identities. Never infer them from old focal lengths or connection flags. Restoring the mounting relationship cannot restore a previous arrival confirmation. Sequence entries continue to honor the release feature flag.

## 5. Work and acceptance checks

- [ ] WF-09. Use an estimate carrying identity, epoch and time, source, quality and relationship revision. Follow the framing rules above without a source.
- [ ] WF-06/09. Connect eyepiece plus phone, main camera plus phone, finder-to-main, off-axis and mirrored configurations. Show a trustworthy telescope direction without a mount.
- [ ] WF-01/03/04. Enter field settings from the map and return one level at a time. Dismissing a card by tapping empty space preserves the target, field and zoom.
- [ ] Item 6c. Complete the common eyepiece preset library.
- [ ] UX-08/10. Cover selection and deselection, dragging, pole and zenith crossings, rotation, switching paths, disconnection, stale sources and the native path without Stellarium.
- [ ] Keep regression coverage for dual paths, position angle, mosaics, preferences and solver focal length. Test that screen center is never treated as a measured direction and auxiliary alignment is never assumed.

Relevant components are `StarMapScreen`, `StarMapHud`, `StarMapFovSheet`, `StarMapFovOverlay`, `StarMapOpticsTrain` and the map renderer and bridge. All consume the same pointing estimate. They must not calculate separate calibrations.
