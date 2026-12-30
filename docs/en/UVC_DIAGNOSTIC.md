# Using a UVC main camera on Android

[简体中文](../UVC_DIAGNOSTIC.md) | **English** · [Documentation](INDEX.md)

Connect a USB Video Class (UVC) camera to an Android device with USB host support. If power is insufficient, use a powered hub. This implementation supports the main camera only. Auxiliary cameras and dual-axis offset calibration are outside its scope.

## Capture

1. Refresh the main camera list in Equipment and choose the USB camera. Grant the Android camera and USB device permissions when prompted. If it disconnects, scan again and reselect it.
2. Select a video mode. Its time value is the camera’s advertised frame interval. Set exposure separately in Capture. Available exposure, gain and readout controls depend on the firmware.
3. Start with the default `MONO16`. Check focus and framing at a short exposure before increasing it. Preview, saving and solving use the same completed image. Use the existing stretch control to see faint detail.
4. For color preview, JPEG or MP4, lower exposure to the single-frame range and choose `RGB24` in the pixel format selector. This option requires YUYV or MJPEG input. Monochrome-only input and accumulated long exposures use `MONO16`.
5. For plate solving, use monochrome mode and check the actual focal length and field. Precision GoTo uses the main camera’s field center. An offset between a finder and the telescope axis can leave the target off center in the telescope.

## How monochrome exposure works

The driver linearizes video luminance samples to produce 16-bit monochrome images. The input is processed 8-bit video. Output depth cannot tell you the raw sensor depth.

- Within the single-frame range, the driver sets exposure in hardware steps and checks readback.
- Beyond that range it captures enough whole frames at the longest writable exposure, removes duplicates, sums each pixel in floating point and clips to 0–65535. There is no registration or averaging. Highlights can saturate and movement can leave trails.
- Requested and accumulated whole-frame times are each capped at 30 s. Each group allows at most 120 frames with 60 s for receipt. An unknown hardware step, excessive frame count or slow delivery can fail a request. Stopping, disconnecting or changing settings discards any unfinished group.

For example, with a 1 s single-frame maximum, a 1.5 s request sums two 1 s frames. The app and FITS `EXPOSURE` record the requested 1.5 s. In the first exposure log, `plan` shows `hardwareUs` of 1000000, `frames` of 2 and `appliedUs` of 2000000. Save the log when comparing exposure. These values cannot establish the integration time inside the camera.

## Hardware checks

Start with the mount disconnected. Record the phone model, Android version, camera firmware, video mode, gain and run time for each case.

- Image a detailed dim scene at fixed lighting and gain. Compare short, longest single-frame and accumulated exposures. Check the completed image, FITS header and first exposure log. Stop during accumulation, unplug and reconnect. Verify that the next exposure contains no earlier frames.
- Image a target marked for color and orientation. Switch to `RGB24`, record and play an MP4, check orientation, color and continuity, then switch back to monochrome.
- Attach another vendor’s camera or a serial device to the same hub. Check enumeration, permission and disconnect behavior. Verify that the video device is never selected as a serial port.
- Under a clear night sky, save single and accumulated FITS frames of the same field. Compare ASTAP results and solve times. Only after successful solving, test sync and precision GoTo separately under supervision and record the final centering error.

### Single-frame diagnostics in debug builds

Disconnect the main camera and open the separate UVC diagnostic entry. Refresh and select the device, leave the controls unchanged and start the test. Stop after the first frame. Choose a video mode and manual exposure, then start again. The UI keeps the first frame while the counter updates. After stopping, save the image and settings as a ZIP. Review images, logs and identifiers before sharing publicly.

Early indoor tests used a Galaxy S26 Ultra over USB OTG in dim light. Android version, firmware and total continuous run time were not recorded. The USB IDs apply only to these samples.

| Sample | USB ID | Video mode | Exposure readback | Gain | Frames received | Mean arrival interval |
|---|---|---|---:|---:|---:|---:|
| IMX290 | `0C45:6366` | MJPEG 640 × 480 | 0.5 s | 0 | 7 | 1003.80 ms |
| IMX662 | `05E3:F12B` | YUYV 1280 × 720 | 1 s | 64 | 5 | 2017.71 ms |

Arrival intervals include processing and transfer. These samples verify only readback and frame delivery. They cannot distinguish continuous sensor integration from in-camera combination. Current long exposures, phone video encoding and night-sky pointing still need field tests.

## Build and automated checks

Run `.\Build.ps1 -NonCommercial` as described in the project guide. On first configuration the [UVC build](../../app/src/main/cpp/uvc/CMakeLists.txt) fetches a [pinned libuvc revision](https://github.com/libuvc/libuvc/tree/b1d1516f63dc0a77998553567c26ee4e613e23f4) and verifies the source archive with SHA-256. The driver uses QHY’s bundled `libusb1.0.so` in a separate USB context with the Android-authorized file descriptor. No vendor libraries need replacing. The prebuilt ELF segments have 4 KiB alignment. Devices with 16 KiB pages require testing. See the [third-party notice](../../app/src/main/assets/THIRD_PARTY_UVC.txt).

On Linux with Android and Rust toolchains configured, run these checks separately from the repository root. The last check requires the ARM64 debug APK and matching CMake build directory.

```bash
manifest=app/src/main/rust/uvc_diagnostic/Cargo.toml
cargo fmt --manifest-path "$manifest" -- --check
cargo clippy --manifest-path "$manifest" --all-targets -- -D warnings
cargo test --manifest-path "$manifest" --locked
./gradlew -PstellariumNonCommercial=true :remote-shared:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug
./gradlew -PstellariumNonCommercial=true :app:assembleDebugAndroidTest
./gradlew -PstellariumNonCommercial=true :app:lintDebug
bash scripts/tests/check_uvc_transport.sh
```
