# MQTT Discover Follow-up Backlog

**Date:** December 5, 2026. **Status:** Collected follow-up work; outside the selected implementation scope. Priorities are recommendations and may be reordered after using the new P1 features and workspaces.

The selected scope is documented in [MQTT Everyday Features and Multiple Workspaces Implementation Plan](2026-12-05-mqtt-everyday-features-and-workspaces-plan.md). Saved profiles, subscription/publish QoS, multiple subscriptions, diff, and JSON Lines export already exist and must not be reintroduced here as missing features.

## Remaining P2 findings from the audit

| ID | Follow-up | Current behavior | Future deliverable and acceptance | Dependency |
| --- | --- | --- | --- | --- |
| F1 | Search across messages and a chronological message view | Find searches one selected payload; per-topic history and subtree export exist | A bounded, cancellable query over a workspace's available history, matching topics/payloads with time/QoS/retain filters. Results identify evicted/unavailable content; selecting a result opens the exact stable message. Decide separately whether a cross-workspace query is needed. | Topic search and workspace ownership |
| F2 | Live subscription editing and temporary disable | Backend `edit` exists and is tested; live strip exposes add/remove; saved defaults are editable | Edit a running filter/QoS without manual removal/re-entry; disable/enable preserves the row. Refused unsubscribe keeps the actual effective subscription visible. Keep temporary changes distinct from saved defaults. Persistent-session reconciliation must handle offline changes truthfully. | New connection/session model |
| F3 | Advanced MQTT 5 subscription options | Filter and QoS exist; No Local, Retain As Published, Retain Handling, identifiers and SUBSCRIBE user properties are absent from the model | Add explicit controls and adapter mapping; verify broker behavior and round-trip metadata. Version import/export when options become transferable. Preserve ordered repeated user properties. | Profile transfer and session reconciliation |
| F4 | Timed/repeated publishing | User Send is one explicit publish; development load tests are not a product scheduler | Start/stop interval/count sending from an immutable chosen draft in a captured workspace. Show progress and stop on connection replacement/close; never reroute. Decide whether reconnect resumes or stops before implementation. | Reusable messages and workspace lifecycle |
| F5 | Numeric plotting | Tree previews/activity/counters exist; no chart UI | A bounded time-series view for numeric topic values, with an explicit JSON-field path option, timestamps, invalid/missing-value gaps, and capped samples. Rendering and sampling must not slow ingestion. | Workspace isolation and measured resource budget |
| F6 | Recording, capture import and replay | History is bounded and session-only; topic/subtree JSONL export exists | Design these as separate deliverables: optional disk recording with retention; offline capture viewing; explicit replay to a reviewed destination with timing controls. Importing a capture must never transmit. Preserve original bytes, QoS/properties, data-gap markers, and recorded-versus-current time. | Stable byte model, export format, shared memory/I/O controls |

## Extensions deliberately left beyond the first implementation

These are additional candidates, not commitments or assertions that every modern MQTT client supplies them.

| ID | Candidate | Reason to defer / trigger for revisiting |
| --- | --- | --- |
| F7 | Protobuf, Avro, CBOR, MessagePack, Sparkplug and compression decoders | Hex/Base64 and raw payload files cover the basic binary workflow first. Add codecs when actual devices/workloads require them; cap decompressed/decoded size and keep original bytes. |
| F8 | JavaScript transformation/scripts and simulation | Larger execution, cancellation, dependency, and security surface than fixed reusable/timed messages. Specify actual transformations before choosing a runtime. |
| F9 | Detached windows, split views, and multiple workspaces from the same saved profile | Tabs with one workspace per profile provide simultaneous connections first. Same-profile duplicates require explicit client-ID overrides and clear broker-session identity. |
| F10 | Semantic JSON and cross-topic/cross-workspace comparison | Unified text comparison with optional JSON formatting already exists. The November 28 design explicitly excludes these broader comparison modes. |
| F11 | Secure credential persistence and richer authentication/proxy options | Username/password prompting and TLS/mTLS exist. Add OS credential storage, enhanced authentication, proxies or SSH only when concrete broker/network requirements call for them. Do not store passwords in profile exports as a shortcut. |
| F12 | Larger named-message payloads and richer library transfer | Initial named messages use the edit-limit bound; large raw files remain loadable and sendable unchanged. Decide whether large templates should embed bytes or reference files, including missing/changed-file behavior. |
| F13 | Binary-pattern search and configurable topic-query syntax | First topic search is literal path matching; Hex/Base64 are inspection/editing modes. Add byte patterns, regex or richer query syntax only with cancellable and bounded execution. |
| F14 | Persistent recent-send history and automatic draft restoration | Initial recent sends and unsaved drafts remain session-only; explicit named saves provide persistence. Revisit only with clear retention, storage, and migration requirements. |
| F15 | Portable imports from other clients | First import/export format is versioned MQTT Discover JSON. MQTTX/Explorer/FX formats require separate adapters, tested mappings and explicit reporting of unsupported settings. |
| F16 | Improved global-budget fairness and more than four open workspaces | Start with measured shared envelopes, fair reclaim requests and a proposed four-workspace boundary. Raise it only after workload evidence; never multiply the process-memory ceiling. |

## Suggested order after the selected scope ships

Start with F2 (live subscription convenience), then F1 (message investigation) and F4 (repeat testing). Choose between F3, F5 and F6 using actual protocol, monitoring or recording needs. The other candidates require a concrete use case before design and implementation.

For every follow-up: recheck current source before calling it missing; agree the visible behavior and persistence policy; identify migration/ownership implications; add focused behavioral tests; validate performance if it adds per-message processing, retained state, or background I/O. Mark items complete only from fresh implementation and verification evidence.
