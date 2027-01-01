# Indigo Observatory documentation

[简体中文](../README.md) | **English** · [Project home](README.md)

Start with the [observing workflows](OBSERVING_WORKFLOW_DESIGN.md), or [connect virtual devices](VIRTUAL_OBSERVATION.md) to practice indoors. To locate a control, see the [feature entry points](FEATURE_ENTRY_AUDIT.md). The [task tracker](TODO.md) distinguishes planned `[ ]`, in progress `[~]`, implemented `[x]` and deferred `[-]` work. A completed implementation may still need hardware tests.

The links below open English documentation where available. Links marked **Chinese** lead to the original text. Historical reports describe the builds and equipment tested at the time.

## Current design

| Guide | Scope |
|---|---|
| [Interaction guidelines](INTERACTION_GUIDELINES.md) | Task ownership, controls, navigation, accessibility and acceptance |
| [Shared UI design](BUSINESS_UI_DESIGN_PRINCIPLES.md) | Local Android, remote Android and browser workspaces |
| [Remote observation](REMOTE_OBSERVATORY.md) | Setup, HTTP API, control, computation and field checks |
| [Remote clients](remote-client/README.md) | [Control and viewing](remote-client/01-authority.md), [modules](remote-client/02-modules.md), [web protocol](remote-client/03-protocol-web.md), [computation](remote-client/04-computation.md) and [validation](remote-client/05-validation.md) |
| [Remote roadmap](REMOTE_OBSERVATORY_ROADMAP.md) | Scenarios, milestones and field acceptance |
| [Observing workflows](OBSERVING_WORKFLOW_DESIGN.md) | Session setup, navigation and calibration |
| [Design notes](DESIGN_NOTES.md) | Decisions about interaction, protocols and scientific interpretation |
| [Phone plate solving and Push-to](PHONE_PLATE_SOLVE_PLAN.md) | Pointing with a phone, main camera, auxiliary camera and mount |
| [Pointing camera calibration](POINTING_CAMERA_CALIBRATION_DESIGN.md) | Calibration against the main telescope and independent verification |
| [Mirror and IMU calibration](MIRROR_HAND_EYE_CALIBRATION.md) | Hand–eye model and checks for mirrored mounts |
| [Star map fields of view](STAR_MAP_DUAL_FOV_PLAN.md) | Main and guide optics, framing and pointing sources |

The [2026-10 workflow records (Chinese)](../archive/2026-10-interaction/) document the original implementation phases.

## Implementation plans

| Area | Status | Remaining checks |
|---|---|---|
| [Phone wide-field solver](PHONE_WIDE_FIELD_SOLVER_IMPLEMENTATION.md) | `[~]` | P6 real images, resource and power use, concurrent camera access |
| [DSLR and mirrorless cameras (Chinese)](../DSLR_MIRRORLESS_CAMERA_PLAN.md) | `[~]` | Nikon PTP go/no-go, Canon/Sony, RAW and bulb exposures |
| [Deep-sky sequences](DSO_SEQUENCE_PLAN.md) | `[~]` | M7 night-sky tests, HFR measurement and history access |
| [Star quality and aberration inspection (Chinese)](../STAR_QUALITY_AND_ABERRATION_PLAN.md) | `[~]` | Long-run HFR deadlines, image switching on low-memory devices, filter and focuser stop tests, and repeat field scans under the stars |
| [Advanced NINA-style sequencing (Chinese)](../NINA_ADVANCED_SEQUENCER_PLAN.md) | `[~]` | N6 hardware and import/export validation |
| [Iris field assistant](IRIS_FIELD_ASSISTANT.md) | `[~]` | API, equipment and character interaction |
| [Iris capability inventory](IRIS_CAPABILITY_INVENTORY.md) | `[~]` | 20 registered features passed the coverage audit. See the inventory for current resource and action bindings. |
| [Iris integration plan (Chinese)](../IRIS_APP_INTEGRATION_PLAN.md) | `[~]` | Contracts, resources, Rust/JNI, local confirmations and rate-limited remote Q&A. Check the plan for outstanding work on scheduling, persistence, remote actions and field validation. |
| [WandererAstro](../wanderer-support-plan.md) | `[~]` | Rotator hardware, Cover, filter wheel and Box support |
| [Oasis accessories](OASIS_ACCESSORY_INTEGRATION_PLAN.md) | `[~]` | First-generation focuser and two filter wheels |

## Rust and performance

| Document | Scope |
|---|---|
| [Rust refactor plan (Chinese)](../RUST_REFACTOR_PLAN.md) | Migration scope, order, interfaces and rollback rules |
| [Migration checklist (Chinese)](../RUST_MIGRATION_TODO.md) | Remaining entry points and cleanup records |
| [Validation matrix (Chinese)](../RUST_VALIDATION_MATRIX.md) | Host, Android, JNI, integrity checks and hardware |
| [Responsiveness (Chinese)](../PERFORMANCE_RESPONSIVENESS_REMEDIATION.md) | Push-to, FITS browsing and switching workspaces |

## Capture, guiding and stacking

| Guide | Scope |
|---|---|
| [Camera color and SER CFA](CAMERA_COLOR_AND_SER_CFA.md) | Color, SER/PSER and Bayer patterns |
| [Camera binning](CAMERA_BINNING.md) | Hardware, SDK and software binning |
| [QHY continuous capture](QHY_CONTINUOUS_CAPTURE.md) | Preview eligibility and single-frame fallback |
| [USB video cameras](UVC_DIAGNOSTIC.md) | Android capture, exposure, formats and diagnostics |
| [Player One integration](archive/PLAYERONE_CAMERA_PLAN.md) | Archived SDK integration and single-camera test results |
| [Planet tracking](PLANET_CAPTURE_TRACKING.md) | Recording window and optional mount centering |
| [Guiding workspace](GUIDING_WORKBENCH.md) | Calibration, guiding and feedback |
| [PHD2 alignment](GUIDING_PHD2_ALIGNMENT.md) | Numerical and workflow comparisons |
| [Polar alignment diagnostics](POLAR_ALIGNMENT_DIAGNOSTICS.md) | Three-point samples, troubleshooting and field records |
| [Stacking implementation](../STACKING_IMPLEMENTATION.md) | Registration, accumulation and export |
| [Calibration](../STACKING_CALIBRATION.md) | Calibration frames, background correction and memory budgets |
| [Demosaicing](../STACKING_DEMOSAICING.md) | Bayer processing |
| [Stacking and EAA](STACKING_USABILITY.md) | First session, state transitions and saved images |
| [Live planetary stacking](LIVE_PLANETARY_STACKING.md) | Online selection and scientific limits |
| [Stacking and map navigation](STACKING_AND_SKY_INTERACTION_UPDATE.md) | Landscape layouts, shared modes and star map controls |

## Solar scanning, media and simulation

| Guide | Scope |
|---|---|
| [Solar line scanning](SOLAR_SCAN_IMPLEMENTATION.md) | Capture, reconstruction, archiving and [slit centering](SOLAR_SCAN_IMPLEMENTATION.md#slit-centering) |
| [Solar scan interaction plan](SOLAR_SCAN_INTERACTION_PLAN.md) | Live scan, manual reconstruction, history and recovery |
| [Image editing](ALBUM_IMAGE_EDITING.md) | Single-image edits, FITS and export |
| [Virtual observation](VIRTUAL_OBSERVATION.md) | Practice with a simulated main camera, guide camera and mount |

## Releases, testing and references

| Document | Scope |
|---|---|
| [Release process](../RELEASE_PROCESS.md) | Signing, release candidates, nightly builds and go/no-go checks |
| [In-app updates](../APP_UPDATE.md) | `update.json`, publishing and verification |
| [Stellarium source delivery](AGPL_SOURCE_DELIVERY.md) | Source, license notices and release checks |
| [Hardware smoke tests](../testing/HARDWARE_SMOKE_TESTS.md) | Equipment, emulators and platform evidence |
| [NINA sequence acceptance (Chinese)](../testing/NINA_SEQUENCE_ACCEPTANCE.md) | Sequence compatibility |
| [PHD2 external reference](PHD2_EXTERNAL_REFERENCE.md) | External checkout and pinned revisions |
| [Phone solver dataset](phone-solve-dataset/README.md) | Capture protocol, metadata and independent references |
| [Color guiding measurements (Chinese)](../validation/guiding-color/README.md) | Color guide camera reference |
| [IMX585 replay (Chinese)](../validation/guiding-imx585/README.md) | Recorded guiding data |
| [Guiding quality (Chinese)](../validation/guiding-quality/README.md) | Flux and image diagnostics |
| [Stacking benchmarks](../testing/STACKING_PERFORMANCE_BENCHMARK.md) | Performance measurement |

See also the [release records](../releases/), [archive](../archive/README.md), [engineering guide](../../AGENTS.md), [contribution guide](../../CONTRIBUTING.md) and [security policy](../../SECURITY.md).
