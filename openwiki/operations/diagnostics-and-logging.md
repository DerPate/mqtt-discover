---
type: operations
title: Diagnostics and logging
description: What the status strip shows, where resident process memory is measured (OSHI), the latency stages, frame-gap and callback-rate recorders, the JSON diagnostics report enabled by -Dmqttdiscover.report, the rotating JBoss log that never contains payloads or secrets, and the build information behind the About dialog.
tags: [diagnostics, logging, memory, latency, observability, build-info]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-c31ce284213fe72c12c90347
    resource: repo://src/main/kotlin/app/mqttdiscover/AppGraph.kt
  - id: openwiki-source-467e659283d26f449bfd11b4
    resource: repo://src/main/kotlin/app/mqttdiscover/diag/BuildInfo.kt
  - id: openwiki-source-5f4c49b1d426bc16646825ef
    resource: repo://src/main/kotlin/app/mqttdiscover/diag/DiagnosticsReport.kt
  - id: openwiki-source-1330a1d8b325b6493ffb9d41
    resource: repo://src/main/kotlin/app/mqttdiscover/diag/FrameStallRecorder.kt
  - id: openwiki-source-3f6ce9e11d999b7be886fd07
    resource: repo://src/main/kotlin/app/mqttdiscover/diag/Logging.kt
  - id: openwiki-source-7910d8681086d3b56f271e90
    resource: repo://src/main/kotlin/app/mqttdiscover/diag/ProcessMemory.kt
  - id: openwiki-source-65497717aa7f8739a2644e65
    resource: repo://src/main/kotlin/app/mqttdiscover/Main.kt
  - id: openwiki-source-b86f451544d764b172bb63e2
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/UiBridge.kt
  - id: openwiki-source-32aae6d1b308f36c56b4f770
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/App.kt
  - id: openwiki-source-4830ad7e89471cebc57b85e7
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/WindowGeometryLog.kt
  - id: openwiki-source-0a4e4936f784cfd1b4e21b1c
    resource: repo://src/main/kotlin/app/mqttdiscover/workspace/WorkspaceRuntime.kt
  - id: openwiki-source-11521fd6534f9673080c7ae7
    resource: repo://src/test/kotlin/app/mqttdiscover/diag/DiagnosticsReportTest.kt
  - id: openwiki-source-6e90750ba0cbba07f1acaf13
    resource: repo://src/test/kotlin/app/mqttdiscover/diag/FrameStallRecorderTest.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# Diagnostics and logging

## Status strip

`StatusSegments.of` turns the `StatusCounters` of the latest `UiRevision` into the bottom strip (spec §14): receive rate, processed count, ingress queue (count and bytes), history (count, bytes, oldest time), evictions, ingress loss, "App memory" (the whole process, the same value in every workspace tab) against the 4 GB ceiling, display lag and the update interval. Outcomes that indicate trouble use the warning color and only appear when non-zero: "Latest payloads dropped N", "Payloads not kept N", and "Ingress loss N" turns amber when above zero. Extra warnings (such as "Logging is off: <dir> isn’t writable.") are prepended as warning segments. The strip also carries the progress and result of a retained-clear batch (Stop, Retry the rest, dismiss; see [Tree multi-select and actions](../runtime/tree-actions.md)) and of an export (see [JSON Lines export](../export/json-lines-export.md)). Overload text in the tree header is described in [Ingress, state owner and UI bridge](../runtime/ingress-state-owner-ui-bridge.md).

## Where resident memory is measured

Resident memory is the operating system's view of the whole process — heap, direct buffers, native and Compose/Skia memory — not the Java heap. `diag/ProcessMemory.residentBytes()` reads it through OSHI (`OSProcess.getResidentMemory()`: RSS on Linux, working set on Windows; decision D11). It is read in one place:

- `ProcessMemorySampler`, one per application in `AppGraph`, runs its own loop on `Dispatchers.IO` (started in the `AppGraph` constructor) and stores a reading every second in `latest`. Every workspace's `UiBridge` gets `{ app.memory.latest }` and copies that value into `StatusCounters.residentBytes` while building a revision, so the state-owner thread never touches the OS (one OSHI read takes 12–50 ms on Windows, about 2 s the first time) and four tabs show the same app total (design §3.9).
- `DiagnosticsReport.sample()` runs every second while the report is enabled and records the sampler's latest value as peak, current and a time series; it does not read the OS itself.

`ProcessMemoryTest` checks the value against `/proc/self/status` `VmRSS` on Linux; `ProcessMemorySamplerTest` checks the background loop and `latest`.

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

With `-Dmqttdiscover.report=<path>`, `DiagnosticsReport` samples memory every second, writes the JSON file every 10 s (a uniquely named temp file moved into place), and writes it again on exit — both from `AppGraph.shutdown` (first, with the status counters recorded before the workspaces are closed) and from a JVM shutdown hook, so a load run that ends the app with SIGTERM still gets a final report. A failed periodic write (Windows refuses the replace while another process has the file open) is logged and retried 10 s later; sampling continues. On Windows the load runner's `Process.destroy()` terminates the app without running the hook, so the last periodic write is the final report. Contents (`ReportDocument`):

- `environment`: OS, CPU model and count, total RAM, Java version/vendor, JVM arguments, max heap, app and HiveMQ client versions
- `latency`: count, p50, p95 and max per stage
- `frames`: `FrameStats`
- `callbackRate`: total, peak per second, per-second series
- `counters`: received (callbacks), processed, ingress loss, payloads rejected, latest payloads dropped, history evicted, untracked deliveries, history count/bytes, queue count/bytes, display lag — of the selected workspace
- `workspaces` (D34): per open workspace, keyed by profile ID, its processed count, ingress loss, payloads rejected, untracked deliveries, history and queue counts and display lag
- `memory`: peak and current resident bytes and the sample series (up to 12 h)

The report never contains topics, payloads or properties; `DiagnosticsReportTest` feeds records with a known payload and topic and asserts neither appears in the file. The load harness reads this file (see [Load harness and release gates](load-harness-and-release-gates.md)).

## Logging

Decision D10: JBoss Logging API over JBoss LogManager; application code uses `org.jboss.logging.Logger` only. Two mechanisms pin the binding:

- `Logging.configureProviders()`, the first call in `main`, sets `org.jboss.logging.provider=jboss` so jboss-logging never probes the classpath, and sets `java.util.logging.manager` to LogManager when the launcher did not pass it. The build also passes `-Djava.util.logging.manager=org.jboss.logmanager.LogManager` in `appJvmArgs` (app, distributables, load runner) and as a system property of every test task.
- `slf4j-jboss-logmanager` (runtime only) routes the slf4j output of libraries such as OSHI and the HiveMQ client into the same LogManager, so it lands in the same file instead of being lost. `src/main/resources/logging.properties` configures the console handler and quiets `com.hivemq`, `io.netty` and `org.testcontainers` to WARN.

`Logging.init(dir)` adds a `SizeRotatingFileHandler` to the root logger: `mqtt-discover.log`, rotated at 10 MB with four backups (five files), UTF-8, auto-flush, level INFO. Handlers are added to the LogManager root logger (not the JUL root, which can differ when JUL initialised first). The directory comes from `ConfigLocation.logDirectory()`. If the directory cannot be created or written, `init` returns `null`; the app keeps running without a file log and the status strip shows "Logging is off: <dir> isn’t writable."

What is logged: connect attempts (host, port, profile, protocol, generation), connected/lost/reconnect attempts/disconnected, TLS and password problems (file paths, never passwords), subscription grants and refusals (filter and QoS), publish outcomes (topic, environment, byte count, QoS, retain), retained-clear batches, export outcomes (scope path, record counts or failure message), and profile document loads and saves, saved-message writes and profile import/export (by count only). Payloads, passwords, private keys and property values never reach a log call, and errors are logged by their message rather than a data-class `toString()`; `LoggingTest` puts "SECRET" into the payload, correlation data, user properties, content type, response topic and password and asserts it never appears in the log; further `LoggingTest` cases check that saved messages (payload, name, property values) and profile import/export (username, Will payload) are logged by count only.

## Window geometry log

`ui/WindowGeometryLog` is a temporary diagnostic for a window that grew behind the Windows taskbar after being dragged from a laptop to an external monitor (reported 2026-12-25, cause not yet known). `Main` attaches it to the window once. It logs geometry only, never content: the window bounds and maximized state, the content-pane size and frame insets, the screen's id, bounds, usable area (bounds minus taskbar insets) and display scale, and on Windows the native `GetWindowRect` rectangle and `GetDpiForWindow` DPI through JNA. A line is written when the window opens or reaches another screen, when its size, maximized state or content size changes, and once when it runs past the usable area of the single screen it is on (a 16 px tolerance covers Windows' invisible resize border; a window spanning two screens is not a finding). Every lookup is wrapped so a failure never affects the window. `WindowGeometryLogTest` covers the edge rules and the line format. See [Themes, layout and window](../ui/themes-and-window.md).

## Build information and About dialog

`generateBuildInfo` writes `app/mqttdiscover/build-info.properties` into the jar (version from `gradle.properties`, commit, commit date — not build time, to keep the jar reproducible — and the HiveMQ client version); `BuildInfo` reads it, falling back to `unknown`. The diagnostics report environment, the export header (`appVersion`) and the About dialog (D19) use it. The About dialog (see [About dialog and release update hint](../ui/about-and-update-hint.md)), opened from ⓘ in the connection bar, shows version, short commit and commit date, Java runtime, OS, HiveMQ client version and the config and log folders with Open folder, and has Copy as text; its licenses window lists the runtime dependencies from `third-party-licenses.json`, which the `licensee` plugin generates at build time (report only, no license policy gates the build).

## Related pages

- [Load harness and release gates](load-harness-and-release-gates.md)
- [Ingress, state owner and UI bridge](../runtime/ingress-state-owner-ui-bridge.md)
- [Themes, layout and window](../ui/themes-and-window.md)
