# Configure a connection, resume a session and set a Will

[Behavior and defaults](2026-12-05-mqtt-everyday-features-and-workspaces-design.md#37-connection-settings-persistent-sessions-and-last-will) · [Layout](../../../mockup/layout-mockup.html)

## Implementation order

- [Task 9: Add connection settings, schema defaults, and adapter mapping](../plans/2026-12-05-mqtt-everyday-features-and-workspaces-plan.md#task-9-add-connection-settings-schema-defaults-and-adapter-mapping)
- [Task 10: Implement resumed-session subscription reconciliation](../plans/2026-12-05-mqtt-everyday-features-and-workspaces-plan.md#task-10-implement-resumed-session-subscription-reconciliation)
- [Task 11: Add Last Will settings and broker behavior tests](../plans/2026-12-05-mqtt-everyday-features-and-workspaces-plan.md#task-11-add-last-will-settings-and-broker-behavior-tests)

## Acceptance scenario

Migrate a version-2 profile and reconnect to a broker with clean defaults. Separately test a resumed session, a lost session, a graceful disconnect, an abrupt disconnect and a delayed Will.
