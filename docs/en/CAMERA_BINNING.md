# Choosing and verifying camera binning

[简体中文](../CAMERA_BINNING.md) | **English** · [Documentation](INDEX.md)

The selected total bin factor stays fixed. The app first tries the largest native factor advertised by the device that divides the requested factor evenly. It then tries smaller native factors and supplies the remainder in software. For a 4×4 request on a device limited to native 2×2, it combines native 2×2 with software 2×2. Bin 1 preserves the original samples. Connecting a camera keeps its existing default factor.

For compatibility with capture and geometry code, `CameraBinningCapable.currentHardwareBin` describes the native factor of the SDK output. `binningStateVerified` tells callers whether they can rely on that value. `sensorHardwareBinningActive` separately confirms sensor mode. The native factor is always positive. An unknown state stops acquisition and prohibits use of a cached factor.

## Vendor paths

- **ToupTek** enumerates `Toupcam_get_BinningNumber/Value/Method` and accepts symmetric factors only when it can restore 1×1. It prefers Average, then Add. Skip is a separate subsampling mode. The adapter calls `Toupcam_put_Binning` and checks the actual factor and method with `Toupcam_get_Binning`. SDK digital binning (`OPTION_BINNING`) stays at 1 and the existing software path supplies the remainder. Discovery is read-only. Probing by writing 2, 3 and 4 on connection previously stalled some cameras.
- **ZWO** reads the SDK’s advertised factors, enables writable `ASI_HARDWARE_BIN` when available and reads it back. It also verifies the ROI, output factor and image type. Older models without the control retain native SDK ROI binning.
- **Player One** combines `supportsHardwareBin()` with a writable `HARDWARE_BIN` control to enable sensor mode. It reads back the switch, `imageBin`, output dimensions and pixel format, preserving the selected bit depth.
- **QHY** uses the capability query and `SetQHYCCDBinMode`, and checks the result of `SetQHYCCDResolution`. There is no separate readback for sensor mode, so the UI identifies this as the SDK path.

On acquisition restart, ZWO and Player One prefer available hardware modes again and recheck format and geometry. If the SDK rejects sensor mode but native output is valid, the app keeps the SDK path. A confirmed hardware mode does not establish pre-ADC charge summing on every CMOS model. Read noise and dynamic range depend on the sensor and vendor implementation.

## Geometry, CFA and recovery

Before a change, stop acquisition and save the mode and ROI. Publish the new state only after a successful write and matching readback. On rejection or mismatch, restore the previous factor, digital bin settings and ROI, then try a smaller factor or software binning. If restoration fails, mark the state unknown and leave capture stopped so new frames cannot be interpreted with stale geometry.

ToupTek uses the post-binning `get_FinalSize` for ROI coordinates. `roiSensorScale` records the sensor scale. The current SDK RawFormat FourCC determines monochrome or Bayer interpretation. Verified hardware-binned Bayer output uses the resulting CFA and preserves the original effective bit depth. A factor change discards old buffers and capture generations.

The main camera UI distinguishes hardware, SDK, software and mixed paths. Guiding uses frames directly from its independent adapter and retains the existing controls and defaults.

## Validation

Automated tests cover read-only enumeration, symmetric factors, Average/Add selection, accepted writes with inconsistent readback, disabling digital binning, invalid dimensions, full restoration and restoration failure, largest-divisor selection and pixel-by-pixel decoding with a verified CFA. The Android build checks JNI linkage against bundled official SDKs. The change replaced no vendor binaries.

For each camera, check factors 1, 2 and 4, ROI changes, RAW8 and higher bit depths, actual dimensions and hardware-switch readback. Verify color, saturation and USB throughput. After a sensor binning change, capture darks and flats with matching readout settings.
