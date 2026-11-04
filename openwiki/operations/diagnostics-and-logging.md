---
type: operations
title: Diagnostics and logging
description: What the status strip shows, where resident process memory is measured (OSHI), the latency stages, frame-gap and callback-rate recorders, the JSON diagnostics report enabled by -Dmqttexplorer.report, and the rotating JBoss log that never contains payloads or secrets.
tags: [diagnostics, logging, memory, latency, observability]
sources:
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-fff836af5bcd52e8a5a5a30b
    resource: repo://src/main/kotlin/app/mqttexplorer/AppGraph.kt
  - id: openwiki-source-f978c77bdd77eb4f6ec3ca5e
    resource: repo://src/main/kotlin/app/mqttexplorer/diag/DiagnosticsReport.kt
  - id: openwiki-source-cd9ef93cf01fa4e1e1249a6f
    resource: repo://src/main/kotlin/app/mqttexplorer/diag/FrameStallRecorder.kt
  - id: openwiki-source-4568c4e87c79983c7f985b31
    resource: repo://src/main/kotlin/app/mqttexplorer/diag/Logging.kt
  - id: openwiki-source-a6fec23cfbbdf9d10efc00d8
    resource: repo://src/main/kotlin/app/mqttexplorer/diag/ProcessMemory.kt
  - id: openwiki-source-c1dcf81f0ae2e9c249dea0bf
    resource: repo://src/main/kotlin/app/mqttexplorer/Main.kt
  - id: openwiki-source-cc242a05b3a138a87e76487b
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/UiBridge.kt
  - id: openwiki-source-bef0e289176915ea8de54fb9
    resource: repo://src/main/kotlin/app/mqttexplorer/ui/App.kt
  - id: openwiki-source-207fe22f786e4840b7970f22
    resource: repo://src/test/kotlin/app/mqttexplorer/diag/DiagnosticsReportTest.kt
  - id: openwiki-source-976affd9494bcd030b4bf9eb
    resource: repo://src/test/kotlin/app/mqttexplorer/diag/FrameStallRecorderTest.kt
  - id: openwiki-source-ef89652e333a355aa8cf2e4e
    resource: repo://src/test/kotlin/app/mqttexplorer/diag/LoggingTest.kt
generated: { by: "claude-code", at: "2026-11-04T10:37:29.057Z" }
verified:
  - by: openwiki/0.7.2
    at: 2026-11-04T10:37:29.057Z
---

# Diagnostics and logging

## Status strip

`StatusSegments.of` turns the `StatusCounters` of the latest `UiRevision` into the bottom strip (spec §14): receive rate, processed count, ingress queue (count and bytes), history (count, bytes, oldest time), evictions, ingress loss, process memory against the 4 GB ceiling, display lag and the update interval. Outcomes that indicate trouble use the warning color and only appear when non-zero: "Latest payloads dropped N", "Payloads not kept N", and "Ingress loss N" turns amber when above zero. Extra warnings (such as "Logging is off: <dir> isn’t writable.") are prepended as warning segments. Overload text in the tree header is described in [Ingress, state owner and UI bridge](../runtime/ingress-state-owner-ui-bridge.md).

## Where resident memory is measured

Resident memory is the operating system's view of the whole process — heap, direct buffers, native and Compose/Skia memory — not the Java heap. `diag/ProcessMemory.residentBytes()` reads it through OSHI (`OSProcess.getResidentMemory()`: RSS on Linux, working set on Windows; decision D11). Two callers sample it:

- `UiBridge` samples at most once per second while building a revision and puts it into `StatusCounters.residentBytes` (the status strip).
- `DiagnosticsReport.sample()` samples every second while the report is enabled and keeps peak, current and a time series.

`ProcessMemoryTest` checks the value against `/proc/self/status` `VmRSS` on Linux.

## Latency stages

`LatencyRecorder` keeps a 1 ms-bucket histogram (0–10 s, exact max) for three stages (spec §6):

| Stage | Measured from → to | Recorded by |
| --- | --- | --- |
| `CALLBACK_TO_PROCESSED` | record receive time → applied by the state owner | `StateOwner.apply` |
| `PROCESSED_TO_HANDOFF` | first record processed in the window → revision built | `UiBridge.build` |
| `HANDOFF_TO_DISPLAY` | revision built → first frame after Compose applied it | `App` via `UiBridge.reportDisplayed` |

Display lag (receive time of the oldest record in the displayed window → display) feeds the "Display lag" segment.

## Frame gaps and callback rate

- `FrameStallRecorder` records the gap between consecutive Compose frames: frame count, p95 gap, max gap, and the number of gaps above 250 ms (stalls, §17). The app drives it with a `withFrameNanos` loop only when the report is enabled, because the loop keeps Compose rendering continuously (which also adds rendering work to every measured run). Gaps are timed on `System.nanoTime` read by the recorder, not on the frame time Compose passes in: the first frame time is on another time base and used to turn the first gap into the machine's uptime.
- `CallbackRateRecorder` counts deliveries at the MQTT callback, before the ingress queue (§17: measure at the callback, not at the generator), with one bucket per second for the last hour and the peak second.

## Diagnostics report

With `-Dmqttexplorer.report=<path>`, `DiagnosticsReport` samples memory every second, writes the JSON file every 10 s (a uniquely named temp file moved into place), and writes it again on exit — both from `AppGraph.shutdown` (last, after the scope is cancelled) and from a JVM shutdown hook, so a load run that ends the app with SIGTERM still gets a final report. A failed periodic write (Windows refuses the replace while another process has the file open) is logged and retried 10 s later; sampling continues. On Windows the load runner's `Process.destroy()` terminates the app without running the hook, so the last periodic write is the final report. Contents (`ReportDocument`):

- `environment`: OS, CPU model and count, total RAM, Java version/vendor, JVM arguments, max heap, app and HiveMQ client versions
- `latency`: count, p50, p95 and max per stage
- `frames`: `FrameStats`
- `callbackRate`: total, peak per second, per-second series
- `counters`: received (callbacks), processed, ingress loss, payloads rejected, latest payloads dropped, history evicted, untracked deliveries, history count/bytes, queue count/bytes, display lag
- `memory`: peak and current resident bytes and the sample series (up to 12 h)

The report never contains topics, payloads or properties; `DiagnosticsReportTest` feeds records with a known payload and topic and asserts neither appears in the file. The load harness reads this file (see [Load harness and release gates](load-harness-and-release-gates.md)).

## Logging

Decision D10: JBoss Logging API over JBoss LogManager. The build sets `-Djava.util.logging.manager=org.jboss.logmanager.LogManager` for the app, the distributables and every test task, so JBoss Logging binds to LogManager (otherwise it could bind to the slf4j API that OSHI pulls in without a provider and lose every message). `src/main/resources/logging.properties` configures the console handler and quiets `com.hivemq`, `io.netty` and `org.testcontainers` to WARN.

`Logging.init(dir)` adds a `SizeRotatingFileHandler` to the root logger: `mqtt-explorer.log`, rotated at 10 MB with four backups (five files), UTF-8, auto-flush. The directory comes from `ConfigLocation.logDirectory()`. If the directory cannot be created or written, `init` returns `null`; the app keeps running without a file log and the status strip shows "Logging is off: <dir> isn’t writable."

What is logged: connect attempts (host, port, profile, protocol, generation), connected/lost/reconnect attempts/disconnected, TLS and password problems (file paths, never passwords), subscription grants and refusals (filter and QoS), publish outcomes (topic, environment, byte count, QoS, retain), and profile document loads and saves. Payloads, passwords, private keys and property values never reach a log call; `LoggingTest` puts "SECRET" into the payload, correlation data, user properties, content type, response topic and password and asserts it never appears in the log.

## Related pages

- [Load harness and release gates](load-harness-and-release-gates.md)
- [Ingress, state owner and UI bridge](../runtime/ingress-state-owner-ui-bridge.md)
