# Indigo Observatory (靛空台)

[简体中文](README.md) | English

[![Android CI](https://github.com/Indigo2233/IndigoObservatory/actions/workflows/android-ci.yml/badge.svg)](https://github.com/Indigo2233/IndigoObservatory/actions/workflows/android-ci.yml)
[![Android Nightly](https://github.com/Indigo2233/IndigoObservatory/actions/workflows/android-nightly.yml/badge.svg)](https://github.com/Indigo2233/IndigoObservatory/actions/workflows/android-nightly.yml)
[![License: AGPL-3.0](https://img.shields.io/badge/License-AGPL--3.0-blue.svg)](LICENSE)

Indigo Observatory is a standalone astronomy equipment control application for Android phones and tablets. Cameras, mounts, guiders, and accessories connect independently, so you can use a single device on its own or run a complete observing and imaging setup.

The repository is named `IndigoObservatory`. The Android application ID remains `com.indigo.mobileobservatory` for upgrade compatibility with existing installations.

## Features

| Module | Capabilities |
|---|---|
| **Camera** | USB astronomy camera live preview, exposure/gain/ROI, FITS/JPG capture, SER/PSER/MP4 recording, cooling, and readout modes |
| **Mount** | Connection, directional pad, multi-speed slew rates, GOTO, return to home, sync, site read/write, and a global STOP button during automated motion |
| **Star Map** | Stellarium Web sky map, target selection and GOTO, closed-loop Point & Center (plate solve → sync → re-GOTO), and directional pad overlay |
| **Plate Solving** | Built-in ASTAP solver for captured frames or loaded images, used by Point & Center and polar alignment |
| **Polar Alignment** | Three-Point Polar Alignment (aligned with N.I.N.A. TPPA) with automatic/manual sampling, true/refracted pole, continuous error estimation, and tolerance auto-completion |
| **Guiding** | Dedicated guide camera, multi-star tracking, calibration, hysteresis/low-pass filters, RA/DEC error graph, and RMS readout |
| **Solar Line Scan (SHG)** | Monochrome SER solar disk reconstruction and unattended OnStep back-and-forth scanning. Slit-axis drift detection and auto-correction remain off by default pending field accuracy sign-off. [Usage & troubleshooting](docs/SOLAR_SCAN_IMPLEMENTATION.md#狭缝方向纠偏) |
| **Accessories** | Electronic focusers, motorized dust covers/flat panels, electronic camera angle adjusters (CAA), and filter wheels; serial accessories support auto-detection |
| **Playback** | Local SER and image sequence playback |
| **Planetary Capture** | Fixed camera framing with ROI tracking following the planet, plus optional OnStep mount centering assistance. [Usage & field checks](docs/PLANET_CAPTURE_TRACKING.md) |

Cameras, mounts, guide cameras, and accessories are decoupled. You can connect only a mount for GOTO, or connect only a main camera for capture.

## Supported Equipment (Summary)

**Cameras (USB)**

- ToupTek, ZWO ASI, QHY, Player One Camera, and Daheng Galaxy USB3 Vision cameras (available in public builds)
- Player One Camera has passed real-device USB verification as a single main camera and as a guide camera; dual concurrent Player One cameras remain to be verified. See [`docs/archive/PLAYERONE_CAMERA_PLAN.md`](docs/archive/PLAYERONE_CAMERA_PLAN.md)
- Support for other models depends on the capabilities included in each released APK

**Mounts**

| Protocol | Transports |
|---|---|
| LX200 / OnStep | Bluetooth SPP, USB serial, TCP |
| iOptron V3 | Bluetooth, USB serial, TCP |
| Sky-Watcher SynScan | SynScan Wi-Fi, USB serial / EQDIR |

**Accessories**

- ToupTek EAF focusers and filter wheels
- Custom serial devices such as electronic focusers, motorized dust cover / flat panels (DLC), and electronic rotators (ECAA) with auto-detection

Actual hardware compatibility depends on USB and protocol behavior. Additional devices can be added through the existing adapter layer.

## Typical Workflows

**Visual / GOTO**

1. Connect the mount and set or sync the observing site and time.
2. Open the star map, select a target, and start GOTO.
3. Optionally capture a frame with the main camera, plate solve, sync, and re-GOTO for closed-loop Point & Center.

**Deep-Sky Imaging**

1. Connect the main camera and mount, then run Three-Point Polar Alignment if needed.
2. Connect the guide camera, calibrate, and enable autoguiding.
3. Capture frames or sequences with the main camera; control the filter wheel, focuser, and CAA from the Accessories tab.

**Safety Notes**

- Verify cable clearance, physical travel limits, location, and time before running GOTO or timed moves.
- A global **STOP** button is visible across all tabs during GOTO, homing, and timed moves. Manual directional pad holds stop on release and do not pop the global button. The app sends an all-axis stop on errors or unexpected disconnects.

## Interface Language

Built-in Simplified Chinese and English interfaces. Chinese is selected automatically when the system language is Chinese, and English is used otherwise.

## Build and Installation

Requires **JDK 17**, Android SDK, and NDK `25.1.8937393`.

```powershell
.\Build.ps1

# Include Stellarium Web star map (non-commercial distribution, subject to AGPL)
.\Build.ps1 -NonCommercial

# Signed release candidate; see docs/RELEASE_PROCESS.md for signing setup
.\Build.ps1 -Release -NonCommercial

# Standard development build with sequence UI enabled
.\Build.ps1 -NonCommercial
```

Output APK: `bin/Installer/IndigoObservatory_android.apk`

GitHub Actions builds a signed nightly test APK daily and uploads it as an artifact retained for 14 days. See the repository Actions tab and [`docs/RELEASE_PROCESS.md`](docs/RELEASE_PROCESS.md#nightly-builds).

Initialize submodules (including `mjsolex`) on your first clone. See `AGENTS.md` for native build details.

## License

Unless noted otherwise for third-party components, original source code in this repository is licensed under the [GNU Affero General Public License v3.0](LICENSE) (`AGPL-3.0-only`).

Stellarium Web Engine retains its upstream copyright and AGPL-3.0 license. Any APK distributed with Stellarium assets must be accompanied by the corresponding source code, build instructions, copyright notices, and full license text. See [`AGPL_SOURCE_DELIVERY.md`](AGPL_SOURCE_DELIVERY.md) for the delivery checklist. Camera vendor SDKs, star catalogs, artwork, and other third-party components remain subject to their respective licenses and redistribution terms.

## Documentation

| Document | Description |
|---|---|
| [`AGENTS.md`](AGENTS.md) | Engineering conventions, package identity, build, and native library boundaries |
| [`TODO.md`](TODO.md) | Completed work and upcoming items (guiding enhancements, targetSdk, etc.) |
| [`CONTRIBUTING.md`](CONTRIBUTING.md) | Contribution workflow, testing requirements, and hardware verification evidence |
| [`SECURITY.md`](SECURITY.md) | Private vulnerability reporting and supported scope |
| [`AGPL_SOURCE_DELIVERY.md`](AGPL_SOURCE_DELIVERY.md) | Stellarium Web non-commercial delivery and source obligations |
| [`docs/README.md`](docs/README.md) | Design document index (active, pending field test, archive) |
| [`docs/DESIGN_NOTES.md`](docs/DESIGN_NOTES.md) | Settled interaction and protocol decisions (star-map follow, STOP, home, EQ/Alt-Az, plate-solve optics) |
| [`docs/RELEASE_PROCESS.md`](docs/RELEASE_PROCESS.md) | Release signing, release candidates, and go/no-go gates |
| [`docs/APP_UPDATE.md`](docs/APP_UPDATE.md) | In-app updates, `update.json` schema, verification, and release flow |
| [`docs/testing/HARDWARE_SMOKE_TESTS.md`](docs/testing/HARDWARE_SMOKE_TESTS.md) | On-device hardware smoke test matrix |
| [`docs/PHONE_PLATE_SOLVE_PLAN.md`](docs/PHONE_PLATE_SOLVE_PLAN.md) | Phone plate-solve / Push-to plan (in active development) |

## Technical Overview (Developers)

- **UI**: Kotlin + Jetpack Compose (with shared Compose Multiplatform UI under `remote-shared/`)
- **Native**: CMake / JNI and Rust (camera SDKs, ASTAP, image processing, and scientific computation)
- **Architecture**: Cameras, mounts, and accessories are modularized and aggregated into the UI through a unified ViewModel
- **CI**: GitHub Actions runs unit tests, debug/release builds, signature verification, and lint checks (see `.github/workflows`)

See `AGENTS.md` for detailed implementation rules.

## Community

QQ User Group: **1135390658**. Scan the QR code to join for feedback and observing discussions. For security issues, please report privately via [`SECURITY.md`](SECURITY.md).

<img src="docs/assets/qq-group.png" width="360" alt="Indigo Observatory QQ User Group QR code (Group 1135390658)">

## Support & Appreciation

This project is free and open-source, and all features are available without restriction. Donations are completely voluntary and unrelated to software features or usage rights. If Indigo Observatory helps your observing sessions, you can support ongoing development via WeChat Appreciation.

<img src="docs/assets/donate-wechat.png" width="260" alt="Indigo WeChat Appreciation QR code">
