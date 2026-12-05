# Supported PIDs

AutoPilot decodes **64 generic OBD-II parameters** from service 01 (SAE J1979 / ISO 15031-5 mode 01)
plus the diagnostic services 02, 03, 04, 07 and 0A. This page is generated from
`app/src/main/java/com/autopilot/obd/telemetry/pid/PidRegistry.kt`, so the formulas here are the ones
the app actually runs.

---

## Contents

- [How to read this table](#how-to-read-this-table)
- [Full parameter table](#full-parameter-table)
- [Diagnostic services](#diagnostic-services)
- [Support discovery](#support-discovery)
- [Oxygen sensor positions](#oxygen-sensor-positions)
- [Imperial conversion](#imperial-conversion)
- [Deliberately excluded PIDs](#deliberately-excluded-pids)

---

## How to read this table

| Column | Meaning |
| --- | --- |
| **PID** | Hex PID within service 01 (request is `01` + PID) |
| **Parameter** | The name shown in Live Data |
| **Short** | Compact label used on cards and pins |
| **Unit** | SI unit (SAE J1979 native), used for storage, CSV and PDF |
| **Formula** | Byte formula; `A` is the first data byte after `41 <pid>` |
| **Category** | Filter group in the Live screen |
| **Tier** | Polling priority: HIGH / MEDIUM / LOW |
| **Interval** | Minimum time between polls of this PID |
| **Imperial** | Shown in `°F`/`psi`/`mph`/`mi` on dashboards only |

**Tier** is a scheduling hint, not a promise of frequency. The scheduler polls all HIGH PIDs every
cycle, then rotates MEDIUM and LOW. On a slow link the intervals stretch; see
[ARCHITECTURE.md](ARCHITECTURE.md#the-polling-scheduler).

A PID only appears in the app if the vehicle's support bitmap says it exists. Every row here is a
*definition*; the effective list is per-vehicle.

---

## Full parameter table

| PID | Parameter | Short | Unit | Formula | Category | Tier | Interval | Imperial |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `04` | Calculated Engine Load | Load | % | `A * 100 / 255` | Engine | HIGH | 250 ms | — |
| `05` | Engine Coolant Temperature | Coolant | °C | `A - 40` | Engine | HIGH | 1000 ms | °F |
| `06` | Short Term Fuel Trim Bank 1 | STFT B1 | % | `(A - 128) * 100 / 128` | Fuel | MEDIUM | 500 ms | — |
| `07` | Long Term Fuel Trim Bank 1 | LTFT B1 | % | `(A - 128) * 100 / 128` | Fuel | MEDIUM | 1000 ms | — |
| `08` | Short Term Fuel Trim Bank 2 | STFT B2 | % | `(A - 128) * 100 / 128` | Fuel | MEDIUM | 500 ms | — |
| `09` | Long Term Fuel Trim Bank 2 | LTFT B2 | % | `(A - 128) * 100 / 128` | Fuel | MEDIUM | 1000 ms | — |
| `0A` | Fuel Pressure (gauge) | Fuel Press | kPa | `A * 3` | Fuel | LOW | 1000 ms | psi |
| `0B` | Intake Manifold Pressure | MAP | kPa | `A` | Air & intake | MEDIUM | 500 ms | psi |
| `0C` | Engine RPM | RPM | rpm | `((A * 256) + B) / 4` | Engine | HIGH | 200 ms | — |
| `0D` | Vehicle Speed | Speed | km/h | `A` | Vehicle | HIGH | 250 ms | mph |
| `0E` | Timing Advance | Timing | ° | `A / 2 - 64` | Engine | MEDIUM | 1000 ms | — |
| `0F` | Intake Air Temperature | IAT | °C | `A - 40` | Air & intake | MEDIUM | 1000 ms | °F |
| `10` | Mass Air Flow | MAF | g/s | `((A * 256) + B) / 100` | Air & intake | MEDIUM | 500 ms | — |
| `11` | Throttle Position | Throttle | % | `A * 100 / 255` | Engine | MEDIUM | 250 ms | — |
| `14` | O2 Sensor 1/1 Voltage | O2 B1S1 | V | `A / 200` | Emissions | MEDIUM | 1000 ms | — |
| `15` | O2 Sensor 1/2 Voltage | O2 B1S2 | V | `A / 200` | Emissions | MEDIUM | 1000 ms | — |
| `16` | O2 Sensor 1/3 Voltage | O2 B1S3 | V | `A / 200` | Emissions | MEDIUM | 1000 ms | — |
| `17` | O2 Sensor 1/4 Voltage | O2 B1S4 | V | `A / 200` | Emissions | MEDIUM | 1000 ms | — |
| `18` | O2 Sensor 2/1 Voltage | O2 B2S1 | V | `A / 200` | Emissions | MEDIUM | 1000 ms | — |
| `19` | O2 Sensor 2/2 Voltage | O2 B2S2 | V | `A / 200` | Emissions | MEDIUM | 1000 ms | — |
| `1A` | O2 Sensor 2/3 Voltage | O2 B2S3 | V | `A / 200` | Emissions | MEDIUM | 1000 ms | — |
| `1B` | O2 Sensor 2/4 Voltage | O2 B2S4 | V | `A / 200` | Emissions | MEDIUM | 1000 ms | — |
| `1C` | OBD Standard | OBD Std | — | `A (enumeration)` | Emissions | LOW | 60000 ms | — |
| `1D` | Oxygen Sensors Present | O2 Present | — | `A (bitmask)` | Emissions | LOW | 60000 ms | — |
| `1F` | Engine Run Time | Run Time | s | `(A * 256) + B` | Engine | LOW | 5000 ms | — |
| `21` | Distance With MIL On | MIL Dist | km | `(A * 256) + B` | Emissions | LOW | 5000 ms | mi |
| `22` | Fuel Rail Pressure (relative) | Rail Press | kPa | `((A * 256) + B) * 0.079` | Fuel | LOW | 1000 ms | — |
| `23` | Fuel Rail Gauge Pressure | Rail Press | kPa | `((A * 256) + B) * 10` | Fuel | LOW | 1000 ms | — |
| `2C` | Commanded EGR | EGR Cmd | % | `A * 100 / 255` | Emissions | LOW | 2000 ms | — |
| `2D` | EGR Error | EGR Err | % | `(A - 128) * 100 / 128` | Emissions | LOW | 2000 ms | — |
| `2E` | Commanded Evaporative Purge | EVAP Purge | % | `A * 100 / 255` | Emissions | LOW | 2000 ms | — |
| `2F` | Fuel Level | Fuel Level | % | `A * 100 / 255` | Fuel | LOW | 5000 ms | — |
| `30` | Warm-ups Since Codes Cleared | Warm-ups | — | `A` | Emissions | LOW | 30000 ms | — |
| `31` | Distance Since Codes Cleared | Dist Cleared | km | `(A * 256) + B` | Emissions | LOW | 30000 ms | mi |
| `32` | Evaporative System Vapour Pressure | EVAP Press | Pa | `signed(((A * 256) + B) / 4)` | Emissions | LOW | 5000 ms | — |
| `33` | Barometric Pressure | Baro | kPa | `A` | Air & intake | LOW | 10000 ms | — |
| `3C` | Catalyst Temperature Bank 1 Sensor 1 | Cat Temp | °C | `((A * 256) + B) / 10 - 40` | Emissions | LOW | 5000 ms | °F |
| `3D` | Catalyst Temperature Bank 2 Sensor 1 | Cat B2 Temp | °C | `((A * 256) + B) / 10 - 40` | Emissions | LOW | 5000 ms | °F |
| `42` | Control Module Voltage | Module V | V | `((A * 256) + B) / 1000` | Electrical | HIGH | 1000 ms | — |
| `43` | Absolute Engine Load | Abs Load | % | `((A * 256) + B) * 100 / 255` | Engine | LOW | 1000 ms | — |
| `44` | Commanded Equivalence Ratio | Eq Ratio | — | `((A * 256) + B) / 32768` | Fuel | LOW | 1000 ms | — |
| `45` | Relative Throttle Position | Rel Throttle | % | `A * 100 / 255` | Engine | MEDIUM | 500 ms | — |
| `46` | Ambient Air Temperature | Ambient | °C | `A - 40` | Vehicle | LOW | 10000 ms | °F |
| `47` | Absolute Throttle Position B | Throttle B | % | `A * 100 / 255` | Engine | LOW | 1000 ms | — |
| `48` | Absolute Throttle Position C | Throttle C | % | `A * 100 / 255` | Engine | LOW | 1000 ms | — |
| `49` | Accelerator Pedal Position D | Pedal D | % | `A * 100 / 255` | Engine | LOW | 1000 ms | — |
| `4A` | Accelerator Pedal Position E | Pedal E | % | `A * 100 / 255` | Engine | LOW | 1000 ms | — |
| `4B` | Accelerator Pedal Position F | Pedal F | % | `A * 100 / 255` | Engine | LOW | 1000 ms | — |
| `4C` | Commanded Throttle Actuator | Throttle Act | % | `A * 100 / 255` | Engine | MEDIUM | 500 ms | — |
| `4D` | Time Run With MIL On | MIL Time | min | `(A * 256) + B` | Emissions | LOW | 30000 ms | — |
| `4E` | Time Since Codes Cleared | Since Clear | min | `(A * 256) + B` | Emissions | LOW | 30000 ms | — |
| `51` | Fuel Type | Fuel Type | — | `A (enumeration)` | Fuel | LOW | 60000 ms | — |
| `52` | Ethanol Fuel Percentage | Ethanol | % | `A * 100 / 255` | Fuel | LOW | 10000 ms | — |
| `59` | Fuel Rail Absolute Pressure | Rail Abs | kPa | `((A * 256) + B) * 10` | Fuel | LOW | 1000 ms | — |
| `5A` | Relative Accelerator Pedal Position | Rel Pedal | % | `A * 100 / 255` | Engine | LOW | 1000 ms | — |
| `5B` | Hybrid Battery Remaining | Hybrid SoC | % | `A * 100 / 255` | Electrical | LOW | 10000 ms | — |
| `5C` | Engine Oil Temperature | Oil Temp | °C | `A - 40` | Engine | MEDIUM | 2000 ms | °F |
| `5D` | Fuel Injection Timing | Injection | ° | `(((A * 256) + B) / 128) - 210` | Fuel | LOW | 2000 ms | — |
| `5E` | Engine Fuel Rate | Fuel Rate | L/h | `((A * 256) + B) / 20` | Fuel | MEDIUM | 1000 ms | — |
| `5F` | Emission Requirements | Emissions Req | — | `A (enumeration)` | Emissions | LOW | 60000 ms | — |
| `61` | Driver's Demand Engine Torque | Demand Tq | % | `A - 125` | Engine | LOW | 1000 ms | — |
| `62` | Actual Engine Torque | Actual Tq | % | `A - 125` | Engine | LOW | 1000 ms | — |
| `63` | Engine Reference Torque | Ref Tq | Nm | `(A * 256) + B` | Engine | LOW | 60000 ms | — |
| `7C` | Diesel Particulate Filter Temperature | DPF Temp | °C | `((A * 256) + B) / 10 - 40` | Emissions | LOW | 5000 ms | °F |

**Total: 64 definitions.**

### Formula notes

- **Fuel trims (`06`–`09`)** return one meaningful byte. `128` is 0 %, each step is `100/128 %`. Some
  ECUs pad the reply; only `A` is read. Saturating at `0x00`/`0xFF` gives `-100 %` / `+99.2 %`.
- **`0E` Timing Advance** is `A/2 − 64`, so `0x80` is exactly 0° — a real value, not "no data".
- **`32` EVAP vapour pressure** is signed and has a 0.25 Pa resolution. The decoder applies the sign
  before scaling.
- **`44` equivalence ratio** is a 16-bit ratio over 32768; `1.0` is stoichiometric.
- **`5B` hybrid battery** is the raw state-of-charge percentage; it is *not* a battery-health metric.
- **`42` module voltage** is a 0.001 V word. It confirms the module is powered; it is not a battery
  load test.

Every decoder returns `null` when fewer bytes arrive than the formula needs. There is no path where a
short reply becomes `0.0`.

---

## Diagnostic services

| Service | Request | Purpose | Where shown |
| --- | --- | --- | --- |
| `01` | `01<pid>` | Live parameters and monitor status | Home, Live, Codes |
| `02` | `02<pid>00` | Freeze frame for the stored DTC | Codes → Freeze frame |
| `03` | `03` | Stored DTCs | Codes → Stored |
| `04` | `04` | Clear stored DTCs, freeze frame, readiness | Codes → Clear (confirmed) |
| `07` | `07` | Pending DTCs (one drive cycle) | Codes → Pending |
| `09` | `0902` | VIN (multi-frame) | Vehicle profile |
| `0A` | `0A` | Permanent DTCs | Codes → Permanent |

### Monitor status (mode 01, PID `01`)

Byte `A` carries the MIL lamp (bit 7) and the DTC count (bits 0–6). Bytes `B`/`C` carry monitor
completion, and `D` carries monitor availability. `ReadinessDecoder` maps these into 11 monitor keys
and distinguishes spark from compression ignition using bit 3 of byte `C`.

An incomplete monitor is a **set** bit. A monitor that the vehicle does not implement is reported as
*Not supported*, never as *Complete* — a "ready for inspection" claim depends on that distinction.

---

## Support discovery

Discovery does **not** brute-force every PID. It reads the eight standard bitmaps:

| Bitmap PID | Covers |
| --- | --- |
| `00` | `01`–`20` |
| `20` | `21`–`40` |
| `40` | `41`–`60` |
| `60` | `61`–`80` |
| `80` | `81`–`A0` |
| `A0` | `A1`–`C0` |
| `C0` | `C1`–`E0` |
| `E0` | `E1`–`FF` |

Each bitmap's last byte, bit 0, says whether the next range exists. Discovery stops at the first
"no" — but it follows chaining correctly, so a vehicle that advertises `40` still gets module voltage
(`42`) and pedal positions (`49`–`4B`). That chaining bug is covered by a unit test.

If a vehicle answers no bitmaps at all, the app falls back to a small core set (RPM, speed, coolant,
load, throttle, IAT, module voltage) and labels anything that fails as `NO DATA` rather than hiding it.

---

## Oxygen sensor positions

PIDs `14`–`1B` are **positions in a list**, not fixed physical sensors. The list is declared by
either PID `13` (2 banks × 4 sensors) or PID `1D` (4 banks × 2 sensors):

| PID | 2-bank layout (PID 13) | 4-bank layout (PID 1D) |
| --- | --- | --- |
| `14` | Bank 1 Sensor 1 | Bank 1 Sensor 1 |
| `15` | Bank 1 Sensor 2 | Bank 1 Sensor 2 |
| `16` | Bank 1 Sensor 3 | Bank 2 Sensor 1 |
| `17` | Bank 1 Sensor 4 | Bank 2 Sensor 2 |
| `18` | Bank 2 Sensor 1 | Bank 3 Sensor 1 |
| `19` | Bank 2 Sensor 2 | Bank 3 Sensor 2 |
| `1A` | Bank 2 Sensor 3 | Bank 4 Sensor 1 |
| `1B` | Bank 2 Sensor 4 | Bank 4 Sensor 2 |

AutoPilot labels the **2-bank** mapping (`O2 B1S1` … `O2 B2S4`), which covers the large majority of
petrol vehicles. On a car that declares the 4-bank layout, the same position numbers refer to
different physical sensors. The app shows positions it can verify from the reply, not sensor names it
cannot. A single row per position is polled, so no position is silently skipped — an earlier indexing
bug duplicated `16`/`17` and is now pinned by a test.

---

## Imperial conversion

Unit selection is **presentation only**. Stored telemetry, CSV and PDF always stay metric SI so a
history remains comparable across sessions and regions.

| Metric | Imperial | Applies to |
| --- | --- | --- |
| `°C` | `°F` | Coolant, IAT, ambient, oil, catalyst, DPF |
| `km/h` | `mph` | Vehicle speed |
| `km` | `mi` | MIL distance, distance since cleared |
| `kPa` | `psi` | MAP, fuel pressure, barometric |

RPM, percent, volts, g/s, L/h, Nm and degrees have no imperial form.

---

## Deliberately excluded PIDs

These are omitted on purpose rather than forgotten:

- **Manufacturer-specific PIDs** in the `E0`–`FF` ranges. Their scaling varies by maker and cannot be
  decoded generically; showing a guessed number would violate the data-integrity rules.
- **`12`–`1F` auxiliary status bitmaps** and other rarely implemented booleans, except `1C`, `1D`, `1F`
  which are useful for diagnostics.
- **Mode 06** (on-board monitor test results). The layout is complex and per-monitor; it is a natural
  next milestone, not part of phase 1.
- **PID `01` as a dashboard row.** It is decoded for MIL/readiness but is not presented as a
  measurement.

---

## Related documents

- [README.md](README.md) — overview and usage
- [ARCHITECTURE.md](ARCHITECTURE.md) — scheduler, parser, storage
- [ADAPTER_COMPATIBILITY.md](ADAPTER_COMPATIBILITY.md) — transports and troubleshooting
- [TEST_RESULTS.md](TEST_RESULTS.md) — decoder and parser coverage
