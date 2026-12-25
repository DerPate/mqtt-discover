---
type: architecture
title: Workspaces and tabs
description: How MQTT Discover runs up to four profiles side by side (D34) — the WorkspaceRegistry that opens, selects, restores and closes tabs, the WorkspaceRuntime that owns one connection with its state and jobs, intents that keep late results in their own tab, client-ID reservations, and the tab UI.
tags: [workspaces, tabs, d34, lifecycle, ui]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-65497717aa7f8739a2644e65
    resource: repo://src/main/kotlin/app/mqttdiscover/Main.kt
  - id: openwiki-source-a21527baf712bfac40d9740b
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/SavedSettings.kt
  - id: openwiki-source-afb0bae42e0ef04c636da500
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/workspace/WorkspaceHost.kt
  - id: openwiki-source-1cfd366f06507644a49865a4
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/workspace/WorkspaceTabs.kt
  - id: openwiki-source-65673941638fadedff2d8000
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/workspace/WorkspaceUiState.kt
  - id: openwiki-source-4a82e45214525c4f2bbed0fa
    resource: repo://src/main/kotlin/app/mqttdiscover/workspace/ClientIdentityReservations.kt
  - id: openwiki-source-2527bf2efdb566e1449364c7
    resource: repo://src/main/kotlin/app/mqttdiscover/workspace/WorkspaceDescriptor.kt
  - id: openwiki-source-6b75d4aa0e5b8abdd893e1d1
    resource: repo://src/main/kotlin/app/mqttdiscover/workspace/WorkspaceIdentityGate.kt
  - id: openwiki-source-4139390420c864ee3a82aa93
    resource: repo://src/main/kotlin/app/mqttdiscover/workspace/WorkspaceRegistry.kt
  - id: openwiki-source-0a4e4936f784cfd1b4e21b1c
    resource: repo://src/main/kotlin/app/mqttdiscover/workspace/WorkspaceRuntime.kt
  - id: openwiki-source-a88b70b282a6c121c5bb6bfd
    resource: repo://src/test/kotlin/app/mqttdiscover/workspace/WorkspaceRuntimeTest.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# Workspaces and tabs

A **workspace** is one investigation of one profile: its connection, topic tree, history, selection, draft, recent sends, exports and dialogs (D34, design `docs/superpowers/specs/2026-12-05-simultaneous-workspaces.md`). Up to four are open at once as tabs. Only the selected tab is composed; the others keep their connections and keep receiving. Shared process-wide parts (secrets, stores, diagnostics, limits) stay in `AppGraph`; see [Architecture overview](../architecture/overview.md).

## WorkspaceRegistry: tabs and selection

`WorkspaceRegistry` (`AppGraph.workspaces`) owns tab order and selection and publishes them as `WorkspaceRegistryState(descriptors, selected, closing)`. Connections remain owned by the runtimes.

- **`open(profileId)`** returns `Opened` with a new runtime, `AlreadyOpen` (and selects it) when that profile already has a tab, `CapacityReached` at four tabs, or `MissingProfile` for an unknown ID. A profile has at most one tab.
- **`select(id)`** ignores tabs that are closing.
- **`close(id)`** marks the tab as closing (it shows "Closing" and cannot be selected), awaits `runtime.close()`, then removes it and selects the tab that took its position, or the last one.
- **`restore(settings)`** runs once at start with the saved settings. Settings without `workspaces` (older versions) opens its last active profile; otherwise every saved tab whose profile still exists is reopened, disconnected, in order and up to four, and the former selection is restored. It returns the profile IDs of saved tabs that were skipped, which `Main` turns into the notice "A saved workspace was not reopened because its profile no longer exists."
- **`updateProfiles(ids)`** keeps the known profile IDs current after the profile dialog saves.

Tabs are persisted as `WorkspaceDescriptor(id, profileId)` plus `selectedWorkspaceId` in the saved settings (see [Profiles, saved settings and configuration](../configuration/profiles.md)). Descriptors are navigation only: a restored tab always gets a fresh `WorkspaceId`, so a closed and reopened profile is a new lifetime.

## WorkspaceRuntime: one investigation

A `WorkspaceRuntime` builds, for one profile: a `CoroutineScope` that is a child of the application scope, a `ConnectionManager` with a `WorkspaceIdentityGate`, a `SubscriptionManager`, its `IngressQueue`, a `StateOwner` on its own thread `state-owner-<id>`, a `UiBridge`, a `WorkspaceView`, `PayloadJobs`, `CompareJobs`, a `JsonLinesExporter`, `PublishService`, `PublisherController`, `RetainedClearService`, a `PublishRecall` view of the shared recent-sends pool, `PayloadFiles`, and `Publishing`, which joins the draft, payload files, saved messages and Recent sends into one state (see [Publisher and outcomes](../publisher/publishing-and-outcomes.md)). All of them charge the shared [resource budget](shared-resource-budget.md). The runtime holds no screen state and imports nothing from `ui` (`LayeringTest`, D53).

`WorkspaceView` is the screen's only way to change view state on the state owner: `select`, `setExpanded`, `collapseAll`, `setTopicQuery`, `pin`, `followLatest`, `setBase` and `clearBase` each queue the change and then refresh the UI bridge at once, so a click shows without waiting for the next flush. It also exposes `revisions` and `reportDisplayed` (frame diagnostics). Before D51 `App` paired each owner call with a refresh by hand.

On start it wires the connection's message sink into its ingress queue (counting each delivery for diagnostics), keeps recall outcomes up to date from the publish operations, and reacts to each workspace reset (a new generation) by invalidating intents and resetting the state owner and the publisher draft. `initializeProfile` loads the profile's subscriptions once per lifetime (and connects only for load runs, through `connect`).

**Connecting and saved subscriptions** (D53). `connect(profile)` is the only way to connect a workspace; the connection bar, the startup connect of load runs and any later entry point call it. When profiles are saved, `profileSaved(before, after, idle)` tells the runtime about its own profile: an idle workspace (disconnected or failed) loads the saved subscriptions at once; a connected one keeps its session's subscriptions and holds the saved ones as pending, and the next `connect` applies them before connecting. An automatic reconnect does not go through `connect`, so it keeps the session's subscriptions (D27). The last save wins, a save that did not change the subscriptions keeps edits made in the session, and deleting the profile drops anything pending. `WorkspaceRuntimeTest` covers each of these.

**Closing** runs once, non-cancellably and under a lock, in a fixed order: close the connection manager (no further operations; any pending attempt is stopped and joined, the identity lease released), cancel and join the workspace scope, then release what jobs, publisher and state owner still hold (`releaseAfterClose`: formatted copies, compare holds, the draft's original payload and editor reservation, queued records and all state), publish a last revision, and finally clear the recent sends, close the state thread and unregister from `AppGraph`. After close, every shared counter is back to what the other workspaces use.

## Screen state

`WorkspaceUiState` (package `ui.workspace`) is a workspace's screen state, kept while its tab is not composed: tree selection, tree columns and rail, right-hand tab, the notice line, the `InspectController` (inspected topic's search text, view mode, JSON folds), the export dialog and the tree actions with their Clear retained dialog. It clears the selection on each workspace reset and offers `clearWorkspace()` for the tree's Clear (runtime state, selection and a notice). It collects `Publishing.notices` into the notice line on the UI thread.

`WorkspaceHost` keeps one `WorkspaceUiState` per open workspace in `WorkspaceScreens` (`of(runtime)` returns the same instance per workspace id) and calls `retain(openIds)` whenever the tab list changes, so a closed workspace leaves no screen state behind. `App` receives the workspace and its screen state as parameters. `WorkspaceScreensTest` checks identity per workspace, that 20 open/close cycles keep nothing, and that a notice raised before the screen state existed is still shown.

## Intents: results land in their own tab

Work that completes later is bound to where it started. `localIntent()` and `transportIntent()` capture a `WorkspaceIntent(workspaceId, generation, attemptId, revision)`; `isCurrent(intent)` is true only while the workspace is open, the generation (and, for transport intents, the connection attempt) is unchanged, and no invalidation (a reset or a profile change in this workspace) happened after it was taken. Payload-file loads check it before touching the draft, and the publisher's ticket protects the draft against newer edits (see [Recent sends, saved messages and payload files](../publisher/recent-sends-and-saved-messages.md)). A send completes against the connection and operation list of its own workspace whatever tab is selected by then.

## Client identity

Two tabs must not connect to the same broker with the same client ID: the broker would disconnect one session for the other. `ClientIdentityReservations` (one per application) maps a `BrokerClientKey` (host canonicalized — IP literals by address, names lower-cased without a trailing dot — plus port and client ID) to its owning workspace, counting nested leases. Each runtime's `WorkspaceIdentityGate` claims the key before an attempt; a key held by another workspace ends the attempt with `ClientIdInUse` and a message naming the other tab and the way out (a distinct client ID per profile). See [Connection lifecycle, transport and TLS](../connection/lifecycle-and-mtls.md) for when the lease is taken and released.

## Tab UI

`WorkspaceHost` (rendered by `Main`) shows `WorkspaceTabs` above the selected workspace's `App`:

- Each tab reads "name · state" (Connected, Connecting, Reconnecting, Password needed, Error, Disconnected, or Closing) with a × to close; "Open workspace…" lists the profiles and opens or focuses one. At four tabs it shows "Close a workspace before opening another. Four workspaces are already open."
- Closing asks inline when something would be lost: "Close this workspace and disconnect <name> and discard its draft?" (either part only when it applies); a disconnected tab whose draft is unchanged closes at once.
- With no tab open, the connection bar still opens a profile, edits profiles, and offers to move a broken profile file aside.
- Every tab change is remembered in the saved settings (`SavedSettings.rememberTabs`, never the tour's sample tab, which `WorkspaceRegistry.openSample` opens for a tour from the welcome card and which closes when that tour ends; see [First start and guided tour](../ui/first-start-and-tour.md)), and written with the window size when the window closes.
- The profile dialog cannot delete a profile that a tab has open, and saving it updates every open tab's profile settings without reconnecting; edits to a connected tab apply after its next connect.

Load runs drive the tabs without input automation: `-Dmqttdiscover.autoconnect` connects every restored tab, `-Dmqttdiscover.cycleTabs=<s>` rotates the selection (see [Load harness and release gates](../operations/load-harness-and-release-gates.md)).

## Tests

- `WorkspaceRegistryTest`: opening and selecting a second tab leaves the first connected; restore skips missing profiles and tells an older document from a deliberately empty tab list.
- `WorkspaceViewTest`: every view command is visible in the next revision without waiting for the flush interval.
- `InspectControllerTest`: search, mode and folds reset on another topic and stay on the same one; Changes starts and stops comparisons.
- `WorkspaceRuntimeTest`, `WorkspaceIntentTest`: a late send completes in its own tab after the selection changed; opening a second tab never resets the first; closing returns storage, identity and recall; saved subscriptions wait for the next Connect, apply at once when idle, and survive an automatic reconnect as pending.
- `WorkspaceScreensTest`: one screen state per workspace, dropped on close; Clear empties the selection.
- `ClientIdentityReservationsTest`, `WorkspaceIdentityGateTest`: conflicts, equivalent host forms, the conflict message.
- `WorkspaceTabsUiTest`, `WorkspaceHostUiTest`: labels, close confirmation, picker, capacity notice, an open Clear retained dialog across a tab switch.
- `WorkspaceIsolationIT`: two tabs on one broker and the same topics through sends, retained clears, exports and a broker restart.

## Related pages

- [Shared resource budget](shared-resource-budget.md)
- [Architecture overview](../architecture/overview.md)
- [Connection lifecycle, transport and TLS](../connection/lifecycle-and-mtls.md)
- [Profiles, saved settings and configuration](../configuration/profiles.md)
