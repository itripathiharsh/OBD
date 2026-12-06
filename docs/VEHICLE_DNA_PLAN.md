# Vehicle DNA, coaching and health upgrade: file plan

What exists already:

| Feature | Status before | Where |
|---|---|---|
| Polling | Priority-weighted scheduler, no explicit tiers | `telemetry/scheduler/TelemetryScheduler.kt` |
| VIN | Read once with `0902`. Broken on CAN cars with headers off: the ELM327 prints `014` / `0:…` / `1:…` and the parser dropped those lines | `obd/services/PidDiscoveryService.kt`, `obd/elm327/ElmResponse.kt` |
| Vehicle profile | One auto-created profile, reused for every car, no VIN matching | `ObdSessionController.ensureVehicle` |
| Specs | None. Displacement parsed from free-text, fuel type from PID 51 | — |
| Analysis | Rule engine with fixed generic thresholds | `analysis/` |
| Recording | Manual start/stop sessions | `recording/` |

## Research results that shaped the design

- **NHTSA vPIC** (`decodevinvalues`) works for vehicles sold in the US. For Indian WMIs (MA3 Maruti, MAL Hyundai, …) it returns empty fields with error 7, "manufacturer not registered". It also rarely fills `CurbWeightLB`, transmission or torque. So:
  1. a local WMI table identifies the maker for any VIN;
  2. a bundled catalog covers popular Indian-market models;
  3. NHTSA fills what it can for US-market VINs;
  4. every field records where it came from (ECU, NHTSA, catalog, estimated, you), and you can edit it.
- **No LLM "enrichment".** A language model would invent plausible-looking specs. A wrong redline or displacement silently corrupts every downstream calculation, so missing values are estimated from fuel type and displacement and labelled *Estimated*.
- **UDS `22F190`** is sent physically to `7E0` (`ATSH7E0`); the header is restored to `7DF` afterwards. It is tried only on 11-bit CAN, before polling starts.
- **Diesel fuel flow from MAF is not valid.** Diesels run at an air-fuel ratio of 18–70:1, not 14.5. Order of preference: PID 5E (fuel rate), then MAF ÷ AFR (petrol 14.7, CNG 17.2), then speed-density (MAP/IAT/RPM with cached displacement, volumetric efficiency 0.85). For a diesel without 5E, consumption shows "not available" rather than a number that is 3× wrong.
- **`ATZ` is not part of the latency benchmark.** It resets the adapter mid-session, losing protocol and headers. The benchmark times `ATI`, `ATRV`, `ATDPN` and 10× `010C`/`010D`. It also probes v1.3–v2.0 AT commands to flag missing features; a "v1.5" banner is a known clone signature, since Elm Electronics never released v1.5.
- **Voltage on tier 3 (10 s) would miss cranking dips**, which last about 1 s. Voltage is therefore polled fast while the engine is off or cranking and for 60 s after start, then drops to tier 3.

## Files

| Area | File | Purpose |
|---|---|---|
| VIN | `vehicle/vin/Vin.kt` | Validation (length, I/O/Q, check digit), WMI table, model-year decode, `VinParser` for Mode 09 (CAN and legacy) and UDS |
| Parser fix | `obd/elm327/ElmResponse.kt` | Assembles ELM CAN multi-frame `NNN` + `n:` segment output |
| VIN read | `obd/services/PidDiscoveryService.kt` | `0902` → `22F190` fallback → null (manual entry) |
| Specs model | `vehicle/specs/VehicleSpecs.kt` | Normalised specs, fuel/aspiration/transmission enums, derived defaults with provenance |
| Online | `vehicle/specs/NhtsaClient.kt` | vPIC decode, makes/models lookups, minimal JSON reader, timeouts |
| Catalog | `vehicle/specs/SpecCatalog.kt` | Bundled Make → Model → Variant specs (India-first) |
| Cache | `database/entities/SpecEntities.kt`, `database/dao/SpecDao.kt` | `vehicle_specs` (1:1 with vehicle) and `trips`; DB v3 migration |
| Orchestration | `vehicle/specs/VehicleDnaService.kt` | On connect: VIN → garage match → cached specs, else catalog/NHTSA → save |
| Garage | `ObdSessionController` | Picks the profile by VIN; a new VIN gets a new profile; manual VIN entry and catalog selection |
| Polling | `telemetry/scheduler/PollTiers.kt` | Tier table 200 ms / 1 s / 10 s plus a slow rotation for everything else, adaptive voltage |
| Math | `analysis/FuelMath.kt` | Fuel flow chain, km/L (km/kg for CNG), % of rated, estimated wheel power and torque |
| Health | `analysis/HealthScore.kt` | Four weighted pillars (30/25/25/20) |
| DTC | `diagnostics/dtc/DtcInterpreter.kt` | Urgency (safe / service soon / stop), top 3 parts, freeze-frame context |
| Adapter | `obd/services/AdapterBenchmark.kt` | Latency and clone heuristics |
| Coaching | `coaching/DrivingCoach.kt`, `coaching/VoiceCoach.kt` | Spec-calibrated events, eco score, idle waste, text-to-speech |
| Trips | `coaching/TripLogger.kt` | Automatic start/finish, report card saved to `trips` |
| Inspection | `ui/screens/tools/UsedCarInspectionScreen.kt` | Guided 3 steps |
| HUD | `ui/screens/tools/HudScreen.kt` | Mirrored high-contrast, shift bar against redline |
| UI | `ui/screens/garage/*` | Onboarding (VIN / catalog), garage switcher, My Car Specs editor, trips and report card |
