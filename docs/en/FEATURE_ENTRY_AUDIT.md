# Feature entry points compared with the release

[简体中文](../FEATURE_ENTRY_AUDIT.md) | **English** · [Documentation](INDEX.md)

On 2026-10-14 a user reported difficulty finding offline databases, plate solving and features seen the previous day. The published baseline was [v1.0.7](https://github.com/Indigo2233/IndigoObservatory/releases/tag/v1.0.7), commit `907f8d3`, released on 2026-10-10. The review also compared `origin/main` and tag `v1.0.8` at `7485d04`. A tag alone does not establish that a GitHub Release was published.

## Findings and changes

The update restored the **Tools** tab and page at the user’s request, retaining contextual shortcuts. Tools brings together image solving (the card names D20/D50), polar alignment, guiding, media and live and offline stacking. Both stacking entries share the planetary and deep-sky workflows. New pages return to their caller. Existing stack and guiding tasks keep their state.

**D20/D50 and image solving were still present.** Removing the top-level Tools page had made them hard to find. Catalog selection, download, cancellation, installation status and deletion in `PlateSolveScreen`, `PlateSolveModels` and `D50Manager` matched v1.0.7. This change added test IDs to the catalog radio buttons and left the database and algorithms intact.

- **Star map → Prepare → Plate solving & offline database** opens the existing solver with D20/D50 at the top.
- **Media → Plate solving** sits beside import and post stacking. You can choose a file directly without importing or opening a photo first.
- **Capture → ⋮ → Plate solving** works while disconnected, connecting or in an error state. Prepare offline catalogs and solve existing files without a camera.
- All shortcuts share the solver and return to the actual caller. Solving from photo details passes the current file.

D20/D50 are offline ASTAP catalogs. The app bundles OpenNGC and bright-star data for target selection. DSS tiles use a separate map cache. Keep these three resources distinct. Phone wide-field solving requires neither D20 nor D50.

## Entry point review

This table records a source and callback review. Hardware acceptance is separate.

| Released feature | Entry and result |
|---|---|
| D20/D50, progress, cancellation, deletion | Tools → Plate solving or Prepare → Plate solving & offline database. Existing implementation retained. |
| File solving, focal length, pixels, sensor and mount hints, logs | Media → Plate solving. Capture overflow and photo details open the same page. |
| Target library, categories, search and Push-to | Star map → Target library. The catalog remains in place. Selection can return to the map. |
| Map search, fields, optics, time, grid, DSS and cache | Map search and lower-left observing/layer panels. The global night switch replaces the duplicate. |
| Push-to and pointing camera calibration | Target card → Push-to or Star map → Prepare → Pointing calibration. Choose a physical phone lens or auxiliary/guide camera in the same task. The legacy shortcut preselects auxiliary. |
| Polar alignment | Star map → Prepare → Polar alignment. |
| Photos, recording, ROI, exposure/gain, readout and image settings | Existing Capture controls according to hardware capability. |
| Focus assist, center marker, overlays and large view | Capture overflow and preview controls. Hide inapplicable actions without an image. |
| Live and offline stacking | Tools → Live stacking and Media → Post stacking. Each has planetary and deep-sky tabs. |
| CFA/demosaicing, GC/DBE, calibration frames, guidance and export | Stacking tasks and Capture CFA dialog use the shared processing pipeline. |
| Video and photo playback, trash and sharing | Media category → File. Trash remains in the library title bar. |
| Guiding | The top guiding status opens the existing guiding workspace. |
| Mount connection, manual moves, GoTo/SYNC, tracking, zero and site | Equipment → Mount and map/status shortcuts. Capability and motion ownership rules remain. |
| Camera defaults, dew heater and fan | Equipment → Camera. Defaults are in device settings and environmental controls in details. |
| Filter wheel, focuser, flat cover, rotator and power box | Device details and quick panels retain supported options for bidirectional motion, slot names, reversal, hold and more. |
| Night mode, settings, updates, log export/clear and About | Global controls at the top. Device defaults moved to the respective details. |
| Advanced sequences | Enabled by default in standard debug and release builds since 2026-12-12. |
| Phone diagnostics | Both v1.0.7 and the reviewed source contained this experimental page. v1.0.7 had no ordinary user entry, so its presence in source alone does not establish a lost feature. |

## Regression scope

Shell tests covered the restored Tools tab and page, shared stacking, Media and Star map entries, D20/D50 selection, return paths and the disconnected Capture menu. They did not download large catalogs or solve through hardware. Accuracy and download availability need separate evidence. S23, equipment, independent WCS and beginner field checks in the original WF plan remained open.

Results for that review were **964/964 JVM tests**. With Stellarium enabled and sequences disabled, the combined shell and star map run plus final retests yielded **29 passed and one native-only skip** by test identity. Lint reported **0 errors, 208 warnings and 13 informational items**. The Tools screenshot showed five destinations and six tool cards. Download and solve reused the original page.

The logs were `D:/Project_SEDIRK/.android-toolchain/tools-hub-final-build.log`, `tools-hub-final-ui-tests.log` and `tools-hub-final-retest.log`. Structured results were in `build/reports/wf/tools-hub-verification.json`.
