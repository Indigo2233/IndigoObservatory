# One remote controller and multiple viewers

[简体中文](../../remote-client/01-authority.md) | **English** · [Documentation](../INDEX.md)

[Remote client guide](README.md) · Control ownership, read-only access, permissions in shared pages and the limits of validation.

## Control model

- The Host allows one remote instance to control the observatory. It manages ownership through `claim`, `heartbeat`, `release` and `takeover` on `POST /api/v1/control`.
- When granting control, the Host issues an in-memory credential, `X-Indigo-Control`. It uses `X-Indigo-Instance` to distinguish tabs or instances that share a cookie.
- A control-capable session may request control. Polling status never claims, renews or reclaims control. An explicit heartbeat every 5 seconds renews a 30-second lease. Release, revocation, takeover, expiry and Host restart invalidate the previous epoch and credential.
- Viewers receive only public fields on the allowlist and permitted main-camera and live-stack previews. By default, only the active controller can see guide frames, device identifiers, precise site coordinates, device settings, templates, file IDs and lists, originals and private diagnostics.
- Public Live uses `/live` and an independent `indigo_live` cookie, separate from both controller and viewer cookies. A Live session counts as active for 15 seconds and is retained for 30 minutes. The Host keeps at most 256 sessions and allows up to 20 active viewers. It serves only the sources and fields it publishes. Pausing keeps the sessions but blocks frame requests. Resuming restarts the broadcast. Changing the code or stopping the broadcast clears old sessions. Status and frame requests with an old cookie return 401. Host capture continues and global **STOP** remains available.
- In the browser, original files require a single-use download ticket valid for 60 seconds and bound to the session, file and control epoch. Long-lived control credentials stay out of URLs. The Host checks role, controller instance, epoch and request origin at each endpoint.

## Permissions follow current ownership

A Host grants control to at most one remote instance at a time. Other sessions remain read-only until an eligible session explicitly claims a free slot or confirms a takeover. Local Android, remote Android and web clients share the same permission model.

| Action | Active controller | Eligible session without control | Viewer |
|---|---|---|---|
| Read public status, view permitted main and live-stack frames, zoom or rotate locally | Allowed | Allowed | Allowed |
| Read full device status, sequence drafts, templates and private diagnostics | Allowed | Denied by default | Denied by default |
| List Host files, download originals or read temporary diagnostic files | Requires file access | Denied by default | Denied by default |
| Save equipment, sequence, guiding, stacking, solver or solar settings | Subject to capabilities, connection and task ownership | Denied | Denied |
| Move manually, use GoTo or global STOP, or stop a task | Subject to safety checks | Denied | Denied |
| Edit a copy already downloaded with permission | Local action | Local action | Local action |

A downloaded copy grants no continuing access to the Host. After releasing control, you can still edit the copy locally. To fetch the original again or write a result back to the Host, obtain fresh authorization. The Host cannot recall image bytes already delivered to a viewer. Choose public sources with the intended audience in mind.

## Permissions in shared pages

Shared pages use `canControl` and declared capabilities to enable controls. The Host filters session data before sending it, so private fields never reach a viewer's UI.

- **Capture, guiding, equipment, stacking, solving, polar alignment, solar, sequences and media.** Pages disable or hide write actions and explain read-only access. Local Android also disables writes when the legacy remote mirror lacks control.
- **Guiding.** The toolbar, settings, star selection, exposure, calibration and device actions require `canControl`. Viewers get public status and a preview placeholder. They receive neither private `GuideVisuals` nor guide frames.
- **Sequences.** Each confirmation is bound to the session, epoch, run phase, Host revision, draft contents, lock and apply state, equipment snapshot and readiness checks. Switching Hosts, losing control, disconnecting, changing revisions or editing the draft invalidates it. The button and action adapter recheck before sending. The Host performs final authorization and revision checks. An advanced tree is written only on an explicit apply against the matching revision. A stale draft cannot overwrite the Host implicitly. New and edited simple sequences stay local to the current session. Construction preserves the order of Host baseline, original draft and user draft. Offline, the page shows a retention notice without uploading or overwriting anything. Only the controller receives autofocus progress, history and `altitudeCurve`. Missing fields on older Hosts remain empty or unavailable. Even the read-only altitude button needs `canControl` and sequence support. Shared tree buttons also require `actions.enabled`. Altitude and advanced tree responses must match the request token, session, epoch, revision, mode and coordinates.
- **Equipment settings.** Every save command rechecks ownership and device identity, then reads the saved fields back. If a rotator step fails, the device changes, the connection drops or control is revoked, the page shows partial results and current readings. Camera heaters and fans require `camera.environment`, supported channels and control. The Host sets the slider maximum. When remote clients are connected to a running Host, the operator can confirm reclaiming control in Settings. This immediately revokes the epoch and stops the previous controller's manual motion. Host capture continues and global STOP remains available. USB, Bluetooth, location and notification permissions stay with the Host or Android.
- **Star map, target library, Push-to, observing site and rotator angle.** These forms share interaction state. Only the controller receives precise coordinates, device IDs and private solving data. Catalog selection and adding to a sequence in `ObservatoryTargetLibraryPage` also depend on ownership and capabilities. Phone orientation only drives local map browsing. It cannot establish optical pointing or enable mount following for an unverified optical path. Host Rust functions `optics.computeFov` and `optics.computeSensorAngle` handle fields of view, angle mapping, errors and calibration. Local Android uses JNI. Remote Android and the web call `POST /api/v1/star-map/fov` on the Host. Browsers have no local Rust fallback. Angle controls are unavailable on older Hosts without `sensorAngle`. A change of session, Host connection or ownership clears old angle results. Remote Android adapts orientation through `ProvideAndroidStarMapPlatform` and `StarMapPhoneOrientation`. Changing a client capability flag cannot override Host permissions.
- **Slew speed.** Capture and Star map show the speed menu only with control, a connection, manual motion support and `canSetSlewRate`. Without speed selection, the current speed, direction buttons and stop-on-release remain available where supported. The Host checks write access and hardware capabilities independently.
- **Media and FITS sequence directories.** Listing, frame previews, deletion and trash actions require control and file capabilities. A FITS sequence directory is a virtual entry. It has no single-file share, rename, edit, download or solve action. With control and `files.import`, remote Android streams media from the system file picker and supports cancellation and cleanup on leaving the page. Platform slots enable batch sharing and export only in the local adapter. Remote viewers get neither a file list nor batch archive actions.
- **Image editing and post stacking.** These need a platform slot, control and a supported input. Ordinary files must be JPG, JPEG, PNG, FIT or FITS. Local Android can open an editable JPG through `onLocalEdit`. FTS is limited to Host preview. Remote Android first downloads an authorized copy, then uses the local Android editor or stacking flow. The web hides these actions because it has no such slot. Host preview frames and original downloads have separate authorization paths.
- **Site and time.** `SharedMountControlScreen` keeps `MountSiteTimePanel` inline, including read, apply, cancel, system Back, Escape and all location and time actions. Keeping it in the main composition preserves the main semantics owner after dismissal. Actions still depend on `canControl` and individual capabilities. Host permissions are unchanged.

The UI helps prevent mistakes. The Host checks ownership, epoch, request origin, capability, task occupancy and safety for every command.

Shared clients request frames only for visible previews in the foreground. A direct request registers demand for 5 seconds on the Host. The client requests the first frame and renews demand every 2 seconds with a conditional request. A 304 response to `If-None-Match` avoids decoding the same frame twice. Leaving the page, moving to the background, disconnecting or losing control clears demand and stale previews. Host frame numbers continue to increase.

Retries reuse the same `commandId` and request body. Only transient exceptions and retryable HTTP responses qualify. After waiting, the client rechecks the session, control credential and epoch. A definitive rejection or loss of control ends retries. Browser `localStorage` holds only allowlisted map preferences, independently of the Host site and permissions. The map still works when storage is unavailable.

## Implementation and limits

See [RemoteSessionArchitecture.kt](../../../app/src/main/java/com/indigo/mobileobservatory/remote/RemoteSessionArchitecture.kt), [RemoteHttpServer.kt](../../../app/src/main/java/com/indigo/mobileobservatory/remote/RemoteHttpServer.kt), [RemoteObservatoryController.kt](../../../app/src/main/java/com/indigo/mobileobservatory/remote/RemoteObservatoryController.kt) and the shared session and page implementations.

| Mechanism | Behavior | Limits and remaining tests |
|---|---|---|
| Session and instance | Cookie session, in-memory instance credential and 30-second lease. Instance IDs distinguish tabs sharing a cookie. | Reloading, closing or losing the network does not persist credentials. Wait for expiry or explicitly take over. Long sessions need field tests. |
| Public Live | Independent `indigo_live` cookie. Active for 15 seconds, retained for 30 minutes, up to 256 retained and 20 active viewers. Public sources and allowlisted fields only. Old cookies return 401 after code changes or stop. | Direct access to restricted resources and private endpoints is denied. Paused streams return 409, full capacity 503. Historical Final10 at `21bb802e` passed 27/27 S22 Live tests including 20 viewers, code changes, pause, resume, stop and cleanup (`out/parity/s22-final10.log`). That run was not repeated. Final Android emulator checks passed (`out/parity/mergeFinalHorizon-emulator-final-summary.txt`). |
| Renewal and handover | `heartbeat` extends the lease. `claim` succeeds if the slot is free or expired. `takeover` explicitly replaces the owner. `release` yields control. | Expiry uses a monotonic clock. Long sleep, hotspot switching and physical stop timing need device measurements. |
| Commands and idempotency | The Host checks instance credentials and epoch. It caches duplicates by session, epoch and command ID. A different body with the same ID returns 409. | Hardware operations in progress finish according to device safety policy. Old records cannot be reused after changing Hosts or restarting. |
| Status | Controllers see authorized fields. Viewers see only allowlisted public fields. Equipment settings, precise site, guiding frames, templates and file endpoints are restricted. | The public set may shrink. Unsupported capabilities on older Hosts are unavailable or use a compatibility path. |
| Frames and files | Valid sessions can access `main` and `stack`, only the controller can access `guide`. Demand lasts 5 seconds with conditional renewals every 2 seconds. One request is in flight per channel, with source caching. Live has its own cookie and public sources. Authorized previews and ticket downloads are separate. | Delivered public and Live frames cannot be recalled. Demand expiry, revocation and code changes must cancel encoding. Large transfer cancellation and weak-network recovery need field tests. |
| Shared page permissions | `GuideWorkspace`, `SequenceWorkspace`, `ObservatoryEquipmentScreen`, `ObservatoryMediaDetailScreen`, `ObservatoryTargetLibraryPage`, `StarMapPage` and `RemoteLivePage` check `canControl` and capabilities. Sequence confirmations bind to session and revision. Telemetry and altitude reads require permission. Site and time controls stay inline. | Both UI and Host checks apply. Verify disconnection and handover with devices and browsers. |

The recorded revision was `HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`. Third review `cr-20261221-150216-b1214b` was `completed` with `findings=[]`. Its acceptance results were:

- `BUILD SUCCESSFUL in 9m 31s`. The `remote-shared` and `app` JVM tests passed.
- Production Wasm `49f8c4114284a83ae13a.wasm`, 12,298,361 bytes, SHA-256 `14ca74bbc330461590586f4c805036b022aaa2b8e447417d3b114f1ca8d2eb6e`.
- Strict-CSP Chromium 15/15 (`out/parity/mergeHorizon2-strict-csp.log`) and Playwright WebKit 26.0 smoke 2/2 (`out/parity/mergeHorizon-webkit-smoke.log`).
- S22 release installation and browser remote control passed (`out/parity/s22-final-browser.log` and `out/parity/s22-final-scan.log`).
- Final Android emulator pass with Extra 76/76, Star 15/15, Rest 117/117 and Push 31/31. All 238 unique cases passed across 239 executions, with no failures, skips or negative status codes (`out/parity/mergeFinalHorizon-emulator-final-summary.txt`).

See [validation](05-validation.md). Windows Playwright WebKit 26.0 is an approximation. Real iPhone and iPad Safari 18.2+, physical cameras, mounts, guiders, rotators, solar equipment, USB hub power, sustained Live operation with 10–20 viewers on real equipment and 6–8 hours of screen-off stability require separate field tests.

## Handover rules

1. Scan to view first. Request control explicitly when needed. Only one simultaneous claim can succeed. Takeover requires explicit operator confirmation.
2. Keep credentials only in the current instance's memory. Recheck after reload. Keep credentials out of URLs and persistent caches.
3. After reconnection, read authorization, task and revision snapshots first. Restore controls only with a valid lease and matching credential. After expiry or takeover, switch to viewing.
4. Release, revocation, takeover and timeout invalidate the previous epoch. The Host stops renewing the old controller's manual motion and clears unexecuted commands. Accepted automatic tasks stay with the task executor. Connecting a new controller must not start them again.
5. The local Host retains emergency stop and reclaim controls. Before an ordinary local write during remote control, confirm safety or explicitly take over.
6. Check task state, sequence revision and confirmation against the current epoch and Host snapshot. A stale page cannot use an old confirmation to write or start a task.

## Disconnection and loss of contact

| Task | Host responsibility | Client recovery |
|---|---|---|
| Hold a direction button | Use a motion lease independent of the 30-second control lease. Stop on loss of network or pointer. | Require a new press. Never replay automatically. |
| GoTo, return to zero, fixed-distance RA move | Apply each motion's expiry and conflict policy. Block conflicting motion while status is unknown. | Read actual state and show unknown until confirmed. |
| Polar alignment, solving, guiding, stacking, sequences | Finish or pause according to device and safety conditions. A viewer disconnect does not move computation elsewhere. | Query progress by task and revision ID. Avoid duplicate starts and exposures. |
| Local editing | Uses no observing task. | Continue with authorized copies. Obtain fresh authorization for missing material. |

Android manual motion currently uses a 1,200 ms lease renewed every 400 ms. The protocol allows 100–1,500 ms. On expiry, the coroutine checks again and attempts to stop motion. Measure actual command delay and physical stopping time per device. See [validation](05-validation.md).
