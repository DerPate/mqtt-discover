---
title: Workspaces
description: Open several profiles side by side, and how profiles, workspace tabs and broker sessions relate.
---

A **profile** is saved configuration. A **workspace** is an open tab for one profile, with its own connection,
topic tree, history, inspector and publisher draft. A **broker session** is state the broker keeps for a client ID;
it outlives a tab only when the profile asks for a persistent session (see
[sessions and subscriptions](/guides/connections/#sessions-and-subscriptions)).

## Open and switch

Choose a profile in **Open workspace…** next to the tabs, or in the profile list of the connection bar. If that
profile already has a tab, the app switches to it. Each tab shows the profile name and its connection state, for
example `prod-eu · Connected`. Up to four workspaces can be open at once.

Tabs you are not looking at keep their connection and keep receiving messages. Connect, Disconnect, Clear workspace,
sending and clearing retained messages always act on the selected tab, and work you started in a tab finishes there
even if you switch tabs meanwhile.

## Close

Closing a tab disconnects it and discards its history. If it is connected or its draft has content, the app asks
first: "Close this workspace and disconnect … and discard its draft?". The open tabs are remembered and come back
disconnected the next time you start the app.

## Client IDs

Two workspaces cannot use the same broker and client ID at the same time; a broker would disconnect one of them.
The second **Connect** is refused and names the workspace that holds the client ID. Duplicate a profile and give the
copy a different client ID to connect twice to the same broker.

## Memory

All workspaces share the app's limits for retained payloads, queued messages, history and topics, so opening more
tabs does not multiply them. The status strip's **App memory** is the whole application's memory use.
A profile with an open tab cannot be deleted; deleting a profile also deletes its saved messages.
