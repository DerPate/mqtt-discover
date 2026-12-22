# Memory envelope evidence (slice 4 task 5)

Gate (spec §6, §17): resident memory ≤ 4,000,000,000 bytes throughout, and no sustained growth after warm-up and budget saturation (last 10 minutes slope < 1 MB/min).

Machine: Intel Core Ultra 7 155H, 64 GB RAM (66,837,880,832 bytes), Arch Linux, kernel 7.2.14, OpenJDK 25.0.5. Broker: `hivemq/hivemq-ce:2026.5` in Docker on the same machine, mTLS listener for the app. Client: HiveMQ MQTT client 1.4.1. Resident memory from OSHI (`VmRSS`), sampled every second by the app's diagnostics report. During every load run the diagnostics report's frame recorder (`withFrameNanos` loop) keeps Compose rendering a frame every vsync, so the RSS and frame numbers below are for a continuously rendering window; an idle window renders less and may hold less native (Skia) memory.

Workload: `./gradlew loadLarge -Pduration=PT30M` — the normal fixture (250 exact topics, 500 msg/s, 1 KiB UTF-8 payloads, QoS 0 publish, subscription `load/#` QoS 1) for 30 minutes, with 25,000,000-byte text, pretty JSON and single-line minified JSON published (QoS 1) at minute 15. Then `./gradlew loadCardinality` (1,000 new topics/s for 130 s, 64-byte payloads).

Budgets in force: payload budget 512 MiB, history 100,000 records, ingress 128 MiB / 200,000 records, topology 100,000 topics.

## Iteration 1: G1 (JDK default) — baseline

JVM: `-Xmx2g -XX:MaxDirectMemorySize=512m -XX:+ExitOnOutOfMemoryError`, G1. Runs `largeMessage-20261104-083529`, `cardinalityGrowth-20261104-090554`.

**Caveat:** builds, unit tests and the wiki generation ran on the same machine during this soak, so latency and frame numbers are confounded.

| Run | Sent / received | Ingress loss | History evicted | Peak RSS | Slope last 10 min | Callback→processed p95 / max | Handoff p95 / max | Display p95 / max | Frame p95 / stalls > 250 ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| soak + large | 900,003 / 900,003 | 0 | 800,003 | 1,033,998,336 | 5.26 MB/min | 1 / 49 ms | 251 / 287 ms | 51 / 1,033 ms | 19 ms / 17 |
| cardinality | 129,997 / 129,997 (29,997 untracked) | 0 | 0 | 658,681,856 | n/a (130 s) | 1 / 14 ms | 251 / 261 ms | 55 / 219 ms | 19 ms / 2 |

RSS (MB) every two minutes: 296, 609, 768, 789, 799, 823, 832, 833 → large messages at minute 15 → 937, 978, 980, 1,009, 1,011, 1,033, 1,034, 1,034, 1,034.

History stayed at its 100,000-record cap from about minute 3 (102 MB of payload) and evicted continuously; the app's own data is flat. The RSS growth is G1 expanding the heap toward `-Xmx` and not returning it. The process stayed far below the 4 GB ceiling, but the slope gate fails (5.26 MB/min; the last 4 minutes were flat at 1,034 MB, so the slope is mostly the step after the 25 MB messages). One display stall above 1 s and 17 frame gaps above 250 ms occurred while the machine was also building.

Decision (user, 2026-11-04): switch to generational ZGC (D15), which uncommits unused heap after 300 s, so a long-open client gives memory back.

## Iteration 2: generational ZGC

JVM: `-Xmx2g -XX:+UseZGC -XX:MaxDirectMemorySize=512m -XX:+ExitOnOutOfMemoryError`. Runs `largeMessage-20261104-090903`, `cardinalityGrowth-20261104-093930`, `retainedBurst-20261104-094211`. The user scrolled the 25 MB payloads by hand around minute 27 of the soak.

| Run | Sent / received | Ingress loss | Peak callbacks/s | Peak RSS | Callback→processed p95 / max | Handoff p95 / max | Display p95 / max | Frame p95 / gaps > 250 ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| soak + large | 900,003 / 900,003 | 0 | 518 | 2,568,839,168 | 1 / 54 ms | 251 / 312 ms | 51 / 1,019 ms | 19 ms / 37 |
| cardinality | 129,999 / 129,999 (29,999 untracked) | 0 | 1,296 | 900,288,512 | 1 / 19 ms | 251 / 251 ms | 50 / 211 ms | 18 ms / 9 |
| retained burst | 20,001 / 20,001 | 0 | 11,200 | 812,367,872 | 1 / 8 ms | 253 / 252 ms | 50 / 459 ms | 19 ms / 48 |

RSS before the large messages was about 0.98 GB, 1.18 GB after them, then **1.17 → 2.56 GB while the user scrolled** and 2.33 GB at the end. Fails the plateau gate.

### Diagnosis: scrolling a large payload

Two 6-minute diagnostic runs (`-Pduration=PT6M`, large messages at minute 3) with `-XX:NativeMemoryTracking=summary`, GC logging and JFR, sampling `VmRSS`, `GC.heap_info` and `VM.native_memory summary` every 10 s while the user scrolled the 25 MB payloads, the minified JSON in particular.

| | ZGC only | + `SoftMaxHeapSize=1g`, `TrimNativeHeapInterval=5000` |
| --- | --- | --- |
| RSS before the large messages | 1.5 GB | 0.7 GB |
| RSS peak while scrolling | 3.21 GB | 2.63 GB |
| RSS outside JVM-tracked memory at the peak | +1.6 GB | +1.35 GB |
| RSS after scrolling stopped | stayed 3.19 GB | 1.41 GB within 10 s |
| Java heap committed | grew 1.0 → 1.33 GB | stayed 1.0 GB |
| GC cycles while scrolling | 3 in 40 s | ~8 per minute |

Cause: each visible JSON row is a Skia paragraph with one style span per token; Compose allocates a Skia `Paint`, text style and paragraph per row (JFR allocation samples: `ParagraphBuilder.build` → `SkiaBackedPaint` → `Cleaner.register`). Those native objects are freed only when GC collects their Java wrappers, and glibc keeps freed native memory. With a large heap headroom ZGC collects rarely, so native memory piles up; G1 collects its young generation more often, which is why iteration 1 looked lower. The payload viewer itself is virtualized (only visible rows are decoded) and holds no extra copies.

Decision (user, 2026-11-04): keep ZGC with `-XX:SoftMaxHeapSize=1g` (collect earlier, heap stays near 1 GB) and `-XX:TrimNativeHeapInterval=5000` (return freed native memory on Linux). Reducing native objects per row is a backlog item in the master plan; until then a hard scroll through a 25 MB JSON payload can reach about 2.6 GB.

## Iteration 3: shipped settings

JVM: `-Xmx2g -XX:+UseZGC -XX:SoftMaxHeapSize=1g -XX:TrimNativeHeapInterval=5000 -XX:MaxDirectMemorySize=512m -XX:+ExitOnOutOfMemoryError`. No manual interaction. Runs `largeMessage-20261104-100729`, `cardinalityGrowth-20261104-103755`, `retainedBurst-20261104-104040`. The machine was not fully idle during the soak (the user closed an editor at 10:12 that had used 4.8 GB and 2.4 GB swap), which shows up in the frame and latency maxima below.

| Run | Sent / received | Ingress loss | Peak callbacks/s | Peak RSS | Slope last 10 min | Callback→processed p95 / max | Handoff p95 / max | Display p95 / max | Frame p95 / gaps > 250 ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| soak + large | 900,002 / 900,002 | 0 | 1,202 (catch-up after a 1 s stall) | **1,287,929,856** | **−14.2 MB/min** | 1 / 1,227 ms | 251 / 259 ms | 53 / 2,351 ms | 20 ms / 1,011* |
| cardinality | 129,998 / 129,998 (29,998 untracked) | 0 | 1,093 | 827,547,648 | n/a (130 s) | 1 / 15 ms | 251 / 251 ms | 50 / 164 ms | 18 ms / 1* |
| retained burst | 20,001 / 20,001 | 0 | 8,476 | 643,047,424 | n/a (60 s) | 1 / 11 ms | 252 / 252 ms | 54 / 280 ms | 19 ms / 9* |

RSS (MB) every two minutes of the soak: 300, 650, 716, 719, 727, 764, 810, 826 → large messages at minute 15 → 980, 964, 1,133, 1,038, 1,025, 992, 1,011, 967, 969.

\* Every run's frame statistics contained one bogus gap equal to the machine's uptime (9.5–11.6 h): the first frame time from `withFrameNanos` is on a different time base. The counts above have that one gap removed; the recorder now times frames on `System.nanoTime()` (`FrameStallRecorderTest`). The 1,011 real gaps in the soak and two whole-second callback stalls (seconds 555 and 708 of the run, both followed by a catch-up second) coincide with the activity above; earlier soaks on the same machine had 17 and 37. Frame and interaction targets stay open until a run on the benchmark machine (O2).

### A/B: does the native trim cause UI stalls?

The final review questioned attributing the soak's stalls to machine activity, because that soak was the first with `TrimNativeHeapInterval`. Two 10-minute `loadNormal` runs on an idle machine, identical except for the trim flag, with `-Xlog:trimnative`:

| | With trim (`normal-20261104-111556`) | Without trim (`normal-20261104-112629`) |
| --- | --- | --- |
| Received / ingress loss | 299,998 / 0 | 299,999 / 0 |
| Peak RSS | 817 MB | 918 MB |
| Frame p95 / gaps > 250 ms / max gap | 19 ms / 1 / 333 ms | 19 ms / 102 / 1,003 ms |
| Callback→processed p95 / max | 1 / 15 ms | 1 / 13 ms |
| Display p95 / max | 50 / 170 ms | 58 / 217 ms |
| Seconds without callbacks | 0 | 0 |

The 124 trims took 1.3 ms median and 7 ms at most, far below a 250 ms stall. The trim flag does not cause the stalls; the frame-gap count varies widely between runs on this machine with or without it, which is why the frame target stays open for the benchmark machine (O2).

## Iteration 4: payload rows painted with explicit native lifetimes (2026-11-04)

Backlog item "fewer native objects per payload row". `./gradlew viewerProbe` renders the real `PayloadRows` off-screen (`ImageComposeScene`, Skia raster, 1200×900 at density 1.5) over a 25,000,000-byte single-line minified JSON (249,999 rows) and scrolls it with in-scene wheel events (no OS input), one event per frame, 6,000 frames, shipped JVM settings (D15). It scrolls much faster than a hand, so it is a harsher stand-in for the manual scroll above, not the same measurement.

| Variant | Peak RSS | RSS after warm-up | Time for 6,000 frames |
| --- | --- | --- | --- |
| Before: Compose `Text` per row and per gutter, one span per JSON token | 7,380 MB | 5.6–7.1 GB, no plateau | 138 s |
| Diagnosis: same without spans (500 frames) | 2,028 MB at frame 500, rising | — | — |
| After: `PaintedRowText`, Skia paragraph built per draw and closed right after painting, shared font collection and text styles | **1,247 MB** | 1.11–1.22 GB, flat | 61 s |

Cause: every Compose text layout holds a Skia paragraph (plus one native text style per span) that is released only when the GC collects its small Java wrapper; with a 1 GB heap target that happens rarely, so native memory grew without bound while scrolling — the hand scroll's 2.6 GB was this effect at hand speed, and the probe's 7.4 GB shows it was above the 4 GB ceiling at higher speed. Spans roughly doubled it; the per-row paragraph itself, including the gutter's, was the rest. Plain `TextLine` shaping was ruled out (32 ms per row on this machine).

Rendering parity is a test, not a promise: `RowPainterTest` compares a painted row (JSON colors plus a search-match background) and a right-aligned gutter with Compose `Text` of the same styles, pixel by pixel (≤ 2 % of inked pixels may differ by more than 24 per channel). Font fallback (umlauts, CJK, symbols) comes from the same system font manager Compose uses. Manual re-check by the user (hand-scroll of the minified JSON in `loadLarge`, as in iteration 2) is open.

## Folding JSON in the Formatted view (D49, 2026-12-22)

`viewerProbe` variants `formatted` (no folding) and `folding` (fold column, plus Collapse all or Expand all every 100 frames), run side by side with the shipped JVM settings for 10,000 frames. Text: 14,667,390 bytes formatted, 1,129,724 lines, 205,405 blocks, near the 16 MB limit of the Formatted view.

| Variant | Peak RSS | RSS from frame 2,500 on (sampled) | Time for 10,000 frames |
| --- | --- | --- | --- |
| `formatted` | 1,275 MB | 1.22–1.26 GB | 26 s |
| `folding` | 1,345 MB | 1.28–1.33 GB | 31 s |

The blocks take 4,962,488 bytes, counted in the storage budget with the formatted copy; both variants hold them, so the difference is the fold column and the visible-row mapping. Rebuilding that mapping for Collapse all on this text takes 8 ms (median of 20) and 42 ms the first time, before the JVM has compiled it; it runs on the UI thread.

## Rows wrapped at the pane width (D50, 2026-12-22)

`viewerProbe`, 6,000 frames, shipped JVM settings, one run each. Rewrapping counts the lines and rebuilds the row index of a 25,000,000-byte single-line JSON; it runs on a worker, not on the UI thread.

| Measurement | Result |
| --- | --- |
| Rewrapping 25 MB (10 different widths) | 167 ms first, 141 ms median |
| `plain`, 249,999 rows | peak RSS 1,286 MB, 39 s |
| `folding`, 14,667,390 bytes formatted | peak RSS 1,345 MB, 20 s |

The `folding` peak is the same as in the D49 run (1,345 MB), so sideways scrolling added nothing measurable.

## Verdict (Linux)

- **4 GB ceiling: pass.** Highest RSS in any automated run 1.29 GB with the shipped settings; 2.6 GB while hand-scrolling a 25 MB JSON payload before iteration 4, and 1.25 GB in the faster off-screen scroll probe after it (7.4 GB before).
- **Plateau: pass** with the shipped settings (−14.2 MB/min over the last 10 minutes; history at its 100,000-record cap and evicting throughout). G1 and plain ZGC failed it.
- **Zero ingress loss: pass** in every run, including the burst at up to 11,200 callbacks/s.
- Windows (2026-11-07, i7-13700HX, 32 GB): working-set measurement works (D11, `ProcessMemoryTest`). The 2-minute `loadNormal` peaked at 1.27 GB, `loadBurst` at 1.09 GB (classpath JVM, D15 settings; `TrimNativeHeapInterval` was still in the list and ignored by the JVM on Windows). No soak or large-payload scroll run on Windows yet.
- Open: benchmark hardware (O2), a manual hand-scroll re-check of iteration 4, a Windows soak.

## Memory split (O3)

| Part | Bound |
| --- | --- |
| Java heap | `-Xmx2g`, soft target 1 GB (`SoftMaxHeapSize`): payload budget 512 MiB, ingress queue 128 MiB, topology, history metadata, UI |
| Direct buffers | `-XX:MaxDirectMemorySize=512m` |
| Native (Skia, threads, metaspace, code) | rest of the 4 GB; trimmed every 5 s on Linux |
