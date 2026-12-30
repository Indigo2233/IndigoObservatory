# Landscape layouts, shared stacking and star map navigation

[简体中文](../STACKING_AND_SKY_INTERACTION_UPDATE.md) | **English** · [Documentation](INDEX.md)

2026-10-14. This update followed the draft PR of the time. The earlier WF field and beginner checks remained open.

## Entry points and state

| Entry | Planetary | Deep sky |
|---|---|---|
| Capture → Live stacking, also available from the preview overflow | Bounded startup reference selection, online quality filtering, global or multipoint registration and accumulation | Rigid star registration, rejection of clouds and trails, online sigma accumulation |
| Media → Post stacking | Whole-recording quality analysis followed by global or multipoint registration of sharper frames | Frame-by-frame star field registration, rejection and accumulation |

Both workflows have **Planetary / Deep sky** tabs and remember their selection and processing recipe separately. Live defaults to deep sky and offline to planetary. Existing results, analysis or a running task require an explicit reset before switching. Originals and exported files remain intact. At this baseline, offline input used SER/PSER. CFA, DDFAPD, VNG, bilinear interpolation and optional BIAS/DARK/FLAT used the shared scientific pipeline.

The user later requested the top-level **Tools** tab and shortcut page alongside the four workspaces. Tools reuses stacking, solving, guiding, polar alignment and media destinations. The tiered solver catalogs remain available. See the [release entry audit](FEATURE_ENTRY_AUDIT.md).

**Import media** is a separate adjacent library action for SER/PSER, FITS and JPG/PNG. Publish files after bounded copying and format checks. Cancellation cleans up temporary files. Success returns to Recent. A unique completion token refreshes the list even after process recreation resets counters.

Save immediately claims the EXPORTING task, including automatic display estimation. Changing pages or selecting the other workflow’s tabs cannot cancel export. The previous save cannot overwrite new display edits. Recreation retains unapplied background edits and treats initial composition separately from a user target change.

## Capture CFA

Use **Preview → ⋮ → CFA / color interpretation** for Auto (default), monochrome and four Bayer patterns. A selection stays in the dialog until Apply, or Reset and apply for a live session. Block changes during recording, calibration, a reference or photo snapshot, or a settings write.

Interpretation is bound to physical camera identity and output layout. A change in ROI, binning or pixel layout restores Auto and explains the change. Never apply the old phase to a new layout. A manual choice leaves SDK pixel mode and camera-owned samples untouched. Preserve 8/10/12/14/16-bit precision, alignment and byte order. Apply it consistently to preview, new photos and recordings, and live stacking for that capture generation. FITS stores effective bit depth and actual CFA. Clear old previews and reset white balance at the serial rendering boundary. Stale callbacks and canceled intermediate generations must neither contaminate the new preview nor interfere with buffer recycling.

## Landscape and star map

- Media, Equipment, Star map, Capture and Guiding rotate with the phone. Switching workspace preserves tasks, drafts and return paths.
- The simulated landscape has an independent persistent switch. Opening the map or changing the site respects that choice. A short red site button replaces the long landscape notice when the site is missing. Manage landscape visibility under Layers. Real horizontal coordinates and optical pointing still require a valid site.
- Compass/gyro browsing and calibrated optical following are mutually exclusive. Subscribe in the foreground, unsubscribe on leaving or backgrounding, pause on drag, preserve pinch zoom and stop on stale data. Browsing publishes no telescope observations or arrival confirmation.
- Normal map controls share one idle timer. Tap blank space to hide controls and nonmodal information. Tap again to restore them without reopening the target card. A lock beside the lower-left observing/layers controls pins visibility or restores automatic hiding. Manual hiding remains available while locked. Restoration and recreation preserve the choice. Target menus, expanded panels, dialogs and held touches pause the timer. After closing, releasing or unlocking, start a full four seconds again. Stale callbacks must not hide an active panel. STOP remains independently available during motion.
- The global status strip controls night mode and updates the canvas. The duplicate top-right map switch was removed.

## Validation record

After the blank-tap and lock changes, shorter site button, entry review and Tools restoration, the JVM suite passed **964/964**. The combined Stellarium shell/map tests and final targeted reruns with sequences off passed **29 cases with one native-only skip** by identity. Lint reported **0 errors, 208 warnings and 13 informational items**. See the [entry audit](FEATURE_ENTRY_AUDIT.md) for logs. The following earlier results cover other paths and were not all rerun.

Earlier baseline `1cff225` passed **964 JVM tests**. With Stellarium, the combined run and final reruns covered **68 passes and one native-only skip** by identity. The combined run contained 68 tests. The final CFA, preview boundaries, editor restoration and entry checks passed **14/14**, including an added CFA case. Without Stellarium, **59/59** passed in 75.821 s with no skips. Star map JavaScript tests passed **25/25**. Lint reported **0 errors, 205 warnings and 13 informational items**.

The original local logs under `D:/Project_SEDIRK/.android-toolchain/` were `unified-observing-stellarium-tests.log`, `unified-cfa-final-tests.log`, `unified-observing-native-tests.log` and `unified-observing-final-verified-build.log`. Screenshots checked the adjacent media entries and stack tabs. The test shell used the same themed Surface as MainActivity.

The ARM64 `Build.ps1 -NonCommercial` build passed with the sequence entry disabled. The APK was `bin/Installer/IndigoObservatory_android.apk` and the log `unified-observing-arm64-build.log`. The original work updated the draft PR without merging or publishing.

The live planetary window does not rank a whole recording or correct planetary rotation. Processing size and heap admission limits still apply. Recordings with unknown exposure are counted separately. Emulator and synthetic results cannot establish S23 behavior, camera throughput, power use or night-sky accuracy. Field validation was deferred.
