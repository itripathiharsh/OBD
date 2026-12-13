# Project context

Read this first. Last updated: 13 December 2026.

## What this is

**AutoPilot Intelligence**: an Android app that reads a car through an ELM327 OBD-II adapter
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
| Package | `com.autopilot.obd` (debug build adds `.debug`) |
| Android | min 8.0 (API 26), target 36 |
| Version | 1.3.0 (versionCode 4) |
| Repository | https://github.com/itripathiharsh/OBD (**public**), branch `main` |
| Updates | The app checks GitHub releases and offers the newer APK |

Build and test: `gradle :app:testDebugUnitTest :app:assembleDebug` (details in [README.md](README.md)).
Releases must be signed with the same key as earlier ones, so build them on the same PC.

## Current state

- Working in demo mode: live data, diagnostics, analysis, driving coach, trips, health score,
  Light / Dark / Black themes, in-app update.
- **Audit bugs are fixed** except B63 (the public download is a debug build), which needs the owner's decision.
  Status of each bug: [BUGS.md](BUGS.md).
- Last run: 276 unit tests, 0 failures; debug build succeeds.
- Checked on an Android emulator in demo mode and with a simulated Wi-Fi adapter (two control units, refused clear,
  failed scan, dropped link, silent adapter, second car).
- **Never tried with a real adapter or car.** Do not claim accuracy until it is.
- **1.3.0** adds the used-car check. **1.2.0** contained the Driving coach screen, the Black theme and all the bug fixes. Both are debug-signed test versions.
- The database is now version 5. Updating keeps the user's data (tested from version 3, seen on the emulator from version 4).
- **Used-car check** (More tab) is in since 1.3.0. Code: `inspection/`, `ui/screens/inspection/`,
  `reports/pdf/InspectionPdfWriter.kt`. Rules that must stay: "not checked" never counts as good, one serious problem
  decides the result, and results from another car are refused.
  Its limits are buyer's rules of thumb, not measured on real cars. The clutch-slip sign is the least certain.
- Online VIN lookup is off unless the user turns it on.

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
