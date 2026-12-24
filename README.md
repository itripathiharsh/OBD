# CarReadout

[![Download APK](https://img.shields.io/badge/Download-latest%20APK-brightgreen?logo=android)](https://github.com/itripathiharsh/OBD/releases/latest)

> **Download:** the APK is attached to the [latest release](https://github.com/itripathiharsh/OBD/releases/latest) (Android 8.0+).
>
> **Coming from AutoPilot Intelligence (1.7.0 or older)?** The app was renamed to CarReadout in 1.8.0 and is now a signed
> release build with its own id, so it installs as a **separate app** and the old one cannot update itself to it. To keep your
> data: in the old app, More → Settings → Backup → Back up (needs 1.6.0 or newer); install CarReadout; then Restore that file. Uninstall the old app afterwards.

A generic OBD-II diagnostic app for Android, built with Kotlin and Jetpack Compose.

CarReadout talks to a standard **ELM327-compatible adapter** over Bluetooth Classic, Bluetooth LE,
Wi-Fi or USB, reads the vehicle's live parameters and fault codes, and keeps an offline history on
the phone. It supports **generic OBD-II only** (SAE J1979 / ISO 15031-5) — no manufacturer-specific
modules.

> **Status: 1.9.1.** Checked in the built-in demo mode and with a simulated Wi-Fi adapter. **Not yet tested against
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
| **Opening** | A short "Have a safe journey" animation when the app opens. The sky follows the phone clock: morning 5 to 9, day 9 to 17, evening 17 to 19, night otherwise. A tap skips it. It does not play when a drive is running, when a notification opens the app, or when animations are off on the phone |
| **Connect** | Bluetooth Classic (SPP), BLE, Wi-Fi TCP, USB OTG (FTDI, CH340/CH341, CP210x, PL2303, CDC-ACM), Demo |
| **Adapter ability** | Rates the connected adapter (High-end / Standard / Basic) from its firmware, the setup commands it accepted, its real speed and failure rate. Features a weak adapter cannot do reliably are limited or switched off, with the reason shown |
| **Adapter init** | `ATZ`, `ATE0`, `ATL0`, `ATS0`, `ATH0`, `ATSP0`, firmware/voltage read, protocol detection |
| **Handshake gate** | Reports `CONNECTED` only after init **and** a valid `0100` reply from the vehicle |
| **PID discovery** | Probes the eight standard support bitmaps and decodes the returned set |
| **Live data** | 194 values from 129 sensor requests, searchable/sortable explorer, pinning, sparkline charts |
| **Dashboards** | Engine speed, speed, coolant, module voltage, load, fuel level, trims, intake. The Home tiles can be chosen and reordered (up to 12, only sensors the car reports) |
| **Diagnostics** | Stored / pending / permanent codes, freeze frame, readiness monitors |
| **New vehicle check** | Pre-delivery inspection of a new car or two-wheeler, for India. A walk around the vehicle with only the checks that fit its fuel and equipment, on two visits: before registration and on delivery day. Result is accept, accept after written repairs, or do not accept, without a score. Photos with date, time and VIN in the PDF, a message to the dealer, an optional fault scan with **engine tests measured by the app** (cold start, battery, charging, warm-up, idle, mixture, misfires, accelerator, catalyst, petrol against gas, and a measured drive), and a 10-minute version. English and Hindi |
| **Used-car check** | 8 guided steps: papers, body, tyres, engine bay, scan, idle, cabin, measured test drive. Scores, photos, PDF, and a comparison of up to 3 cars. Each line says whether the car or a person checked it |
| **Guided tests** | In the used-car and the new vehicle check, for any make: pedal sweep with the engine off, catalyst and oxygen sensors at steady speed, petrol compared with CNG or LPG. |
| **Maker codes** | Your own maker-specific codes: typed in or imported from a Torque CSV file. None are built in, because makers do not publish them. The app only reads and blocks codes that write. |
| **Clear codes** | Explicit confirmation dialog, then a re-read to verify what actually happened |
| **Driving coach** | Live tips (spoken if you want, by kind: engine, gears, fuel, safety) and scores per trip: eco, safety, gear changes, pedal smoothness, anticipation, and an overall driver score. Week-by-week trends and badges |
| **Gears** (manual cars) | The car does not report its gear, so the app learns each gear from speed per 1,000 rpm over your own drives. It then shows the gear, says when to change up ("Shift up to 4th") or down, judges each change up (early, right, late; hard acceleration and hills are not judged), catches risky changes down, riding the clutch and rolling in neutral, and times rev-matching on fast adapters. Gives the change-up rpm and speed for every gear of your car |
| **Phone sensors** (optional) | Gyroscope for sideways g in bends (works however the phone sits in its holder), air-pressure sensor for hills. No permission needed; only the results are kept |
| **Trips** | Every drive is logged with a report card. Its sensor data is saved too (last 30 trips by default; a trip marked Keep stays). Each trip is compared with your earlier trips of the same kind (short, city, mixed, highway), with charts. "Car health over trips" follows charging voltage, warm-up time, running temperature, fuel trim and idle over many drives |
| **Connecting** | One tap to the adapter used last (Home and Connect screen); tries it when the app opens; optional start in the background when the phone joins the car's Bluetooth (stereo or hands-free), with a "Connected" notification while the app is in the background |
| **Fuel log** | Fill-ups with odometer, litres or kg, price. Real mileage from full tank to full tank (top-ups and missed fills handled), cost per km, and how far the engine-sensor estimate is off |
| **Service and papers** | Oil, filters, brake fluid, tyres, battery, plus insurance and PUC expiry. Due by km or date, whichever comes first, with notifications. The odometer follows logged trips, and the car's own odometer where it reports one |
| **New-fault alert** | While connected to a real car, codes are checked 45 s after connecting and then every 10 minutes; a code not seen before gives a notification |
| **GPS route** (optional, off by default) | Records the trip's path with the phone's GPS, draws it, compares distance with the car's, and checks the speedometer. Shared as a GPX file |
| **History** | Every scan, clear event and connection timestamped locally |
| **Reports** | CSV snapshot / windowed CSV, multi-section PDF with a limitations page, trip report as PDF or CSV. Exports follow the unit setting and say which units they use |
| **Backup** | Everything (trips, scans, recordings, fuel log, reminders, new-vehicle and used-car checks, settings) to one ZIP file the user places; restore checks the file before replacing anything |
| **Language** | English and Hindi. Hindi covers tabs, headings, buttons and the first-time guide; other text stays English |
| **Crash reports** | Saved on the phone; offered for sharing on the next start. Nothing is sent automatically |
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

The debug build uses the application id `com.carreadout.app.debug`, so it can sit next to a
release build on the same phone.

`minSdk` is 26 (Android 8.0), `targetSdk` and `compileSdk` are 36.

For a release build see [RELEASE.md](RELEASE.md). **No signing key is included in this repository.**

---

## In-app updates

The app checks this repository's GitHub releases when you open it or come back to it, and every hour while it stays open, but not while a car is connected (and from
**Settings › App updates › Check for updates**). When a newer version exists it shows a popup with the
release notes; **Update now** downloads the APK and opens Android's installer. Android does not let a
side-loaded app replace itself silently, so the user confirms the install with one tap (the first time,
Android also asks to allow CarReadout to install apps). Data is kept.

To publish an update:

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Build the signed release with the CarReadout key (`gradle :app:assembleRelease`; see [RELEASE.md](RELEASE.md)). Never publish a debug build again: the app refuses an update signed with another key.
3. Rename the APK to `CarReadout-<versionName>.apk` and create a GitHub release tagged `v<versionName>` (for example `v1.8.0`) with only that APK attached:
   `gh release create v1.8.0 CarReadout-1.8.0.apk --title "..." --notes "..."`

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
4. In CarReadout: **Connection → BT Classic → Find paired adapters**, then tap your adapter.

### Bluetooth LE

BLE adapters do not appear in the normal pairing list. Use **Connection → BLE → Scan**, then tap the
adapter. A BLE adapter must expose a serial-style characteristic; some cheap ones do not, and those
will fail with a clear error rather than hanging.

### Wi-Fi

1. Join the adapter's access point from Android Wi-Fi settings (usually `WIFI_OBDII` or similar).
2. In CarReadout: **Connection → Wi-Fi**, confirm the host and port (default `192.168.0.10:35000`),
   and connect.

Android may warn that the network has no internet access — that is expected and correct.

### USB

Plug the adapter into the phone with a USB OTG cable, then Connect → USB devices. Android asks to allow
access once. The app drives the adapter's USB chip with the open-source usb-serial-for-android library
(MIT): FTDI, CH340/CH341, CP210x, Prolific PL2303 and CDC-ACM. The serial speed is found by trying
38400, 115200, 9600, 230400 and 500000 baud with `ATI`. **Not yet tried with a real USB adapter.**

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

Single Gradle module (`:app`). Kotlin package `com.autopilot.obd` (kept from the old name); application id `com.carreadout.app`.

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

446 JVM unit tests, no device required. `./gradlew :app:connectedDebugAndroidTest` adds one test that needs a phone or
emulator: it writes the new-vehicle PDF in both languages and opens every page. Main suites:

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
| `NewVehicleTest`, `NewVehicleControllerTest` | New-vehicle checklist, verdict rules, scan judgement, photo stamps, Hindi for every check and label |
| `NewTestsTest`, `NewLiveTestsTest` | Engine tests of the new vehicle check: every rule, saving, and complete runs on simulated cars in real time |
| `InspectionRulesTest`, `InspectionControllerTest` | Used-car scores and verdicts, test drive, photos, refusing another car |
| `GuidedTestsTest` | Catalyst, pedal, gas-kit, misfire, cold-start and pressure rules |
| `MakerCodesTest` | Formulas, import, reading only, putting the adapter back |
| `AutoConnectTest` | Which adapter is remembered, and when the car's Bluetooth starts or ends a drive |
| `TripInsightsTest` | Trip kinds, like-with-like comparison, health trends, signal measuring |

Current result: **446 passed, 0 failed**. Full detail in
[TEST_RESULTS.md](TEST_RESULTS.md).

---

## Known limitations

- **No real-hardware verification.** Every finding below comes from demo mode, unit tests and an
  emulator. No ELM327 adapter or car was available in the build environment.
- **Starting with the car needs the car's own Bluetooth.** A cheap ELM327 never connects to the phone by itself, so the trigger is the car's stereo or hands-free. Some phones (Xiaomi, Oppo, Vivo, Realme) block background starts until Autostart is allowed. Not tried in a real car.
- **Trip comparison needs history.** A trip is compared only once there are 3 earlier trips of the same kind; health trends need 6 trips. Fuel economy differs with traffic, load and AC, which the app cannot see, so one bad trip is not a fault.
- **Trip recordings use storage:** about 3-4 MB per hour of driving in demo mode (a real adapter reads slower, so less).
- **USB adapters are untested.** The driver is in, but no USB ELM327 has been plugged in yet.
- **Gear learning needs some driving.** Each gear needs about 10 seconds of steady driving, and 1st gear (used only briefly) is often found last; the gears are not numbered or judged until 1st and every gear in between has been seen. Not tried on a real car: clutch slip, rev-matching and the shift points are the app's own reasoning, not measured. Automatic gearboxes show the gear but are never judged; a CVT has no gears to find.
- **Cornering and hills need a phone holder and the right sensors.** A loose phone is ignored while it moves. Hills need an air-pressure sensor, which many budget phones lack; GPS height is too rough to use. There is no leaderboard, because that would mean sending driving data to a server.
- **Hindi is partial and machine-checked.** Detailed screens, code descriptions and reports stay in English; a native speaker has not reviewed it.
- **GPS route needs location permission.** For drives the car starts while the app is closed, Android needs "Allow all the time". GPS speed is compared only above 30 km/h with a clear sky.
- **Generic OBD-II only.** No ABS, SRS, body or manufacturer modules.
- **Stored data stays metric.** Screens, CSV and PDF follow the unit setting; the database keeps SI so history stays comparable.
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
- [REAL_CAR_TEST.md](REAL_CAR_TEST.md) — the 20-minute first test with a real car
