---
type: feature
title: First start and guided tour
description: The welcome card shown while no profile exists, and the eight-stop guided tour (D45, D47) that spotlights regions with Reveal, either on the current workspace or on a temporary sample workspace fed by an in-process SampleBroker.
tags: [ui, onboarding, tour, sample-data, workspaces]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-cfa7fac8098ac279af21f52a
    resource: repo://src/main/kotlin/app/mqttdiscover/tour/SampleBroker.kt
  - id: openwiki-source-10065447542b0e2d8357185b
    resource: repo://src/main/kotlin/app/mqttdiscover/tour/TourSample.kt
  - id: openwiki-source-ab304709850a08373277adfa
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/tour/TourController.kt
  - id: openwiki-source-4a46b2bd8c3f7b36a7373bbe
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/tour/TourOverlay.kt
  - id: openwiki-source-d04911ea5bd52a22ae702e73
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/tour/TourStop.kt
  - id: openwiki-source-afb0bae42e0ef04c636da500
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/workspace/WorkspaceHost.kt
  - id: openwiki-source-4139390420c864ee3a82aa93
    resource: repo://src/main/kotlin/app/mqttdiscover/workspace/WorkspaceRegistry.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# First start and guided tour

Decision D45 (plan `docs/superpowers/plans/2026-12-15-first-start-and-tour.md`) covers the first start: a welcome card and a short feature tour. It is not a setup wizard; profiles are still set up in the one profile dialog (spec §14). Nothing about the tour is stored.

## Welcome card

While no profile is saved, `WorkspaceHost` shows `WelcomeCard` (`ui/workspace/WelcomeCard.kt`) below the connection bar, with three actions:

- **Create a profile** opens Edit profiles… on a new profile;
- **Take the tour** starts the tour on a sample workspace (below);
- **Import profiles…** opens the profile dialog and asks for the import file once (see [Profile import and export](../configuration/profile-import-export.md)).

## The tour

`TourController` (`ui/tour/`) holds only the running origin (`WELCOME` or `ABOUT`) and the current stop index, as Compose state. `start`, `next`, `back`, `skip` and `done` move it; `createProfile` ends it only from the welcome card's last stop. Each end calls `onEnd(origin, TourEnd)` with `DONE`, `SKIPPED` or `CREATE_PROFILE`.

The stops are the `TourStop` enum, in order, with the mockup's copy:

| # | Stop | What it shows |
| --- | --- | --- |
| 1 | Workspaces | the tab strip (up to four workspaces) |
| 2 | Connection bar | profile picker, version and identity chips, Edit profiles… |
| 3 | Subscriptions | the filter strip |
| 4 | Topic tree | counts, age, latest payload, search, multi-select and context menu |
| 5 | Tree columns | opens the tree's Columns ▾ menu and spotlights it with the search line and header (added by D47) |
| 6 | Inspect | switches the right pane to Inspect |
| 7 | Publish | switches the right pane to Publish |
| 8 | Status strip | rates, history, memory and long-running jobs |

`TourOverlay` dims the window and spotlights the stop's region with the Reveal library (`com.svenjacobs.reveal` 5.2.3, `DimRevealOverlayEffect`, rounded rectangles). Regions register with `Modifier.revealable` through `TourTargets`, which also records their window bounds so the card can be placed beside the region. A region that appears a frame later (the Columns menu) is revealed as a second target once it is there, without a position round trip (fix `8146d5e`). The card shows "Step N of 8", Back, Next and Skip tour; the last stop shows Done, and from the welcome card it also offers **Create a profile**. Reveal's overlay window never takes focus on desktop, so the overlay reads keys in front of the content: Esc skips, Right and Left move, and keys never reach the controls underneath.

## Two ways in

- **From the welcome card** (`WorkspaceHost.takeTour`): `WorkspaceRegistry.openSample()` opens, or reselects, a workspace for `TourSample.profile`, and the tour starts with origin `WELCOME`. When that tour ends for any reason, the sample workspace is closed; `CREATE_PROFILE` then opens the profile dialog, otherwise the welcome card is back.
- **From the About dialog** ("Take the tour", see [About dialog and release update hint](about-and-update-hint.md)): the tour runs on the current workspace and closes nothing.

## The sample workspace

`TourSample` defines a profile (`tour-sample`, "Tour · sample data", MQTT 5, subscribed to `#`) and 40 topics shaped like the mockup's: 16 under `plant/` (three lines with press, conveyor and robot arms, plus `plant/status`) and 24 under `fleet/` (12 trucks with GPS and fuel).

`AppGraph.createWorkspace` gives this profile the `SampleBroker` connection factory instead of HiveMQ, and `App` connects it at once. `SampleBroker` is an in-process broker with no socket, so nothing leaves the process. After a subscription it delivers one retained message per matching sample topic, then one live message on a random matching topic every 250 ms while connected, with small JSON or text payloads (`samplePayload`). Publishes are acknowledged like a broker would (QoS 0 submitted, QoS 1 PUBACK, QoS 2 PUBREC). Like a real client it only hands records to the connection listener, so they take the normal ingress → state owner → UI bridge path (see [Ingress, state owner and UI bridge](../runtime/ingress-state-owner-ui-bridge.md)).

The sample workspace is never saved: `SavedSettings` doesn't remember it as an open tab or as the last active profile. Its tree gets the Columns menu without "Keep this layout after restart" (see [Topic index and tree](../runtime/topic-index-and-tree.md)).

## Tests

`TourControllerTest` (stop order and ends), `TourCardPlacementTest`, `TourOverlayUiTest` and `TourInAppUiTest` (spotlight, keys, tour from About and from the welcome card, returning to the open tab), `SampleBrokerTest` and `TourWorkspaceTest`. The tour UI tests hold the Compose test clock, because the status strip's activity dot otherwise kept a slow CI agent from going idle (see [Test strategy](../testing/test-strategy.md)).

## Related pages

- [Themes, layout and window](themes-and-window.md)
- [Workspace runtime and tabs](../workspaces/workspace-runtime-and-tabs.md)
- [Architecture overview](../architecture/overview.md)
- [Test strategy](../testing/test-strategy.md)
