# Architecture

AutoPilot Intelligence is a single-module Android app (`:app`, package `com.autopilot.obd`) written in
Kotlin with Jetpack Compose. It follows a layered MVVM design with a manually wired dependency
container. This document explains how the layers fit, how a byte from the adapter becomes a number on
a screen, and why several unusual decisions were made.

---

## Contents

- [Principles](#principles)
- [Layers](#layers)
- [Threading model](#threading-model)
- [Data flow: one reading](#data-flow-one-reading)
- [Data flow: one diagnostic scan](#data-flow-one-diagnostic-scan)
- [Connection lifecycle](#connection-lifecycle)
- [Dependency injection](#dependency-injection)
- [The polling scheduler](#the-polling-scheduler)
- [Parsing and protocol handling](#parsing-and-protocol-handling)
- [Storage model](#storage-model)
- [Reports](#reports)
- [Demo mode as a real adapter](#demo-mode-as-a-real-adapter)
- [Testing strategy](#testing-strategy)
- [Decisions and trade-offs](#decisions-and-trade-offs)

---

## Principles

Four rules shape most of the code:

1. **One command in flight.** A serial ELM327 cannot handle concurrent requests; a second command
   during a pending response corrupts both. Every transport funnels through one `CommandQueue`.
2. **Never invent a value.** A decoder that lacks bytes returns `null`. The UI shows *Not supported*
   or *—*, never `0`. `DataStatus` makes that explicit at every layer.
3. **`CONNECTED` is earned.** The state only becomes `CONNECTED` after the init sequence passes *and*
   the vehicle answers a real request with a valid service byte.
4. **Demo is not a mock.** Demo mode is an `ObdAdapter` that speaks text, so it exercises the real
   parser, decoders, scheduler and database rather than a parallel fake path.

---

## Layers

```
┌───────────────────────────────────────────────────────────────┐
│ ui/            Compose screens, AutoPilotViewModel, theme     │
├───────────────────────────────────────────────────────────────┤
│ vehicle/, reports/   repositories + CSV/PDF writers           │
├───────────────────────────────────────────────────────────────┤
│ diagnostics/   DTC service, parser, library, readiness,       │
│                freeze frame                                    │
├───────────────────────────────────────────────────────────────┤
│ telemetry/     scheduler, buffer, PID registry, decoders,     │
│                telemetry repository                            │
├───────────────────────────────────────────────────────────────┤
│ obd/           ELM327 client, command queue, ISO-TP, PID      │
│                discovery, session controller                   │
├───────────────────────────────────────────────────────────────┤
│ communication/ transports: BT classic, BLE, Wi-Fi, USB, demo  │
├───────────────────────────────────────────────────────────────┤
│ core/          models, errors, units, permissions, logging    │
└───────────────────────────────────────────────────────────────┘
        database/ (Room) and di/ (AppContainer) sit beside all layers
```

Each layer only depends downward. `ui` knows about repositories and the session controller; it never
touches a socket or a DAO. `communication` knows nothing about the database.

| Package | Responsibility |
| --- | --- |
| `core` | `SensorReading`, `DataStatus`, `DataSource`, `ConnectionState`, `ObdProtocol`, `ObdError`, unit conversions, `DiagnosticLog` |
| `communication` | `ObdAdapter` interface, `StreamObdAdapter` base, transport implementations, `ConnectionManager` |
| `obd` | `Elm327Client`, `CommandQueue`, `ElmResponse`/parser, `IsoTpAssembler`, `PidDiscoveryService`, `ObdSessionController` |
| `telemetry` | `PidRegistry` (194 values, 129 requests), decoders, `TelemetryScheduler`, `TelemetryBuffer`, `TelemetryRepository`/writer |
| `diagnostics` | `DtcService`, `DtcParser`, `GenericDtcLibrary`, `ReadinessDecoder`, `FreezeFrameService` |
| `vehicle` | `VehicleRepository` (profiles, scans, codes, monitors) |
| `obd/services` | `ObdSessionController` (one session per process), `AutoConnector` (saved adapter), `DriveService` (foreground service that keeps a real connection alive and starts it from the car's Bluetooth) |
| `analysis` | `TripSignalsCollector` (health values measured on each trip), `TripInsights` (trip kinds, like-with-like comparison, health trends); pure functions, no Android |
| `reports` | `CsvReportWriter`, `PdfReportWriter` |
| `database` | Room database (version 6), entities, DAOs. A trip row links to its auto recording (`recordingId`, `keep`) |
| `testing/simulator` | deterministic vehicle model + `DemoObdAdapter` |
| `ui` | screens, components, `AutoPilotViewModel`, theme |

---

## Threading model

| Work | Dispatcher / scope | Why |
| --- | --- | --- |
| Transport reads/writes | `Dispatchers.IO` inside the transport, writes included | Blocking calls; Android forbids network use on the main thread |
| Command queue | Suspending `Mutex`, no dispatcher of its own | Serialises regardless of caller |
| Polling loop | `AppContainer.applicationScope` (`Dispatchers.Default`) | Survives navigation and rotation |
| Room queries | Room's own executor, called from `IO` | Standard Room behaviour |
| Telemetry batched writes | `applicationScope` via `TelemetryWriter` | Decouples sample rate from write rate |
| UI state | `StateFlow` collected with `collectAsState` | Compose-friendly, lifecycle-aware |

The scheduler and the session live in the **application scope**, not the ViewModel. An OBD link must
survive rotation, screen changes and a ViewModel being recreated; the ViewModel observes state, it
does not own the connection.

`AutoPilotViewModel` is created once per activity via a factory that reads `ServiceLocator`.

---

## Data flow: one reading

```
ObdAdapter.sendCommand("010C")
   └─> raw text "41 0C 1A F8\r\r>"
        └─> ElmResponseParser.parse()  →  Data(frames=[HexFrame(bytes=41 0C 1A F8)])
             └─> IsoTpAssembler.selectEngineFrames() + assemble()
                  └─> payload = [41, 0C, 1A, F8]
                       └─> Elm327Client validates service 0x41 and PID echo 0x0C
                            └─> PidDefinition.decoder(payload[2..]) = 1726.0
                                 └─> SensorReading(pid=0x0C, value=1726.0, status=AVAILABLE,
                                                   source=LIVE, raw="0C 1A F8", ts=…)
                                      ├─> TelemetryScheduler._readings (StateFlow)
                                      │     └─> UI (Home gauge, Live row)
                                      └─> TelemetryBuffer + TelemetryRepository.offer()
                                            └─> TelemetryWriter batches → Room
```

Two important details:

- **`SensorReading.raw`** keeps the payload text so the debug log, CSV and PDF can show what the ECU
  actually said. It is what makes a wrong number diagnosable.
- **`TelemetryBuffer`** keeps a rolling in-memory window (used by CSV snapshot export) so exporting
  does not require a database round trip and works even before the first batch flush.

---

## Data flow: one diagnostic scan

```
ObdSessionController.runDiagnostics()
  ├─ DtcService.readService(0x03) → stored
  ├─ DtcService.readService(0x07) → pending
  ├─ DtcService.readService(0x0A) → permanent
  ├─ DtcService.readMonitorStatus() → MIL + DTC count + readiness (mode 01 PID 01)
  ├─ FreezeFrameService.read() → frame 0 snapshot (service 02)
  └─ VehicleRepository.saveScanWithReadiness()
        └─ ScanDao.recordScan()  @Transaction
              ├─ insert diagnostic_scans row
              ├─ insert diagnostic_codes (STORED / PENDING / PERMANENT)
              ├─ insert readiness_monitors
              ├─ insert freeze_frames
              └─ update readinessComplete + readinessSummary on the scan row
```

The transaction matters: a scan without its codes would appear in History as "0 codes" while the
codes exist in a sibling table. `recordScan` is annotated `@Transaction` and writes the parent and
children atomically.

Codes keep a **first-seen timestamp across rescans**: before insert, `saveScan` looks up the latest
row for the same code on that vehicle and copies `firstSeenMs`. A fault that has been present for
three weeks shows a three-week age, not the age of the newest scan.

### Clear codes

`DtcService.clearCodes()` sends service `04`, then the session controller **re-reads** services 03,
07, 0A and readiness to establish what actually happened, and records a clear event. The UI then
states what changed. It never says a fault is repaired, because clearing a code removes evidence,
not the cause. Permanent codes (service 0A) survive service `04` by design — the ECU only clears them
after successful self-tests.

---

## Connection lifecycle

`ConnectionState` is a real state machine:

```
DISCONNECTED → CONNECTING → INITIALISING → HANDSHAKING → CONNECTED
                    │            │             │
                    └────────────┴─────────────┴──> ERROR / DISCONNECTED
```

1. **CONNECTING** — the transport opens (RFCOMM socket, GATT, TCP, demo pipe).
2. **INITIALISING** — `Elm327Client.initialise()` runs `ATZ`, `ATE0`, `ATL0`, `ATS0`, `ATH0`,
   `ATSP0`. Each step is checked; a rejected command becomes a warning, not a failure.
3. **HANDSHAKING** — `0100` is sent. A valid `Data` reply means the vehicle answered. Anything else
   (`UNABLE TO CONNECT`, `NO DATA`, `BUS ERROR`, timeout) records a specific warning and the state
   does **not** become `CONNECTED`.
4. **CONNECTED** — only now does the UI show a live badge, and only now is the scheduler started.

This gate exists because cheap clones report success on a physical socket while the car is off. A
`CONNECTED` badge in that situation would be a lie.

`ConnectionManager` owns the current adapter and `Elm327Client`, publishes `ConnectionEvent`s through
a `SharedFlow`, and serialises connect/disconnect so a rapid tap cannot open two sockets.

---

## Dependency injection

There is no Hilt or Koin. `AppContainer` is a plain class created in `AutoPilotApp` and published
through `ServiceLocator`:

```kotlin
class AppContainer(private val context: Context) {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val database by lazy { AutoPilotDatabase.build(context) }
    val settingsRepository by lazy { SettingsRepository(context) }
    val vehicleRepository by lazy { VehicleRepository(database.vehicleDao(), database.scanDao()) }
    val telemetryRepository by lazy { TelemetryRepository(…, applicationScope) }
    val connectionManager by lazy { ConnectionManager(applicationScope) }
    val sessionController by lazy { ObdSessionController(…) }
    val csvWriter by lazy { CsvReportWriter(context, vehicleRepository, telemetryRepository) }
    val pdfWriter by lazy { PdfReportWriter(context, vehicleRepository) }
}
```

**Why:** the dependency graph is small and acyclic. Manual wiring keeps the build fast, avoids
annotation processing (KSP already runs for Room), makes lifetimes explicit, and lets tests construct
exactly the collaborators they need. The cost is that adding a dependency means editing one file,
which is acceptable at this size.

---

## The polling scheduler

`TelemetryScheduler` is the heart of live data. It is deliberately not "poll every PID as fast as
possible".

- Only PIDs returned by discovery are polled. Polling an unsupported PID wastes a serial slot and
  earns `NO DATA`.
- PIDs carry a `PollPriority`: **HIGH** (RPM, speed, load, coolant, module voltage), **MEDIUM**
  (trims, MAP, MAF, throttle, O2), **LOW** (catalyst temperature, EVAP, counters, fuel type).
- Each cycle polls all HIGH PIDs, a rotating slice of MEDIUM, and a smaller slice of LOW. The
  scheduler tracks per-PID `lastSampleMs` against the definition's `intervalMs` and per-PID
  consecutive failures.
- **Adaptive budget:** when average latency rises or many PIDs are supported, low-priority PIDs are
  sampled less often and the target cycle lengthens. On a slow K-line vehicle this keeps the
  dashboard responsive instead of queueing dozens of requests.
- Pinned PIDs are promoted to MEDIUM so a user-watched parameter keeps updating.
- A PID that repeatedly fails is marked `ERROR`/`UNAVAILABLE` rather than being retried forever.

The loop updates `readings: StateFlow<Map<Int, SensorReading>>` as samples arrive. UI refresh is
independent — Compose animates on its own frame clock — so a 200 ms RPM poll does not force 5 fps
recomposition of the whole screen.

`SchedulerStats` (cycle count, last latency, target cycle, queue depth) is surfaced in Settings so a
user can see why data feels slow on their adapter.

---

## Parsing and protocol handling

### ELM response parser

The adapter stream is messy: banners, `SEARCHING...`, echoed commands when `ATE0` was ignored, status
keywords. `ElmResponseParser` classifies a reply into one of:

`Data`, `NoData`, `Stopped`, `Unsupported` (`?`), `Error`, `UnableToConnect`, `BusError`, `Message`,
`NoReply`.

Each maps to a typed `ObdError` with a user-facing message and a technical detail. The UI never shows
raw adapter text as an error reason.

Parsing tolerates:

- **echo** with or without spaces (`010C` vs `01 0C`),
- **3-character CAN headers** (`7E8`) when `ATH1` is on — the header is separated *before* byte
  grouping, because a 3-char token makes the line odd-length and naive 2-char splitting corrupts the
  payload,
- **partial frames** — bytes that arrived are kept, missing ones are not invented,
- **lines without separators** (`410C1AF8`).

### ISO-TP

`IsoTpAssembler` handles single frames (`0x0X`), first frames (`0x1X`), and consecutive frames
(`0x2X`), and passes through payloads that already start with a service byte so non-CAN protocols
keep working. `selectEngineFrames` prefers `7E8` (engine ECU) over other modules when headers are
present, so a VIN or PID reply from a different module is not mixed in.

### PID discovery

`PidDiscoveryService` probes only the eight standard support bitmaps (`00/20/40/60/80/A0/C0/E0`). It
reads the 4-byte bitmap, decodes bits to PIDs, and — crucially — checks bit 0 of the last byte to
learn whether the next range exists. The scheduler range stops at the first "no next range" answer.
The chaining rule is covered by a regression test because an earlier bug stopped at `0x20` and hid
module voltage (`0x42`) entirely.

---

## Storage model

Room, schema **v5** (the update from v3 to v5 is tested), `exportSchema = true` (the schema is committed under `app/schemas`).

| Table | Purpose | Notes |
| --- | --- | --- |
| `vehicles` | Profiles, VIN, protocol, demo flag | One demo profile per scenario |
| `inspections` | Used-car inspections | Answers and car results as JSON; photos are files in `files/inspections/<id>/` |
| `adapters` | Known adapters, firmware, success count | |
| `supported_pids` | Discovered PID set per vehicle | Used to restore a session |
| `telemetry_samples` | Time series | Indexed `(vehicleId, pid, timestampMs)` |
| `diagnostic_scans` | One row per scan | `readinessComplete`, `readinessSummary` |
| `diagnostic_codes` | Codes per scan | `kind` STORED/PENDING/PERMANENT, `firstSeenMs` |
| `freeze_frames` | One frame per scan | Stored as flattened payload string |
| `readiness_monitors` | Monitors per scan | `key`, `state`, `sparkIgnition` |
| `connection_history` | Connect/disconnect events | Indexed by timestamp |
| `vehicle_specs`, `trips`, `recording_sessions`, `recording_samples` | Car specs, trip reports, recordings | Added after v1 |
| `user_settings` | Single settings row | Mirrors DataStore for querying |

Settings themselves live in **DataStore** (`SettingsRepository`), not Room, because they are
key/value preferences read at startup. The `user_settings` table exists for reporting/export
provenance rather than as the source of truth.

**Retention:** telemetry older than the configured window (default 30 days) is pruned at startup;
scans are kept for one year because fault history is the valuable long-term artifact.

Writes are batched. `TelemetryWriter` accumulates samples and flushes at most once per interval,
sampling per PID rather than storing every 5 Hz reading. Without this, a 60-PID dashboard would write
thousands of rows per minute.

---

## Reports

| Format | Writer | Location | Notes |
| --- | --- | --- | --- |
| CSV snapshot | `CsvReportWriter.exportSnapshot` | `cacheDir/exports` | Rolling buffer, no DB needed |
| CSV window | `CsvReportWriter.exportStored` | `cacheDir/exports` | DB range for a vehicle |
| PDF | `PdfReportWriter.export` | `cacheDir/reports` | Native `PdfDocument` |

**CSV** starts with a UTF-8 BOM (Excel on Windows otherwise renders `°` and `·` as mojibake), then
`#`-prefixed metadata (`vehicle`, `data_source`, `generated`), then a stable quoted header. `#` is the
comment prefix pandas and R understand, so the file is both human- and machine-readable.

**PDF** uses Android's `PdfDocument` — no third-party SDK. It contains vehicle/adapter provenance, the
code list with descriptions, readiness states, freeze frame, the DEMO banner when applicable, and a
limitations page. Text is drawn as glyph outlines by Skia, so it prints and reads well but is not
script-extractable; CSV is the machine-readable route.

Both formats are delivered through `FileProvider` + `ACTION_SEND` with `clipData`, because the files
live in app-private storage the user cannot browse. Sharing is always user-initiated.

---

## Demo mode as a real adapter

`DemoObdAdapter` implements `ObdAdapter` and answers **text**, exactly like hardware:

```
> 0100
< 41 00 BE 3E B8 13
```

`DemoVehicleSimulator` holds a small physical model per scenario (rpm, coolant, trims, codes, monitor
states) and renders mode 01/02/03/07/0A responses from it. Consequently, demo mode exercises:

- the real `Elm327Client` init sequence and validation,
- the real `ElmResponseParser` and `IsoTpAssembler`,
- the real `PidRegistry` decoders,
- the real scheduler, buffer, repositories and Room schema,
- the same UI state paths.

Only the bytes' origin differs, and that origin travels all the way to the UI and the export as
`DataSource.DEMO`. There is no `if (demo)` branch in dashboards or decoders — which is exactly why
demo mode is trustworthy as a verification harness.

---

## Testing strategy

| Level | Tooling | What it protects |
| --- | --- | --- |
| Pure JVM unit | JUnit 4 | Parser, queue, decoders, bitmap, ISO-TP, DTC, readiness |
| Android unit | Robolectric | CSV bytes/encoding, Room persistence and transactions |
| Manual device | Emulator + demo mode | Navigation, state transitions, exports, screenshots |

Design choices that make this possible:

- Parsers and decoders are **pure functions over byte arrays**, so they need no Android runtime.
- `CommandQueue` takes a timeout in its constructor and exposes stats as a `StateFlow`, so
  serialisation and timeout behaviour are testable without a socket.
- Repositories take DAOs, so an in-memory Room database stands in for the real one.
- The CSV writer is tested by reading the produced file **as bytes**, which is the only way to catch a
  missing BOM or a lost degree sign.

Current suite: **327 tests, 0 failures**. See [TEST_RESULTS.md](TEST_RESULTS.md).

---

## Decisions and trade-offs

| Decision | Alternative | Why chosen |
| --- | --- | --- |
| Manual DI | Hilt | Small graph; no extra annotation processing; explicit lifetimes |
| Single module | Multi-module | Faster iteration at this size; package boundaries already enforce layering |
| Demo as adapter | Fake repository | Exercises the real pipeline; no parallel code path to rot |
| Priority polling | Uniform round-robin | Keeps HIGH signals fresh on slow links; avoids queue congestion |
| CSV with BOM + `#` preamble | Plain CSV | Opens correctly in Excel, still parses in pandas/R |
| Native `PdfDocument` | PDF SDK | No paid/licensed dependency; offline by construction |
| Metric storage, imperial display | Store user unit | History stays comparable; unit switching never rewrites data |
| Flattened freeze frame | One row per parameter | Simpler schema; acceptable for a single snapshot (known limitation) |
| USB enumerated, not driven | Bundle usb-serial | Avoids a large native dependency; documented honestly as unsupported |

---

## Related documents

- [README.md](README.md) — features, build, real-car instructions
- [SUPPORTED_PIDS.md](SUPPORTED_PIDS.md) — every parameter and formula
- [ADAPTER_COMPATIBILITY.md](ADAPTER_COMPATIBILITY.md) — transports, init, troubleshooting
- [RELEASE.md](RELEASE.md) — signing and release checklist
- [TEST_RESULTS.md](TEST_RESULTS.md) — test inventory and verification log
