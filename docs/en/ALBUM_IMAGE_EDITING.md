# Editing a single image in the media library

[简体中文](../ALBUM_IMAGE_EDITING.md) | **English** · [Documentation](INDEX.md)

**2026-10-25.** Open **Media → Image → Edit**. This feature reuses the existing media library and viewer. Implementation, automated evidence, and device acceptance are tracked separately.

## Current capabilities

- Edit a single JPG, PNG, or uncompressed FIT/FITS image. FITS recording directories continue to use the existing viewer.
- Apply LP700 color conversion, one-shot auto white balance, RGB channel gain, brightness in EV, black and white points, and a gamma curve. Preview and reset the curve.
- Save a copy as JPG, PNG, or FIT. View the result immediately or find it later in the library.
- Previews have a size limit. Saving rereads the original at full resolution. If memory is insufficient, the app explains the problem and offers a retry.
- Adjustments survive rotation. The ViewModel owns the save job. Handle unsaved changes on exit and remove temporary files from a canceled save.

## Pixel and FITS contract

FITS input supports BITPIX 8, 16, 32, and −32, applying BSCALE/BZERO. Encode 8-bit and 16-bit integer input as UInt16 according to its physical range. For 32-bit integers and floating-point input, scan the range with a fixed-size buffer before quantizing to 16-bit working precision. Read monochrome images, three-plane RGB images, and camera images with an explicit BAYERPAT. Preserve sensor phase for RGGB, GRBG, GBRG, and BGGR with XBAYROFF/YBAYROFF offsets. Use bilinear demosaicing for color Bayer data. Read the material type from the header.

The current editor stores unsigned 16-bit samples in a ShortArray. Monochrome requires 2 bytes per pixel and RGB requires 6. Normalization uses an integer lookup table. LP700 and white balance use Int/Long fixed-point arithmetic. Curves use a 65,536-level UInt16 lookup table. Parameters and small statistics retain floating-point scalars. Fix the common black and white window and LP700 gains once, then reuse them for previews, region inspection, and full-resolution export. Keep the original range separate from the display window so channel values outside the window survive until LP700 processing.

FIT output is big-endian UInt16 using the standard `BITPIX=16`, `BSCALE=1`, and `BZERO=32768` convention. Color output uses `NAXIS=3` and `NAXIS3=3` with separate R, G, and B planes in that order. Monochrome output is two-dimensional. `BUNIT='display intensity'`, `EDITED=T`, `COLORSPC`, `DATAMIN=0`, and `DATAMAX=65535` identify display data. PNG uses 16 bits per channel and JPG uses 8. Reading and recipes remain compatible with older Float32 display FITS files. The input stays intact. The edited output contains nonlinearly processed display data.

Saved files include JSON metadata for the source, normalization window, processing parameters, LP700 attribution, and source FITS header. FIT also embeds an `EDITMETA` extension. The primary header retains relevant exposure, equipment, and geometry data. The input file holds the original scientific data. Reopening a display FITS uses its display domain.

Save JPG and PNG under captures/JPG and FIT under captures/FITS. Both use the existing media index. Use unique names and hidden temporary files. Publish the image and parameter files together after both are complete.

## Verification record

- Numerical regressions cover RGB plane order, precision finer than an 8-bit step, integer and floating-point scaling, four CFA patterns with offsets, curves and white balance, invalid input, and cancellation.
- Android regression test sources cover full-resolution export in all three formats, pixel agreement between preview and PNG, original SHA-256, cleanup on cancellation, rejection when the source changes, entering the editor from the viewer, and opening a saved result.
- On 2026-10-25, main code and Android test sources compiled. All 17 related JVM regressions passed with no failures or errors. These included five new numerical and file checks and 12 existing FITS and library regressions.
- `lintDebug` passed with 0 errors, 248 warnings, and 13 informational findings. No suppressions or baseline were added.
- The command for this run was `gradlew.bat :app:testDebugUnitTest --tests com.indigo.mobileobservatory.media.MediaImageEditingTest --tests com.indigo.mobileobservatory.stacking.StackFitsWriterTest --tests com.indigo.mobileobservatory.stacking.StackFitsPreviewTest --tests com.indigo.mobileobservatory.recording.MediaLibraryTest :app:compileDebugAndroidTestKotlin :app:lintDebug -PstellariumNonCommercial=true -PsequenceEnabled=false -PemulatorTest=false`.
- No Android device was connected. UI operation, saving during rotation, peak memory, and RGB FITS display in other software still need device testing.

This feature shipped in the `v1.0.9` / build 50 prerelease. The GitHub Release is authoritative for its status and installation files. The stable channel remained at `v1.0.8` / build 49.

## Image inspection, edit recovery, and related media (follow-up work)

This change extends the existing library workflow without changing the version or release attachments. The published v1.0.9 / build 50 still uses the previous Float32 implementation. The improvements below describe the working tree at that time.

### Image inspection

- The viewer supports pinch zoom, panning, double-tap, and explicit Fit and 1:1 buttons. Once 1:1 loads, one source pixel corresponds to one physical screen pixel. When zoomed in, both system Back and toolbar Up first restore Fit.
- Compare the original and adjusted result using a split view in the editor. A slider moves the divider. Both sides share zoom and pan.
- The RGB histogram uses logarithmic counts and reports the fraction of sampled preview pixels with any channel at 255. A highlight clipping mask overlays the displayed result. These metrics describe the preview. Assess sensor saturation from the original scientific data.
- Detailed inspection reads the visible region and a small margin, selecting the sampling level by zoom. At 1:1, read source pixels. Limit the tile cache to four entries and 24 MiB, accounting for the current display and in-flight allocations separately. A failed read preserves the preview and allows retry.
- JPG and PNG preview and export share EXIF orientation handling. Restore zoom, divider position, and inspection toggles after rotation.

### Recoverable editing

- The image task's ViewModel holds up to 80 undo and redo steps. A continuous slider gesture counts as one step. Starting a new branch clears the previous redo branch.
- Saving a recipe atomically writes the source fingerprint, normalization window, LP700 gains, and all editing parameters to the private `files/image-recipes/` directory. Saving an image updates the original's recipe too. When leaving with unsaved parameters, users can save the recipe and exit.
- Reopening the original restores the latest saved recipe. Reopening an export uses that version's recorded recipe. Restore samples from the indexed original after checking path, length, and modification time. If the original is unavailable, tell the user and use the current export as a new source.
- Both export parameter files and FITS `EDITMETA` contain the recipe. When an older export lacks `lpGains`, estimate it again from the original.
- Saved recipes survive app process restarts. The current ViewModel holds unsaved history, which can be lost if the system reclaims the process. Uninstalling the app deletes private recipes.

### Related media and batch actions

- The library groups related material by default, with a flat view available. Label each role and group the original recording, linear FITS, stacked display PNG, and edited versions together. If a category filter matches any member, show the whole group.
- Resolve source relationships only against the currently visible media index. Continue to exclude active recordings, hidden files, and temporary files. Keep files with identical names separate if their origins are ambiguous.
- Multi-select supports choosing an entire group, ZIP export, and Android system sharing. The ZIP includes the selected original files, image parameter JSON, and a `manifest.json` listing group relationships. FITS recording directories include their FIT/FITS frames. Preserve selected file formats.
- Stream archives through hidden temporary files. Remove temporary output when the source changes or an operation fails or is canceled. The system save picker supplies the destination. The ViewModel owns the cancelable job. If writing the destination document is interrupted, ask the document provider to remove the incomplete file.
- Share ordinary files via read-only FileProvider URIs. If the selection includes a directory, create a ZIP before opening the system chooser. Limit the archive cache to `cache/media-share/`. Subsequent archive operations remove entries after 48 hours.
- Moving an item to the trash also moves its parameter file and records the original location. Restore only after checking the app media root and filename conflicts. Edited FITS files can return to their original captures/FITS directory.

The following record covers automated results and device acceptance for this batch. Touch interaction, both orientations, system pickers, receiving apps, and large-image memory usage still require an Android device.

### Verification for this batch

- All 29 related JVM regressions passed with 0 failures, 0 errors, and 0 skips. These included nine new library workflow tests and existing media import, numerical editing, media index, and FITS checks.
- New coverage includes slider undo and branching history, task checkpoint recovery, recipe value domains and invalid parameters, atomic recipe replacement and source changes, links between originals, stacks, and edits, identical-name ambiguity, ZIP contents and relationship manifest, cancellation and source changes, restoration of parameters and original paths from trash, and display histograms.
- Main code and Android test sources compiled. New Android checks cover source pixel inspection, recipe recovery, and full-resolution PNG pixel consistency. They had not yet run on a device.
- The final `lintDebug` passed with 0 errors, 250 warnings, and 13 informational findings. No suppressions or baseline were added.
- The final regression command was `gradlew.bat :app:testDebugUnitTest --tests com.indigo.mobileobservatory.media.* --tests com.indigo.mobileobservatory.recording.MediaLibraryTest --tests com.indigo.mobileobservatory.util.FitsIntegerPreviewTest --tests com.indigo.mobileobservatory.stacking.StackFitsWriterTest --tests com.indigo.mobileobservatory.stacking.StackFitsPreviewTest :app:compileDebugAndroidTestKotlin :app:lintDebug -PstellariumNonCommercial=true -PsequenceEnabled=false -PemulatorTest=false`.
- `adb devices -l` was empty. Device checks should cover pinch, double-tap, pan, both Back actions, split comparison and the night histogram, history and saving during rotation, canceling system saves, receiving shares, and memory limits for FITS, JPG, and PNG at several sizes.

## 16-bit processing and memory improvements

- The editor no longer allocates a full-image FloatArray. RGB in the 16-bit working buffer uses 6 bytes per pixel, half the 12 bytes needed for RGB Float32. Statistics, gains, and UI parameters use a small number of floating-point scalars.
- FITS region reads use a bounded row cache. Bayer processing works in source coordinates and reads the neighboring pixels outside the region needed for interpolation. A 512×512 RGB region from a 24 MP source requires a 1.5 MiB buffer.
- At 1:1 and other zoom levels, decode only the visible region and a margin. JPG and 8-bit PNG use BitmapRegionDecoder. The 16-bit PNG path supports grayscale, RGB, alpha, all five row filters, and Adam7. Map regions through EXIF and use the same window and coefficients as full-image processing.
- Process PNG and FIT output in strips of 32 rows, keeping the original dimensions and 16 bits per channel. FIT seeks to write R/G/B planes. PNG streams compressed IDAT chunks. For JPG, retain only the full-size native ARGB bitmap required by the encoder and a small working strip.
- Budget ART-managed buffers separately from native Bitmaps. The native budget accounts for available system memory and the reserve threshold. Use `Runtime.maxMemory()` only for the managed heap.
- For read-only display of small legacy stacked FITS images, prefer the saved display PNG from the same group. If absent, reuse the advanced recipe saved by the stacking module. Stack accumulation and this legacy display fallback keep their existing scientific precision. Opening the image in the editor uses the 16-bit path described here.
- Added independent JDK ImageIO samples for grayscale and RGB PNG16, both ordinary and Adam7. See `app/src/test/resources/media-u16/README.md` for the generation command.

Assess quantization and actual peak memory separately. Automated checks cover bit depth, code values, source preservation, and region consistency. Device acceptance still covers peak memory, touch panning, rotation, cancellation, and opening FITS and PNG in other software.

Numerical checks covered round-tripping every 16-bit FITS code value, independent parsing of PNG output and external ImageIO samples, transparency, tRNS, Adam7, fixed-point color, bright-star ratios in a narrow window, Bayer region boundaries, EXIF affine mapping, bounded reads from a 24 MP source, and separate managed and native budgets. Check allocation budgets for preview copies, histograms, and highlight masks as well. On insufficient memory, retain the display and show a recoverable error.

The final run passed 41 related JVM regressions with 0 failures, errors, or skips. Main code and Android test sources compiled. `lintDebug` passed with 0 errors, 250 warnings, and 13 informational findings. Android test sources were updated for original file preservation, full-size export in all three formats, region and PNG pixel consistency, rotation, and editing. No device was connected. Android execution and actual peak memory still need hardware testing. This change did not bump the version or redistribute the APK.

## Stacked results and linear sources (2026-10-25)

- Stream stacked display PNGs at 16 bits per channel. Allocate one floating-point processing row and one UInt16 strip. Remove the full-size ARGB bitmap from export. Scientific stack accumulation and linear FITS retain their existing precision.
- Write FITS, PNG, and parameter JSON to hidden temporary files first. Publish them in sequence only when all are complete. Normal cancellation and failure remove this operation's output. Preserve existing files on name conflicts. Files published across directories can become visible at slightly different times. Recovery of a complete group after a sudden process or device crash needs separate verification.
- Open the linear FITS directly from the saved result card to continue editing. After opening a stacked PNG in the library, the editing panel can open the linear stack in its group. Resolve sources only through the media index. Verify filenames in both directions and check source identity. Hide the action if ambiguous.
- Linear sources use the same 16-bit editing, recipes, and three-format export workflow. The original result metadata retains the advanced stacking recipe. Restoring the entire advanced stacking task remains future work.
- New checks cover every PNG16 code value, rollback after export failure or cancellation, and source resolution. Peak phone memory, touch and Back behavior at both entries, and external software display still need device testing.

## In-app selection and sharing a single image (2026-10-25)

- The plate-solving page offers in-app media and device files at the top. The in-app list uses the media index for JPG/PNG, individual FITS, stacking results, and completed frames from FITS recordings. Sequence frames show the parent directory. Exclude hidden files, incomplete files, and files or directories being written. Canceling preserves the current file. A successful selection clears previous solve results. If reading a system file fails, retain the original selection and display the error.
- Open system sharing beside a single file in the library. From the viewer, share either the original file or a display preview. The preview reflects the current display adjustments and is encoded as an 8-bit-per-channel PNG at preview resolution. The original retains its scientific data and resolution. Share the original for full resolution and high bit depth. Use Save as for a full-resolution processed result.
- Single and batch sharing use `FileProvider` content URIs, `ClipData`, and temporary read access. For original FITS files, use `application/octet-stream` consistently in the share request, `ClipData`, and file URI type. Send mixed selections containing FITS as file attachments too. Preserve filenames, extensions, and bytes. Store preview PNGs under `media-share/` in the cache with unique filenames. Remove incomplete output after failure or cancellation. Android cache eviction rules apply.
- Added regressions for the media index, single and multiple share MIME types and readable streams, PNG pixels and original preservation, cancellation cleanup, picker cancellation and recovery, the single-file share action, and returning from plate solving to the original image. With no device attached, Android test execution, canceling the system chooser, third-party receipt, and rotation on a physical device remain separate checks.

This run passed 1,153 JVM tests with 0 failures, errors, or skips. Main code and Android test sources compiled. `lintDebug` reported 0 errors and 297 warnings. The seven new Android cases had not yet run on a device. Standard builds at that time retained `SEQUENCE_ENABLED=false` and `EMULATOR_TEST=false`.
