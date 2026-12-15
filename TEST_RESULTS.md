# Test results

**Run date:** 2026-12-16
**Build:** `:app:testDebugUnitTest` (debug variant, JDK 17, Gradle 8.14.6)
**Result:** **397 tests, 397 passed, 0 failed, 0 skipped.** Android lint (`:app:lintDebug`): no errors.

```
TOTAL=397 FAIL=0
```

Command:

```bash
gradle :app:testDebugUnitTest
```

Raw results are written to `app/build/test-results/testDebugUnitTest/*.xml`; the HTML report is at
`app/build/reports/tests/testDebugUnitTest/index.html`.

---

## Contents

- [Summary by suite](#summary-by-suite)
- [Full test inventory](#full-test-inventory)
- [What the suite protects](#what-the-suite-protects)
- [Bugs found and fixed by the tests](#bugs-found-and-fixed-by-the-tests)
- [Manual verification on device](#manual-verification-on-device)
- [Not covered](#not-covered)

---

## Summary by suite

| Suite | Tests | Failed |
| --- | --- | --- |
| `AccuracyFixesTest` | 29 | 0 |
| `AdapterCapabilityTest` | 8 | 0 |
| `AutoConnectTest` | 6 | 0 |
| `BackupTest` | 5 | 0 |
| `CoachPlausibilityTest` | 1 | 0 |
| `CoachScoringTest` | 4 | 0 |
| `CommandQueueTest` | 8 | 0 |
| `ConnectionFixesTest` | 11 | 0 |
| `CrashReportsTest` | 2 | 0 |
| `CsvReportWriterTest` | 7 | 0 |
| `DatabasePersistenceTest` | 10 | 0 |
| `DemoRealismTest` | 1 | 0 |
| `DnaAnalysisTest` | 17 | 0 |
| `DriverScoresTest` | 5 | 0 |
| `DriverSkillsTest` | 20 | 0 |
| `DtcParserTest` | 11 | 0 |
| `ElmResponseParserTest` | 20 | 0 |
| `ExtendedPidsTest` | 10 | 0 |
| `FaultScanHonestyTest` | 10 | 0 |
| `GuidedTestsTest` | 16 | 0 |
| `InspectionControllerTest` | 10 | 0 |
| `InspectionRulesTest` | 25 | 0 |
| `IsoTpAssemblerTest` | 8 | 0 |
| `LangTest` | 2 | 0 |
| `LiveAnalyzerTest` | 7 | 0 |
| `MakerCodesTest` | 9 | 0 |
| `MetricKnowledgeTest` | 8 | 0 |
| `MigrationTest` | 6 | 0 |
| `MonitorTestParseTest` | 3 | 0 |
| `OwnershipLogicTest` | 21 | 0 |
| `PerformanceTest` | 8 | 0 |
| `PidBitmapDecoderTest` | 10 | 0 |
| `PidDecoderTest` | 20 | 0 |
| `ReadinessDecoderTest` | 8 | 0 |
| `RouteCheckTest` | 5 | 0 |
| `ScreenFixesTest` | 8 | 0 |
| `SessionFixesTest` | 12 | 0 |
| `TripInsightsTest` | 13 | 0 |
| `UpdateCheckTest` | 1 | 0 |
| `VehicleDnaTest` | 9 | 0 |
| `VersionCompareTest` | 3 | 0 |
| **Total** | **397** | **0** |

---

## Full test inventory

This section describes the nine original suites. The newer ones name the bug each test covers (see [BUGS.md](BUGS.md)).

### `ElmResponseParserTest` — 20 tests

Adapter transcript handling, the layer where clones differ most.

- parses a simple single-frame data reply
- strips the echoed command even when `ATE0` was ignored
- handles an echo written with different spacing
- `NO DATA` is reported as NoData and never as an empty value
- `STOPPED` is reported as Stopped
- `?` is reported as Unsupported
- `ERROR` is reported as Error
- `UNABLE TO CONNECT` is reported as UnableToConnect
- `BUS INIT ERROR` is reported as BusError
- `BUS ERROR` is reported as BusError
- `SEARCHING` lines never hide the data that follows them
- empty input is NoReply, not a crash
- a non-hex banner becomes a Message instead of data
- partial responses keep the bytes that did arrive
- detects a 11-bit CAN header when headers are enabled
- a header line still assembles to the correct payload
- a three-character token that is not a CAN id is rejected rather than misread
- does not mistake plain payload for a header
- rejects odd-length and non-hex lines
- maps failures to typed `ObdError` values

### `PidDecoderTest` — 20 tests

SAE J1979 worked examples and the "never fabricate" rule.

- rpm uses big-endian word divided by 4
- rpm at idle
- rpm needs both bytes
- vehicle speed is a single byte in km/h
- coolant temperature is `A − 40`
- engine load is a percentage of 255
- short term fuel trim centres on 128 and ignores trailing padding
- fuel trim saturates correctly at the extremes
- mass air flow is a word divided by 100
- voltage rounds to the last digit the ECU actually sends
- throttle position is a percentage
- intake air temperature matches coolant scaling
- fuel level is a percentage
- timing advance is signed around 64 degrees
- oxygen sensor voltage divides by 200
- oxygen sensor PIDs map to distinct positions across both banks
- no decoder fabricates a value from an empty payload
- every registered PID has a unique id, request string and formula
- imperial conversions exist only where a unit actually differs
- imperial conversions produce sane engine values

### `DtcParserTest` — 11 tests

All three diagnostic services and both protocol shapes.

- decodes a CAN reply with a count byte
- decodes a zero-padded six-byte block
- ignores zero padding so it never becomes P0000
- decodes a misfire code with its library description
- unknown codes keep the code but report no generic description
- system is derived from the leading bits
- generic vs manufacturer classification follows the second bit pair
- a reply for a different service is rejected
- duplicate codes are collapsed
- pending codes use service 07 echoing 47
- permanent codes use service 0A echoing 4A

### `ReadinessDecoderTest` — 9 tests

Monitor bits, ignition type, and MIL byte isolation.

- all continuous monitors complete when bits are clear
- a set continuous bit means the monitor is incomplete
- fuel system and components map to bits one and two
- a monitor that is not supported is reported as unsupported, not complete
- supported and incomplete non-continuous monitor is both available and incomplete
- fully complete readiness is only claimed when every supported monitor finished
- bit three of C selects compression ignition monitors
- a short payload reports readiness as unavailable instead of guessing
- MIL bit and code count live in byte A and are not misread as monitor bits

### `CommandQueueTest` — 8 tests

Serialisation and timeout guarantees on a one-command-at-a-time link.

- commands never overlap
- commands execute in submission order
- a slow command times out and is recorded
- the onTimeout hook fires once per timeout
- a failed command does not wedge the queue
- latency and completion stats accumulate
- timeout is clamped to a sane range
- resetStats clears counters for a new connection

### `PidBitmapDecoderTest` — 10 tests

Support bitmaps and range chaining.

- bit 7 of byte A is the first pid in the range
- bit 0 of byte A is pid 08
- byte order runs A B C D across the range
- a realistic supported bitmap decodes to the expected core pids
- discovery continues when the next range bit is advertised
- discovery stops when the next range bit is absent
- range chaining reaches the 0x40 range that holds PID 42 module voltage
- next range base is null past the last standard range
- a short bitmap yields nothing rather than a partial guess
- describe renders a readable bit pattern for diagnostics

### `IsoTpAssemblerTest` — 8 tests

Multi-frame assembly, including a real 17-character VIN.

- single frame payload has its PCI length stripped
- a payload that already omits the PCI byte is passed through
- multi-frame VIN is reassembled from first and consecutive frames
- consecutive frames are appended in order without their sequence byte
- header frame payload is assembled after the header was stripped
- engine ecu frames are preferred over other modules
- headerless frames are all kept because no ecu can be preferred
- an empty frame list assembles to nothing

### `CsvReportWriterTest` — 7 tests (Robolectric)

Reads the written file back **as bytes**, which is the only way to catch encoding faults.

- snapshot has a UTF-8 BOM so Excel renders degree signs
- snapshot header is stable and parsed by column name
- snapshot rows carry decoded values, status and source
- metadata preamble names the vehicle and source
- fields containing commas and quotes stay parseable
- stored export reads samples back out of Room
- stored export of an empty range still writes a valid header

### `DatabasePersistenceTest` — 10 tests (Robolectric + Room)

Scan transactions, readiness summary, telemetry windows.

- a scan stores its codes as child rows
- code rows keep the first-seen timestamp across rescans
- readiness is persisted as monitor rows
- readiness summary is written back to the scan row
- incomplete readiness is recorded as not complete with an explanatory summary
- readiness that the vehicle did not report is labelled rather than claimed complete
- telemetry samples are returned for the requested window only
- supported pid entities are read back for a vehicle
- history keeps an earlier scan after a clear event is recorded
- scan notes round-trip

---

## What the suite protects

| Risk | Protected by |
| --- | --- |
| Showing `0` for an unsupported parameter | `PidDecoderTest` empty-payload test, `SensorReading.displayValue` |
| Decoding a stale reply as the wrong PID | `ElmResponseParserTest` echo/service tests, `Elm327Client` validation |
| Two commands corrupting one response | `CommandQueueTest.commands never overlap` |
| A silent adapter wedging polling | `CommandQueueTest` timeout and recovery tests |
| Missing module voltage on CAN cars | `PidBitmapDecoderTest` range-chaining regression |
| Wrong O2 sensor identity | `PidDecoderTest` position mapping |
| VIN mangled by multi-frame replies | `IsoTpAssemblerTest` full-VIN test |
| Readiness claimed when not complete | `ReadinessDecoderTest`, `DatabasePersistenceTest` summary tests |
| CSV unreadable in Excel | `CsvReportWriterTest` BOM and quoting tests |
| Losing fault history on clear | `DatabasePersistenceTest.history keeps an earlier scan…` |

---

## Bugs found and fixed by the tests

Writing the suite was not a rubber stamp. These defects were found and corrected during this phase:

1. **O2 sensor generator produced duplicate PIDs.** An index formula of `(bank−1)*2 + (sensor−1)`
   created `16`/`17` twice across 8 positions, so `find()` returned the wrong sensor and two
   positions were never polled. Fixed to `(bank−1)*4 + (sensor−1)` and pinned by a mapping test.

2. **Header parsing returned `null` for every header-enabled frame.** The ELM prints a **3-hex-digit**
   header (`7E8`), making the line odd-length, so splitting every two characters failed. Parsing now
   separates the header token *before* byte grouping; `HexFrame.bytes` holds payload only.

3. **`PidBitmapDecoder.describe()` crashed** with `FormatFlagsConversionMismatchException` from
   `"%08b"`. Replaced with `Integer.toBinaryString(...).padStart(8, '0')`.

4. **Readiness was never written to the scan row.** Monitors were inserted, but `readinessComplete`
   stayed `false` and the summary was `null`, so History could never show a scan as ready. Added
   `ScanDao.updateReadiness` and call it from `saveScanWithReadiness`.

5. **`TelemetryRepository.supportedPidEntities()` was a stub** returning `emptyList()`. Added
   `SupportedPidDao.forVehicle` and wired it.

6. **CSV had no BOM and no source line.** Excel on Windows rendered `°`/`·` as mojibake. Added a
   UTF-8 BOM and a `# data_source=` preamble.

7. **Exports were unreachable.** `FileProvider` was declared but never used and `cache/reports` was
   not mapped. Added a share action, the cache path mapping, and `clipData` on the intent so the
   chooser and target app receive the URI grant.

8. **Filter chips did nothing.** `FilterChip` never applied its `onClick`. Fixed so filters, sorts and
   unit switches respond.

---

## Manual verification on device

Emulator `EpicPhone_API34` (Android 14), app id `com.autopilot.obd.debug`, demo mode. Screenshots in
`artifacts/`.

| Check | Result | Evidence |
| --- | --- | --- |
| Demo handshake reaches CONNECTED | Pass | `verify-home2.png` |
| Live gauges and sparklines update | Pass | `csv-retest-live.png`, `verify-home2.png` |
| Live explorer: search, category, sort, pin | Pass | `imperial-live.png` |
| Imperial units on Home and Live | Pass | `imperial-home2.png`, `imperial-live.png` |
| Diagnostic scan: codes, MIL, readiness | Pass | `readiness-verified.png` |
| Readiness shows INCOMPLETE honestly | Pass | 3 monitors INCOMPLETE, MIL OFF |
| Clear codes: confirm, re-read, report | Pass | `post-clear.png` |
| History lists scans and profiles | Pass | `history.png`, `history2.png` |
| Settings: units, theme, retention, diagnostics | Pass | `settings.png`, `settings2.png` |
| CSV snapshot export | Pass | 46 rows, 3,514 bytes, BOM + `°C` + `data_source=DEMO` |
| PDF report export | Pass | 142,720-byte `%PDF-1.4`, `pdf-page.png` |
| Share sheet opens with correct filename | Pass | `share-3.png`, no permission denials |
| Demo scenario switching creates new profile | Pass | `history2.png` |

Environment caveat: the emulator crashed every ~15–25 minutes and once truncated a file mid-write.
That produced one 0-byte CSV, which was an emulator artifact, not an app defect — re-exporting
succeeded. This is why the final verification was repeated on a fresh boot.

---

### 13 December 2026: checks after the bug fixes

Emulator `ledgerflow_api34` (Android 14). "Simulated adapter" is a small program on the PC that speaks ELM327 over a
real network socket. It is not a real adapter.

| Check | How | Result |
| --- | --- | --- |
| Update over an older install | Database 3 → 4 | Pass: vehicle, 22,887 samples and specs kept |
| Petrol, diesel, low-voltage, overheating and misfire cars | Demo | Pass |
| Mileage, litres, distance and CO₂ agree with each other | Demo | Pass |
| Imperial and metric across screens | Demo | Pass after fixing summary texts |
| Change model (demo car to Honda City) | Demo | Pass: every spec replaced |
| Recording, replay, charts, PDF, last-hour CSV (3,588 rows, no duplicates) | Demo | Pass |
| Connect over Wi-Fi and identify the car from its VIN | Simulated adapter | Pass after removing an unneeded permission |
| Two control units, refused clear, failed scan | Simulated adapter | Pass |
| 15-second link drop during a recording | Simulated adapter | Pass after a second fix |
| Second car without disconnecting | Simulated adapter | Pass after a second fix |
| Silent adapter | Simulated adapter | Pass after a second fix |

### 16 December 2026: car ownership, adapter ability, language

Emulator, installed over the previous test install (database version 6 with 18 saved trips) and connected to the simulated Wi-Fi adapter.

| Check | How | Result |
| --- | --- | --- |
| Update from database 6 to 7 keeps trips | Install over old data | Pass: 18 trips still listed |
| First-time guide hidden for an existing user | Open after update | Pass |
| Adapter ability card on a "v1.5" clone | Connect screen | Pass: Standard, clone named, maker codes and Mode 06 limited, speed every 391 ms |
| Fuel log and Service screens open | More tab | Pass |
| Trip report PDF | Trip → PDF → Print preview | Pass: summary, estimates marked, demo label |
| GPX button hidden without a route | Trip screen | Pass |
| Home tiles: add a sensor, save | Customise | Pass: new tile shows a live value |
| Route switch asks for location; refusing leaves it off | Settings | Pass |
| Hindi: tabs, More, Settings, buttons; kept after restart | Settings → Language | Pass; untranslated text stays English as designed |

Not seen on screen: a real crash report on the next start (covered by `CrashReportsTest`), a service or new-fault notification firing, backup and restore through the file picker (covered by `BackupTest`), a recorded GPS route (needs location granted and movement), USB (needs hardware).

---

## Not covered

Honest gaps, in priority order:

1. **Real adapter and real vehicle.** No ELM327 hardware or car was available. Transport timing,
   clone quirk handling and protocol negotiation are verified against simulated text, not physics.
2. **Bluetooth/BLE/Wi-Fi on real radios.** Socket/GATT code is compiled and reviewed but not exercised
   against an adapter.
3. **Instrumented UI tests.** Compose UI tests are declared in the build but the navigation and
   interaction checks were run manually via adb + screenshots.
4. **Retention run.** Retention pruning now runs from an in-app 6-hourly loop (no WorkManager); it was not
   observed running across a multi-day window.
5. **Very long sessions.** No overnight logging run; batched writes and pruning are reasoned about and
   partially tested, not soak-tested.

Each gap is also listed in [README.md](README.md#known-limitations).

---

## Related documents

- [README.md](README.md) — overview and known limitations
- [ARCHITECTURE.md](ARCHITECTURE.md#testing-strategy) — why the suite is shaped this way
- [SUPPORTED_PIDS.md](SUPPORTED_PIDS.md) — the formulas under test
- [ADAPTER_COMPATIBILITY.md](ADAPTER_COMPATIBILITY.md) — the behaviour under test
