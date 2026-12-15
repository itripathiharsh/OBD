# Supported PIDs

CarReadout decodes **194 values from 129 generic OBD-II requests** in service 01 (SAE J1979 / ISO 15031-5 mode 01)
plus the diagnostic services 02, 03, 04, 06, 07, 09 and 0A. This page is generated from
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

Polling speed is set in `PollTiers.kt`: speed, rpm, pedal, throttle and load fastest; fuel-flow values about once a
second; slow values such as temperatures less often. On a slow adapter every interval stretches; see
[ARCHITECTURE.md](ARCHITECTURE.md#the-polling-scheduler).

A PID only appears in the app if the vehicle's support bitmap says it exists. Every row here is a
*definition*; the effective list is per-vehicle.

---

## Full parameter table

| PID | Parameter | Short | Unit | Formula | Category |
| --- | --- | --- | --- | --- | --- |
| `03` | Fuel System Status | Fuel Sys | — | `A (fuel system 1 status code)` | Fuel |
| `04` | Calculated Engine Load | Load | % | `A * 100 / 255` | Engine |
| `05` | Engine Coolant Temperature | Coolant | °C | `A - 40` | Engine |
| `06` | Short Term Fuel Trim Bank 1 | STFT B1 | % | `(A - 128) * 100 / 128` | Fuel |
| `07` | Long Term Fuel Trim Bank 1 | LTFT B1 | % | `(A - 128) * 100 / 128` | Fuel |
| `08` | Short Term Fuel Trim Bank 2 | STFT B2 | % | `(A - 128) * 100 / 128` | Fuel |
| `09` | Long Term Fuel Trim Bank 2 | LTFT B2 | % | `(A - 128) * 100 / 128` | Fuel |
| `0A` | Fuel Pressure (gauge) | Fuel Press | kPa | `A * 3` | Fuel |
| `0B` | Intake Manifold Pressure | MAP | kPa | `A` | Air & intake |
| `0C` | Engine RPM | RPM | rpm | `((A * 256) + B) / 4` | Engine |
| `0D` | Vehicle Speed | Speed | km/h | `A` | Vehicle |
| `0E` | Timing Advance | Timing | ° | `A / 2 - 64` | Engine |
| `0F` | Intake Air Temperature | IAT | °C | `A - 40` | Air & intake |
| `10` | Mass Air Flow | MAF | g/s | `((A * 256) + B) / 100` | Air & intake |
| `11` | Throttle Position | Throttle | % | `A * 100 / 255` | Engine |
| `12` | Commanded Secondary Air Status | Sec Air | — | `A (bit code)` | Emissions |
| `13` | Oxygen Sensors Present (2 banks) | O2 Fitted | — | `A (bitmask)` | Emissions |
| `14` | O2 Sensor 1/1 Voltage | O2 B1S1 | V | `A / 200` | Emissions |
| `15` | O2 Sensor 1/2 Voltage | O2 B1S2 | V | `A / 200` | Emissions |
| `16` | O2 Sensor 1/3 Voltage | O2 B1S3 | V | `A / 200` | Emissions |
| `17` | O2 Sensor 1/4 Voltage | O2 B1S4 | V | `A / 200` | Emissions |
| `18` | O2 Sensor 2/1 Voltage | O2 B2S1 | V | `A / 200` | Emissions |
| `19` | O2 Sensor 2/2 Voltage | O2 B2S2 | V | `A / 200` | Emissions |
| `1A` | O2 Sensor 2/3 Voltage | O2 B2S3 | V | `A / 200` | Emissions |
| `1B` | O2 Sensor 2/4 Voltage | O2 B2S4 | V | `A / 200` | Emissions |
| `1C` | OBD Standard | OBD Std | — | `A (enumeration)` | Emissions |
| `1D` | Oxygen Sensors Present | O2 Present | — | `A (bitmask)` | Emissions |
| `1E` | Auxiliary Input Status (PTO) | PTO | — | `A0` | Vehicle |
| `1F` | Engine Run Time | Run Time | s | `(A * 256) + B` | Engine |
| `21` | Distance With MIL On | MIL Dist | km | `(A * 256) + B` | Emissions |
| `22` | Fuel Rail Pressure (relative) | Rail Press | kPa | `((A * 256) + B) * 0.079` | Fuel |
| `23` | Fuel Rail Gauge Pressure | Rail Press | kPa | `((A * 256) + B) * 10` | Fuel |
| `24` | O2 Sensor 1 Lambda (wide-band, B1S1) | λ B1S1 | λ | `(256A + B) × 2 / 65536` | Emissions |
| `24` | O2 Sensor 1 Voltage (wide-band, B1S1) | O2 V B1S1 | V | `(256C + D) × 8 / 65536` | Emissions |
| `25` | O2 Sensor 2 Lambda (wide-band, B1S2) | λ B1S2 | λ | `(256A + B) × 2 / 65536` | Emissions |
| `25` | O2 Sensor 2 Voltage (wide-band, B1S2) | O2 V B1S2 | V | `(256C + D) × 8 / 65536` | Emissions |
| `26` | O2 Sensor 3 Lambda (wide-band, B1S3) | λ B1S3 | λ | `(256A + B) × 2 / 65536` | Emissions |
| `26` | O2 Sensor 3 Voltage (wide-band, B1S3) | O2 V B1S3 | V | `(256C + D) × 8 / 65536` | Emissions |
| `27` | O2 Sensor 4 Lambda (wide-band, B1S4) | λ B1S4 | λ | `(256A + B) × 2 / 65536` | Emissions |
| `27` | O2 Sensor 4 Voltage (wide-band, B1S4) | O2 V B1S4 | V | `(256C + D) × 8 / 65536` | Emissions |
| `28` | O2 Sensor 5 Lambda (wide-band, B2S1) | λ B2S1 | λ | `(256A + B) × 2 / 65536` | Emissions |
| `28` | O2 Sensor 5 Voltage (wide-band, B2S1) | O2 V B2S1 | V | `(256C + D) × 8 / 65536` | Emissions |
| `29` | O2 Sensor 6 Lambda (wide-band, B2S2) | λ B2S2 | λ | `(256A + B) × 2 / 65536` | Emissions |
| `29` | O2 Sensor 6 Voltage (wide-band, B2S2) | O2 V B2S2 | V | `(256C + D) × 8 / 65536` | Emissions |
| `2A` | O2 Sensor 7 Lambda (wide-band, B2S3) | λ B2S3 | λ | `(256A + B) × 2 / 65536` | Emissions |
| `2A` | O2 Sensor 7 Voltage (wide-band, B2S3) | O2 V B2S3 | V | `(256C + D) × 8 / 65536` | Emissions |
| `2B` | O2 Sensor 8 Lambda (wide-band, B2S4) | λ B2S4 | λ | `(256A + B) × 2 / 65536` | Emissions |
| `2B` | O2 Sensor 8 Voltage (wide-band, B2S4) | O2 V B2S4 | V | `(256C + D) × 8 / 65536` | Emissions |
| `2C` | Commanded EGR | EGR Cmd | % | `A * 100 / 255` | Emissions |
| `2D` | EGR Error | EGR Err | % | `(A - 128) * 100 / 128` | Emissions |
| `2E` | Commanded Evaporative Purge | EVAP Purge | % | `A * 100 / 255` | Emissions |
| `2F` | Fuel Level | Fuel Level | % | `A * 100 / 255` | Fuel |
| `30` | Warm-ups Since Codes Cleared | Warm-ups | — | `A` | Emissions |
| `31` | Distance Since Codes Cleared | Dist Cleared | km | `(A * 256) + B` | Emissions |
| `32` | Evaporative System Vapour Pressure | EVAP Press | Pa | `signed(((A * 256) + B) / 4)` | Emissions |
| `33` | Barometric Pressure | Baro | kPa | `A` | Air & intake |
| `34` | O2 Sensor 1 Lambda (current type, B1S1) | λ B1S1 (I) | λ | `(256A + B) × 2 / 65536` | Emissions |
| `34` | O2 Sensor 1 Pump Current (B1S1) | O2 mA B1S1 | mA | `(256C + D) / 256 − 128` | Emissions |
| `35` | O2 Sensor 2 Lambda (current type, B1S2) | λ B1S2 (I) | λ | `(256A + B) × 2 / 65536` | Emissions |
| `35` | O2 Sensor 2 Pump Current (B1S2) | O2 mA B1S2 | mA | `(256C + D) / 256 − 128` | Emissions |
| `36` | O2 Sensor 3 Lambda (current type, B1S3) | λ B1S3 (I) | λ | `(256A + B) × 2 / 65536` | Emissions |
| `36` | O2 Sensor 3 Pump Current (B1S3) | O2 mA B1S3 | mA | `(256C + D) / 256 − 128` | Emissions |
| `37` | O2 Sensor 4 Lambda (current type, B1S4) | λ B1S4 (I) | λ | `(256A + B) × 2 / 65536` | Emissions |
| `37` | O2 Sensor 4 Pump Current (B1S4) | O2 mA B1S4 | mA | `(256C + D) / 256 − 128` | Emissions |
| `38` | O2 Sensor 5 Lambda (current type, B2S1) | λ B2S1 (I) | λ | `(256A + B) × 2 / 65536` | Emissions |
| `38` | O2 Sensor 5 Pump Current (B2S1) | O2 mA B2S1 | mA | `(256C + D) / 256 − 128` | Emissions |
| `39` | O2 Sensor 6 Lambda (current type, B2S2) | λ B2S2 (I) | λ | `(256A + B) × 2 / 65536` | Emissions |
| `39` | O2 Sensor 6 Pump Current (B2S2) | O2 mA B2S2 | mA | `(256C + D) / 256 − 128` | Emissions |
| `3A` | O2 Sensor 7 Lambda (current type, B2S3) | λ B2S3 (I) | λ | `(256A + B) × 2 / 65536` | Emissions |
| `3A` | O2 Sensor 7 Pump Current (B2S3) | O2 mA B2S3 | mA | `(256C + D) / 256 − 128` | Emissions |
| `3B` | O2 Sensor 8 Lambda (current type, B2S4) | λ B2S4 (I) | λ | `(256A + B) × 2 / 65536` | Emissions |
| `3B` | O2 Sensor 8 Pump Current (B2S4) | O2 mA B2S4 | mA | `(256C + D) / 256 − 128` | Emissions |
| `3C` | Catalyst Temperature Bank 1 Sensor 1 | Cat Temp | °C | `((A * 256) + B) / 10 - 40` | Emissions |
| `3D` | Catalyst Temperature Bank 2 Sensor 1 | Cat B2 Temp | °C | `((A * 256) + B) / 10 - 40` | Emissions |
| `3E` | Catalyst Temperature Bank 1 Sensor 2 | Cat B1S2 | °C | `(256A + B) / 10 − 40` | Emissions |
| `3F` | Catalyst Temperature Bank 2 Sensor 2 | Cat B2S2 | °C | `(256A + B) / 10 − 40` | Emissions |
| `42` | Control Module Voltage | Module V | V | `((A * 256) + B) / 1000` | Electrical |
| `43` | Absolute Engine Load | Abs Load | % | `((A * 256) + B) * 100 / 255` | Engine |
| `44` | Commanded Equivalence Ratio | Eq Ratio | — | `((A * 256) + B) / 32768` | Fuel |
| `45` | Relative Throttle Position | Rel Throttle | % | `A * 100 / 255` | Engine |
| `46` | Ambient Air Temperature | Ambient | °C | `A - 40` | Vehicle |
| `47` | Absolute Throttle Position B | Throttle B | % | `A * 100 / 255` | Engine |
| `48` | Absolute Throttle Position C | Throttle C | % | `A * 100 / 255` | Engine |
| `49` | Accelerator Pedal Position D | Pedal D | % | `A * 100 / 255` | Engine |
| `4A` | Accelerator Pedal Position E | Pedal E | % | `A * 100 / 255` | Engine |
| `4B` | Accelerator Pedal Position F | Pedal F | % | `A * 100 / 255` | Engine |
| `4C` | Commanded Throttle Actuator | Throttle Act | % | `A * 100 / 255` | Engine |
| `4D` | Time Run With MIL On | MIL Time | min | `(A * 256) + B` | Emissions |
| `4E` | Time Since Codes Cleared | Since Clear | min | `(A * 256) + B` | Emissions |
| `4F` | Maximum Equivalence Ratio | Max λ | — | `A` | Other |
| `4F` | Maximum O2 Sensor Voltage | Max O2 V | V | `B` | Other |
| `4F` | Maximum O2 Sensor Current | Max O2 mA | mA | `C` | Other |
| `4F` | Maximum Intake Manifold Pressure | Max MAP | kPa | `D × 10` | Other |
| `50` | Maximum Air Flow Rate | Max MAF | g/s | `A × 10` | Other |
| `51` | Fuel Type | Fuel Type | — | `A (enumeration)` | Fuel |
| `52` | Ethanol Fuel Percentage | Ethanol | % | `A * 100 / 255` | Fuel |
| `53` | Absolute EVAP Vapour Pressure | EVAP Abs | kPa | `(256A + B) / 200` | Emissions |
| `54` | EVAP Vapour Pressure (wide range) | EVAP Pa | Pa | `signed(256A + B)` | Emissions |
| `55` | Short Term Secondary O2 Trim Bank 1 | ST O2 Trim B1 | % | `(A − 128) × 100 / 128` | Fuel |
| `56` | Long Term Secondary O2 Trim Bank 1 | LT O2 Trim B1 | % | `(A − 128) × 100 / 128` | Fuel |
| `57` | Short Term Secondary O2 Trim Bank 2 | ST O2 Trim B2 | % | `(A − 128) × 100 / 128` | Fuel |
| `58` | Long Term Secondary O2 Trim Bank 2 | LT O2 Trim B2 | % | `(A − 128) × 100 / 128` | Fuel |
| `59` | Fuel Rail Absolute Pressure | Rail Abs | kPa | `((A * 256) + B) * 10` | Fuel |
| `5A` | Relative Accelerator Pedal Position | Rel Pedal | % | `A * 100 / 255` | Engine |
| `5B` | Hybrid Battery Remaining | Hybrid SoC | % | `A * 100 / 255` | Electrical |
| `5C` | Engine Oil Temperature | Oil Temp | °C | `A - 40` | Engine |
| `5D` | Fuel Injection Timing | Injection | ° | `(((A * 256) + B) / 128) - 210` | Fuel |
| `5E` | Engine Fuel Rate | Fuel Rate | L/h | `((A * 256) + B) / 20` | Fuel |
| `5F` | Emission Requirements | Emissions Req | — | `A (enumeration)` | Emissions |
| `61` | Driver's Demand Engine Torque | Demand Tq | % | `A - 125` | Engine |
| `62` | Actual Engine Torque | Actual Tq | % | `A - 125` | Engine |
| `63` | Engine Reference Torque | Ref Tq | Nm | `(A * 256) + B` | Engine |
| `64` | Engine Percent Torque Idle | Tq Idle | % | `A − 125` | Engine |
| `64` | Engine Percent Torque Point 1 | Tq Point 1 | % | `B − 125` | Engine |
| `64` | Engine Percent Torque Point 2 | Tq Point 2 | % | `C − 125` | Engine |
| `64` | Engine Percent Torque Point 3 | Tq Point 3 | % | `D − 125` | Engine |
| `64` | Engine Percent Torque Point 4 | Tq Point 4 | % | `E − 125` | Engine |
| `66` | Mass Air Flow Sensor A | MAF A | g/s | `A0; (256B + C) / 32` | Air & intake |
| `66` | Mass Air Flow Sensor B | MAF B | g/s | `A1; (256D + E) / 32` | Air & intake |
| `67` | Engine Coolant Temperature Sensor 1 | Coolant 1 | °C | `A0 = supported; byte − 40 (B)` | Engine |
| `67` | Engine Coolant Temperature Sensor 2 | Coolant 2 | °C | `A1 = supported; byte − 40 (C)` | Engine |
| `68` | Intake Air Temperature Sensor 1 | IAT 1 | °C | `A0 = supported; byte − 40 (B)` | Air & intake |
| `68` | Intake Air Temperature Sensor 2 | IAT 2 | °C | `A1 = supported; byte − 40 (C)` | Air & intake |
| `69` | Commanded EGR A | EGR A Cmd | % | `A0; B × 100 / 255` | Emissions |
| `69` | Actual EGR A | EGR A Act | % | `A1; C × 100 / 255` | Emissions |
| `69` | EGR A Error | EGR A Err | % | `A2; (D − 128) × 100 / 128` | Emissions |
| `6A` | Commanded Intake Air Flow Control A | Air Flap Cmd | % | `A0; B × 100 / 255` | Air & intake |
| `6A` | Relative Intake Air Flow Position A | Air Flap Act | % | `A1; C × 100 / 255` | Air & intake |
| `6B` | EGR Temperature Bank 1 Sensor 1 | EGR Temp 1 | °C | `A0 = supported; byte − 40 (B)` | Emissions |
| `6B` | EGR Temperature Bank 1 Sensor 2 | EGR Temp 2 | °C | `A1 = supported; byte − 40 (C)` | Emissions |
| `6C` | Commanded Throttle Actuator A | Thr Act A | % | `A0; B × 100 / 255` | Engine |
| `6C` | Relative Throttle Position A | Thr Rel A | % | `A1; C × 100 / 255` | Engine |
| `6D` | Commanded Fuel Rail Pressure | Rail Cmd | kPa | `A0; (256B + C) × 10` | Fuel |
| `6D` | Actual Fuel Rail Pressure | Rail Act | kPa | `A1; (256D + E) × 10` | Fuel |
| `6D` | Fuel Temperature | Fuel Temp | °C | `A2; F − 40` | Fuel |
| `6E` | Commanded Injection Control Pressure | Inj P Cmd | kPa | `A0; (256B + C) × 10` | Fuel |
| `6E` | Actual Injection Control Pressure | Inj P Act | kPa | `A1; (256D + E) × 10` | Fuel |
| `6F` | Turbo Compressor Inlet Pressure A | Turbo In A | kPa | `A0 = supported; byte (kPa) (B)` | Air & intake |
| `6F` | Turbo Compressor Inlet Pressure B | Turbo In B | kPa | `A1 = supported; byte (kPa) (C)` | Air & intake |
| `70` | Commanded Boost Pressure A | Boost Cmd | kPa | `A0; (256B + C) × 0.03125` | Air & intake |
| `70` | Actual Boost Pressure A | Boost Act | kPa | `A1; (256D + E) × 0.03125` | Air & intake |
| `71` | Commanded VGT A Position | VGT Cmd | % | `A0; B × 100 / 255` | Air & intake |
| `71` | Actual VGT A Position | VGT Act | % | `A1; C × 100 / 255` | Air & intake |
| `72` | Commanded Wastegate A Position | WG Cmd | % | `A0; B × 100 / 255` | Air & intake |
| `72` | Actual Wastegate A Position | WG Act | % | `A1; C × 100 / 255` | Air & intake |
| `73` | Exhaust Pressure Bank 1 | Exh P B1 | kPa | `A0; (256B + C) × 0.01` | Emissions |
| `73` | Exhaust Pressure Bank 2 | Exh P B2 | kPa | `A1; (256D + E) × 0.01` | Emissions |
| `74` | Turbocharger A Speed | Turbo RPM | rpm | `A0; (256B + C) × 10` | Air & intake |
| `74` | Turbocharger B Speed | Turbo B RPM | rpm | `A1; (256D + E) × 10` | Air & intake |
| `75` | Turbo A Compressor Inlet Temperature | TA comp in | °C | `A0; B − 40` | Air & intake |
| `75` | Turbo A Compressor Outlet Temperature | TA comp out | °C | `A1; C − 40` | Air & intake |
| `75` | Turbo A Turbine Inlet Temperature | TA turb in | °C | `A2; (256D + E) / 10 − 40` | Emissions |
| `75` | Turbo A Turbine Outlet Temperature | TA turb out | °C | `A3; (256F + G) / 10 − 40` | Emissions |
| `76` | Turbo B Compressor Inlet Temperature | TB comp in | °C | `A0; B − 40` | Air & intake |
| `76` | Turbo B Compressor Outlet Temperature | TB comp out | °C | `A1; C − 40` | Air & intake |
| `76` | Turbo B Turbine Inlet Temperature | TB turb in | °C | `A2; (256D + E) / 10 − 40` | Emissions |
| `76` | Turbo B Turbine Outlet Temperature | TB turb out | °C | `A3; (256F + G) / 10 − 40` | Emissions |
| `77` | Charge Air Cooler Temperature Bank 1 Sensor 1 | CAC Temp 1 | °C | `A0 = supported; byte − 40 (B)` | Air & intake |
| `77` | Charge Air Cooler Temperature Bank 1 Sensor 2 | CAC Temp 2 | °C | `A1 = supported; byte − 40 (C)` | Air & intake |
| `78` | Exhaust Gas Temperature Bank 1 Sensor 1 | EGT B1S1 | °C | `A0 = supported; (256·byte + next) / 10 − 40` | Emissions |
| `78` | Exhaust Gas Temperature Bank 1 Sensor 2 | EGT B1S2 | °C | `A1 = supported; (256·byte + next) / 10 − 40` | Emissions |
| `78` | Exhaust Gas Temperature Bank 1 Sensor 3 | EGT B1S3 | °C | `A2 = supported; (256·byte + next) / 10 − 40` | Emissions |
| `78` | Exhaust Gas Temperature Bank 1 Sensor 4 | EGT B1S4 | °C | `A3 = supported; (256·byte + next) / 10 − 40` | Emissions |
| `79` | Exhaust Gas Temperature Bank 2 Sensor 1 | EGT B2S1 | °C | `A0 = supported; (256·byte + next) / 10 − 40` | Emissions |
| `79` | Exhaust Gas Temperature Bank 2 Sensor 2 | EGT B2S2 | °C | `A1 = supported; (256·byte + next) / 10 − 40` | Emissions |
| `79` | Exhaust Gas Temperature Bank 2 Sensor 3 | EGT B2S3 | °C | `A2 = supported; (256·byte + next) / 10 − 40` | Emissions |
| `79` | Exhaust Gas Temperature Bank 2 Sensor 4 | EGT B2S4 | °C | `A3 = supported; (256·byte + next) / 10 − 40` | Emissions |
| `7A` | DPF Differential Pressure Bank 1 | DPF ΔP B1 | kPa | `A0; signed(256B + C) × 0.01` | Emissions |
| `7A` | DPF Inlet Pressure Bank 1 | DPF in B1 | kPa | `A1; (256D + E) × 0.01` | Emissions |
| `7A` | DPF Outlet Pressure Bank 1 | DPF out B1 | kPa | `A2; (256F + G) × 0.01` | Emissions |
| `7B` | DPF Differential Pressure Bank 2 | DPF ΔP B2 | kPa | `A0; signed(256B + C) × 0.01` | Emissions |
| `7B` | DPF Inlet Pressure Bank 2 | DPF in B2 | kPa | `A1; (256D + E) × 0.01` | Emissions |
| `7B` | DPF Outlet Pressure Bank 2 | DPF out B2 | kPa | `A2; (256F + G) × 0.01` | Emissions |
| `7C` | Diesel Particulate Filter Temperature | DPF Temp | °C | `A0; (256B + C) / 10 - 40` | Emissions |
| `7C` | DPF Outlet Temperature Bank 1 | DPF out T | °C | `A1; (256D + E) / 10 − 40` | Emissions |
| `7F` | Total Engine Run Time | Total Run | h | `A0; (B..E) seconds / 3600` | Engine |
| `7F` | Total Idle Run Time | Total Idle | h | `A1; (F..I) seconds / 3600` | Engine |
| `7F` | Total PTO Run Time | Total PTO | h | `A2; (J..M) seconds / 3600` | Engine |
| `83` | NOx Sensor Bank 1 Sensor 1 | NOx B1S1 | ppm | `A0; 256B + C (A4 = no result yet)` | Emissions |
| `83` | NOx Sensor Bank 1 Sensor 2 | NOx B1S2 | ppm | `A1; 256D + E` | Emissions |
| `84` | Manifold Surface Temperature | Manifold T | °C | `A − 40` | Emissions |
| `85` | NOx Reagent (AdBlue) Tank Level | AdBlue | % | `A2; F × 100 / 255` | Emissions |
| `8D` | Throttle Position G | Throttle G | % | `A × 100 / 255` | Engine |
| `8E` | Engine Friction Percent Torque | Friction Tq | % | `A − 125` | Engine |
| `9B` | DEF (AdBlue) Tank Level | DEF Level | % | `A3; D × 100 / 255` | Emissions |
| `9B` | DEF Concentration | DEF Conc | % | `A1; B × 0.25` | Emissions |
| `9B` | DEF Tank Temperature | DEF Temp | °C | `A2; C − 40` | Emissions |
| `9D` | Engine Fuel Rate (mass) | Fuel g/s | g/s | `(256A + B) × 0.02` | Fuel |
| `9D` | Vehicle Fuel Rate (mass) | Veh Fuel g/s | g/s | `(256C + D) × 0.02` | Fuel |
| `9E` | Engine Exhaust Flow Rate | Exh Flow | kg/h | `(256A + B) × 0.2` | Emissions |
| `A2` | Cylinder Fuel Rate | Cyl Fuel | mg/st | `(256A + B) / 32` | Fuel |
| `A4` | Transmission Gear Ratio | Gear Ratio | — | `A1 = supported; (256C + D) / 1000` | Transmission |
| `A4` | Transmission Actual Gear | Gear | — | `A0 = supported; B bits 7-4` | Transmission |
| `A6` | Odometer | Odometer | km | `(A·2²⁴ + B·2¹⁶ + C·2⁸ + D) / 10` | Vehicle |

**Total: 194 values from 129 requests.** In newer formulas a first term such as `A0` means "only if that bit says the sensor is fitted".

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

CarReadout reads which layout the car declares when it connects and names the sensors accordingly: the 4-bank names
when the car supports PID `1D` and not `13`, otherwise the 2-bank names.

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

Calculated figures also convert: km/L to US mpg, litres to US gallons, g/km to g/mi. RPM, percent, volts, g/s and Nm
stay as they are.

---

## Deliberately excluded PIDs

These are omitted on purpose rather than forgotten:

- **Manufacturer-specific PIDs** in the `E0`–`FF` ranges. Their scaling varies by maker and cannot be
  decoded generically; showing a guessed number would violate the data-integrity rules.
- **`12`–`1F` auxiliary status bitmaps** and other rarely implemented booleans, except `1C`, `1D`, `1F`
  which are useful for diagnostics.
- **PID `01` as a dashboard row.** It is decoded for MIL/readiness but is not presented as a
  measurement.

---

## Related documents

- [README.md](README.md) — overview and usage
- [ARCHITECTURE.md](ARCHITECTURE.md) — scheduler, parser, storage
- [ADAPTER_COMPATIBILITY.md](ADAPTER_COMPATIBILITY.md) — transports and troubleshooting
- [TEST_RESULTS.md](TEST_RESULTS.md) — decoder and parser coverage
