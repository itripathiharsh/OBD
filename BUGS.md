# Bugs and faults

Last updated: 14 December 2026, after the used-car check was built.

## Fix progress

- **85 bugs known. 85 fixed in code.** B63 needs one release published with the new signing key before it is closed.
- 71 came from the audit. B72-B85 were found later, while checking and extending the app.
- 397 automated tests pass. Android lint reports no errors.
- "Verified" means seen in the app on an Android emulator, in demo mode or with a simulated Wi-Fi adapter.
- An unticked "Verified" means the fix is covered by a test but was not seen on screen, usually because it needs
  a special car.
- **Nothing has been tried with a real adapter or car.** The fixes are in version 1.2.0, B77 and B78 in 1.3.0. B79 in 1.4.0. B80 in 1.4.1. B81-B84 in 1.6.0. B85 in 1.7.0.

## How to tick

- **Fixed:** the code is changed.
- **Tested:** an automated test or a deliberate run covers it.
- **Verified:** the behaviour was seen working in the running app.
- Tick the **bug itself** only when all three are ticked.

Real-car verification has not been done for anything. Note it beside the item when it is.

## Proof tags

- **test:** reproduced with a temporary test (since deleted).
- **code:** confirmed by reading the code a second time.
- **checker:** reported by one audit checker and not rechecked. Confirm before fixing.

## 1. Fault scan and safety

- [x] **B13. Two control units answering creates false codes and hides real ones** (high, test) — a healthy car shows P0043; a real P0133 becomes P0101 + P3343. `IsoTpAssembler.kt`, `DtcParser.kt`. How often cars do this is unknown
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [x] **B14. A failed scan is shown as "no codes"** (high, test) — the car never answered, yet the fault score is 100 and the PDF says no codes were reported. `DtcService.kt`, `HealthScore.kt`, `PdfReportWriter.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [x] **B15. A refused clear is reported as accepted** (high, test) — reply `7F0422` gives "Clear request accepted". `DtcService.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [ ] **B16. Turbo and fuel faults marked "Safe to drive"** (high, test) — P0045, P0049 (turbo overspeed) and P0148 are described as oxygen-sensor faults. `DtcInterpreter.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [x] **B17. One car's fault codes can show for another** (high, code) — connecting again without Disconnect keeps the old scan. `ObdSessionController.connect`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
  - First fix was incomplete: the Diagnostics screen and the used-car check kept their own copy of the old scan. Found and fixed in the running app
- [x] **B18. "MIL is OFF" in green before any scan** (high, code) — `VehicleScreens.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [ ] **B19. Other urgency gaps** (medium, checker) — every C (chassis) code says normal brakes work; P0298 and P0094 only say "service soon". `DtcInterpreter.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [x] **B20. PDF can contradict the screen** (medium, code) — the PDF ignores the freeze frame when it decides urgency. `PdfReportWriter.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [x] **B6. Standard codes labelled "Manufacturer specific"** (medium, test) — all P2xxx, plus any standard code missing from the 77-code library. `DtcParser.kt`, `DiagnosticDetailScreens.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [ ] **B21. Monitor tests that never ran show "Passed"** (medium, code) — value, min and max of 0 count as a pass. `MonitorTestService.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B22. Monitor result errors** (medium, code) — scaling ID 3F shown as seconds instead of litres; diesel counters omit EGR/VVT, so later names shift. `MonitorTestService.kt`, `VehicleInfoService.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B23. Small fault-text errors** (low, checker) — P0442 leak size, P0117 note, P244A description, and spark-plug advice for diesels
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [x] **B9. Inspection check uses the US rule, not India's PUC** (medium, code) — `InspectionVerdict.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified

## 2. Connecting to the car

- [x] **B24. Wi-Fi adapters probably cannot connect** (high, code) — commands are sent on the main thread, which Android blocks for network use. Sending on the caller thread is proven by test; the crash was not run on a phone. `StreamObdAdapter.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
  - Verified with a simulated Wi-Fi adapter over a real network socket, not a real one
- [ ] **B25. Bluetooth can hang after a failed connection or on disconnect** (high, test) — it waits for a blocked read before closing the link. Shown with a simulated blocked link. `StreamObdAdapter.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B26. Some older cars rejected although they answered** (high, test) — `BUS INIT: ...OK` is treated as an error. `ElmResponse.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [x] **B27. Automatic reconnect competes with live polling** (high, code) — nothing pauses polling during reconnect. Likely failures, not reproduced. `ConnectionManager.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [x] **B28. Silent adapter can stay on "Initialising"** (medium, checker) — `Elm327Client.kt`, `ConnectionManager.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [ ] **B29. Re-discover PIDs can stop all readings** (medium, checker) — one failed reply saves an empty sensor list. `ObdSessionController.rediscoverPids`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B30. Module list empty on most adapters** (medium, test) — headers without spaces (`7E8064100…`) are not understood. `ElmResponse.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B31. BLE write type may be wrong for some adapters** (medium, checker) — depends on the adapter. `BleObdAdapter.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [x] **B32. Manual reconnect loses the trip and leaves the old poller running** (medium, code) — `ObdSessionController.connect`
  - [x] Fixed
  - [x] Tested
  - [x] Verified

## 3. Mileage, fuel and calculations

- [ ] **B33. Slow adapters make mileage look too good** (high, test) — distance counts while fuel does not. Simulated MAP car: 20.8 km/L becomes 37.1 when air temperature arrives every 50 s. Real adapter speed is unknown. `LiveAnalyzer.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B34. Fuel starting late inflates mileage** (high, test) — engine size known after 25 of 30 minutes: 125 km/L instead of 20.8. `LiveAnalyzer.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B1. Fuel counted during coasting fuel cut** (high, test) — `FuelMath.kt`, `LiveAnalyzer.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B2. Ethanol (E20) ignored in fuel calculation** (high, test) — mileage can read up to about 8% high. `FuelMath.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B3. Full-throttle rich mixture not counted (PID 44)** (medium, code) — `FuelMath.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B4. Diesel fuel rate PID 9D not used** (medium, test) — no mileage on some diesels that send the data. `FuelMath.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B35. Unknown fuel type uses petrol maths** (medium, checker) — wrong figures on an unidentified diesel. `FuelMath.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B36. CNG and LPG handled wrongly** (medium, code) — CNG power uses petrol density on kg; several screens say L for kg; LPG is treated as CNG. `Performance.kt`, `MetricKnowledge.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B37. Power and peak power switch source** (medium, code) — torque is polled every 5 s but trusted for 3 s, so the app falls back to the fuel estimate. `LiveAnalyzer.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B38. "Measured lambda" is often the commanded value** (medium, code) — `LiveAnalyzer.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B39. Battery figures mix resting, cranking and shutdown voltage** (medium, checker) — `LiveAnalyzer.onVoltage`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B40. Revving while parked counts as idling** (medium, checker) — can raise "Unstable idle". `LiveAnalyzer.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B41. Quarter-mile expectation too fast** (medium, checker) — good runs can be called slow. `MetricKnowledge.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B42. Reopened recordings lose fuel on cars without an airflow sensor** (medium, code) — engine size is not passed. `RecordingManager.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B8. Misleading text: "distance reads 2-5% high like speedometers"** (low, code) — `MetricKnowledge.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified

## 4. Sensors, ranges and health score

- [ ] **B43. DPF temperature decoded from the wrong bytes** (high, test) — shows 38.4 °C where the published layout gives 380 °C. Demo mode has the same mistake. `PidRegistry.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B44. Oxygen-sensor check cannot fire** (high, test) — needs 10 samples in 30 s but gets about 6. One sample can also accuse a healthy sensor (checker). `LiveAnalyzer.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B7. Smart-charging cars marked faulty** (high, code) — also in the sensor ranges. `HealthScore.kt`, `LiveAnalyzer.kt`, `PidKnowledge.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B45. False AdBlue 0% and NOx 65535 ppm** (medium, test) — the "not fitted" and "no result" flags are ignored. `ExtendedPids.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B46. Old readings are not marked old by age** (medium, code) — the check exists but nothing calls it. The first audit wrongly said this worked. `TelemetryScheduler.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B47. Health score charges the same fault twice** (medium, code) — once directly and again as a finding; 14.5-14.8 V also loses points. `HealthScore.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [x] **B10. Health score looks complete when only some areas were checked** (medium, test) — shows 100 from one area alone. `HealthScore.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [ ] **B48. False alarms on healthy cars** (medium, checker) — hybrids, high altitude, cold catalyst, unknown-fuel diesels, EGR at zero command. `PidKnowledge.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B49. Oxygen sensors mislabelled on 4-bank cars (PID 1D)** (medium, checker) — `PidRegistry.kt`, `PidKnowledge.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B50. Thermostat, intake-heat and charging warnings can go silent on slow adapters** (medium, checker) — `LiveAnalyzer.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified

## 5. Vehicles, trips and coach

- [x] **B51. Trip lost if Android closes the app** (high, code) — the trip is only in memory. `TripLogger.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [ ] **B52. A second car with no readable VIN is merged into the first** (high, code) — `ObdSessionController.ensureVehicle`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [x] **B53. Changing car in the catalog keeps old values** (high, test) — City to Creta diesel keeps the 6800 redline. `VehicleSpecs.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [ ] **B5. Coach reads throttle valve, not accelerator pedal** (high, test) — diesel pedal stabs and coasting missed. `DrivingCoach.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B54. Braking waste over-counted** (medium, test) — 87 mL instead of 21 mL at fast polling. `DrivingCoach.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B55. Start-stop and hybrid cars split trips** (medium, code) — a trip ends after 30 s with the engine off. `TripLogger.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [x] **B56. Recording ends on a brief link drop** (medium, code) — `AppContainer.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
  - First fix was incomplete: recovery gave up after about 5 s and reported an error. It now retries for a minute
- [ ] **B57. Switching vehicle while connected saves readings to the old car** (medium, code) — `ObdSessionController.setVehicle`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B58. Wrong or old catalog figures** (medium, checker) — Fortuner 2016-20, Scorpio-N MT, Thar petrol MT, i20, Nexon diesel, Creta 2024, Punch. `SpecCatalog.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B59. Model year from VIN trusted too widely** (medium, checker) — `VehicleDnaService.kt`, `Vin.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B60. Dual-fuel CNG car can be stuck as petrol** (medium, checker) — wrong unit and cost. `VehicleDnaService.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [ ] **B61. Coach and analysis count hard stops differently** (low, checker) — one trip card can show both 0 and 1
  - [x] Fixed
  - [x] Tested
  - [ ] Verified

## 6. Screens, privacy, demo and updates

- [x] **B62. Privacy text is false** (high, code) — two screens say the VIN is never uploaded, but online lookup is on by default and can send it to the US NHTSA database. `HomeScreen.kt`, `ConnectionScreen.kt`, `SettingsRepository.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [ ] **B63. Public download is a debug build** (high, code) — private app data is easier to read over USB debugging. A later release build would install as a separate app
  - [x] Fixed: 1.8.0 renames the app to CarReadout with its own id (`com.carreadout.app`) and a release signing setup (`keystore.properties`, see RELEASE.md). Old users move with Backup → Restore
  - [x] Tested: release build compiles and shrinks; debug build of the new id installs and runs on the emulator
  - [ ] Verified: needs the first signed release published and installed
- [x] **B64. Units setting only partly applied** (medium, checker) — HUD, dashboards, trips and coach stay metric. HUD confirmed in code
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [x] **B65. "Last hour" CSV holds only a short, duplicated window** (medium, code) — `ObdSessionController.kt`, `TelemetrySnapshot.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [x] **B66. Demo fuel rate 3.6 times too low** (medium, code) — mL per second is sent as litres per hour. `DemoVehicleSimulator.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [ ] **B67. Settings that appear to work but do not** (medium, checker) — catalog choice with no vehicle; fuel type edit under Settings, Vehicles
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [x] **B68. Fuel dashboard disagrees with Analysis** (medium, checker) — it uses PID 5E only. `VehicleScreens.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [x] **B69. Connection badge can stay on Connected after a drop** (medium, checker) — `ConnectionScreen.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [ ] **B70. Updater does not check the file before opening the installer** (medium, checker) — no checksum, size or signature check. Android still rejects a different signing key
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [x] **B71. Recording charts can hide peaks and open the live value** (medium, checker) — `RecordingScreens.kt`, `PidInfoSheet.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [x] **B11. Values not labelled Measured / Calculated / Estimated everywhere** (medium, code) — screens
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [x] **B12. README, TEST_RESULTS, SUPPORTED_PIDS and ARCHITECTURE out of date** (low, code) — version, test count, sensor count and threading claim
  - [x] Fixed
  - [x] Tested (documents: counts checked against the code)
  - [x] Verified (documents)

## 7. Found while checking the fixes

- [x] **B72. Wi-Fi refused to connect without a permission it does not need** (high) — declining "nearby devices" blocked every Wi-Fi adapter. `PermissionHelper.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [ ] **B73. Commands could go to mobile data instead of the Wi-Fi adapter** (high, by reading) — the adapter's Wi-Fi has no internet, so Android may keep mobile data as the main route. `WifiObdAdapter.kt`
  - [x] Fixed
  - [ ] Tested: needs a phone with mobile data and a real adapter
  - [ ] Verified
- [x] **B74. Health score hid one failing area** (high) — a car charging at 10.4 V scored 79 "Good". The total now stays within 10 points of the weakest area. `HealthScore.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [x] **B75. "Engine: No issues seen" with a stored misfire code** (medium) — system cards ignored the fault scan. `CodeAreas.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [x] **B76. A quiet Wi-Fi link was closed after 12 seconds** (medium) — it also gave the wrong error for a silent adapter. `StreamObdAdapter.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [x] **B77. Used-car check called normal smart charging a fault** (medium) — many cars let the battery rest at 12-13 V while driving. One proper charge in the last 10 minutes now counts. `CarChecks.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [x] **B78. Opening the app offline delays the update check** (low) — a failed check is stored like a successful one, so the next automatic check waits up to 6 hours. `AppUpdater.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [x] **B79. A healthy catalyst could look weak while driving** (medium) — pressing or lifting the pedal also moves the rear oxygen sensor. It is now judged only at steady engine speed, and the used-car check has its own steady test. `MetricKnowledge.kt`, `GuidedTests.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified
- [x] **B80. No update popup while the app stays open** (medium) — it checked only at a fresh start and at most every 6 hours. It now also checks on return and hourly while open, but not while a real car is connected. `AppUpdater.kt`, `UpdatePrompt.kt`
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [x] **B81. The app never reconnected by itself** (high) — the adapter used last was saved but never read back, and connecting to the demo overwrote it. Now only real adapters are saved; Home and the Connect screen offer one-tap connect; the app tries it when opened; and it can start in the background when the phone joins the car's Bluetooth. `AutoConnect.kt`, `DriveService.kt`, `CarBluetoothReceiver.kt`
  - [x] Fixed
  - [x] Tested
  - [ ] Verified (one-tap, connect on open, background and the notification seen with a simulated Wi-Fi adapter; the start from the car's Bluetooth needs a real car)

- [x] **B82. Bluetooth adapter could crash the app without the Bluetooth permission** (medium) — reading the adapter's name needs that permission and threw before the app's own permission handling ran. Now the address is shown instead. Found by lint. `BluetoothClassicAdapter.kt`
  - [x] Fixed
  - [ ] Tested: needs a phone where the permission was taken back
  - [ ] Verified
- [x] **B83. USB access always read as refused on Android 12 and later** (high) — Android writes the answer into the request, which was created read-only. `UsbObdAdapter.kt`
  - [x] Fixed
  - [ ] Tested: needs a USB adapter
  - [ ] Verified
- [x] **B84. USB connect did not wait for the person to tap Allow** (medium) — it waited 0.4 s and then failed. It now waits up to a minute for the answer. `AutoPilotViewModel.kt`
  - [x] Fixed
  - [ ] Tested: needs a USB adapter
  - [ ] Verified
- [x] **B85. Gears were numbered from the lowest one found** (high, found while testing the new coach) — 1st gear is used only briefly, so it was often not learned yet, and 2nd was then called 1st: every gear and every "Shift up to …" was one off. Gears are now numbered only once 1st (6-11.5 km/h per 1,000 rpm on road cars) and every gear between have been seen, and low speeds are learned better. `GearModel.kt`
  - [x] Fixed
  - [x] Tested: `DriverSkillsTest.gearsAreNotNumberedWhileOneIsMissing`, `firstGearIsLearnedFromPullingAway`
  - [x] Verified: simulated adapter, the coach waited with "A gear between the 2nd and the next one has not been seen yet"

## Only a real adapter and car can settle these

- [ ] Time per request, and so the real polling rate. **Measure this first:** it decides how bad B33, B37, B44 and B50 are
- [ ] How often two control units answer (B13)
- [ ] Wi-Fi, Bluetooth and BLE connecting, failing and reconnecting
- [ ] Starting by itself when the phone joins the car's Bluetooth, on several phone makes

Step-by-step test: [REAL_CAR_TEST.md](REAL_CAR_TEST.md).
- [ ] Whether the short-reply request cuts off long sensor replies
- [ ] Mileage against full-tank fills; speed and distance against GPS (the app now measures both: Fuel log and the trip's Route card)
- [ ] USB adapters (FTDI, CH340, CP210x, PL2303) and the baud-rate search
- [ ] Adapter tiers on real genuine and clone adapters
- [ ] Cranking voltage dip is actually captured
- [ ] Fault codes and monitor results against a workshop scanner
- [ ] Diesel BS6 with DPF and AdBlue; hybrid; factory CNG; K-line car

## Closed

Checked on an emulator, not yet committed or released.

- [x] **C1. Driving coach card did nothing when tapped**
  - [x] Fixed
  - [x] Tested
  - [x] Verified
- [x] **C2. Home tab stayed on Diagnostics**
  - [x] Fixed
  - [x] Tested (manual run; no automated test)
  - [x] Verified
- [x] **C3. Selected tab unreadable in dark themes (white on white)**
  - [x] Fixed
  - [x] Tested (manual run)
  - [x] Verified
- [x] **C4. "Excellent" broke across lines on the score range**
  - [x] Fixed
  - [x] Tested (manual run)
  - [x] Verified
- [x] **C5. Showed "1 tips"**
  - [x] Fixed
  - [x] Tested (manual run)
  - [x] Verified
- [x] **C6. "Export PDF report" on Diagnostics gave no visible result**
  - [x] Fixed: the finished report now shows on the same screen with a Share button
  - [x] Tested on the emulator (not yet on a phone)
- [x] **C7. Android cloud backup could include the database's side files (-wal, -shm)**
  - [x] Fixed: the whole database folder and inspection photos are left out
  - [ ] Tested on a phone
