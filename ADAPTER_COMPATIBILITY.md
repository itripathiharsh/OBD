# Adapter compatibility

CarReadout talks to a standard **ELM327-compatible** adapter. That phrase hides a lot of variation:
genuine ELM Electronics chips, licensed clones, and unlicensed clones that report an ELM version they
do not implement. This document covers what is supported, what init sequence is used, which quirks are
handled, and how to troubleshoot.

> **Verification status.** The transport code, parser and init sequence are covered by 397 unit tests
> and exercised in demo mode and against a simulated Wi-Fi adapter on an emulator. **No physical adapter or vehicle was available
> during development**, so real-hardware behaviour is untested. Treat the tables below as design
> intent plus documented handling, not as a per-device certification.

---

## Contents

- [Supported transports](#supported-transports)
- [Adapter requirements](#adapter-requirements)
- [Initialisation sequence](#initialisation-sequence)
- [Protocol detection](#protocol-detection)
- [Known clone quirks](#known-clone-quirks)
- [Error reference](#error-reference)
- [Troubleshooting by symptom](#troubleshooting-by-symptom)
- [Performance expectations](#performance-expectations)
- [What is deliberately not supported](#what-is-deliberately-not-supported)

---

## Supported transports

| Transport | Class | Status | Notes |
| --- | --- | --- | --- |
| **Bluetooth Classic (SPP)** | `BluetoothClassicAdapter` | Supported | The common case. RFCOMM over SPP UUID `00001101-…`, with a reflection fallback channel for clones that do not advertise SPP |
| **Bluetooth LE** | `BleObdAdapter` | Supported | Auto-discovers a writable + notifying characteristic; explicit UUID profiles for tricky units |
| **Wi-Fi (TCP)** | `WifiObdAdapter` | Supported | Adapter's own AP; default `192.168.0.10:35000` |
| **USB** | `UsbObdAdapter` | **Enumerated, not driven** | Lists devices and interfaces, then reports that a vendor serial driver is required |
| **Demo** | `DemoObdAdapter` | Supported | In-app simulator; same protocol path |

### Bluetooth Classic

Most inexpensive ELM327 units are Bluetooth Classic SPP devices named `OBDII`, `V-LINK`, `OBD2` or
similar. Pair them in Android Settings first (PIN usually `1234` or `0000`), then select the bonded
device in the app. The adapter opens an RFCOMM socket on the well-known SPP UUID; if that fails on a
clone, it retries through the hidden `createRfcommSocket(channel=1)` API that many cheap boards need.

Requires `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT` on Android 12+, or `BLUETOOTH` / `BLUETOOTH_ADMIN`
plus `ACCESS_FINE_LOCATION` for discovery on Android 11 and below.

### Bluetooth LE

BLE adapters do not appear in the normal pairing list and must be scanned from inside the app. The
adapter walks the GATT tree looking for a characteristic that can be written and one that notifies;
many clones use a vendor-specific service but follow that shape. Writes are chunked to the negotiated
MTU because a raw ELM command easily exceeds the default 20-byte payload.

If a BLE unit exposes no writable characteristic, connection fails with a clear error rather than
hanging.

### Wi-Fi

The adapter creates its own access point; join it in Android Wi-Fi settings first. Common defaults are
`192.168.0.10`, `192.168.1.5`, `192.168.4.1` and `10.0.0.1`, all on TCP `35000`. Android will warn
that the network has no internet access — that is expected and correct.

The app detects whether the device is on a Wi-Fi network before connecting, so a stale saved host does
not produce a confusing timeout.

### USB

Android has no built-in serial stack. A USB ELM327 needs either a CDC-ACM interface the OS exposes, or
a chip-specific driver (FTDI FT232, CH340, CP210x). CarReadout **does not bundle vendor drivers**. It
enumerates attached devices, describes their interfaces, and reports
`ObdError.UnsupportedHardware` with an explanation. The code is written against a `UsbSerialDriver`
abstraction, so a driver could be added without touching the rest of the app.

This is a deliberate, documented limitation rather than a silent failure.

---

## Adapter requirements

| Requirement | Why |
| --- | --- |
| ELM327 command set (`AT` + OBD services) | Everything is driven through it |
| Line-oriented text replies terminated by `>` | The parser is built around the prompt |
| 9600–115200 baud over the transport | BT/Wi-Fi are already framed; the app does not set baud |
| Supports `ATSP0` (auto protocol) | Used for the initial handshake |
| Answers `0100` when the ignition is on | This is the gate for `CONNECTED` |

Nothing requires a genuine ELM chip. A faithful clone works; the init sequence records what a clone
rejected instead of failing outright.

---

## Initialisation sequence

Run by `Elm327Client.initialise()`. Each step is individually timed and verified.

| # | Command | Purpose | Timeout | On failure |
| --- | --- | --- | --- | --- |
| 1 | `ATZ` | Full reset | 5000 ms + 600 ms settle | Warning "did not acknowledge ATZ"; continue |
| 2 | `ATE0` | Disable echo | 2000 ms | Warning; parser filters echo anyway |
| 3 | `ATL0` | No line feeds | 2000 ms | Warning |
| 4 | `ATS0` | No spaces in hex | 2000 ms | Warning |
| 5 | `ATH0` | Hide headers | 2000 ms | Warning; headers are still parsed if present |
| 6 | `ATSP0` | Auto-select protocol | 6000 ms | Warning "try selecting a protocol manually" |
| 7 | `0100` | **Vehicle handshake** | 8000 ms | Specific warning per reply; state stays not connected |
| 8 | `ATDPN` | Numeric protocol | 5000 ms | Protocol shown as unknown |
| 9 | `ATDP` | Protocol description | 5000 ms | Description absent |
| 10 | `ATI` | Firmware identity | 3000 ms | Falls back to device name |
| 11 | `ATRV` | Adapter voltage | 3000 ms | Voltage hidden |

Steps 2–5 use "allow no OK": a clone that answers `?` or nothing is a warning, not a fatal error.
Step 7 is the one that decides whether the app can claim a live connection.

After a successful session, `ATH1` is enabled temporarily only when a multi-ECU read is needed (for
example distinguishing engine frames from other modules), then reset to `ATH0`.

---

## Protocol detection

`ATDPN` returns a protocol number, optionally prefixed with `A` when auto-selected (`A6`). The app
strips the `A`, reads the digits, and maps them:

| Code | Protocol | CAN |
| --- | --- | --- |
| 1 | SAE J1850 PWM | no |
| 2 | SAE J1850 VPW | no |
| 3 | ISO 9141-2 | no |
| 4 | ISO 14230-4 KWP (5 baud) | no |
| 5 | ISO 14230-4 KWP (fast) | no |
| 6 | ISO 15765-4 CAN 11-bit 500 kbit/s | yes |
| 7 | ISO 15765-4 CAN 29-bit 500 kbit/s | yes |
| 8 | ISO 15765-4 CAN 11-bit 250 kbit/s | yes |
| 9 | ISO 15765-4 CAN 29-bit 250 kbit/s | yes |
| A (10) | SAE J1939 CAN 29-bit 250 kbit/s | yes |
| B / C (11/12) | USER1 / USER2 CAN | yes |

The protocol is only reported as valid when the handshake also produced data. A protocol number with
no vehicle reply is shown as unconfirmed.

---

## Known clone quirks

These are handled in code, and each produces a visible warning on the Connection screen so a user can
see why their adapter behaves differently.

| Quirk | Effect | Handling |
| --- | --- | --- |
| Ignores `ATE0` | Commands are echoed in the reply | Parser strips an echo with or without spaces |
| Rejects `ATH0` | Replies include a 3-char CAN header (`7E8`) | Parser separates the header **before** byte grouping; assembler strips the PCI byte |
| Answers `?` to an AT command | That setting is not applied | Recorded as a warning, init continues |
| `SEARCHING...` prefix | Banner before data | Recognised and skipped; data after it is kept |
| Slow protocol negotiation | First request takes seconds | Handshake gets 8 s; queue timeout is raised during init |
| Truncates long replies | Partial `41 …` payload | Parser keeps arrived bytes; decoders return `null` if too short |
| Duplicate frames | Same frame twice | `IsoTpAssembler` appends in order and de-duplicates repeated single frames |
| Reports a fake firmware string | Wrong `ATI` banner | Shown verbatim; no behaviour depends on it |
| Voltage outside 5–30 V | Nonsense `ATRV` reading | Reading is rejected as null rather than displayed |

Genuine ELM327 v1.5 and v2.1 both work in principle; the code targets the command set both share
rather than version-sniffing.

---

## Error reference

Every failure becomes a typed `ObdError` with a driver-friendly message and a technical detail that
only appears in the debug log.

| Type | Trigger | What the user sees |
| --- | --- | --- |
| `NotConnected` | Command attempted with no link | "No adapter connection…" |
| `Timeout` | No `>` prompt within the timeout | "The adapter did not answer in time." |
| `NoData` | `NO DATA` from the ECU | "The vehicle did not return data for this parameter." |
| `UnableToConnect` | `UNABLE TO CONNECT` | Ignition/adapter/protocol hint |
| `BusError` | `BUS ERROR`, `BUS INIT: …ERROR` | Bus problem on this vehicle |
| `Stopped` | `STOPPED` (e.g. after `ATMA`) | Request was interrupted |
| `UnsupportedCommand` | `?` / NRC `0x12` | This adapter/ECU does not support the command |
| `Transport` | Socket/GATT failure | Connection-level problem |
| `PermissionDenied` | Missing runtime permission | Which permission to grant |
| `UnsupportedHardware` | USB without a driver | USB needs a vendor driver |
| `Protocol` | Negative response with another NRC | ECU rejected the request |
| `Validation` | Wrong service byte or PID echo | Stale/corrupt reply was discarded |
| `Unknown` | Anything unforeseen | Generic error, detail in log |

The `Validation` case is important: a late reply to a previous command is indistinguishable from a
correct one unless the service byte and PID echo are checked. The client rejects mismatches rather
than decoding the wrong parameter.

---

## Troubleshooting by symptom

| Symptom | Likely cause | What to try |
| --- | --- | --- |
| Adapter not listed (BT) | Not paired, or BLE-only unit | Pair in Android Settings; for BLE, scan from inside the app |
| `UNABLE TO CONNECT` | Ignition off, adapter loose, wrong protocol | Ignition to ON; reseat; retry |
| `BUS INIT: …ERROR` | Protocol negotiated that the car does not speak | Reconnect; try again with ignition on |
| Connects then all `NO DATA` | Adapter reached no ECU | Check ignition; try another vehicle |
| Some PIDs never appear | Not implemented by the vehicle | Expected; bitmap discovery excludes them |
| `?` in the debug log | Clone rejected an AT command | Warning is listed; data may still work |
| Values update slowly | Slow link, many PIDs | Normal on K-line; the scheduler adapts |
| Wi-Fi times out | Wrong host/port or not on the AP | Confirm you joined the adapter's network; check `192.168.0.10:35000` |
| BLE disconnects after a while | Adapter power saving or MTU issue | Reconnect; check adapter firmware |
| USB device listed then unsupported | No bundled serial driver | Use Bluetooth or Wi-Fi |

For anything else, open **Settings → Adapter diagnostics** and expand the verbose log. It records raw
`>`/`<` traffic, which is what a support request needs. VIN and telemetry are never sent anywhere
automatically.

---

## Performance expectations

Polling is priority-based, not uniform, so actual refresh rates depend on the link and the number of
supported PIDs.

| Link | Typical latency/command | Practical effect |
| --- | --- | --- |
| CAN 500 kbit/s (most cars 2008+) | 15–40 ms | HIGH PIDs near their interval; dashboards feel live |
| CAN 250 kbit/s | 30–70 ms | Slightly slower rotation |
| ISO 9141 / KWP (older cars) | 80–200 ms | HIGH PIDs only; LOW PIDs stretch to seconds |

The scheduler lengthens the target cycle when average latency rises, so a slow adapter degrades
gracefully instead of queueing requests. `SchedulerStats` in Settings shows the observed numbers.

---

## What is deliberately not supported

- **USB serial drivers** (FTDI/CH340/CP210x) — documented, not bundled.
- **Bluetooth pairing automation** — the user pairs in system settings; the app does not guess PINs.
- **J2534 / Pass-Thru devices** — different API, out of scope.
- **Manufacturer-specific modules** (ABS, SRS, body, transmission controllers beyond generic PIDs).
- **Protocol forcing UI beyond auto-select** — `ATSP0` is used; manual protocol selection is a warning
  path, not a first-class feature in 1.0.0.
- **Adapter firmware updates** — never attempted by the app.

---

## Related documents

- [README.md](README.md) — install and real-car walkthrough
- [ARCHITECTURE.md](ARCHITECTURE.md) — connection lifecycle and command queue
- [SUPPORTED_PIDS.md](SUPPORTED_PIDS.md) — what is read once connected
- [TEST_RESULTS.md](TEST_RESULTS.md) — parser and transport test coverage
