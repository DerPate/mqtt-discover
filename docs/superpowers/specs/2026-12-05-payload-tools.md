# Inspect, edit and move original bytes

[Behavior and defaults](2026-12-05-mqtt-everyday-features-and-workspaces-design.md#35-payload-formats-and-files) · [Layout](../../../mockup/layout-mockup.html)

## Implementation order

- [Task 4: Introduce byte-preserving codecs and editor semantics](../plans/2026-12-05-mqtt-everyday-features-and-workspaces-plan.md#task-4-introduce-byte-preserving-codecs-and-editor-semantics)
- [Task 5: Add virtualized Hex/Base64 inspection](../plans/2026-12-05-mqtt-everyday-features-and-workspaces-plan.md#task-5-add-virtualized-hexbase64-inspection)
- [Task 6: Add raw payload file operations](../plans/2026-12-05-mqtt-everyday-features-and-workspaces-plan.md#task-6-add-raw-payload-file-operations)

## Acceptance scenario

Round-trip a binary file through Inspect, Publish and a second subscriber. Include zero bytes, invalid UTF-8, an invalid edit and a 25 MB view-only payload.
