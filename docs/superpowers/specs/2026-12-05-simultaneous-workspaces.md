# Work with two live brokers

[Behavior and defaults](2026-12-05-mqtt-everyday-features-and-workspaces-design.md#33-workspace-behavior) · [Layout](../../../mockup/layout-mockup.html)

## Implementation order

- [Task 2: Extract a workspace runtime while retaining one visible workspace](../plans/2026-12-05-mqtt-everyday-features-and-workspaces-plan.md#task-2-extract-a-workspace-runtime-while-retaining-one-visible-workspace)
- [Task 13: Add the workspace registry and descriptor persistence](../plans/2026-12-05-mqtt-everyday-features-and-workspaces-plan.md#task-13-add-the-workspace-registry-and-descriptor-persistence)
- [Task 14: Enforce process-wide resource admission and cleanup](../plans/2026-12-05-mqtt-everyday-features-and-workspaces-plan.md#task-14-enforce-process-wide-resource-admission-and-cleanup)
- [Task 15: Add workspace tabs and client-ID collision checks](../plans/2026-12-05-mqtt-everyday-features-and-workspaces-plan.md#task-15-add-workspace-tabs-and-client-id-collision-checks)
- [Task 16: Prove asynchronous action isolation across workspaces](../plans/2026-12-05-mqtt-everyday-features-and-workspaces-plan.md#task-16-prove-asynchronous-action-isolation-across-workspaces)
- [Task 17: Measure combined load, large payloads, and teardown](../plans/2026-12-05-mqtt-everyday-features-and-workspaces-plan.md#task-17-measure-combined-load-large-payloads-and-teardown)

## Acceptance scenario

Use two brokers with the same topic name and distinct messages. Switch tabs during traffic, close a tab with an outstanding job, and verify isolation, resource release and the process budget under four-workspace load.
