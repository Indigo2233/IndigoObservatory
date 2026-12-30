# Wide-field plate solving with the phone camera

[简体中文](../PHONE_WIDE_FIELD_SOLVER_IMPLEMENTATION.md) | **English** · [Documentation](INDEX.md)

Status at `7485d04` on 2026-10-13. Basic routing, metadata, a bucketed runtime index, blind solving, ambiguity rejection and the attitude timeline were in place. Persistent indexing, full attitude propagation and field acceptance were pending. That review updated documentation only and ran no new algorithm or device tests.

This plan covers solving the phone frame. See the [pointing plan](PHONE_PLATE_SOLVE_PLAN.md) for telescope-axis conversion, calibration validity and mount capabilities, [observing workflows](OBSERVING_WORKFLOW_DESIGN.md) for navigation and [TODO](TODO.md) WF-05–10 for cross-module work. A phone solution alone cannot confirm that the telescope is on target.

## 1. Scope and routing

The initial goal is offline wide-field (WF) solving with bright stars on the phone’s physical rear lenses. The same engine serves 14, 24, 35 and 50 mm equivalent lenses. Use the actual Camera2 focal length, active sensor region, crop and output dimensions for that exposure.

The table describes the unified design and `PlateSolveRouting` rules. Standalone solving and precision centering call sites still need individual integration and end-to-end checks. Routing tests alone cannot establish coverage of every entry.

| Input | Engine | Rule |
|---|---|---|
| Physical phone lens | Phone WF | Always use local bright-star geometry. |
| External camera with valid focal length | ASTAP | Use the installed D20/D50 database and actual pixel scale to supply a field estimate. |
| External camera with missing or invalid focal length | Parameter review | Request a valid focal length and actual pixel size. |

The phone path must never fall back to ASTAP, D20 or D50. For uncertain candidates, return a diagnostic failure without coordinates.

## 2. Output contract

`WideFieldSolveRequest` supplies star detections, image dimensions, initial field, observation time, site, bright-star catalog and an optional IMU prior. `WideFieldSolveResult` returns the following.

- J2000 image center in `raDeg` and `decDeg`.
- `rotationDeg` in `[0, 360)`, defined by the image Y axis relative to celestial north.
- Actual angular width and height in `fovWidthDeg` and `fovHeightDeg`.
- Pixel scale in `arcsecPerPixel`.
- Quality including matched star count, RMS residual, confidence, IMU use, blind fallback and elapsed time.
- Failure type covering capture failure, too few stars, bad lens metadata, no candidates, high residuals, ambiguous candidates and device motion.

The public `PlateSolveResult` quality display should agree with this result. WF-05 defines the full cross-source contract. A phone solution cannot be relabeled as a calibrated telescope direction.

**Remaining output requirements for WF-05/06**

- Define image axes, positive rotation, image parity and the pixel-to-camera-ray mapping. Supply or reliably reconstruct full camera attitude. The RA/Dec center alone cannot calibrate an arbitrary off-axis installation.
- Bind the result to the physical lens, optical path and reference pixel, intrinsics and crop revision, mid-exposure time and clock reference. Screen rotation must preserve the physical mounting relationship.
- Model reflection explicitly. A plain rotation cannot represent it. An incomplete result can locate the image but cannot complete a mounting calibration requiring roll.
- Preserve original quality, uncertainty, failures and ambiguity. Store propagated pointing separately and retain the absolute solve time.

## 3. Lens and field model

Each `PhoneSkyCaptureResult` retains the following metadata.

- Logical and actual physical camera IDs.
- `LENS_FOCAL_LENGTH` and `SCALER_CROP_REGION` from the capture result.
- Physical sensor dimensions, active array, sensor orientation, output dimensions and RAW/YUV format.
- Mid-exposure timestamp, actual exposure and ISO.

Use the active array, capture crop and output aspect ratio together to determine the effective sensor size. The initial angular field is

```text
FOV = 2 × atan(effectiveSensorSize / (2 × focalLength))
```

Search approximately ±15% in scale around that estimate. After checking all detections, fit the center, rotation and scale. Between extraction and matching, prefer Camera2 `LENS_INTRINSIC_CALIBRATION` and `LENS_DISTORTION` to undistort star centroids with the Brown–Conrady model. The image and overlays stay in their original coordinates. Request HAL distortion correction off. If that is impossible, check the capture result to avoid correcting twice. When calibration data are unavailable, keep the original coordinates and record this in diagnostics.

The capture diagnostic JSON stores this metadata. FITS retains the focal length, exposure and camera ID. `CameraFovCalculator` tests cover a full frame, digital crop and 16:9 output.

## 4. Solve modes

### 4.1 All-sky blind solve without an IMU

The baseline must work without an IMU.

1. Remove the background, suppress hot pixels, extract stars and calculate centroids.
2. Select 12–24 well-separated stars ranked by signal-to-noise ratio.
3. Project them onto the camera unit sphere and form triangle side-length invariants.
4. Query the all-sky bright-star triangle index for candidate attitudes.
5. Check all detections against nearest neighbors, fit center, rotation and scale, and compute residuals.
6. Return a result only if match count, residuals and separation between the best and runner-up candidates meet their thresholds.

`BlindWideFieldMatcher` builds runtime triangle indices for WF-A/B/C and a spatial verification index, cached by catalog object. This avoids a full catalog walk per frame. The first build creates all buckets. Measure cold-start cost before implementing persistence and lazy loading. Candidate clustering and ambiguity rejection have synthetic tests. The real-sky false-solve rate still needs measurement. Field and performance baselines can begin before P2 optimization finishes.

### 4.2 Optional IMU prior

Use IMU data only to restrict the local search, speed it up and suggest rotation.

- Set the prior range using field size and uncertainty in center and rotation. Progressive rotation relaxation and all-sky fallback exist. Tune sensor reliability and ranges with real images.
- Fall back to all-sky blind solving when local matching fails.
- Rely on image verification even when the prior is off by 30° or 90° or affected by magnetic interference.
- `TYPE_ROTATION_VECTOR` cannot establish absolute celestial coordinates. A plate solve establishes absolute attitude.

`ImuAssistedWideFieldSolver` provides hints through the common WF entry.

## 5. Catalog and geometric index

The APK includes a subset of HYG v4.1 to approximately magnitude 6.

- Data in `app/src/main/assets/catalog/phone_hyg_v41_m6.csv`.
- CC BY-SA 4.0, documented in `THIRD_PARTY_HYG.txt`.
- Regenerate with `tools/generate_phone_bright_catalog.ps1`.

Runtime selection uses WF-A for diagonal fields ≥70°, WF-B for the remaining fields ≥45° and WF-C otherwise. It generates all three on first use. The following ranges describe the planned overlapping persistent resources in P2. Binary assets were pending at this baseline.

| Bucket | Diagonal field | Lenses |
|---|---:|---|
| WF-A | 70°–125° | Ultra-wide, approximately 14–20 mm equivalent |
| WF-B | 45°–90° | Approximately 21–35 mm equivalent |
| WF-C | 25°–60° | Approximately 35–50 mm equivalent |

Adjacent buckets overlap. Load only the current bucket and necessary neighbors. Record HYG version, magnitude limit, pattern count, collision statistics, format version and file size during generation.

## 6. Images and short exposures

- Solve a single frame directly when enough bright stars are available.
- On devices limited to 0.5 s, capture 8–16 consecutive frames and stack within the same Camera2 session.
- Suppress hot pixels, combine robustly and detect frame shifts. Exclude frames with obvious motion.
- Keep originals, stack, star overlay and diagnostic JSON to distinguish acquisition, extraction and matching failures.

## 7. Phases and acceptance

### P0. Interface and routing

The rules are implemented. Entry points still need review.

- [x] Define the WF request, result, quality and failure models.
- [x] Route built-in phone lenses only to WF and remove the ASTAP fallback.
- [x] Select ASTAP in `PlateSolveRouting` for external devices with valid focal length, without a 200 mm minimum.
- [x] Test short external lenses, the 200 mm boundary, invalid focal lengths and 14/24/35/50 mm phone routing.
- [ ] Check standalone solving, polar alignment, precision centering and new reference camera entries for shared routing and optics. Independent ASTAP calls need separate inspection.
- [ ] Complete WF-05/06 contracts for full attitude, reflection parity, time reference and reference optics.

### P1. Lens and field metadata

- [x] Read the actual focal length and crop for each capture.
- [x] Preserve logical and physical cameras, active array, output dimensions, orientation and mid-exposure time.
- [x] Compute the field dynamically from the crop and output aspect ratio.
- [x] Generate diagnostic JSON.
- [ ] Check physical subcamera IDs on real multi-camera devices.

### P2. All-sky bright-star index

- [x] Build runtime triangle buckets, spatial verification index and per-catalog cache.
- [ ] Provide a reproducible index generator and WF-A/B/C binary resources.
- [ ] Load one or two buckets lazily by field size.
- [ ] Measure collision rate, candidate count, index size and cold-start memory.

### P3. Blind solving without IMU

- [x] Implement triangle candidates, attitude fitting, verification against all stars and quality output.
- [x] Test synthetic fields without an IMU.
- [x] Cluster leading candidates and reject ambiguity. A synthetic test covers two similar fields far apart on the sky.
- [ ] Extend the synthetic suite to rotation, crop, noise, missing stars and false detections.

### P4. IMU acceleration

- [x] Use mid-exposure attitude for center and rotation priors, relaxing constraints and falling back to blind solving after a failed local search.
- [x] Log prior center and rotation, IMU use and blind fallback.
- [ ] Record search radius and timings for local and fallback stages. A bad prior must never mask ambiguity or a wrong solution.
- [ ] Test fallback with 30° and 90° errors and magnetic disturbance.

### P5. Relative attitude tracking

- [x] Store rotation-vector direction samples in `AttitudeTimeline` and sample at mid-exposure. Full gyro integration and drift modeling are still pending.
- [ ] Recover full attitude from a solve and propagate it to the present with a reliable clock mapping. Estimate drift and source age explicitly.
- [ ] WF-07 requires a fresh solve after settling. The basic gate is about 400 ms. Cover slow motion, fine adjustment, scheduled retry after cooldown, motion during exposure and failure backoff. Tune thresholds on devices.
- [ ] Use a valid phone-to-telescope relationship for telescope pointing. Require independent verification after this move, even with an earlier `plateSolved` result or IMU prediction.
- [ ] Monitor accumulated drift and vibration and suggest a fresh solve.

### P6. Field acceptance

- [ ] Collect at least 30 sets spanning approximately 14/24/35/50 mm, urban and suburban skies, Moon present and absent, and phones limited to 0.5 s.
- [ ] Use desktop ASTAP W08 or astrometry.net only to generate test reference WCS.
- [ ] Measure success rate, false solves, center, rotation and field errors and elapsed time.
- [ ] Require zero false solves in the acceptance sample. Diagnosable failures are allowed.

## 8. Evidence and limits

Source tests cover lens routing boundaries, cropped fields, synthetic star fields without an IMU, ambiguity and basic attitude and motion gates. They do not establish complete telescope calibration, slow Push-to arrival detection, navigation or on-sky accuracy. The original documentation review did not rerun the build or tests.

The P6 report for at least 30 real sets is still pending. See [hardware checks](../testing/HARDWARE_SMOKE_TESTS.md) and the [field dataset](phone-solve-dataset/README.md). Start collection and measurement before persistent indexing. Separately report cold and repeated solves, memory and P95 time. Compare the same inputs before and after optimization. For telescope and mount closed-loop tests, follow the [pointing plan](PHONE_PLATE_SOLVE_PLAN.md) and use an independent optical reference. Mount readback alone cannot establish accuracy.
