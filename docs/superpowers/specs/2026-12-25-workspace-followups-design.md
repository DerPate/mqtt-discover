# Workspace follow-ups (B4–B6): design

Source: architecture review 2026-12-25, master plan §8 backlog B4–B6. Follows D51 (workspace seams).

## Intent

Finish making a workspace own its behaviour, so that each rule lives in one module that can be tested without
Compose, and the package layering runs one way: `ui` may import `workspace` and `publisher`; `workspace` and
`publisher` never import `ui`. Nothing the user sees changes.

## Goals

- **B4.** One way to connect a workspace: `WorkspaceRuntime.connect(profile)` applies subscription edits saved while
  connected, then connects. Every caller (connection bar, startup auto-connect, the tour) goes through it.
- **B5.** One publish module per workspace, `Publishing` in package `publisher`: one `StateFlow<PublishState>` and
  one `PublishActions`, covering the draft, payload files, saved messages, Recent sends and which library dialog is
  open. No `workspace` → `ui` imports.
- **B6.** All per-workspace screen state lives in `WorkspaceUiState`, including the tree's actions and the Clear
  retained dialog.

## Non-goals

- No visible change: same dialogs, texts, layout (AGENTS.md: visible changes need the mockup first).
- No change to publish semantics (tickets, intents, ledger holds, editor reservation, recall limits).
- The publish target is still computed in `App` from the profile and connection state and passed to `setTarget`.

## Anti-goals

- A `WorkspaceUiState` that outlives its workspace (load runs open and close workspaces repeatedly).
- A notice raised while a tab is in the background that is lost.

## Findings that shape it

- B4 has no user-visible bug today: the only other connect path (`initializeProfile(connect = true)`) runs once per
  workspace, before anything can be pending, and loads the profile's subscriptions itself. B4 is a guard.
  `ProfileSessionController.onActiveProfileChanged` has had no effect since D34 (a tab's profile never changes).
- B5: most backward imports come from `WorkspaceUiState` living in `workspace/` while holding screen state; the only
  runtime import of `ui` is `PublisherController`.
- B6 is unverified. The Clear retained dialog is a `DialogWindow`, believed modal, so tabs can't be clicked while it
  is open; the backlog asks for a GUI check by the user. B6 is done for locality (and for programmatic tab switches,
  as in load runs); it is not presented as a bug fix unless the user's check reproduces one.

## Approaches

1. **Move screen state out of `workspace/`, publish logic into `publisher/` (chosen).** `WorkspaceUiState` moves
   to `ui.workspace` and is owned by a UI-side registry, `WorkspaceScreens`, keyed by workspace id and pruned when a
   workspace closes. The Compose-free publish controllers move to `publisher` behind `Publishing`. File choosers
   become a port, `PayloadFileChooser`, that `Main` fills with the Swing dialogs.
2. **Keep `WorkspaceUiState` on the runtime and allow `workspace` → `ui`.** Cheapest, but keeps the backwards
   layering the review flagged and keeps Compose state in the runtime's package.
3. **Make `WorkspaceUiState` Compose-free (StateFlows) and keep it in `workspace/`.** Removes the imports of
   Compose but not of `ui` types (`TreeSelection`, `RightTab`, `InspectController`, `ExportController`), so most of
   the moving is still needed, with far more churn in `App`.

## Decided

- `WorkspaceRuntime` keeps no `ui`; `WorkspaceScreens.of(runtime)` returns the same `WorkspaceUiState` for a
  workspace until it closes.
- `Publishing` sends notices through a buffered channel (`notices: Flow<String>`), collected by `WorkspaceUiState`
  into its notice line on the UI thread, so nothing is lost before the screen state exists.
- `PayloadFileChooser` is an `AppGraph` constructor parameter, default `PayloadFileChooser.NONE` (tests); `Main`
  passes the Swing implementation from `ui`.
- A source test fails when a file under `workspace/` or `publisher/` imports `app.mqttdiscover.ui`.

## Left to the builder

File-level splits inside `publisher/`, names of private helpers, and how the source test finds the source root.
