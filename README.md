<h1 align="center">CarReadout</h1>

<p align="center">
  <b>Read your car's own data and fault codes on your phone.</b><br>
  An OBD-II app for Android with live sensors, fault scans, trip reports, and used-car and new-car checks. Works offline, no account.
</p>

<p align="center">
  <a href="https://carreadout.pages.dev/"><b>Website</b></a> ·
  <a href="https://github.com/itripathiharsh/OBD/releases/latest"><b>Download the APK</b></a> ·
  <a href="ARCHITECTURE.md"><b>Architecture</b></a> ·
  <a href="#known-limitations"><b>Limitations</b></a>
</p>

<p align="center">
  <img alt="Latest release" src="https://img.shields.io/github/v/release/itripathiharsh/OBD?include_prereleases">
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Jetpack Compose" src="https://img.shields.io/badge/Jetpack%20Compose-4285F4?logo=jetpackcompose&logoColor=white">
</p>

<p align="center">
  <img src="docs/screens/demo.gif" width="210" alt="A short tour of CarReadout">
  <img src="docs/screens/live-data.webp" width="210" alt="Live sensor data">
  <img src="docs/screens/diagnostics.webp" width="210" alt="Fault code scan">
  <img src="docs/screens/analysis.webp" width="210" alt="Analysis of the car's systems">
</p>
<p align="center"><sub>Screens show the built-in demo car.</sub></p>

> **Status:** checked in demo mode, with unit tests and with a simulated Wi-Fi adapter. **Not yet tested with a physical adapter or a real car.** See [known limitations](#known-limitations).

## Highlights

- **Live data.** 194 values from 129 sensor requests, with charts, search and a Home screen you can arrange.
- **Fault codes.** Stored, pending and permanent codes, freeze frames and readiness monitors. After clearing, it scans again and tells you what really changed.
- **Buying a car?** A guided used-car check with scores, photos and a PDF, and a pre-delivery check for new vehicles in India.
- **Every drive, explained.** Trip reports, driving tips, learned gears for manual cars, fuel log, and car health across trips.
- **Honest readings.** A value the car doesn't report is shown as *Not supported*, never as zero.
- **In your car's launcher too.** With [Dashscape](https://github.com/itripathiharsh/helm-launcher) 2.11.0 or later on the same device, the live values and fault codes show there, without opening CarReadout.
- **Private.** Readings stay on the phone unless you share a file. English, with the main screens in Hindi.

Connects to ELM327-compatible adapters over **Bluetooth, Bluetooth LE, Wi-Fi or USB**.

## Quickstart

No adapter or car needed to look around:

1. Download the APK from the [latest release](https://github.com/itripathiharsh/OBD/releases/latest) and open it on an Android 8.0+ phone.
2. Open **Connect** and choose **Demo**.
3. Pick a scenario, such as *Petrol · misfire*, and look at Live data and Diagnostics.

With a real car: plug the adapter into the OBD-II port, turn the ignition on, then pick the adapter in **Connect**.

<details>
<summary><b>Moving from AutoPilot Intelligence (1.7.0 or older)</b></summary>

The app was renamed to CarReadout in 1.8.0 and installs as a **separate app**, so the old one cannot update to it. To keep your data: in the old app, More → Settings → Backup → Back up (needs 1.6.0 or newer). Install CarReadout and restore that file, then uninstall the old app.

</details>

## Architecture

```mermaid
flowchart TB
    UI["ui/ · Compose screens, view model"]
    V["vehicle/, reports/ · repositories, CSV and PDF"]
    D["diagnostics/ · fault codes, readiness, freeze frame"]
    T["telemetry/ · scheduler, PID registry, decoders"]
    O["obd/ · ELM327 client, command queue, ISO-TP, PID discovery"]
    C["communication/ · Bluetooth, BLE, Wi-Fi, USB, demo"]
    DB[("Room database")]
    CAR(["Adapter and car, or the demo simulator"])
    UI --> V --> D --> T --> O --> C <--> CAR
    V <--> DB
    T --> DB
```

Each layer depends only on the ones below it. Demo mode is a real adapter implementation: it answers commands in text, so the same parser, decoders, database and screens run as they would with a car. Threading, data flow and key decisions are in [ARCHITECTURE.md](ARCHITECTURE.md).

## Everything it does

<details>
<summary><b>Full feature table</b></summary>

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

The built-in library explains 62 generic fault codes in plain language. Other codes are still decoded and shown, without the explanation.

</details>

<details>
<summary><b>Using the app and connecting to a car</b></summary>

### Using the app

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

### Connecting to a real car

#### Bluetooth Classic (most ELM327 clones)

1. Plug the adapter into the OBD-II port under the dashboard (ignition off).
2. Turn the ignition to **ON** (engine running is also fine, but codes are only reliable with the
   ignition on).
3. Pair the adapter in **Android Settings → Bluetooth**. The default PIN on most clones is `1234`
   or `0000`.
4. In CarReadout: **Connection → BT Classic → Find paired adapters**, then tap your adapter.

#### Bluetooth LE

BLE adapters do not appear in the normal pairing list. Use **Connection → BLE → Scan**, then tap the
adapter. A BLE adapter must expose a serial-style characteristic; some cheap ones do not, and those
will fail with a clear error rather than hanging.

#### Wi-Fi

1. Join the adapter's access point from Android Wi-Fi settings (usually `WIFI_OBDII` or similar).
2. In CarReadout: **Connection → Wi-Fi**, confirm the host and port (default `192.168.0.10:35000`),
   and connect.

Android may warn that the network has no internet access — that is expected and correct.

#### USB

Plug the adapter into the phone with a USB OTG cable, then Connect → USB devices. Android asks to allow
access once. The app drives the adapter's USB chip with the open-source usb-serial-for-android library
(MIT): FTDI, CH340/CH341, CP210x, Prolific PL2303 and CDC-ACM. The serial speed is found by trying
38400, 115200, 9600, 230400 and 500000 baud with `ATI`. **Not yet tried with a real USB adapter.**

#### If the connection fails

| Symptom | Likely cause |
| --- | --- |
| `UNABLE TO CONNECT` | Ignition off, adapter not fully seated, or wrong protocol |
| `BUS INIT ERROR` | Adapter negotiated a protocol the car does not speak; reconnect |
| `NO DATA` on some PIDs | Normal — that parameter is not implemented by this vehicle |
| `?` in the log | Clone firmware rejected an AT command; the app notes it as a warning |
| Timeouts | Adapter is slow or already talking to another app; close other OBD apps |

</details>

<details>
<summary><b>Demo mode and its scenarios</b></summary>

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

</details>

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

## Build from source

You need JDK 17, the Android SDK (platform 36) and Gradle 8.14 or newer. A Gradle wrapper is not checked in.

```bash
git clone https://github.com/itripathiharsh/OBD.git
cd OBD
gradle :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug build uses its own id, so it can sit next to the released app.

## Tests

```bash
gradle :app:testDebugUnitTest
```

The JVM unit tests need no phone. The last recorded run had 446 passing and none failing; see [TEST_RESULTS.md](TEST_RESULTS.md).

<details>
<summary><b>Main test suites</b></summary>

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

</details>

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

## Roadmap

- [ ] First test with a real adapter and car, following [REAL_CAR_TEST.md](REAL_CAR_TEST.md)
- [ ] Try USB adapters and background start with a car's Bluetooth
- [ ] Have a native speaker review the Hindi, and translate the remaining screens

## Documentation

- [ARCHITECTURE.md](ARCHITECTURE.md) — layers, threading, data flow, key decisions
- [SUPPORTED_PIDS.md](SUPPORTED_PIDS.md) — every parameter, formula, unit and category
- [ADAPTER_COMPATIBILITY.md](ADAPTER_COMPATIBILITY.md) — transports, init sequence, troubleshooting
- [RELEASE.md](RELEASE.md) — signing, versioning, release checklist
- [TEST_RESULTS.md](TEST_RESULTS.md) — test inventory, results, manual verification log
- [REAL_CAR_TEST.md](REAL_CAR_TEST.md) — the 20-minute first test with a real car
