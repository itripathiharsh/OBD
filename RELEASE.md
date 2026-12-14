# Release guide

How to build, sign and ship AutoPilot Intelligence, plus the checks that must pass before an APK goes
out. Version 1.0.0 targets Android 8.0 (API 26) and above.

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
| `versionCode` | `app/build.gradle.kts` | `1` |
| `versionName` | `app/build.gradle.kts` | `1.0.0` |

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
| Application id | `com.autopilot.obd.debug` | `com.autopilot.obd` |
| Version name | `1.0.0-debug` | `1.0.0` |
| R8 / minify | off | **on** |
| Resource shrinking | off | **on** |
| Signing | debug key | **your release key** |
| Output | `app/build/outputs/apk/debug/` | `app/build/outputs/apk/release/` |

R8 is enabled for release. `proguard-rules.pro` keeps Room, Kotlin metadata and Compose-relevant
classes; review it whenever you add a reflection-based dependency.

---

## Create a signing key

Do this **once** and keep the keystore out of version control. Losing it means you cannot update the
app on devices that installed it.

```bash
keytool -genkeypair -v \
  -keystore autopilot-release.jks \
  -alias autopilot \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=AutoPilot Intelligence, O=AutoPilot, C=GB"
```

Store `autopilot-release.jks` somewhere safe and back it up. Add it to `.gitignore`:

```
*.jks
*.keystore
keystore.properties
local.properties
```

---

## Configure signing

Do **not** commit passwords. Put them in a `keystore.properties` file at the project root (ignored by
git) and read it from Gradle.

`keystore.properties`:

```properties
storeFile=../autopilot-release.jks
storePassword=********
keyAlias=autopilot
keyPassword=********
```

Then add this **before** the `android { }` block in `app/build.gradle.kts` (or in the root build file):

```kotlin
import java.util.Properties

val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    signingConfigs {
        create("release") {
            if (keystoreProps.isNotEmpty()) {
                storeFile = rootProject.file(keystoreProps["storeFile"] as String)
                storePassword = keystoreProps["storePassword"] as String
                keyAlias = keystoreProps["keyAlias"] as String
                keyPassword = keystoreProps["keyPassword"] as String
            }
        }
    }
    buildTypes {
        release {
            // existing release config stays as-is
            signingConfig = signingConfigs.findByName("release")
        }
    }
}
```

The `if (keystoreProps.isNotEmpty())` guard lets CI and contributors build the release variant
unsigned when no key is present, instead of failing the whole build.

> This repository ships **without** a signing key or `keystore.properties`. You must create both.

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

- [ ] **Tests green** — `./gradlew :app:testDebugUnitTest`, expect all passed (304 at the last run).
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
