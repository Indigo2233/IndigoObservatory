# Indigo Observatory interaction guidelines and priorities

[简体中文](../INTERACTION_GUIDELINES.md) | **English** · [Documentation](INDEX.md)

> **2026-10-13.** Interaction quality is the **P0 product priority** for the next phase. These guidelines apply to every new or changed screen. The [observing workflow design](OBSERVING_WORKFLOW_DESIGN.md) is the first application of these rules. The [task list](TODO.md) tracks implementation. As of 2026-10-14, the phase 0 baseline and the main paths in phase 1 are in place. See the [WF acceptance record (Chinese)](../archive/2026-10-interaction/WF_PHASE_0_1_ACCEPTANCE.md) for evidence and remaining work.

## 1. Priority and scope

Before adding more ways to open features, help users find their way in and back out, understand the current state, and complete a task without losing context. Design navigation, grouping, and state transitions alongside algorithms and device capabilities. A feature is complete only when its interactions work.

This phase prioritizes WF-00, WF-01–04, WF-12, and the relevant interaction checks in WF-11. Loss of device control, crashes, data loss, and incorrect scientific results can still take priority. Data collection, independent protocol work, and algorithm validation can continue. New entry points must follow these rules. Avoid introducing incompatible navigation during the first round of changes.

The guidelines cover the entire app, including the star map, calibration, cameras, electronically assisted astronomy (EAA), post-processing, files, equipment, and settings. Start with problems users have reported, then apply the same checks to other screens. Deliver small workflows that work end to end. Preserve dark and red-light themes, independent device connections, global STOP, and the boundaries around scientific processing.

Tap counts and navigation depth are project design budgets. The platform imposes no such limits. If a task needs another level, document the reason and the return path in the design or pull request. No additional user sign-off is needed for individual exceptions.

## 2. References and how they apply

The following principles come from the original sources. The grouping and interaction budgets are design decisions for this project. The reference products inform the workflow without prescribing a layout.

| Reference | Principle or workflow | Application in Indigo Observatory |
|---|---|---|
| [Android navigation principles](https://developer.android.com/guide/navigation/principles) | A stable start destination and predictable back stack. Up and Back agree within the app. Toolbar Up never exits the app. External entry follows platform rules. | Return from a child screen to its actual caller. Omit any toolbar arrow that would exit from the start destination. Test opening files from other apps separately. |
| [NN/g on progressive disclosure](https://www.nngroup.com/articles/progressive-disclosure/) | Show common choices first. Reveal complex or infrequent options when needed. | EAA starts with Start, stretch or brightness, and Save. Give calibration frames, manual DBE, and algorithm settings distinct secondary entry points. |
| [NN/g on recognition and recall](https://www.nngroup.com/articles/recognition-and-recall/) | Recognizable options, recent items, and contextual hints reduce reliance on memory. | Name the entry points. Make the user's captures easy to find. Explain the next step when needed without requiring users to remember folders, abbreviations, or an introductory tutorial. |
| [Official StarSense Explorer workflow](https://www.celestron.com/pages/starsense-explorer-technology) | Selecting an object on the star map or from tonight's recommendations leads directly to pointing guidance. | The target library, target card, and Push-to share the same observing context. Users can start without finding a hardware tab first. |
| [Android and Material 3 bottom sheets](https://developer.android.com/develop/ui/compose/components/bottom-sheets) | The platform provides sheets that expand and close. | Open brief device controls in place. Give multi-step calibration its own complete workflow. Avoid stacking sheets. |

## 3. Ten app-wide interaction rules

| ID | Rule | How to check |
|---|---|---|
| IG-01 | Group features by user task. Give each feature one home and reuse it from nearby shortcuts. | A first-time user can tell where to look without knowing device protocols or source modules. |
| IG-02 | Identify the current object or task before presenting actions. Emphasize one primary action on the initial screen and keep necessary secondary actions less prominent. | The target card, EAA, and equipment panels show what is happening and what to do next. STOP remains independently accessible. |
| IG-03 | Keep frequent actions close to the working view. Give navigation, filters, status, and actions distinct treatments. | Users can distinguish top-level destinations, content categories, and buttons visually and by their semantics, without guessing between rows of similar tabs. |
| IG-04 | Back dismisses one visible layer at a time. | System Back, toolbar Up, and Close follow the matrix below. Canceling a gesture commits no changes. |
| IG-05 | Each gesture has a clear target. Important features also have visible controls. | Tapping empty space, panning a canvas, scrolling a list, and using system edge Back do not interfere. No feature depends on discovering a hidden gesture. |
| IG-06 | Navigation preserves context. Actions have explicit effects. | The target, image, and parameters survive a trip to device controls. Closing a panel leaves tasks and connections intact. |
| IG-07 | Express status, waiting, and failures in terms the user can act on. | Show progress, missing prerequisites, and recovery steps. A spinner, disabled button, or file path alone is insufficient. |
| IG-08 | Recommend workflows that match actual capabilities. Resolve missing prerequisites in place. | Provide workable paths without a mount, with an eyepiece, or with two cameras. Distinguish connected from calibrated. |
| IG-09 | Keep defaults simple and advanced features easy to find. Use short phrases and name the action. | No technical reading is required. Label actions Save, Sync, or Move instead of a vague OK. |
| IG-10 | Design for night use, one-handed operation, small screens, and accessibility. | Test red-light mode, large text, both orientations, touch targets, and state conveyed by text and icons. |

Apply these checks to the actual sequence of actions. A tidy screen on its own tells us little about how easy the whole task is.

## 4. Proposed information architecture

### 4.1 Four task workspaces and a Tools page

Tasks belong to **Star map / Capture / Media / Equipment**. Following the user's request on 2026-10-14, top-level navigation also retains **Tools** as a central shortcut page. Multiple ways into a task help users discover it. This supersedes the earlier decision to remove Tools. Keep the existing adaptive bottom or side navigation and visual style. The rail can scroll on short screens. Capture remains the start destination. First-time discovery still needs testing with new users.

| Top-level destination | User task | Main content |
|---|---|---|
| Star map | Find a target and point the telescope at it. | Search, target library, tonight's recommendations, field of view, Push-to, GOTO, centering, and observing preparation. |
| Capture | Focus, acquire images, and observe live. | Preview, photos, video, EAA, focusing, guiding, prerequisites, and a thumbnail of the most recent capture. |
| Media | Find, view, and process existing material. | Recent items, photos, videos, and stacking results. Once a file is open, offer processing, export, and sharing as supported. External import is secondary. |
| Equipment | Manage devices and optical paths. | Connection list, full control of individual devices, primary and auxiliary optical paths, device settings, and diagnostics. |
| Tools | Find common features in one place. | Plate solving and offline D20/D50 databases, polar alignment, guiding, media, and live and post stacking. Reuse existing tasks, including the Capture workspace's sequence task. |

Keep the device status strip at the top and global access to Settings and night vision. Full mount control lives under **Equipment → Mount**. Frequently used controls such as the direction pad, GOTO, and tracking remain close at hand on the map or in the status strip. Reducing the number of main tabs must never make common motion controls harder to reach.

Tools is a permanent shortcut page. It shares routes and state with the workspaces and creates no separate algorithms, device connections, or stacking tasks. A child page opened for the first time from Tools returns to Tools. If another workspace already has that shared task running, resume the existing task. Preserve both logical grouping and discoverability. Removing duplicate links must never hide a feature users already rely on.

### 4.2 Where each feature belongs

| Feature | Home | Contextual entry points and behavior |
|---|---|---|
| Target library, tonight's recommendations, search | Target selection in Star map | The target name in Capture opens the same picker. |
| Push-to, GOTO, Point & center | Target task in Star map | Current target summary or resume action. No trip to Equipment required. |
| Pointing camera and main telescope calibration | Star map → Prepare → Pointing calibration | Select a particular phone lens or an auxiliary/guide camera within the same task. Start calibration in place if Push-to needs it. The old auxiliary shortcut only preselects the source. |
| Polar alignment | Star map → Prepare → Polar alignment | Offer it during capture preparation when applicable. An alt-az mount or manual Dobsonian does not require it. |
| Full mount, focuser, and filter wheel controls | Equipment → Individual device | Open that device's quick controls from the status strip. Reuse the controls inside the main task. |
| Focusing and guiding | Capture setup and running controls | Device status strip and capture tasks that require them. |
| Live stacking | Tools → Live stacking | Switch between planetary and deep sky at the top. The enlarge button opens full screen and hides the device strip, bottom navigation, and wide-screen rail. Support pinch zoom, dragging, and rotation. Phone Back exits full screen. |
| Single-image plate solving | Media → Plate solve, using the open file if present | More in Capture or Plate solving and offline databases in Prepare. Allow offline catalog setup without a connected camera. Identify the reference source. |
| Post stacking | Media home → Post stacking | Beside Import media, with a planetary/deep-sky switch at the top. The video list and player open the same task. |
| Saved results and external imports | Media | View after saving or tap the recent thumbnail in Capture. Use one media index. |
| BIAS/DARK/FLAT calibration frames | Stacking task that uses them → Calibration frames | Create from eligible items in Media. Distinguish these from phone pointing calibration. |
| GC, manual DBE, demosaicing | Adjustments or advanced settings for the image or stacking task | Show only for applicable material and processing stages. Preserve defaults and scientific processing rules. |
| Sequences | Advanced task in Capture | Controlled by `SequenceFeature.ENABLED`, on by default in releases. The user must start execution manually. |

Media opens with recognizable categories such as Photos, Videos, and Stacking results. Show dates, targets or thumbnails, and recent results. Put file formats, original folders, and diagnostics in expandable details. Use one browser for source material and results.

## 5. Navigation depth and screen containers

Budget three levels for common tasks, **workspace → current object or task → detailed settings**. Calibration steps indicate progress within one task. They do not each need a nested screen. Before adding a level, consider expanding in place, grouping by task, or removing repeated choices.

| Content | Preferred container | Behavior |
|---|---|---|
| Ongoing work and large images | Workspace or full task screen | Preserve context, allow long tasks to resume, and keep the main action in a stable position. |
| A target, filter, or quick parameter choice | Dedicated picker or list | Show the current value. Return to the starting point after selection without visiting the equipment overview. |
| Brief device controls | In-place quick panel or side panel on wide screens | Use full details for multi-step setup. Never nest sheets. |
| Common groups of advanced parameters | Expandable group or separate settings page | Summarize current values when collapsed. Avoid burying the main action under multiple More buttons. |
| Multi-step calibration | Self-contained workflow | Give each step one purpose. Show progress, allow a step back, and save a draft if needed. |
| Required decision | Dialog | Reserve for consequential or irreversible actions. Ordinary navigation, expansion, and closing need no confirmation. |
| Success | Inline status or brief notice with a useful follow-up | Offer View immediately after saving. Avoid forced navigation or a bare file path. |

Global status, the title, and the task summary each have a distinct role. Avoid filling the screen by default with a device overview, another row of all device tabs, a third row of task tabs, and tool buttons. On unrelated pages, collapse status to the essentials. Offer a clear way to resume a running task without turning the summary into another navigation bar.

## 6. Back and gesture behavior

| Situation | System Back or edge gesture | Toolbar, Close, and other gestures |
|---|---|---|
| Keyboard visible | Let the system dismiss the keyboard first. | Dismissing the keyboard leaves the task open. |
| Dialog, menu, quick panel | Close the top layer. | Close does the same. A tap on the scrim can dismiss it when there are no unsaved edits. |
| Star map target card or information layer | Dismiss that layer first. | A brief tap on empty space hides information and ordinary controls while keeping the selection. Tap empty space again to restore controls without reopening the card. The same tap must never trigger an underlying map action. |
| Full-screen observing or enlarged image | Leave full-screen or magnified mode first. | Restore the task's normal view with the image, parameters, and running state intact. |
| Full task or editor | Return one step or to the actual caller. | Return to the same source. Offer Save or Discard only for real unsaved changes. |
| Root of another top-level workspace | Return to Capture without replaying every tab switch. | Use primary navigation between workspaces. Omit arrows that suggest a false parent. |
| App start destination | Let the system leave the Activity. | Omit a toolbar Up button that would exit the app. |
| File or link opened from another app | Follow the system task stack, potentially returning to the external caller. | Toolbar Up stays in Indigo Observatory at a suitable parent destination. This is an explicit exception to the common return path. |
| Canvas drag, pinch, horizontal swipe, vertical scroll | Respect system Back in the edge region. | Gestures on content never simulate swipe-to-exit. Canceling predictive Back leaves state unchanged. |

Android system Back and toolbar Up differ at external task boundaries. Preserve those platform semantics even if they require different callbacks. For normal in-app navigation, both must return to the actual source. See [Android navigation principles](https://developer.android.com/guide/navigation/principles).

Tapping an open panel's entry again closes it. Opening a mutually exclusive panel switches panels. Auto-hide only noncritical information that can be restored. A locked overlay can still be closed deliberately. Never time out the motion stop control, recording or stacking status, or a pending critical confirmation. Hold-to-move controls stop on release, cancellation, or loss of interaction. Required STOP controls must remain accessible with any panel open.

## 7. Status, wording, and progressive disclosure

| State | Main area | Nearby action |
|---|---|---|
| Missing prerequisite | Name the missing item in one sentence, such as “Phone and telescope need calibration.” | Start calibration, carrying over known values. |
| Ready | Show the current target or optical path and its validity. | Name the action, such as Start Push-to or Start stacking. |
| Running | Show the actual stage and essential values, such as “Capturing a pointing frame.” | Clearly offer Pause, Stop, or Cancel. Prevent duplicate starts. |
| Precision temporarily unavailable | Report the real state, such as “Using estimated direction.” | Offer a fresh position fix. Avoid a green icon that implies success. |
| Failed | Give a short reason and retain parameters and source material. | Offer Retry or Connect device. Make detailed logs expandable. |
| Complete | Identify the object and result. | Offer View image or Continue observing without losing the workspace. |
| Empty | Explain what will appear here. | Offer Go to Capture or Import. No knowledge of storage paths is required. |

Highlight one recommended action per context and keep necessary alternatives visible. For example, visual observers can use Sync as a less prominent action beside GOTO. STOP is exempt from the single-primary-action rule. If capabilities change while a finger is down, the pressed button must never silently acquire another side effect.

Keep frequent settings on the main screen. Label advanced settings and summarize their current values so experts can expand them directly. Keep beginners and experts on a single path. Preserve automatic GC, optional calibration frames, and demosaicing defaults. An additional algorithm alone does not warrant a top-level entry.

Distinguish three actions. **Calibrate camera and telescope** establishes their mounting relationship. **Sync mount** writes to the controller. **Move to target** drives the mount. Put units next to fields and show unknown values as unknown. Show connected, available, calibrated, and verified separately. A single green icon cannot convey all four. Follow the [calibration interaction contract](POINTING_CAMERA_CALIBRATION_DESIGN.md) for the unified phone and auxiliary-camera workflow. Keep the source, main telescope reference, and mounting status visible. Offer optional axis alignment and expandable coordinates and sample tables.

When the main action is unavailable, show the specific blocker and how to resolve it. A disabled button alone is insufficient. Expandable settings need a disclosure arrow and screen reader state. Default to one short sentence of explanation and use verbs that describe what each button does. Help users recover where the error occurred. Put technical background, source coordinates, diagnostics, and paths in details. Show beginner hints when needed and let users dismiss them. If grouping is confusing, fix it before adding permanent instructions.

## 8. Path lengths for reported problems

Measure from the starting points below. Count navigation taps only. Exclude typing, physical installation, waiting for captures, and necessary confirmations. Always retain calibration and quality checks.

| Starting point and task | Intended path | Budget and acceptance |
|---|---|---|
| Target selected on the star map, pointing ready | Target card → Start Push-to or the applicable pointing action | ≤2 taps to start. No detour through the mount page. |
| Adjust a connected filter wheel or focuser from any workspace | Device in the top strip → Usable controls | 1 tap to open controls. Closing preserves the workspace. |
| Device disconnected during observing | Status or setup prompt → Connect that device type → Resume task | No second device selection in the equipment overview. Cancel returns to the task. |
| Find polar alignment from the star map | Prepare → Polar alignment | ≤2 taps to enter. Explain missing prerequisites in place. |
| View immediately after saving | Success notice → View | 1 tap. Back restores the stacking or capture context. |
| Retrieve a photo or video later | Media → Recent | ≤2 taps to open recent material. No hunting through private folders. |
| Close an information layer on the map | Tap empty space or use system Back | 1 action closes one layer, keeps the target, and leaves the app open. |

A low-fidelity example illustrates the hierarchy.

```text
Top       Device status strip                         Night vision / Settings
Star map  Search / Target library                     Prepare
          Canvas + current target / pointing status
          Target card   Target name   [Start Push-to]   Secondary action
Bottom    Star map        Capture        Media        Equipment

Tap Focuser  → Position, step size, move and stop open over the star map
Close panel  → Same target, same field of view, same guidance task
```

This example describes the hierarchy and actions without specifying a new palette or visual style. Adapt the layout to limited space. Keep touch targets usable and the return action visible.

## 9. Minimum design record for a new screen

When adding or changing an entry point, record the following in the design or pull request. For a small change, update only the affected items.

| Item | What to document |
|---|---|
| Task and home | What the user wants to accomplish, the feature's one home, and available shortcuts. |
| Context | The target, optical path, device or file, where the user came from, and what to restore on return. |
| Primary action | Initial action, prerequisites, device side effects, and whether the task has permission to act. |
| Hierarchy and return | Why a page, sheet, or expandable group fits. Effects of Back, tapping empty space, and canceling a gesture. |
| State | How to represent and recover from empty, busy, missing prerequisites, failure, and completion. |
| Persistence and invalidation | What survives navigation, rotation, disconnection, and process recreation, and what needs revalidation. |
| Acceptance | Relevant UX scenarios, navigation tap counts, navigation and state checks, and outstanding hardware tests. |

For example, full filter wheel control belongs in Equipment details. The status strip is the shortcut. When opened from EAA, the first view shows the current filter and the option to change it. Closing returns to EAA. During stacking, changing filters from the quick panel must respect all existing calibration and parameter restrictions.

## 10. Delivery order and completion criteria

| Order | Work | Evidence of completion |
|---|---|---|
| 0 | WF-00. Common rules, full entry and return inventory, and four-workspace prototype. | These guidelines, an inventory of 40 entries, and an interactive prototype exist. All 18 prototype paths passed. Discovery tests with real users remain open. |
| 1 | WF-03/04. Predictable Back and tap-to-dismiss. WF-02. In-place device controls. | Test complete short paths on existing screens without waiting for new phone algorithms. |
| 2 | WF-01. Move features into the four workspaces and connect targets and results. WF-12. Reuse global interaction rules. | Discoverable entries, shared state, no duplicate management layer, and an explicit destination for each old entry. |
| Ongoing | WF-11. Test each batch. WF-10. Collect field captures and performance measurements. | Record issues immediately. Hardware and algorithm experiments must allow independently deliverable interaction fixes to proceed. |
| Later | WF-05–09. Real calibration, multiple sources, and motorized assistance. | Follow the same rules. Avoid a separate phone system or another miscellaneous tab. |

The first delivery checks the paths already in scope in [UX-01–UX-13](OBSERVING_WORKFLOW_DESIGN.md). Check UX-06–08, which require real calibration and on-target verification, once their dependencies are complete. Leave them open until then. Back navigation and device panel fixes can proceed independently.

- Pass the navigation and state automation for the changed paths. Source strings and polished screenshots alone cannot verify behavior.
- Cover three-button Back, system edge Back, canceled Back, both orientations, small screens, large fonts, and red-light mode on at least the affected paths.
- For the first integrated test, invite at least two beginners who did not work on development. Have them independently find Push-to, open accessory controls, find calibration, and save and retrieve a result. Record their first choice, detours, requests for help, and reasons for failure. This formative test does not establish a population-wide success rate.
- Treat unexpected exit, lost unsaved work, actions on the wrong device, hidden STOP, and unverified claims of arrival as blockers. Fix them before expanding navigation.
- Record tap counts, task completion, and before-and-after changes. If a main task still requires lengthy explanation, revisit grouping and hierarchy before adding help text.

Track documentation, prototype walkthroughs, implementation, and real-device verification separately. Writing the guidelines completes only the first step.

### Portrait and landscape regression checks for all five workspaces

After any change to the workspace shell, status strip, or capture controls, use the same phone dimensions and go from portrait to landscape and back to portrait. Check actual taps and control bounds after layout settles. For comparison screenshots, record screen dimensions, font scale, whether the device is simulated or physical, and whether the parameter panel is open.

| Workspace | Checks on entry and after rotation |
|---|---|
| Capture | With the camera connected, the portrait preview fills the workspace width and retains the image aspect ratio. In landscape it fills the available height. Settings and shutter sit on the right. Collapsing settings leaves the shutter on the right. Test camera preview simulation and full virtual observing separately. Prompts must leave room for shutter and direction controls. Check normal and 200% font sizes. |
| Star map | Keep the current map and target visible. Open details or Push-to. Return from device controls or a subtask to the original map. Rotation retains the observing target. |
| Media | Check the library and available import or processing actions. Keep them usable after rotation. Return to the actual caller. |
| Equipment | Check the device list, details, and tappable in-place controls on the status strip. Closing them restores the original page. |
| Tools | Open a tool and return to its entry point. On short screens and at large font sizes, scroll to reach remaining actions. |

Rotate with a device panel open as well. Measure its scrim in the actual immersive window launched by the app. It must cover the full workspace, including the area freed when system bars disappear. One system Back returns to the original workspace. After rotation, a partially entered draft can still be kept or discarded. In virtual observing, open focusing controls and the manual pad together and tap both. At 200% font scale, scroll to the right-hand video format and limit controls, open them, and return. The shutter must remain operable. See the [immersive window regression test](../../app/src/androidTest/java/com/indigo/mobileobservatory/ui/ImmersiveDeviceSheetInstrumentedTest.kt).

Check global STOP separately during motion. Opening or closing menus, rotating, and switching workspaces must never disconnect equipment, write to the mount, or replace the target of a running task. Device tests cover [capture preview bounds](../../app/src/androidTest/java/com/indigo/mobileobservatory/ui/CapturePortraitInstrumentedTest.kt), [workspace rotation and Back](../../app/src/androidTest/java/com/indigo/mobileobservatory/ui/ObservatoryWorkflowInstrumentedTest.kt), and [global stop during motion](../../app/src/androidTest/java/com/indigo/mobileobservatory/ui/PrecisionGotoStopCrashInstrumentedTest.kt).
