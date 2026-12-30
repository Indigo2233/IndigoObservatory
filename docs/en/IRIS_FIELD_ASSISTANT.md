# Iris · Your observing assistant

[简体中文](../IRIS_FIELD_ASSISTANT.md) | **English** · [Documentation](INDEX.md)

Iris can show you where to find a feature, pick a target from the local catalog and open Push-to, or draft an imaging sequence that you can edit.

This guide describes the current assistant. The shared capability registry generates a directory covering the star map, targets, capture, equipment, guidance, sequences, media, plate solving, polar alignment, solar work, settings and remote observation.

- Iris can read typed snapshots of the star map, equipment, acquisition, environment, remote session, sequence, guiding, stacking, mount, solar scan and plate solver individually, with content revisions.
- The general Rust computation layer registers 16 kernels for quantities and units, statistics, time windows, geometry, ROI, threshold checks, two-dimensional flat measurements and the fixed `indigo.flat.illumination` v1 criteria. `list_computations` lists the kernels, policies, resource fields and binding aliases. The read-only `compute` tool executes registered plans only. A flat report includes relative response, signal and clipping statistics for the center, four sides, four corners and optional annuli. Missing saturation or calibration metadata produces an insufficient-evidence result.
- The 13 local actions cover exposure, gain, a test shot, applying a sequence draft, starting/pausing/resuming/stopping a sequence, starting/stopping guiding and starting/pausing/resetting live stacking. Each action shows current and requested values, impact or risk, and requires confirmation. You can monitor and cancel asynchronous guiding and sequence tasks.
- The remote workspace and public Live view share the confirmation panel and rate-limited Q&A. Only the active controller can confirm and submit allowlisted synchronous actions or run registered computations. Viewers remain read-only. Pages without a dedicated structured state contribute text context.

Real models, physical equipment and field workloads still need validation. See the [integration plan (Chinese)](../IRIS_APP_INTEGRATION_PLAN.md) and [capability inventory](IRIS_CAPABILITY_INVENTORY.md).

## Turning Iris on and off

Iris is off by default. Configure the API and enable Iris to show the avatar in the existing status strip. Turning Iris off removes the entry, ends the session and cancels pending requests. Drafts stay on the device. The original workspaces continue to manage equipment tasks.

Tap the avatar inside the panel to say hello. Pause, resume or replay the greeting. A dotted ring rotates clockwise above Iris’s forehead while you wait. Iris smiles and nods on a reply and tilts her head on an error. The collapsed status strip shows the open-eyed pose. Red-light mode uses a night-vision palette.

The [original pixel animation](../../artwork/iris/original.gif) was supplied with the creator’s permission. The 366 × 480 image contains 27 frames. The smile on frame 15 lasts 800 ms and each other frame lasts 80 ms, for a total of 2.88 s. Texture preparation composites the partial GIF updates, removes the edge-connected gray background and scales to 122 × 160 using nearest-neighbor sampling. The static entry uses frame 7. The creator’s permission governs use of the character.

The model also stores four nod and tilt poses, eight loading phases and blink variants derived from three original eyelid frames. The loading ring advances every 120 ms. Iris blinks once every three revolutions. The loop runs only while the app is in the foreground, the panel is open and a request is pending.

The [model](../../app/src/main/assets/iris/iris.model3.json) uses `ParamIrisFrame` values from 0 to 41. The app loads it when the panel opens and reads the order, durations and loop flags from `.motion3.json`.

The [texture builder](../../artwork/iris/build_texture.py) uses Python, Pillow and ImageMagick 7 for the textures and static avatar. After changing the model or animation sequence, run `node scripts/Write-IrisModel.mjs` from the repository root with Node.js 24 or later. Normal APK builds use the supplied model and motions.

## What Iris can do

- **Find a feature.** Menu paths and buttons use the current interface language. Ask “Where can I stack images?” to get **Tools → Live stacking** and **Media → Post stacking**. A remote observation or public broadcast question can lead to **Settings → Remote observatory** and the relevant section. After a language change, recognizable paths in older conversations display in the current language without rewriting the saved conversation. Navigation respects draft protection and returns to the calling screen.
- **Choose a target.** Suggestions use the local catalog, observing site and time of the request. Without a site, Iris labels general picks accordingly. Only picking a suggestion passes it to Push-to on the star map.
- **Write a draft.** Each successful creation or revision saves to the sequence library. The card shows the target, frame count, individual exposure and total exposure. Open the plan for review in builds with the sequence editor. Use **Export sequence** for sharing or backup.

### Ask about the current state

In Push-to, ask “Where should this crosshair go?” From the star map, try “What’s the camera exposure?” or “How many frames has my sequence taken?” Iris receives the current page and a small state snapshot. She can request specific camera, equipment, mount, guiding, sequence, stacking, solar scan or plate-solving details as needed. With a camera connected, try “Draft 20 lights for M31 at the current exposure.” The plan appears in the conversation. Open the card to review it in the native editor.

Pages such as Push-to retain the step and readings from the moment you asked for help. Iris can distinguish that snapshot from current device state. The app can report symptoms. You still need to check the sky for clouds or obstructions.

If the model supports tools, it can request a screenshot of the current workspace. Choose **Share once** to capture and send it to the configured API, or tap **Continue with text**. Screenshots apply only to that question and are disabled in Settings. Capture waits for the assistant to collapse and the workspace to redraw. If the window is protected, the page changed or no new frame arrives, Iris continues with text. There is no continuous screen recording.

## Try it on your phone

Open **Settings → General → AI assistant · Iris**. Check the service address before entering that service’s API key. Tap **Choose model**, search by name or ID, select a model and tap **Connect and enable**. If the service has no model list, enter the ID the provider gave you. Changing the service address requires reentering the key.

Choose Responses, Chat Completions or Anthropic Messages under **API protocol**. The default key lifetime is one session. Choose to remember the key on this device to reuse it next time. To switch models, pause Iris and edit the connection. Settings retain the key for the current session. Text-only services show **Q&A only**. All three workflows below require tool calling.

Tap Iris in the status strip. The arrow next to the topic title opens the topic list, where you can create, switch or delete topics. Use the pencil next to a topic to rename it. Every empty topic shows starter questions. Type “focus”, “tonight” or an object ID such as M42 to get local completions. Selecting one fills the input so you can edit it before sending.

The pencil inside the input edits your last question. Switch away and back to resume writing. Canceling restores the previous unsent text. The phone keeps up to 20 topics, each with the latest 12 exchanges. Each request includes recent conversation from the current topic only.

A sequence card stays with the reply that created or changed it. Say “Make it 40 frames” in the same topic to revise that plan. **Open sequence** and **Export sequence** on an old card use that revision’s parameters. Deleting a topic clears its chat history. Saved plans, including those created before the upgrade, remain in the sequence library. Earlier versions did not record which topic owned a card.

Replies support basic Markdown, lists, monospaced parameters and code blocks. Tables align by column. Narrow screens and large type show labeled values per row. Speech pairs each heading with its value. Your own questions retain the original text for editing.

| Goal | Try asking | What happens next |
|---|---|---|
| Find a feature | “How can I plate solve a picture from my main camera?” | Use the reply’s button to open the existing plate-solving page. |
| Find a target | “What can I see through the eyepiece at 21:00 tonight?” | Pick Push-to on a recommendation. The star map opens with the same target. Continue through test capture, alignment and manual pointing. |
| Edit a draft | “Draft 20 exposures of M31 at 30 seconds each.” Then “Make it 40.” | The saved card shows 40 frames and 1,200 s total. Open it to review and start manually in the editor when ready. Builds that hide the editor still allow editing and export in chat. |

These drafts cover one target and one group of light frames. Recommendations draw on the existing deep-sky and bright-star catalogs. Plan ahead in the phone’s local time and start Push-to when you observe. Without a site, general suggestions cannot tell you whether a target is above your horizon. Check weather and obstructions yourself.

### In the field

- With the input empty, tap the microphone and speak. The transcript fills the current topic’s input. Check target IDs and numbers before sending. Hold the same button to read the latest reply aloud and tap to stop. Switching topics, closing Iris or moving the app into the background also stops playback.
- The app requests offline recognition from [Android speech input](https://developer.android.com/reference/android/speech/RecognizerIntent) when possible. The system service may use the network. The app does not request microphone permission or save audio. Playback uses an offline voice matching the interface language. Use the keyboard if the system lacks a suitable service.
- For Claude, choose [Anthropic Messages](https://platform.claude.com/docs/en/api/messages/create) and enter `https://api.anthropic.com/v1` or a compatible gateway. A full `/v1/messages` address and [model listing](https://platform.claude.com/docs/en/api/models/list) are supported. Use the key issued by that provider. Never paste another service’s key into a new endpoint.

### Weather and sky events

Try “When will cloud cover be lowest tonight?”, “Which comets are visible tonight?”, “Where is 29P now?” or “Which recent novae are still unconfirmed?” Choose a tool-capable model. Each lookup shows its source first. Tap **Allow once** to send the query. Declining prevents a repeat of that lookup for the rest of the turn. The assistant cannot open arbitrary URLs. Data providers receive no model key, chat history or character profile. The selected model receives a compact result. Check the source and lookup time below the reply.

| Lookup | Data and limitations |
|---|---|
| Weather | [Open-Meteo](https://open-meteo.com/en/terms) hourly forecasts in the device time zone include cloud cover, precipitation probability, temperature, wind speed and humidity. Set a site first. The free API is limited to non-commercial use. Summaries credit the source under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). |
| Comets | The [COBS Comet Observation Database](https://cobs.si/help/cobs_api/planner_api/) filters candidates for tonight by site. Without a site it lists comets observed recently worldwide. Magnitudes are estimates. Filtered and sorted summaries follow the [COBS data policy](https://www.cobs.si/help/data_policy/) and [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/). |
| Comet position | [JPL Horizons](https://ssd-api.jpl.nasa.gov/doc/horizons.html) returns current astrometric coordinates for an official designation. They are approximately topocentric with a site, geocentric without one. The star map button is unavailable for ambiguous objects, invalid data or targets less than 25° from the Sun. |
| Galactic novae | K. Mukai at NASA GSFC maintains separate lists of [confirmed novae](https://asd.gsfc.nasa.gov/Koji.Mukai/novae/novae.html) and [candidates](https://asd.gsfc.nasa.gov/Koji.Mukai/novae/unconfirmed.html). The lists are sorted by discovery date and updates may lag. Only entries whose coordinates match their J designation can be placed on the map. |

Location-dependent requests send latitude and longitude rounded to 0.1°. Lookup time can differ from the observation or discovery time. If a feed is unavailable, retry later. A model’s prior knowledge cannot substitute for recent observations.

Tap **Show on map** to review the name and coordinates, then **Set sky target**. The button accepts only data parsed and checked locally. Comet positions are static UTC snapshots. Refresh a result older than five minutes before applying it. The marker stays fixed after insertion. As with a target selected by hand, you can use it in later sequences. When idle, the app also syncs the capture target name. Selecting it never sends GoTo, edits a running sequence or starts capture.

### JPL connections on older Android versions

The JPL Horizons certificate chain uses Sectigo Public Server Authentication Root R46. Some Android 14 and earlier system images lack that public root. [Android Network Security Configuration](https://developer.android.com/privacy-and-security/security-config) adds [the AOSP R46 root](https://android.googlesource.com/platform/system/ca-certificates/+/b033bf054847af514db9a57062b2eafc2ced5d3f/files/e071171e.0) for `ssd.jpl.nasa.gov` only. System trust and hostname checks stay in effect. Android 15 and later use system trust alone. Other domains follow platform rules.

`res/raw/sectigo_public_server_r46.crt` contains only the public X.509 certificate. Its DER SHA-256 is `7bb647a62aeeac88bf257aa522d01ffea395e0ab45c73f93f65654ec38f25a06`. Review this compatibility setting if the root is replaced or revoked.

## APIs and data

A small Kotlin agent calls OpenAI Responses, compatible Chat Completions or Anthropic Messages. A single request carries the original question and current screen state. The model can request only named queries, draft writes and page actions. Local code validates all arguments. Iris never opens a system shell, holds a device controller or independently issues GoTo, SYNC or exposure commands. Model replies and external text cannot expand tool permissions.

The authenticated encrypted pack supplies the character’s name, identity, forms of address, personal history and speaking style. Chat system messages, Responses instructions and the top-level Anthropic system field carry the same profile, including follow-up requests after a tool call. The user’s wording reaches the model unchanged. The assistant’s display name and art credits serve the UI only.

Without a build key the window shows **Basic Q&A (no character profile)**. Help with app operation remains available. When a key is configured but the profile cannot be authenticated or read, the app displays an error before sending a request.

### Local profile and Android Keystore

`.gitignore` excludes `secrets/iris-persona/soul.md`, `redactions.txt` and `bootstrap.key.b64`. After changing the profile, maintainers run the following script.

```powershell
.\scripts\Write-IrisPersonaPack.ps1
```

It encodes the profile and output filter terms as JSON and encrypts them with AES-256-GCM into `app/src/main/assets/iris/persona.pack`. `Build.ps1` reads `bootstrap.key.b64` and passes it to Gradle through a process environment variable to generate `BuildConfig`. End users need no password or manual decryption step.

The creator-approved pack defines the profile. Private filter terms stay on the device to check replies and tool arguments. Normal replies may mention the school, association and public identity. Leak detection blocks explicit private identifiers and verbatim runs of 64 significant characters from the profile.

The length in the packaged header counts ciphertext alone. Authenticated decryption must include the trailing 16-byte GCM tag. The device cache counts the tag in its length.

On first use the app performs these steps.

1. Read the encrypted APK resource and authenticate and decrypt it with the build bootstrap key.
2. Generate or reuse a non-exportable AES key in Android Keystore.
3. Encrypt the unpacked JSON with that device key in `noBackupFilesDir`.
4. For subsequent reads, decrypt the device-bound cache.

**The selected model provider can see the profile.** Local mode includes it in system instructions. A user with debugging or reverse-engineering skills can still inspect APK contents, bootstrap material, runtime memory and model requests. Local encryption reduces exposure in static files. It cannot provide the same runtime confidentiality as server-side handling.

Credentials are bound to the service address. Remembered keys are encrypted in a directory excluded from backups. Start a new topic before changing providers to avoid sending the previous conversation to the new service. Routine Q&A does not automatically upload exact coordinates, original images or local paths. Failed requests can be retried. Closing or disabling Iris does not replay old actions.

### Validate the pack with a real model

Build the instrumentation variant with the key matching the upstream `persona.pack`. Verify `irisPersonaLocalEnabled=True` in `.build-info.txt`. On a dedicated device, use an API approved to receive the profile and enable key retention. For OpenAI-compatible testing choose a model supporting both Chat and Responses.

`IrisPackInstrumentedTest#realProfileAnswersAnIndependentQuestion` sends through the chat panel. Pass the SHA-256 of `assets/iris/persona.pack` from the upstream release APK to AndroidJUnitRunner as `-e irisExpectedPackSha256`. The test checks the installed ciphertext first. Supply the question with `-e irisProfileQuestion` and a creator-approved public answer fragment with `-e irisExpectedFragment`. Pick a detail that cannot be inferred from the question, avatar or app name. Anthropic uses Messages only. OpenAI-compatible endpoints use both Responses and Chat Completions. Each protocol starts with an empty conversation. Every answer must match. The expected answer is checked only on the device. Ordinary regression runs skip this online test without those parameters.

`IrisPublicFeedsInstrumentedTest` tests public data sources separately. It goes online only with explicit arguments such as `-e irisPublicFeeds true` for all feeds or `-e irisPublicFeeds COMET_POSITION` for one. It uses a fixed sample location and comet 29P, without reading your observing site, model key or profile. For timeouts, check access to that source from the phone’s network.

## First-version acceptance checklist

1. Verify no avatar on a fresh installation or when disabled. Enter the address and key. Only **Choose model** requests the model list, with the assistant still off. Verify chat after **Connect and enable** succeeds, and immediate removal of the entry when disabled.
2. Find a feature in natural language and return. Select a local catalog recommendation and verify the same target in native Push-to.
3. Save twenty 30 s frames of M31, change to forty and verify target, count and exposure via **Open sequence**. Check reopening, export, device task state and migration of earlier drafts.
4. Check preview bounds in both orientations, touch input, red-light mode, large type, Back and global STOP. Record mock API checks, local regressions and personal API or hardware runs separately.
