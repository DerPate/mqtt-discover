# Workspaces under load (task 17)

Windows 11 Pro, Intel Core i7-13700HX (24 logical processors), 32 GB RAM, December 5, 2026. OpenJDK 25.0.1, Gradle 9.8.2, application JVM options from `appJvmArgs` (D15). Broker: `hivemq/hivemq-ce` in Docker Desktop on the same machine. Classpath runs (not the packaged app). Run directories are under `build/loadtest/` on this machine.

Gates (plan task 17): process RSS at or below 4,000,000,000 bytes; visible-workspace handoff and display within one second; losses reported, never unbounded allocation.

## Four workspaces in one app (`loadWorkspaces`, `loadWorkspacesNormal`)

The app restores four tabs from the profile document, each with its own client ID; every tab connects (`-Dmqttdiscover.autoconnect`) and the selected tab rotates every 10 s (`-Dmqttdiscover.cycleTabs=10`), so switching happens during the run without input automation. Payloads are 1 KiB, normal traffic is 250 topics at 500 msg/s for 5 minutes. The report now carries each workspace's own counters.

| Run | Fixture | Result | Gate |
| --- | --- | --- | --- |
| `workspacesMixed-20261205-134428` | Tab 1: 20,000 retained messages delivered on subscribe; tabs 2–4: the normal stream each | Tab 1 processed 20,001 (burst + probe); tabs 2–4 processed 149,998 each (149,997 sent + probe). Ingress loss 0, nothing rejected or untracked. History 20,001 + 26,683 + 26,736 + 26,580 = 100,000: one shared envelope. Peak 12,100 callbacks/s. Handoff p95 252 ms (max 253), display p95 56 ms (max 250); frame p95 18 ms, 1 frame over 250 ms. Peak RSS 1.52 GB | **Pass** |
| `workspacesNormal-20261205-135016` | Four tabs, each the full normal stream (2,000 deliveries/s in total) | 150,000 processed in each tab, ingress loss 0. 2,040 callbacks/s peak, 1,987 mean. Handoff p95 265 ms, display p95 58 ms (max 262); frame p95 19 ms, 1 frame over 250 ms. Peak RSS 1.52 GB | **Pass** |

Handoff p95 sits at the 250 ms flush interval by construction (a record waits for the next flush), as in the single-workspace runs.

## 25 MB messages in every workspace (`workspaceProbe -Pmode=large`)

In process, run `workspaces-large-20261205-133707`: four workspaces on their own topic subtree, each receiving 200 small JSON messages and one 25,000,000-byte message. In each workspace a message is pinned, the 25 MB message is copied into the draft (Original payload), the subtree is exported and two messages are compared; then the visible workspace's 25 MB payload is rendered and scrolled for 1,500 frames each as Hex (1,562,500 rows) and Base64 (520,834 rows) through the real viewer.

Result: all four exports wrote 201 lines, four comparisons were ready, 4 pins. Payload storage in use 100,068,720 of 536,870,912 bytes. Peak RSS 1.39 GB, 1.38 GB at the end. 14 s. **Pass.** The 25 MB messages were not combined with a 2,000 msg/s rate, as the plan requires.

## 100 and 300 close/reopen cycles (`workspaceProbe -Pmode=cycles`)

Each cycle opens a workspace, connects, receives 50 messages and closes it.

| Run | Cycles | Result |
| --- | ---: | --- |
| `workspaces-cycles-20261205-133801` | 100 | No tab, client-ID lease or reservation left (all seven shared limits at 0). Threads 59 after cycle 1, 89 at cycle 10, 90 at the end |
| `workspaces-cycles-20261205-133900` | 100 | Thread groups: the growth after cycle 1 is Kotlin's `DefaultDispatcher` workers (9 → 23) and the HiveMQ client's RxJava computation pool (4 → 24, one per core), both bounded pools that fill lazily; no per-workspace thread survives a close. Threads flat at 89–90 from cycle 10 to 100 |
| `workspaces-cycles-20261205-134019` | 300 | Committed heap reaches ~1.0 GB (the 1 GB soft target) by cycle 60 and stays; direct buffers flat at 8 MB; threads 88–91. RSS 450 → 1,054 MB |
| `workspaces-cycles-20261205-134242` (`-Pnmt`) | 300 | Native Memory Tracking, Java heap excluded: 184,382 KB committed after warm-up (cycle 20), 165,223 KB at the end; no category grew by more than 8 MB. RSS 459 → 1,030 MB |

The RSS rise is the committed ZGC heap becoming resident as it is used, not native growth: non-heap native memory fell over 280 cycles. RSS stays bounded by the committed heap (about 1 GB) plus about 165 MB of native memory. **Pass**, no leak found.

## Single-workspace reruns on this branch

Same machine and settings; one workspace, as in [release-gates.md](../release-gates.md). Baselines are the Windows runs of 2026-11-07 where they exist, otherwise the Linux runs.

| Run | Result | Baseline | Gate |
| --- | --- | --- | --- |
| `retainedBurst-20261205-135603` | 20,001 received and processed, loss 0; peak 8,026 callbacks/s; handoff p95 253 ms, display p95 52 ms (max 115); peak RSS 1.03 GB | Windows: peak 9,326/s, RSS 1.09 GB | **Pass** (≥ 2,000/s) |
| `largeMessage-20261205-135833` (5 min) | 150,003 received and processed including the three 25 MB messages, loss 0; display p95 52 ms (max 258); peak RSS 1.40 GB | Linux 30-min run: peak RSS 1.29 GB; no Windows run | **Pass** |
| `cardinalityGrowth-20261205-140412` | 129,999 received, 29,999 untracked at the 100,000-topic limit, loss 0; peak RSS 1.24 GB | Linux: 129,998 received, 29,998 untracked, RSS 828 MB; no Windows run | **Pass** |

The first 30-minute `loadNormal` soak (`normal-20261205-140652`) and the text `viewerProbe` rerun were stopped by the agent environment, which ended the background job when the machine ran low on memory. The soak was repeated after memory was freed:

| Run | Result | Baseline | Gate |
| --- | --- | --- | --- |
| `normal-20261205-160747` (30 min) | 900,000 sent, received and processed (500 msg/s achieved), ingress loss 0, nothing rejected or untracked. Callback→processed p95 1 ms, handoff p95 252 ms (the flush interval), display p95 43 ms (max 239); frame p95 18 ms, 3 frames over 250 ms. Peak RSS 1.23 GB, slope +0.58 MB/min over the last 10 min | Linux 30-min soak inside `loadLarge`: peak RSS 1.29 GB, slope −14.2 MB/min; no Windows soak | **Pass** |

App exit code 1 is `Process.destroy()` on Windows, which ends the app without its shutdown hook; the last periodic report is the final one.

## Open

- The text-viewer probe rerun on this branch (`./gradlew viewerProbe`).
- Linux runs, and packaged-app runs (`-PappDir`) on Linux and Windows: need the Linux machine and the packaged app directories.
- Interaction latency while typing or scrolling during load stays a manual check (no input automation).
- O1 (real payload distribution) and O2 (benchmark machine) remain open as for the single-workspace gates.
