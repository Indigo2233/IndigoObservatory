# Virtual observation

[简体中文](../VIRTUAL_OBSERVATION.md) | **English** · [Documentation](INDEX.md)

Open **Equipment → Virtual observation → Connect virtual devices** at the top of the device list. If you see device details, go back to the list first. This mode is available in release builds.

Disconnect the main camera, guide camera and mount before starting. The app creates virtual versions of all three that share one motion model. Use the normal capture, guiding, **Point & center** and three-point polar alignment screens. Exiting stops tasks and disconnects the virtual devices. Restarting the app ends the session. To start another one, reconnect manually.

Every workspace shows a simulation indicator. The simulator uses a crop from a real IMX585 exposure in the repository. It converts color filter array cells to luminance, applies subpixel shifts and tiles the result periodically. Exposure and gain affect brightness. Each camera produces frames at its own exposure interval. The mount supports directional movement, timed guide pulses, GoTo, sync, tracking and stop. Pulses have independent deadlines. Reversing Dec takes up the configured backlash first.

The virtual solver returns the camera pose and WCS recorded at exposure time. It shows the frame using a separate temporary FITS file. Both results and files are marked as simulated and stored in cache, outside the science acquisition pipeline. ASTAP matching, catalogs, USB/SDK readout, mechanical response and on-sky accuracy require separate tests.

## Try a session

1. **Guiding.** Open **Tools → Guiding**, select a star automatically or manually and start guiding. Wait for RA and Dec calibration, then watch the graphs. You can stop and pick another star.
2. **Polar alignment.** Open **Tools → Three-point polar alignment**. The default site is 30° N, 120° E, with a 200 mm focal length and 2.9 μm pixels. The initial offset is +0.08° in azimuth and +0.06° in altitude (about 6′ total). For a larger error, select **Set 1° polar offset** to use +0.8° and +0.6°. Start automatic three-point alignment and continue to live adjustment.
3. **Adjustments.** Expand **Simulation controls** at the top. Adjust east, west, up or down in 6′ steps, or switch to 1′. Compare the model’s specified offset with the measured value.
4. **Recovery.** Hide the stars to test star loss, then restore them and restart. **Fail next solve + blind retry** injects two failed attempts to test recapture and retry. Choose 1800 or 3000 ms of Dec backlash and recalibrate after changing it.
5. **Point & center.** Use the normal target action. The virtual main camera takes an independent exposure and the simulated solver processes it.

The default scene includes drift from polar misalignment plus a tracking error of 0.005 px/s. The 1° scenario increases drift to exercise polar alignment guidance. Restore the default ~6′ offset before calibrating the guider again.

Virtual polar alignment uses a separate preferences file, preserving real equipment settings. Each session retains up to 32 simulated sample files.

The virtual cameras produce 1024 × 768 monochrome 8-bit preview frames with a maximum exposure of 5 s. Live science stacking is disabled. Use this mode to test navigation, task controls, calibration, retries and adjustments. Color stacking, white balance, full-frame memory use and real long-exposure readout still require appropriate source images or hardware. **Try simulated camera** on the Capture page demonstrates that screen alone.

### Source changes after build 61

The following changes were pending verification and packaging when recorded. Build 61 did not include them.

The solve-failure archive checks `IMAGETYP=SIMULATION` in the FITS header to keep simulated failures out of the real gallery and its sample quota. Renaming a file does not affect the check. Real frames with damaged headers can still be archived. Archiving the same evidence again reuses the original and atomically replaces the log. Canceling preserves both previous files.

Virtual photos and videos use simulation counters for frames, time and limits. They create no permanent media and queue no frames for writing. Pausing exposure ends simulated recording. Polar alignment and centering samples still go to the session cache. A virtual single exposure holds the camera and blocks preview resumption. Canceling releases it and updates the exposure and gain readouts.

Eight regression cases were added and an existing retry case was extended.

- `SolveFailureArchiveTest` checks unchanged paths and bytes for repeat archiving, preservation of prior evidence on cancellation and untouched external files with similar names.
- `VirtualObservationInstrumentedTest` checks that no photo or video format saves or queues simulated media, limits and pause work, polar retries reuse the same image after abandoning a solve, cancellation releases an exposure, and exit and reconnect work while a polar solve runs in the background. The failure-injection test also checks the gallery for unexpected files.
- `PrecisionGotoStopCrashInstrumentedTest` disconnects virtual equipment during the centering solve, waits for the old task to finish, reconnects and centers again.

That update covered source inspection only. No tests, build or release were run at that stage.

## Build and validate locally

Virtual observation is built into the normal app under `com.indigo.mobileobservatory` (靛空台). Enable it from Equipment. Build with the standard command.

```powershell
.\Build.ps1 -NonCommercial
```

Keep the existing `versionCode`. The APK is `bin/Installer/IndigoObservatory_android.apk`. The original test configuration disabled sequences. Current standard debug and release builds enable them. To update an installed release in place you need the same signature. If it is unavailable, preserve the installation and its data.

`VirtualObservatoryTest` checks three-point geometry, residuals after adjustment, Dec backlash, pulse deadlines and stopping, recovery and calibration driven by real image pixels. Calibration includes the 2 s exposure and processing delay. `VirtualObservationInstrumentedTest` exercises MainActivity, ViewModel and camera preview to check guiding calibration, guiding and stop, polar retries and live adjustment, centering, navigation and simulation controls.

With an Android emulator running, replace the serial number in this example.

```powershell
.\gradlew.bat assembleDebug assembleDebugAndroidTest -PstellariumNonCommercial=true -PsequenceEnabled=false -PemulatorTest=true
adb -s emulator-5560 install -r -g app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5560 install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5560 shell am instrument -w -r -e class com.indigo.mobileobservatory.ui.VirtualObservationInstrumentedTest com.indigo.mobileobservatory.emulatortest.test/androidx.test.runner.AndroidJUnitRunner
```

The x86 development variant is for the local emulator. Use the regular ARM64 APK on phones. Check the final instrumentation `OK` and assertions. Successful assembly or installation only verifies that step.

### Test record from 2026-10-29

- 115 JVM regressions passed, including guiding calibration with the default scene at 2 s exposure intervals.
- Four end-to-end tests passed on an API 34 emulator in 97.57 seconds using standard Gradle outputs.
- Coverage included guiding calibration, active guiding and stop, a polar retry and live adjustment with a 1° offset, centering from a separate exposure, navigation, simulation controls and exit during continuous preview.
- Additional Android touch events exercised connecting in Equipment, switching to Capture, expanding the controls, hiding and restoring stars and exiting. The controls responded. The local screenshot was `build/reports/virtual-observation/virtual-controls.png`.
- A connection failure caused by AAPT changing the asset path when expanding `.gz` was fixed. Diagnostics record the cause and the UI offers reconnection.
- Phone testing stopped at the user’s request. A report that the entire phone stopped responding to touch has not been retested on the same device.
- A normal ARM64 release APK was produced at `bin/Installer/IndigoObservatory_android_v1.0.9-build59.apk` with the original package, display name and build 59. SHA-256 was `deee892500197f4b3ac4a98d47c082841bf1becf2ad65cc57c552c18e55a892d`. The release certificate and signing lineage passed verification. Frozen ZWO/libusb binaries matched the source files byte for byte. Installation on the phone did not proceed.

The local release keystore is `%USERPROFILE%/.android/indigo-observatory-release.jks`. Windows protects its companion `indigo-observatory-release.credential.xml`. Checking environment variables alone cannot establish whether signing is available. The certificate matched the [release guide](../RELEASE_PROCESS.md), and the historical signing lineage uses the verified `debug.keystore` in the same directory.
