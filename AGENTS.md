# Indigo Observatory engineering guide

This repository contains the standalone Android application **Indigo Observatory**
(显示名：靛空台). The Android package identity remains `mobileobservatory` for
continuity.

## Product identity

- Display name: Indigo Observatory / 靛空台
- Android namespace and application ID: `com.indigo.mobileobservatory`
- Main source root: `app/src/main/java/com/indigo/mobileobservatory`
- APK output: `bin/Installer/IndigoObservatory_android.apk`

## Language and computation boundary

- Implement all algorithms and other computational modules in Rust under
  `app/src/main/rust`. This includes numerical processing, image processing,
  registration, stacking, calibration, photometry, astrometry, geometry,
  optimization, statistics and scientific decision logic.
- Kotlin may own Android UI, lifecycle, device orchestration, coroutines,
  persistence, services, file I/O, export orchestration and JNI bindings. Do
  not add or retain a Kotlin implementation of production computation.
- C++ may own vendor SDK integration, USB, ABI and JNI boundary code required
  by platform or vendor libraries. Do not add new algorithms or duplicate
  computation in C++.
- Python may be used for development tools, tests, benchmarks and one-off
  analysis outside the shipping application. Production application
  computation must use Rust.
- When migrating existing computation to Rust, preserve behavior with focused
  tests and parity or Android-device validation, then remove the superseded
  production implementation. Do not retain a Kotlin or C++ numerical fallback.
- Android deep-sky production stacking uses the low-memory Rust PWS-weighted
  shift-and-add path. Keep Drizzle for planetary, explicit research and
  numerical-test paths. Deep-sky admission must enforce JVM heap and native or
  system-memory budgets separately. Do not use a single pixel-count ceiling as
  a substitute for algorithm-specific byte accounting.

## Required workspace

All work on this project must use `E:\Unity\IndigoObservatory`, on `main`.
The maintainer explicitly requires the main project directory. Do not create or
switch to another worktree or checkout, including Codex-managed worktrees.
If the session starts in another checkout, use the main project for every project
read, edit, test, build and Git operation. Keep generated task files under this
project's ignored output directories.

## Build

Use the project script from PowerShell:

```powershell
.\Build.ps1 -NonCommercial
```

The `-NonCommercial` switch includes the Stellarium Web assets. Keep
`AGPL_SOURCE_DELIVERY.md` synchronized with any redistributed Stellarium changes.

For local builds that will not be published, keep the existing Android
`versionCode` (build number) unchanged, including for Release builds. Change it
when preparing a publication or when the user explicitly requests a build number.

For publication, prefer the locally signed build produced by
`.\Build.ps1 -Release -NonCommercial`. Use the configured maintainer and legacy
signing identities, verify the release commit, version, signing lineage and APK
hash, and generate `update.json` before uploading the release assets. GitHub
Actions release builds are optional and should be used only when explicitly
requested or needed to resolve a local build problem. See `docs/RELEASE_PROCESS.md`
and `docs/APP_UPDATE.md`.

### GitHub Release assets

Publish exactly four assets in each GitHub Release:

- `IndigoObservatory_android.apk`
- `IndigoObservatory_android.apk.sha256`
- `IndigoObservatory_android.build-info.txt`
- `update.json`

Do not upload the versioned
`IndigoObservatory_android_v<versionName>-build<versionCode>.apk`, its
`.sha256`, or its `.build-info.txt` to a GitHub Release. Keep those versioned
files as local build and provenance artifacts. `update.json` must point
`apkUrl` to the fixed-name `IndigoObservatory_android.apk`.

Before reporting that local signing is unavailable, inspect the maintainer and
legacy keystores and the Windows-protected credential described in
`docs/RELEASE_PROCESS.md`. Release variables are process-scoped, so an empty
environment-variable check does not establish that the signing material is
missing.

### Frozen prebuilt libraries

`app/src/main/jniLibs/arm64-v8a/libusb-1.0.so` is a community-built custom libusb
carrying private APIs (`libusb_wrap_fd`) that ZWO's `libASICamera2.so` links
against. ZWO no longer updates its Android SDK, so **never upgrade, replace or
rebuild that file** — there is no upstream equivalent and no way back.

Three libusb copies coexist in the APK, isolated only by distinct SONAMEs
(`libusb-1.0.so` for ZWO, `libusb1.0.so` for QHY, `libusb-1.0-po.so` for Player
One). After upgrading any vendor SDK, re-verify the SONAMEs do not collide
(`llvm-readelf -d`). Never paper over such a collision with
`packaging.jniLibs.pickFirsts`. See `app/src/main/jniLibs/README.md`.

`libASICamera2.so` must remain the official ASISDK_ANDROID arm64 build
(7,042,880 bytes, contains the model table for ASI662/585/676/678/715 etc.).
A stripped 1,173,184-byte snapshot without that table was accidentally
committed in April 2026 and breaks post-2020 ZWO cameras; never restore it.

### Solar reconstruction boundary

- Solar line detection, SER sampling, reconstruction, correction, framing and
  PNG/FITS product encoding use the pinned MJSol'Ex Rust submodule at
  `app/src/main/rust/mjsolex` (commit
  `2b047d9e7f87b28c0800dadeafebd94b08544552`, v0.0.3).
- `app/src/main/rust/solar_scan` is the JNI bridge for file input, progress,
  cancellation and output paths.
- `patches/mjsolex-core-only.patch` adds the upstream `android-ui` feature
  and is applied idempotently by Gradle. The JNI dependency disables that
  feature so eframe/winit/egui and the MJSol'Ex Android activity stay out of
  the APK.
- Kotlin owns camera/mount orchestration, task state, persistence, result
  manifests and source disposition. Do not reimplement reconstruction or
  spectrum fitting in Kotlin.
- Rust 1.95 or newer is required. Update the toolchain and workflow pins
  deliberately when moving the MJSol'Ex revision.

### PHD2 external reference

- PHD2 and Eigen source files are external references and must not be added to
  this repository. Production guidance filtering uses
  `app/src/main/rust/phd2_guiding`.
- Clone PHD2 outside this workspace, check out
  `70e9fd178b3122b6553646c60f462cb09335dcc5`, and apply
  `patches/phd2-reference.patch` with `git apply --ignore-whitespace` only in
  that external checkout. See `docs/PHD2_EXTERNAL_REFERENCE.md`.
- Keep `app/src/main/assets/THIRD_PARTY_PHD2.txt` synchronized with the
  reference revision and applicable BSD/MPL notices.

## Native package changes

The camera JNI functions use package-qualified exported names. Any future Android
package rename must update Kotlin packages and every `Java_com_indigo_mobileobservatory`
symbol under `app/src/main/cpp`.

## Device architecture

Camera, mount and accessory connections are independent. Keep protocol-specific
behavior behind the existing adapters and preserve the unified ViewModel/UI state.

Product and interaction decisions that must not regress (star-map follow, global
STOP vs manual pad, zero-position wording, equatorial vs alt-az, plate-solve
optics) are in `docs/DESIGN_NOTES.md`.

## Interaction priorities

Interaction quality is the next P0 product workstream. For new or changed UI,
follow `docs/INTERACTION_GUIDELINES.md`: task-based ownership, contextual controls,
predictable navigation/back behavior, shared task state, and progressive disclosure.
The first application is `docs/OBSERVING_WORKFLOW_DESIGN.md`; implementation and
acceptance remain tracked in `TODO.md`. Fix device safety, crashes, data loss, and
scientific correctness when urgent. Do not add incompatible entry points while
the interaction workstream is pending, or mark planned UX as implemented.

## UI copy

Keep user-facing labels and hints short and task-oriented. Use plain wording that
names the current state or the user action. Keep implementation details,
architecture, protocols, and design rationale out of the app UI. Avoid
parenthetical technical explanations and long small-print notes. Put implementation
detail in code comments or project documentation.

## Shared business UI

The shared Compose layer under `remote-shared/src/commonMain` is the single UI
source for Android local, Android remote and the browser build (Compose Wasm).
Implement page structure, layout, navigation, dialogs, controls, state
presentation and interaction flow in `commonMain`. Android `app`,
`remote-shared/src/androidMain` and `remote-shared/src/wasmJsMain` provide
platform state, actions, decoded content, callbacks, system integrations and
platform-only slots. Fix and extend the shared page. Do not duplicate a business
page layout or interaction workaround in an Android or Web adapter.

Shared UI must compile for the `wasmJs` target. Keep Android/JVM-only APIs out of
`commonMain` and expose platform differences through slots or `expect`/`actual`
adapters. Shared UI performs presentation only. Scientific computation stays in
Rust. The browser build does not compile Rust Wasm or run local scientific
computation.

The existing Android Compose pages are the migration baseline for every shared
business page. Move their page structure, components and interaction flow into the
shared source set, then connect platform state, actions and platform-only slots.
Do not replace an Android page with a separately designed shared approximation.
When a native page has not yet been migrated, keep that gap explicit and do not
present the approximate page as complete or add more features to it.

After changing shared UI, compile the shared Android and Wasm targets and run the
shared and app JVM tests:
`.\gradlew.bat :remote-shared:compileKotlinWasmJs :remote-shared:compileDebugKotlinAndroid :app:compileDebugKotlin`
and
`.\gradlew.bat :remote-shared:testDebugUnitTest :app:testDebugUnitTest`.

## Pre-commit and CI/CD verification

Before committing and pushing to `main`, check the affected jobs in
`.github/workflows/android-ci.yml` and `.github/workflows/wasm-web.yml` and run
the matching local checks.

- When changing shared UI, UI copy, or remote web code under `remote-shared/`
  or `scripts/remote_web/`, audit `scripts/remote_web/` for affected
  accessibility labels, button text, and mock host fixtures, build the
  production Wasm distribution (`:remote-shared:wasmJsBrowserDistribution`),
  and run the affected strict-CSP browser test scripts locally against Chrome
  (for example
  `python -B scripts/remote_web/test_observing_tools.py --chrome ...` or
  `python -B scripts/remote_web/run_strict_csp_suite.py ...`), along with
  `python -B scripts/tests/test_verify_remote_web_bundle.py` and
  `python -B scripts/tests/test_run_strict_csp_suite.py`.
- When changing Android Kotlin, resources, or UI tests, run
  `.\gradlew.bat :app:testDebugUnitTest`, and verify
  `:app:assembleDebugAndroidTest` and `:app:lintDebug` when touching Android
  tests, manifests, or lint-checked resources.
- When changing Rust crates under `app/src/main/rust/`, run
  `cargo fmt -- --check`, `cargo clippy --all-targets -- -D warnings`, and
  `cargo test` for each modified crate.
- When changing star map JavaScript files, run
  `node --test scripts/tests/star-map-position-angle.test.cjs scripts/tests/star-map-interaction.test.cjs`.

After pushing to `main`, and before publishing a GitHub Release, check
`gh run list` to confirm both `Android CI` and `Wasm Web CI` pass on the pushed
commit. If a workflow fails, inspect `gh run view <run-id> --log-failed`, fix
the failure locally, push the fix, and verify the new CI run is green.

## In-app updates

The application updates from the newest published GitHub Release. Every release
must attach `update.json` generated by `scripts/Write-UpdateManifest.ps1`; the
feed URL, manifest schema, and verification steps are in `docs/APP_UPDATE.md`.

Sequence UI is enabled in standard debug and release builds through the
`sequenceEnabled` Gradle property and the `SequenceFeature.ENABLED` flag.
Performance builds explicitly disable it to keep benchmark output stable.
