# Deep-sky imaging sequencer plan

[简体中文](../DSO_SEQUENCE_PLAN.md) | **English** · [Documentation](INDEX.md)

> M1–M6 record the original implementation. M7 night-sky tests are pending. The working tree now includes multi-star HFR and on-demand capture history. See the [implementation notes (Chinese)](../STAR_QUALITY_AND_ABERRATION_PLAN.md#implementation). See [issue #4](https://github.com/Indigo2233/IndigoObservatory/issues/4).
>
> [`NINA_ADVANCED_SEQUENCER_PLAN.md` (Chinese)](../NINA_ADVANCED_SEQUENCER_PLAN.md) supersedes the advanced portion of section 3.2, section 4 and sections 5.2–5.3 below for advanced editing, the catalog and execution rules.
>
> Sequence files follow NINA `develop` for `[JsonProperty]`, `$type`, `$id` and `$ref`. Use these field names and compatibility rules once the format is established.
>
> Status follows `TODO.md`. `[ ]` planned, `[~]` in progress, `[x]` complete and `[-]` deferred.
>
> Implementation branch `feature/dso-sequence` starts from the default branch. Keep its code and documentation together and unrelated changes separate.

## Phone sequences and background capture (2026-12-01)

On the phone test build, open **Tools → Sequence**. In Simple mode select a
target, enter exposure seconds and count for each group, then tap **Start**
at the bottom. Expand a row for filter, gain, offset and binning. Configure
pointing, guiding and warming by imaging stage. Selected actions stay visible
when collapsed. Advanced mode keeps N.I.N.A.’s start, target and end areas
and existing JSON import/export. Standard Debug and Release builds both
include the sequencer.

### When triggers run

Dithering, autofocus by exposure count and pointing drift checks by exposure
count each count frames within their own instruction set. Once the interval
elapses, run before the next eligible LIGHT. Calibration, skipped and failed
exposures do not count. A drift check occupies the optical path. A solve
without valid pointing cannot issue a centering command.
See [N.I.N.A. triggers](https://nighttime-imaging.eu/docs/master/site/sequencer/advanced/triggers/).

### Screen lock and interruption

- Starting a sequence with hardware commands from the phone test UI launches
  an Android connected-device foreground service. It remains active even if
  the sequence first waits for a camera and then resumes imaging. The
  notification shows saved frames and lets users reopen the app or stop the
  sequence. On Android 13+, enable notifications from Status. The service
  keeps the CPU available with the display off. Android can still kill the
  process. See [Android foreground services](https://developer.android.com/develop/background-work/services/fgs/launch).
- Reopening Sequence checks the last manifest against FITS files. For a
  simple single-target plan, the app offers a recovery draft when it can
  match started exposures to original rows. Check any unresolved last
  exposure. Recovery starts a separate run. Choose startup and end actions
  again.
- Advanced files, mosaics, earlier records and unverifiable files remain
  available to inspect. Rerunning the entire plan requires explicit
  confirmation. Android task manager stop sends no cleanup callback.
  Recovery depends on records already saved. See [Android user stop behavior](https://developer.android.com/develop/background-work/services/fgs/handle-user-stopping).

Hardware validation should cover long exposures with the screen locked over
USB or network, disconnection, files on disk after Android stops the app
and the first exposure of a recovery draft. Keep the original acceptance
table for the rest of N6.

## 1. Goals

> The separate Edit and Status pages, top-bar entry and status cards below describe the original design. Keep the unified mobile editor. Section 6 proposes opening history from the progress summary. Test access through the current interface without restoring the former layout.

Add NINA-style deep-sky sequencing to existing device connections, with simple
and advanced sequences and triggers. Keep SharpCap-style live preview,
focusing, test shots and recording on the camera page. Give sequencing its
own space.

Use two fullscreen pages.

1. **Edit** arranges simple or advanced sequences, saves templates and starts a run.
2. **Status** shows what to watch during a run and review afterward. Follow the
   parts of NINA Imaging that answer “How is tonight going?” Include image
   history, autofocus history, HFR and star count plots, telescope orientation,
   target altitude, camera temperature, filter, guiding RMS and current instruction.

Devices connect independently. The sequencer orchestrates connected cameras,
mounts, guiding and accessories.

## 2. Out of scope

- Changing camera preview, histogram, ROI, single capture or recording.
- Creating another central console for GOTO, filters or focusing. Keep the respective controls in Mount, Equipment and Guiding.
- Domes, weather safety monitoring and parallel columns.
- Adding long chains of sequencer methods to `CameraViewModel`.
- Enabling autofocus triggers and curves before the routine exists. Reserve panel space first.
- Mount park/unpark. Current protocols lack these commands. Use stop tracking and the existing return to zero at the end.
- Industrial overlay-specific commands. Restrict the branch to camera, mount, guiding and accessory interfaces in the public tree.
- Copying NINA C# source into this repository. Read/write its JSON format and run through this app’s device ports. NINA uses MPL-2.0. Copied files would carry MPL obligations.
- Executing parallel columns, dome or weather safety nodes. Preserve their JSON and pause with an explanation on reaching them.

## 3. Pages

### 3.1 Entry

The original top bar has Camera, Mount, Star Map, Equipment and Settings
(`MainControlTab`, `CameraScreen.kt`). Add **Sequence** with **Edit | Status**
switching between two fullscreen pages. Remember the last page.

Status shares the entry. Two extra tabs would crowd the five existing entries
on a phone in landscape.

Open Status automatically when starting a run. Edit becomes read-only and
shows “Imaging in progress” with a link back to Status. Enable editing again
after stopping or finishing.

During a run, other top-level pages show a narrow strip with current target,
captured/planned frames, Pause and Stop. Tap to enter Status. Global **STOP**
still stops mount motion only. See section 5.4.

Reuse night mode. In red mode distinguish curves using shades of red
without a multicolor legend.

### 3.2 Edit

The header includes template name, Open, Save, Save As, Simple / Advanced
and Start.

**Simple sequence** (one target, one exposure table)

| Section | Contents |
|---|---|
| Target | Name, RA/Dec from the map or catalog, rotation angle with a connected CAA |
| Exposure table | Per row, enabled, filter, exposure time, gain, offset if supported, binning and count |
| Dither | Every N exposures, radius in arcseconds or guide pixels |
| Before starting | Cool to target, GOTO, plate-solve and center, rotate, start guiding, autofocus at start or after a filter change |
| End | Finish after all exposures, below an altitude threshold or at a set time. Optionally stop guiding, warm up, stop tracking, return to zero and close the cover. |

Disable startup autofocus until the routine is available.

**Advanced sequence** (three areas)

1. Start instruction set runs once.
2. One or more target containers hold coordinates, conditions, instructions and triggers.
3. The original plan ran the end instruction set once on normal completion or user stop.

The instruction catalog sits on the left or bottom. The three areas occupy
the center. Select an instruction to edit its parameters. Loop, wait and
condition containers can enclose other instructions. A target container
offers **Smart Exposure** to image by filter with scheduled dithers without
manually assembling filter change → exposure → dither.

Attach triggers to the whole sequence or a target and save them in the
template with instructions. Section 4.3 lists types and priorities. Hide
autofocus-dependent triggers until the routine is ready.

For disconnected equipment, allow instructions to be marked skippable or
set to pause on failure. Default to pause.

### 3.3 Status

This page is read-only. During a run it collects engine and device state.
Afterward it reads session records so users can review the run.

Progress and the current image sit above a group of cards. In landscape
the image is on the left and cards on the right.

| Card | Contents | Source |
|---|---|---|
| Progress | Target, current instruction, filter, captured/planned, pause/resume/stop, skip current frame | Sequence engine |
| Current image | Latest saved light, automatically stretched. Tap to enlarge. | Session directory |
| Image history | Session filmstrip with filter and frame number. Select to replace the current view. | Session index |
| HFR / stars | Two time series with one point per light. Mark filter changes. | Background measurement on save, stored in session index |
| Autofocus | Time, temperature, filter, position and HFR per run. Tap for the position–HFR curve. | Focusing records. Show that no autofocus has run when empty. |
| Telescope orientation | RA, Dec, hour angle, altitude, azimuth, tracking state, east/west orientation if available and site latitude in smaller text | Current mount coordinates and conversions such as `SkyWatcherEquatorialMath`. Leave unavailable fields blank. |
| Target altitude | Active target from dusk to dawn, vertical line for now, horizontal minimum altitude and transit marker | Target coordinates + site + time |
| Camera | Sensor temperature, setpoint, cooler power. Reuse temperature history. | `CoolingCapable` |
| Guiding | On/off, RMS, lock. Tap for the existing guiding page. | `GuideModule` / `setGuideRunning` |
| Filter and focus | Current slot, focuser position and temperature if available | Wheel and focuser controllers |

The orientation card answers where the telescope points, which side of the
meridian it occupies and whether tracking is active. No 3D model is needed.

Plot the active target’s coordinates independently of instantaneous mount
pointing. This makes missed centering or lost tracking visible.

### 3.4 Responsibilities of existing pages

| Page | Role on a deep-sky imaging night |
|---|---|
| Camera | Connect, focus, frame, test and inspect live histogram |
| Guiding | Calibrate, tune algorithms and inspect complete charts |
| Mount / Star Map | Connect, sync, manual GOTO and polar alignment |
| Equipment | Connect wheel, focuser, cover and CAA, name filter slots |
| Sequence · Edit | Arrange tonight's plan |
| Sequence · Status | Monitor progress and results during execution |

Open Guiding and Open Camera on status cards only navigate. Keep adjustments
on the original pages.

## 4. Sequence model

Templates on disk use NINA advanced sequence JSON (section 5.5). The in-memory
tree keeps the same field names. Saving a simple sequence writes a fixed tree
with a start area, one `DeepSkyObjectContainer` and an end area. The exposure
table expands into `SmartExposure`. Users continue editing the table without
seeing the tree. The engine runs one structure.

### 4.1 Instructions

Use each instruction’s failure policy for missing devices (section 5.3).

Type names are the class before the comma in `$type`. The assembly is
`NINA.Sequencer`. Accept legacy files using `NINA` as well.

| `$type` class | Behavior | Existing entry |
|---|---|---|
| `SequenceItem.Camera.CoolCamera` | Set target temperature, start cooling, wait for tolerance or timeout | `CoolingCapable` |
| `SequenceItem.Camera.WarmCamera` | Warm up | `CoolingCapable` |
| `SequenceItem.Imaging.TakeExposure` | Capture one FITS with specified exposure, gain and filter into the session directory | `captureFits()` |
| `SequenceItem.Imaging.SmartExposure` | Image by filter list, dither at its own interval and check triggers after each frame | Capture, filter change and dither |
| `SequenceItem.FilterWheel.SwitchFilter` | Move to slot and wait for stop | `setFilterWheelPosition` |
| `SequenceItem.Telescope.SlewScopeToRaDec` | GOTO | `gotoMountTarget` |
| `SequenceItem.Platesolving.Center` | Plate-solve and center | `startPrecisionGoto` |
| `SequenceItem.Platesolving.CenterAndRotate` | Center and rotate to the requested angle | Center + `RotatorController.moveTo` |
| `SequenceItem.Focuser.MoveFocuserAbsolute` | Wait for position or timeout | `FocuserController.moveTo` |
| `SequenceItem.Autofocus.RunAutofocus` | Run autofocus and log history | **Pending**, see section 8 |
| `SequenceItem.Guider.StartGuiding` / `StopGuiding` | Start only after calibration | `setGuideRunning` |
| `SequenceItem.Guider.Dither` | Offset guiding slightly and wait to settle | **Pending**, see section 8 |
| `SequenceItem.Telescope.SetTracking` | Tracking on/off | Existing mount tracking toggle |
| `SequenceItem.Telescope.FindHome` | Return to zero | `goHome` |
| `SequenceItem.Telescope.ParkScope` / `UnparkScope` | Recognized. Current mounts lack parking commands, so pause with an explanation. | None |
| `SequenceItem.FlatDevice.OpenCover` / `CloseCover` | Cover / flat panel | Accessory controller |
| `SequenceItem.Utility.WaitForTime` / `WaitForTimeSpan` | Wait until a time or for an interval | Engine |
| `SequenceItem.Utility.WaitForAltitude` | Wait for target altitude to cross a threshold | Engine + site |
| `Container.DeepSkyObjectContainer` | One target with coordinates, conditions, triggers and child instructions | Engine |
| `Container.SequentialContainer` | Run child instructions in order | Engine |

### 4.2 Conditions

Attach conditions to the container’s `Conditions` and check after each frame.
When satisfied, finish that container and continue to the next target or
the end instructions.

| `$type` class | Meaning |
|---|---|
| `Conditions.LoopCondition` | Completed the specified count |
| `Conditions.AltitudeCondition` | Target below threshold |
| `Conditions.TimeCondition` | Local time reached |
| `Conditions.TimeSpanCondition` | Specified duration elapsed |

### 4.3 Triggers

Attach triggers to a sequence or target. Check between instructions and
after each frame is saved. When one fires, insert its instructions and
resume from the current position without ending the target.

| `$type` class | Inserted instructions | Priority |
|---|---|---|
| `Trigger.MeridianFlip.MeridianFlipTrigger` | Stop guiding → GOTO the same coordinates with meridian crossing enabled → solve and center → resume guiding. Run `RunAutofocus` if the file requests post-flip focus. | 1 (highest) |
| `Trigger.Platesolving.CenterAfterDriftTrigger` | Solve and center | 2 |
| `Trigger.Autofocus.AutofocusAfterTemperatureChangeTrigger` | `RunAutofocus` | 3 |
| `Trigger.Autofocus.AutofocusAfterTimeTrigger` | `RunAutofocus` | 3 |
| `Trigger.Autofocus.AutofocusAfterFilterChange` | `RunAutofocus` | 3 |
| `Trigger.Autofocus.AutofocusAfterHFRIncreaseTrigger` | `RunAutofocus` | 3 |
| `Trigger.Guider.DitherAfterExposures` | Dither at frame intervals. If `SmartExposure` also schedules dithering, run only the first due action. | 4 |

Run only the highest priority due trigger, then reevaluate others on the next
frame. Each trigger has a cooldown. Flip only once per target unless the user
restarts that target.

If the mount adapter cannot cross the meridian, pause with a message.
Never report a flip that did not happen.

Autofocus triggers require the focusing routine. Other triggers, meridian
flips and periodic recentering work independently.

Pause or stop also interrupts active trigger instructions. The original
trigger plan ran end instructions on user stop but skipped them on pause.
The newer stop behavior is recorded in sections 5.2 and 5.4.

## 5. Runtime

### 5.1 Package and boundaries

Create `com.indigo.mobileobservatory.sequence`.

| Type | Responsibility |
|---|---|
| `NinaSequence` | Template containing a NINA `SequenceRootContainer` tree with original JSON nodes |
| `SequenceEngine` | Coroutine interpreter with pause, resume, skip current frame and stop |
| `SequenceDevicePort` | Device interface visible to the engine, with a fake for tests |
| `SequenceRunState` | UI state including stage, current instruction, counts, last error and session ID |
| `SessionLog` | Run index with image paths, filters, HFR, star counts and trigger records |

`CameraViewModel` owns one `SequenceRuntime` (engine plus hardware port
adapter), exposing `SequenceRunState` as `StateFlow` to both pages. The
adapter calls existing capture, GOTO, guiding, filter and cooler methods.

The engine has no Compose dependency and never opens USB.

### 5.2 Main loop

```text
Run start instructions
For each target:
    If a target condition is already met → skip
    Run the target instructions
    After each saved frame:
        Write the session index
        Calculate HFR and star count in the background
        Evaluate triggers by priority and run at most one
        Check target conditions again
Run end instructions
```

Pause waits if possible for the current exposure to finish to avoid partial
FITS files. Stop discards incomplete frames and cancels the entire sequence
without running the end area. Select **Skip to End Instructions** to run it.
Log a failed end instruction on Status without starting another end sequence.

### 5.3 Failures

Handle instruction failures using file values `ErrorBehavior` and `Attempts`.
Enumeration order follows `NINA.Sequencer.Utility.InstructionErrorBehavior`.

| Value | Name | Behavior |
|---|---|---|
| 0 | `ContinueOnError` | Retry up to `Attempts` and continue to the next instruction. NINA default. |
| 1 | `SkipInstructionSetOnError` | Skip remaining instructions in the current container. |
| 2 | `AbortOnError` | Abort the sequence without running the end area. |
| 3 | `SkipToSequenceEndInstructions` | Jump to the end area. |

Unknown `$type` values fall outside these policies. Preserve the original node
and pause when reached until the user skips or stops. Pausing after guiding
loss is runtime safety behavior and stays outside the sequence file.

### 5.4 Global STOP

Global STOP in `docs/DESIGN_NOTES.md` stops axes during GOTO, homing and
fixed-distance motion. During a sequence, pressing it has these effects.

- Stop mount motion immediately.
- Pause the sequence without automatically proceeding to another exposure.
- Skip end instructions. To run them select **Skip to End Instructions** on
  the run bar. Following NINA, sequence Stop cancels without running the end
  area (see `NINA_ADVANCED_SEQUENCER_PLAN.md` section 11).

### 5.5 Template and session storage

Store NINA advanced sequence JSON privately in `sequences/*.json`. Open
files copied from NINA directly. NINA should read implemented instructions
in files saved by the app. Keep unsupported nodes intact when saving.

Follow `NINA.Sequencer/Serialization/SequenceJsonConverter.cs` on
[isbeorn/nina](https://github.com/isbeorn/nina) `develop`.

- `TypeNameHandling.All`. Objects have `$type` and collections also have `$id`. References may use `$ref`.
- `PreserveReferencesHandling.All`. Serialize lists as `{ "$type": "...ObservableCollection...", "$values": [ ... ] }`.
- Classes use `JsonObject(MemberSerialization.OptIn)`. Save fields marked with `JsonProperty` plus serializer-injected `$type` / `$id` / `$ref`. Use the exact `JsonProperty` names.
- The root is `NINA.Sequencer.Container.SequenceRootContainer, NINA.Sequencer`. Its `Items` always contain `StartAreaContainer`, `TargetAreaContainer` and `EndAreaContainer`. Each target is a `DeepSkyObjectContainer` in the target area.
- Accept both `, NINA` and `, NINA.Sequencer` assembly suffixes. Match on class name.

**Read/write rules**

- Keep each original JSON object. Read executable fields for known types. Preserve unknown nodes in full, display their class names and pause when reached.
- Save known fields and reattach untouched original properties so unsupported domes, plug-ins and expressions survive.
- Resolve `$ref` as NINA does. A structure without shared references may be expanded into full objects. Preserve `$id` / `$ref` on an unchanged round trip.
- Ignore old simple sequence XML. Simple mode is an editing view that saves the same JSON tree.

**Local session records**

- Each run has a gallery folder `Sequences/<template>_<local-time>/`.
- Use `<target>_<filter>_<exposure-seconds>s_<temperature>C_<number>.fits`, omitting unavailable fields.
- In the same folder write `session.json` with frame list, HFR, star counts, triggers, autofocus records and a copy of that run’s sequence JSON.

Status reopens `session.json` and the FITS files without duplicating images.

Keep the NINA repository outside the project. Check the relevant `.cs` file
on GitHub for each instruction’s `[JsonProperty]` fields. Use a handwritten
minimal `SequenceRootContainer` fixture and a real NINA export if available.
Development can proceed without a real sample.

## 6. Measurements

Once a light is saved and recorded, a background worker measures HFR and usable
stars from the original. Only sequences with an HFR trigger wait for a result,
up to 70 ms before the next eligible light. On timeout the engine skips that
decision. Late results update history only. Missing values leave gaps in the plot.

For each star, measure the radius enclosing half its flux after local background
subtraction. Report the median HFR of usable stars and their count. FWHM measures
width at half the peak intensity and cannot substitute for HFR. Keep the unified
editor compact and open history on demand from the existing progress summary.

The altitude plot requires no exposures. Use target equatorial coordinates,
site latitude and local time. Sample every 10 minutes from astronomical dusk
to dawn, using the site already configured for the mount.

## 7. Existing code to reuse

| Existing entry | Use in sequences |
|---|---|
| `CameraViewModel.capture()` / `captureFits()` | Scientific frames. Sequences require FITS. |
| `CoolingCapable` | Cooling, warming and temperature on Status |
| `setFilterWheelPosition` | Filter changes |
| `FocuserController`, `RotatorController` | Position and rotation angle |
| `gotoMountTarget`, `startPrecisionGoto` | GOTO and plate-solved centering |
| `setGuideRunning`, `startGuideCalibration` results | Verify calibration before guiding |
| `GuideModule` RMS and history | Guiding summary on Status |
| `SkyWatcherEquatorialMath` | Hour angle, altitude and orientation when the adapter supplies it |
| `AssetDeepSkyCatalog` and star-map selection | Import coordinates into Edit |
| `MainControlTab` / `CameraScreen` | Sequence entry |
| Global STOP | Preserve existing meaning per section 5.4 |

## 8. New device capabilities for this branch

These are actions the engine needs to invoke through existing pages.

| Capability | Approach | Blocks |
|---|---|---|
| Dithering | Add a request to `GuideModule`. Pick a random guide-pixel offset within the radius, pulse and wait for error to return to the deadband or time out. Keep pulse calculation outside the sequencer. | M3 |
| Meridian crossing | Provide a port operation for GOTO with meridian crossing allowed. Return a clear error if unsupported. | M5 |
| Autofocus | A small independent loop takes short exposures at several focuser positions, measures HFR, fits the result, moves to best focus and logs the curve. M6 only requires trigger invocation and recorded history. Algorithm details are outside this plan. | M6 autofocus triggers |
| Tracking toggle | Unify differing adapter tracking calls into one port method. | M2 |

A conservative V-curve routine can stop when three points suffice. Assess
hardware behavior at night without blocking the Edit and Status layout work.

## 9. Branch

```text
feature/dso-sequence
```

- Start at the current default branch commit. Exclude existing libusb edits, build logs and unrelated uncommitted documents.
- Include this plan in the first branch commit.
- Keep industrial overlay syncs and builds out of this branch.
- Run `app` unit tests and hardware-independent checks from section 11 before merging back.
- Keep issue #4 open until nighttime M7 validation reaches a conclusion.

## 10. Milestones

### M0 Model and engine skeleton `[x]`

- Read and write NINA `SequenceRootContainer` JSON with three child containers, known instructions and unchanged unknown nodes, including `$id` / `$ref` and legacy `, NINA`.
- Test a pure function expanding simple sequences into the tree. Use verified `JsonProperty` fields only.
- `SequenceEngine` with a fake port covers `LoopCondition`, pause, stop (running the end area in the original M0 plan), skip and `ErrorBehavior`.
- No UI yet.

### M1 Edit and capture only `[x]`

- A top-level Sequence entry switches between Edit and Status.
- Edit the simple exposure table and save templates.
- Start captures only, assuming a connected camera already configured on the camera page. Status offers progress, Pause and Stop.
- During a run Edit becomes read-only. Other pages show a thin progress strip.

### M2 Status skeleton `[x]`

- Current image and history filmstrip from the session directory.
- Camera temperature card from existing cooling data.
- Telescope orientation card.
- Target altitude plot.
- Guiding and filter status only. Navigate to original pages for controls.

### M3 Hardware steps in simple sequences `[x]`

- Before starting, cool, GOTO, solve and center, start guiding and switch filters.
- Dither.
- End by altitude or time. Stop guiding, warm up, stop tracking, return to zero and close the cover.
- Pause on lost guiding.

### M4 Advanced sequences `[x]`

- Three-area editing, loops, conditions and multiple targets.
- Smart Exposure instruction.
- Save trigger fields in templates before M5 adds execution.

### M5 Triggers `[x]`

- Evaluation timing, priority, cooldown and one flip per target.
- Meridian flip and periodic recentering insert instructions and resume exposures.
- Hide autofocus triggers until the routine is ready.

### M6 Measurements and autofocus history `[x]`

- Write per-frame HFR and star count to `session.json` and plot on Status.
- Minimal autofocus routine, history card and per-run curve.
- Enable four autofocus trigger types for temperature, time, filter and HFR.

### M7 Nighttime acceptance `[ ]`

See hardware items in section 11. Merge implementation at M6 if ready and
record M7 conclusions in issue #4.

## 11. Acceptance

**Hardware-independent checks**

- Expanding a simple exposure table leads the engine to call the fake port by filter and count in stable order.
- After pause, resume or stop, counts match completed fake-port frames. Stop skips end instructions. Skip to End Instructions runs them.
- Meeting the altitude condition ends the current target and allows subsequent targets.
- A fake clock crossing the meridian threshold inserts one flip. Cooldown and once-only rules apply. A concurrent autofocus trigger waits for the next frame.
- NINA JSON with unknown instructions and `$ref` round-trips with nodes and references intact. Known fields retain `JsonProperty` names.
- HFR on synthetic stars falls in the expected range.

**Hardware checks (M7)**

- One target and two filters with at least two frames per filter complete unattended. Pausing and resuming leave no partial or corrupt FITS.
- With guiding calibrated the sequence starts guiding, dithers at intervals and regains lock.
- Status shows two or more history images, HFR samples, orientation values and the altitude curve.
- Set a meridian threshold that will soon be crossed. Verify guiding stops, recentering occurs and exposures resume on the same target.
- Disconnect the wheel, then run a filter-change instruction configured to pause on failure. Status shows a clear error and execution pauses.

## 12. Test locations

| Test | Coverage |
|---|---|
| `sequence/NinaSequenceTest` | NINA JSON round trips, legacy assembly suffixes, unknown nodes and simple sequence expansion |
| `sequence/SequenceEngineTest` | Loops, pause, stop, conditions, trigger priority and cooldown |
| `sequence/HfrTest` | Synthetic stars |
| `ui/ObservingUiWiringTest` | Top-level Sequence and two fullscreen Edit and Status pages separate from the camera preview |

Add hardware steps to `docs/testing/HARDWARE_SMOKE_TESTS.md` after M3.
Leave the checklist unchanged in M0.
