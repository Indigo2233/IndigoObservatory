# Guiding workspace redesign (2026-10-25)

[简体中文](../GUIDING_WORKBENCH.md) | **English** · [Documentation](INDEX.md)

## 2026-11-01 Guiding RMS after mean removal

**Source updated. Combined verification pending.** The original `GuideModule.rms`
measured squared error relative to zero, so a constant offset contributed to
RMS. The new calculation estimates separate RA and DEC means over the supplied
window, then computes population standard deviation.
`RA = sqrt(sum((ra - meanRa)^2) / N)`, with the same formula for DEC. Total
is the square root of the sum of the squared axis results. Welford updates
of central moments in Double precision prevent cancellation when small
fluctuations ride on a large offset and eliminate overflow from earlier
Float squaring. Empty windows, a single finite sample and constant offsets
all return zero variation. Population variance uses N as the denominator.

This follows `History::CalcStats` in PHD2 `src/graph.cpp`, which calls
`PopulationSigma()`. The guiding graph still computes statistics over the
latest 50/100/200 points currently displayed. Other callers use their own
history ranges. Raw errors, graphs and device correction inputs are unchanged.
New regression sources cover nonzero means, independent axis offsets,
population variance, empty/single samples, large constant offsets, small
variations over large offsets and exclusion of earlier history from the
display window. As requested, this round included no compilation, tests or
packaging. The existing build61 APK lacks this change.

## 2026-10-31 High-gain selection, lock markers and calibration parameters

**Source updated. Combined verification pending.** Field reports described
unstable automatic selection and lost-star warnings despite clear stars on
ART585C with 16-bit HCG input and 1000% gain. The lock marker followed the
star and the source of the calibration pulse was unclear. One attachment
showed diagnostics for a star with SNR 118.37 alongside a status saying all
guide stars were lost. The attachment alone cannot identify the quality
rejection for that frame.

- Candidate detection confirms the local 3×3 median signal to reject
  isolated hot pixels and their QLR plateaus. Only detection uses this
  check. Local centroids and flux retain the original measured luminance.
  Automatic selection still ranks by SNR/radius, but preference for stars
  below 90% saturation applies only to candidates scoring at least 80% of
  the top score. A noisy peak should no longer displace a much stronger
  unsaturated star. This adds no full-frame denoising buffer.
- The old saturation check covered 21×21 pixels around a candidate. A nearby
  hot pixel could mark the whole star saturated. The new check uses raw
  channels in a 5×5 core around the measured centroid. Automatic selection
  still excludes saturated stars. Once locked, a saturated primary centroid
  may continue tracking if SNR, HFD and stellar radius pass, with identity
  and flux history checks still active. Secondary stars must remain
  unsaturated to prevent flat tops from biasing multistar error. Clamp
  photometric thresholds to UInt16 bounds to avoid integer mask wraparound.
- Normal guiding matches the primary within 15 px of the last valid anchor.
  Once identity and flux history pass, the old lock-frame flux cannot veto
  the match again. Multistar matching predicts secondary positions from the
  primary displacement and searches within 5 px of each prediction. Keep
  unique matches and reject outliers. Status distinguishes missing primary,
  quality rejection, flux change and reference match failure. `GuideTrack`
  logs the reason for suspended corrections and primary data at most once
  every five seconds.
- Crosshair, square and multistar circles stay at sensor coordinates from
  the lock frame and pan/zoom with the image. Stars in later frames move
  freely inside the markers. Reselection and calibration completion
  establish new lock coordinates.
- Calibration calculates the measurement pulse from focal length, effective
  pixel size, Bin, guide rate, expected steps, travel and declination. If
  scale is unknown it uses the saved fallback. The calibration page now
  displays focal length, effective pixel size and scale, distinguishing the
  calculated value from the fallback. Progress and results show the actual
  pulse. The startup log freezes and records all inputs and their source.
  Expected steps guide planning. Target travel still determines completion.
  Fewer than four steps produce a warning.

Regression sources cover nearby hot pixels at high bit depth, amplified
Bayer noise, near-saturation ranking, tracking saturation after lock,
matching fixed references after flux changes and threshold wraparound.
At the user's request, this round involved source changes and manual review
only. Tests, compilation and packaging await a requested combined run.
Actual ART585C high-gain behavior, the attachment’s precise rejection path
and the reason for too few steps require field images and logs. Historical
results below apply only to their cited commits and packages.

## 2026-10-31 Calibration regression caused by a merge

Retesting showed that RA still began by clearing backlash. Commit `0a67770`
on 2026-10-27 had changed RA to direct westward measurement. The build 59
merge `04c524d` on 2026-10-29 retained the old calibration path, overwriting
fixed pulse planning, return by commanded duration and pulse estimates in
Settings. The fix on `main` in `E:\Unity\IndigoObservatory` restored these
behaviors, the 12-step / 25 px defaults for new profiles and result warnings.
It preserved existing settings, star ranking, touch improvements and mutual
exclusion between exposure and motion.

DEC clearance retains the October 29 short pulses, consecutive movement
confirmation in the same direction, travel limit and 20-second command budget.
Those probes are separate from fixed-pulse measurement. RA starts measurement
directly and reports zero backlash. Return is limited by cumulative commanded
time and crossing the start. Position residuals appear as warnings. The
October 28–29 sections record the implementation and checks at that time.
See [Calibration and backlash](#calibration-and-backlash) and
[PHD2 alignment](GUIDING_PHD2_ALIGNMENT.md) for the restored behavior.

Release JVM checks for guiding, OnStep pulses, numeric settings and UI
bindings passed 139 cases with 0 failures, 0 errors and 0 skips. Coverage
includes first RA motion west, camera scale determining both fixed pulses,
stopping at a return crossing, slow DEC, large backlash, excessive travel,
stop cancellation and raw image replay. Command used was
`.\gradlew.bat :app:testReleaseUnitTest --tests '*guide.*' --tests '*OnStepGuidePulseTest' --tests '*GuideNumberSpecTest' --tests '*ObservingUiWiringTest' -PstellariumNonCommercial=true -PsequenceEnabled=false -PemulatorTest=false`.
No observing hardware was connected. Field measurements remain separate.

## 2026-10-29 Excessive travel while clearing backlash

A user reported excessive travel while clearing northward DEC backlash.
On a simulated mount running DEC at 6 px/s without backlash, the previous
implementation used three full initial pulses. At the default 1200 ms
this moved about 21.6 px, rising to 90 px at 5000 ms. The first actual
calibration pulse then repeated that initial duration.

At this stage each axis started clearance with a short pulse of at most
100 ms, adjusting to 50–500 ms according to the response. Clearance ended
after three consecutive valid movements in the same direction. For slow
motion, multiple short pulses could accumulate into one measurement of at
least 0.5 px. Reversal reset the confirmation count. Progress displayed
cumulative displacement from the start of clearance. Each new measurement
checked travel. Exceeding half the calibration travel (7.5 px by default)
stopped subsequent pulses immediately and reported an error. Limits were
80 probes and 20 seconds total commanded pulse time. Travel protection
depends on a fresh exposure. Motion already produced by a probe remains.

The first measurement after clearance used the measured rate, target step
count and travel, capped by the first-step calibration pulse setting.
Later steps adapted to measured speed with the existing cumulative position
regression. Clearance samples stayed separate and the reverse return still
measured backlash quantitatively. This revision applied to RA and DEC.
Mechanical direction, actual speed and response to short pulses need
hardware tests.

Added 9 regressions covering default/long pulses, the first-step cap, 3000 ms
backlash, slow motion, reverse jitter, excessive travel, stationary timeout
and cancellation. At the default simulated 6 px/s clearance travel fell from
21.6 px to about 2.6 px. All 71 JVM tests for guiding, OnStep pulses and
numeric settings passed with 0 failures/errors and 0 skips. Android test
sources compiled and `lintDebug` passed. IMX585 raw replay measured 1792 ms of
a configured 1800 ms DEC backlash. The command was
`./gradlew.bat testDebugUnitTest --tests '*guide.*' --tests '*OnStepGuidePulseTest' --tests '*GuideNumberSpecTest' compileDebugAndroidTestKotlin lintDebug -PstellariumNonCommercial=true -PsequenceEnabled=false -PemulatorTest=false`.
No APK was generated. Real short-pulse behavior awaits validation.

## 2026-10-28 Field feedback review

A user with a cooled ToupTek 585C reported uneven frame timing during guiding
at about 1–2 seconds of exposure, and asked about calibration overshoot,
DEC backlash order and manual star selection.

- A software mount reproduced return overshoot. After passing the RA return
  origin by 0.8 px, the old logic sent 7 more pulses in the same direction.
  Both RA and DEC now stop returning at the crossing, then check endpoint
  offset and bidirectional rates. Large drift still fails calibration.
- [PHD2 `src/scope.cpp`](https://github.com/OpenPHDGuiding/phd2/blob/master/src/scope.cpp)
  measures RA west, returns east, clears DEC backlash north, measures north and
  returns south. At this revision Indigo Observatory measured RA east, returned
  west and then cleared DEC backlash north. Axis direction and return strategy
  were implemented independently. DEC clearance establishes stable motion
  before measurement.
- Automatic selection originally ranked by total flux. A regression showed a
  brighter SNR 5.2 star of radius 7.5 px outranking one at SNR 20 and radius
  1.5 px. Eligible stars now rank by SNR/radius, retaining saturation, weak
  signal, hot pixel and width gates. This is a centroid quality heuristic.
  A full photometric SNR model remains open.
- Manual selection previously required a candidate within 30 original-image
  pixels, a tiny touch target on a downscaled full frame. The UI now finds
  the nearest candidate within 24 dp on screen and passes its exact coordinates.
  Busy and no-candidate states give feedback. Only eligible detections can be
  selected. Stop calibration or guiding before switching stars.
- Frame timing is still undiagnosed. Full-frame star finding and profile
  analysis inside the preview publication lock could delay camera submission.
  Skipping history updates while correction pulses are busy may also alter
  graph cadence. New `GuideTiming` logs every 10 seconds record dimensions,
  exposure, measurement interval, camera callback sequence delta, frame age
  before analysis, star finding/analysis time, mean render time, drops and
  pulse busy state. Field timings are needed to separate capture, processing
  and graph refresh. No frame-rate fix was established here.

New JVM cases cover return crossing, star ranking and full-frame touch
mapping. Android tests cover off-center taps on downscaled previews. Existing
IMX585 raw pixels continue to verify detection, displacement measurement,
calibration and four closed-loop algorithms. Hardware and Android UI execution
remain open. No APK was generated.

Before commit, 62 JVM regressions for guiding, OnStep pulses and numeric
settings passed with 0 failures/errors and 0 skips. Android test sources
compiled and `lintDebug` passed. The command was
`./gradlew.bat testDebugUnitTest --tests '*guide.*' --tests '*OnStepGuidePulseTest' --tests '*GuideNumberSpecTest' compileDebugAndroidTestKotlin lintDebug -PstellariumNonCommercial=true -PsequenceEnabled=false -PemulatorTest=false`.
New overshoot and ranking cases failed before the fix and passed afterward.
IMX585 replay reports are in `app/build/reports/guide-fits/`.

Branch `codex/guiding-phd2` started from `967675e` and merged into main on
2026-10-25. It was validated together with the polar alignment workspace.
Guiding belongs to Capture → Guiding. Tools opens the same task. Top Back
returns to the actual caller. Equipment panels, settings and star-field zoom
unwind at their own levels. Guide camera, mount and main camera connect
independently.

## Diagnostics for a crash on entry

On 2026-10-25 a user reported process exit on entering Guiding. Their
`app(1).log` showed build 51 starting repeatedly with new PIDs but lacked
an uncaught exception stack. Build 51’s guiding page came from `5d9195a`.
The workspace described here merged in `ea58491` and shipped in builds 52/53.
Emulator checks for opening the full page by itself, navigating through the
Chinese UI, automatic landscape entry and returning after Back all passed.
The build 51 field crash still needed confirmation.

`FileLogger` now logs the full uncaught stack, cause chain and thread, then
delegates to the original Android handler even if logging fails. On Android
11+, startup records the last three system process exit reasons and statuses.
Guiding navigation logs origin and connection/exposure/run state to correlate
Java exceptions, native exits and system terminations.

All 1,165 JVM regressions passed at `661bc53ea6d0c281a6fc5c0f59eea1585be134a8`.
Android test sources compiled. Lint reported 0 errors / 298 warnings.
[Full-page run 40208691717](https://github.com/Indigo2233/IndigoObservatory/actions/runs/40208691717)
ran 12 API 34 emulator tests with 0 failures, 0 errors and 0 skips. Coverage
included standalone Guiding, Chinese navigation and Back, raw grayscale
images, image-coordinate selection and zoom markers, the full polar alignment
workflow and preview comparison.

[Full Android CI 40208830382](https://github.com/Indigo2233/IndigoObservatory/actions/runs/40208830382)
passed on the same revision.

[Signed candidate 40208623552](https://github.com/Indigo2233/IndigoObservatory/actions/runs/40208623552)
produced v1.0.9 / build 53. Download checks covered source commit, package
name, arm64-v8a, disabled sequence/emulator flags, production and Android 8
compatibility signatures, and byte-for-byte verification of frozen ZWO/libusb
libraries. The versioned APK, generic filename, checksum sidecar and build
metadata matched. SHA-256 was `6d0f041ed40c670cd9527889d5851e5c965884be63b962a2997a94048ee6226d`.
The candidate, page report and `verification.json` are in `bin/Candidates/661bc53/`.
Emulation did not establish the build 51 field exit cause. Further reproduction
required the new build 53 diagnostics.

## Settings panel and precise numeric input (2026-10-26)

The independent settings panel spans nearly the window width, capped at
960 dp. Narrow screens and large fonts use horizontally scrolling categories.
Wide screens use a sidebar. Camera, Calibration, Algorithms and Optics reuse
ViewModel state. Content scrolls independently. Close and Stop during a run
stay at the bottom. Back closes settings and returns to the guiding image.

Step count and first-step pulse limit are integers with increments of 1 step
and 100 ms respectively. Enter travel in pixels as an integer or with up to
two decimal places. Buttons change it by 1 px. RA/DEC aggression accepts
integer percentages of 10–100 and stores the original internal ratio.
Minimum correction increments by 0.01 px. Exposure and focal length also
support direct entry and fixed steps. Focal length accepts decimals. Apply
zero or an empty field to restore pixel units.

Apply or keyboard Done submits typed input after range and precision checks.
Plus/minus submits exact increments directly. Invalid entries show the valid
range and preserve the previous value. Device writes, calibration exclusion
and stop rules remain unchanged.

## Workflow

1. Use the top device controls to choose a separate guide camera and a mount
   with control enabled. Connecting the camera starts the existing continuous
   exposure workflow.
2. Start/Stop Exposure controls acquisition. Stopping cancels guiding and
   calibration while preserving the last image. Changing parameters while
   stopped leaves capture stopped. SDK start/stop and parameter writes share
   a mutex and run in the background. A stop request cancels pending restarts.
3. Settings groups are Camera, Calibration, Algorithms and Optics. Camera
   provides exposure, native gain, supported raw formats/bit depths and readout
   modes, preferring vendor-native mode lists. Format or readout changes clear
   calibration.
4. Top actions are device connection, start/stop exposure, automatic star
   selection, start/stop guiding and settings. Auto Select locks stars in the
   current image, including the last frame after exposure stops. No mount is
   needed for selection. Starting guiding requires a selected star and active
   exposure. The app tracks the chosen primary in new frames, completes
   multistep calibration if needed, then enters closed-loop guiding. Stop is
   available while waiting, calibrating or guiding. A manually selected faint
   star remains primary in single- and multistar modes and after calibration.
5. When idle, tap to select a star. Pan, pinch to zoom and double-tap to reset.
   When zoomed, Back resets the image before leaving the task.

## Calibration and backlash

New settings default to 12 planned steps, 25 px total travel and a 1200 ms
fallback pulse for unknown optical scale. Keep existing saved values. Allowed
ranges are 5–20 steps, 10–50 px and 300–5000 ms.

Measure RA west directly and return east. Clear DEC backlash with bounded
short pulses north, measure north and return south. Measurement pulses use a
fixed duration. If optical scale is known, estimate it from expected steps,
travel, guide rate and declination. Otherwise use the fallback. End at target
travel or 60 steps. The desired step count is a planning input. Return time
cannot exceed cumulative outbound commanded duration and each leg stops on
crossing its origin. DEC permits up to four additional southward nudges.
Results retain return offsets, few-step warnings, fit residuals and
bidirectional response warnings.

Calibration and normal guiding both exclude motion during exposure. Confirm
capture stopped before issuing a pulse group. Finish physical stop cleanup,
resume the camera and measure a complete frame from the new acquisition epoch.
Streaming SDKs retain startup buffer cleanup. Native ZWO Android single-frame
exposure is a separate item.

DEC reversal compensation remains an optional local extension. Uncertain
estimates reset to zero. RA/DEC algorithms, MinMove and filter parameters are
independent. Implemented algorithms include Hysteresis, Lowpass, Lowpass2,
ResistSwitch, Z-filter, Identity and the actual PHD2 PPEC core. See
[PHD2 alignment](GUIDING_PHD2_ALIGNMENT.md) for sources, differences, licensing
and verification. Hardware acceptance remains separate.

## Images, stars and charts

- Compact layout on 2026-10-26. Landscape puts the camera on the left and
  diagnostics on the right, about 36% wide and limited to 228–320 dp. Charts
  use 64–96 dp depending on available height. Portrait keeps compact charts at
  the bottom and gives remaining space to the camera.
- The star thumbnail, HFR/SNR and no-detection status stay visible. Tap star
  status for cutout, flux and energy distribution. Graph settings group sample
  count, common curve/scatter scale and correction pulse visibility. Clear and
  RMS remain beside the curve. Closing returns to the image. Settings restore
  with page state. Landscape diagnostics scroll for large fonts.
- Compact layout verification passed 47 JVM guiding regressions and all
  [13 API 34 UI regressions](https://github.com/Indigo2233/IndigoObservatory/actions/runs/40260873493)
  with 0 failures, 0 errors and 0 skips. Coverage includes portrait/landscape
  space allocation, 1.8× text, chart settings restoration, star details,
  entry and zoom. Production and Android test sources compiled. Lint reported
  0 errors. The signed candidate for hardware review was v1.0.9 build 52.
- Device checks on V2324HA / API 36 in landscape at 2800 × 1260 showed the
  camera area changing from 1619 × 191 px to 1486 × 873 px, increasing height
  by a factor of 4.57. Chart settings and star details passed entry, dismissal
  and Back checks. Signed build 52 installed over the previous app while
  retaining data. The installed APK hash matched the candidate. Source was
  `2de203a` with SHA-256 `de0be40f1dd0688f32a7bb1b337d5c56a6dc679ca31bd8a722cb23af63e67bf4`.
  Signature verification for API 26–27, 28–32 and 33–36 and protected camera
  library byte comparisons passed.
- Guiding preview remains grayscale. Bayer preview and star thumbnails
  average each 2×2 CFA cell to reduce checkerboard artifacts while retaining
  aspect ratio and sensor coordinate mapping. Full images combine luminance
  before sampling onto the display grid. Incomplete edge cells use the
  nearest complete cell. Display buffers are independent of source frames.
  Since 2026-10-27, detection and centroiding use PHD2 same-size sliding
  luminance reconstruction and local flux measurement. HFR, profile ADU and
  raw saturation still use sensor samples. Public coordinates remain in
  original image pixels. RGB devices use luminance without display white
  balance. See [color guiding validation (Chinese)](../validation/guiding-color/README.md).
- The image, original dimensions, stars, primary and diagnostics publish in
  one frame snapshot. Rendering and taps use the same reversible transform.
  Clip markers to the image. Circles, primary crosshair and square pan and
  zoom with it.
- Primary cutouts show SNR, peak, background-subtracted flux and saturation.
  Horizontal and vertical profiles center the centroid at 0, with positive
  and negative positions. Keep raw ADU plateaus for saturation checks.
  HFR always displays in px and uses background-subtracted flux within a
  12 px radius. Retain positive and negative residuals to reduce upward bias
  for faint stars. Encircled energy remains in measurement and replay data.
  Evaluate wide or clipped profiles alongside the cutout.
- Error and scatter plots share the most recent 50/100/200 points. RMS uses
  the same window. Horizontal spacing stays fixed at the selected capacity,
  so early samples occupy only their corresponding width.
- Error is displacement relative to lock along calibrated axes. Optional
  correction bars show signed pulses accepted by the device, converted to
  displacement using calibrated rates. On cancellation they represent command
  duration accepted, while physical motion may be shorter. Clear resets both
  plots and RMS.
- With guide focal length and effective pixel size, convert to arcseconds
  using `206.264806 × pixel size in μm / focal length in mm`. Otherwise use
  px. Effective pixel size includes known hardware binning. Curves and
  scatter share selectable limits of ±1/2/4/8/16.

## Validation record

JVM regressions cover multistep calibration, reverse backlash, failure without
motion, raw Bayer HFR/energy, inverse coordinate transforms, fixed chart
windows and timing around exposure stops, writes, session replacement and
stop failure. Android regressions cover raw grayscale preview, taps in unused
space and markers under zoom. Mismatched outbound/return rates and lateral
return drift each failed before additional checks and entered the final
regression suite after repair.

All 1,130 JVM tests passed with 0 failures, 0 errors and 0 skips. Android test
sources compiled. Lint reported 0 errors and 297 warnings.

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:lintDebug -PstellariumNonCommercial=true -PsequenceEnabled=false -PemulatorTest=false
```

The candidate APK used `.\Build.ps1 -NonCommercial` with the sequence entry
disabled. Build metadata tracks commit and checksum. Protected `libusb-1.0.so`
and `libASICamera2.so` matched their original workspace SHA-256 hashes. The
official ASI library was 7,042,880 bytes.

No devices were detected during this round. Android UI cases and field
acceptance with USB cameras and mounts remained open.

Hardware and release checks still cover camera connection and capture
start/stop, 8/16-bit and each readout mode, calibration STOP, lost stars and
reacquisition, DEC reversal, convergence on both axes, small landscape layouts,
large fonts and red mode. At this stage saving/restoring calibration, meridian
transforms, independent RA/DEC MinMove and local ROI centroids were future work.

## Additional regression on real FITS

User-supplied full-frame IMX585 images were used for detection, known
translations, multistep calibration and 72 closed-loop rounds each for four
algorithms. Corrections addressed secondary peaks in saturated regions,
edge stars, CFA background candidates and HFR background bias. Production
and replay use `GuideModule.solveCorrection`. See [IMX585 replay (Chinese)](../validation/guiding-imx585/README.md)
for evidence, settings, original checksums and field test limits.

All 1,145 JVM tests then passed. Android test sources compiled, lint reported
0 errors / 297 warnings and raw full-frame FITS replay passed.

After merging the latest polar alignment changes on 2026-10-25, all 1,152
JVM tests passed (0 failures, 0 errors, 0 skips). Android test compilation
and lint passed. Kept main build 51. Disabling Kotlin incremental compilation
and rebuilding fully resolved a missing incremental cache on the first run.

## Wide-screen entry crash fix (2026-10-26)

Field logs recorded `ArrayIndexOutOfBoundsException`, `SlotTableKt.key` and
index `-5`. A star sidebar appears when guiding content reaches 640 dp.
Without star data, `return@Column` in an inline `Column` caused the Compose
compiler to emit an extra end-group call. Earlier normal phone-size cases
took the narrow layout and missed the empty sidebar.

- [Forced wide-screen test before the fix](https://github.com/Indigo2233/IndigoObservatory/actions/runs/40210203746)
  reproduced the same negative `SlotTable` index with guiding fixed at
  1100 × 500 dp, no connections and no stars.
- `85d5fdb` changed the empty path to a complete `if/else` and moved populated
  content into `GuideStarDetails`, retaining star metrics and chart rules.
- [UI regressions after the fix](https://github.com/Indigo2233/IndigoObservatory/actions/runs/40210592174)
  passed 16 cases with 0 failures/errors/skips. Coverage included forced wide
  and narrow screens, Chinese landscape entry through MainActivity, device
  and settings panels, star selection/zoom, media selection and original-file
  and URI permission checks during sharing.
- Locally, all 1,166 JVM tests passed with 0 failures/errors/skips. Android
  test sources compiled. Lint reported 0 errors and 298 warnings.

Branch `codex/guide-layout-crash` started from `main` build 53. It retained
polar samples and crash diagnostics and included earlier in-app image
selection and sharing fixes. The signed v1.0.9 build 54 candidate used
commit `85d5fdb`, SHA-256 `4641e5161b1ea5692526cce31e6081066336023c07d8b713a063641fe16785b2`.
Signing and certificate rotation passed for Android API 26–27, 28–32 and
33–34. Debug, sequence and emulator flags were off. Both protected camera
libraries matched their sources byte for byte. Field retesting remained open.

## Earlier entry diagnostics branch archive (2026-10-26)

The early `codex/fix-guide-entry-crash` investigation is preserved in
`069982d`. Its final remote commit was `3e46d93`. Logs available then had no
fatal exception stack. The [emulator baseline 40208934445](https://github.com/Indigo2233/IndigoObservatory/actions/runs/40208934445)
passed both entry checks. The signed diagnostics APK from `46254ed` gathered
the device exception cause chain. Later field logs and evidence appear in
the wide-screen crash section above.

During archival we compared the earlier branch’s media picker, original
and preview sharing, crash logs and Chinese entry tests. Main included and
extended these in `661bc53`, `ccb41e6` and later changes. The merge retained
main’s implementation, FITS attachment type, process exit records and
expanded tests, adding only this historical note.

## Separate star selection and guiding start (2026-10-26)

Automatic selection only locks stars in the current image and still works
on the last frame after exposure stops. Starting guiding requires explicit
selection and active exposure. Wait for a new frame to confirm the same
target, calibrate if needed, then close the loop. Single-star, multistar
and calibration sampling all put the selected primary first. Users can stop
while waiting, calibrating or guiding. Narrow screens place icons above
labels for all five actions.

- All 50 guiding JVM regressions and
  [15 API 34 UI regressions](https://github.com/Indigo2233/IndigoObservatory/actions/runs/40264396357)
  passed with 0 failures, 0 errors and 0 skips. New synthetic camera cases
  check independent selection after stopping exposure, rejection of start
  without selection and retention of manual choice. They validate interaction
  only.
- Signed candidate build and release checks passed, retaining build 52 for
  this revision. Candidate `bin/Installer/IndigoObservatory_guide_actions_build52.apk`,
  source `bdd0d84`, SHA-256 `b41cc956db1c15b0bfbebf334cb0a72495bdbdd25e8ce23876386ff72f08e9b2`.
  Signature compatibility chain, API 33–36 and protected camera library checks
  passed.
- Updated V2324HA / API 36 in place with app data preserved and verified the
  installed APK hash. Separate Auto Select and Start Guiding buttons were
  visible. The camera retained 1486 × 873 px. Changes and validation records
  are on `codex/guide-compact-ui`.
