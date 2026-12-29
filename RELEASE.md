# Release guide

How to build, sign and ship CarReadout, plus the checks that must pass before an APK goes out.
Android 8.0 (API 26) and above.

---

## Contents

- [Versioning](#versioning)
- [Build types](#build-types)
- [Create a signing key](#create-a-signing-key)
- [Configure signing](#configure-signing)
- [Build a release APK](#build-a-release-apk)
- [Build an App Bundle](#build-an-app-bundle)
- [Release checklist](#release-checklist)
- [Install and smoke-test](#install-and-smoke-test)
- [What ships in the APK](#what-ships-in-the-apk)
- [Rollback](#rollback)

---

## Versioning

| Field | Location | Current |
| --- | --- | --- |
| `versionCode` | `app/build.gradle.kts` | `15` |
| `versionName` | `app/build.gradle.kts` | `1.10.0` |

`versionCode` must increase for every upload. `versionName` is user-visible and should follow
`MAJOR.MINOR.PATCH`:

- **MAJOR** — incompatible data migration or removed feature.
- **MINOR** — new capability (new transport, new report section).
- **PATCH** — bug fix with no schema change.

The debug variant appends `-debug` to the name and `.debug` to the application id, so both builds can
be installed side by side.

---

## Build types

| | Debug | Release |
| --- | --- | --- |
| Application id | `com.carreadout.app.debug` | `com.carreadout.app` |
| Version name | `1.0.0-debug` | `1.0.0` |
| R8 / minify | off | **on** |
| Resource shrinking | off | **on** |
| Signing | debug key | **your release key** |
| Output | `app/build/outputs/apk/debug/` | `app/build/outputs/apk/release/` |

R8 is enabled for release. `proguard-rules.pro` keeps Room, Kotlin metadata and Compose-relevant
classes; review it whenever you add a reflection-based dependency.

### App store build

`gradle :app:assembleStore` makes `app/build/outputs/apk/store/app-store.apk`: the release build with the same id and
key, but without the GitHub updater and the `REQUEST_INSTALL_PACKAGES` permission, because the store delivers updates.
Upload this one to app stores and the normal release APK to GitHub. The stores need a privacy policy: `PRIVACY.md`.

---

## Create a signing key

Do this **once**. Losing the key, or its password, means you can never update the app on phones that
installed it: people would have to uninstall and lose their data. Keep two copies (for example the PC and
a pen drive or private cloud folder).

Run in PowerShell. keytool asks for a password: choose a long one and write it down somewhere safe.

```powershell
keytool -genkeypair -v -keystore D:/dev/keystores/carreadout-release.jks -alias carreadout -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=CarReadout"
```

`*.jks` and `keystore.properties` are already in `.gitignore`. Never commit them: this repository is public.

---

## Configure signing

`app/build.gradle.kts` already reads the key from `keystore.properties` at the project root. Copy the example
and fill in the passwords you chose:

```powershell
Copy-Item keystore.properties.example keystore.properties
notepad keystore.properties
```

```properties
storeFile=D:/dev/keystores/carreadout-release.jks
storePassword=<your password>
keyAlias=carreadout
keyPassword=<your password>
```

Without `keystore.properties` the release build still compiles, but the APK is unsigned
(`app-release-unsigned.apk`) and cannot be installed.

---

## Build a release APK

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk

./gradlew clean :app:assembleRelease
```

Output:

```
app/build/outputs/apk/release/app-release.apk
```

Verify it is signed and aligned:

```bash
# Signature
apksigner verify --verbose app/build/outputs/apk/release/app-release.apk

# Or with the build-tools zipalign check
zipalign -c -v 4 app/build/outputs/apk/release/app-release.apk
```

`apksigner` must report `Verifies` with scheme v1/v2/v3 as configured. A release APK that fails
verification will be rejected by Play and by most sideload flows.

---

## Build an App Bundle

For Play distribution:

```bash
./gradlew :app:bundleRelease
```

Output: `app/build/outputs/bundle/release/app-release.aab`.

Play re-signs with an upload key; keep your keystore for the upload certificate. Test the bundle
locally with `bundletool` before uploading if the build config changes.

---

## Release checklist

Run in order. Do not skip the test step.

- [ ] **Tests green** — `./gradlew :app:testDebugUnitTest`, expect all passed (446 at the last run).
- [ ] **Lint clean enough** — `./gradlew :app:lintRelease`; resolve errors, review warnings.
- [ ] **Version bumped** — `versionCode` incremented, `versionName` updated.
- [ ] **Schema checked** — if Room entities changed, a migration exists and `app/schemas/` is updated.
- [ ] **Demo path verified** — install the release APK, run a demo scan, export CSV and PDF.
- [ ] **Share path verified** — the share sheet opens and carries the correct filename.
- [ ] **Permissions reviewed** — no new permission added without a matching manifest rationale.
- [ ] **Privacy copy reviewed** — Settings text still matches actual behaviour.
- [ ] **Docs updated** — README, SUPPORTED_PIDS, ADAPTER_COMPATIBILITY, TEST_RESULTS.
- [ ] **Keystore backed up** — and *not* committed.
- [ ] **APK signed** — `apksigner verify` passes.
- [ ] **ProGuard survival** — release build opens, scans and exports (R8 can strip reflection targets).
- [ ] **No secrets in the build** — `git status` clean of keystores and properties files.

---

## Install and smoke-test

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

Smoke test on a clean install (uninstall first to drop old data if testing migrations):

1. Launch → first-run screen appears.
2. **Try demo mode** → pick a scenario → Start.
3. Home shows live gauges labelled **DEMO**.
4. Live tab lists parameters; search and filter respond.
5. Codes → Run scan → codes/readiness appear.
6. Clear codes → confirm → re-read reports what changed.
7. Settings → CSV snapshot → Share file → chooser opens with the right name.
8. History → per-scan PDF → opens and renders.
9. Rotate the device mid-scan; the connection and data survive.

For a real adapter, follow [README → Connecting to a real car](README.md#connecting-to-a-real-car).

---

## What ships in the APK

- Kotlin/Compose app, ~14 MB debug / smaller release after R8 and resource shrinking.
- No analytics, no crash reporter, no ad SDK, no network client beyond the adapter's TCP socket.
- No paid SDK. PDF is generated with Android's `PdfDocument`.
- All persistence is local Room + DataStore.

Permissions declared and why:

| Permission | Reason |
| --- | --- |
| `BLUETOOTH`, `BLUETOOTH_ADMIN` (≤ API 30) | Classic discovery/pairing |
| `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT` (API 31+) | Modern BT permissions |
| `ACCESS_FINE_LOCATION` (≤ API 30) | Required by Android for BT discovery on older versions |
| `INTERNET` | Wi-Fi adapter TCP link |
| `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE` | Detect/describe the adapter network |
| USB host feature (manifest) | Enumerate USB adapters |

Nothing requests background location, contacts, storage or telephony.

---

## Rollback

- **Play:** halt the rollout; publish the previous `versionCode` with a higher code than the bad one.
- **Sideload:** reinstall the previous APK; Room uses `fallbackToDestructiveMigrationOnDowngrade`, so a
  downgrade drops and recreates tables rather than crashing. Warn users that local history is lost on a
  downgrade.
- **Data:** there is no cloud copy. Back up the device before destructive testing.

---

## Related documents

- [README.md](README.md) — features and usage
- [ARCHITECTURE.md](ARCHITECTURE.md) — schema and storage model
- [TEST_RESULTS.md](TEST_RESULTS.md) — what the checklist's test step covers
- [ADAPTER_COMPATIBILITY.md](ADAPTER_COMPATIBILITY.md) — real-adapter smoke test detail
