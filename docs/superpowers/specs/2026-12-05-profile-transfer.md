# Move selected profiles between installations

[Behavior and defaults](2026-12-05-mqtt-everyday-features-and-workspaces-design.md#38-profile-transfer-and-migration) · [Layout](../../../mockup/layout-mockup.html)

## Implementation order

- [Task 12: Implement selected-profile transfer and merge](../plans/2026-12-05-mqtt-everyday-features-and-workspaces-plan.md#task-12-implement-selected-profile-transfer-and-merge)

## Acceptance scenario

Import into a temporary profile store containing a conflicting ID. Exercise all three choices, a stale preview, invalid input and a write failure. Confirm active connections and existing credentials remain correctly scoped.
