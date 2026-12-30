# Design principles for the shared observing UI

[简体中文](../BUSINESS_UI_DESIGN_PRINCIPLES.md) | **English** · [Documentation](INDEX.md)

> **2026-12-20.** Applies to local Android, the Android remote client, and the web remote client. Interactions and task ownership follow the [app-wide interaction guidelines](INTERACTION_GUIDELINES.md) and the [observing workflow, navigation, and calibration design](OBSERVING_WORKFLOW_DESIGN.md).

## 1. Goal

Indigo Observatory has one observing UI. Local Android, remote Android, and the web client use the same Compose pages, navigation structure, wording, and definitions of state and actions. Capability declarations and platform adapters handle platform differences. The page hierarchy stays consistent.

Remote clients present the app's existing workspaces. Users switching from the phone to a remote client or browser still find features under Star map, Capture, Media, Equipment, and Tools. Avoid a separate remote control panel or dashboard.

## 2. Pages and navigation

Keep the same five top-level workspaces in the same order, with matching names and icons. Existing feature flags still govern the visibility of sequences and other gated features.

| Workspace | User task | Main child pages |
|---|---|---|
| Star map | Find an object, determine where to point, and use Push-to or GOTO. | Search, target library, tonight's recommendations, observing preparation, pointing calibration, polar alignment, and pointing guidance. |
| Capture | Focus, acquire frames, record, guide, and prepare to image. | Main camera, guiding, sequences, focusing, and live capture status. |
| Media | Retrieve, view, and process existing material. | Recent, photos, videos, stacking results, player, plate solving, post stacking, and image editing. |
| Equipment | Discover, connect, and configure devices and optical paths. | Main camera, guide camera, mount, filter wheel, focuser, rotator, power box, flat-field cover, and optical paths. |
| Tools | Open frequently used features from one place. | Live stacking, post stacking, solar scanning, plate solving, polar alignment, guiding, and sequences. |

Apply these rules consistently.

- Follow the native layout. Use bottom navigation in portrait and a side rail in landscape and on tablets. The web client follows the same responsive rules.
- Child pages share `ObservatoryDestination` and the back stack rules. Where the user came from determines the return destination. Maintain one navigation model across platforms.
- Limit top-level workspaces to those in the native app. Put remote connection, power, and online client summaries in the shared status area or their owning workspace. No separate overview page is needed.
- Each feature has one home. Tools shortcuts reuse the page and state from the owning workspace.
- Platform-specific settings cover system functions only, including permissions, app updates, hotspot configuration, and QR scanning. Keep them in the shared settings shell, outside the observing page tree.

## 3. One observing UI, multiple sessions

The shared Compose UI lives in the common source set. It receives state and sends actions through session interfaces. Pages have no direct dependency on Android `ViewModel`, device drivers, or the Host HTTP protocol.

| Session | State source | Action destination |
|---|---|---|
| Local Android | Local camera, mount, guiding, power, and task modules | Local device orchestration and Rust computation libraries |
| Remote Android | Host status snapshots and preview frames | Host remote protocol |
| Remote web | Host status snapshots and browser preview frames | Same-origin Host remote protocol |

At a minimum, the shared layer covers these areas.

1. Pages, navigation, themes, layouts, and common controls.
2. Cross-platform UI state models and user action definitions.
3. Rules for presenting capability queries, permission decisions, busy states, and reasons an action is blocked.
4. Input validation, display of converted units, and recovery hints.
5. One set of string keys for Android and web.

The Host remains authoritative for observing equipment, tasks, and control ownership. Clients keep only session state, drafts, selections, and display state. Device control loops, image computation, and task scheduling remain on the Host.

## 4. State, actions, and permissions

Shared pages use one-way data flow. The UI renders state and turns user input into actions. The session controller decides whether to execute them and writes the outcome back to state.

| State category | Contents | On loss of control or disconnection |
|---|---|---|
| Host facts | Device connections, exposure parameters, mount position, task phase, stacking progress, and result files | Keep the last values and mark them stale. On reconnect, use values read back from the Host. |
| Session permissions | Role, control ownership, time remaining on the heartbeat lease, capabilities, and feature flags | Apply the new permissions immediately and withdraw write actions. |
| Client drafts | Unsubmitted input, expanded panels, current selection, and zoom | Isolate drafts by Host identity. Never submit automatically. |
| Platform capabilities | File selection, downloads, scanning, notifications, and system settings | Affect only the availability of the corresponding platform actions. |

Shared session state determines control and read-only behavior.

- Control requires an explicit request. Use heartbeats for renewal, and explicit release or takeover to change ownership. Status polling neither requests nor renews control.
- Viewers use the same page structure. Common capability rules hide or disable writes and explain the read-only state. If a workspace has no visible content for viewers, common navigation rules hide the entire workspace.
- Device capabilities, busy tasks, connection state, or expired authorization can block an action. Explain the specific reason and offer an available recovery step. A gray button alone is insufficient.
- Global STOP is accessible in every observing workspace. Hold-to-move controls stop on release, cancellation, navigation away, or loss of permission. They cannot depend on a background callback after the page disappears.
- Manual direction controls do not open the global STOP popup. Status and progress messages must keep the pad in place and preserve the active press. Avoid additional success notifications. Reuse existing brief feedback for errors and running states.
- Keep new or edited simple sequence drafts in the current session. Retain them offline and tell the user. Never upload them implicitly or overwrite the Host. A change in Host revision or baseline draft invalidates the old draft.

The Host must repeat capability and permission checks on the server. Hiding UI controls reduces clutter. It provides no data isolation by itself.

## 5. Shared styles and components

Shared design tokens define the dark theme, red-light night vision, typography, spacing, status colors, touch target sizes, and corner radii. Android and web use the same components and palette. Avoid web-specific redesigns.

Shared components cover the following groups at a minimum.

- Top device status strip, global STOP, control ownership, and Settings.
- Bottom navigation and side rail.
- Page titles, section cards, list rows, status labels, and empty states.
- Numeric and unit inputs, steppers, sliders, switches, radio buttons, and dropdowns.
- Primary, secondary, and destructive actions, confirmation dialogs, and bottom sheets.
- Progress, waiting, failure, retry, and completion feedback.

Follow the existing native responsive layout, with bottom navigation in portrait and a side rail in landscape and on tablets. Web mouse, keyboard, touch, and screen reader interactions use the same semantics and page structure.

Keep `isWeb` branches out of observing pages. Handle platform differences in three ways.

1. Capability declarations determine whether to show or enable an entry.
2. Platform service interfaces implement file access, bitmaps, downloads, QR scanning, and map rendering.
3. Layout slots host platform-specific controls such as a browser download button or Android file picker button.

## 6. Platform boundaries

| Responsibility | Owner |
|---|---|
| Page structure, navigation, theme, common controls, strings, and state and action definitions | Shared cross-platform layer |
| Camera, mount, guiding, power, and task orchestration | Local Host modules |
| Numerical computation, image processing, stacking, calibration, plate solving, and reconstruction | Rust libraries, running on the Host by default |
| USB, serial ports, Bluetooth, MediaStore, system permissions, foreground services, notifications, and app updates | Android platform layer |
| Same-origin requests, cookie sessions, browser downloads and uploads, and WebAssembly resources | Web platform layer |
| Map rendering, bitmap decoding, and image editor rendering | Interchangeable platform implementations under shared pages and state |

The low-power native map and Stellarium can coexist. The shared layer owns target selection, optical paths, pointing status, control actions, and Back behavior. The browser map uses the same target and Push-to state without creating a separate task model.

A client can edit an image locally when the shared page declares the corresponding capability and result state. Platforms lacking this capability hide editing but retain viewing or downloading.

Both the platform slot and the capability must be available. Remote Android can offer post stacking and editing only to the controller and must first obtain a downloadable copy of the file. If a browser slot is missing, hide the action or mark it unsupported. Host-authorized previews provide display frames for JPEG, PNG, FITS, SER, PSER, and MP4. Downloading the original requires separate authorization. If an older Host lacks preview support, offer whatever the platform still supports.

The Host measures focus on a preview frame it has already sent. Rust `optics.computeFov` computes the map field of view (FOV). Local Android calls it through JNI. Remote Android and web use Host `POST /api/v1/star-map/fov`. The web build does not compile Rust to Wasm. Local and remote Android embed the map in WebView. The browser uses a same-origin iframe. These separate platform hosts share target, FOV, and navigation state.

The Host calls Rust `optics.computeSensorAngle` for sensor angle mapping, error measurement, and rotator calibration. Local Android calls through JNI. Remote Android and web use `operation:"sensorAngle"` on the same `POST /api/v1/star-map/fov` endpoint. The browser has no local fallback. Disable controls when an older Host lacks support.

Capture and Star map use `canSetSlewRate` to gate speed selection. Without it, hide the selection menu but retain the current speed, directional jogging, and stop on release. Host file previews require a valid frame index. Invalid queries return 400. FITS sequence directories hide single-file actions and keep the review, stacking, and batch operations the platform allows.

Phone orientation sensors drive map browsing only. Pause follow mode when samples become stale, the user pans, or the follow mode changes. A phone's attitude alone cannot establish optical pointing. An unverified optical path cannot enable mount following. Keep the site and time panel inline. Preserve Read, Apply, Cancel, system Back, Escape, and all capability checks. Closing it must retain the primary semantics Owner.

## 7. Migration rules

Use the existing native Android interface as the baseline. Move one complete workflow at a time, including its pages, shared state, actions, and tests.

Sharing means moving the existing Android pages, components, and interactions directly. A lookalike with a different layout, hierarchy, or operation sequence is unacceptable. Platform code supplies only state adapters, action adapters, and platform slots. Keep unmigrated screens marked as incomplete. Do not add features to a temporary substitute.

We recommend this migration order.

1. Shared design tokens, navigation model, page shell, top strip, and bottom or side navigation.
2. Capture, including the main camera, guiding, exposure, and capture actions.
3. Equipment, including device connections, quick controls, and device details.
4. Media, including categories, viewing, downloads, and access to results.
5. Tools, including sequences, stacking, polar alignment, plate solving, and solar scanning.
6. Star map, retaining native and Stellarium rendering while sharing target, pointing, and Push-to workflows.

Throughout migration, follow these requirements.

- Avoid maintaining duplicate controls or two sets of command strings long term.
- Add new features to shared pages only. Declare platform capabilities and read-only behavior at the same time.
- After moving each page, verify local Android, remote Android, and web against the same state and control cases.
- `RemoteWorkspaceApp` and remote Android share `RemoteWorkspaceNavigation` and the `ObservatoryNavigation` back stack. Local and remote Android reuse `ObservatoryWorkspaceFrame`. Track progress in [remote client architecture and platform differences](remote-client/README.md).

## 8. Implementation coverage and platform limits

Shared pages and components cover the main observing workflows. Each task has a consistent entry point across platforms.

- **Shell and navigation.** `ObservatoryWorkspaceFrame`, `ObservatoryWorkspaceRouting`, `ObservatoryNavigation`, `RemoteWorkspaceNavigation`, and `ObservatoryToolsScreen` provide the common structure. On local Android, `ObservatoryShell` and `CameraScreen` provide the local session and compatibility paths. Remote Android and web enter the same `SharedRemoteWorkspace` and `RemoteWorkspaceApp`.
- **Capture.** Shared components include `ObservatoryCapturePage`, `ObservatoryCaptureScreen`, `CapturePagePlatform`, `ControlPanel`, `CapturePreviewLayout`, `RecordBar`, `CameraPreviewTools`, `CaptureMountPad`, and the virtual observing menu. `canSetSlewRate` gates speed selection. When unavailable, the speed readout, direction controls, and stop on release remain. Successful commands produce no extra notification.
- **Target library.** `ObservatoryTargetLibraryPage` is the shared full-screen library. Local Android's `TargetLibraryScreen`, the remote Android and web workspaces, and in-map selection all reuse it. The old `ObservatoryTargetLibraryDialog` has been removed.
- **Guiding.** `GuideWorkspace` provides the sole shared page. Local `GuideScreen` and remote `ObservatoryGuideScreen` both call `GuidePage`. They share `GuideWorkbench`, `SharedGuideImage`, `SharedGuidePlots`, `GuideStarPanel`, `GuideStarSummary`, and `SharedGuideSettingsDialog`.
- **Sequences.** `SequenceWorkspace` provides a single shared page bound to the local execution tree or the Host revision. Both use `SimpleEditor` and `SharedSequenceAdvancedEditor` and share confirmation, status, history, and run controls. Confirmation is tied to the session, control epoch, revision, draft, and execution conditions. Recheck before sending. A change in any of those conditions invalidates confirmation. Remote simple drafts preserve the order of the Host baseline, original draft, and user draft. Tell the user the draft is retained offline. On reconnection, recheck the same revision and edits without automatic upload. The page displays top-level Host `autofocus` progress, sequence history, and `altitudeCurve`. Missing fields on older Hosts remain empty or unavailable. Even the read-only altitude button requires `canControl` and sequence capability. For advanced tree reads, recheck the session, control epoch, revision, mode, and coordinates when the response arrives.
- **Equipment and settings.** Shared controls include `ObservatoryEquipmentScreen`, `ObservatoryEquipmentSettingsPage`, `MountControlScreen`, `SharedMountControlScreen`, `MountManualControlCard`, and `CameraEnvironmentCard`. The inline `MountSiteTimePanel` retains Read, Apply, Cancel, Back, Escape, and all capability checks. The Host selects and validates fields for saving. USB, Bluetooth, location, and notification permissions stay on Android. Multi-step rotator saves read each value back and report partial results. Show heaters and fans according to `camera.environment` and actual supported channels. Constrain values to the supported range. Block writes in read-only sessions or when capability is absent. The mount entry opens equipment controls. Opening the map's quick panel requires a separate explicit action.
- **Media and FITS.** `ObservatoryMediaScreen`, `ObservatoryMediaDetailScreen`, `ObservatoryMediaDetailModels`, `ObservatoryMediaPlayer`, and `MediaParityPolicy` are shared. The old `MediaFileBrowser` and `MediaBatchActions` have been removed. With control and `files.import`, remote Android streams files from the system picker to the Host, supports cancellation, and cleans up on leaving the page. Individual JPG/JPEG/PNG/FIT/FITS files are eligible for editing. Local Android's `onLocalEdit` slot can open editable JPG files. FTS uses Host preview only. Ordinary files retain preview, download, plate solving, and platform editing actions. Local Android also retains single-file sharing. FITS sequence directories appear as virtual `scope=fits-sequence` items. Hide single-file sharing, renaming, editing, downloading, and plate solving for these directories. On local Android, `AndroidMediaWorkspace`, `LocalMediaDetailAdapter`, and `MediaBatchViewModel` support frame review, FITS stacking, batch sharing and export, and moving batches to the trash. Remote clients use authorized preview frames and single-use tickets. The remote protocol has no local batch archiving slot. The web client has no editing or post-stacking slot.
- **Stacking, plate solving, polar alignment, and solar scanning.** Adapters for all three clients bind shared pages such as `SharedStackWorkflowScreen`, `SharedPlateSolvePage`, `SharedPolarWorkflowPage`, `ObservatorySolarScanScreen`, and `ObservatorySolarWorkflow`. The Host handles stacking, plate solving, polar alignment, solar reconstruction, and files. The browser runs no local Rust.
- **Star map, Push-to, and observing site.** `ObservatoryStarMapScreen`, `StarMapPage`, `StarMapHud`, `StarMapFovSheet`, `StarMapPageSensorAngle`, `StarMapPlatform`, `StarMapPreferenceStore`, `ObservatoryMainCameraPushToScreen`, `ObservatoryUnsupportedPushToScreen`, `ObserverSiteDialog`, and `StarMapPlatformSiteStore` share interactions and forms. Remote Android connects orientation sensors through `ProvideAndroidStarMapPlatform` and `StarMapPhoneOrientation`. Phone attitude drives browsing only. Stale samples, dragging, or changing modes pause following. Unverified optics cannot enable mount following. `optics.computeFov` computes the field of view through local Android JNI or Host `POST /api/v1/star-map/fov` for remote Android and web. Remote main-camera Push-to requests a solve of the Host's current frame. Remote auxiliary Push-to explicitly reports that it is unsupported. Local Android offers phone location. Remote Android and web use a site entered manually on the client. Web map preferences use an allowlist of keys and values in `localStorage` through `StarMapPreferenceStore`, with reduced functionality if storage is unavailable. These preferences remain separate from the Host observing site. Speed selection shares the `canSetSlewRate` check with Capture.
- **Rotator angle calibration.** `SensorAngleRuntime.kt`, `SensorAngleUiHost.kt`, and `StarMapPageSensorAngle` share input, evaluation, and display. Local Android calls Rust `optics.computeSensorAngle` through JNI. Remote Android and web invoke Host Rust via `operation:"sensorAngle"` in `POST /api/v1/star-map/fov`. There is no browser fallback. Controls remain unavailable on older Hosts without support. Clear old results when the remote session, Host connection, or control ownership changes.
- **Public Live.** `RemoteLivePage`, `RemoteLiveController`, `RemoteLiveApi`, and `RemoteLiveModels` implement the separate read-only `/live` page. It supports public source switching, full screen, red-light mode, and saving previews when the Host allows it. Device controls are absent. Host settings reuse `RemoteLiveBroadcastSettingsPanel` for setup, start, pause/resume, stop, access code rotation, and QR codes. The Host reclaims remote control after confirmation. Live uses its own `indigo_live` session, an allowlist of state fields, and public source checks. The Host enforces a limit of 20 active viewers and a 30-minute retention period.

**Permissions and platform responsibilities.** The Host alone manages drivers, control ownership, task scheduling and recovery, scientific computation, authorized preview frames, file storage, and precise observing locations. Viewers receive only public status and permitted images. Shared pages hide or disable writes based on `canControl` and platform capabilities. The Host checks each request again. Differences between local Android, remote Android, and web are limited to session adapters, WebView or iframe containers, preview and chart rendering, orientation sensors, file handling, MediaStore and batch archiving, editing slots, notifications, and system permissions. The legacy remote workbench and `ObservatoryShell` compatibility paths remain.

**Platform limits.** The browser client does not compile Rust to Wasm. It has no local algorithms for focusing, FOV, rotator angle, plate solving, guiding, stacking, or solar processing. It also lacks editing and post-stacking slots, the Android file picker, notifications, orientation sensors, and local cache. Remote auxiliary-camera Push-to reports that it is unsupported. Host preview requests require a valid frame index. Invalid requests return 400. FITS sequence directories are never treated as single files. The remote protocol provides no local batch archiving. Where older Hosts lack a capability, mark it unavailable, leave the value empty, or provide a limited fallback as appropriate. Warn when a client's version is below `minimumClientVersion`.

Shared clients open a 5-second frame demand window only for a visible foreground preview. Conditional requests every 2 seconds renew it. Clear previous previews when navigating away, entering the background, disconnecting, or losing control. Command retries reuse a stable `commandId` and stop when authorization is revoked.

**Recorded verification for this revision.** The final code and re-review used `HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`. Turn 3 of review `cr-20261221-150216-b1214b` finished with status `completed` and `findings=[]`.

- `BUILD SUCCESSFUL in 9m 31s`. JVM tests passed for `remote-shared` and `app`.
- Production Wasm artifact `49f8c4114284a83ae13a.wasm`, 12,298,361 bytes, SHA-256 `14ca74bbc330461590586f4c805036b022aaa2b8e447417d3b114f1ca8d2eb6e`.
- Final signed Release APK, 60,589,928 bytes, SHA-256 `da6878266a790a39077513d8460a246033e6206c113fbd7ea1f739d7a05a26a8`.
- Strict CSP Chromium passed 15/15, including `live_public` resuming after more than 15 seconds hidden. See `out/parity/mergeHorizon2-strict-csp.log`.
- Playwright WebKit 26.0 smoke tests passed 2/2. See `out/parity/mergeHorizon-webkit-smoke.log`.
- S22 installation of the release package and browser remote acceptance passed. See `out/parity/s22-final-browser.log` and `out/parity/s22-final-scan.log`.
- Android emulator tests passed in all groups, Extra 76/76, Star 15/15, Rest 117/117, and Push 31/31. All 238 unique tests passed across 239 executions, with 0 failures, 0 skips, and 0 negative status codes. See `out/parity/mergeFinalHorizon-emulator-final-summary.txt`.
- Node `remote-legacy-frame-demand` passed.

See the [validation sequence](remote-client/05-validation.md). Playwright WebKit 26.0 on Windows provides an approximation only. Safari 18.2+ on real iPhones and iPads still requires field acceptance.

## 9. Wording and information density

- Use short labels and hints. Lead with the current state or the action to take.
- Give buttons specific verbs, such as Save, Sync, Start capture, or Release control.
- Put units, ranges, and formats next to fields or values. Avoid repeating instructions.
- Keep implementation details, protocol, architecture, lease mechanics, and design rationale off observing screens.
- Avoid technical asides in parentheses or large blocks of fine print. Put necessary technical information in details, diagnostics, or project documentation.
- When an action fails, show a short reason and one recovery step. Let users expand logs as needed.
- Explain what will appear in an empty view and offer a way into the relevant task.

## 10. Acceptance checklist

Complete at least these checks for every migration or new feature in the shared observing UI.

- [ ] Top-level workspaces, page ownership, names, icons, and Back behavior match the native design.
- [ ] Pages, controls, strings, and visual styles come from cross-platform shared source.
- [ ] Local Android, remote Android, and web use one navigation tree and state model.
- [ ] Pages have no duplicate platform-specific implementations. Capability declarations and service interfaces provide platform features.
- [ ] Permission changes, disconnects, and takeover work consistently for controllers and viewers. Viewers cannot obtain restricted data.
- [ ] Global STOP, stopping a held motion control, and releasing control all work.
- [ ] Portrait, landscape, tablets, 200% font scale, red-light night vision, and keyboard input work.
- [ ] Equivalent Android and web pages have screenshots of the workflow or automated verification.
- [ ] No separate remote panel, remote-only dashboard, or duplicate business logic has been introduced.
- [ ] The UI has no lengthy implementation notes or unnecessary technical explanations in parentheses.
