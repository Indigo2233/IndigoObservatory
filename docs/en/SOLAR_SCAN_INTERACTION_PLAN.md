# Solar line scan interaction plan

[简体中文](../SOLAR_SCAN_INTERACTION_PLAN.md) | **English** · [Documentation](INDEX.md)

2026-12-02 · See also [implementation and field checks](SOLAR_SCAN_IMPLEMENTATION.md).

## 1. Goals and task ownership

Solar line scanning has two field tasks and one follow-up task. With a camera connected, position the slit and capture a live spectrum. With an existing SER file, select a spectral line, choose outputs and reconstruct. Retrieve committed results in History. **Live scan**, **Manual reconstruction** and **History** are tabs on one page. Capture, Tools and SER file actions open the same tasks and state.

In the original layout, users scrolled past history, devices and slit diagnostics to reach the main action on Live scan. The manual page combined the source list, conditional settings, task status and primary action in another long scroll. The plan gives both pages stable controls and separate detail panels.

## 2. Live scan

| State | Preview | Primary controls |
|---|---|---|
| Ready | Live spectrum with a fit-to-view control at top right | **Prepare manual trial** is the main action. **Timed trials and sweep calibration** shows prerequisites and results. |
| Manual positioning | The Capture direction pad overlays a lower corner of the preview. | **Start recording** becomes available after you release the buttons and app-controlled motion settles. Leaving preparation produces no SER. |
| Manual recording | The preview stays in place. Only east and west remain on the pad. | **End recording** replaces Start in place. Release the direction button beyond the limb before ending the recording. |
| Timed calibration | The same pad positions the mount with the timed panel open. Firmware or the app times the motion. | Start an eastward or westward trial directly. End it when the spectrum darkens beyond the disk. Both directions must pass before supervised repeat scanning. With app timing, explain supervision and how to stop after a disconnect. |
| Complete or failed | Keep the preview and available positioning controls visible. | Explain the failure and next step. Hand a manual SER directly to reconstruction. |

The pad takes no layout space. Hold to move. Stop that movement on release, cancellation, pad dismissal, navigation away or a connection change. Timed tasks retain the existing readback, rate and stop safeguards. The on-screen pad requires a supported writable OnStep mount, confirmed solar tracking and R6 or R7. If a requirement is missing, explain why and show how to use a hand controller.

On wide, short screens, place the spectrum and controls side by side. Scroll the controls independently. Keep the main preparation or recording action at the top of that area and the direction pad over the preview.

The equipment-free demo on Live scan simulates the spectrum and direction input for four-way positioning, the manual recording UI and timed trials. Always identify demo mode. It connects no hardware and writes no recordings.

## 3. Manual reconstruction

Keep the source SER, spectrum preview, line controls, settings entry and action bar in that order on the main screen. Pick the source in a separate panel. Edit output and corrections in another panel with the existing parameters and persistence rules. Conditional lists, flat selection, dispersion, spectral offsets and product-specific options change only within that panel. Opening or closing it preserves the main page position.

Use a fixed viewport for the spectrum. Handle tap selection, pinch zoom and dragging separately. Map the transformed tap to the original spectrum and transform the fitted and offset lines with the image. Fit to view resets zoom and pan while preserving the line and reconstruction settings. A new source or a change in source dimensions restores the default view.

Anchor the reconstruction action bar to the bottom of the available area. Show selection, analysis, reconstruction and cancellation there without moving the action while running. When complete, offer results in place. List outputs and warnings in a separate results panel.

On wide, short screens, keep the preview on the left and a scrollable settings entry with a fixed bottom action bar on the right.

## 4. History, details and cleanup

- Use an independently scrolling list of all valid manifests ordered by completion time. A manual reconstruction is one entry. Group a repeat batch into one entry.
- Show title, time, sweep count and frame count. Open details for each sweep’s products, coverage, quality warnings and slit diagnostics. Returning from a product restores the history list.
- Move one item or a whole batch to trash. Confirmation must identify the manifest and in-app results. Preserve source SER files and copies exported to the system gallery. For partial batch failures, show counts and retain failed items.
- Provide trash access and restore in History. Keep the media trash retention period of seven days. Leases protect open and shared results. Tasks with source handling pending cannot be removed yet. Restore task IDs and batch relationships.
- Reuse media library rows including icons, summaries, separators and trailing menus. Tap a history row for details. Trash supports restoring and permanently deleting one item or a batch, restoring everything and emptying trash. Permanent deletion requires another confirmation.

## 5. Navigation, devices and data

Back closes the current panel first. During preparation, Back returns to the trial start page. Leaving an active control stops its movement. The existing ViewModel owns running tasks and reconstruction settings keep their current persistence. Preserve scroll positions per tab. Rotation must not restart capture. Use ordinary conditional rendering for the main pages to avoid early exits from inline layouts.

Keep MJSol’Ex algorithms and output formats. History cleanup accepts only committed task directories managed by the repository. Restore uses the original location in media trash metadata. Actual motion, tracking, limb coverage and spectral quality require hardware testing.

## 6. Acceptance criteria

| Scenario | Pass condition |
|---|---|
| Manual positioning | No crash on first entry, repeated exits or rotation. North and south work for positioning. No SER exists before recording. |
| Floating pad | Toggling it preserves preview size and main button positions. Hold boundaries are clear. Release and leaving stop motion. |
| Timed trial | Preparation and failure messages identify the current condition and next action. Repeat scanning requires both directions. |
| Manual reconstruction | Source, output/correction and result panels preserve the bottom action bar position. One tap resets pan and zoom without losing the line. |
| History | Manual and batch results open. Confirmed removal moves them to trash and restoration brings them back. Preserve source SER files and explain blocked moves for busy results. |
| Usability | Primary actions are reachable on small screens, in landscape, with large type, and in dark and red-light modes. Record real camera and mount tests separately. |
