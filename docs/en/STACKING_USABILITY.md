# Stacking workflows and electronically assisted astronomy (EAA)

[简体中文](../STACKING_USABILITY.md) | **English** · [Documentation](INDEX.md)

2026-10-13. This record supplements the algorithm checks in [Stacking implementation](../STACKING_IMPLEMENTATION.md).

> **Historical navigation.** “Tools” and “File browser” below refer to the `7485d04` baseline. The P0 redesign on 2026-10-14 assigned EAA to Capture and recordings and stack results to Media. See the [interaction guidelines](INTERACTION_GUIDELINES.md) and [observing workflows](OBSERVING_WORKFLOW_DESIGN.md). Migration retained the shared library, result navigation and processing boundaries. The earlier tests did not validate the new four-workspace navigation.

## Findings

The separation between algorithms and equipment adapters was sound. The ViewModel sends linear camera frames to bounded queues. Offline processing has a separate file source. Display processing is independent of raw accumulation. The main problems concerned workflow and shared state. The system file picker came first, export showed only a path, file browsing changed the camera pause flag, EAA was too dark and switching workspaces could lose presets or live preview.

The change introduced a shared `MediaLibrary` and explicit navigation callbacks between camera, stacker and player. Algorithms stay independent of Compose, the file browser and individual SDKs. `CameraViewModel` retains device coordination. The update added no native imaging dependencies and kept device connections independent.

## First session

### Process a planetary recording

1. Open **Tools → Planetary post-processing → My recordings**.
2. The app lists its SER/PSER files newest first. Tap a file to load it without copying or modifying the original.
3. Start with the full frame. Analyze quality, select the best 25% or 50%, then register and stack.
4. Choose the natural or aggressive stretch preset, or use automatic display stretch. Adjust brightness directly and expand advanced parameters only as needed.
5. After saving, open the saved image directly or find the PNG/FITS under **File browser → Stack results**. Back restores the original stacking workspace.

With no recordings, the screen explains the supported formats and offers to set SER and open the camera. This selects a format without starting an exposure or recording. Files being written are excluded and checked again on load, analysis and stacking. Use the secondary import action for recordings made elsewhere.

Photos include PNG. The player keeps an MP4 category and passes a temporary read-only URI to the system player. If no player is available the app explains this. Restored photos and stack FITS files return to locations visible in the corresponding categories.

### Observe live with EAA

1. Open **EAA** from Tools or the camera’s capture or preview tools.
2. Review readiness. Jump to camera connection, focus or capture settings. Fix auto exposure or paused acquisition directly. Start is unavailable without a usable camera.
3. Focus, center and start. No prior recording is needed. A successful start or resume exits focus assist and switches to the stack. A single camera frame remains visible until the first valid stack, which gets one automatic brightness adjustment.
4. Enlarge the image and check frame count and effective exposure. Pause before focusing or moving the telescope. Pausing keeps the result and focus assist restores a single-frame view. Reset after changing targets.
5. Save FITS, PNG and processing settings together. If recording is also active the page indicates that it continues.

Capture limits accept custom frame counts or hours, minutes and seconds alongside presets and Unlimited. Live stacking counts accepted frames and accumulated effective exposure. At the limit it pauses and retains the result. Change the limit or remove it and continue from the pause prompt to keep the session.

The UI publishes new limits without blocking. Processing applies them at frame boundaries and cancellation checks read the latest limit. Starting after reset reinstalls the displayed limit.

Initial auto-stretch samples up to 16,384 covered linear luminance values. Robust quantiles estimate black point, white point and midtones. Later frames keep a stable brightness. Manual adjustments and explicit presets take precedence. Run auto-stretch again as needed. Constant or invalid signals produce an explicit failure. Saved processing parameters reproduce the preview and export. Display stretch preserves scientific accumulation, raw linear FITS pixels, white balance and saturation.

The 2026-10-31 display change enabled automatic white balance for new natural and aggressive presets, with a switch among common controls. Statistics now use the same background-corrected, white-balanced linear luminance as rendering. A continuous highlight shoulder preserves brightness ordering above white. More compression reduces highlight brightness. Old settings replay with the earlier algorithm. See [display changes and validation](../STACKING_CALIBRATION.md#display-highlights-white-balance-and-polar-colour-preview-2026-10-31).

## State transitions fixed

- File browsing leaves the acquisition pause flag alone.
- Explicitly pausing the camera first pauses stacking. Resume starts acquisition only if the SDK is idle, preventing duplicate threads. Reconnection clears stale pause flags.
- Some SDKs restart frame numbers. Reset deduplication only after an explicit acquisition restart. Regular pause/resume still rejects duplicates and preserves pixels, exposure and session generation.
- Each mode remembers its preset. Leaving offline processing restores live-stack rendering on the main camera page.
- A status strip and single-frame/stack switch identify EAA and prevent a retained result from silently obscuring the live view.
- A recording cannot be analyzed until writing finishes. Other files can be processed offline while recording continues.
- The navigation shell owns player orientation, avoiding conflicting requests at creation and disposal. Tests include image information dialog dismissal and return to the library. One rerun produced a Compose disposal exception with no unique cause in the log. The change removed competing orientation management and strengthened exit checks without upgrading the entire UI stack.

## Validation record

At the time of this change, **611 JVM tests** and **16 related Android tests** passed with no failures, errors or skips. Android 14 x86_64 emulator coverage included in-app file selection with unchanged source path and hash, readiness without a camera, direct result viewing and return, exclusion of active recordings, read-only FileProvider video URIs, one-time stretch, manual override, immediate export consistency, restoring modes and existing analysis, selection, export, cancellation and rotation cases.

A visual check on the main screen in the English dark theme covered both Tools entries, the no-camera hint and disabled EAA start, camera settings navigation, the empty recordings prompt, stack results and Photos/PNG. The report directory held seven screenshot and UI-tree sets. All 34 new strings had matching English and Chinese keys.

For a synthetic dark frame, the faint target’s display brightness rose from 0.01564 to 0.9554 with background near 0.0915. Tests also included hot pixels, uncovered edges, constant values, NaNs, parameter JSON replay and cancellation. This synthetic example cannot predict every target or light-pollution condition.

The standard `./Build.ps1 -NonCommercial` build produced `bin/Installer/IndigoObservatory_android.apk`. The adjacent `IndigoObservatory_android_v1.0.7-build43.build-info.txt` records the version and final SHA-256. This historical build disabled sequences by default and preserved the ARM64 SDKs and frozen libusb.

The debug-signed standard build completed on 2026-10-13 at 05:19 UTC and was unpublished. Its 40,204,665-byte APK had this SHA-256.

```text
25bddff33ec32dbcda254356d21f92e137ac71daba8e277c7826fe4d209c1030
```

Logs, Android XML, exports and the summary were in `build/reports/stacking/usability/`. The full regression took 50 seconds and the incremental standard build took 8 seconds. Neither timing measures phone image processing.

Remaining field work includes camera restart, prolonged simultaneous EAA and recording, temperature and battery life. Have a first-time user connect, focus, observe and save. Emulator results cannot replace equipment and night-sky checks.
