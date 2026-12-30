# Iris capability inventory

[简体中文](../IRIS_CAPABILITY_INVENTORY.md) | **English** · [Documentation](INDEX.md)

The I1 baseline dates to 2026-12-24, `main` at `bf64838b`. The I1–I6 software contracts, resources, actions, computations and remote confirmation paths are in place. See the [integration plan (Chinese)](../IRIS_APP_INTEGRATION_PLAN.md) and its [field acceptance criteria (Chinese)](../IRIS_APP_INTEGRATION_PLAN.md#6-实施顺序与退出条件). The tables identify existing features and code locations. The coverage audit compares registered capabilities and interfaces with the expected inventory in [IrisBaselineInventory.kt](../../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/iris/capability/IrisBaselineInventory.kt).

## Findings

- Star map, Capture, Media, Equipment and Tools are the five shared destinations. They cover the target library, Push-to, plate solving, pointing calibration, polar alignment, guiding, sequences, live and post stacking, solar scanning and site horizons. Local Android, remote Android and Web share pages and action interfaces.
- Remote configuration, broadcast settings, general settings, sequence settings and diagnostics live in Android host Settings. The shared workspace cannot open them. They are registered as Android host features only.
- Iris has `read_state`, `find_feature`, `recommend_targets`, `check_horizon_window`, `read_draft`, `write_draft`, `list_computations`, read-only `compute`, three local capture actions, five sequence actions, two guiding actions and three live stacking actions. The common resource dispatcher gives `read_state` snapshots of ten subsystems with resource ID, revision and text representation. All three clients can discover eleven shared resource types in addition to `current_draft`. Together they cover drafts, the star map, capture, equipment, environment, remote access, sequences, guiding, stacking, mounts, solar scans and plate solving.
- `list_computations` returns 16 Rust kernels, the `indigo.flat.illumination` v1 policy, 12 resource schemas and binding aliases. `compute` runs registered plans only. Cache keys include resource revisions. Callers can observe and cancel asynchronous jobs within their control generation.
- Local actions go through preflight, confirmation, a state revision recheck and evidence collection. Users can observe and cancel asynchronous sequence and guiding tasks. Remote writes by an active controller create a proposal on the host and await user confirmation. Common synchronous actions and registered calculations are available. Asynchronous remote starts still need field tests.
- Existing remote commands define the authoritative inventory of equipment and task operations. Expose named actions by module. The model never calls `RemoteCommand` directly or passes raw JSON.
- Individual modules own the existing Rust scientific and UI computations. I3 introduced generic kernels, composed plans and common evidence. The baseline still tracks asynchronous scheduling, caching, persistent standards and end-to-end two-dimensional flat methods.

## Features, resources and execution paths

| Expected feature ID | Entry or module | Readable state | Execution path | Phase |
|---|---|---|---|---|
| `iris.feature.star-map` | `StarMapPage`, `ObservatoryShell`, `StarMapOverlayBridge` | Target, FOV, time, overlays | Shared navigation and map actions | I2 |
| `iris.feature.target-library` | `ObservatoryTargetLibraryPage` | Local deep-sky and solar system targets and selection | Shared selection, preflight before sequence writes | I2, I4 |
| `iris.feature.push-to` | `ObservatoryPushToScreen`, `MainCameraPushToScreen` | Readiness, target, calibration and step | Manual or dedicated calibration flow | I2, I4 |
| `iris.feature.equipment` | `ObservatoryEquipmentWorkspace`, `Equip*` components | Main and guide cameras, mount, filter wheel, focuser, flat panel, rotator and power box | Device pages and remote commands with capability and ownership checks | I2, I4, I6 |
| `iris.feature.capture` | `ObservatoryCapturePage`, `SharedCaptureRuntime` | Device state, exposure, gain, offset, ROI, format, cooling, recording and counters | Capture page actions and remote camera commands | I2, I4, I6 |
| `iris.feature.plate-solve` | `SharedPlateSolvePage`, `PlateSolveScreen` | Solver state, offline catalogs, result and failure reason | Existing solver, preserving the host computation boundary | I2, I4, I6 |
| `iris.feature.pointing-calibration` | `ObservatoryPreparationScreens` and pointing calibration | Steps, readings and error | Dedicated screens and device calibration actions | I2, I4, I6 |
| `iris.feature.polar-alignment` | `SharedPolarWorkflowPage` and polar module | Phase, three-point or polar solutions | Dedicated page and `PolarWorkflow` commands | I2, I4, I6 |
| `iris.feature.guide` | `GuideWorkspace`, `GuideWorkbench` | Guide camera, exposure, gain, calibration, RMS, history and errors | Guiding page, `StartGuiding`, calibration, star selection and settings | I2, I4, I6 |
| `iris.feature.sequence` | `SequenceWorkspace`, shared editor and native editing slots | Draft, run mode, progress, current item, exceptions and templates | Existing sequence actions, `ConfigureSequence`, start, stop, recovery and templates | I2, I4, I6 |
| `iris.feature.live-stack` | `LiveStackControls`, `PlayerScreen` | Task, settings, frames, buffers and final state | Live stack task with processing in Rust | I2, I4, I6 |
| `iris.feature.post-stack` | Shared post stacking page, `PlayerScreen` | Task, sources, settings, progress and final state | Offline stack task with processing in Rust | I2, I4, I6 |
| `iris.feature.solar-scan` | `ObservatorySolarScanScreen`, `SolarHistory` | Readiness, mode, progress, history, trials and reconstruction | Dedicated workflow and scan commands with reconstruction in Rust | I2, I4, I6 |
| `iris.feature.horizon-profile` | `ObservatoryHorizonProfileScreen`, `IrisTools.check_horizon_window` | Active profile, azimuth, obstruction and target visibility window | Existing import, editing and sampling | I2, I3 |
| `iris.feature.media` | `ObservatoryMediaScreen`, `ObservatoryMediaDetailScreen` | Categories, transfers, preview, edits and original-file permissions | Platform slots with separate import, delete, edit and download permissions | I2, I4, I6 |
| `iris.feature.settings-general` | `GENERAL` in `SettingsScreen` | General values and save status | Existing settings actions. Keys and system permissions remain outside the model. | I2, I4 |
| `iris.feature.settings-remote` | `REMOTE` in `SettingsScreen`, `RemoteObservatorySettingsPage` | Service, hotspot, control and viewer connections, broadcast status | Existing host controls, unavailable to viewers | I2, I6 |
| `iris.feature.live-broadcast` | `RemoteLiveBroadcastSettingsPanel`, `RemoteLiveBroadcast` | Broadcast state, source, pause, viewer count, code rotation and stop | Host-confirmed broadcast actions | I2, I6 |
| `iris.feature.settings-sequence` | `SEQUENCE` in `SettingsScreen` | Settings draft and save status | Existing exit guard and save action | I2, I4 |
| `iris.feature.settings-diagnostics` | `DIAGNOSTICS` in `SettingsScreen` | Allowlisted diagnostic summary and status | Existing diagnostics page. Private logs are not passed directly to the model. | I2 |

## Computations and evidence

| Computation or result | Authoritative implementation | I3 integration |
|---|---|---|
| Target recommendations, visibility and horizon windows | Rust `observatory_domain`, `IrisSkyLookup`, `DeepSkyCatalog` | Register inputs, result types, assumptions and evidence. The model does not calculate visibility. |
| Field of view, image scale and rotator angle | `astro` and `optics` in Rust `observatory_domain` | Register typed quantities and geometry using existing validation. |
| Sequence altitude, target windows, conditions and state | Rust `observatory_domain`, sequence engine and existing state views | Distinguish measurements, derived results, predictions and scenarios. Scenarios leave running tasks untouched. |
| Focus, ROI measurements and stacks | Rust `planetary_stack` and stack region statistics | Record input revision, region, units, valid samples and origin. |
| Guiding metrics, calibration and drift | Rust `phd2_guiding` and existing views | Register measurements, sampling interval and missing values. |
| Polar alignment, pointing, solar scan and reconstruction | Domain crates and `mjsolex` submodule | Expose verified read-only measurements or methods. Writes use separate actions. |
| Time windows and plan comparisons | Rust `observatory_domain/src/computation.rs` kernels for time, quantities, aggregates, record composition, thresholds, ROI and block statistics | Composition and unit tests exist. Host scheduling, persistent standards and end-to-end flat methods were follow-up work at this baseline. |

## Audit status

`IrisCapabilityAudit.inspect(registeredModules, IrisBaselineInventory.coverage)` reports three types of gaps.

1. An expected feature is missing.
2. A registered feature declares fewer clients than actually provide access.
3. A resource, action or computation refers to an unknown item or lacks a handler, algorithm, standard or result evidence.

`IrisCapabilityContractTest` exercises the audit and six interfaces with independent mock modules. It applies the same checklist to the 20 production declarations in `IrisApplicationFeatureModule`. Unit tests cover the feature bindings, Android presentation, 12 shared resources, 13 local actions, 16 Rust kernels, versioned flat standard, remote questions and confirmed writes. `RemoteIrisHostTest`, `RemoteIrisActionsTest`, `RemoteIrisGatewayLoadTest` and shared client tests cover permissions, rate limits, control generations, idempotency, cancellation and admission of 20 viewers. Physical devices, actual mobile browsers, real models and field load telemetry require separate acceptance records.
