# Scientific limits of live planetary stacking

[简体中文](../LIVE_PLANETARY_STACKING.md) | **English** · [Documentation](INDEX.md)

`LivePlanetaryEngine` selects frames in one pass, registers them by planetary correlation and accumulates linear pixels. Offline processing can analyze a whole recording in two passes and pick its best frames.

- Reject low signal, overexposure, noise and targets outside the frame first. The default cutoff selects the top 50% of scores in the latest 64 quality-valid frames, including the current one. Reject new frames below the cutoff. Ties can admit more than 50%. Earlier contributions stay in the stack. The window stores only scores.
- By default, pick the sharpest reference from the first three quality-valid frames and show the reference-selection status while waiting. Reuse one private candidate luminance buffer. Neither of the first two startup frames contributes pixels or exposure. The reference provides coordinates only. Score and accumulate the current input using its own exposure. Keep the reference fixed and reuse global subpixel correlation, optional local shifts at multiple alignment points, and rejection of folded grids and excessive edge residuals.
- If all startup frames were blurred and three successive sharper frames with global correlation ≥0.9 fail the edge-residual check, the engine asks the user to clear and restart because the reference no longer matches. Keep the old snapshot, coverage and exposure until explicit reset. Never loosen edge checks, silently re-anchor or mix coordinate systems. The improvement threshold is 1.15 times the reference score. A different rejection or an accepted frame breaks the streak. This diagnostic catches a specific recoverable mismatch.
- Use linear monochrome or RGB input, one source luminance buffer, two displacement grids, double-precision sums and per-pixel coverage. Edges without interpolation support receive no weight. All three color channels share coverage. Preview stretching, color rendering and sharpening leave the science accumulation intact.
- The scientific output has no planetary or field derotation and no sharpening. Planetary rotation or optical changes can blur long stacks. Restart according to the target, equipment and field observations.
- Each session accepts up to 65,535 frames, matching UInt16 coverage counters. One image can contain up to 16,777,216 pixels. The stacking area control proposes an ROI based on binning, algorithm, calibration and available memory.
- Live and offline planetary modes share a Rust Float64 accumulator. Preview reads its display grid directly. Saving temporarily suspends intake on the processing thread and reads normalized RGB and coverage in strips. FITS retains the complete linear image. The 16-bit PNG renderer applies sharpening and local contrast with overlapping neighborhoods between strips. Reset or disposal frees the native accumulator.
- Reset and close can cancel during row scans, registration search or accumulation. Discard a partially written engine in full. Previously published snapshots own independent pixels and weights and remain valid. Each records the online policy, window threshold, reference quality, registration method, rejection counts, effective exposure and budget. Mark unavailable pixel RMS or rotation fits explicitly.

Synthetic regressions compared known subpixel shifts with direct averaging and covered local distortion detail, online blur rejection, retained history, invalid frames, excessive shifts, RGB ratios, exposure, snapshot independence, cancellation and budgets. Default settings were also tested for recovery after a heavily blurred first frame, private startup candidates, true contributing exposure and preservation of coordinates, snapshots and statistics after a reference warning until explicit reset.

Ten numerical engine tests passed. Android coordinator startup, export and switching also passed in the [original update](STACKING_AND_SKY_INTERACTION_UPDATE.md). These results do not establish field accuracy, frame rate or power use.

## Export and display validation on 2026-12-01

Windows JDK 17 with a 128 MiB Java heap processed synthetic 3856×2180 RGB frames through Rust accumulation, floating-point FITS and 16-bit PNG export. PNG used sharpening and local contrast. All three FITS channels at three sampled locations matched the input. Native allocations consume additional process memory.

The same JVM built the default natural display model for 512×384 synthetic monochrome frames and rendered one row. After four warmups, median results across seven calls showed thread allocation falling from 165.89 to 6.58 MiB and elapsed time from 303.48 to 120.31 ms after reusing median-filter sample arrays. Row checksums matched. This measures stack display. Phone acquisition rate and power usage need a connected camera.

A smooth gradient in a synthetic 3856×2180 RGB image tested automatic background correction. Local stellar backgrounds and gradient grids now sample across cells by row, retaining each cell’s original pixel positions and quantiles. With a 128 MiB heap, automatic correction, sharpening and local contrast, saving FITS and 16-bit PNG required 1,607 normalized strip reads instead of 14,024. One desktop comparison took 19.6 s before and 8.5 s after. Both PNG SHA-256 values were identical. All nine sampled FITS channel values matched the input.

## Memory estimates before capture

The stacking area check uses separate app heap and total memory limits. The heap includes Android-managed pixel arrays, registration and filter workspaces. Total memory includes the Rust accumulator, possible JNI copies and preview bitmaps. Estimate each peak from the largest set of allocations alive together during capture, accumulation, preview or export. Other tasks affect actual RSS, PSS and Java heap peaks.

For 3856×2180 Bayer16 input, DDFAPD color output, Bin 1 and no calibration frames, estimates with the Rust accumulator are as follows, rounded to MiB.

| Planetary workflow | Previous heap admission estimate | App heap peak | Total peak including native allocations |
|---|---:|---:|---:|
| Live | 541 | 204 | 514 |
| Offline | 391 | 249 | 527 |

The app retains its 80% heap cap and GC headroom. With a 512 MiB heap, either plan may pass depending on existing heap use and free system memory. Use the smaller of 65% of available memory and available memory minus Android’s low-memory threshold. Reject new tasks if the system is already low on memory. The documented admission estimate includes managed accumulation arrays if the native library is unavailable.

Each live raw frame is limited to 96 MiB. A science image after software binning can contain at most 16,777,216 pixels. Try software binning to preserve the field with larger sensors. If the raw frame itself exceeds the byte limit, use hardware binning or reduce the capture ROI. Building and loading full-frame calibration images still observe the single-image pixel limit.
