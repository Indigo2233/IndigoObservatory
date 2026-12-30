# Visible-light camera color and SER CFA selection

[简体中文](../CAMERA_COLOR_AND_SER_CFA.md) | **English** · [Documentation](INDEX.md)

2026-10-14. Two color chart screenshots from an AE676C (3536×3536) prompted
this regression fix, delivered with [WF batches 0 and 1 (Chinese)](../archive/2026-10-interaction/WF_PHASE_0_1_ACCEPTANCE.md).
Screenshots alone cannot establish hardware ADC bit depth or the correct
color filter array (CFA). The fixes address specific code errors and were
checked numerically against synthetic raw samples.

## 1. Color errors and scope of the fixes

| Problem | Fix |
|---|---|
| `FrameProcessor` and `SERReader` enabled LP700 infrared conversion by default. Its matrix swaps or combines visible channels and clips negative values. | Normal preview/playback defaults to off. Explicit infrared conversion remains available. No RGGB/BGGR swap was inferred from chart appearance. |
| Large Bayer previews sampled `x*step,y*step` directly with an even stride, placing every output point at the same CFA phase before treating the result as a full Bayer pattern. | Display downsampling selects complete 2×2 CFA cells to preserve all four phases. Orange and blue remain distinct when reducing 3536² to 1768². |
| Software binning mixed different CFA colors while still labeling the result Bayer. | Average each phase separately. Preserve pattern and effective dimensions for bin 2/3/4 and partial edges. |
| Estimating bit depth solely from dark sample values could overestimate it. Bit alignment and byte order could also alter brightness. | Snapshot the known SDK `PixelTraits` when queuing the preview. Use effective bit depth, alignment and byte order when known. Detect only unknown layouts. |
| White balance followed display stretch/clipping, and one-shot AWB affected only the next frame. | Calculate white balance on linear sensor samples, apply to the same frame and then map to the display. |
| MP4 treated RGB24/RGB48 as monochrome and ignored known high-bit-depth layouts. | Read RGB/BGR, left/right bit alignment and byte order correctly. Freeze the layout at recording start so the writer never follows changing camera settings. |

Normal camera JPG, preview and MP4 paths use explicit pixel layouts. Single
capture freezes the target name before waiting for a frame. Browsing another
target leaves the pending capture name intact. SDK binaries are unchanged.
Raw SER/FITS recordings, scientific calibration and stacking bypass display
matrices and downsampling.

The FITS viewer has a help button beside LP700. Its dialog explains applicable
filters, processing stage, data boundaries and why to leave it off by default.
It credits the author and source. Closing it preserves the file and LP700 state.

2026-10-15. Updated the credit to **奎木娘HIP5447** as supplied by the user,
with the same name in both languages. The help dialog and Settings →
Diagnostics acknowledgments share a component. The homepage
`https://space.bilibili.com/455218677` opens through the system URI handler,
with feedback if no browser is available. Opening it or dismissing help
preserves the image and LP700 state.

### Red cast at the Galactic center with LP700, real-image reproduction pending (2026-10-15)

A user reported that the Galactic center appears redder in the phone preview
than on desktop. At first, the same raw FITS, desktop formula/settings and
reference screenshot were missing. The color shift has yet to be reproduced.
Matrix coefficients, white balance and display settings stayed unchanged.
The credit correction did not resolve this color issue.

**Processing paths checked**

- Integer/external FITS. Choose the display window by percentile. For Bayer,
  convert to 8-bit and demosaic, then apply the LP700 matrix and whole-image
  white balance. For RGB, apply the matrix to display-window-normalized values.
  Follow with 8-bit background correction and the display curve.
- Normalized Float32 FITS exported by this app. Apply the LP700 matrix and
  whole-image white balance to linear floating-point data before restoring
  the saved display recipe. Quantization, windowing and post-processing
  differ from the integer FITS path.
- Explicit LP700 on live cameras and SER. Process mapped preview pixels,
  then apply whole-image white balance and background correction. Preserve
  raw scientific data.

Compare the same file using the same CFA and demosaicing method, plus the
desktop LP700 formula, white balance and stretch. Compare four stages —
linear RGB, matrix output, white-balanced values and final display. Record
negative values and highlight clipping. Once the difference is understood,
add a numerical regression for the actual call path. On 2026-10-15 the
original `pp_0000.fits` was retrieved from the user’s vivo phone and LP700
was confirmed enabled. Desktop reference results and intermediate settings
remain unavailable. The read-only PixInsight connection timed out, leaving
the comparison incomplete.

## 2. Where to set CFA and what it changes

Open **Media → Videos → Post-processing → Color filter array (CFA)** or
start from Import Video. Auto reads the file declaration by default.
Overrides include monochrome, RGGB, BGGR, GRBG and GBRG. Monochrome SER
reading already existed. The new override handles missing or incorrect CFA
metadata.

- Monochrome keeps one channel without demosaicing. Bayer offers DDFAPD,
  VNG and bilinear.
- CFA describes the file’s output grid. Do not apply the capture ROI offset
  again. Three-channel RGB/BGR files cannot be interpreted as raw CFA.
- Leave original files and header fields unchanged. External files follow the
  existing import-copy workflow. Unknown but valid single-sample flags allow
  retaining a copy, choosing a pattern and rereading. Negative values and
  invalid containers remain rejected.
- Changing the pattern rereads the preview and invalidates prior quality
  analysis and stacking results. If analysis or a result exists, offer Change
  or Cancel. File identity stays separate from decode identity to prevent
  stale analysis being reused with a new pattern.
- FITS/JSON exports record original header `colorId`, selection mode, actual
  sensor pattern, bit order and demosaicing algorithm for traceability.
- Each new calibration master has its own CFA selection. Its effective
  pattern is fixed. Reject masters incompatible with light frames. A light
  override never silently applies to every calibration frame. BIAS/DARK/FLAT
  are all optional.

## 3. Verification and remaining field tests

### MP4 and large-frame stacking startup fixes (2026-10-17)

- For MP4, read ByteBuffer capacity before obtaining and filling Image.
  Once Image is acquired, avoid `getInputBuffer` on the same index because
  that invalidates it. If Image is unavailable, reacquire the ByteBuffer.
  See the [Android MediaCodec input buffer contract](https://developer.android.com/reference/android/media/MediaCodec#getInputBuffer(int)).
- Write each Y/U/V plane using its actual position, rowStride and pixelStride.
  This supports shared UV/VU storage without guessing chroma order from
  relative ByteBuffer positions. Truncated buffers, writing, EOS drain and
  muxer finalization failures propagate to the recording session. Empty videos
  fail. Encoder dimension selection also checks frame rate. MP4 accepts
  RGB/Live View display frames. SER/PSER/FITS retain scientific source
  requirements. The test camera only demonstrates actions and saves nothing.
- `CalibrationGeometry` checks metadata validity only. Reading a large SER
  header or leaving calibration disabled must not produce a premature
  `calibration_dimensions` error. Master creation/loading, live stacking and
  post-processing still check dimensions and memory before allocating pixels.
  This fix retained the 4.19-million-pixel cap and algorithm budgets at the
  time. From 2026-10-18, working-set estimates replaced the uniform 4 MP
  threshold. See “Adaptive ROI planning” in `STACKING_CALIBRATION.md`.
- The live Start button and actual startup share dimension and memory checks.
  Excess is marked red. With no selected calibration frames and no recording,
  suggest full-frame N× binning based on declared hardware factors, sensor
  dimensions and algorithm budget. Only a user tap changes acquisition.
  Wait for a fresh frame before starting. Never crop automatically, ignore
  calibration or use display software binning to bypass the raw frame budget.
  For large SERs, post-processing retains file information and CFA/algorithm
  options and suggests reducing capture resolution.
- Tests cover MediaCodec/MediaMuxer writes, decoded MP4 chroma and duration,
  3536² Bayer video, empty recording failure, large image reading/startup
  preflight and existing BIAS/DARK/FLAT paths. S23 Ultra encoding and actual
  camera binning still require hardware checks.

Field logs received on 2026-10-17 showed a Player One **Uranus-C PRO** at
3856×2180 (8,406,080 pixels), initially RAW8 then RAW16. The session ran
build 47. There were no logs from fixed build 48. Full frame exceeded the
pixel cap at the time. Even about 2.1 million pixels after 2× binning might
exceed algorithm memory. Pixel count alone cannot establish eligibility.
Recommendations use actual SDK capabilities and memory budgets, hiding
undeclared factors. The link reported `HIGH_SPEED` / `usb3=false`. RAW8 at
about 4.9 fps and RAW16 at about 2.4 fps are consistent with USB 2.0 bandwidth
limits. This alone does not establish the MP4 failure.

The original `app.log` had no MP4 or stacking exception stacks because those
paths wrote only to Android Logcat. Exportable file logs now include recording
requests/blocks, failed encoder configurations, actual encoding dimensions,
first-frame plane layout, write/finalization failures, stacking dimensions,
budget and rejection reasons, and Player One SDK binning factors and applied
results. Record the first layout once to avoid per-frame disk logging.
Serialize timestamp formatting and writing. Missing logs cannot establish
whether Record was tapped or identify a specific encoder error. Added
3856×2180 RAW16 encode/readback and 585-size budget regressions. User logs
and device serial numbers stay out of the repository.

Real dimensions exposed another issue. Repeatedly scaling already aligned
dimensions through encoder fallback levels compounded aspect ratio errors.
Each level now scales from the original sensor dimensions before 16-pixel
alignment. For example, an encoder limited to 1920×1080 selects 1632×928 from
3856×2180, avoiding the greater distortion of 1632×944.

Player One’s Auto layout comes from the sensor CFA. Output CFA after even
hardware binning is unverified. A smaller 4× frame alone cannot qualify for
color stacking, and devices may lack that factor. Without a verified binning
recommendation, leave Bin 1 and test a smaller acquisition ROI. A 1024×576
Bayer DDFAPD preflight passed within a 128 MiB scientific budget. This is a
reduced-field diagnostic. Full-field 585C color stacking still needs validation.

Relevant automation includes `PreviewScaleTest`, `PreviewRawLayoutTest`,
`SoftwareBayerBinningTest`, `Mp4ColorLayoutTest`, `VisibleLightPreviewInstrumentedTest`,
`PreviewPipelineLifecycleInstrumentedTest`, `SerCfaInterpretationTest`,
`SerCfaCoordinatorInstrumentedTest`, `SerCfaSelectorInstrumentedTest` and
`SERPreviewInstrumentedTest`.

Coverage spans four CFAs × SER/PSER × three algorithms, monochrome/RGB
boundaries, bit alignment and byte order, original byte preservation,
metadata/calibration compatibility, reanalysis after pattern changes, actual
3536² Android Bitmap colors, one-shot AWB and preview queue lifecycle.
See [batch acceptance (Chinese)](../archive/2026-10-interaction/WF_PHASE_0_1_ACCEPTANCE.md)
for results and build artifacts.

No real AE676C was connected. Repeat the color chart capture with the same
light, exposure, gain, readout mode and white balance. Emulator numerical
tests do not establish physical camera color or white balance calibration.
Reference applications may also use different stretch and gamma settings.

### Recording finalization and ROI feedback (2026-10-19)

Stop Recording immediately stops accepting new frames. The original writer
drains the queue and closes the file. The Capture bottom bar shows recording
finalization and prevents another start. The file stays busy until both
finalization and source sidecar update finish. The UI no longer treats a
normal encoder drain exceeding a 3-second blocking wait as failure. Actual
encoding, disk and close failures still propagate. Camera setting jobs await
completion through cancellable suspension. Cancelling a waiter leaves the
writer and recording result intact. Explicit low-level timeouts remain
available for diagnostics and tests requiring a hard failure.

Before changing ROI, Bin, pixel format or readout mode, end any recording,
including MP4. Wait in the background for the old file to finish before SDK
writes. This prevents stale `sampleTraits` from interpreting a new bit depth.
In a minimal reproduction, left-aligned RAW12 read with the initial RAW8
settings produced brightness 235 instead of the correct 71. Each recording
retains its starting layout.

Capture and stacking share ROI application state. Show progress after
acceptance and success after SDK write, ROI readback and capture restart.
Device rejection, mismatched readback or changed configuration shows failure
and retry guidance. Before applying, recheck layout, recording/still capture,
stacking and calibration within the background transaction. On failure keep
the actual camera readback. Dismissing the panel leaves submitted device writes
running. Reopening shows the final result.

Regressions cover suspending and cancelling writer waiters, background
finalization while the UI stops, accepting pixel format only after recording
ends, ROI readback failure and retry, and dialog progress/success/failure.
The connected 32-bit Samsung J7 cannot execute arm64 app instrumentation.
Run the relevant tests on compatible hardware with actual encoders and cameras.

## Vulkan color preview (experimental)

On devices with Vulkan compute, enable this under **Capture → ⋮ → Color filter
array (CFA)**. It defaults to off and accelerates bilinear and directional
Bayer interpolation for main camera color preview only. White balance,
stretch, raw recording, stacking and export keep their existing paths.

The Rust host layer uses `ash` to manage Vulkan instances, devices, memory,
command submission, cancellation and JNI. GLSL compute shaders are precompiled
to SPIR-V. No C++ host implementation of this path is in the tree.

When Vulkan is off or GPU verification fails, Rust `imaging_codec` handles
8-bit Bayer bilinear and directional interpolation. Integer FITS preview,
LP700 color and display tone curves share the same codec. Kotlin owns file
mapping, workspace lifetime and UI state.

After receiving a suitable Bayer preview, the app warms up and processes
three consecutive frames on both GPU and CPU. GPU timing includes strip
upload, computation, synchronization and readback. Compare each result with
the CPU and enable the GPU only when its median time is at least 20% lower.
Reassess on changes to display size or interpolation. Automatically use CPU
when a suitable driver is missing, computation fails or GPU is slower. The
menu shows the current choice. `BayerPreview` logs GPU model, dimensions,
both timings and the selected path.

Buffers cover at most 128 rows plus neighboring rows. Input prefers mappable
GPU-local memory. Readback prefers CPU-cached memory. Together they require
about 2.02 MiB plus driver overhead. Switching off or ending preview allows
submitted strips to finish, stops further dispatch and then frees the device
resources.

On the development RTX 5080 Laptop, the same shader and JNI matched Kotlin
pixel for pixel on 48 inputs spanning four CFAs and both interpolation modes.
Android 14 emulator SwiftShader also passed 40 pixel comparisons and
cancellation tests. With 1920 × 1080 directional interpolation on the
development machine, cached readback and GPU-local input reduced the median
of five runs from 339.1 ms to 8.8 ms. This measures only interpolation and
its transfers. For Snapdragon 8 Gen 2, Dimensity 9300+ and other phones,
compare on/off with the same Release build, exposure, camera ROI, bit depth
and recording format. Record path decisions, preview FPS, frames actually
written and steady-state temperature rise for each.
