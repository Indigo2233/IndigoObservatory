# Release process

Indigo Observatory release artifacts use a stable maintainer-controlled signing key.
The public repository and CI contain no production key material.

## One-time key setup

Create the key on an encrypted maintainer machine and keep at least two encrypted
backups in separate locations:

```powershell
keytool -genkeypair -v `
  -keystore indigo-observatory-release.jks `
  -alias indigo-observatory `
  -keyalg RSA -keysize 4096 -validity 10000
```

Configure the following secrets in the protected GitHub `release` environment:

- `ANDROID_RELEASE_KEYSTORE_BASE64`
- `ANDROID_RELEASE_STORE_PASSWORD`
- `ANDROID_RELEASE_KEY_ALIAS`
- `ANDROID_RELEASE_KEY_PASSWORD`
- `ANDROID_RELEASE_OLD_KEYSTORE_BASE64`
- `ANDROID_RELEASE_OLD_STORE_PASSWORD`
- `ANDROID_RELEASE_OLD_KEY_ALIAS`
- `ANDROID_RELEASE_OLD_KEY_PASSWORD`

The four `ANDROID_RELEASE_OLD_*` values hold the certificate used by `v1.0.6`.
`Build.ps1` creates an APK Signature Scheme v3 lineage at build time. Android 8
receives an APK Signature Scheme v2 signature from the legacy certificate, and
Android 9 or newer receives the maintainer certificate through the rotation
lineage. The build verifies the legacy SHA-256 fingerprint before producing the
installer. The maintainer certificate SHA-256 fingerprint is
`46a82d0f1ba2989f42448b7ef9845a8283a9a2cb8e8938bb49a7bae3a27aaa3a`.
The legacy `v1.0.6` certificate fingerprint is
`bc4b926780ae1826eb2b66c3c2bea99a546bac91f5bc9f6274547680cc86c374`.

The keystore Base64 value can be generated locally with:

```powershell
[Convert]::ToBase64String(
  [IO.File]::ReadAllBytes("indigo-observatory-release.jks")
) | Set-Clipboard
```

## Local maintainer workstation

The Windows maintainer workstation keeps its signing files outside the
repository:

- Current maintainer keystore:
  `%USERPROFILE%\.android\indigo-observatory-release.jks`, alias
  `indigo-observatory`, with the maintainer fingerprint listed above.
- Maintainer credential:
  `%USERPROFILE%\.android\indigo-observatory-release.credential.xml`. This is a
  PowerShell `PSCredential` file protected for the Windows user who created it.
  Import it with `Import-Clixml` under that same account. Its username is the
  key alias; its password is available to the build process without printing it.
- Legacy keystore:
  `%USERPROFILE%\.android\debug.keystore`, alias `androiddebugkey`, with the
  legacy fingerprint listed above. This particular file is part of the
  production signing lineage despite its filename. Preserve it; do not delete,
  regenerate, or replace it with another Android debug keystore.

`Build.ps1` and Gradle read release credentials from process environment
variables or Gradle properties; they do not automatically import the
`PSCredential` file. A new agent or shell may therefore have no
`ANDROID_RELEASE_*` variables while the local signing material remains
available. Check the files above and load the credential before concluding
that local signing is unavailable.

The maintainer values can be loaded into the current PowerShell process without
printing the password:

```powershell
$releaseCredential = Import-Clixml -LiteralPath (
  Join-Path $env:USERPROFILE ".android\indigo-observatory-release.credential.xml"
)
$releasePassword = $releaseCredential.GetNetworkCredential().Password
$env:ANDROID_RELEASE_KEYSTORE = Join-Path $env:USERPROFILE ".android\indigo-observatory-release.jks"
$env:ANDROID_RELEASE_KEY_ALIAS = $releaseCredential.UserName
$env:ANDROID_RELEASE_STORE_PASSWORD = $releasePassword
$env:ANDROID_RELEASE_KEY_PASSWORD = $releasePassword
```

For the legacy signer, set `ANDROID_RELEASE_OLD_KEYSTORE` to the local
`debug.keystore`, `ANDROID_RELEASE_OLD_KEY_ALIAS` to `androiddebugkey`, and set
the two legacy password variables from that keystore's configured credentials.
The maintainer `.credential.xml` stores only the current maintainer credential.
Do not print or commit any password. Gradle validates the maintainer key before
`Build.ps1` applies and verifies the rotation lineage.

## Build a release candidate

Build and sign locally using the configured maintainer and legacy credentials:

```powershell
.\Build.ps1 -Clean -Release -NonCommercial
```

The advanced sequencer is part of standard release builds:

```powershell
.\Build.ps1 -Release -NonCommercial
```

Performance builds pass `-PsequenceEnabled=false` so sequence UI work does not
affect benchmark measurements.

The build produces:

- the signed fixed-name release APK `IndigoObservatory_android.apk` and its
  `IndigoObservatory_android.apk.sha256` checksum;
- `IndigoObservatory_android.build-info.txt` containing version, commit,
  variant, timestamp, and hash;
- local versioned copies `IndigoObservatory_android_v<versionName>-build<versionCode>.apk`
  with matching `.sha256` and `.build-info.txt` provenance files.

Only the four fixed-name assets are uploaded to a GitHub Release. The versioned
files remain local and must not be added to the Release assets.

`Build.ps1` also passes a source build identity through `observatoryBuildId`.
The default identity contains the branch and commit, with `-dirty` appended when
tracked files have uncommitted changes. This keeps repeated local builds
incremental. Pass `-BuildId <value>` when a unique package identity is required.
The application records the generated `R.string.source_build_id` value at startup
and displays it under Settings / About. The same value is written as
`buildIdentity` in the build information file, alongside the build timestamp.
Keeping this frequently changing value in a resource lets identity-only rebuilds
skip Kotlin compilation. Direct Gradle builds can pass
`-PobservatoryBuildId=...`; otherwise they identify themselves as `development`.
For local iteration, pass `-SkipLint` to omit `lintVitalRelease`; run the full
release build before publication or validation.

GitHub Releases attach only those installer artifacts. Application and Stellarium
source stay in this repository at the release tag; do not upload
`IndigoObservatory_Source_*.zip` or `StellariumWebEngine_*.zip`.

The optional `Android Release Candidate` workflow uploads a 14-day candidate
artifact and does not publish a GitHub Release. Publication remains a separate
go/no-go decision after validation.

## Nightly builds

`.github/workflows/android-nightly.yml` runs every day at 18:00 UTC (02:00
Asia/Shanghai) and can be dispatched manually from `main`. It builds the current
`main` as a release-signed nightly using the protected `release` environment
credentials and uploads these files as a GitHub Actions artifact:

- the versioned `IndigoObservatory_android_v<versionName>-build<versionCode>.apk`;
- the latest-name `IndigoObservatory_android.apk`;
- the matching `.sha256` checksum and `.build-info.txt`;
- `nightly-info.txt` with the workflow run number, source commit and generation time.

Artifacts are retained for 14 days. Nightly builds do not create or modify a
GitHub Release and are not exposed by `/releases/latest` or `update.json`.
Download a build from the corresponding workflow run on the repository Actions
page. The source commit and signing fingerprints are recorded in the build
information file.

## Publish a release

After the go/no-go gates pass, run `scripts/Write-UpdateManifest.ps1` against the
local signed build and the intended release tag. Create the GitHub Release at
the verified source commit and attach exactly four assets:

- `IndigoObservatory_android.apk`;
- `IndigoObservatory_android.apk.sha256`;
- `IndigoObservatory_android.build-info.txt`;
- `update.json`.

The manifest points `apkUrl` to the fixed-name APK. Do not upload versioned
APK, checksum, or build-information files to the release. The
`Android Release Publish` workflow remains available for explicit manual use;
publishing a tag does not start a GitHub build when the release commit includes
the updated manual-only workflow configuration.

`Write-UpdateManifest.ps1` rejects debug variants, missing Stellarium assets,
enabled sequence entry points, and unexpected current or legacy certificate
fingerprints before publication.

The in-app updater reads `update.json` from the newest published release, so a
release without the manifest is not distributed to existing installations.
See `docs/APP_UPDATE.md` for the manifest format and verification steps.

## Go/no-go gates

- Android CI passes for the exact release commit.
- The APK certificate matches the stored production certificate fingerprint.
- Android 8 verification reports the `v1.0.6` certificate and Android 9+
  verification reports the maintainer certificate.
- Version code is greater than every published build.
- Required rows in `docs/testing/HARDWARE_SMOKE_TESTS.md` have dated evidence.
- Camera, mount, guide, accessory, STOP, reconnect, and permission paths pass on
  the affected hardware families.
- The fixed-name APK, checksum, build information, and `update.json` are uploaded
  together, with no versioned duplicates.
- Release notes state unresolved hardware coverage and phone-solver validation.

## R8 status

R8 remains disabled for release builds until ZWO, QHY, ToupTek, Player One, JNI,
and accessory paths pass the hardware matrix with shrinking enabled. Native entry
points and vendor SDK reflection make build-only validation insufficient. Enabling
R8 requires a dedicated release candidate and recorded hardware regression results.
