# Solar line scanning and reconstruction

[简体中文](../SOLAR_SCAN_IMPLEMENTATION.md) | **English** · [Documentation](INDEX.md)

First implemented on 2026-11-27. Slit centering was updated on 2026-12-01.

This document covers capture ROI, manual reconstruction, supervised repeat scanning and archiving from the [original technical plan (Chinese)](../archive/2026-12-solar/SOLAR_SCAN_RECONSTRUCTION_PLAN.md). Bidirectional scans still require calibration and field acceptance on the actual equipment.

For page responsibilities, preview controls and history, see the [interaction plan](SOLAR_SCAN_INTERACTION_PLAN.md).

## Select a spectral line during capture

1. Open **Capture**, start a monochrome live preview and turn off auto exposure.
2. Open **⋮ → Solar line scan → Auto-select spectral line** in the upper-right corner of the preview. The app fits the current raw monochrome frame and draws a proposed ROI. It leaves a margin along the dispersion axis and preserves the field along the slit.
3. Tap **Apply ROI** below the preview. To refine the region first, choose **Adjust ROI** and apply it in the capture settings.

## Manual trials and timed repeat scans

1. On **Live scan**, tap **Prepare manual trial**. Watch the preview. Adjust north or south, then move east or west to place the slit just outside the starting limb. You can also use the hand controller. Positioning is not recorded.
2. Wait for the mount to settle and tap **Start recording**. Once recording is active, hold a direction button or use the hand controller to sweep across the disk.
3. When the spectrum darkens beyond the opposite limb, stop moving and tap **End recording**. Select **Reconstruct this SER** to open the source recording.

You can start a timed trial directly. Before a supervised repeat scan, complete both a timed westward and a timed eastward trial in **Timed trials and sweep calibration**.

If the Sun is obscured or the camera is disconnected, use **Mount motion test** in the same panel. Wait for any current recording to finish and its file to close. Keep solar tracking on, select R6 or R7, then choose east or west. The mount moves for about 10 seconds. The app sends a stop command, checks that the mount has settled and displays the coordinate displacement. This test needs no limb positioning and creates no SER file or bidirectional calibration record.

1. **Prepare the equipment.** Fix the monochrome camera’s ROI, exposure and gain in Capture. Orient the slit north–south and connect an OnStep equatorial mount. Tap **Set solar tracking** in Live scan and wait for confirmation. The two available rates are R6 and R7. Actual speed depends on firmware and setup. The mount must report precise coordinates, motion state and speed. After a trial starts, the app checks displacement to verify the scan speed.
2. **Calibrate both directions.** Start westward just outside the eastern limb, and eastward outside the western limb. Position the slit using the live spectrum. Before recording and again before motion, the app checks coordinates, starting side, an east–west offset of 15–40′ and a north–south offset within ±10′. Tap **End trial** after crossing the disk. Each timed trial is limited to 12 s. Once settled, make the reverse trial from the same position. For each direction, the app retains the duration, endpoints relative to the Sun and original recording for the current process.
3. **Start near either calibrated endpoint.** Corresponding endpoints may differ by up to 4′ east–west and 1′ north–south. With auto-centering off, each sweep targets the opposite trial’s starting point. Duration depends on the speed measured in that direction and the current starting point. Enter 2–200 sweeps or choose 2, 4 or 6. One crossing counts as one sweep. An odd count ends on the opposite side. Available storage further limits the count. Recalibrate after a change in tracking mode, camera settings, connection or pier side.
4. **Stay at the telescope.** SER writing starts before motion. Each planned movement is at most 12 s. With app timing, the measured duration includes the time it takes to send the stop command. After settling and file closure, Rust checks low-signal frames off the disk, signal continuity across the disk and the transverse illumination profile. Keep at least 8 pixels of margin on each side. During east–west motion, the app checks the east–west position and north–south error relative to the Sun. An out-of-bounds position, dropped or missing frames, insufficient coverage or failure to settle ends the task and preserves the recorded SER. The default mode checks north–south offset only. Enable optical monitoring or auto-centering under [Live scan → Slit centering](#slit-centering).
5. **Review the batch.** After all sweeps are captured, MJSol’Ex reconstructs and commits each in turn, correcting the orientation of return sweeps. Expand a recent batch to open individual outputs. Completed results remain accessible if a later reconstruction stops. Records contain measured endpoints, motion time, the disk signal interval and lateral margins. The spectral window checks coverage. Field data are still needed to assess on-disk speed stability and changes along the dispersion axis.

**Keeping originals.** Supervised scans keep source SER files by default. At confirmation you can choose **Keep sampled FITS and delete original SER**. Each production sweep gets a 16-bit FITS containing the nearest pixel in every slit column of every frame along the fitted line and chosen offset, in capture order. It supports later image correction. Reselecting the spectral line, changing the sampled wavelength or making two-wing images from the spectrum requires the original SER. The app deletes each source only after committing and verifying that sweep’s outputs. It keeps the trial and extra auto-centering calibration recordings. Reserve enough space for the entire batch of originals during capture.

**Stopping.** Tapping **Stop task**, leaving Live scan or sending the app to the background cancels the task and sends a stop command. With firmware timing the mount also stops when the pulse expires. With app timing, stay at the mount and stop it directly if the connection drops or the app exits. After global **STOP**, check that the mount has settled and verify tracking before continuing. During the first hardware run, verify that both sweeps clear the disk, test settling, stopping and disconnect behavior, and check clearance over the entire round trip.

**Frame timing.** The app estimates intervals from receipt times. Off-disk frames establish the typical rate before motion. At least 8 fps is required. During motion the interval limit is 1.75 times the typical interval, with a minimum limit of 16 ms. Analysis rechecks on-disk intervals. Frames dropped during writing, out-of-order timestamps and persistent loss of new frames abort the task. Interval errors report the measured interval and the limit. To avoid mistaking a single bright point for a limb, disk detection requires signal in at least three adjacent pixels along the slit. If the on-disk signal breaks, the app shows the first abnormal frame and consecutive low-signal count, and retains the SER.

Timed sweeps tolerate brief low-signal runs based on the measured rate. Each run may last about 25 ms at most. The total frame allowance per sweep is three times that per-run limit. The original file retains dim frames. Bidirectional calibration and repeat coverage records show their counts.

**Find solar disk center** requires a clear spectrum with space at both ends in the preview. The app probes both east and west limbs, returns to their midpoint and checks the line length. It then probes north–south to determine the optical direction and center the disk. Movement is limited to short steps with coordinate readback. After settling, the app syncs the position to the Sun’s center and clears the previous bidirectional calibration. Signal loss, abnormal motion or reaching a search limit stops the task. **Stop task** is available throughout.

### A timed east or west trial returns immediately

Check the message next to the buttons first. If no camera is connected, connect the main camera and resume live preview. If the mount reports another rate or a fault, check the hand controller’s rate or error code before retrying. A failed preflight logs the expected rate and raw `:GU#` reply.

Some classic OnStep firmware uses a separate timed-pulse rate. For example, `Npz/EW160` in a `:GU#` reply means timed pulses at R1, manual motion at R6 and no fault. When firmware reports a separate R0–R2 pulse rate and confirms manual R6 or R7, the app uses manual movement commands for timed trials and supervised sweeps. It times the move, sends stop and checks for settling. Auto-centering requires R4 timed pulses. With app timing, slit centering offers **Measure only** or **Off**. See [OnStep rate settings](https://github.com/hjd1964/OnStep/blob/285e196a1bf48ea8064904d237d8887052fe0d51/Guide.ino#L353-L368).

Firmware sharing a rate between manual motion and pulses can time sweeps on the mount. OnStepX status includes a saved guiding preset. The app checks actual speed from coordinates during the scan. Repeat both calibration trials after changing the timing method, tracking, pier side or other calibration conditions. Multipliers vary with firmware, so the UI shows R6/R7. See the [OnStep motion commands](https://github.com/hjd1964/OnStep/blob/285e196a1bf48ea8064904d237d8887052fe0d51/Command.ino#L1301-L1338) and [OnStepX motion commands](https://github.com/hjd1964/OnStepX/blob/8880c7e3eacdc12cf7521843d08846a64a33205a/src/telescope/mount/guide/Guide.command.cpp#L26-L74).

On an OnStep alt-azimuth mount, manually sweep in Capture, record monochrome SER and reconstruct offline. Supervised sweeps use timed RA motion and pier-side readback. Automated alt-azimuth scanning would require coordinated altitude and azimuth motion for the observing time and site, plus an assessment of field rotation during the sweep.

## Implemented features

- The Capture overflow menu, Tools and SER media actions open Solar line scan. Back follows the existing navigation stack.
- Manual reconstruction accepts an in-app SER and the automatically fitted line. Select a neighboring absorption line in the mean spectrum or fine-tune the sample position by pixel offset. The pinned MJSol’Ex Rust core handles fitting, sampling, correction, framing and PNG/FITS encoding.
- Reconstruction settings cover band orientation, automatic or manual reference width, scan-row alignment, periodic mount jitter, synthetic flat strength and a real flat from an in-app SER. Settings persist across restarts. The manifest records user settings, effective parameters per sweep and the corrections Rust actually applied.
- Outputs include display PNG, linear PNG, linear 16-bit FITS, CLAHE enhancement, negatives, simulated eclipses, hydrogen/calcium/helium palettes and qualitative Doppler contrast. Controls include wavelength, signed dispersion, wing offset, prominence enhancement and disk crop factor. All outputs are staged and verified before a directory rename commits them.
- The manifest records source identity, actual frame count, line fit, manual line selection coordinates, settings, direction, outputs and source disposition. Output paths are updated when the staging directory is renamed.
- Bidirectional simulation and its motion model live in the JVM tests. They generate SER data with a curved absorption line and asymmetric disk markings.
- Preferences store scan and reconstruction settings. Committed manifests restore task history.
- At startup, maintenance recovers staged results with manifests, clears incomplete staging directories without manifests and resumes interrupted post-commit source handling. Uncommitted originals remain for inspection. Restarting does not publish a result twice.
- Policies allow keeping the original, moving it to trash after commit or deleting it after commit. File identity and cancellation are checked under exclusive access.
- Normal and recovery paths use the same source handling. Each required output is leased before checking its size and SHA-256, through the end of source handling. Older manifests without digests use PNG/FITS format and dimension checks. Missing, truncated or changed outputs, incomplete disk coverage or overlap with acceleration or deceleration preserve the original.
- Automatic handling, renaming, trash and expiry use the same per-file media leases. Sharing the first frame of a FITS sequence leases the frame and the directory for 15 minutes beyond the share result so the recipient has time to read it.
- The system reconstruction budget uses `availMem - threshold` from `ActivityManager.MemoryInfo`. An unavailable reading and a verified zero are distinct. The manifest records initial headroom, first sample time, successful sample count, maximum sampling interval and whether disk geometry was corrected.
- Rust checks cancellation before and after every output. Kotlin rechecks task state before publishing the manifest or handling originals. Automatic disposition gets a recovery permit before background work begins and uses it when committing. STOP revokes it before requesting coroutine cancellation. The worker records completed actions and retained originals in the manifest. Missing permission preserves the source.
- Startup maintenance still handles legacy simulation `.ser.partial` and `.ser.sealed` files and completion markers. A partial file without a marker but with an intact timestamp trailer stays in place for inspection.
- The Android GUI of MJSol’Ex is a separate Cargo feature. Gradle applies `patches/mjsolex-core-only.patch` idempotently. Solar JNI disables that feature to keep eframe, winit, egui and the upstream Android activity out of the APK.
- Hardware coverage checks use MJSol’Ex windowed averaging and single-frame monochrome column sums. Gradle applies two separate patches after the core patch.
- Manual reconstruction and live scanning wait for startup maintenance to finish legacy partial cleanup, staged recovery and pending disposition checks before accessing task files.
- Preview requests use monotonically increasing generations. File and generation are checked in the same state update. Editing keeps reconstruction settings as a draft. Only starting a manual reconstruction or repeat task after preflight updates the last-used preferences.
- Trash timestamps are written before the move, allowing a safe retry after interruption. Background expiry skips media under lease or with open file descriptors.
- The first move to trash records `trashedAtUtc`. WorkManager checks daily and once on app startup. Only timestamped entries at least seven days old are deleted. Legacy entries without timestamps remain.

## Validation scope

- Automation covers parameter preflight, off-disk margins, motion profiles, synthetic SER, line detection, reconstruction outputs, atomic commit and trash cleanup.
- Regressions cover preserving originals on missing, truncated or changed results, handling verified outputs, rechecking blocked originals on restart, retaining the first closed SER on cancellation, zero versus missing headroom, passing real flat parameters into Rust and canceling after the first export. Further cases cover chord length along the spatial axis, JNI order on observer exceptions, stale previews, saving settings only on start, both orderings of leases and exclusive access, waiting for startup maintenance, preserving busy trash entries and startup cleanup and atomic publication of hidden partial files.
- Field tests on the intended hardware are pending for camera recording, direction reversal, settling, global STOP and recovery from power or connection loss.
- The original implementation record references MJSol’Ex revision `2b047d9`. See the [submodule](../../app/src/main/rust/mjsolex) for the revision in this tree and [solar_scan](../../app/src/main/rust/solar_scan) for the thin JNI layer. Kotlin handles calls, cancellation, progress, manifests, source handling and media archiving. Rust handles spectral fitting and SER reconstruction. Pixel-by-pixel comparison against desktop MJSol’Ex requires the same real SER sample on both sides.
- Hardware tasks capture the whole batch before reconstructing each sweep. Long-session memory use and temperature need field validation.

## Automated results from the first implementation

- JVM ran 1,604 tests in 296 suites, with zero failures, errors or skips.
- Android `compileDebugAndroidTestKotlin` passed. No Android device was connected for instrumentation.
- `lintDebug` passed with zero errors. Warnings included existing issues, allocatable-space API suggestions and string pluralization.
- `Build.ps1 -NonCommercial` produced an ARM64 APK, version 1.0.12, versionCode 66, including the non-commercial Stellarium assets.

## Slit centering

Go to **Tools → Solar line scan → Live scan → Slit centering**. Start with **Measure only**. Run a trial in each direction, then start repeat scanning. After each sweep open **Centering details** to see drift along the slit in pixels. In this mode the mount performs only the original east–west sweeps. Restarting the app resets centering to **Off**.

This feature is for supervised repeat scanning with just the main SHG camera. The raw spectrum has one slit-position axis and one wavelength axis. The sweep supplies the other spatial dimension of the disk. The two visible limbs give the midpoint of the bright segment along the slit. Compare that midpoint with the same-direction trial at the same fraction of the disk crossing. Separate references avoid mistaking chord-length changes, slit tilt or reversal backlash for drift. Changes along the wavelength axis cannot justify a declination move.

- **Off (default)** keeps the existing RA trials in both directions, coverage checks and SER reconstruction.
- **Measure only** records offset relative to the reference, valid samples and reliability. It identifies clipping, clouds, multiple bright segments or insufficient samples.
- **Auto-center** adds one calibration round trip before each batch and retains both extra SER files. The mount makes a bounded Dec probe off the disk, settles and scans. It returns in Dec on the opposite side, then scans back. Images verify the return and the first production sweep begins on the original side. Only between production sweeps, with a reliable signal above the noise floor, can a bounded correction occur. The next sweep checks its effect. Indistinct response falls back to measurement. Unexpected settling, position or equipment status stops the task and keeps originals. Re-estimate after optical or calibration changes. No separate disk camera or two-axis guider calibration is required.

Each sweep pairs seven positions from 20% to 80% across the disk with its same-direction trial. At least five must span the early and late portions and agree on the displacement of both limbs. The calibration response must be distinguishable and the return within one pixel of the reference. Each correction limits individual pulses and total endpoint displacement. If the next sweep shows no improvement, the batch issues no further correction pulses. The last sweep only measures.

If capture or spectral analysis fails after a northward probe, the app reads the mount again. It attempts a single southward return and checks readback only if the same mount remains under task control, is stopped at a known off-disk endpoint and shows the expected Dec change. **STOP prevents any new return move.** An uncertain endpoint or return prompts a Dec check. A lost acknowledgment never triggers a repeat southward command.

Live scan shows the current mode and limb offset. A fallback records the reason and whether it occurred at preflight or after a particular sweep. Each sweep records the selected mode and actual capture mode. If sweep 2 shows no improvement, it retains Auto-center with the reason and sweep 3 begins Measure only. Within-tolerance automatic sweeps still count as Auto-center. Older records with only the user’s selection show that the actual mode was not recorded.

The design draws on [Sol’Ex line-by-line reconstruction](https://solex.astrosurf.com/sol-ex-processing-en.html), [JSol’Ex limb diagnostics](https://melix.github.io/astro4j/latest/en/jsolex.html) and [PHD2 calibration and backlash checks](https://openphdguiding.org/man-dev/Basic_use.htm). It reuses MJSol’Ex monochrome column profiles, bidirectional trials and the exclusive OnStep motion session. Guiding matches stars in a two-dimensional field. Here the two limbs supply a one-dimensional position.

Each sweep still fits a spectral line from its mean spectrum along the dispersion axis. Per-frame wavelength adjustment needs a reliable independent wavelength reference and tests that it preserves real solar Doppler shifts. This awaits separate validation.

### Reading Centering details

| What you see | What to check |
|---|---|
| Open and filled points | Open points show the same-direction trial and filled points show this sweep. Nearly overlapping curves with a common slope indicate consistent positioning along the slit. Signs follow image pixels. The UI also shows actual north or south motion in arcseconds. |
| Gaps or a clipped limb | Gaps indicate missing measurements. Check both ends of the slit in the spectrum preview. Recenter or enlarge the ROI, leave at least 8 pixels on each side and repeat both trials. |
| Unclear response or no improvement | Measurement continues and automatic correction pauses for this batch. Select the direction and sweep in details, then inspect the named SER for cloud or clipping. Repeat the trials after changing the mounting orientation. |

### Field verification

1. Start with **Measure only**. Use the same ROI and camera settings for east and west trials and a repeat batch. Compare all seven positions with the same-direction reference. Slit tilt should affect both curves similarly. Check for clipping if too few measurements are valid.
2. Select **Auto-center**, stay with the equipment and check clearance on both sides. Retain the additional trial recordings separately. Check the Dec readback, return position and original starting side, then review production curves. For new residuals after reversal, check motion direction and whether the next sweep improves. Repeat east and west trials after optical, camera orientation or bracket changes.
3. Obscure one limb during preflight and again during production scanning. Check saved records for when and why each fallback occurred. After global STOP, check for any new mount motion commands. If asked to check Dec, compare mount readback with the trial position before starting a new batch.

At the time of the centering update, 1,691 JVM tests, six solar Rust tests and an API 34 emulator UI test passed. Synthetic SER covered +4 pixels forward and −3 pixels in reverse along the slit, independent dispersion changes and one-sided obstruction. The Chinese UI path from the home page through Tools and Solar line scan to Live scan was exercised. Real accuracy, backlash and stopping behavior still require the field checks above.
