# Delivering the non-commercial build with Stellarium Web Engine

[简体中文](../../AGPL_SOURCE_DELIVERY.md) | **English** · [Documentation](INDEX.md)

The app runs Stellarium Web Engine in an Android `WebView`. The pinned upstream commit is `1fa2d3bbb19f66ebb0de6deed3090391497c8047`. The upstream license is the GNU Affero General Public License v3 (AGPL-3.0).

## Star map engine source

The APK takes `stellarium-web-engine.js`, `stellarium-web-engine.wasm`, the license and catalog data from [the Stellarium assets directory](../../app/src/stellarium/assets/stellarium/). These correspond to the commit above. To rebuild the engine, check out that revision from the supplied Stellarium Web Engine source and follow the upstream README using the specified Emscripten toolchain. Every engine binary in a release must have a documented source revision.

The same directory supplies the Android integration sources `index.html`, `app.js`, `fov-position-angle.js`, `sky-tap.js` and `styles.css`. The integration layer handles the following features.

- Tap recognition, separate events for target selection and coordinate refresh, and view restoration.
- Following each valid optical path independently and stopping when its data expires. Dragging pauses follow mode. Zoom and touch-down safeguards remain in place.
- A persistent simulated landscape setting and independent phone compass/gyro navigation. Without an observing site, the local horizontal grid and optical-path following are disabled.
- Custom site horizon silhouettes via `#horizon-fill-canvas`, `#horizon-line-canvas` and `window.MercStarMap.setHorizonProfile`.
- Projection of field corners, mosaic framing, row-by-row, serpentine or column-by-column panel numbers, and projection updates after rendering.

`app.js` coalesces engine notifications, window resizes and custom horizon toggles into one frame callback. The horizon and field overlays refresh together after the engine updates the view matrix. Dragging redraws the horizon at most once per frame. Hiding or clearing a profile immediately clears both horizon canvases.

Circular and rectangular field labels wrap to leave space for the object name at the center of the map. The mount coordinate strip uses the app language for the device name. Android supplies the localized loading indicator and engine errors remain visible. These adjustments affect `app.js`, `styles.css` and the Android caller.

When the atmosphere layer is off, `app.js` sets `star_linear_scale` to 1.25 times its initial value. Turning the layer on restores the initial value. Catalog magnitudes and global exposure stay unchanged.

The Android integration passes the engine’s name identifiers with selected objects. Push-to uses these to distinguish the Moon, planets and fixed coordinates. A custom center represents a fixed position.

The browser remote loads the same engine in a same-origin iframe. If the Android bridge is absent, the integration forwards events to the same-origin parent and exposes the view center and angular field through `window.MercStarMap.getView()`. The upstream engine binaries and catalogs remain unchanged.

Build a signed APK with the star map assets using the following command.

```powershell
.\Build.ps1 -Release -NonCommercial
```

This requires a separate release key and generates the APK checksum and build information.

## Corresponding source

GitHub Releases provide the APK, SHA-256 checksum and build information. The [release process](../RELEASE_PROCESS.md) also specifies the update manifest. Do not attach `IndigoObservatory_Source_*.zip` or `StellariumWebEngine_*.zip`.

For each APK, provide the source at the repository `commit` recorded in the build information, including the MJSol’Ex submodule pinned to `9986a75`, together with the Stellarium Web Engine revision above. Each source tag must point to the recorded commit. If a single Release covers multiple builds, link each build’s source tag separately.

For offline packaging, run the following command.

```powershell
.\tools\Package-ReleaseSource.ps1
```

## Release checks

- The APK contains `THIRD_PARTY_STELLARIUM_WEB_ENGINE.txt`.
- The APK contains `stellarium/LICENSE-AGPL-3.0.txt`.
- The build uses `-NonCommercial`. Regular OEM builds exclude the engine assets.
- Engine binaries match the pinned revision.
- The release supplies the APK SHA-256 checksum and build information.
- All upstream copyright and license notices are intact.
- Check the redistribution terms of each third-party camera SDK in the APK.

Non-commercial distribution remains subject to the AGPL. The WebView/JavaScript bridge currently separates the modules. Before publication, a legal professional familiar with free software licensing should review the license scope for the entire APK, vendor SDK redistribution conditions and the full scope of Corresponding Source.
