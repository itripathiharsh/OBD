# Project context

Read this first. Last updated: 13 December 2026.

## What this is

**CarReadout**: an Android app that reads a car through an ELM327 OBD-II adapter
(Bluetooth Classic, BLE, Wi-Fi; USB is listed but has no driver).

The goal, in the owner's words: the app is built to **see the real values**, not to repeat what the
car already shows.

## Working rules (from the owner)

- Be honest. Say what can be done and what cannot. No fake values or claims.
- Commit, push or release only when asked.
- Do not change phone security settings without permission.

## Tech

| Item | Value |
|---|---|
| Language / UI | Kotlin, Jetpack Compose, Room |
| Application id | `com.carreadout.app` (debug build adds `.debug`); Kotlin package stays `com.autopilot.obd` |
| Android | min 8.0 (API 26), target 36 |
| Version | 1.7.0 (versionCode 9) |
| Repository | https://github.com/itripathiharsh/OBD (**public**), branch `main` |
| Updates | The app checks GitHub releases and offers the newer APK |

Build and test: `gradle :app:testDebugUnitTest :app:assembleDebug` (details in [README.md](README.md)).
Releases must be signed with the same key as earlier ones, so build them on the same PC.

## Current state

- Working in demo mode: live data, diagnostics, analysis, driving coach, trips, health score,
  Light / Dark / Black themes, in-app update.
- **Audit bugs are fixed.** B63 (debug build as the public download) is fixed in 1.8.0 and closes once the first signed release is published.
  Status of each bug: [BUGS.md](BUGS.md).
- Last run: 397 unit tests, 0 failures; lint has no errors; debug build succeeds.
- Checked on an Android emulator in demo mode and with a simulated Wi-Fi adapter (two control units, refused clear,
  failed scan, dropped link, silent adapter, second car).
- **Never tried with a real adapter or car.** Do not claim accuracy until it is.
- **1.7.0** added the advanced driving coach (gears, gear-change judging, driver scores, timeline, weekly trends). **1.6.0** added the fuel log, service reminders, backup, trip sharing, GPS route, adapter tiers, USB, Hindi and connecting by itself. **1.5.0** saves every trip and compares it with earlier ones. **1.4.1** checks for updates while the app is in use. **1.4.0** added guided tests and Maker codes. **1.3.0** added the used-car check. **1.2.0** contained the Driving coach screen, the Black theme and all the bug fixes. All are debug-signed test versions.
- The database is now version 8 (v7: fuel fills, odometer readings, service items, freeze frame values, GPS route points, known codes; v8: learned gears per car, skills summary per trip). Updating keeps the user's data (tested from version 3, 6 and 7, seen on the emulator from 6 to 7 and 7 to 8 with real saved trips).
- **Advanced driving coach** (since 1.7.0): `coaching/GearModel.kt` learns each car's gears (histogram of km/h per 1,000 rpm over steady moments, kept per car in `gear_profiles`) and works out change-up points from the car's own ratios (`ShiftGuide`). `coaching/DriverSkills.kt` (`SkillCoach`, run inside `DrivingCoach`) judges changes, clutch slip, neutral rolling, shift-up advice, pedal smoothness, anticipation, and with `PhoneMotion.kt` sideways g (gyro yaw × car speed) and slope (barometer). `coaching/DriverScores.kt` gives per-trip scores, weekly trends and badges. Screens: `ui/screens/garage/SkillCards.kt` (coach, trip report, "Your driving skills"). Rules that must stay: gears are not numbered until 1st and every gear between are found; only manual gearboxes are judged; hard acceleration and hills are never marked late; gear timing follows the adapter's speed (`AdapterCapability.Feature.GEAR_SHIFTS`). Seen working only with a simulated 5-speed adapter.
- **Trip recording and comparison** (since 1.5.0): every trip saves its sensor data automatically (Settings: on/off,
  keep 10 / 30 / 100). A trip the user marks Keep is never removed. Each trip report compares the trip with up to 10 earlier
  trips of the same kind; "Car health over trips" shows trends in charging voltage, warm-up, running temperature,
  fuel trim and idle. Code: `analysis/TripSignals.kt`, `analysis/TripInsights.kt`, `ui/components/TrendCharts.kt`,
  `ui/screens/garage/TripInsightScreens.kt`. Rules that must stay: compare like with like only, say "not enough trips"
  instead of guessing, and a change counts only when it is larger than the usual trip-to-trip spread.
  Seen working in demo mode only; thresholds are the app's own, not tested on real cars.
- **Used-car check** (More tab) is in since 1.3.0. Code: `inspection/`, `ui/screens/inspection/`,
  `reports/pdf/InspectionPdfWriter.kt`. Rules that must stay: "not checked" never counts as good, one serious problem
  decides the result, and results from another car are refused.
  Its limits are buyer's rules of thumb, not measured on real cars. The clutch-slip sign is the least certain.
- **Added in 1.4.0:** more used-car checks (misfires per cylinder, self-tests close to their limit, fault
  snapshot, cold-start proof, km per engine start, AdBlue; fuel, turbo and EGR pressure on the drive where the car reports them),
  guided tests (pedal, catalyst and oxygen sensors, petrol against gas), five seller questions, and the **Maker codes** page.
  Code: `inspection/GuidedTests.kt`, `makercodes/`, `ui/screens/tools/MakerCodesScreen.kt`.
  Limits in these tests are the app's own cautious ones. Seen working only with a simulated adapter.
- **Maker codes** ships no codes, because makers do not publish them. The user types or imports them (Torque CSV). Only reading
  services (01, 09, 1A, 21, 22) are ever sent; keep that rule. The adapter's address is always put back afterwards.
- Online VIN lookup is off unless the user turns it on.
- **Connecting by itself** (since 1.6.0): only real adapters are remembered (never the demo). One-tap connect on Home and Connect; a quiet try when the app opens; optional background start when the phone joins the car's Bluetooth (`CarBluetoothReceiver` → `DriveService`, which also keeps any real connection alive with one notification). Code: `obd/services/AutoConnect.kt`, `DriveService.kt`, `CarBluetoothReceiver.kt`. The Bluetooth start is untested in a real car.
- **Car ownership** (since 1.6.0): Fuel log (`ownership/FuelEconomy.kt`), Service and papers with notifications (`ServiceSchedule.kt`, `ReminderWorker.kt`), new-fault alerts while connected (`FaultWatcher.kt`), backup and restore (`Backup.kt`), optional GPS route and speedometer check (`RouteRecorder.kt`, `RouteCheck.kt`), trip report PDF/CSV/GPX (`reports/TripReportWriter.kt`). Rules that must stay: mileage only from full tank to full tank; a reminder fires once per level; the route is off until the user turns it on and never leaves the phone.
- **Adapter ability** (since 1.6.0): `obd/services/AdapterCapability.kt` rates the adapter from what it did in this session and limits features it cannot do well (maker codes need header commands; harsh braking needs speed every 2.5 s or faster; clones get long replies limited). Shown on the Connect screen and on the screens it affects.
- **Also in 1.6.0:** custom Home tiles, first-time guide (new installs only), crash reports kept on the phone (`core/logging/CrashReports.kt`), USB driver (`communication/usb/UsbObdAdapter.kt`, untested on hardware), Hindi for the main labels (`ui/i18n/`, not reviewed by a native speaker).
- **First real-car test:** [REAL_CAR_TEST.md](REAL_CAR_TEST.md).
- **Renamed to CarReadout in 1.8.0** (16 December 2026). Application id `com.carreadout.app`, release builds signed with the key in `D:/dev/keystores/carreadout-release.jks` (never in git; see RELEASE.md). The Kotlin package, database and settings file names keep the old `autopilot` names on purpose: they are invisible to users and renaming them would only risk data. Old debug installs (`com.autopilot.obd.debug`) cannot update to it; users move with Backup → Restore.

## Where things are

| Topic | File |
|---|---|
| Business | `BUSINESS.md` (kept on the owner's PC, not in this repository) |
| Bugs and faults | [BUGS.md](BUGS.md) |
| Accuracy audit and fix plan | [docs/ACCURACY_AUDIT.md](docs/ACCURACY_AUDIT.md) |
| Code layout | [ARCHITECTURE.md](ARCHITECTURE.md) |
| Sensor list | [SUPPORTED_PIDS.md](SUPPORTED_PIDS.md) |
| Adapters | [ADAPTER_COMPATIBILITY.md](ADAPTER_COMPATIBILITY.md) |
| Release steps | [RELEASE.md](RELEASE.md) |
| Vehicle specs design | [docs/VEHICLE_DNA_PLAN.md](docs/VEHICLE_DNA_PLAN.md) |
