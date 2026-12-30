# Guiding and PHD2 source alignment (2026-10-27)

[简体中文](../GUIDING_PHD2_ALIGNMENT.md) | **English** · [Documentation](INDEX.md)

Upstream is <https://github.com/OpenPHDGuiding/phd2>, pinned to
`70e9fd178b3122b6553646c60f462cb09335dcc5`. This work started from `a8f20a9`
after PRs #26 and #27 merged. It covers the calibration state machine, motion
and exposure timing, and seven guiding algorithms. On 2026-10-31 we restored
the calibration state machine overwritten during the build 59 merge.
The resulting workflow follows.

The high-gain star selection and lock fixes added on 2026-10-31 are in the
source and await a combined verification run. See the
[guiding workspace](GUIDING_WORKBENCH.md#2026-10-31-high-gain-selection-lock-markers-and-calibration-parameters).
They separate automatic selection from tracking an already locked, saturated
star, check saturation in the core’s raw channels, confirm local candidates
against a median and keep the lock marker at fixed reference coordinates.
Local candidate confirmation and multistar matching guided by primary star
motion are Android implementations. Full upstream selection and multistar
state-machine parity has yet to be established. Each numerical reference
and regression result below is a historical record for the indicated revision.

## Calibration

Based on upstream `src/scope.cpp`, `src/scope.h` and `src/calstep_dialog.cpp`.

- Measure RA westward, then return east. Clear DEC backlash northward,
  measure northward, return south and make limited southward nudges.
- Measurement pulses have a fixed duration. When pixel size, Bin and focal
  length are known, estimate duration from image scale, desired steps, guide
  rate and declination. Round up to 50 ms and clamp declination for this
  calculation to ±60°. Use a fallback pulse when optical scale is unknown.
- End measurement at the target displacement or after 60 steps. New profiles
  default to 12 desired steps and 25 px. Keep saved step and travel settings.
  Response equals cumulative displacement divided by cumulative commanded
  duration. Record the multipoint fit residual separately.
- Total return time cannot exceed total commanded time during measurement.
  Stop that return leg when it crosses the axis origin. Fast return limits
  predicted displacement per command to 20 px in RA and 16 px in DEC, with a
  5000 ms maximum. Allow at most four southward DEC nudges subject to the
  2 px and 40° direction criteria and the original pulse duration limit.
- Report return offsets, weak reverse response, too few steps, nonorthogonal
  axes and unstable fits as warnings. No valid star, mismatched stars,
  insufficient displacement, no valid rate, a degenerate matrix or device
  errors still fail calibration. Lock the closed loop at the measured star
  position after the return.

DEC backlash clearance keeps the 2026-10-29 safety fix. Probes start at no
more than 100 ms, then run for 50–500 ms. Three consecutive valid movements
in the same direction confirm clearance. Limits are 80 probes, 20 seconds
of total pulse time and travel no greater than half the target travel or 3 px,
whichever is larger. Independent short probes are excluded from the response
fit. Upstream reuses the final clearance sample. Optional DEC backlash
estimation remains a local extension. Uncertain estimates reset to zero
and generate a warning. Actual hardware motion and natural drift still need
field validation.

## Exposure and pulses

Based on `src/worker_thread.cpp`, `src/myframe_events.cpp`, `src/scope_ascom.cpp`
and `src/cam_zwo.cpp`. Calibration and normal guiding follow the same sequence.
Finish measurement → confirm acquisition stopped → issue RA/DEC pulses and
complete physical stop cleanup → resume acquisition → measure a fresh frame.

`GuideAcquisition.withMotion` shares a mutex with camera parameter writes.
It stops capture on an I/O thread and checks `Camera.isCaptureStopped`,
including SDK state and acquisition thread exit. Camera replacement or an
exposure stop prevents the old session from resuming. Cancellation first
completes pulse stop and then restores preview according to the user's exposure
request. A failed stop blocks further movement.

Android vendor adapters still use continuous acquisition, stopping before
motion and restarting afterward. Restarts use existing startup queue cleanup
and acquisition epoch isolation. ZWO on Android does not yet use the PHD2
USB3 `ASIStartExposure` single-frame path. Each cycle can therefore incur
extra startup and frame-discard overhead. This work changed no vendor SDKs
or frozen prebuilt libraries.

Each eligible fresh frame can trigger at most one correction. The separate
500–2500 ms correction interval gate was removed. Main camera acquisition
stays independent. Physical motion, SDK stop latency and concurrent USB
traffic require field checks.

## Guiding algorithms

All filters operate in guide pixels along calibrated axes before conversion
to pulses. RA and DEC independently configure algorithm, MinMove, aggression
and filter parameters. New profiles default to RA Hysteresis, DEC ResistSwitch
and MinMove 0.2 px. Keep the saved RA algorithm and shared MinMove. DEC
inherits the existing MinMove on first load.

| Option | Source and behavior |
|---|---|
| Identity | `guide_algorithm_identity.cpp` returns the input directly. |
| Hysteresis | `guide_algorithm_hysteresis.cpp` uses `aggression * (0.9 * input + 0.1 * lastOutput)` and updates output history after MinMove. |
| Lowpass | `guide_algorithm_lowpass.cpp` uses a zero-filled 10-point history, an 11-point median and a slope fit after removing the oldest point. Default slope weight is 5. |
| Lowpass2 | `guide_algorithm_lowpass2.cpp` uses 10 points of history, a four-point warmup, slope output and resets on outliers or repeated rejections. |
| ResistSwitch | `guide_algorithm_resistswitch.cpp` uses a 10-point direction history, three votes with trend confirmation, fast reversal and a veto for reverse overshoot. |
| Z-filter | IIR from `guide_algorithm_zfilter.cpp` with fourth-order Bessel/Butterworth coefficients generated by the original `zfilterfactory`. Default exposure factor is 2. |
| Predictive PEC | Rust numerical core based on upstream `GaussianProcessGuider`, covariance functions, GP and FFT tools. Inputs include measured SNR, exposure time and a monotonic clock. |

PPEC retains the upstream 200 s default period, 0.5 predictive weight, minimum
of two periods for inference/period estimation, 100 approximation points
and the full kernel parameters. Reactive weight defaults to 0.7 for Hysteresis,
0.8 for Lowpass2, 1.0 for ResistSwitch and 0.6 for PPEC. User aggression
persists per algorithm. PPEC is RA-only. MinMove gates the reactive term
while learned predictions remain active. Lowpass, Z-filter and Identity do
not use aggression, so the corresponding controls are disabled.

The base pulse limit is 2500 ms. Android retains up to 2000 ms additional
DEC backlash compensation, with a total SDK limit of 5000 ms. Direction
reversal and recording the direction after command acceptance remain intact.

## Color input and star measurements (2026-10-27 update)

Aligned with `image_math.cpp::QuickLRecon` and
`star.cpp::Star::Find(FIND_CENTROID)`. These use a sliding 2×2 luminance
reconstruction at the original dimensions, a 7–12 px background annulus,
iterative 2σ rejection, a centroid aperture of radius 7 px, total-flux SNR
and HFD. Default SNR thresholds are 3 for tracking and 6 for automatic
selection. Prefer valid stars below 90% saturation. Measure selected stars
locally and retain Android’s full-frame candidate strategy.

Public coordinates restore the half-pixel offset to the reconstruction
window’s center. Preserve raw-channel saturation checks and raw PSF/HFR
diagnostics. QLR computes pixels on demand. Conservative RAW prefiltering
limits reconstruction over sky background. Local measurements reuse a small
cache of about 3.8 KiB at the default search radius. RAW filtering adds two
Boolean rows. Binned frames confirmed as monochrome by the SDK go straight
to measurement. See [color guiding validation (Chinese)](../validation/guiding-color/README.md)
for 82 original C++ references, before/after phase sweeps and IMX585 replays
across seven algorithms.

## Verification methods

Flux history and outlier handling match `guider_multistar.cpp::MassChecker`
with a 45-second window, five-sample warmup, default 50% tolerance and high/low
watermark checks. Brief frame loss preserves filters and the PPEC model.
The primary star anchor stays at the last accepted position. Normal correction
requires a valid primary star in the current frame. Android ring buffers and
selection algorithms reduce allocation. A monotonic clock manages the window.
See [flux history and image diagnostics (Chinese)](../validation/guiding-quality/README.md)
for 1,786 original C++ references and raw-profile performance tests.

1. Added regressions for natural drift and fixed RA pulses. Both failed before the change.
2. A historical Python generator extracted the original C++ `result()` bodies
   from the pinned upstream commit. A standalone program replacing only
   containers, logging and statistics interfaces generated 196 references.
   Coverage includes six non-GP algorithms, ResistSwitch fast reversal on/off,
   MinMove boundaries and direction changes. The generator was removed from
   the current tree. Retrieve it at pre-cleanup commit
   `de6c4f59879fa58e2b646e96b1551eae55441e68`. CSV data and upstream file
   hashes remain under `app/src/test/resources/guide/phd2-filter-reference.*`.
3. `Phd2FilterReferenceTest.nativePredictiveCoreMatchesCompiledPhd2ReferenceSequence`
   replays 620 reference cycles from the original C++ core through Rust JNI,
   comparing each cycle at `1e-10` tolerance. Separate PPEC tests use an
   injectable monotonic clock for multiple periods and verify predictive
   output inside the reactive deadband.
4. The IMX585 star-field replay now covers seven algorithms using the same
   production correction solver to check subpixel measurements and closed-loop error.
5. Acquisition tests cover pulses after capture stops, resumption after the
   entire command group, an acquisition thread that has not exited, stop
   requests and session replacement. Android tests use the real ViewModel,
   acquisition pipeline and a local OnStep endpoint to assert exposure and
   pulses never overlap. `Phd2NativeInstrumentedTest` runs the APK’s native
   PPEC and Z-filter libraries.

**Development check**

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:lintDebug -PstellariumNonCommercial=true -PsequenceEnabled=false -PemulatorTest=false
```

Compile and test routine algorithm changes. Generate APKs separately for
installation, device testing or releases.

Host JVM native tests and Android builds both use
`app/src/main/rust/phd2_guiding` and Cargo/NDK. Keep PHD2 commit
`70e9fd178b3122b6553646c60f462cb09335dcc5` and Eigen 3.4.0 as external
references outside this repository. See [external PHD2 references](PHD2_EXTERNAL_REFERENCE.md)
for setup and a file inventory.

## Remaining differences and field checks

- Persistent calibration, meridian/declination transforms, one-direction DEC
  modes, dedicated Guiding Assistant backlash measurement, adaptive backlash,
  AO, blind guiding and GP model retention across pauses are still incomplete.
- Local star measurement and primary-star flux history are ported. Full-frame
  candidate generation, complete multistar matching, distance recovery,
  reacquisition after star loss and guide dark/bad-pixel-map correction are
  separate tasks. See the flux and image diagnostics above for sequencing.
- Keep explicit user settings. Device constraints still govern numeric ranges
  on Android, SDK acquisition stops and maximum pulse duration.
- Automated replay validates numerical behavior and scheduling. Real polar
  misalignment, wind, mechanical backlash and long-exposure star shapes need
  actual equipment.

See `app/src/main/assets/THIRD_PARTY_PHD2.txt` for license notices. PHD2 uses
BSD and Eigen uses MPL-2.0. [External PHD2 references](PHD2_EXTERNAL_REFERENCE.md)
covers the upstream source, pinned commit and host reference patch.
