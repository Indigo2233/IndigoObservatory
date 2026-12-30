# QHY continuous capture

[简体中文](../QHY_CONTINUOUS_CAPTURE.md) | **English** · [Documentation](INDEX.md)

For single-plane 16-bit monochrome and Bayer modes, the QHY adapter tries continuous SDK preview first. Runtime capabilities and capture conditions determine eligibility.

All four conditions must hold.

- The SDK reports `CAM_LIVEVIDEOMODE`.
- The transfer format is `MONO16` or `BAYER_*16` and exposure is at most 1 s.
- Long-exposure mode, overscan and hardware binning are all off.
- The task does not require per-frame verification for science FITS acquisition.

If the SDK rejects continuous preview, returns unexpected 16-bit frame geometry or delivers no valid frame for 12 consecutive seconds, the adapter logs the reason and disables 16-bit continuous preview for the current readout configuration. Once it can stop the old stream safely, it restarts in single-frame mode. A change to readout mode, format, ROI or binning allows another attempt with that configuration.

Single science exposures are available on every QHY camera that supports a 16-bit single-plane mode. The scheduler still uses the single-frame interface for exact exposure boundaries, guiding references and FITS recording.

Regression tests are `QhyContinuousPreviewTest`, `QhyTransferDepthTest` and `QhyFrameBufferTest`.
