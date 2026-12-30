# Player One camera integration plan

[简体中文](../../archive/PLAYERONE_CAMERA_PLAN.md) | **English** · [Documentation](../INDEX.md)

> **Archived status.** M0–M4 implemented. On 2026-08-15, single-camera hardware checks broadly passed for image capture, extended operation, hot-plugging, powered hubs and Android versions. Dual-camera checks were deferred for lack of a second unit. The ZWO and QHY implementations were unchanged, so no additional regression run was performed for them.
>
> Status follows `TODO.md`. `[ ]` pending, `[~]` in progress, `[x]` complete, `[-]` deferred.
>
> Vendor deliverables are in `app/libs/playerOne_AndroidSdk/` (AAR, API documentation and demo ZIP). The SDK is labeled Android Phase 3 / 2026-08-05, revised version, SONAME=`libusb-1.0-po.so`, `minCompileSdk=34`.

## 1. Goal

Make Player One a **first-class camera brand** in Indigo Observatory, sharing the UI, preview pipeline, guiding and capture workflows used by ToupTek, QHYCCD and ZWO.

- Allow Player One devices as both main and guide cameras.
- Handle discovery, USB authorization, connection and recovery after disconnect through the same device picker across brands.
- Integrate exposure, gain, ROI, binning, pixel format, Sensor Mode and cooling into the existing control panel.
- **Keep one UI path.** For capabilities outside the `Camera` interface, such as cooling, follow the existing extension pattern or extract a common capability interface.

This round excludes Player One accessories such as motorized focusers and filter wheels, direct ST4 guide-port connections and RGB24 previews.

## 2. Vendor deliverables inspected

> **2026-08-07 update.** The vendor issued a revised SDK in `app/libs/playerOne_AndroidSdk/` to address both blockers in section 3. The results below are for the **revised version**. Both blockers have been resolved. The obsolete `app/libs/android-sdk/` can be removed.

| Item | Finding |
|---|---|
| AAR | `app/libs/playerOne_AndroidSdk/playerone-camera-sdk-release.aar`, 504 KB |
| Java package | `com.playeroneastronomy.camera` (19 public classes and 2 internal JNI bridges). **The revised `classes.jar` has the same SHA256 as the original. The Java API is unchanged.** |
| ABI | `arm64-v8a`, `armeabi-v7a`. The project ships arm64 only. `abiFilters` excludes v7a. |
| Bundled native libraries | `libPlayerOneCamera.so` and **`libusb-1.0-po.so`**, one copy of each per ABI |
| libusb SONAME | **`libusb-1.0-po.so`**, changed and verified on both ABIs. The `DT_NEEDED` entry in `libPlayerOneCamera.so` points to it. |
| `libPlayerOneCamera.so` dependencies | Only `libdl.so`, `liblog.so`, `libm.so`, `libc.so` and the libusb above. **The C++ runtime is linked statically.** No `libc++_shared.so` needed. |
| File descriptor binding | Official upstream `libusb_wrap_sys_device` API (libusb 1.0.23+). **No SELinux workaround required.** See 3.3. |
| minSdk | 24, satisfied by the project's 26 |
| AAR metadata | **`minCompileSdk=34`**, matching the project at the time and allowing a standard AAR dependency |
| ProGuard | AAR consumer rules retain the two native bridges. |
| Manifest | Only the `android.hardware.usb.host` feature. No Activity or Receiver. |
| USB Vendor ID | `0xA0A0` (decimal 41120). **All Player One cameras supported**, according to the vendor. |
| Maximum active devices | 16, the native registry limit |
| Demo | `PlayerOneCameraJni.zip`. `MainActivity.java` exercises all public APIs and is the most complete calling example. |

The demo also depends on `org.opencv:opencv:4.9.0` **only for its own preview demosaicing**. The SDK has no OpenCV dependency, so the app need not add one.

### Vendor responses (2026-08-07)

| Question | Response |
|---|---|
| ROI alignment | **Width divisible by 4, height divisible by 2, minimum ROI 16×16.** |
| Gain unit | **1 gain unit = 0.1 dB** (`db = gain × 0.1`, e.g. 100 → 10 dB). |
| Android 16 crash | Insufficient USB power during testing caused the crash. Testing passed with an independently powered hub. Updated documentation reports successful Phase 3 runs with multiple cameras on Galaxy Tab S7+ / Android 10 and Xiaomi 15 / Android 16. |
| `PlayerOneUsbManager` singleton | **Share one long-lived instance across the process.** One manager can enumerate, authorize and maintain both main and guide cameras. Separate devices have separate registration IDs and file descriptors. |
| Supported PIDs | All camera models. |

## 3. Blockers and native prerequisites

> **Status.** The vendor resolved both 3.1 and 3.2 in the 2026-08-07 revision. See the outcome at the end of each section. The full analysis explains the packaging requirements and serves as a reference for SDK upgrades. **Repeat the SONAME checks in 3.1 every time the vendor updates the AAR.**

### 3.1 Blocker A — critical `libusb-1.0.so` name collision, resolved

The project already bundled a 77.8 KB `libusb-1.0.so` under `app/src/main/jniLibs/arm64-v8a/` **for ZWO's `libASICamera2.so`**. The original AAR added another 101.3 KB `libusb-1.0.so`. Both had the SONAME `libusb-1.0.so`. Only one could occupy that path in the APK, and the process would load only one.

Inspection showed that these libraries are incompatible.

| Symbol | Project library | Player One library | Use |
|---|:---:|:---:|---|
| `libusb_wrap_fd` | Present | **Absent** | Referenced by `libASICamera2.so` |
| `libusb_open_device_with_vid_pid_index` | Present | **Absent** | Referenced by `libASICamera2.so` |
| `libusb_init_context` / `libusb_wrap_sys_device` / `libusb_set_option` | Absent | Present | Newer APIs in upstream 1.0.27+ |

The project bundles a **custom-patched old libusb**. It lacks `libusb_set_option` (1.0.22) and `libusb_wrap_sys_device` (1.0.23). The dependence of `libASICamera2.so` on the early NDK `libstdc++.so` also suggests a fork around 1.0.21. Player One's library is close to upstream 1.0.27. Keeping just one would crash the other brand at runtime. With Player One's library, loading ZWO's `libASICamera2.so` would fail on missing symbols. With the project's original library, Player One would lack `libusb_init_context` and other new APIs. **Never** use `packaging.jniLibs.pickFirsts` to hide the collision. That turns a build error into a device crash.

#### The ZWO libusb is frozen. Never upgrade or replace it

`app/src/main/jniLibs/arm64-v8a/libusb-1.0.so` is a **custom build privately supplied by another community member**. It addresses SELinux restrictions on Android 10+. Older libusb versions used `opendir("/sys/bus/usb/devices")` and `open("/dev/bus/usb/BBB/DDD")` to access devices. SELinux blocks these in the app domain, including for the libusb bundled in the official ZWO demo. The fork added the private `libusb_wrap_fd` API for this purpose, corresponding to the later upstream `libusb_wrap_sys_device` in 1.0.23.

**ZWO confirmed that it will no longer update the Android SDK**, citing commercial reasons.

- No official fix or new `libASICamera2.so` is expected.
- The project has no maintainable source for this `.so`.
- An incidental upgrade to upstream libusb would immediately break ZWO support with no repair path.

**This file is frozen. Every solution must leave it intact.** Document this beside `jniLibs` and in `AGENTS.md`. Explicitly prohibit upgrading, replacing or rebuilding the library to prevent well-intentioned changes by future maintainers or AI agents.

#### QHY already demonstrated successful isolation

The APK had long included **two** coexisting libusb libraries. ELF metadata for the three versions at the time of the conflict showed why.

| Source | Filename | **SONAME** | libusb generation | Dependents |
|---|---|---|---|---|
| ZWO | `libusb-1.0.so` | `libusb-1.0.so` | ~1.0.21 fork with private `libusb_wrap_fd` | `libASICamera2.so`, `libzwo_camera.so` |
| QHY | `libusb1.0.so` | **`libusb1.0.so`** | 1.0.27 generation with `libusb_wrap_sys_device` | `libqhyccd_jni.so` |
| Player One | `libusb-1.0.so` | `libusb-1.0.so` | 1.0.27 generation | `libPlayerOneCamera.so` |

The QHY SONAME is `libusb1.0.so`, one hyphen shorter than ZWO's. Inspection confirmed the `DT_NEEDED` entry in `libqhyccd_jni.so` points to `libusb1.0.so`. **Both libusb libraries load independently in the same process, maintain separate contexts and have coexisted in production for a long time.**

This supported A2, changing the SONAME for Player One's libusb, as a **proven pattern** in this project. QHY and Player One use the same generation of libusb, both receiving file descriptors through upstream `libusb_wrap_sys_device`. QHY had already demonstrated the approach. The conflict arose because Player One happened to use ZWO's SONAME.

> **Separate finding requiring confirmation.** None of the three libraries exports `libusb_set_android_fd` from `patches/libusb-android-fd.patch`. Nor does `CMakeLists.txt` reference the `app/src/main/cpp/libusb` submodule. The `dlsym(RTLD_DEFAULT, "libusb_set_android_fd")` call at `usb_helper_jni.cpp:552` therefore always takes the “not available” path. The patch had no observable effect on the APK. ZWO depended on the fork's `libusb_wrap_fd`, PLT hooks and a synthetic sysfs. Check separately whether this is legacy code. At the time, `AGENTS.md` and item 15 in `TODO.md` still described the patch as in use.

The original options were as follows.

| Option | Approach | Assessment |
|---|---|---|
| **A1 (preferred vendor request)** | Ask Player One to rebuild libusb with SONAME `libusb-1.0-poa.so`, retaining dynamic linking. A second option was static linking into `libPlayerOneCamera.so`. | Solves the issue at its source without local work on each AAR update. **Prefer a different SONAME over static linking.** The plan identified relinking obligations from statically linking LGPL-2.1 libusb into a proprietary `.so`. A distinct SONAME achieves the same isolation without those additional obligations. |
| **A2 (possible locally)** | Unpack the AAR, change the libusb SONAME to `libusb-1.0-poa.so` with `patchelf`, update `DT_NEEDED` in `libPlayerOneCamera.so` accordingly and put the results in `jniLibs/`. | Independent of vendor timing and **equivalent to QHY's existing isolation**. Requires a repeatable script and build verification. |
| A3 | Share one upstream 1.0.27 libusb by adding shims for `libusb_wrap_fd` and `libusb_open_device_with_vid_pid_index`. | **Rejected.** Saving about 180 KB in the APK looked attractive, but ZWO no longer updates its SDK. The 2017 `libASICamera2.so` binary is a black box. With no repair path for incompatibilities, risking irreplaceable ZWO support for a few hundred KB made little sense. |

#### Outcome — vendor adopted A1 and verification passed

The vendor chose **`libusb-1.0-po.so`** in the revised build. The name agreed on WeChat differs slightly from the earlier proposal of `libusb-1.0-poa.so`. It provides the same isolation. Both ABIs passed inspection.

```
[arm64-v8a]   libusb-1.0-po.so       SONAME : libusb-1.0-po.so
[arm64-v8a]   libPlayerOneCamera.so  NEEDED : libusb-1.0-po.so
[armeabi-v7a] libusb-1.0-po.so       SONAME : libusb-1.0-po.so
[armeabi-v7a] libPlayerOneCamera.so  NEEDED : libusb-1.0-po.so
```

The ELF `DT_SONAME` and `DT_NEEDED` entries changed along with the filename. The result coexists with ZWO's `libusb-1.0.so` and QHY's `libusb1.0.so`. **A2 (local patchelf) and A3 are obsolete. No local script is needed.**

### 3.2 Blocker B — `minCompileSdk=36` incompatible with the build toolchain, resolved

The AAR metadata originally required `compileSdk ≥ 36`. The project then used `compileSdk = 34`, AGP `8.2.2` and Kotlin `1.9.22`. A direct `implementation(files(...aar))` dependency failed during configuration.

| Option | Approach | Assessment |
|---|---|---|
| B1 | Upgrade AGP to 8.9+, Gradle and compileSdk to 36. | Affects the Compose compiler, Kotlin version and all dependencies. The regression scope was too broad for adding one camera. |
| **B2 (vendor request)** | Ask the vendor to rebuild the AAR with `compileSdk 34`. | With a 34 KB classes.jar and minSdk 24, use of API 36 features seemed unlikely. The vendor could make a one-line change. |
| **B3 (preferred local option)** | **Use unpacked components.** Put `classes.jar` in `app/libs/`, the `.so` files in `app/src/main/jniLibs/arm64-v8a/` and manually merge consumer rules into `proguard-rules.pro`. The manifest already declared usb.host. | Avoided the aar-metadata check and **combined naturally with A2's renaming step** without upgrading the toolchain. |

#### Outcome — vendor adopted B2 and verification passed

The revised AAR's `aar-metadata.properties` now specifies `minCompileSdk=34`, matching the project at that point. **B1 (toolchain upgrade) and B3 (unpacking) are obsolete.** Use the standard AAR dependency directly.

```kotlin
implementation(files("libs/playerOne_AndroidSdk/playerone-camera-sdk-release.aar"))
```

No `scripts/Unpack-PlayerOneSdk.ps1`, AGP / Gradle / compileSdk changes or manual transfer of ProGuard rules are needed. The AAR consumer rules apply automatically.

### 3.3 Player One requires no SELinux workaround

For ZWO and industrial cameras on modern Android, the project has extensive compatibility code in `app/src/main/cpp/usb_helper_jni.cpp`.

- **Synthetic usbfs.** A `cacheDir/fake_usb/BBB/DDD` symlink points to `/proc/self/fd/N`.
- **Synthetic sysfs.** The helper creates `busnum`, `devnum`, `speed` and `bNumInterfaces` in `cacheDir/fake_sysfs/<bus>-<dev>/`. It writes actual USB descriptors read from the file descriptor to a `descriptors` file for libusb's sysfs scanner.
- **PLT/GOT hooks.** Existing hooks in `libusb-1.0.so`, `libASICamera2.so` and industrial libraries such as `libMvUsb3vTL.so` cover eight functions, `open`/`opendir`/`stat`/`access`/`readdir`/`fstat`/`fopen`/`popen`. They redirect `/dev/bus/usb/...` and `/sys/bus/usb/devices/...` access to the synthetic directories and registered descriptors.
- **`libusb_set_android_fd` detection.** `dlsym(RTLD_DEFAULT, ...)` checks for `patches/libusb-android-fd.patch` in the loaded libusb and uses the function directly if available.

The historical ZWO path therefore has three fallback mechanisms, the fork's `libusb_wrap_fd`, the patch's `libusb_set_android_fd`, and PLT hooks plus synthetic sysfs. It was unclear which were active.

**Player One needs none of this machinery.** Inspection showed that `libPlayerOneCamera.so` references `libusb_init`, `libusb_set_option` and `libusb_wrap_sys_device`. Upstream libusb 1.0.23 introduced `libusb_wrap_sys_device` for Android. The Java layer obtains a file descriptor through `UsbManager.openDevice()` and hands it directly to libusb, avoiding usbfs paths and sysfs scanning. This matches the `PlayerOneUsbManager` documentation's description of opening a `UsbDeviceConnection` and binding its descriptor to a native registration.

Three points matter for integration.

1. **Keep Player One out of `UsbHelper`.** It needs neither `registerUsbFd` nor `installZwoHooks` nor synthetic sysfs. The SDK manages its file descriptor. Its documentation explicitly prohibits closing or duplicating that descriptor yourself.
2. **The new name isolates the library from existing hooks.** `hook_plt` matches library names using `strstr(dlpi_name, lib_name)`. The string `"libusb-1.0.so"` does not occur in `"libusb-1.0-po.so"`. The character after `libusb-1.0` is `.` in one and `-` in the other. This keeps ZWO hooks away from Player One's libusb. Sharing a single library under one name would affect all of Player One's file access, another reason to reject A3. QHY's `libusb1.0.so` also falls outside the hook name list and has remained unaffected.
3. **Watch the shared global file descriptor table.** In `usb_helper_jni.cpp`, `g_usb_fds` has a limit of `MAX_FDS = 4`, and `nativeClearUsbFds()` clears it all at once. Player One does not register here and uses no slots. M4 still needs to check cleanup timing across cameras. See the risk table.

## 4. Architecture

### 4.1 The SDK host must be a process-wide singleton

`CameraViewModel` creates **two** instances of `DahengCameraManager`, `main` and `guide`. Meanwhile, `PlayerOneUsbManager` does the following.

- Registers its own USB permission and detach broadcast listeners.
- Holds the `UsbDeviceConnection` and binds its file descriptor to the native registry.
- Uses a **process-wide** native registry that returns error 15 (`ACCESS_DENIED`) if asked to replace the descriptor for the same registration with another one.

The vendor explicitly confirmed the following arrangement. *A single process should share one long-lived `PlayerOneUsbManager`. Do not create separate instances per camera, Activity or Fragment. One manager can enumerate, authorize and maintain main and guide cameras simultaneously. Different USB devices have different registration IDs and file descriptors. Multiple managers operating on the same device obtain the same registration ID but may try to bind different descriptors. One manager closing could also unregister a global registration still in use by another.*

The two managers must therefore **never** create separate `PlayerOneUsbManager` instances. Add a process-wide singleton.

```
object PlayerOneSdkHost {
    fun ensureStarted(context: Context)      // application context, idempotent
    fun refreshDevices(): List<UsbCameraDevice>
    fun requestPermission(device, onResult: (Boolean) -> Unit)
    fun cameras(): List<CameraProperties>    // PlayerOneCameraSdk.getCameraCount/getCameraProperties
    fun claim(cameraId: Int): Boolean        // exclusive access for either main or guide
    fun release(cameraId: Int)
}
```

The other three brands had no equivalent to `claim/release`. The global Player One SDK hands out camera handles centrally. The two managers cannot rely on independent enumeration to prevent opening the same device for both roles. Enforce exclusivity explicitly.

### 4.2 Integration with existing managers

| Location | Change |
|---|---|
| `DahengCameraManager.kt:25` | Add `PLAYERONE` to `CameraBrand`. |
| `DahengCameraManager.kt:52-57` | Add `PLAYERONE_VENDOR_ID = 0xA0A0`. |
| `usbReceiver` (around lines 86–130) | Include Player One in attach/detach VID checks. **Do not tear down native state on detach.** The SDK coordinates cleanup through its own detach broadcast. Clear only UI state and `activeCamera`. |
| `enumerateDevices()` (around lines 244–352) | Add a branch calling `PlayerOneSdkHost.refreshDevices()` and map results to `DeviceEntry`. **Unauthorized devices also appear in the list**, as for existing brands. |
| `openCamera()` / `openCameraBySn()` (around lines 398–447) | Add a branch through `PlayerOneSdkHost.requestPermission()`. The callback **may be synchronous** when permission is already granted. Support both timings. |
| `app/src/main/res/xml/usb_device_filter.xml` | Add `<usb-device vendor-id="41120" />`. |

For `DeviceEntry.serialNumber`, use `CameraProperties.getSerialNumber()`. **Never** use `deviceName`, Android device ID or `registrationId`. The SDK documentation limits their validity to the current attachment session. They cannot provide persistent identity for `openCameraBySn`.

### 4.3 Mapping the `Camera` interface

Add `app/src/main/java/com/indigo/mobileobservatory/camera/playerone/PlayerOneCamera.kt`. Its class name collides with `com.playeroneastronomy.camera.PlayerOneCamera` in the SDK. Alias the import, e.g. `import com.playeroneastronomy.camera.PlayerOneCamera as PoaCamera`.

| `Camera` member | Player One implementation | Notes |
|---|---|---|
| `isOpen` / `isCapturing` | Maintain a `MutableStateFlow` with `getState()` as a fallback check. | |
| `cameraInfo` | `CameraProperties` fields `cameraModelName`, `serialNumber`, `maxWidth/maxHeight`, `bitDepth`, `sensorModelName`, `pixelSizeMicrometers` | Direct mapping without inference from `SENSOR_LOOKUP`. |
| `exposureRange` / `hwExposureMaxUs` | Min/max from `getConfigAttributes(PoaConfig.EXPOSURE)` (INTEGER in μs) | |
| `gainRange` / `setGain` | `PoaConfig.GAIN` (INTEGER) | Vendor confirmed **1 gain unit = 0.1 dB**. The project used `Float` dB, with `db = gain × 0.1` and `gain = round(db × 10)`. |
| `setExposureTime(us)` | `setConfig(EXPOSURE, ConfigValue.ofInteger(us), auto=false)` | |
| `currentPixelFormat` / `supportedPixelFormats` | `PoaImageFormat` ↔ `PixelFormat`, see 4.4 | |
| `currentRoi` / `setRoi` / `resetRoi` | `setImageStartPosition(x,y)` + `setImageSize(w,h)` | Vendor confirmed **width divisible by 4, height divisible by 2, minimum ROI 16×16**. Set `roiMinWidth = roiMinHeight = 16` and round down to alignment in `setRoi`. |
| `cropInfo` | Derive from ROI and `getImageBin()`. | |
| `setReadoutMode` | Initially fix at `NORMAL`. Later map Sensor Mode and HCG configuration. | |
| `longExposureEnabled` | Use the hardware exposure limit. A software long-exposure path is unlikely to be needed. Check the measured `EXPOSURE` maximum. | |
| `startCapture` / `stopCapture` | Continuous exposure via `startExposure(false)` with a dedicated polling thread | See 4.5. |
| `recycleBuffer` | Reuse the existing `ByteArray` pool. | See 4.5. |

### 4.4 Pixel format mapping

Player One supplies only 4 formats. Use `CameraProperties.getBayerPattern()` to map them to the project's more specific enumeration.

| `PoaImageFormat` | Bayer pattern | Project `PixelFormat` |
|---|---|---|
| `RAW8` | RG / BG / GR / GB | `BAYER_RG8` / `BAYER_BG8` / `BAYER_GR8` / `BAYER_GB8` |
| `RAW8` | MONO | `MONO8` |
| `RAW16` | RG / BG / GR / GB | `BAYER_RG16` / … |
| `RAW16` | MONO | `MONO16` |
| `MONO8` | — | `MONO8` (grayscale on color cameras) |
| `RGB24` | — | **No equivalent.** The project has only 16-bit-per-channel `RGB48`. Omit from the initial version. |

Derive `supportedPixelFormats` by filtering `CameraProperties.getImageFormats()`. Do not hard-code the list.

### 4.5 Capture thread and buffers

The SDK has no frame callback. It supports polling with `isImageReady()` and `getImageData(DirectByteBuffer, timeoutMs)`. Reuse the structure used for QHY and ZWO.

- Start a dedicated high-priority `"PlayerOneCapture"` thread. After `startExposure(false)`, loop over `isImageReady()`. On false, `sleep(1~10ms)`. On true, fetch the image.
- **Use `ByteBuffer.allocateDirect()`.** A heap buffer throws `IllegalArgumentException`. Insufficient capacity returns `SIZE_LESS`. As the documentation suggests, **rotate through 2–3 reusable direct buffers**. Never allocate on each frame.
- The project's `FrameData` uses `ByteArray`, requiring one direct buffer → `ByteArray` copy. This is the only extra overhead from integration. Use the existing `recycleBuffer` pool to amortize allocations. Consider adding a direct buffer path to `FrameData` only if measurements show a frame rate limit.
- After `onFrame`, immediately submit to `PreviewPipeline.submit()`. Never block the producer. Drop older frames to keep the newest.
- Run SDK calls including `open`/`initialize`/`getImageData` off the main thread. Initiate `refreshDevices` and permission requests from the main thread.

### 4.6 Cooling

Player One cooling uses configuration items such as `PoaConfig.COOLER` (BOOLEAN), with capability declared by `CameraProperties.hasCooler()`. The project's cooling UI at the time depended on a concrete type via `cam as? ToupcamCamera`. For a second brand of cooled camera, extract a capability interface such as `CoolingCapable` and use it in `CameraViewModel.bindCoolingFlows`. Schedule this cleanup for M4.

## 5. Implementation plan

### 5.0 Overview and dependencies

| Phase | Deliverable | Offline development | Hardware needed |
|---|---|:---:|:---:|
| M0 SDK integration | Successful build and single-frame diagnostic | Partial | **Yes** |
| M1 Enumeration, authorization and connection | Listed device connects | Entire implementation | **Yes**, for acceptance |
| M2 Capture and preview | Working preview | Entire implementation | **Yes**, for acceptance |
| M3 Parameter panel | ROI, binning, format, Sensor Mode | Entire implementation | **Yes**, for acceptance |
| M4 Cooling and dual cameras | Cooling capability abstraction plus simultaneous main/guide cameras | Entire implementation | **Yes**, two cameras |
| M5 Stability | Extended runs and exceptional conditions | No | **Yes** |

**Development can proceed without a camera.** M1–M4 can be implemented entirely offline, with unit tests for pixel mapping, ROI alignment and gain conversions. Only acceptance requires hardware. The plan recommended completing M2 before a combined hardware test to reduce repeated reconnections.

### M0 — SDK integration and smoke test `[x]`

> With both blockers resolved by the vendor, this step shrank from writing unpacking and patchelf scripts to adding one dependency.

- [x] Remove the obsolete `app/libs/android-sdk/` directory.
- [x] Add `implementation(files("libs/playerOne_AndroidSdk/playerone-camera-sdk-release.aar"))` in `app/build.gradle.kts`.
- [x] Add VID 41120 to `usb_device_filter.xml`.
- [x] Document the freeze in `app/src/main/jniLibs/README.md` including the origin of ZWO's `libusb-1.0.so`, its private `libusb_wrap_fd` API, end of vendor updates and prohibition on upgrading. Add the same requirement to `AGENTS.md`.
- [x] Verify the build. `:app:assembleDebug` passed and all three libusb versions coexist in the APK (`libusb-1.0.so` / `libusb1.0.so` / `libusb-1.0-po.so`).
- [x] Get a frame or preview on real hardware through a temporary or production connection path. Basic test passed on 2026-08-15.

**Acceptance.** Plug in a Player One camera → grant permission → get an image. The ZWO and QHY paths were unchanged and received no additional regression run.

### M1 — enumeration, authorization and connection `[x]`

**Added** `camera/playerone/PlayerOneSdkHost.kt` and `PlayerOneClaimRegistry.kt`.

- Process-wide singleton holding one `PlayerOneUsbManager` with application context and idempotent `ensureStarted()`.
- Wrappers for `refreshDevices()`, `requestPermission()` and `enumerate()` with serial numbers in device properties.
- Both synchronous and asynchronous permission callbacks.
- Mutual exclusion for `claim/release` through `PlayerOneClaimRegistry`.
- No exposed `close()`. The manager lasts for the process lifetime.

**Changed** `camera/DahengCameraManager.kt` to handle `CameraBrand.PLAYERONE`, VID, usbReceiver, enumerate and openCamera/openCameraBySn. Detach clears UI state only.

### M2 — capture and preview `[x]`

**Added** `camera/playerone/PoaMapping.kt` and `PlayerOneCamera.kt` for capture threading, direct buffer rotation, exposure, gain and pixel format.

### M3 — full parameter panel `[x]`

- [x] `setRoi` + `alignRoi`, `resetRoi`, `roiMinWidth/Height = 16`
- [x] Binning (`setBin` / `getSupportedBins`) with image size readback after changes
- [x] Pixel formats mapped from `getImageFormats()` with RGB24 excluded
- [x] Sensor Mode → `ReadoutMode` using name heuristics, applying `getGainsAndOffsets` presets on change
- [x] Error classification via `PoaException.getError()`

> At the time there was no separate Gain/Offset preset UI. Readout mode changes applied presets automatically. The binning API was ready without a dedicated control.

### M4 — cooling and simultaneous guiding `[x]`

- [x] `camera/CoolingCapable.kt` with `CoolingInfo` / `TempHistoryPoint`
- [x] `ToupcamCamera` implements the interface. `CameraViewModel.bindCoolingFlows` now uses `as? CoolingCapable`.
- [x] `PlayerOneCamera` uses `COOLER` / `TARGET_TEMPERATURE` / `TEMPERATURE` / `COOLER_POWER` when `hasCooler()` is true.
- [-] Hardware verification of `claim/release` with two Player One cameras as main and guide. Code is present. Deferred for lack of a second camera.

### M5 — stability and extended runs `[x]`

- [x] Continuous acquisition with one camera was broadly stable on 2026-08-15.
- [x] Hot-plugging during capture, repeated unplugging/plugging and reconnection
- [ ] Memory curve over about two hours (RSS / profiler). No record retained. Field runs showed no progressive slowdown or crash.
- [x] Android versions showed no major issues.
- [x] Both direct USB and powered hub connections generally worked.

**Acceptance.** Single-camera stability passed in field use. See M4 for dual cameras. Lack of a quantitative memory leak curve was not treated as a release blocker.

## 6. Tests

Run pure JVM tests in the existing `app/src/test/` style, without native code. `PoaMapping.kt` deliberately uses pure functions without Android dependencies so the first three checks can run without a camera or Android device.

- `PoaMapping.toPixelFormat` covers the full `PoaImageFormat` × `PoaBayerPattern` mapping.
- `PoaMapping.alignRoi` checks width alignment to 4, height alignment to 2, the 16×16 minimum and out-of-bounds clipping.
- `PoaMapping.gainToDb` / `dbToGain` verify round trips and rounding.
- `PlayerOneSdkHost.claim/release` verifies mutual exclusion with an injected fake manager.

Hardware checklist, run manually at M0 and M5.

- [x] One Player One camera, authorization → connection → preview (basic test on 2026-08-15)
- [ ] Dual Player One cameras, main + guide (deferred for lack of a second camera)
- [x] ~~Additional ZWO / QHY regression~~ skipped because neither the implementation nor JNI changed
- [ ] ToupTek cooling UI (a brief check after extracting `CoolingCapable`, nonblocking)
- [ ] Connect Player One and another brand simultaneously in main and guide roles

## 7. Vendor correspondence

See the [SDK vendor request (Chinese)](../../archive/PLAYERONE_SDK_VENDOR_REQUEST.md) and the vendor's itemized reply in `app/libs/playerOne_AndroidSdk/PLAYERONE_SDK_VENDOR_REPLY.md`. Section 2 incorporates the key answers. Both blockers were resolved.

Questions left open for implementation follow-up were the following.

1. Recommended `getImageData` timeout in continuous capture and expected growth of `getDroppedImageCount`. Start with measured values and settle this at M2.
2. Recommended use of `OFFSET` and gain presets (`getGainsAndOffsets`).
3. How Sensor Mode maps to the project's readout modes (Normal / HCG / HDR / Low noise). Recheck at M3.
4. Plans for an Android SDK for motorized focusers and filter wheels, outside this round's scope.

## 8. Risks

| Risk | Impact | Mitigation |
|---|---|---|
| A future AAR reverts to SONAME `libusb-1.0.so`. | **ZWO cameras crash on actual devices** with no build warning. | Repeat the SONAME checks in 3.1 on every SDK upgrade. Require ZWO hardware regression at M0. Never mask the collision with `pickFirsts`. |
| A maintainer casually upgrades ZWO's libusb. | ZWO support breaks irreparably because the vendor stopped updates and the source is unavailable. | Explicit freeze in the jniLibs note and `AGENTS.md` (M0). |
| The global descriptor table (`MAX_FDS=4`) in `usb_helper_jni.cpp` is cleared all at once by `nativeClearUsbFds()`. | Cleanup ordering can disrupt other connected camera brands. | Player One stays out of this table. Verify cleanup ordering in M4 multi-camera checks. |
| Extra direct buffer → `ByteArray` copy affects frame rate. | High-resolution preview drops frames. | Measure at M2. Add a direct buffer path to `FrameData` if needed. |
| Main and guide attempt to claim the same camera. | Connection failure or inconsistent state | Mutual exclusion in `PlayerOneSdkHost.claim/release` |
| Insufficient USB power | Mid-session disconnects and failed exposures **resemble SDK defects**. This caused the vendor's initial Android 16 crash report. | Emphasize independently powered USB hubs in testing and user documentation. Rule out power first when troubleshooting disconnects. |
| Only arm64-v8a is built. | 32-bit devices lack Player One support. | Consistent with the project's arm64-v8a-only abiFilters. No extra work. |

## 9. Appendix — model names from the SDK binary

Neither the demo nor the API documentation included a supported VID/PID list. Inspection confirmed where the decision is made. `PlayerOneUsbManager` performs **no Java-side allowlist filtering**. It passes `vendorId` and `productId` directly to `NativeUsbBridge.register(String, int, int)`. Native code determines support and returns `POA_ERROR_INVALID_ARGUMENT = 4` for unsupported devices. The PID values appear as instruction immediates in `libPlayerOneCamera.so`, without a directly readable data table.

The `.rodata` section of `libPlayerOneCamera.so` does contain 39 complete model name strings.

```
Apollo-C / Apollo-M / Apollo-M MINI / Apollo-M MAX / Apollo-M MAX PRO
Apollo 428M MAX / Apollo 428M MAX PRO
Ares-C PRO / Ares-M PRO
Artemis-C PRO / Artemis-M PRO
Ceres-C / Ceres-M / Ceres 462M
Mars-C / Mars-M / Mars-C II / Mars-M II / Mars 662M
Neptune-C / Neptune-M / Neptune-C II / Neptune 664C / Neptune 678C / Neptune 678M
Poseidon-C PRO / Poseidon-M PRO
Saturn-C SQR / Saturn-M SQR
Sedna-C / Sedna-M
Uranus-C / Uranus-M / Uranus-C PRO / Uranus-M PRO
Xena-M / Xena 585M
Zeus 455C PRO / Zeus 455M PRO
```

A consecutive PID range `0x5850`–`0x5855` also appeared in the instruction stream. Since `0x5850` is known to be Uranus-C, this may correspond to the Uranus series. No reliable complete mapping was recovered, but **the integration does not require one**.

- Filter devices by VID `0xA0A0`, consistent with the other three brands.
- `refreshDevices()` returns only devices recognized by the SDK and automatically ignores unsupported PIDs.
- After connection, obtain the model name directly from `CameraProperties.getCameraModelName()`. No local mapping table is needed.

A model ↔ PID table would help only with low-priority content such as displaying compatible models before connection. The 39 names above are enough for compatibility notes, though some may be internal or unreleased models.

## 10. References

- Vendor API documentation · `app/libs/playerOne_AndroidSdk/PLAYERONE_CAMERA_SDK_API.html`
- Demo project · `app/libs/playerOne_AndroidSdk/PlayerOneCameraJni.zip`
- Project camera interface · `app/src/main/java/com/indigo/mobileobservatory/camera/Camera.kt`
- Implementation · `camera/playerone/PlayerOneCamera.kt`, `PlayerOneSdkHost.kt`, `PoaMapping.kt`
- Similar polling-based capture implementations · `camera/qhyccd/QhyCamera.kt`, `camera/zwo/ZwoAsiCamera.kt`
