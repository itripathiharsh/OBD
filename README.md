# AutoPilot Intelligence

[![Download APK](https://img.shields.io/badge/Download-APK%20(v1.5.0--debug)-brightgreen?logo=android)](https://github.com/itripathiharsh/OBD/releases/download/v1.5.0-debug/app-debug.apk)

> **Direct APK Download:** [app-debug.apk (v1.5.0-debug, Android 8.0+)](https://github.com/itripathiharsh/OBD/releases/download/v1.5.0-debug/app-debug.apk) · [All Releases](https://github.com/itripathiharsh/OBD/releases/tag/v1.5.0-debug)

A generic OBD-II diagnostic app for Android, built with Kotlin and Jetpack Compose.

AutoPilot talks to a standard **ELM327-compatible adapter** over Bluetooth Classic, Bluetooth LE,
Wi-Fi or USB, reads the vehicle's live parameters and fault codes, and keeps an offline history on
the phone. It supports **generic OBD-II only** (SAE J1979 / ISO 15031-5) — no manufacturer-specific
modules.

> **Status: 1.5.0, a test version.** Checked in the built-in demo mode and with a simulated Wi-Fi adapter. **Not yet tested against
> a physical adapter or a real car** — see [Known limitations](#known-limitations).

---

## Contents

- [What it does](#what-it-does)
- [Build and install](#build-and-install)
- [Using the app](#using-the-app)
- [Connecting to a real car](#connecting-to-a-real-car)
- [Demo mode](#demo-mode)
- [Data integrity rules](#data-integrity-rules)
- [Project layout](#project-layout)
- [Tests](#tests)
- [Known limitations](#known-limitations)
- [Documentation index](#documentation-index)

---

## What it does

| Area | Behaviour |
| --- | --- |
| **Connect** | Bluetooth Classic (SPP), BLE, Wi-Fi TCP, USB (enumerated, driver not bundled), Demo |
| **Adapter init** | `ATZ`, `ATE0`, `ATL0`, `ATS0`, `ATH0`, `ATSP0`, firmware/voltage read, protocol detection |
| **Handshake gate** | Reports `CONNECTED` only after init **and** a valid `0100` reply from the vehicle |
| **PID discovery** | Probes the eight standard support bitmaps and decodes the returned set |
| **Live data** | 194 values from 129 sensor requests, searchable/sortable explorer, pinning, sparkline charts |
| **Dashboards** | Engine speed, speed, coolant, module voltage, load, fuel level, trims, intake |
| **Diagnostics** | Stored / pending / permanent codes, freeze frame, readiness monitors |
| **Used-car check** | 8 guided steps: papers, body, tyres, engine bay, scan, idle, cabin, measured test drive. Scores, photos, PDF, and a comparison of up to 3 cars. Each line says whether the car or a person checked it |
| **Guided tests** | In the used-car check, for any make: pedal sweep with the engine off, catalyst and oxygen sensors at steady speed, petrol compared with CNG or LPG. |
| **Maker codes** | Your own maker-specific codes: typed in or imported from a Torque CSV file. None are built in, because makers do not publish them. The app only reads and blocks codes that write. |
| **Clear codes** | Explicit confirmation dialog, then a re-read to verify what actually happened |
| **Trips** | Every drive is logged with a report card. Its sensor data is saved too (last 30 trips by default; a trip marked Keep stays). Each trip is compared with your earlier trips of the same kind (short, city, mixed, highway), with charts. "Car health over trips" follows charging voltage, warm-up time, running temperature, fuel trim and idle over many drives |
| **History** | Every scan, clear event and connection timestamped locally |
| **Reports** | CSV snapshot / windowed CSV, multi-section PDF with a limitations page |
| **Settings** | Theme, units, retention, haptics, verbose adapter log, vehicle profiles |
| **Privacy** | Everything stays in app-private storage; readings are never uploaded. Online VIN lookup is off unless you turn it on |

62 generic DTCs have plain-language descriptions in the built-in library; codes outside it
are still decoded and shown, just without a canned explanation.

---

## Build and install

### Requirements

- JDK 17
- Android SDK with platform 36
- Gradle 8.14.6 (a wrapper is included)

### Build

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk

# No Gradle wrapper is checked in: use a local Gradle 8.14+ (`gradle :app:assembleDebug`)
gradle :app:assembleDebug
```

The APK is written to:

```
app/build/outputs/apk/debug/app-debug.apk
```

### Install

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug build uses the application id `com.autopilot.obd.debug`, so it can sit next to a
release build on the same phone.

`minSdk` is 26 (Android 8.0), `targetSdk` and `compileSdk` are 36.

For a release build see [RELEASE.md](RELEASE.md). **No signing key is included in this repository.**

---

## In-app updates

The app checks this repository's GitHub releases when you open it or come back to it, and every hour while it stays open, but not while a car is connected (and from
**Settings › App updates › Check for updates**). When a newer version exists it shows a popup with the
release notes; **Update now** downloads the APK and opens Android's installer. Android does not let a
side-loaded app replace itself silently, so the user confirms the install with one tap (the first time,
Android also asks to allow AutoPilot to install apps). Data is kept.

To publish an update:

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Build with the same signing key as earlier releases (`gradle :app:assembleDebug` on the same machine).
3. Create a GitHub release tagged `v<versionName>` (for example `v1.5.0-debug`) with the APK attached:
   `gh release create v1.5.0-debug app/build/outputs/apk/debug/app-debug.apk --title "..." --notes "..."`

The tag's numbers are compared with the installed version; suffixes such as `-debug` are ignored.

## Using the app

Five tabs along the bottom:

| Tab | Purpose |
| --- | --- |
| **Home** | Live instruments, engine health summary, entry point to the diagnostic centre |
| **Live** | Every supported PID: search, category filter, sort, pin to top, tap for a chart |
| **Codes** | Diagnostic centre: scan, stored/pending/permanent codes, freeze frame, readiness, clear |
| **History** | Past scans and clear events per vehicle, with per-scan PDF export |
| **Settings** | Units, theme, retention, vehicle profiles, exports, adapter diagnostics |

**First run:** choose *Try demo mode* to see the app work without hardware, or pick a transport on
the Connection screen to use a real adapter.

---

## Connecting to a real car

### Bluetooth Classic (most ELM327 clones)

1. Plug the adapter into the OBD-II port under the dashboard (ignition off).
2. Turn the ignition to **ON** (engine running is also fine, but codes are only reliable with the
   ignition on).
3. Pair the adapter in **Android Settings → Bluetooth**. The default PIN on most clones is `1234`
   or `0000`.
4. In AutoPilot: **Connection → BT Classic → Find paired adapters**, then tap your adapter.

### Bluetooth LE

BLE adapters do not appear in the normal pairing list. Use **Connection → BLE → Scan**, then tap the
adapter. A BLE adapter must expose a serial-style characteristic; some cheap ones do not, and those
will fail with a clear error rather than hanging.

### Wi-Fi

1. Join the adapter's access point from Android Wi-Fi settings (usually `WIFI_OBDII` or similar).
2. In AutoPilot: **Connection → Wi-Fi**, confirm the host and port (default `192.168.0.10:35000`),
   and connect.

Android may warn that the network has no internet access — that is expected and correct.

### USB

The app enumerates USB devices and shows their interfaces, but **does not bundle a USB serial
driver**. A USB ELM327 will usually be listed and then reported as unsupported. Use Bluetooth or
Wi-Fi instead unless you are prepared to add a driver.

### If the connection fails

| Symptom | Likely cause |
| --- | --- |
| `UNABLE TO CONNECT` | Ignition off, adapter not fully seated, or wrong protocol |
| `BUS INIT ERROR` | Adapter negotiated a protocol the car does not speak; reconnect |
| `NO DATA` on some PIDs | Normal — that parameter is not implemented by this vehicle |
| `?` in the log | Clone firmware rejected an AT command; the app notes it as a warning |
| Timeouts | Adapter is slow or already talking to another app; close other OBD apps |

---

## Demo mode

Demo mode is a real `ObdAdapter` implementation. It answers AT and OBD commands in text, so the same
ELM327 client, response parser, PID decoders, scheduler, database and UI state run as they do for
hardware. Values are simulated by a small vehicle model with eight scenarios:

- Petrol · normal operation
- Diesel · normal operation
- Petrol · high coolant temperature
- Petrol · low voltage (P0562)
- Petrol · high fuel trims
- Petrol · misfire (P0303)
- Petrol · rough idle (P0507, pending)

Everything produced in demo mode is labelled **DEMO**: on the Home header, on each instrument card,
in the CSV preamble (`# data_source=DEMO`), in each CSV row (`data_source` column) and on the PDF.
Demo vehicle profiles are named `Demo · <scenario>`.

Switching scenario creates a fresh vehicle profile rather than overwriting the previous demo
vehicle, so history from two scenarios never mixes.

---

## Data integrity rules

These are product rules, not implementation details, and the tests enforce several of them.

1. **Unsupported is never zero.** A PID the vehicle does not implement has no value. The UI shows
   *Not supported*, never `0`.
2. **Status is explicit.** Every reading carries `SUPPORTED`, `UNSUPPORTED`, `AVAILABLE`,
   `UNAVAILABLE`, `STALE`, `ESTIMATED` or `ERROR`.
3. **`CONNECTED` means something.** It is only reported after the init sequence passes and the
   vehicle answers a real request.
4. **No invented values.** PID decoders return `null` when the response is too short for the
   formula.
5. **Clearing codes proves nothing.** The app re-reads the ECU afterwards, reports what actually
   changed, and states plainly that permanent codes are not removed by Service 04 and that a
   cleared code is not a fixed fault.
6. **Units are presentation-only.** Stored telemetry, CSV and PDF always use metric SI so history
   stays comparable; the unit setting changes what the screens show.
7. **Readings never leave the device by themselves.** There is no account and no analytics. The app goes online only to
   check GitHub for updates, and to look up the VIN at the US NHTSA if you turn that on. A file leaves only when you tap
   *Share*.

---

## Project layout

Single Gradle module (`:app`), package `com.autopilot.obd`.

```
app/src/main/java/com/autopilot/obd/
├── communication/     transports (Bluetooth Classic, BLE, Wi-Fi, USB), manager
├── core/              models, errors, units, permissions, logging
├── database/          Room database, entities, DAOs
├── di/                manual dependency container
├── diagnostics/       DTC parsing/library, readiness, freeze frame
├── obd/               ELM327 client, command queue, ISO-TP, PID discovery
├── reports/           CSV and PDF writers
├── telemetry/         scheduler, buffer, PID registry, decoding, repository
├── testing/simulator/ demo vehicle simulator
├── ui/                Compose screens, view model, theme, components
└── vehicle/           repositories (vehicles, settings)
```

Dependency injection is manual (`AppContainer` + `ServiceLocator`) rather than Hilt, to keep the
dependency surface small. See [ARCHITECTURE.md](ARCHITECTURE.md) for the reasoning.

---

## Tests

```bash
./gradlew :app:testDebugUnitTest
```

320 JVM unit tests, no device required. Main suites:

| Suite | Covers |
| --- | --- |
| `ElmResponseParserTest` | Echo handling, error keywords, headers, partial data |
| `CommandQueueTest` | Serial execution, timeouts, failure isolation, stats |
| `PidDecoderTest` | SAE formulas, empty-payload safety, O2 position mapping |
| `PidBitmapDecoderTest` | Support bitmaps, range chaining, `describe` |
| `IsoTpAssemblerTest` | Multi-frame VIN, headers, ECU selection |
| `DtcParserTest` | CAN/legacy shapes, padding, systems, services 03/07/0A |
| `ReadinessDecoderTest` | Monitor bits, spark vs compression, MIL byte isolation |
| `CsvReportWriterTest` | BOM, stable header, quoting, stored export (Robolectric) |
| `DatabasePersistenceTest` | Scan/code/monitor persistence, readiness summary, telemetry window |
| `AccuracyFixesTest`, `LiveAnalyzerTest`, `MetricKnowledgeTest` | Mileage, fuel, health and range rules |
| `FaultScanHonestyTest` | Two control units, failed scans, refused clears |
| `ConnectionFixesTest`, `SessionFixesTest` | Dropped, silent and changed cars |
| `MigrationTest` | Updating the app keeps the data |
| `InspectionRulesTest`, `InspectionControllerTest` | Used-car scores and verdicts, test drive, photos, refusing another car |
| `GuidedTestsTest` | Catalyst, pedal, gas-kit, misfire, cold-start and pressure rules |
| `MakerCodesTest` | Formulas, import, reading only, putting the adapter back |
| `TripInsightsTest` | Trip kinds, like-with-like comparison, health trends, signal measuring |

Current result: **320 passed, 0 failed**. Full detail in
[TEST_RESULTS.md](TEST_RESULTS.md).

---

## Known limitations

- **No real-hardware verification.** Every finding below comes from demo mode, unit tests and an
  emulator. No ELM327 adapter or car was available in the build environment.
- **Trip comparison needs history.** A trip is compared only once there are 3 earlier trips of the same kind; health trends need 6 trips. Fuel economy differs with traffic, load and AC, which the app cannot see, so one bad trip is not a fault.
- **Trip recordings use storage:** about 3-4 MB per hour of driving in demo mode (a real adapter reads slower, so less).
- **USB serial is not implemented** — devices are listed and then reported unsupported.
- **Generic OBD-II only.** No ABS, SRS, body or manufacturer modules.
- **Exports stay metric.** CSV, PDF and stored telemetry do not follow the unit setting. This is deliberate.
- **Freeze frame is stored as a flattened payload string**, not one row per parameter.
- **PDF text is glyph outlines** (how Android's `PdfDocument` writes text), so the PDF is readable by
  people and printers but not selectable/extractable by scripts. CSV is the machine-readable route.
- **Android versions differ** in chooser behaviour for sharing; the app grants URI permission
  explicitly via `clipData`, which is the compatible path.
- Emulator instability during development occasionally truncated a cache file mid-write; this was a
  test-environment artifact, not app behaviour.

---

## Documentation index

- [ARCHITECTURE.md](ARCHITECTURE.md) — layers, threading, data flow, key decisions
- [SUPPORTED_PIDS.md](SUPPORTED_PIDS.md) — every parameter, formula, unit and category
- [ADAPTER_COMPATIBILITY.md](ADAPTER_COMPATIBILITY.md) — transports, init sequence, troubleshooting
- [RELEASE.md](RELEASE.md) — signing, versioning, release checklist
- [TEST_RESULTS.md](TEST_RESULTS.md) — test inventory, results, manual verification log
