# Observing workflows, navigation, and calibration

[简体中文](../OBSERVING_WORKFLOW_DESIGN.md) | **English** · [Documentation](INDEX.md)

> The initial design of 2026-10-13 checked the reported problems against `main` at `7485d04`. That change updated documentation only. The records below track subsequent implementation and verification. This document retains the full design and acceptance requirements.
>
> This is the first application of the [app-wide interaction guidelines](INTERACTION_GUIDELINES.md). Interaction quality is the P0 product priority for the next phase. The [phone and telescope pointing plan](PHONE_PLATE_SOLVE_PLAN.md) defines coordinates and calibration. The [task list](TODO.md) tracks implementation under `WF-00`–`WF-12`. An implemented feature still needs end-to-end acceptance testing.

See the [WF acceptance record (Chinese)](../archive/2026-10-interaction/WF_PHASE_0_1_ACCEPTANCE.md) for phases 0 and 1 and the [remaining work log (Chinese)](../archive/2026-10-interaction/WF_REMAINING_IMPLEMENTATION.md) for implementation details, review gaps, and field evidence. The four workspaces, in-place controls, Back behavior, tap-to-dismiss, and real calibration are integrated. Hardware and beginner acceptance tests remain open.

## 1. Problems and evidence before the redesign

| Problem reported by users | Evidence in 7485d04 | Goal |
|---|---|---|
| The star map, polar alignment, Push-to, and target library all look like mount features. | `MountControlScreen` contains all four entries. `CameraScreen` hardcodes the return from the star map to `MOUNT`. | Put target selection and pointing in Star map and polar alignment in observing preparation. Users without a motorized mount can discover Push-to. |
| Tapping the filter wheel or focuser at the top opens Equipment and presents another row of device choices. | `CameraScreen.onDeviceClick` sends these devices to `ACCESSORIES`. `AccessoriesScreen` then displays `DeviceTab` groups. | Open quick controls or connection options for the chosen device over the current task. |
| Back or the system edge gesture skips levels and sometimes exits the app. | The shell mixes `selectedTab`, several `show*` flags, and `phoneNav`. The map's `BackHandler` directly invokes page-level Back. | Use one back stack and a consistent order for dismissing overlays. Return to the actual caller. |
| Tapping empty map space leaves labels or panels open. | Auto-hide, mutually exclusive panels, and page navigation are managed separately. | Distinguish taps on empty space, object selection, panning, and system Back. Apply common dismissal rules. |
| Phone plate solving and a calibration wizard exist, yet Push-to still lacks a reliable workflow. | Phone solutions feed guidance directly. The wizard includes demonstration residuals without establishing a calibration between the phone and telescope. | Identify the measured device and the calibrated relationship before confirming that the telescope is on target. |

These findings come from user reports and static source inspection. Reproduction on physical Android devices and acceptance of the new design were still outstanding. The main source entry points are [CameraScreen](../../app/src/main/java/com/indigo/mobileobservatory/ui/screens/CameraScreen.kt), [MountControlScreen](../../app/src/main/java/com/indigo/mobileobservatory/ui/screens/MountControlScreen.kt), [AccessoriesScreen](../../app/src/main/java/com/indigo/mobileobservatory/ui/screens/AccessoriesScreen.kt), and [StarMapScreen](../../app/src/main/java/com/indigo/mobileobservatory/ui/screens/StarMapScreen.kt).

## 2. Organize features by observing task

Keep the dark and red-light themes, top status strip, and adaptive navigation. Group tasks under **Star map / Capture / Media / Equipment**. This replaces the previous interim plan to keep five tabs named Camera, Mount, Star map, Equipment, and Tools. Prototype the routes and test discoverability against the guidelines before migrating. Capture (formerly Camera) remains the start page. Avoid a separate feature dashboard or phone-only observing system.

| Destination | Tasks | Secondary entries and boundaries |
|---|---|---|
| Star map | Find objects, see their positions, choose a target, and point manually or under motor control. | Search, the target library, and tonight's recommendations share a picker. Open Push-to, GOTO, or Point & center from the target card. Prepare holds pointing calibration and polar alignment. |
| Capture | Focus, take photos, record video, guide, and prepare to capture. | The capture page shows camera frames only. Live stacking lives in Tools, accepts the current target and optical path, and has a planetary/deep-sky switch at the top. The recent thumbnail and View after saving go directly to Media. |
| Media | Find, view, and process existing material. | Recent, Photos, Videos, and Stacking results. Import media, Post stacking, and Plate solve sit side by side. Post stacking has the planetary/deep-sky switch at the top. Details retain plate solving and export. Prepare offers a shortcut to solving and offline databases. |
| Equipment | Discover, connect, and configure devices and optical paths. | Device list → Individual device details. Maintain the relationships between telescope, eyepiece, and camera, plus bracket configuration. Fill in missing details during a task as needed. |

Full mount control lives in Equipment. Keep common controls like direction and tracking on the map or in the status strip. At the user's request on 2026-10-14, restore the top-level **Tools** tab as a shortcut page alongside the four task workspaces. Retain the workspace entries. Tool cards use the same routes and state. Deliberate duplication of access points helps users recognize that existing features remain available. The release feature flag still governs sequences.

Polar alignment adjusts the mount's polar axis. Calibrating the pointing camera against the main telescope establishes the mounting relationship. Syncing the mount corrects controller coordinates. Name each action separately. A single “Align” button would obscure the differences. Ordinary Push-to on an alt-az mount or manual Dobsonian does not require polar alignment.

Integrating Push-to into the map means using the same target and observing session, with continuity between the map and guidance controls. Choose a target on the map, open guidance over it, then return to the same view. The low-power native map and Stellarium are interchangeable displays backed by the same domain state. Target selection, calibration, and Push-to must work on the native path and in builds without Stellarium assets. A WebView need not stay alive in the background.

## 3. One continuous path from target selection to observing

```mermaid
flowchart LR
    A[Star map / Search / Target library] --> B[Current target]
    B --> C[Recommend an action for the available equipment]
    C --> D[Manual Push-to]
    C --> E[GOTO / Point and center]
    D --> F{Ready to point?}
    E --> F
    F -->|Missing prerequisite| G[Connect or calibrate in place]
    G --> F
    F -->|Ready| H[Move and follow guidance]
    H --> I[Settle / Verify]
    I --> J[Visual observing / Capture / EAA]
    J --> K[Save / View results]
```

Ordinary GOTO requires only the relevant motor capability. It can report “Motion complete.” Reporting “Optically verified on target” requires a qualifying reference observation. Browsing the map needs no equipment connection. A rough phone heading is an estimate and cannot establish a calibrated telescope direction.

Share the observing context across features. It includes the current target and epoch, observing site and time, active optical path, available equipment capabilities, pointing source and validity, current task, and return destination. A selection in the target library updates this context. No separate Push-to target is needed. Pin each running task to its own target and configuration version. Browsing another object changes the candidate only. It must never rewrite an active GOTO or stacking metadata.

Existing adapters, modules, and ViewModels still manage connections and algorithms. The shared context references those states without duplicating connection state. Keep target selection, task execution, and UI routing distinct. Avoid adding a separate Boolean in `CameraScreen` for every new feature.

Show the target, status, and one recommended primary action in the main view. For example, “Phone and telescope need calibration” leads to **Start calibration**. Reveal alternatives, coordinates, residuals, and diagnostics on demand. Detect known devices automatically. Ask only about physical relationships that cannot be inferred. Keep internal levels such as L1–L5 and long instructions off the main screen.

## 4. Top device status strip and Equipment

The strip continues to show status at a glance. Tapping a device should immediately show what the user can do with that device while preserving the map, camera, or EAA workspace underneath.

| Device or state tapped | Response | After closing |
|---|---|---|
| Connected filter wheel | Show the current filter, filter selection, and necessary status in a quick panel. | Return to the original task. Keep the selected workspace. |
| Connected focuser | Show position, step size, inward and outward movement, and stop. | Return to the task. Existing motion rules still govern the device. |
| Disconnected device | Show a picker and connection controls for that device type alone. | Resume the intended control or task once connected. |
| Camera, mount, guiding, cooling, or other status | Open the relevant summary and common controls. Choose **Full controls** to open the corresponding page. | Back from full controls returns to the actual caller. |
| Error or disconnection | Explain what happened to the device and offer one recovery action. | Avoid forced navigation. Keep the target and existing results. |

Enter full equipment details only through an explicit action such as More settings or Manage equipment. The Equipment root lists devices in groups. The detail view needs the current device title and a way back. Remove the second row of tabs for all devices. The top strip and page content serve separate purposes. Merely shrinking two rows of device buttons leaves the original problem in place.

Quick panels and full details reuse the same controls and state. A filter selection or focuser position must have one source of truth. When multiple devices of the same type are present, pass the correct device identity. Ask the user to pick one in place only if the current device is ambiguous. Closing a panel does not by itself stop a device. Hold-to-move controls must send a stop on release, cancellation, or loss of interaction to prevent continued manual motion.

## 5. Back, overlays, and map gestures

### 5.1 Consistent Back order

Within the app, Android edge Back, the three-button Back key, toolbar Up, and predictive Back where available share navigation state. Canceling system Back leaves the page unchanged. Do not intercept horizontal panning in the middle of the map. For entry from another app, respect the platform distinction between Back and Up as described below and in the [interaction guidelines](INTERACTION_GUIDELINES.md).

| Current layer | Back behavior |
|---|---|
| Keyboard in use | Follow system rules and dismiss the keyboard first. Keep the page open. |
| Dialog, menu, device quick panel, details overlay | Close only the top layer. Each Back dismisses one layer. |
| Multi-step calibration, field-of-view setup, or similar flow | Return to the previous step. From step one, return to the caller. Offer Save or Discard only for real unsaved changes. |
| Full-screen observing or enlarged image | Restore the task's normal view first. Retain the image, parameters, and running state. |
| Full child page | Return to the caller. Polar alignment opened from Star map returns there. Opened from Tools, it returns to Tools. |
| Top-level workspace root | Workspaces are peers. Switching between them does not accumulate an unbounded stack. System Back from another root returns to Capture (formerly Camera). Never hardcode Mount as the return destination. Use primary navigation at the root and omit false parent arrows. |
| App start destination with no overlay or subtask open | Only here does the system handle Back to leave the Activity. Omit an exit arrow in the toolbar and a routine confirmation dialog on every exit. |
| External app opened a file or link | System Back follows the caller's task stack. Toolbar Up goes to an appropriate parent in Indigo Observatory. They need not both return to the external app. |

Preserve each workspace's subtask state when switching top-level destinations so it can resume on reentry. Workspace changes and child-page Back cannot share a callback that arbitrarily overwrites `selectedTab`. When files, shortcuts, or other direct links open a child page, provide a suitable parent and distinguish external callers from in-app entry.

Back changes only navigation or the current editing step. It never silently disconnects equipment, clears calibration, resets stacking, or changes the target. STOP, Pause, and Cancel for running tasks are explicit actions. When switching pages, retain existing capture and stacking lifecycle rules. Avoid promising background execution that the app cannot provide. Rotation preserves state. After process recreation, restore persistent content and revalidate devices and current pointing before reporting motion or arrival.

### 5.2 Star map canvas

| Action | Behavior |
|---|---|
| Tap an object | Select the candidate, open a compact card, and close mutually exclusive observing tools or layer panels. |
| Tap empty space with ordinary controls visible | Immediately hide ordinary controls and close nonmodal cards and panels. Keep the target and guidance task. Consume the tap so it cannot trigger an underlying action. |
| Tap empty space with controls hidden | Restore common controls without reopening dismissed target cards or panels. |
| Tap the small lock at bottom left | Locking suspends auto-hide. Unlocking restarts the full idle interval. The user can still hide controls by tapping empty space. Restoring them retains the lock choice. |
| Tap the same entry again | Collapse its open panel. A different entry switches panels according to the mutual exclusion rules. |
| Drag or pinch | Pan or zoom the map without triggering a tap on empty space. Dragging pauses follow mode. Zooming leaves it enabled. Coordinate polling never takes over the view. |
| Tap or scroll inside a panel | Keep the gesture in the panel. It must never reach the map or trigger page Back. |
| System Back or toolbar Up | Dismiss information first, then leave guidance or the child page. Finally apply the top-level rules. |

Track the selected target and the target card's visibility separately. Closing a card leaves the target selected. The overlay lock prevents idle auto-hide only. It still permits closing and Back. Coordinate updates cannot reopen a dismissed card. On a settings screen with edits to save, handle outside taps according to the editing rules and preserve parameters.

Follow [the existing design decisions](DESIGN_NOTES.md) for global STOP visibility, stopping when manual direction controls are released, and mutually exclusive motion. Tapping empty space, idle auto-hide, or opening a device panel must never obscure a STOP control required during a running operation.

## 6. Calibration belongs to the same task

When guidance starts, recommend a path based on what is available and which relationship is missing. The [pointing plan](PHONE_PLATE_SOLVE_PLAN.md) details the model. On 2026-10-14 the user requested one calibration task for either a phone or an auxiliary/guide camera paired with the main telescope. The [unified calibration design](POINTING_CAMERA_CALIBRATION_DESIGN.md) covers the UI, mounting status, optional measurement of axis alignment, and acceptance criteria. The following workflow replaces the two separate phone and auxiliary entries.

| Available equipment | Recommended workflow | What becomes available |
|---|---|---|
| Main telescope with eyepiece, fixed pointing camera, no motorized mount | Select a specific phone lens or auxiliary camera → Choose a bright star → Center it in the eyepiece → Capture the star field → Verify on a different star. | Infer telescope pointing from the chosen camera's orientation. A usable phone IMU can provide short-term orientation assistance. |
| Main camera suitable for plate solving, fixed pointing camera | Select a phone lens or auxiliary camera → Confirm the main reference path → Solve paired frames from both paths → Verify in another direction. | Compute the camera-to-telescope relationship automatically without connecting a mount first. |
| Mount readback also available | Compare readback with independent optical results. Show the difference and time. | Use readback for diagnostics. Only verified relative axis readings may assist short-term tracking. |
| Mount supports GOTO or SYNC | Add automatic sampling, sync, and Point & center to the preceding workflows according to the independently supported capabilities. | Present automatic movement and controller correction separately. A connection alone cannot enable everything. |
| Adjustable phone or auxiliary camera bracket | Optionally measure the actual misalignment → Adjust and lock → Collect new calibration samples. Exact axis alignment is optional. | A rigid, stable, off-axis installation still supports Push-to. Adjustment invalidates only that source's relationship. Rough alignment samples cannot replace independent verification. |
| Camera cannot be fixed relative to the tube | Retain the camera's own pointing and map browsing. Prompt the user to secure it before calibration. | Do not save a fixed relationship or use camera pointing alone to confirm telescope arrival. |

Use brief status labels such as “Ready for Push-to,” “Recalibration needed,” and “Using estimated direction.” Show the selected camera or physical lens → main telescope. Expand to see the mounting method, whether the model describes only the axis or includes image-plane rotation, and independent verification error. Tap the status to inspect the evidence, age, and reasons for recalibration. Distinguish a camera measurement, a direct or inferred main telescope measurement, and mount readback.

Identify the phone lens, telescope, auxiliary and reference camera optical paths, and mount model individually. One global `calibrated=true` flag cannot represent them. Rough axis alignment does not complete calibration. An axis or orientation relationship makes no claim about 3D translation extrinsics. Show three groups of choices and one next step on the initial screen. Collapse capture parameters, mirror, tracking and centering errors, and coordinate diagnostics by default. Give one short inline hint and a recovery action for each missing requirement.

## 7. Delivery phases and responsibilities

| Phase | Task IDs | Deliverable |
|---|---|---|
| 0. P0 guidelines and navigation prototype | WF-00 | These rules, a complete inventory of entries and return paths, and an end-to-end prototype of the four workspaces. Test against the interaction guidelines. |
| A1. P0 everyday interactions | WF-03/04, WF-02 | Fix Back, tap-to-dismiss on the map, and in-place controls first. These can proceed before phone algorithms or the full regrouping. |
| A2. P0 grouping and app-wide reuse | WF-01, WF-12 | Deliver the four workspaces and continuity for targets and results. Reuse the interaction rules, audit other pages, and explicitly map old entries to their new homes. |
| B. Trustworthy pointing | WF-05 → WF-06 → WF-07, WF-09 | Define coordinates and capabilities, implement real calibration, verify arrival, and identify field-of-view sources. The mount-free path must work independently. |
| C. Motor and encoder assistance | WF-08, depends on WF-05/06/07 | Integrate by protocol capability. Reuse the existing motion and precision centering workflows and a common UI across hardware. |
| Ongoing verification | WF-10, WF-11 | Beginner and system gesture tests are part of every batch. Collect field captures and power measurements separately without waiting for a persistent index. |

Navigation must accurately reflect the readiness of experimental calibration. Until the app stores real results and completes independent verification, avoid displaying demonstration accuracy, automatically syncing the mount, or promising the real-world accuracy of StarSense Explorer (SSE).

## 8. End-to-end acceptance scenarios

All scenarios below require acceptance testing. Record the tested commit, phone and Android version, equipment, steps, and evidence with every result. Source string checks alone cannot verify gestures or task continuity.

| ID | Scenario | Pass criteria |
|---|---|---|
| UX-01 | From the star map, find a target and start Push-to with no mount connected. | Avoid the Mount tab. Resolve missing requirements in place without losing the target. |
| UX-02 | From Star map or EAA, tap the filter wheel and then the focuser. Include disconnected devices and multiple devices of the same type. | Open the correct device directly. Return to the original task after connecting or operating it. No second row of device navigation. |
| UX-03 | Star map → Target library → Details, capture preparation or the old Tools shortcut → Polar alignment, Star map → Polar alignment, multi-step calibration, Media → Player, and opening an external file. | In-app three-button Back, edge Back, and toolbar Up return one level at a time to the same source. Canceling the gesture has no side effects. Back and Up follow platform conventions at roots and external entry points. |
| UX-04 | Open a target card, observing tools, or layers. Tap empty space, tap inside a panel, pan, and zoom. | Follow the matrix above. Avoid tap-through, cards reopening after dismissal, accidental GOTO/SYNC, and exiting on drag. |
| UX-05 | Adjust accessories, change tabs, rotate, disconnect, and reconnect during calibration or guidance. | Retain all context that can be saved. Make reduced accuracy or invalidation clear. Never falsely restore a running or on-target state. |
| UX-06 | Phone and eyepiece alone, two cameras without a mount, mount readback without SYNC, GOTO and SYNC, and a phone that cannot be secured. | Offer only available actions and applicable calibration paths. Each setup works without requiring all equipment. |
| UX-07 | Push very slowly, fine-tune by less than 0.8°, stop during cooldown, expose while moving, and let the IMU estimate fall near the target after a failed solve. | Wait and retake correctly. Report arrival only after valid verification following the latest movement. |
| UX-08 | Switch between guide and main optics, use untrusted coordinates, plan framing only, and try an off-axis or mirrored phone. | Distinguish current and planned frames. The center of an uncalibrated phone image cannot establish the telescope axis. |
| UX-09 | A beginner selects a target, points, observes with EAA, saves and retrieves a result, and returns to observing. | No need to search private Android directories or understand coordinate matrices. Keep existing media library access. |
| UX-10 | Small screen, landscape, tablet, red light, 200% font scale, build without Stellarium, and STOP during operation. | Primary actions remain visible and accessible. The native path works. Overlays never hide STOP. |
| UX-11 | Have a beginner find Push-to, accessory controls, polar alignment, recorded video, and post-processing for the first time. | Find each feature by the four-workspace grouping. Record first choices, detours, and requests for help without teaching the layout beforehand. |
| UX-12 | Open controls for a connected device, start guidance when ready, view after saving, and retrieve material later. | Meet the tap budgets in the guidelines. Preserve required confirmations, calibration, and access to all capabilities. |
| UX-13 | Empty library, disconnected device, busy task, retry after failure, capability changes, closing an edit, and returning from full screen. | Each state has a clear summary and a way to recover or continue. Avoid dead ends with only disabled buttons, lost parameters, or input leaking through an overlay. |

Record completion rates, counts of wrong turns and unexpected exits, whether Back behaved as expected, any task state lost, and where users asked for help. Test beginner-facing wording through real tasks. Fix the entry points and hierarchy when they cause confusion instead of adding paragraphs of instructions.
