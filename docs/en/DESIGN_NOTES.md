# Design notes

[简体中文](../DESIGN_NOTES.md) | **English** · [Documentation](INDEX.md)

> 2026-10-13. Interaction quality is the next P0 product priority. The [interaction guidelines](INTERACTION_GUIDELINES.md) apply throughout the app. See [observing workflows](OBSERVING_WORKFLOW_DESIGN.md) for the first examples and the [pointing plan](PHONE_PLATE_SOLVE_PLAN.md) for coordinates and calibration. The first paths for WF-00–04 and WF-12 were wired up on 2026-10-14. Other workflows are at the stages indicated. Do not assume that baseline `7485d04` already supported these behaviors. Check the [task list](TODO.md) for completion status.

For implementation evidence and current limitations, see [WF phases 0 and 1 acceptance records (Chinese)](../archive/2026-10-interaction/WF_PHASE_0_1_ACCEPTANCE.md).

## Priority rule — interaction is part of the definition of done

Before adding a feature or entry point, identify the user's task, its single owner, the current object and context, the primary action, prerequisites, back navigation and recovery from failure. All pages follow IG-01–IG-10. Get back navigation, in-place equipment control, classification and task handoffs right before adding more entry points. Fixes for equipment safety, crashes, data integrity and scientific correctness may take precedence.

The top level has four task workspaces, **Star map / Capture / Media / Equipment**, plus the **Tools** shortcut page requested by users. Tools opens the same tasks with the same return paths. As of 2026-10-14, a baseline prototype existed and the main code had migrated. Discoverability testing with users and field acceptance were still pending. Equipment owns full mount control. Frequent controls are also available on the star map and in the top status strip. Capture retains the existing camera landing page, dark and red-light modes, and adaptive layout.

Routine workflows have three levels, **workspace → object or task → detailed settings**. Open quick device controls or view a saved result in one tap. Keep all necessary calibration, confirmation and quality checks. Track shared interaction design, implementation and hardware acceptance separately. A page or explanatory text alone does not complete a workflow. The [interaction guidelines](INTERACTION_GUIDELINES.md) define the details, exceptions and minimum PR evidence.

## Camera ownership during polar alignment (2026-10-26)

Test exposures, three-point sampling, individual retakes and adjustment measurements share one single-frame capture path within the task. Stop preview acquisition, confirm the camera has stopped, apply exposure, capture one frame, confirm the stop, save the FITS and plate solve. In automatic mode, request the next frame only after a successful solve, axis movement and settling. Continuous adjustment alternates exposures and solves. The camera stays idle during solving. On completion, failure or cancellation, leave the preview paused. The user can resume it in Capture.

Player One uses the SDK's native single exposure, `startExposure(true)`. It clears the old queue before triggering and keeps the first frame of the new exposure. Other adapters use a bounded streaming compatibility path. Where a camera produces a transitional startup frame, use that frame for live preview only. Single-frame capture waits for a complete frame that meets acquisition requirements before stopping, which may cost extra hardware exposures. Any stop failure prevents both solving that frame and the subsequent axis move. Reject sampling while recording, finalizing a recording, live stacking or writing settings. Block preview resumption and capture setting changes during single-frame acquisition. Estimate FITS observation time by subtracting actual exposure duration from frame receipt time. Exclude SDK shutdown and file writing time. Continue recording field results for hardware timing and OnStep USB arrival detection in [polar alignment diagnostics](POLAR_ALIGNMENT_DIAGNOSTICS.md).

## Shared display processing for polar alignment and camera preview (2026-10-26)

**2026-10-28 field feedback.** Positioning and polar alignment previews default to monochrome. The polar alignment page can switch back to color in place. The shared renderer converts to monochrome after demosaicing and display processing. The 1:1 view and thumbnails use the same settings. Preserve the original FITS Bayer pattern, bit depth and scientific pixels. Show the source format used for solving and separately flag any 2×2 summation retry. This switch supersedes the earlier decision below to offer no polar alignment display controls.

**2026-10-31 UI cleanup.** Move the original format and summed-input details into diagnostics. Keep the image, current status, errors and actions in the main area. Pair advanced settings fields, switching to one column at large font sizes. Shrink the preview when settings expand. Put detailed calculations in sample details. Stop during a GOTO solve also handles cancellation between process creation and entry into the waiting coroutine. See [polar alignment diagnostics](POLAR_ALIGNMENT_DIAGNOSTICS.md) for verification.

**Imported images, same day.** The action during polar alignment solving is “Abandon solve and retry.” It ends the current attempt while retaining the image and successful samples. After cleanup, offer another solve, image selection and any retake permitted at the current physical position. Users can adjust parameters and retry. Put Stop in the header of the Point & center panel. Full-screen inspection and log windows retain their own stop actions. After closing the panel, global STOP and View progress still operate on the shared task.

**Error display and adjustment guides, same day.** Source changes were awaiting consolidated verification. Remove the color legend and instructions from the main area. Use degrees, arcminutes and arcseconds throughout, with east/west and up/down for directions. Retain one celestial reference point for a given three-point alignment until it leaves the field, then switch to the current image center. Project each of the four vertices for its corresponding knob position. Continuous estimation and guides share the mechanical rotation calculation. Keep the target scale as the error shrinks and allow it to expand if the error goes off scale. See [polar alignment diagnostics](POLAR_ALIGNMENT_DIAGNOSTICS.md). At the time of this note, this round had no test run or APK build yet.

Polar alignment uses the camera preview's `FrameProcessor` and current `CameraPreviewSettings`, sharing auto stretch, black and white points, white balance, demosaicing and LP700. The original design provided no separate display adjustments on the alignment page. The FITS adapter reads a bounded raw frame or reuses the album's UInt16 area averaging. It preserves bit depth and CFA phase. Display processing leaves the FITS source and solve input intact. Downscale the same preview for thumbnails. The 1:1 region uses the main image's black and white points, LP700 auto color and background correction results, reading neighboring pixels for demosaicing. Rendering a saved image uses a separate renderer and one bitmap to avoid sharing mutable caches with live preview.

## Image sources for polar alignment (2026-10-26)

Select at each sample point opens the in-app album. The media index lists captured and imported FIT/FITS, JPG and PNG files and exposes individual frames in FITS bursts. Search by filename or capture session. The same panel opens the system file picker. Canceling that picker returns to the album. Closing the album keeps the original sample point and results. Selection uses the existing cache import and preview path, retaining the original bytes, FITS time headers and the source's modification time when available. Stop and Back cover imports. Restrict concurrent capture and solving during import. Successfully replacing any of the first three samples invalidates the corresponding polar alignment calculation. Selecting a new correction image preserves the established three-point alignment.

## Identifying ASTAP results and determining success (2026-10-26)

Each solve uses ASTAP `-o` to write `.ini` and `.wcs` files to a new dedicated cache directory. The original image serves directly as input, with no extra copy or pixel buffer. Read only those two designated outputs. Success requires process exit code 0, an explicit `PLTSOLVD=T` in this run's `.ini`, and valid, parseable celestial coordinates. Reject files explicitly marked `PLTSOLVD=F`. Existing FITS headers, solutions for other images and earlier results for the same image cannot establish success. On success, prefer this run's `.wcs` and retain the full image geometry for polar correction and pointing calibration.

Log the unique output prefix, exit code, `PLTSOLVD` and final `solutionSource`. On failure, report source `none`, retain the polar alignment image and mark the solve as failed. Solve any earlier false positives in field records again and recalculate their polar errors.

If a single-plane 8-bit FITS fails for lack of stars, the shared ASTAP entry point automatically retries once with 2×2 sums of raw pixels. Store the full 0–1020 sum as UInt16 and fix ASTAP's internal binning at 1. On 2026-10-31, support expanded to standard UInt16 input, storing sums of 0–262140 as Int32. Stream two rows at a time, preserving the original and the physical field of view. For odd dimensions, scaled data and other formats, keep the original attempt's result. On success, use `p_original = 2*p_sum − 0.5` to restore the WCS reference pixel, CD/CDELT and SIP coefficients to the original image geometry for single-image solving, polar alignment and pointing. Clean up temporary summed images on completion or cancellation. Retries leave the original and preview settings untouched and still require the exit code and current output success flag checks. The 2026-10-31 [polar alignment diagnostics](POLAR_ALIGNMENT_DIAGNOSTICS.md) cover stop controls, pre-capture settling, the Player One single-exposure readiness wait and verification scope.

## Portrait capture and the simulated camera (2026-10-15)

After the user approved the parameter strip and temporary panel design, the next steps were to implement this section, build a test APK and open a separate, ready-for-review PR. Check the repository for actual merge and release status.

- Use the top-level red-light control. Remove the duplicate switch from the capture preview's overflow menu.
- Capture supports both orientations. In portrait, the preview fills the available width by default. The current ROI and rotated image aspect ratio determine its height. Opening a parameter panel must preserve image width. Below the preview, tap readings directly on the Exposure / Gain / Stretch / Capture settings strip. Show only the current adjustment panel, which can close or slide down. Avoid expanding into a page-long form. Capture settings lists only capture, image and crop controls. Device information and connections remain accessible through the top equipment controls. Keep recording Stop and mount STOP available in the panel. Landscape retains the right-hand controls. Both orientations share the preview, full controls and ViewModel. Portrait uses compact menus for formats and limits and retains target selection at the top.
- With no camera connected, choose Try simulated camera from the Capture empty state. Exit from the persistent simulation strip. The preview overflow menu no longer controls simulation. Never enable simulation automatically or replace a real camera that is connecting or connected. Support a synthetic star field, exposure/gain, ROI, format changes and pause. Still and video capture simulate status and counters only. They save no files and supply no scientific input or real-world calibration evidence. Accelerated preview frame rates do not represent physical exposure timing.
- System Back closes the current parameter panel or overflow menu first. While typing, let the system dismiss the keyboard first. Inset the panel for the navigation bar. At large font sizes, scroll the content and keep close and stop actions in the header. Allow horizontal scrolling for formats and limits on narrow screens or with large fonts.
- The simulated camera provides previews through three fixed buffers and waits for the consumer to return each before reuse. Stop, restart and exit invalidate previous captures. Demonstration recordings update only counters and limits. They never enter the real recording queue or create calibration inputs or scientific exposure records. Rotation retains the camera session and settings. Record automation and hardware acceptance separately in the [task list](TODO.md).

The [Blackmagic Camera overview](https://www.blackmagicdesign.com/products/blackmagiccamera) inspired direct adjustment of readings and the separation of frequent and full settings. The [Final Cut Camera instructions](https://support.apple.com/guide/final-cut-camera/adjust-exposure-and-white-balance-deve37e999e1/ios) informed the short, dismissible adjustment panel. The astronomy camera design retains exposure and native gain semantics and avoids phone ISO, shutter angles and unsupported focusing capabilities.

## Compact Capture layout and preview menu (2026-10-16)

Capture has a single working surface with a shorter global device strip and no second top bar. The preview menu contains CFA settings, overlays, focus assist, a center marker, observing target selection, solving the current frame and LP700 preview mapping. Tools owns live stacking. The global status strip controls night red light. Media owns file browsing. Media and Tools provide conventional offline image solving.

The top device strip confirms connection. Avoid repeating the camera name or serial number over the preview. Keep the Capture footer compact. Place the target dropdown alongside still format, video format and recording limits. Use 48 dp shutter and record buttons. The landscape control panel is 280 dp wide, with a compact single-line summary of exposure, gain, cooling and frame rate at the top. Omit decimals for whole milliseconds. Internally, keep exposure in floating-point microseconds. Show BIN only under Crop/ROI.

On first use of Solve current frame, collect and persist focal length, save the current scientific frame to a temporary FITS and start solving automatically on the results page. LP700 defaults to off and applies only to Bayer previews. Its description explains the processing limits, credits “奎木娘HIP5447” and links directly to the author's Bilibili profile. The switch affects display processing only, leaving FITS, calibration data and scientific stacking results intact.

## Sharing FITS as files (2026-10-26)

The share intent, `ClipData` and file URI all declare FIT/FITS as `application/octet-stream` so receiving apps handle them as generic attachments. Multi-selection including FITS also uses the file-sharing type. Preserve original names, extensions and bytes and grant temporary read access only. JPEG/PNG, MP4, ZIP, logs and APK updates retain their existing types. File entry points and authorized directories remain unchanged.

## Guide image markers and display smoothing (2026-11-02)

Guide star markers define fixed observation regions. The green circle marks the reference position at lock, and the yellow box and crosshair mark the lock coordinates. Star drift away from these markers shows the displacement directly. In PHD2, `Guider::PaintHelper` in `src/guider.cpp` draws the crosshair at the fixed `LockPosition()`, independent of the current measurement. Secondary star circles also stay at `referencePoint` in `GuiderMultiStar::OnPaint` in `src/guider_multistar.cpp`. Only loss and reacquisition of a secondary star resets its reference point.

Tap the thumbnail in star details to switch between raw pixels and a smoothed view, as in PHD2's star window. PHD2 switches scaling of the same subframe between `wxIMAGE_QUALITY_NEAREST` and `wxIMAGE_QUALITY_HIGH` in `ProfileWindow::OnLClick` and `OnPaint` in `src/star_profile.cpp`. Here the two renderings show individual pixel blocks or bilinear interpolation. The change is visual only. Peak, flux, HFR and profile measurements always use raw pixels.

Color guide previews now downsample by area averaging. For Bayer frames, reconstruct complete sensor cells first, then average all cells covered by each output pixel. This keeps stars from breaking into blocks or disappearing as a 4K sensor image shrinks to 4 MP. PHD2 resamples the whole frame for display with `wxIMAGE_QUALITY_BILINEAR` in `Guider::PaintHelper` in `src/guider.cpp`. Area averaging serves the same display purpose here. Only display data is downsampled. Capture and FITS retain the original image.

The measurement path is unchanged. Peak detection still uses a 3×3 weighted kernel, with existing background statistics and centroiding. PHD2's full-frame `Median3` before automatic star selection has not been ported. Its sole purpose is hot-pixel suppression. Per-candidate verification already addresses this, leaving little benefit for the extra full-frame filtering memory.

Regression coverage includes `CfaLuminancePreviewTest.downsamplingAveragesEveryCoveredCellInsteadOfPointSampling`,
`downsamplingKeepsUniformFramesUniform`, `downsamplingKeepsEveryOutputPixelInsideTheFrame`,
`GuideStarViewTest`, `GuideWorkbenchInstrumentedTest.theRegionOfInterestStaysOnTheLockedPositionWhileTheStarMoves`
and `tappingTheStarViewSwitchesBetweenRawPixelsAndTheInterpolatedView`.

---

## Live and post stacking

**2026-11-01 · Compact binned color input for live deep-sky stacking.** Sensor calibration, tiled demosaicing and RGB binning produce a reusable compact 16-bit input directly. Per-tile, per-channel linear scales and offsets cover negative calibrated values and values above the white point. Registration and accumulation sample the compact buffer directly. Running means, variance statistics, weights and scientific output remain Float32. For a 585 sensor at software Bin 2, input arrays occupy about 12.63 MB. The budget still includes export. Export diagnostics record the encoding error bound and input bytes. JVM unit tests and device cases passed. See [compact input](../STACKING_CALIBRATION.md#compact-binned-live-colour-input-2026-11-01-validation-pending).

**2026-11-01 · Player One color-preserving binning.** Prefer the SDK's color-preserving binning for RAW8/RAW16 color data. Read back both MONO_BIN and sensor hardware binning to verify they are off, and check actual format, dimensions and ROI. Once the SDK output CFA is confirmed, allocate the capture buffer and scientific raw frame copy at binned dimensions. Keep application software binning for unknown modes. On acquisition resume, verify the established state only. After format or readout changes, reconfirm output and synchronize the user's total bin factor. Explicit monochrome output still prefers sensor hardware binning. JVM unit tests and device cases passed. See [color binning and live buffers](../STACKING_CALIBRATION.md#colour-binning-and-live-buffer-ownership-2026-10-31).

**2026-11-01 · Heap recheck for live stacking.** Before live start and during quick checks, allow one controlled garbage collection and recheck after workspace release or Bin/ROI changes. Trigger it only if the plan itself fits but current memory use exceeds budget. Never collect while holding a lock. Immediately restarting full-frame color live stacking at a lower bin factor no longer causes a false low-memory warning. The heap limit, 80% budget cap and collection headroom are unchanged. Offline stacking also checks planned working bytes. See [stacking budgets](../STACKING_CALIBRATION.md#tiled-offline-processing-and-heap-budgets-2026-10-19) for regressions.

**2026-11-06 · Post stacking calibration and memory UI.** For imported recordings without capture metadata, create calibration masters with unknown parameters and mark them unverified. No advance JSON sidecar or confirmation dialog is required. Keep the warning visible and export `calibrationUnknownSettings`. Invalid or changed sidecars on in-app recordings remain hard errors to prevent accepting sequences whose settings changed during capture. If offline stacking exceeds budget, show one notification with a field-preserving processing bin suggestion and one crop suggestion. Collapse decoding settings and precise ROI by default. Budget, scientific processing and default binning rules are unchanged.

**2026-10-31.** For even hardware bin factors on color cameras, the adapter must declare the output CFA. If unconfirmed, revert to native Bin 1, retain the user's total bin factor and apply software binning. Check settings already in effect on connection and repeat selections of the same factor. Live scientific decoding now reuses raw tiles for calibration, demosaicing and RGB binning in that order. Limit the live preview snapshot to 768 pixels on the long edge. To save, read the full accumulation on the same scientific processing thread. Pause frame intake and count drops during export, then resume. FITS/PNG use the scientific output dimensions. Cap the budget at 80% of the app heap. Pre-start guidance, Bin/ROI suggestions and startup all account for other live heap objects, reserving at least 16 MiB or 1/8 of the heap limit for reclamation. Resuming reuses the existing accumulator. See [color binning and live buffers](../STACKING_CALIBRATION.md#colour-binning-and-live-buffer-ownership-2026-10-31) for measurements and limits.

**2026-10-19.** Post stacking import first offers a bounded full-field preview. The stacking region now crops the actual file data and supports processing Bin 1–4. Default to the original region and Bin 1. When memory is short, suggest a field-preserving bin factor first and allow users to choose the recommended crop explicitly. Only calibrated, demosaiced and software-binned raw tiles enter the stack. Preview pixels are excluded. Replace the fixed 256 MiB cap with 40% of the actual app heap limit. Distinguish the estimated working set, stacking budget and total phone RAM. Live and post stacking each model the arrays that coexist in their own path, with details collapsed. See [tiled processing and budgets](../STACKING_CALIBRATION.md#tiled-offline-processing-and-heap-budgets-2026-10-19).

**2026-10-18.** Replace the uniform 4.19-megapixel rejection threshold with admission based on channels, algorithm, binning, calibration and working-set budget. Retain image representation and single-frame byte limits. Capture settings' Crop region and live stacking share the Stacking region control, showing the current rectangle, suggested maximum dashed rectangle, and input/output dimensions. Choose the original ratio, 1:1, 4:3 or 16:9, tap the image to move, and explicitly apply to write to the camera. Budget details go under “Why the limit?” and old crop presets and sliders under Manual crop. Recording, stacking and calibration can restrict Apply and must explain why. Never crop, change binning or clear calibration automatically. See [stacking budgets and ROI](../STACKING_CALIBRATION.md#adaptive-roi-planning-2026-10-18) for sources, estimates and limits.

**2026-12-25.** Portrait Capture settings now occupy a compact bottom panel in the workspace, limited to 52% of available preview height and at most 320 dp. The full frame fits into the remaining space without overlap. Local and remote Android share a collapsed Manual crop section. Inside, Resolution presets starts collapsed and expands into one horizontally scrolling row. Width/height and X/Y sliders use two columns at normal font sizes and one at large sizes. Local Android puts Stacking region in a separate expandable section on the same page, leaving room to inspect the crop.

**2026-12-25.** In simple sequences, Before capture and End conditions and cleanup switches now use compact selection chips in a shared row that wraps to fit. Advanced sequences place consecutive Boolean fields alongside adjacent compact fields in three columns where possible. Remaining consecutive Boolean fields share a wrapping row. Numeric fields retain the two-column rule and the single-column fallback for large fonts. Switch state, saving and device prerequisites are unchanged.

**2026-10-14.** At user request, standardize entry points. Open Live stacking from Tools, and Post stacking from its own action beside Import media on the Media home page. Both workflows use Planetary / Deep sky tabs at the top. Import just adds external files to the same library. Shortcuts from the recording list and player open the same post stacking task. Stacking is independent of the sequence feature switch. Post stacking needs no connected equipment. On 2026-11-02, at user request, Live stacking moved from Capture and its preview menu to Tools.

Live defaults to deep sky and post stacking to planetary. Each remembers its selection and processing recipe. Changing target type with unsaved results, analysis or active work requires explicit reset. Preserve source files and completed exports. Never reuse one registration mode's accumulation in another. At the time of this note, post stacking supported SER/PSER. Media import accepted SER/PSER, FITS and JPG/PNG. Import support alone does not imply scientific stacking support.

| Topic | Decision |
|---|---|
| Raw data | Copy valid raw bytes in the camera callback before software binning, then pass them to a bounded queue. Preview and recording manage their own buffers. Never retain arrays the preview is about to recycle. |
| Precision | Decode linear sensor samples and apply optional BIAS/DARK/FLAT before demosaicing, scientific binning and resampling. Display stretch, white balance, LP700 and night vision stay out of raw accumulation. |
| Bayer demosaicing | Show a single algorithm selector only for Bayer data. Default to DDFAPD, with VNG or bilinear options. Retain floating-point linear precision and ROI color phase. Lock the setting during live stacking, including pauses, until reset. Offline changes prompt for saving, clear previous analysis/results and require reanalysis. FITS/JSON record the effective algorithm, with NONE for monochrome/RGB. The setting leaves raw recordings unchanged. |
| Pixel source | Require explicit valid-bit alignment, byte order and CFA from the camera. Reject unknown layouts and ISP previews for scientific stacking. Read back the actual ZWO ROI and ToupTek FourCC, effective bits and padding convention. Offline SER defaults to right alignment for the entire recording. Left alignment is a manual choice. Never infer brightness scaling frame by frame. |
| Raw recordings | SER/PSER copy sensor frames before software binning. The recording thread normalizes to right alignment, little endian and the correct ROI Bayer phase. End recording before layout changes. Preview binning preserves raw recording dimensions. |
| Sessions | Pause retains the accumulator. Resume the same session. Parameter, camera or filter changes preserve the last completed snapshot and require a reset. Disable auto exposure before starting. Exclude software long exposures without full exposure provenance from live stacking. |
| Memory | Allow just one queued or in-flight raw copy for live stacking. Drop and count incoming frames when full. Preflight actual channel count, tiled decode, binning, calibration and export stages. Cap the image representation at 16,777,216 pixels and live raw frames at 32 MiB. Tell users to adjust binning or capture region when over budget. |
| Live quality | Match image stars for translation and rotation. Reject too few stars, trailing, clouds and registration failures. Track per-pixel weights and exclude invalid edges from averages. The first 5 valid samples serve initialization only. Early or persistent hot pixels may remain. |
| Planetary quality | Analyze within the target ROI, store a quality index on disk and scan in multiple passes. Keep the best 10/25/50%, a custom percentage or a frame count. Automatically choose the best reference. Follow global subpixel registration with local multipoint deformation alignment and smooth blending. Log the actual mode, fallbacks and rejection reasons. |
| Live planetary | By default, use the sharpest of the first three quality-valid frames as a fixed reference. Apply per-frame online quality thresholds and planetary global/multipoint registration. Accumulate valid weights per pixel. Exclude warmup frames from total exposure. If much sharper, reliably aligned later frames are repeatedly rejected because their edges differ from the reference, preserve the result and require an explicit reset. Never silently change references and mix coordinate systems. Live selection cannot predict future frames or rerank a whole recording. Use post stacking for selection across the full recording. Never present unmeasured star counts, RMS or rotation as measured planetary metrics. |
| Post stacking, deep sky | Register each star field, reject clouds, trailing and similar defects, then accumulate using online sigma statistics. Retain optional raw-domain calibration and demosaicing. Use exposures only from valid recording sidecars. Count unknown exposures separately. Never infer them from frame rate. |
| Post-processing | Original linear, Natural and Intense stretch retain independent parameters. Always start from the original linear result. Never reprocess an already stretched image. Preview and PNG export use the same function and parameters. Live preview runs spatial filtering and background fitting on a linear thumbnail. Full output runs at scientific resolution, so pixels may differ. |
| Processing switches | Disable stretch, white balance or saturation independently and retain their settings. Control local contrast, sharpening and background modeling separately. Each comparison state supports reset. |
| Background | Natural and Intense default to automatic GC. Original skips display processing. Preserve disabled settings in existing recipes. The standalone editor can switch to manual DBE. Tap to propose a point, refine it in the local magnifier in the opposite corner, then confirm Add to count it. Cancel discards the candidate. Block Apply until confirmation. Tap existing points to delete them. Use 12–128 valid points away from stars, spread across all four corners. Save positions, radii, protective boxes and the model. Retain the original image and warn if the model is unreliable. |
| Calibration | Any combination of BIAS/DARK/FLAT may be omitted. DARK includes bias. Never subtract BIAS twice or scale dark exposure. FLAT creation can subtract BIAS and normalize per CFA phase or RGB channel. Block known mismatches and explicitly check unknown settings. Live and offline stacking share a calibration library. Do not change masters mid-stack. |
| Calibration for beginners | On the main page show only a selection summary. Each type has a three-step capture guide, master creation from the user's recordings and external SER/PSER import. Import raw sequences and recompute masters. Import/export of finished FITS masters is unsupported. Store masters in an app-private Float32 `.icm` library. Start with none selected. Require explicit selection after creation. Allow disabling all masters and deleting unselected ones while preserving original recordings. |
| Recording provenance | As soon as a new SER/PSER recording starts, mark its sidecar invalid with “Recording incomplete.” Write valid settings only after draining the writer thread, completing finalization and confirming settings stayed constant. Interruptions must leave no valid provenance. A drift of more than 2°C from known starting temperature or loss of a previously available temperature also invalidates provenance. Older adapters lack a temperature validity flag. Always treat 0°C, including a genuine 0°C, as unknown and never infer stability. Manual confirmation cannot override an invalid or damaged sidecar. Only a missing sidecar counts as unknown provenance. Choose filenames that avoid collisions and keep the library busy until sidecar finalization ends. |
| Saving | Each save produces uniquely named 32-bit floating-point FITS, PNG and JSON parameters. FITS includes a lossless UTF-8 metadata extension. Reopen through the existing FITS/JPG categories. Floating-point FITS restores saved processing parameters. Preserve sources and remove unfinished outputs from a failed save. |
| Lifecycle | The ViewModel owns sessions and retains results across page changes and rotation. Moving to the background pauses live consumption and cancels offline processing. There is no claim of continued background service processing. Cancellation closes readers and cleans up quality indexes and incomplete exports. |
| Adaptive UI | The stacking screen follows sensor orientation. Preview and controls stay in two fixed subcompositions. During measurement and placement, `Layout` switches between side by side on wide screens and vertical on narrow screens, retaining ROI and frame selection. Avoid moving the control tree with `movableContentOf`. Large-image mode retains the controls without measuring or placing them. Returning to the page restores analysis configuration through `SaveableStateHolder`. |
| Getting started with recordings | The planetary page prioritizes My recordings. Select directly from the app library without finding Android private directories. Use the system picker only to import external files. Block analysis of recordings still being written. An empty list offers SER setup and a return to the camera to record. |
| Finding results | After saving, offer View saved image / All stacking results. The file browser lists stacking results separately and explicitly includes PNG in Photos. Returning from a result preserves the stacking workspace. |
| Live observing | Enter from Tools. Show prerequisites and a shortcut to camera settings. Do not report a start while acquisition is paused. Estimate display stretch once on the first valid result, respect manual adjustments and keep brightness steady between frames. Provide large-image viewing and one-tap restretch. The enlarge button opens full screen, hiding the device bar, bottom navigation and wide-screen rail. Support pinch zoom, pan and rotation. System Back exits full screen. |
| Capture and browsing | Opening the file browser preserves camera pause state. Pausing the camera explicitly pauses stacking first. After an explicit acquisition restart, allow SDK frame numbers to restart. Preserve deduplication across ordinary pause/resume. Capture shows only camera frames. The accumulated live image appears only in Tools. Leaving Tools pauses the live session and retains the accumulation. Enabling focus assist returns to a single frame. |
| Basic and advanced | Prioritize common presets, auto stretch, brightness and saving. Expand for advanced image parameters, memory and paths. Raw scientific data and algorithms stay independent of the file browser and individual camera UIs. |

The first version adds no native image library dependency and keeps the camera SDKs, frozen libusb and SONAMEs intact.
Planned extensions include FITS master exchange, dark flats, bad-pixel masks, Drizzle, planetary derotation, complex deconvolution and batch scheduling.
Current sharpening enhances detail within noise and local-range limits. Auto white balance defaults to off to preserve intrinsic object colors.

**Code** · `stacking/`, `StackingScreen.kt`, `CameraViewModel.kt`, `PlayerScreen.kt`

**Verification and scope** · `docs/STACKING_IMPLEMENTATION.md`, `docs/STACKING_CALIBRATION.md`, `scripts/Measure-Stacking.ps1`,
`scripts/verify_stack_fits.py`. Record desktop synthetic measurements separately from Android and physical equipment results.

---

The following product and interaction decisions are settled. Update the relevant note before changing behavior in code. Keep outstanding work and gaps in hardware acceptance in `TODO.md`.

Each section ends with related source paths for quick navigation.

---

## Star map — following the pointing direction and finding objects

Connecting a mount **must never** lock the star map to its current pointing direction. By default, users pan to find an object and then issue GOTO.

| Topic | Decision |
|---|---|
| Default | Follow is off. The `star_map_follow_mount` preference defaults to `false`. On older installations with a saved `true`, one drag stops following. |
| With follow enabled | Follow the selected, valid source for the active optical train and display the source and its age. Require a valid observing location. Draw the mount estimate independently as a reference. It cannot establish optical follow or verify arrival. |
| Dragging | Moving one finger more than about 16 px **pauses following** and tells Android to turn off the switch. Pinch zoom keeps follow enabled. |
| Finger down | Coordinate polling must never recenter during a touch and cause the view to snap back as the user starts dragging. |
| Viewing the pointing direction | Enable Follow mount pointing or tap Center on mount. |
| Phone follow for browsing | Use the phone's independent orientation sensors only for exploring the sky. Pause and report Off after a drag or when samples are more than 1 second old. Phone orientation cannot establish the telescope's or camera's pointing direction. Keep Follow mount pointing off and unavailable for unverified optical trains. The two follow modes are mutually exclusive. |

Project field-of-view (FOV) outlines in sky coordinates. Anchor the dashed yellow target outline to the selected target. With no selection, show a framing preview at the center. For the solid green current outline, prefer a valid position for the active optical train. With mount readback alone, label it “Current reference · Mount estimate” and move it with readback. Clear it when there is no valid source. Sky-coordinate references can be drawn without a saved site. Keep follow off by default, pause it on drag and let users zoom without taking over the view.

Phone follow UI wiring tests cover only the panel switch, preference and disabling optical follow. Isolate them from emulator orientation sensor timing. Shared JS regressions cover stale-sample pauses, mutual exclusion and blocking follow on unverified optical trains. On 2026-12-20, `scripts/tests/star-map-interaction.test.cjs` exited with 0 on retest, with 19/19 tests passing and 99 runtime assertions. See the [validation sequence](remote-client/05-validation.md). Related code includes `StarMapPhoneOrientation.kt`, `StarMapScreen.kt` (`followPhone`, `onPhoneFollowChanged`, `setPhoneFollowEnabled`), `app.js` (`stopPhoneFollow`, `applyPhoneOrientation`) and `scripts/tests/star-map-interaction.test.cjs`.

---

## Star map — the two lower-left panels

Controls hide automatically by default. Tap the map to bring them back. After about 4 seconds of inactivity with no panel or dialog open, hide all ordinary controls, including Back, Search and the lower-left buttons.

**2026-10-14 user feedback.** Include the upper-left observing entry in the same timer. Hide and recall ordinary actions in all four corners together. Suspend hiding while the target's More options, Layers, Observing tools or any dialog is open. A previous timer must never interrupt tapping, holding or scrolling inside a panel. Upon explicit dismissal, restart the full delay. Keep STOP for active tasks and critical status independently accessible.

All workspaces and subpages support portrait and landscape. Preserve the back stack, drafts and active tasks on rotation. In Guiding, place star summaries and error plots below the preview in portrait and to its right in landscape. Fit the full camera frame into the available portrait area, aligning the long edge of a 16:9 landscape frame with the long edge of a tall phone. Users can rotate the preview in 90° steps. Rotate star markers with the image and map taps back to native camera coordinates. Keep status text and error plots upright. The simulated landscape has its own persistent toggle. If location is unknown, allow a clearly labeled simulation preview, without providing real local horizontal coordinates or enabling location-dependent optical follow and arrival verification. The compass/gyroscope switch controls phone browsing separately from calibrated telescope follow. Stop the sensors when leaving the page or entering the background. Dragging the map pauses following.

The lower-left corner has two round buttons in the style of Stellarium Plus.

| Button | Contents |
|---|---|
| Observing tools | Mount directional pad, follow pointing, center on mount, FOV overlays and FOV settings |
| Star map layers | RA/Dec grid (epoch grid `equatorial_jnow`), horizontal grid, meridian, ecliptic, constellation lines/names/boundaries, star labels, atmosphere and DSS |

Show only one of these panels at a time. Grids default to off. Store switch values in `star_map_*` preferences. The target card and either panel are mutually exclusive. Selecting an object closes the lower-left panels. Opening tools or layers first hides the target card. Omit the “Tap an object to select a target” placeholder. Cap panel width at about 360 dp without halving it to reserve space for an empty card opposite.

**WF-03/04 wired up, field acceptance pending.** A short tap on blank sky immediately hides ordinary controls, the target card and panels, preserving the selected target and task. Tap blank space again to bring controls back without reopening the card. A 20 dp lock icon with a 48 dp touch area beside the lower-left tools/layers buttons replaces the buried lock setting. Locking prevents only timed hiding. Manual hide/recall and screen recreation preserve lock state. Unlocking restarts the full 4 seconds. Keep target selection separate from card visibility so coordinate refreshes cannot reopen it. Panel events must not reach the map, and drags or zooms must not count as taps. System and toolbar Back dismiss overlays before leaving a subflow. Active global STOP never participates in dismissal or auto-hide.

The top equipment strip owns night red light. Per user feedback on 2026-10-14, remove the duplicate upper-right star map button. The global switch still synchronizes the Material theme and the map's `setNightVision` red filter.

If no observing site is set, show a short red Set location button at the top. Avoid a persistent “Simulated landscape · Location unset” message. The simulated landscape toggle stays in Layers. Real horizontal coordinates and optical follow still require a valid site. When a site is available, restore standard button styling and show its summary.

**Code** · `StarMapHud.kt`, `StarMapScreen.kt`, `app.js` `setSkyAppearance` / `setNightVision`, `styles.css` `html.night-vision`

**Regression coverage** · `StarMapAssetsRegressionTest.skyAppearanceControlsEquatorialAndHorizonGrids`, `StarMapAssetsRegressionTest.nightVisionTintsTheStarMapCanvas`, `ObservingUiWiringTest.starMapChromeUsesTwoHideableCornerPanels`

---

## Star map — field-of-view outlines

There are two optical trains, main and guide. Draw only the **active train's** field at any time. Both outlines have the same shape. Solid green shows the current field, dashed yellow the target.

| Topic | Decision |
|---|---|
| Optical trains | Each has its own focal length and endpoint, a circle for the eyepiece or a rectangle for the camera. Neither overwrites the other. Show the **guide** train by default. |
| Current outline | `#fov-current` prefers a valid position and measured position angle of the active train. With mount readback alone, show “Current reference · Mount estimate.” If optical geometry is unconfirmed, use the configured field and label it “Current reference.” For an unknown camera angle use 0° and label it “North up · Angle unmeasured.” This reference verifies neither the relationship between optical trains nor cropped coverage. Clear the mount reference on disconnect, lost read capability or invalid coordinates. With no source, never use the map center to invent a pointing position. |
| Target outline | `#fov-target` is dashed yellow. Pin it to the selected RA/Dec or show “Framing only” at map center without a selection. The planned position angle is independent of the current outline and cannot serve as a measured camera angle. |
| Sensor position angle | Follow NINA/WCS, measuring from celestial north toward east. At `0°`, the long edge is tangent to the line of constant declination at the target. For both single frames and mosaics, derive the four celestial corners in a common tangent plane and project each onto the current map. Recompute in real time in horizontal views, near the poles, at ultra-wide fields and during map movement. |
| Mosaics | Camera mode offers `1..10` rows, `1..10` columns, `0..90%` overlap, position angle and panel numbering. Support row-by-row, serpentine and column-by-column orders from any corner. Default to serpentine from top left. Store settings in `star_map_mosaic_*` preferences. |
| Importing framing into a sequence | The map computes each panel center in the common tangent plane. Simple sequences store a list of individually enabled, reorderable, repeatable panels. Advanced sequences generate separate targets, panel metadata, slew, center and exposure instructions. Reimporting a mosaic with the same name updates its existing advanced sequence panels. |
| Solved angles | Convert WCS solutions to sensor position angles consistently. The map can use the solved angle, show deviation from the plan and calibrate rotator offset and direction from the current mechanical angle. A connected rotator can move directly to the framing angle. |
| Refresh | Engine property changes may precede VIEW matrix updates. Redraw both current and target fields once the next render frame completes. This prevents stale off-screen projections from staying cached. |
| Labels | The optical train switch always says Main and Guide, regardless of custom device names. Label FOV rectangles and circles with the **telescope + endpoint**, for example `C8 + 25 mm · 50° Current 1.50°` or `C8 + ASI533 Target 1.20°×0.80°`. |
| Equipment library | In FOV settings, users can add, delete and name telescopes, eyepieces and cameras. Block renaming or deleting a connected camera. Keep at least one entry. |
| Crosshair | Omit the screen-center crosshair (`mount-reticle` was removed). Use Follow or Center on mount to see the pointing position. |
| Plate-solving focal length | In FOV settings, changing focal length writes `plate_focal_length_mm` only for the **guide train with a camera**. Visual use of the main telescope leaves the solver focal length alone. `persistFovPrefs()` must never overwrite that key as a side effect. |
| Existing installations | Migrate existing `star_map_*` keys to the main telescope. |

**Code** · `StarMapOpticsTrain.kt`, `StarMapMosaicConfig.kt`, `StarMapMosaicPlanner.kt`, `SensorAngleRuntime.kt`, `SensorAngleUiHost.kt`, `HostStarMapFovEndpoint.kt`, `observatory_domain/src/optics.rs`, `UserOpticsCatalog.kt`, `StarMapFovOverlay.kt`, `StarMapFovSheet.kt`, `StarMapHud.kt`, `SimpleSequence.kt`, `SequenceRuntime.kt`, `FitsWcsParser.kt`, `stellarium/styles.css`, `fov-position-angle.js`, `app.js` `projectRaDecToScreen` / `renderProjectedRectOverlay`

The host's Rust `optics.computeSensorAngle` handles rotator sensor angle mapping, errors, calibration and mechanical angle conversion. Local Android calls via JNI. Remote Android and Web use `POST /api/v1/star-map/fov` with `operation:"sensorAngle"`. Older hosts without support leave the controls unavailable. The browser has no local Rust fallback. The previous Kotlin computation in `SensorAngleCalibration.kt` has been removed.

**Regression coverage** · `StarMapOpticsTrainTest`, `UserOpticsCatalogTest`, `StarMapFovOverlayTest`, `StarMapMosaicPlannerTest`, `SensorAngleCalibrationTest`, `FitsWcsParserPositionAngleTest`, `SequenceRuntimeHardwareMappingTest`, `FovOverlayLayoutTest.skyOffsetUsesTheSameLinearDegreeMappingAsTheBox`, `StarMapAssetsRegressionTest.overlayApiUsesCurrentAndTargetRoles`, `scripts/tests/star-map-position-angle.test.cjs`

---

## Star map — opening an image solve result

After a successful image solve, the result card offers Open in star map. Open the map with the solved center, rectangular field width and height, and position angle. Temporarily zoom to the outer edges of the measured frame. Use the full WCS footprint when the result includes the WCS center projection. For missing geometry, use the solution's FOV, RA, Dec and rotation angle. This temporary outline is solely for inspecting the result. Leave main telescope, sensor, focal length and persistent FOV preferences unchanged. Back returns to the page that launched solving with the original result intact.

**Code** · `PlateSolveScreen.kt`, `SolvedFrameFraming.kt`, `ObservatoryShell.kt`, `StarMapScreen.kt`

**Regression coverage** · `SolvedFrameFramingTest`, `ObservatoryNavigationTest`, `ObservingUiWiringTest`

---

## Mount — global STOP and manual directional controls

Allow only one kind of motion at a time (`MountMotionRunner`). Show global STOP for GOTO, return to zero and fixed-distance RA moves.

**Manual directional presses (hold to move, release to stop) must never open global STOP.** The directional pad has its own stop button. A popup overlaps the lower-left pad. Opening a new window cancels the press, making the button appear to jump and lose contact. Apply the same rule to shared Capture and Star map pages. Display feedback as an overlay or separate status, preserving directional button layout and ownership of the press. Skip additional success notifications for successful commands.

On the star map, GOTO, return to zero and fixed-distance RA moves **reserve the bottom bar for STOP**. Collapse Observing tools, Star map layers and the target card. Keep STOP centered in the bottom bar, independent of overlay auto-hide. Other pages retain the lower-left popup.

For ordinary GOTO, show STOP **only while the mount is actually moving**. If the mount has been idle from the start, including when it is already near the target or firmware has stopped moving it, keep STOP hidden and end GOTO after several quiet polls. Hide STOP once fast slewing ends, without requiring reported coordinates within 3′. Point & center retains STOP throughout because the operation also includes capture and solving.

The Point & center status strip also offers View progress. After closing the panel, reopen the current task from there. Keep View progress separate from STOP, with neither affected by hiding the target card or ordinary map controls.

Rate chips on the mount page control **manual slew speed**. Tracking has its own row with Stop, Sidereal, Lunar and Solar. Stop sends `:Td#` for OnStep or the equivalent tracking-stop command for the protocol. Consume the reply to avoid leaving a byte on the serial link.

The capture preview has a compact directional control. Four arrows surround the speed dropdown, occupying about 144 × 144 dp at normal font sizes with 48 dp touch areas. Show it by default on a new mount connection. Toggle it from the capture preview overflow menu and retain that choice for the connection. The control shares manual movement and speed state. Hold to move. Stop the current press on release, cancellation, hiding or loss of foreground. Automatic motion and read-only connections disable direction and speed selection. Speed changes also require `canSetSlewRate` from the session or device. Without it, omit the expandable menu and retain a static speed reading and directional jogging. Apply the same `canSetSlewRate` check to rate chips on the shared mount card and solar hardware page. With focus assist on, adjust the control position and limit focus overlay width to leave room for the arrows. In short preview windows, move the pad left to avoid the top-right toolbar.

Tracking status comes from device readback and can be on, off or unknown. Refresh it after connection, GOTO arrival, return to zero, completion of an RA move and stop actions. Continue polling when idle to reflect changes from external sources such as a hand controller. Leave the Stop chip unselected when state is unknown. Connection itself only observes tracking status.

Automatic three-point polar alignment checks tracking before the first exposure and RA moves. Also check after GOTO arrival. If tracking is confirmed off, send one enable command and read back independently. If still off or a supported query fails, end the operation and show an error. After return to zero, read actual status. Adapters that use ordinary GOTO for this move stop tracking on arrival. Track app ownership of tracking separately. Switching to read-only preserves tracking previously started by the device itself. See [tracking diagnostics (Chinese)](../archive/2026-10-regressions/MOUNT_TRACKING_DIAGNOSTICS.md) for protocol references and regressions.

| `MountMotionType` | Global STOP |
|---|---|
| `GOTO` / `HOME` / `RA_MOVE` | Visible |
| `MANUAL` | Hidden (`showsGlobalStop == false`) |
| `IDLE` | Hidden |

The star map directional pad offers Go to zero below the south button, with confirmation first. The mount page and camera sidebar also provide Go to zero / Reset zero.

**Code** · `MountMotionState.showsGlobalStop`, `MountMotionStopBanner`, `ObservatoryCapturePage`, `StarMapHud`, `MountControlScreen`

---

## Mount — time synchronization on connection

USB, TCP, Bluetooth and SynScan Wi-Fi share the same final connection step. On writable connections with time support, synchronize date, time and time zone from the phone, then read back and verify. Report a failure reason if the difference exceeds 10 seconds. Read-only connections only query time. Skip protocols without time support. On sync failure, retain the actual connection state, clear unconfirmed time and prompt the user to check the date, time zone and observing site. The site uses its existing sync action.

OnStep `:SG` expresses UTC minus local time. For example, UTC+8 uses `:SG-08#`. Read `:SG`, `:SC` and `:SL` replies as single bytes. When fetching the time, also read `:GG#` and convert to UTC using the mount's offset. Verify manual time sync by readback as well.

**Site and time panel.** All three clients share the inline `MountSiteTimePanel` in `SharedMountControlScreen`. Keep Read, Apply site and time, manual coordinate application, Cancel, system Back and Escape. The panel avoids a Dialog modal because dismissing one in Compose Web can detach the main semantics owner. `ObservatoryPopupBackHandler` handles system Back and Escape. Buttons retain their existing capability checks. See `MountSiteTimeAccessibilityTest` for regressions.

**Regression coverage** · `OnStepClockTest`, `MountClockConnectionInstrumentedTest`, `MountReadOnlyLoopbackTest`

## Mount — zero position terminology

Avoid the Chinese UI terms “原点”, “返回原点”, “回到原点” and “设为原点” (“origin,” “return to origin” and “set as origin”).

| Operation | Label |
|---|---|
| Slew to the configured home position | **Go to zero** / 回零位 (`home` / `go_home`) |
| Record the current position as home | **Reset zero** / 重设零位 (`set_home`) |

Confirmation dialogs also use “zero position” (零位). Rotators and other accessories share the `home` string for Go to zero (回零位).

**Code** · `home`, `go_home`, `set_home`, `mount_home_confirmation`, `set_home_confirmation` in `values-zh-rCN/strings.xml`

---

## Mount — equatorial and alt-azimuth modes

On connection, **never automatically switch** control mathematics between mechanical configurations based on communication with the mount. Display a model string if available, without changing mode.

| Connection | Source of mode |
|---|---|
| SynScan Wi-Fi (motor protocol) | Before connecting, the user chooses Equatorial / Alt-azimuth. This choice governs encoder ↔ sky conversion, tracking and directional controls. Model names reported by the hand controller (EQ6, AZ-GTi, etc.) are for display only. |
| High-end SynScan over USB | Require an aligned hand controller, then read RA and Dec only. The hand controller handles equatorial or alt-azimuth operation. |
| Direct USB motor link (EQDIR / HEQ5-R Pro USB) | Detect and connect `SkyWatcherMotorAdapter`, sharing the motor protocol with SynScan Wi-Fi. HEQ5 Pro uses equatorial mode. Coordinate conversion uses the site's local app configuration. |
| iOptron | `:MountInfo#` provides the model name, e.g. SkyHunter EQ / AA. The protocol still uses RA and Dec. |
| OnStep / LX200 | No mode switch. |

Choosing the wrong SynScan Wi-Fi mode causes incorrect coordinates and directional controls. Disconnect, change the mode chip and reconnect.

**Code** · `SkyWatcherMountMode`, SynScan chips in `MountControlScreen`, `SkyWatcherMotorAdapter`, `Lx200MountController.connectUsb`, `Lx200MountController.connectSynScanWifi`

---

## Plate solving — focal length, pixel size and field of view

Ask for **focal length and pixel size (or a sensor selection)**. Calculate the FOV required by ASTAP without asking users for the field height.

| Topic | Decision |
|---|---|
| JPG / PNG | Without a FITS `FOVH`, compute arcseconds per pixel as `206.265 × pixel size in µm / focal length in mm`, then multiply by image height. |
| ASTAP `-fov` | For non-FITS images, use the **image height in degrees**. Neither diagonal nor width applies. |
| User-entered focal length | Use the current entry for solving. Never carry a previous solution, such as 525 mm, into the next solve as a fixed input. |
| After solving | Display the **measured focal length** if useful, inferred from ″/px. Keep it strictly as a result. |
| Sensor catalog | Use sensor format to distinguish similar pixel pitches, e.g. IMX455 and IMX571. |
| Connected camera | Three-point polar alignment and solving the current frame automatically use the active main camera's pixel size and dimensions. The optics section shows a read-only summary. A saved catalog sensor cannot override device parameters. Keep manual input available when pixel size is invalid or unavailable. |
| Capture geometry | Live FOV estimates use current ROI and total binning. For a solve, read actual image dimensions, pixel size and binning from the captured file. |
| Existing images | FITS effective pixel size and binning come from the file. Imported JPG/PNG images retain their own sensor selection. Connecting or changing cameras leaves existing image parameters intact. Manual focal length still takes priority. |
| Parameter retention | Switching cameras updates the live summary. New tasks use the current device. Keep automatic device parameters and file metadata out of the manual sensor draft. Restore manual fields after disconnection. Polar alignment samples retain their imported source until recaptured, then switch to live capture. |
| Star map | `persistFovPrefs()` must not overwrite `plate_focal_length_mm`. Write it only for an explicit focal length change in FOV settings for the **guide train with a camera**. |

**Code** · `PlateSolveOptics.kt`, `SolveOpticsFields.kt`, `OpticsEquipment.defaultSensors`, `FitsSolveHints.kt`, the shared optics section on the polar alignment page

**Regression coverage** · `PlateSolveOpticsTest`, `PolarSampleSessionTest`, `SolveCameraOpticsInstrumentedTest`. Coverage includes legacy presets, camera replacement/disconnection, unknown pixel size, file sources and ROI/binning. UI tests verify semantics nodes and actual solver inputs. Enable screenshots as needed.

---

## Point & center — epochs and stopping tolerance

The common mount coordinate interface and star map taps use **JNOW**. The star map catalog and ASTAP WCS use **J2000/ICRF**. Adapters convert the wire protocol's epoch, for example J2000 on the SynScan hand-controller path. Do not label all device readback JNOW. An epoch mismatch can introduce an error large enough to affect the 1′ stopping condition.

| Topic | Decision |
|---|---|
| Before sending to the mount | `EquatorialEpoch.toJnowHours` precesses J2000/ICRF to date and passes JNOW through unchanged. GOTO, sync and Point & center share it. |
| ASTAP results | CRVAL is J2000. Convert to JNOW before comparing with the target and syncing. |
| Centering the map | The solved coordinates here are already JNOW. Use `centerOnRaDec(..., frame = "JNOW")`. |
| Stopping tolerance | Default to **1′**. Complete only if the solved error is ≤1′ at that default. Migrate the previous saved default of 6′ to 1′ on first read, then retain user edits. Adjust in the map's Observing tools. Store 1′–30′ in `star_map_precision_tolerance_arcmin`. |
| Successful iteration | If the mount supports sync, still sync the solved position. This updates the model even if the first solve is already close enough. |

**Code** · `EquatorialEpoch.kt`, `PrecisionGotoMath`, `CameraViewModel.startPrecisionGoto`, Observing tools in `StarMapHud`

**Regression coverage** · `EquatorialEpochTest`, `PrecisionGotoMathTest`, `ObservingUiWiringTest.precisionGotoUnifiesEpochsAndExposesOneArcminTolerance`. On 2026-11-01, the 1′ boundary, old-default migration and virtual centering assertions were updated, awaiting a combined run at packaging time.

---

## Visual synchronization on the star map

Without a camera, center an object in the eyepiece, select it on the map and tap **Sync**. The mount stays still. Sync assigns the object's JNOW coordinates to the current pointing direction. Display Sync beside GOTO without requiring target details to expand. Point & center has its own path and still needs a camera and ASTAP.

| Topic | Decision |
|---|---|
| Epoch | As with GOTO, call `EquatorialEpoch.toJnowHours` before sending to the mount. |
| USB SynScan hand controller | The protocol lacks sync. Align on the hand controller or switch to Wi-Fi / motor protocol. |
| OnStep / LX200 / iOptron / SynScan motor | Use `:CM#` or motor protocol sync. |

**Code** · `StarMapScreen` target card, `CameraViewModel.syncMountToTarget`, `MountModule.syncMountToTarget`, `Lx200MountController.syncTo`

**Regression coverage** · `ObservingUiWiringTest.starMapExposesVisualMountSyncWithoutExpandingTarget`

---

## ToupTek USB connections

The ToupTek SDK uses a file descriptor Android has already opened (`Toupcam_Open("fd-%d-%04x-%04x")`). It does not use libusb itself.

- Keep a Java reference to the open `UsbDeviceConnection` until explicit disconnection. Losing it lets garbage collection close the file descriptor, so the connection fails or drops immediately. ZWO, QHY and ToupTek filter wheels retain connections this way. Assign the handle to a field before `Toupcam_Open` returns.
- Do not set the connection state to `Enumerating` after enumeration. That state covers Connect with a spinner and provides neither timeout nor error. Request USB permission on the main thread. Do not write binning in the camera's `open()`.
- During scanning, list cameras from Android's USB list only. Connect only after the user selects a device. Start the Player One SDK at that point, never while scanning.
- Prevent the guide camera from opening a USB device the main camera already owns. Allow a guide camera to connect by itself, for example when observing through the main telescope and using the guide scope for pointing. Unplugging either camera must leave the other session connected.
- For wired OnStep, poll `:GR#` with DTR/RTS low first. Toggling DTR on connection resets the board and makes a quick reconnect fail before startup completes. On disconnect, wait for serial port closure to finish before the next open.
- List PIDs missing from the SDK model table even when `getModelName` is empty. Consumer VIDs include `0x0547`, `0x04B4` for USB2/Cypress and the generic USB3 Vision `0x2BA2` reported on Android by some GPM/OEM 462 cameras. In the industrial overlay, keep `0x2BA2` on Galaxy and use only `isProtocolVendor`.
- Downsample previews only in `FrameProcessor.frameToBitmap` and only above roughly 4 MP. Capture and FITS retain the original image. Typical ToupTek planetary camera resolutions should keep `sampleStep = 1`.
- When replacing `DahengCameraManager.kt` in the industrial overlay, bring across USB handle retention and unknown PID enumeration to preserve the fixes in the public tree.

**Code** · `DahengCameraManager.openToupcamDevice`, `ToupTekDevices`

**Regression coverage** · `ObservingUiWiringTest.toupTekCameraKeepsTheUsbConnectionAlive`, `previewDownsampleIsDisplayOnly`, `PreviewScaleTest.typicalToupTekPreviewSizesStayFullResolution`, `ToupTekDevicesTest`

---

## Camera — keep preview controls in a horizontal row

A landscape preview is too short for six SmallFAB buttons in a vertical stack at the top right (Fit, Night, Panel, Overlay, Focus assist and Center crosshair). The bottom two would cover the focus assist window at the lower right.

| Topic | Decision |
|---|---|
| Always visible | Panel toggle, Fit to window when a camera is connected, and one Preview tools menu. Keep only Pause and REC at the upper left. Use horizontal rows and avoid a vertical FAB stack. |
| Menu contents | Night red light, information overlay, focus assist, image center, image solving and file browsing. |
| When focus assist opens | Collapse the menu automatically to leave the magnifier clear. |
| Focus assist | Select a target within the current capture area. Tap or drag the selection box, then tap Apply for a magnified native-pixel view and two graphs. On narrow screens, tap Focus curves to view them. |
| Capture target | Target in the capture strip and Select target at upper right open one list. Solar System is first, then All deep sky, selected by default. Select a body on the Solar System page. The deep-sky catalog includes bright stars, clusters, nebulae and galaxies. Cards show type, magnitude, coordinates and Guide. The two categories retain separate search terms for this session. Tap a card to select a target. Frame type defaults to Light. Changing to Dark, Flat or Bias preserves the target. Capture is also possible without a target. |
| Capture strip layout | In portrait, keep frame type, target, still format, video format and limit in one row by default, wrapping when necessary. In landscape, use the full available height for the preview and place options and shutter below the right-hand parameter panel. Tap the preview arrow to collapse the panel, retaining shutter and recording controls on the right. Tap it again to expand. In landscape, put the simulation label in a preview corner and tap × to exit. Ellipsize long names on the capture strip and show full names on cards. Place type after the name, wrapping naturally for long names or large fonts. Magnitude and coordinates go on the next line. On phones, put Guide at upper right of each list item and Add to sequence below when enabled. Center a single action vertically. Wide lists can show both side by side, each with at least a 48 dp touch area. In very short landscape windows, put search and categories left of the list. |

For a star, adjust focus slowly and watch for minimum half-flux diameter (HFD) in pixels. With fixed exposure and gain, use peak brightness for comparison. For a planet, box a surface detail or limb and watch for maximum sharpness. Display brightness as a percentage of the camera's linear full scale. Measure within the software selection, preserving hardware ROI and recording dimensions. The interaction draws on the [ZWO ASIAIR focus assist instructions, page 13](https://astronomy-imaging-camera.com/manuals/ASIAIR_User_Manual.pdf#page=15).

Each graph retains the last 60 measurements and scales independently to valid readings. After coarse focus, tap either graph or Reset curves to start fine adjustment from the latest reading. Leave graphs empty without a valid target. Prompt for a shorter exposure on saturation. Tap Reselect target or Back to return to the wide-field selection.

**Code** · `CameraPreviewTools.kt`, `FocusAssistOverlay.kt`, `CameraScreen.kt`

**Regression coverage** · `ObservingUiWiringTest.cameraPreviewChromeUsesOverflowMenuInsteadOfVerticalFabStack`

---

## Target library and star map catalog

The target library uses the map search's `AssetDeepSkyCatalog` directly (OpenNGC, named bright stars, Caldwell and Chinese aliases). Empty searches sort by visibility tonight. The separate 10-item demo list has been removed.

**First WF-01 paths connected.** Star map owns search, the target library and tonight's recommendations. All share the selected target, epoch, active optical train and return destination. Push-to is a star map guidance mode, with no prior visit to a mount tab required. Polar alignment and pointing calibration have separate labels under Observing preparation. The former top-level workbench has been retired. Builds without Stellarium use the native target library and preparation flow. Active tasks retain their starting target snapshot when the user browses other objects.

**Shared target library.** Local Android's `TargetLibraryScreen`, the remote workspace and in-map selection all use `ObservatoryTargetLibraryPage`, with the same title, search, categories, result cards and back action. The session or platform supplies catalog data, location-based ordering and actions. The old `ObservatoryTargetLibraryDialog` has been removed.

**Code** · `ObservatoryTargetLibrary.kt`, `TargetLibraryScreen.kt`, `ObservatoryStarMapScreen.kt`, `RemoteWorkspaceApp.kt`, `AssetDeepSkyCatalog.kt`

**Regression coverage** · `ObservingUiWiringTest.targetLibraryUsesTheStarMapCatalog`, `StarMapPageSharingTest`

---

## Shared media library and FITS sequences

The shared `ObservatoryMediaScreen` and `ObservatoryMediaDetailScreen` host Media. The old `MediaFileBrowser` and `MediaBatchActions` have been removed. Local Android connects files, editing, post stacking and `MediaBatchViewModel` bulk sharing/export/trash through `AndroidMediaWorkspace` and `LocalMediaDetailAdapter`. In a bounded-height detail view, the preview takes the remaining space with a minimum height of 200 dp. When height is insufficient, the preview and editor scroll together on the page. Prefer a 340 dp editor cap and, where space permits, constrain it by remaining height and scroll it independently. With unbounded hosts, size the preview from window height to avoid a small fixed 16:9 or 4:3 preview in portrait. Bounded landscape hosts (at least 480 dp wide and wider than tall) use two columns. The preview fills the left side's height. The right controls occupy 240–320 dp, about 38% of the page width. The panel header retains Back, filename, info and edit, rename and delete. The entire right panel scrolls vertically, with wrapping actions and scrolling metadata, transfer status and errors. Cap the inline editor at 340 dp with independent scrolling, preserving preview size. Read-only and permission messages also belong on the right. Layout regression coverage is in `MediaDetailPreviewLayoutInstrumentedTest`.

The edit action accepts only non-directory files passing `mediaKindSupportsClientEdit` (JPG, JPEG, PNG, FIT, FITS). It requires control and either media edit capability or a local editor slot. On local Android, the `onLocalEdit` slot in `ObservatoryMediaDetailScreen` can still open the local editor for a supported file such as JPG when list editing is disabled. FTS supports host frame preview only and stays out of local editing. Regular files retain preview, download, plate solving and platform editing actions. Local Android also retains single-file sharing.

FITS sequence directories appear as virtual `scope=fits-sequence` entries with directory-level actions only. Hide single-file sharing, rename, edit, download and solve for directories. Local Android can offer frame review, FITS stacking and bulk sharing/export/trash. Remote media uses host-authorized frame previews and single-use tickets. Frame indexes must be valid. The host returns 400 for invalid queries. The remote protocol provides no local bulk archiving slot. Web has no local editing or post stacking slot. See `MediaParityPolicyTest`, `MediaParityWiringTest` and `MediaSolveShareInstrumentedTest`.

**Code** · `ObservatoryMediaScreen.kt`, `ObservatoryMediaDetailScreen.kt`, `MediaParityPolicy.kt`, `AndroidMediaWorkspace.kt`, `LocalMediaDetailAdapter.kt`, `ObservatoryMediaLibraryExtras.kt`

---

## Push-to workflow (StarSense Explorer reference)

The intended workflow is to select a target on the map, complete phone-to-telescope calibration and positioning as equipment permits, follow arrows to push the telescope with short-term attitude propagation during motion, verify with a fresh observation after settling, then observe visually or capture. Once arrival is verified, reduce captures while continuing to track time and confidence. Users can request a fresh fix manually.

**WF-05–08 pending at the time of this note.** Record phone camera center, telescope axis, mount readback and target coordinates independently. Allow a fixed off-axis mounting. Establish the relationship by centering a bright star in the eyepiece or using paired solves with the main camera, without requiring a connected mount. Distinguish read, GOTO, SYNC and axis observation capabilities. A one-point sync does not establish global alignment. Once the user stops moving, never use an old solve or an IMU prediction to skip fresh arrival verification. Cover slow pushes and fine adjustment, motion during exposure, retry cooldowns, invalidated relationships and spherical angular separation. A wizard shell and basic unit tests alone do not establish a complete calibration workflow.

See the [phone plate-solving plan](PHONE_PLATE_SOLVE_PLAN.md) for coordinate sources, the distinction between full attitude and axis calibration, mirror parity, local invalidation of calibration and acceptance criteria. Show only current status and one recommended action in the main UI. Expand for detailed coordinates and residuals.

**Code** · `MotionGate.kt`, `PhoneSkyAttitudeSource.kt`, `PushToExperienceScreen.kt`

**Regression coverage** · `MotionGateTest`, `PushToAutoSolveTest`

---

Camera, mount, guide camera and accessories each connect independently. Keep protocol details within adapters. The UI reads only unified ViewModel state. See `AGENTS.md` for package name and JNI symbol conventions.

---

## Sequences — preserving offline drafts

Adding or editing an exposure in a remote simple sequence immediately creates a pending edit. Save the host revision and baseline draft for conflict checks. A fix to `pendingSimpleEdit` corrected reversed original and draft values that previously made new edits look identical to the host draft and disappear immediately. When offline with pending edits, the shared sequence page displays “Changes retained. Continue when the connection returns.” It sends no implicit writes. Host revision or baseline changes still invalidate the old draft. See `RemoteSequenceEditBindingTest`, `SequenceActionGuardTest` and `RemoteSequenceDraftTest` for regressions.

---

## Sequences — parameter density and expansion

Lay out sequence fields in portrait on phones according to content length. With at least 300 dp available, put two numbers or short expressions per row. Give paths, comments, condition expressions and selection chips a full row. Fall back to one column when deep nesting narrows the space to prevent cramped labels and input.

Tap an instruction title to expand its parameters. Tap it again to collapse. Tapping another instruction closes the previous one and opens the new one.

While dragging an instruction, show a fixed deletion area at the far right of the editor. Stop edge auto-scroll when the instruction enters it. Release to delete. Overlay the area on the editor so it leaves the list's available height intact.

The Start, Targets and End sections accept regular instructions only. They neither show nor accept triggers or loop conditions. The root holds global triggers only. Offer triggers and loop conditions inside the target and sequential instruction sets where NINA supports these collections.

**Code** · `SequenceAdvancedEditor.kt`, `ui/screens/sequence/SequenceTree.kt`

**Regression coverage** · `SequencePortraitUsabilityTest.shortNumericFieldsShareARow`, `tappingAnOpenInstructionAgainCollapsesItsFields`, `draggingToFixedRightRailDeletesWithoutVerticalScroll`

---

## App shell — global status strip and adaptive navigation

At night in the field, observers need to see the state of every device at a glance. The shell therefore keeps a device status strip visible and adapts primary navigation to the available width.

| Topic | Decision |
|---|---|
| Status strip | A persistent 48 dp strip at the top shows camera, mount, guiding, cooling, filter wheel and motor focuser using color, text and icons together. Red night vision and Settings stay fixed at the right. Under WF-02, tapping a pill opens that device's quick controls over the current task, or a targeted connection panel if disconnected. Full controls / Manage equipment explicitly opens details. Avoid sending users to the equipment overview by default. |
| Primary navigation | Four task workspaces, Star map / Capture / Media / Equipment, plus the requested Tools shortcut page. Start in Capture. Retain adaptive bottom navigation and side rail. Use a rail at widths ≥600 dp, or in landscape at ≥520 dp. Keep recognizable labels and touch areas, reflow at large font sizes and support scrolling on short rails. |
| Landscape space | Rail width is 72 dp with labels and 56 dp for icons alone, with touch areas of at least 48 dp. At large font sizes, grow to fit and allow scrolling. Extend the window into the cutout area with a full-screen background. Handle cutout insets separately for navigation buttons and opposite-side content, applying vertical cutout insets consistently so controls remain usable. Float guiding status at the upper left of the image, which still fills its layout area. |
| Settings | The global Settings action at the right of the status strip replaces a primary navigation item and takes one tap from any page. |
| Tool ownership | WF-01 assigns polar alignment and pointing calibration to Star map → Observing preparation, guiding to Capture, live stacking to Tools, and files, post-processing and single-image solving to Media. The user requested a top-level Tools page again on 2026-10-14. Its centralized shortcut cards use the same routes and state. At the time of this decision, `SequenceFeature.ENABLED` gated sequences and release builds had no entry. |
| Equipment hierarchy | WF-02 uses equipment list → individual device details for full management. Avoid a second row of all-device tabs below the global strip. Quick actions and details share device identity, connection and control state. |
| Back | Under WF-03, dismiss the keyboard, then the top overlay/full-screen mode, then steps and subpages one level at a time. Switching between peer workspaces must not grow the stack indefinitely. System Back at any other workspace root returns to Capture. Only the starting root allows system exit. Root pages have no toolbar Up for exit. Preserve the actual in-app origin. For externally opened files, respect platform Back/Up differences and never hard-code a return to Mount. |
| State retention | WF-01/03 preserve target, map view and zoom, optical train, calibration and resumable workspaces across pages. Going back must never silently disconnect, reset accumulation or change a task's target. Existing background pause rules still apply. Stop held motion controls on gesture cancellation or lost interaction to prevent continuing movement. |
| Camera control panel | Keep a persistent readout strip for exposure, gain, cooling and frame rate. Tap a value to jump to its section. Task tabs are Capture / Device / Image / ROI / Info. Device contains telescope and cooling controls. |
| Touch sizes | Primary action targets ≥48 dp. Status pills and grouped selectors have a visible height of 40 dp. Preview overlay buttons are 44 dp visually with a 48 dp touch area. Leave ≥12 dp between adjacent step controls or hazardous actions. |
| Typography | Chinese body text has a 13 sp minimum. Use monospaced digits for continuously changing values such as exposure, RA/Dec and temperature. |

**Code** · `ObservatoryStatusBar.kt`, `ObservatoryNavigation.kt`, `ObservatoryPills.kt`, `ToolsScreen.kt`, `CameraScreen.kt` (shell portion), `ControlPanel.kt`, `ui/theme/Tokens.kt`, `ui/theme/Type.kt`

**Regression coverage.** Retain `ObservingUiWiringTest` checks for map follow, global STOP, plate-solving focal length, zero position wording and related protections. Update old route assertions with the new design. Verify navigation, gestures, discoverability and real-device behavior in batches under [UX-01–UX-13](OBSERVING_WORKFLOW_DESIGN.md). Source string assertions alone cannot establish completion.
