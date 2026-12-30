# Remote observing design and roadmap

[简体中文](../REMOTE_OBSERVATORY_ROADMAP.md) | **English** · [Documentation](INDEX.md)

> **Design baseline, 2026-12-17.** This document preserves the product goals, interaction rules, phase dependencies, and field acceptance methods. For the current architecture, shared entry points, and platform limits, see [remote client architecture](remote-client/README.md) and the [remote observing implementation](REMOTE_OBSERVATORY.md). The [task list](TODO.md) tracks implementation.

Local Android, remote Android, and the web client share Compose pages in `remote-shared`. The Host manages devices, exclusive control, tasks, files, and Rust computation. Web does not compile Rust to Wasm or offer platform slots for local editing or post stacking. See [platform and permission boundaries](remote-client/README.md#platform-and-permission-boundaries).

**The observer can take the client away from the telescope while the Host images independently all night.** Secure a spare Android phone to the tube or a bracket. It connects directly to the equipment and stores the originals. Operate it from a second phone, tablet, or computer on the local network. The entire session can run without internet access. Android observers can use the native Indigo Observatory interface. iOS observers need only a browser. Visitors scan a code to see the images approved for public viewing.

## 1. Scenarios and acceptance goals

| Scenario | What the user does | Success criteria |
|---|---|---|
| Single-device observing | Connect equipment directly to an Android phone. | Keep all existing local controls available. Start remote service only when needed. |
| Setup at the telescope | Use the client for test shots, polar alignment, target selection, centering, and focusing. | See the latest error while adjusting mount knobs without touching the Host fixed to the tube. |
| Overnight imaging | Start guiding and a sequence from an iPhone, lock the screen and leave, then take over later from a tablet. | The Host continues taking and saving images. The new controller sees actual progress on the same task. |
| Advanced observing | Connect to the Host from Indigo Observatory on Android. | Use the familiar Star map, Capture, Media, Equipment, and Tools workspaces with the capabilities the Host provides. |
| Sidewalk electronically assisted astronomy (EAA) | Visitors join the local network and scan the viewing code. | The browser opens the live stack and offline educational content directly. Visitors cannot control equipment. |

A low-cost setup can start with a used Android phone costing about CNY 500. Check USB Host support with simultaneous charging, sustained cooling, free storage, available memory, and vendor restrictions on background work. This phone budget excludes the powered hub, power supply, cables, and astronomy equipment.

### 1.1 Implementation and limits of acceptance

| Phase | Implementation | Field acceptance boundaries |
|---|---|---|
| P0 | Foreground service, renewable wake lock, screen-off preview and stacking, power and thermal monitoring, and Samsung One UI background compatibility. | 6–8 hours with the screen off, actual USB load and power, and background behavior across vendors. |
| P1 | LAN, Android offline hotspot, two QR code types, control ownership, status polling, reconnection retries, and five shared workspaces. | Live images from actual equipment, long-term reconnection, hotspot compatibility, public data isolation, and concurrency. |
| P2 | Shared capture, guiding, sequence, equipment, media, map, target library, solving, polar alignment, solar, and Push-to pages. Host computations, rate and read-only gates, FITS sequence directories and batch operations, inline site and time panel, pausing phone follow on stale samples, and offline simple sequence drafts. | Complete remote imaging, loss-of-contact protection, real control handover, weak networks, and real equipment. |
| P3 | Shared Compose Wasm for web, 15 Chromium groups under strict CSP, Playwright WebKit 26.0 smoke, Wasm CI and bundle hash checks, browser map preferences in `localStorage`, Android remote media import, and Host power and storage warnings. | Strict CSP Chromium passed 15/15 and WebKit smoke 2/2. Windows WebKit is approximate. Safari 18.2+ on real iPhones and iPads, software keyboards, touch, weak networks, and large files still need field checks. |
| P4 | Separate public `/live` broadcast, isolated `indigo_live` sessions, 20 active viewers, 15-second activity window, 30-minute retention, 256 records, `main`/`stack`/`compare` sources, allowlisted state, full screen, red light, permitted preview saves, Host broadcast settings, code rotation, and a 20-viewer load script. | Historical Final10 at commit 21bb802e on a physical S22 passed 27 Live end-to-end checks with 0 failures, covering 20 concurrent viewers, code rotation, pause/resume, stop, and cleanup. This run did not repeat those tests. Sustained load and thermal throttling with real equipment still need field acceptance. |

The tested revision was `HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`. Review `cr-20261221-150216-b1214b` finished round three with `completed` and `findings=[]`. The build reported `BUILD SUCCESSFUL in 9m 31s`. JVM tests passed for `remote-shared` and `app`. Production Wasm `49f8c4114284a83ae13a.wasm` was 12,298,361 bytes with SHA-256 `14ca74bbc330461590586f4c805036b022aaa2b8e447417d3b114f1ca8d2eb6e`. The final signed Release APK was 60,589,928 bytes with SHA-256 `da6878266a790a39077513d8460a246033e6206c113fbd7ea1f739d7a05a26a8`. Strict CSP Chromium passed 15/15 (`out/parity/mergeHorizon2-strict-csp.log`, including `live_public` resuming after more than 15 seconds hidden). Playwright WebKit 26.0 smoke passed 2/2 (`out/parity/mergeHorizon-webkit-smoke.log`). S22 release installation and browser remote control passed (`out/parity/s22-final-browser.log` and `out/parity/s22-final-scan.log`). The Android emulator passed Extra 76/76, Star 15/15, Rest 117/117, and Push 31/31. All 238 unique cases passed across 239 executions with 0 failures, 0 skips, and 0 negative status codes (`out/parity/mergeFinalHorizon-emulator-final-summary.txt`). Node `remote-legacy-frame-demand` passed.

See the [validation record](remote-client/05-validation.md). The web wireframes below preserve early product sketches. Today the browser and remote Android share pages and five-workspace navigation.

## 2. One Host, two controller types, one viewer interface

```mermaid
flowchart LR
    A["Indigo Observatory Android app"] -->|Control and status| H["Android Host"]
    W["Web controller · iOS / tablet / computer"] -->|Control and status| H
    H -->|Public images and descriptions| V["Web Live · multiple read-only viewers"]
    H --> C["Main and guide cameras"]
    H --> M["Mount, focuser, and filter wheel"]
    H --> T["Observing tasks, scientific computation, and local storage"]
```

| Target capability | Native Android client | Web controller | Web Live viewer |
|---|---|---|---|
| Connect | Scan or connect manually inside Indigo Observatory. | Scan and open in a browser. No installation. | Scan and open in a browser. No installation. |
| Main view and live stack | Preview, control, and advanced adjustments. | Shared preview and control pages. | Single frame or stacked image published by the Host. |
| Camera, cooling, filters, focus | Full device configuration. | Shared pages through Host APIs. No local Rust. | None. |
| Polar alignment, plate solving, centering | Full workflows and diagnostics. | Shared pages. Host samples and solves. | None. |
| Guiding | Calibration, control, plots, and advanced settings. | Shared pages. Host runs the control loop and statistics. | Hidden by default. |
| Map and targets | Full map, shared target library, and local catalog. | Same-origin iframe map and shared library. No local orientation sensor, online survey, or cache. | Public target or image description. |
| Capture sequences | Full editor. | Shared editor. Host executes the sequence. | Total exposure if published. |
| Media, files, post-processing | Library, batch actions, advanced processing, and editing. | Preview, playback, download, and upload. No local editing, post-stacking, or batch archiving slots. | Optional public preview. |
| Equipment and diagnostics | Devices, optics, and full diagnostics. | Shared equipment and settings pages enabled according to Host state and control ownership. | None. |

Web reuses the same observing pages, Host computations, and control ownership rules. Hide or limit unavailable features according to platform capabilities. These include local Rust Wasm, orientation sensors, online surveys, image caching, editing, post stacking, batch archiving, and the system file picker.

### 2.1 LAN and pairing

The hotspot provider, Host, and current controller are independent roles.

| Network | Setup | Field considerations |
|---|---|---|
| Existing Wi-Fi or portable router | Connect the Host and all clients to the same network with peer connectivity. | Suitable for fixed observatories and group events. Check guest isolation and connection limits. |
| Offline hotspot on the Host | Host creates an Android LocalOnlyHotspot. Clients join and scan. | Suitable for independent field use. Test battery cost, automatic shutdown, and maximum connected devices. |
| Hotspot on a client | The Host and other clients join this hotspot. Its provider can also control the Host. | Test access from the hotspot provider and other clients separately. Remote access stops if the provider leaves or disables the hotspot. |

1. Set up the network first. The Host then displays its reachable address, control code, and viewing code. Give separate instructions for joining the network and opening the page. Give the control code only to operators.
2. On Android the device status strip can offer local observing, connection to a Host, or hosting on this device. The connection page offers recent Hosts, scanning, and manual entry. Recheck identity and control even for a remembered address.
3. The Host serves web pages, fonts, icons, and essential offline assets. If clients cannot connect, suggest checking hotspot isolation or changing networks. Keep manual address entry available.
4. Redisplay the address after a network change. If the previous address expires, prompt users to scan again. The Host continues work it can execute independently. Clients must synchronize after reconnecting before taking action.

### 2.2 Shared observing session

```mermaid
flowchart TD
    UI["Existing Indigo Observatory Android UI"] --> S["Observing session"]
    S --> L["Local session"]
    L --> D["Local devices and tasks"]
    S --> R["Remote session"]
    R --> P["LAN protocol"]
    B["Web controller"] --> P
    P --> H["Host task management and device adapters"]
    H --> F["Originals, plate solutions, guiding and sequence records"]
```

- **Host execution.** Devices connect independently and share device state and capture ownership. Exposure, plate solving, polar measurement, guiding, stacking, autofocus, sequences, and writing originals run on the Host. Reuse existing adapters, solvers, and Rust computation modules.
- **Client interaction.** Show available features, device status, the current task, and previews. Submit actions and drafts. Android can bind the same UI to a local or remote session. Keep a remote indicator, Host name, and connection freshness at the top. Distinguish Host originals from client copies in Media.
- **Local browsing and draft safety.** Phone attitude drives client browsing only. Pause on stale samples, panning, or switching to mount follow. Never enable mount follow for unverified optics. Keep simple sequence drafts and offline notices on the client. Use the inline site and time panel and retain capability checks on all actions.
- **Cross-client context.** Use the Host's observing site, time, optical path, pointing source, calibration validity, and task configuration. Browsing another object changes only the candidate target. Active GOTO, sequence, and stack metadata retain the target and configuration version from startup.
- **Lifecycle.** The Host task layer handles sampling, solving, cancellation, and resource release. Remote pages read state by task and revision ID. After process recreation or reconnection, recheck equipment and position. Historical state cannot establish current motion or arrival. Apply device safety rules to manual motion and stopping.

## 3. Client information architecture and screen design

Android and web share the five top-level destinations in the [workspace and Tools guidelines](INTERACTION_GUIDELINES.md). Capture opens by default. For each task, state, action effects, and stop rules are identical on both platforms. Device readings, targets, and times in these wireframes are examples.

### 3.1 Android connection and remote mode

```text
Indigo Observatory · Observing connection
  Local observing       Use equipment connected to this device
  Remote observing      Recent Host             Connect
                        Scan QR code            Enter manually
  Host on this device   Current LAN             Offline hotspot

Connected
  ● Remote · S22        Battery 86%    External power    Synced
  Main camera   Mount   Focuser   Guiding
                      Current workspace
  Star map       Capture       Media       Equipment       Tools
```

Remember the previous mode so the app can start without asking every time. In remote mode, Equipment shows Host devices. Opening polar alignment, guiding, or live stacking from Tools reuses any existing task. Back returns to the actual caller.

### 3.2 Five distinct web workspaces

The web and remote Android clients currently share Star map, Capture, Media, Equipment, and Tools. This table and the following wireframes retain the original interaction sketches. For actual entry points, the back stack, and platform limits, see [remote client architecture](remote-client/README.md).

| Workspace | Main view | Details and nearby actions |
|---|---|---|
| Star map | Shared map, current target, and field of view. | Shared target library, setup, polar alignment, plate-solved centering, and manual control. |
| Capture | Shared capture preview. | Exposure, gain, stretch, focus, guiding, and sequences. |
| Media | Shared library and player. | Preview, playback, download, upload, and available platform editing slots. |
| Equipment | Connection list and device status. | Shared device controls, Host settings projections, and permission limits. |
| Tools | Shortcuts for stacking, solar scanning, solving, polar alignment, and more. | Reuse the pages and task state of the owning workspace. |

Use fixed bottom navigation on phones and a side rail on wide screens. Changing tabs replaces the workspace and keeps only compact connection and running status. Highlight one primary action on the initial screen. Use a single panel for quick adjustments and a dedicated page for multi-step tasks. Back closes the current panel before returning to the caller. Preserve FOV, zoom, draft input, and task progress across pages. Support dark and red-light themes, large fonts, and both orientations. During motion, keep stop controls available as described in section 5.

#### Observing

```text
Observe                                           Search
                    Offline FOV · M42
M42  Orion Nebula                    Alt 52°   Az 156°
[ GOTO ]                              [ Point & center ]
Prepare         Polar alignment ›      Plate solve ›
Target library ›                       Manual mount ›
[Observe]      Capture      Guiding      Sequence      Equipment
```

Search and the target library use `ObservatoryTargetLibraryPage`. The map runs in a same-origin iframe. Host Rust computes FOV. Mark unavailable capabilities clearly on older Hosts or limited platforms. Distinguish completion of mount motion from plate-solved centering. Name polar alignment, pointing camera calibration against the main telescope, and mount sync separately.

#### Capture

```text
● Remote · S22                        M42   Guiding OK
Cooling −10 °C                        Battery 86%
┌────────────────────────────────────────────────────┐
│ RAW                                           1:1  │
│                                                    │
│               Main camera or stack                 │
│                                                    │
│ HFR 2.31 px                           Full screen  │
└────────────────────────────────────────────────────┘
Sequence 36/80 frames                     Progress ›
        Preview          Single          Live stack
  Exposure 30 s     Gain 100    Auto stretch     Focus
  Recent captures           Capture           Settings
Observe      [Capture]      Guiding      Sequence      Equipment
```

- Start with 55%–70% of available portrait height for the image and adapt to aspect ratio and font size. Move settings to the side in landscape. Support full screen, pinch zoom, pan, and 1:1 inspection.
- Expand exposure, gain, and stretch as needed. Focusing gets a dedicated page with manual step size, relative and absolute motion, stop, autofocus curve, and result. Explain any effect of a mode change on a running task.
- Show only a guiding summary and progress of the current sequence. Tap either to open its page. EAA offers start and stop, stretch, accepted and rejected frame counts, accumulated exposure, and saving results. Switching views keeps the stack intact.

#### Guiding

```text
Guiding                                        ● Running
            Guide image · star selection box
                  RA / DEC error plot
                60 s       120 s       300 s
RA 0.42″             DEC 0.46″             Total 0.62″
Exposure 2 s         Star SNR 32             Settings ›
[ Recalibrate ]                      [ Pause guiding ]
Observe       Capture       [Guiding]       Sequence       Equipment
```

Provide automatic and manual star selection, calibration, start, pause, stop, calibration results, lost-star warnings, dithering, and settling waits. Mark the valid interval when history is short. The current interface reports RMS in pixels. Display arcseconds only when the guide path has a valid scale. Otherwise keep px. Distinguish RA and DEC using labels and line styles that work under red light.

#### Sequences

```text
Capture sequence                                      +
M42 · Orion Nebula                         36 / 80 frames
Exposed 01:48:00                      Estimated time left
✓ L     180 s × 20                                 20/20
● R     180 s × 20                                 16/20
○ G     180 s × 20                                  0/20
○ B     180 s × 20                                  0/20
+ Add capture task      Autofocus     Dither every 3 frames
[ Pause sequence ]                       [ Stop sequence ]
Observe       Capture       Guiding       [Sequence]       Equipment
```

Edit target, coordinates, exposure, gain, filter, frame count, and order. Distinguish the draft, submitted plan, and current exposure. Before submission, show the step where edits take effect. Show the Host's latest revision on conflict. Explain what happens to the current frame during a pause. Gradually extend autofocus, filter coordination, dithering, meridian flips, error recovery, and parking at the end. Explain missing device capabilities or safety prerequisites.

#### Equipment

```text
Host · S22       86%      External power     Uptime 03:42
Thermal status normal                       Free 128 GB
Main camera       Connected · Cooling                  ›
Mount             Sidereal tracking                    ›
Guide camera      Connected                            ›
Focuser           Connected                            ›
Filter wheel      Disconnected                         ›
Network & clients ›    Power ›    Captures ›    Logs ›
Observe       Capture       Guiding       Sequence       [Equipment]
```

Connect, configure, and diagnose devices individually. During imaging, tap a device in the strip to adjust it in place and return to the task. Distinguish connected, calibrated, running, and stale states. Name the source of temperature, power, and similar readings. Show unknown when unreadable.

## 4. Remote polar alignment

Open **Star map → Prepare → Polar alignment**. Web, remote Android, and local Android use one page. Capture preparation and Tools shortcuts reuse the same task. An alt-az mount or manual Dobsonian can skip this for ordinary observing. Conventional equatorial mounts still require someone at the equipment to turn the altitude and azimuth knobs.

```mermaid
flowchart TD
    A["Check site, time, optics, and devices"] --> B["Test exposure and ASTAP solve"]
    B --> C["Expose and solve point 1"]
    C --> D["Rotate the RA axis, arrive, and settle"]
    D --> E["Expose and solve point 2"]
    E --> F["Rotate the RA axis, arrive, and settle"]
    F --> G["Expose and solve point 3"]
    G --> H["Host computes polar alignment error"]
    H --> I["Client shows direction and error"]
    I --> J["Observer adjusts altitude and azimuth knobs"]
    J --> K["Host captures and solves again"]
    K --> L{"Within tolerance?"}
    L -->|Keep adjusting| I
    L -->|Yes| M["Observer confirms completion"]
```

1. **Prepare.** Check the Host's latitude, longitude, time, focal length, pixel size, offline catalog, camera, and mount capabilities. Distinguish automatic and manual axis rotation. If recording, stacking, a sequence, or a settings write holds the camera, name that task and show how to resolve the conflict.
2. **Test and sample.** Follow the [polar capture and stop rules](DESIGN_NOTES.md). Pause the existing preview and confirm the camera has stopped before applying exposure and capturing a single frame. Confirm capture has stopped and save the FITS before solving. If stopping fails, block solving and axis rotation. Capture the next point only after a successful solve and after the axis reaches its destination and settles.
3. **Recover from failure.** Retain valid samples and failed images. Allow users to abandon the current solve and retry. Check the actual position before recapture. Recompute after replacing any of the first three points. For manual rotation, wait for user confirmation to prevent unintended remote motion.
4. **Adjust and remeasure.** Use a full-screen target, large direction labels, and readings in degrees, arcminutes, and arcseconds. Show the capture time and solve status of each corresponding frame. If the next measurement fails or expires, label the last valid result and pause directional hints. Repeat exposure, stop, and solve in that order for continuous measurement.
5. **Finish or interrupt.** Ask for confirmation on reaching tolerance. Leave the preview paused after completion, failure, or cancellation and provide a resume action. Section 5 covers disconnection protection. After reconnecting, verify mount position, valid samples, and camera ownership before allowing continuation or resampling.

```text
‹ Polar alignment                      Adjust
                 Total error
                   02′36″

                     ↑
                 ────┼────
                     │  ●

              West           Up
             02′12″        01′24″
● Measuring continuously            Updated 2 s ago
[ Pause measurements ]            [ Finish alignment ]
```

## 5. Control, disconnection, and equipment safety

### 5.1 One active controller, multiple observers

The Host retains the right to reclaim control locally. Android and web controllers follow the same rules. Only one client at a time can submit ordinary writes. Other eligible clients can monitor and request takeover. Live viewers are always read-only.

1. Show the current controller, source of the request, and running task. Have the current controller or Host confirm handover. If the previous controller is unreachable, the Host can explicitly reclaim control locally.
2. Revoke the previous controller and its manual motion renewals first. Verify motion status. The new controller must synchronize task and device snapshots before acting. Reject old requests even if they arrive late.
3. Handle authorized emergency stop separately from normal write permissions. During GOTO, return to zero, and fixed-distance RA motion, the Host and authorized controllers must always have access to global mount STOP. The manual pad uses its own stop button. Avoid a global popup that would interrupt a held control.
4. Label Stop sequence, Stop guiding, Stop focusing, and mount STOP separately. Without device confirmation, report that the stop request was sent or the state is unknown. Offer instructions for checking on site.

### 5.2 Behavior on loss of contact

| Operation | Client locks, goes offline, or loses control | Conditions for resuming |
|---|---|---|
| Submitted imaging sequence, guiding, or stacking | The Host continues as long as equipment and safety conditions permit. It records progress and exceptions independently. | Read actual task state after reconnecting. Never automatically start it again. |
| Submitted autofocus | The Host continues if it can finish independently and handle errors. | Show the result, actual position, and subsequent sequence state. |
| Manual directional motion | Request stop immediately on release, loss of focus, or hiding the control. On loss of contact, the original design has the Host stop that motion when a 1.5-second lease expires. | Require a new press and hold. Old renewals are invalid. |
| Continuous manual focusing | Stop on release or loss of contact. Offer continuous operation only on devices with a reliable stop mechanism. | Synchronize position before acting again. |
| Polar alignment or supervised axis rotation | Stop supervised movement, prevent automatic start of the next rotation, and save valid data. | Check the position and let the user continue or resample. |
| Host process recreation, device disconnection, or low storage | Distinguish network loss from device failure. Pause affected workflows. Record the last completed step and unconfirmed actions. | Recheck hardware, files, and task state. Never infer success from an old screen. |

For current lease durations, see the [implementation notes](REMOTE_OBSERVATORY.md#available-controls). The shared mount pad uses 1.2 seconds, and manual solar scan motion uses 1.5 seconds.

Changing tabs changes the current view only. Leaving a hold-to-act control releases it. When communication cannot be confirmed, tell the user the controller is unreachable. Never report a remote STOP as effective without confirmation.

### 5.3 Protocol evolution

- **Capability discovery.** Keep the HTTP status, command, and frame APIs. Report protocol version, session identity, device capabilities, role, current control ownership, and available actions. Explain restrictions on version mismatch.
- **Tasks and commands.** Distinguish command ID, task ID, and configuration version. The Host records received, running, succeeded, failed, or canceled states. If a response is lost, query the original command first. Execute each identifier only once to avoid repeated exposures, axis rotations, or sequence starts.
- **Reconnection.** Retain backoff. Synchronize session, control, devices, tasks, configuration version, and frame time before enabling actions. On Host restart or change, clear queued commands and ask the user to check drafts before resubmission.
- **Images.** Identify fresh and stale frames by sequence and capture time. Request only the previews required by the current view. Guiding plots, progress, and device status can update independently. Keep scientific originals on the Host and require explicit selection for downloads.
- **Authorization.** Issue, revoke, and rotate control and viewing codes separately. The Host checks role and resource permissions for every action, read, and download. Retain same-origin restrictions. Keep control credentials out of logs, screenshots, and public content.

The current implementation includes protocol version 2, `minimumClientVersion` checks, and capability declarations. Shared `RemoteApi` reuses a stable `commandId` and body per logical command. It retries transient transport errors or retryable HTTP responses and rechecks the session, credential, and authorization epoch after waiting. Deterministic rejection, explicit release, revocation, takeover, or a session change stops retries. Discard late feedback.

The Host encodes frames only in the 5-second demand window after a direct request or while Live viewers are active. For visible previews, the shared client requests the first frame and renews demand with conditional requests every 2 seconds. An `If-None-Match` hit returning 304 avoids decoding again. Frame sequences remain monotonic. Responses and results for earlier sequences, sessions, or targets, or received after revocation, cannot overwrite the current state. The final shared and app JVM runs recorded no failures or skips. The Android emulator passed (`out/parity/mergeFinalHorizon-emulator-final-summary.txt`).

## 6. Separate Web Live page for public outreach

```text
Indigo Observatory                                ● LIVE
                  Large live stack
                     Full screen
M42 · Orion Nebula
About 1,350 light-years from Earth
Stars are forming in this cloud of gas and dust.
36 frames stacked                       Total exposure 6 min
[ Compare single frame ]   [ About the object ]   [ Save preview ]
```

- Visitors join the local network and scan a viewing code to see images directly. Offer full screen, red-light mode, single-frame and stacked comparisons, target name, type, distance, and offline educational content. Viewer count is optional.
- The Host selects public sources, descriptions, statistics, and save permissions. Share only approved previews, stripping original metadata. Update the viewer page when switching to private work, pausing, or ending the broadcast. Clearly mark the image time.
- Live uses an allowlist of public fields. Exclude precise location, private files, device logs, network settings, control credentials, and private tasks by default. Reject direct requests for restricted resources too. Ending the broadcast or rotating the code invalidates old viewing access. Imaging continues.
- The existing HTTP and random token scheme is for trusted private networks. Before admitting the public, provide a protected control channel or a separate control network and read-only endpoint. Verify that viewers cannot observe control credentials or access the control API. Never map the control service directly to the public internet.

The current entry points are `/live` and `/live?code=...`. Public endpoints are `GET /api/v1/live/state` and `GET /api/v1/live/frame.jpg?source=...`. Viewing sessions use a separate `indigo_live` cookie with `HttpOnly`, `SameSite=Strict`, and `Path=/`, isolated from `indigo_remote` control or viewing sessions. The Host allows 20 active viewers, counts activity over 15 seconds, retains sessions for 30 minutes, and stores up to 256 records.

Public source modes are `main`, `stack`, and `compare`. Status uses allowlisted fields. Requests for unpublished sources return 403. Pausing retains sessions and blocks frame retrieval. Resuming restores the broadcast. Code rotation and stop advance the broadcast generation and clear old sessions. Old cookies receive 401 on state and frame requests. Host imaging continues and global STOP remains available.

Live offers full screen, red-light mode, source selection, and saving previews when the Host permits it. It has no control entry. The running section of Host settings offers configuration, start, pause, resume, stop, code rotation, and a confirmation step for reclaiming remote control.

The final Live unit, contract, and concurrency regressions had zero failures. Strict CSP Chromium passed 15/15, including `live_public` resuming after more than 15 seconds hidden. S22 release installation and browser remote control passed (`out/parity/s22-final-browser.log`, `out/parity/s22-final-scan.log`). Historical Final10 at commit 21bb802e on a physical S22 recorded 27 passes and 0 failures for 20 concurrent viewers, code rotation, pause/resume, stop, and cleanup. This run did not repeat it. The final Android emulator run passed (`out/parity/mergeFinalHorizon-emulator-final-summary.txt`).

## 7. Screen-off operation, power, and performance

The Host prioritizes safe control, reliable capture, guiding, and disk writes. Client count and network speed should primarily affect the preview. The 6–8 hour acceptance goal assumes actual equipment and specified power conditions. Measure battery life per charge separately for each phone model.

| Situation | Target behavior |
|---|---|
| No clients or no image subscriptions | Keep local tasks and necessary services running. Stop unnecessary remote JPEG encoding and transmission. |
| Viewing only sequences or equipment | Update progress, errors, and essential telemetry. Request thumbnails on demand. |
| Capture or guiding | Subscribe only to visible images. Refresh by frame sequence. Reduce polling or pause frame requests in the background. |
| Multiple viewers | Reuse a single encode for each source, size, and quality. Limit broadcast frame rate, skip old frames on slow connections, and bound queues and memory. |
| Rising thermal status | Reduce the broadcast rate first, then controller previews. Explain throttling. If equipment safety is threatened, pause affected tasks according to policy. |
| External power lost or low storage | Report changes in power and free space. Offer a safe way to finish. Preserve error records and completed files if writes fail. |

Retain the foreground service, on-demand wake lock renewals, and thermal monitoring. The Samsung One UI compatibility path uses a silent media stream. Measure additional power draw, audio impact, and screen-off stability. At session end, release unnecessary wake locks, network resources, and media resources. Check simultaneous USB data and charging. Record power requirements for the phone, hub, cameras, and other peripherals separately.

The current Host encodes only on direct frame demand within 5 seconds or for active Live viewers. Shared clients request frames only with the preview visible and page in the foreground. Conditional requests every 2 seconds renew demand using the last decoded sequence. A 304 skips repeat decoding. Navigation away, backgrounding, disconnection, or revocation clears requests and stale previews.

As thermal status rises, the preview interval increases from 500 ms to 1 second, 2.5 seconds, and 5 seconds. Live defaults to about 1 FPS, slows to one frame every 2 seconds at thermal status 3, and suspends encoding at 4 or above. Preview and Live share cached frames per source. Each channel permits one encode in flight. Host settings and the shared status card show background restrictions and low storage warnings. Check the actual media root by trying `recordings`, `captures`, and the internal directory in order.

Historical Final10 at commit 21bb802e passed an end-to-end 20-viewer Live test on a physical S22. This run did not repeat it. The final Android emulator checks passed (`out/parity/mergeFinalHorizon-emulator-final-summary.txt`). Sustained thermal, power, and screen-off behavior with actual equipment still needs field verification.

## 8. Implementation order and acceptance checklist

P0–P2 integrated shared pages, control ownership, and Host task interfaces across three platforms. P3 added shared Compose Wasm, 15 strict CSP Chromium groups, Playwright WebKit 26.0 smoke, Wasm CI and bundle checks, browser map preferences in `localStorage`, and remote Android media import. P4 added separate public Live, dedicated session cookies, source isolation and field allowlists, broadcast controls in Host settings, code rotation, and reclaiming remote control.

At `HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`, the third round of review `cr-20261221-150216-b1214b` ended with `completed` and `findings=[]`. The signed build, JVM tests, browser tests, production package, S22 release installation, browser remote control, and final Android emulator checks were confirmed. The Final10 20-viewer Live result is evidence from an earlier commit. Real Safari and extended field acceptance with real equipment remain open. Phase numbers are retained for field planning. See the [task list](TODO.md) for progress.

| Phase | Delivery | Pass criteria |
|---|---|---|
| P0 | Screen-off operation, lifecycle, power supply, and energy management. | Run with actual equipment for 6–8 hours. Check device connections, guiding samples, capture, and files. |
| P1 | LAN, control and viewing QR codes, live images, and guiding status. | Open in a browser without internet access or installation. Restore correct state after screen lock, calls, and network interruptions. |
| P2 | Exposure, focusing, mount, and sequences. | Complete a remote imaging session on real equipment. Check originals against the plan. Verify that manual motion stops on loss of contact. |
| P2.1 | Native Android app connection. | Join the Host via a control link. Complete the protocol handshake, status sync, reconnection, and manual disconnection. |
| P2.2 | Remote images and existing equipment tasks in the app. | See Host images and operate exposure, focus, mount, and sequences in existing Indigo Observatory workspaces. |
| P2.3 | Independent Host tasks and control handover. | Transfer control between clients. Reject old writes and renewals. Avoid repeated execution after lost acknowledgments. |
| P2.4 | In-app remote polar alignment, plate solving, automatic centering, guiding, and filters. | Complete observing setup and overnight imaging using only a second Android phone as the client. |
| P2.5 | Routine overnight imaging and fault recovery. | Check files, parameters, and error records after Android client lock, pause, resume, and reconnection. |
| P3 | Shared Compose Wasm for web, 15 strict CSP Chromium groups, Playwright WebKit 26.0 smoke, Wasm CI and bundle verification, browser map preferences in `localStorage`, and Android remote media import. | Compilation, JVM, strict CSP Chromium 15/15, and WebKit smoke 2/2 passed. Safari 18.2+ on iPhone and iPad and interaction with actual equipment still need field acceptance. |
| P4 | Separate Live broadcast and `indigo_live` sessions, 20 active viewers, 15-second activity, 30-minute retention, 256 records, `main`/`stack`/`compare` sources, allowlisted state, pause/resume, rotation, stop, full screen, red light, permitted preview saves, Host settings, and control reclamation. | Historical Final10 at commit 21bb802e on a physical S22 passed 27 end-to-end tests with 0 failures, covering 20 concurrent viewers, rotation, pause/resume, stop, and cleanup. This run did not repeat them. Sustained load, thermal throttling, and impact on acquisition and disk writes with actual telescopes and cameras still need field checks. |

### 8.1 Field checks and evidence

- [ ] **Devices and power.** Record the Host model, OS, app version, ambient temperature, powered hub, peripherals, optical paths, camera format, and sequence. During continuous screen-off operation check stable power, USB reconnections, and service and task survival.
- [ ] **Network and compatibility.** Cover the Android app, Android browser, iPhone Safari, iPad, and desktop browsers. Test all three network topologies, no internet, joining and scanning, address changes, hotspot stop and recovery, and long-running polling. Record client limits for each hotspot.
- [ ] **Overnight imaging.** Time each step from polar alignment through plate-solved centering, focusing, guiding, sequence execution, saving, and viewing files. Compare planned and actual frame counts, exposures, and filters. Check failure reasons and file readability.
- [ ] **Failures and safety.** Simulate focus loss, screen lock, network loss, renewals by the previous controller, repeated requests, cross-origin requests, plate-solving failure, lost stars, and disconnected equipment. Record stop request timing, Host handling time, and the actual stop.
- [ ] **Permission isolation.** Request commands, status, images, and downloads as an unauthorized user, a viewer, the previous controller, and the current controller. Check read-only response fields, old links and sessions after revocation, and imaging status after ending a broadcast.
- [ ] **Load and power.** Hold imaging settings and environment constant. Compare no client, one controller, and one controller with 10–20 viewers. Record duration, battery change, external power when measurable, thermal status, memory, preview latency, guiding sample interval, dropped frames, and original file integrity.
- [~] **Automation, artifacts, and review.** The tested revision was `HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`. Review `cr-20261221-150216-b1214b` finished round three with `completed` and `findings=[]`. The build reported `BUILD SUCCESSFUL in 9m 31s`. JVM tests passed for `remote-shared` and `app`. Production Wasm `49f8c4114284a83ae13a.wasm` was 12,298,361 bytes with SHA-256 `14ca74bbc330461590586f4c805036b022aaa2b8e447417d3b114f1ca8d2eb6e`. The final signed Release APK was 60,589,928 bytes with SHA-256 `da6878266a790a39077513d8460a246033e6206c113fbd7ea1f739d7a05a26a8`. Strict CSP Chromium passed 15/15 (`out/parity/mergeHorizon2-strict-csp.log`, including `live_public` resuming after more than 15 seconds hidden). Playwright WebKit 26.0 smoke passed 2/2 (`out/parity/mergeHorizon-webkit-smoke.log`). S22 release installation and browser remote control passed (`out/parity/s22-final-browser.log` and `out/parity/s22-final-scan.log`). The Android emulator passed Extra 76/76, Star 15/15, Rest 117/117, and Push 31/31. All 238 unique cases passed across 239 executions with 0 failures, 0 skips, and 0 negative status codes (`out/parity/mergeFinalHorizon-emulator-final-summary.txt`). Node `remote-legacy-frame-demand` passed. Windows Playwright WebKit 26.0 offers approximate evidence only. Safari 18.2+ on real iPhones and iPads remains a separate field check.

Record at least the version, equipment and network combination, steps, expected and observed results, times of anomalies, redacted evidence, and remaining issues. Distinguish simulation, short physical device checks, and overnight tests with real astronomy equipment.

## 9. Trade-offs and future evaluation

The chosen design shares Compose pages, navigation, and state contracts across all three clients. The Host owns device access, tasks, and computation. Capability declarations, service interfaces, and slots account for platform differences. Web retains the same-origin iframe map, downloads, uploads, and adapters that run without Rust. Editing and post stacking appear only on clients with the necessary platform slots.

Use field results to evaluate a native iOS client, advanced sequence automation, device-specific energy management, and public network deployment. For interactions and hardware behavior, follow the [observing workflow design](OBSERVING_WORKFLOW_DESIGN.md), [interaction guidelines](INTERACTION_GUIDELINES.md), and [device and task design decisions](DESIGN_NOTES.md).
