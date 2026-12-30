# Calibrating mirror orientation relative to the IMU

[简体中文](../MIRROR_HAND_EYE_CALIBRATION.md) | **English** · [Documentation](INDEX.md)

2026-10-14. For a phone rigidly attached to a telescope, the usual axis calibration still uses one paired observation and independent verification in a second direction. Propagating relative motion through a mirror requires the additional orientation calibration below.

## Model and inputs

`R_optical_i = A_world × R_imu_i × X`. Here `X` maps the normalized optical camera axes into the IMU basis. `A_world` relates the current sensor reference frame to true east, north and up (ENU) for this session. Resolve image parity explicitly in the solver’s ray model first. Rotation cannot absorb reflection, and the parity flag alone cannot determine `X`.

Each `HandEyeSample` retains the original `OpticalObservation`, full synchronized IMU orientation at mid-exposure, UTC and elapsedRealtime, site and sensor session ID. Convert each J2000 orientation to unrefracted true ENU at its own time and place. Fitting J2000 poses from separate exposures directly with one constant `A_world` would ignore that change of frame.

At least three training samples must constrain two nonparallel rotation axes. Form `B × X = X × C` from all usable pairs. Solve for the eigenvector of the quaternion normal matrix with the smallest eigenvalue to recover the fixed `X`. Average the individual training estimates of `A_world` on the rotation group. Both training residuals and the independent fourth exposure use the full SO(3) angular distance. Even an error in image roll alone can fail validation. Hold the fourth exposure out of fitting entirely.

The default minimum training motion is 5° and the minimum axis separation is 20°. The spectral gap of the normal matrix also detects unobservable or weak constraints. Report training RMS, maximum training residual and independent verification residual separately. The mounting error allowance scales the input uncertainty according to the spectral gap. Weak excitation can give a small fit residual even when accuracy is poor.

Identity, mounting revision, optics revision, full lens configuration, crop, intrinsics and parity must match. Reject missing roll, synchronization error over 250 ms, a clock-offset jump, session restart, sensor gap, reused verification exposure, changed geometry or a verification residual out of tolerance.

## Persistence and live use

Save all raw training and verification evidence with the model. Reloading JSON repeats the fit and independent verification and checks the saved `X` and residuals. A stored matrix or a verification flag alone cannot enable propagation.

`PhonePoseAlignment` uses `X` only for a valid model matching the physical lens and pixel geometry. It derives a fresh `A_world` from a new absolute optical exposure, propagates with `A_world × R_imu_now × X` and converts back to J2000 at the current UTC. The optical evidence keeps its original timestamp. The IMU sample age limit is 500 ms and the anchor age limit is 60 s. Reject changes over 250 ms in the UTC to elapsedRealtime offset.

Stopping and restarting sensors, a gap or a lens or orientation configuration change clears the session anchor. A solve finishing asynchronously after a session change cannot restore the old anchor. The next optical exposure can still use the persisted `X`.

Mirrored bursts use the virtual optical axis of `R_imu × X`. Reflect the raw horizontal pixel axis at both endpoints according to mirror parity. The unknown global `A_world` cancels in the relative warp. Without `X`, exposure timing or orientation, use only the first frame. Never average unregistered mirrored frames. Reject any change to the physical lens, intrinsics or field of view.

The multi-frame physical pose warp does not yet reproject each exposure to its own celestial time. Its result is for image solving only. It cannot provide timed optical evidence or a new anchor. Push-to verification uses a single frame, as does each of the four mirror calibration samples. See the [resource and timing record (Chinese)](../archive/2026-10-interaction/WF_PHONE_RESOURCE_BOUNDARIES.md).

## Numerical evidence

The coordinated Gradle build and 29 related unit tests passed at the time of the report. These comprised HandEye 11, ObservationTiming 5, CaptureGeometry 3, PhonePose 3, ShortExposureMotion 1 and ShortExposureStacker 6. Coverage included 24 random known `A/X` combinations, near-half-turns, large mounting angles, mirror normalization, diurnal conversion for exposures minutes apart, noise, incorrect roll, degeneracy, weak excitation, altered saved data, sensor or clock discontinuities, mirrored translation and roll warps, and cancellation of a common world rotation.

The original local log was `D:\Project_SEDIRK\.android-toolchain\wf-mirror-and-access-tests.log`. These numerical and engineering tests provide no measured night-sky or telescope accuracy samples.
