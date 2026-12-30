# Indigo Observatory (靛空台)

[简体中文](../../README.md) | **English**

[![Android CI](https://github.com/Indigo2233/IndigoObservatory/actions/workflows/android-ci.yml/badge.svg)](https://github.com/Indigo2233/IndigoObservatory/actions/workflows/android-ci.yml)
[![Android Nightly](https://github.com/Indigo2233/IndigoObservatory/actions/workflows/android-nightly.yml/badge.svg)](https://github.com/Indigo2233/IndigoObservatory/actions/workflows/android-nightly.yml)
[![License: AGPL-3.0](https://img.shields.io/badge/License-AGPL--3.0-blue.svg)](../../LICENSE)

Indigo Observatory lets you control a telescope and imaging equipment from an Android phone or tablet. Connect just a mount to find a target, just a camera to take pictures, or combine a camera, mount, guider and accessories for a full observing session.

[Download the latest release](https://github.com/Indigo2233/IndigoObservatory/releases/latest) · [Try virtual observation](VIRTUAL_OBSERVATION.md) · [Documentation](INDEX.md)

The repository is named `IndigoObservatory`. The Android package remains `com.indigo.mobileobservatory` so existing installations can receive updates.

## What you can do

| Module | Features |
|---|---|
| **Camera** | Live preview from USB astronomy cameras, exposure, gain, region of interest (ROI), FITS/JPG images, SER/PSER/MP4 recording, cooling and readout modes |
| **Mount** | Slew at different speeds, use GoTo, return to zero, sync and read or write site coordinates. Global STOP is available during automated moves. |
| **Star map** | Browse Stellarium Web, select a target for GoTo, use the direction pad or run **Point & center** with plate solving, sync and a corrective slew. |
| **Plate solving** | Built-in ASTAP solves a fresh exposure or a loaded image for centering and polar alignment. |
| **Polar alignment** | Three-point alignment following NINA TPPA, with automatic or manual sampling, true or refracted pole, continuous error estimates and automatic completion within tolerance |
| **Guiding** | Independent guide camera, multi-star lock, calibration, hysteresis and low-pass algorithms, RA/Dec graphs and RMS error |
| **Solar line scanning (SHG)** | Reconstruct a solar disk from monochrome SER files and supervise repeat sweeps with OnStep. Slit drift measurement and auto-centering are off by default. Accuracy still needs field testing. [Setup and troubleshooting](SOLAR_SCAN_IMPLEMENTATION.md#slit-centering) |
| **Accessories** | Motorized focusers, lens covers, flat panels, camera rotators (CAA) and filter wheels, with automatic detection for supported serial devices |
| **Playback** | Play local SER files and image sequences. |
| **Planet tracking** | Move the recording window with the planet while keeping the camera ROI fixed. Optionally use an OnStep mount for centering. [Setup and field checks](PLANET_CAPTURE_TRACKING.md) |

## Supported equipment

**USB cameras**

- Public builds support ToupTek, ZWO ASI, QHY, Player One Camera and Daheng Galaxy USB3 Vision cameras.
- A single Player One camera has been tested on real hardware in both the imaging and guiding roles. Two simultaneous Player One cameras still need testing. See the [integration record](archive/PLAYERONE_CAMERA_PLAN.md).
- For other models, check the capabilities of the actual release APK.

**Mounts**

| Protocol | Connection |
|---|---|
| LX200 / OnStep | Bluetooth SPP, USB serial, TCP |
| iOptron V3 | Bluetooth, serial, TCP |
| Sky-Watcher SynScan | SynScan Wi-Fi and other supported transports |

**Accessories**

- ToupTek EAF focusers and filter wheels.
- Custom serial devices with automatic detection, including focusers, DLC covers and flat panels, and ECAA rotators.

Compatibility depends on the USB device and protocol. Developers can generally add devices through existing adapters.

## Typical workflows

**Visual observing and GoTo**

1. Connect the mount. Set or sync the observing site and time.
2. Open **Star map**, pick a target and select **GoTo**.
3. Optionally use **Point & center**. The main camera takes an exposure, the solver determines the position, and the mount syncs and slews again to refine the pointing.

**Deep-sky imaging**

1. Connect the main camera and mount. Run three-point polar alignment if needed.
2. Connect the guide camera, calibrate and start autoguiding.
3. Capture images or record video with the main camera. Use **Equipment** to operate the filter wheel, focuser and rotator.

**Before moving the mount**

Check cable clearance, travel limits, site coordinates and time before a GoTo or a fixed-distance move. **STOP** is available on every page during GoTo, moves to zero and fixed-distance moves. For a manual slew, release the direction button or use the stop control on the pad. On a fault or disconnect, the app attempts to stop both axes.

## Interface languages

The app supports Simplified Chinese and English. It defaults to Chinese on Chinese-language devices and to English otherwise.

## Build and install

Install **JDK 17**, the Android SDK and NDK `25.1.8937393`. From the repository root, initialize the submodules, including `mjsolex`. See the [engineering guide](../../AGENTS.md) for native build requirements.

```powershell
git submodule update --init --recursive

# Build without the Stellarium Web assets.
.\Build.ps1

# Standard development build with sequences and the Stellarium Web star map.
# Non-commercial distribution is subject to the AGPL requirements below.
.\Build.ps1 -NonCommercial

# Signed release candidate. Configure the keys as described in the release guide.
.\Build.ps1 -Release -NonCommercial
```

Install the APK from `bin/Installer/IndigoObservatory_android.apk`.

GitHub Actions also builds a signed test APK daily and keeps the artifact for 14 days. See [nightly builds](../RELEASE_PROCESS.md#nightly-builds) and the [Actions page](https://github.com/Indigo2233/IndigoObservatory/actions/workflows/android-nightly.yml).

## License

Original source code in this repository is licensed under the [GNU Affero General Public License v3.0](../../LICENSE) (AGPL-3.0-only). Third-party components retain their respective licenses.

Stellarium Web Engine retains its upstream copyright and AGPL-3.0 license. When distributing an APK with Stellarium assets, provide the corresponding source, build instructions, copyright notices and full license text. See [Stellarium source delivery](AGPL_SOURCE_DELIVERY.md). Camera SDKs, catalogs, images and other third-party materials remain subject to their own licensing and redistribution terms.

## Related documentation

| Document | What it covers |
|---|---|
| [Engineering guide](../../AGENTS.md) | Project conventions, package identity, builds and native libraries |
| [Task tracker](TODO.md) | Implementation status, outstanding work and hardware checks |
| [Contributing](../../CONTRIBUTING.md) | Pull requests, testing and hardware evidence |
| [Security policy](../../SECURITY.md) | Supported versions and private vulnerability reporting |
| [Stellarium source delivery](AGPL_SOURCE_DELIVERY.md) | Source obligations for non-commercial builds |
| [Documentation index](INDEX.md) | Current designs, implementation plans and validation records |
| [Design notes](DESIGN_NOTES.md) | Star map tracking, STOP, zero position, mount types and plate-solving optics |
| [Release process](../RELEASE_PROCESS.md) | Signing, release candidates and go/no-go checks |
| [In-app updates](../APP_UPDATE.md) | Manifest format, verification and publishing |
| [Hardware smoke tests](../testing/HARDWARE_SMOKE_TESTS.md) | Device test matrix |
| [Phone plate solving and Push-to](PHONE_PLATE_SOLVE_PLAN.md) | Pointing and calibration for phones, telescopes and mounts |

## For developers

- Kotlin and Jetpack Compose provide the UI. Shared pages use Compose Multiplatform in `remote-shared/`.
- CMake, JNI and Rust integrate vendor SDKs, ASTAP, image processing and scientific computation.
- Camera, mount and accessory modules report to a shared ViewModel.
- [GitHub Actions](../../.github/workflows/) runs unit tests, debug and release builds, signing checks and lint.

See the [engineering guide](../../AGENTS.md) for implementation constraints.

## Community and support

**QQ group**  [1135390658](https://qm.qq.com/q/Y3pDX5oIyA) · Share observing tips and report issues. Please [report vulnerabilities privately](../../SECURITY.md).

**WeChat donations**  Indigo Observatory is free and open source. You can support Indigo’s work on the project. All features are available whether or not you donate.

<p align="center">
  <a href="../assets/qq-group.png"><img src="../assets/community-qq.svg" width="332" alt="Join QQ group 1135390658. Open the original code."></a>
  <a href="../assets/donate-wechat.png"><img src="../assets/support-wechat.svg" width="332" alt="Support Indigo via WeChat. Open the original code."></a>
</p>
