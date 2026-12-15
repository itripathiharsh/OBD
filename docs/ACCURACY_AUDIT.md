# CarReadout accuracy audit (12 December 2026)

Method: a first pass by hand, then a second pass by six checkers covering the whole app. The serious
claims were rechecked with temporary tests or by reading the code again. **Nothing was measured against
a real car**, so no accuracy percentage below is a measured one. The full bug list, with the proof for
each item, is in [BUGS.md](../BUGS.md).

> **Update, 13 December 2026:** the problems below are fixed in the code and covered by tests, except B63. They are
> kept here as a record of what was found. Fix-plan steps 4 (full-tank calibration) and 5 (GPS cross-check) are
> new features and are **not built**. Nothing has been measured on a real car. Current status: [BUGS.md](../BUGS.md).

## 1. The honest principle

The app cannot see a "truer" value than the car's sensors report. It can:
- show raw sensor values as they are,
- avoid the dashboard's optimistic speedometer,
- calculate other things from them, with a stated margin,
- correct those calculations with real-world references (full-tank fills, GPS).

Every number should be labelled **Measured**, **Calculated** or **Estimated**.

## 2. What is sound

| Item | Status |
|---|---|
| Sensor decoding | 128 of 129 sensor requests checked against public references by a checker. Most are right. Wrong or incomplete: DPF temperature (7C), AdBlue (85, 9B), NOx (83) |
| Distance | Speed integrated over time. Gaps over 5 s are dropped, so it should only miss distance |
| Readiness monitor decoding, supported-PID bitmaps | Correct |
| Fault codes from a single control unit | Read correctly. 72 of 77 descriptions matched a public code table |
| Petrol fuel from the airflow sensor | Formula right, apart from the problems in section 3 |
| 0-100 timers, ECU-based power | Maths right; limited by polling speed |
| VIN check, Indian maker codes, database upgrades | Correct by reading |

**Correction:** the first version said old readings are marked as stale and that all sensor formulas
reviewed were right. Both were wrong. Readings are marked only after a failed request, not by age, and
DPF temperature is decoded from the wrong bytes.

## 3. Accuracy problems from the first pass

| # | Problem | Effect | Where | Proof |
|---|---|---|---|---|
| 1 | Fuel is counted while coasting with injectors off | km/L reads lower than real, fuel cost higher | FuelMath.kt, LiveAnalyzer.currentFlow | Test: 44 mL counted over 1 km of fuel cut |
| 2 | Ethanol (E20) ignored in the fuel calculation; PID 52 only used for the AFR display | km/L can read up to about 8% high, depending on how the car's computer handles E20 | FuelMath.fromAir | Test: same km/L with 0% and 20% ethanol |
| 3 | Commanded air-fuel ratio (PID 44) ignored | Fuel under-counted at full throttle when the engine runs rich | FuelMath | Code |
| 4 | Diesel fuel rate PID 9D is read but not used | Diesels without PID 5E get no mileage even when the data exists | FuelMath.method | Test |
| 5 | Coach uses throttle valve (PID 11), not the accelerator pedal (49/5A) | On diesels, sudden-pedal and coasting detection do not work | DrivingCoach.onSample | Test: pedal stab gave no event |
| 6 | All P2xxx codes labelled "Manufacturer specific" | Wrong label on many common codes (P2002, P2463) | DtcParser.decodePair | Test |
| 7 | Charging below 13.2 V costs 40 health points (plus 25 below 12.8 V) | Healthy smart-charging cars can be marked as faulty | HealthScore.electrical, LiveAnalyzer | Code |
| 8 | Text says "Speedometers usually read 2-5% high, and so does this" | Unsupported: OBD speed is not the dashboard needle | MetricKnowledge.distance | Code |
| 9 | Inspection readiness follows the US plug-in rule | In India the PUC test measures tailpipe gas, so "likely to pass" is misleading | InspectionVerdict.kt | Code |

### Most important additions from the second pass

| Problem | Effect | Bug |
|---|---|---|
| Replies from two control units are joined | False fault codes, or real ones lost | B13 |
| Failed scan shown as "no codes" | False all-clear, including in the PDF | B14 |
| Fuel stops counting on slow adapters | km/L far too high | B33 |
| Distance counts before fuel does | km/L far too high | B34 |
| DPF temperature wrong | Overheating missed | B43 |
| Oxygen-sensor check cannot fire | Fault missed | B44 |
| Old scan kept for the next car | Wrong car judged | B17 |

Examples from the tests: a healthy car gave P0043; a simulated 20.8 km/L drive showed 37.1 km/L with slow
replies and 125 km/L when the engine size was entered late.

## 4. Estimates that must be shown as estimates

| Value | Weak point |
|---|---|
| Fuel rate from MAP + engine size | Assumes a fixed volumetric efficiency of 0.85 |
| Mileage, fuel cost, CO2 | Inherit all fuel errors |
| Power and torque from fuel | Assumes fixed engine efficiency. ECU torque PIDs are better, but are the ECU's own model |
| Braking waste, idle waste | Physics assumptions; idle falls back to 0.5 L/h per litre |
| Cranking dip | PID 42 is polled every 250 ms and may miss the real dip, or the ECU may not answer while cranking |
| 0-100 and braking distance | 1 km/h steps and adapter delay |
| Car health score | Covers only what the engine computer reports. Scores even with 2 of 4 areas |
| Vehicle specs from the built-in catalog | Typed by hand; partly checked, several wrong or old (B58) |

## 5. Fix plan, in order

**Before accuracy work:** fault scan and safety (B13-B18), connection (B24-B27) and the privacy text
(B62). Then measure real adapter speed, because it decides how much the polling bugs matter.

Accuracy steps:

1. Zero fuel during confirmed fuel cut (pedal closed, PID 03, rpm).
2. Fuel-blend setting (E10/E20), use PID 52 when present.
3. Use PID 44 and PID 9D.
4. **Full-tank calibration**: user logs two full fills; the app computes a correction factor for this car.
   This is the largest accuracy gain.
5. Optional GPS cross-check of speed and distance (needs location permission).
6. Coach: use the accelerator pedal.
7. Fix P2xxx labels, smart-charging scoring, the two misleading texts.
8. Measured / Calculated / Estimated badge on every value, with the method.

## 6. Does it work the same on all vehicles?

No.
- Each car supports a different set of PIDs.
- Diesel: mileage only with PID 5E today.
- Retrofitted CNG/LPG kit: the engine computer does not know about the gas, so fuel figures are wrong.
- Electric cars: generic OBD gives very little or nothing.
- Older cars may not speak OBD-II at all. Two-wheelers may need a different connector.

## 7. Workshop-style health report

**Possible from OBD:** engine fault codes and freeze frame, readiness, coolant/thermostat behaviour,
fuel trims, idle quality, charging voltage, O2/catalyst behaviour, misfire test results, recent
code-clearing.

**Not possible from a generic OBD adapter:** brake pads and discs, tyres, suspension, steering,
leaks, oil and fluid condition, AC gas, battery load capacity, body and paint, lights. ABS, airbag and
gearbox codes usually need maker-specific protocols.

**Honest design:** a PDF with (a) automatic OBD results, (b) a guided manual checklist with photos the
user or mechanic fills in, and (c) a "Not checked" list. Never one overall score that implies the whole
car was inspected. Today the PDF contains only codes, readiness and freeze frame.

## 8. Coverage of this audit

- Connection, sensors, calculations, diagnostics, specs, coach, trips, storage, screens, demo mode and
  updater were each read by a checker. Some files were read only in part.
- **Not checked or not settled:** SAE standard texts (paid; public references used instead), scaling of
  sensor 6F, and part of the built-in car list (older Swifts, Alto K10, Venue, Nios, Tiago, Glanza,
  Taigun and several conflicting figures).
- **Demo mode is not proof of accuracy.** It uses the app's own formulas, repeats the DPF mistake and
  sends a fuel rate 3.6 times too low.
