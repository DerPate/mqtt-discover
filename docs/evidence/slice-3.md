# Slice 3 evidence: inspect and publish

Date: 2026-11-04 · Commits b7acece..HEAD on `slice-3-inspect-publish`.

## Step 1: automated suite

`./gradlew test integrationTest`: **255 tests, 0 failures, 0 errors** (236 unit/UI, 19 integration against `hivemq/hivemq-ce:2026.5`).

| Suite | Tests | Failures | Errors |
|---|---|---|---|
| AppGraphIT | 1 | 0 | 0 |
| TreeIT | 1 | 0 | 0 |
| mqtt.HiveMqConnectionIT | 8 | 0 | 0 |
| publisher.PublishRoundTripIT | 9 | 0 | 0 |
| core.PayloadTest | 3 | 0 | 0 |
| core.TopicNamesTest | 4 | 0 | 0 |
| diag.ProcessMemoryTest | 2 | 0 | 0 |
| mqtt.ConnectionManagerTest | 17 | 0 | 0 |
| mqtt.SubscriptionManagerTest | 8 | 0 | 0 |
| payload.JsonStreamFormatterTest | 10 | 0 | 0 |
| payload.PayloadJobsTest | 7 | 0 | 0 |
| payload.PayloadSearchTest | 7 | 0 | 0 |
| payload.RowIndexTest | 7 | 0 | 0 |
| profiles.ConfigLocationTest | 1 | 0 | 0 |
| profiles.ProfileStoreTest | 4 | 0 | 0 |
| profiles.ProfileValidatorTest | 11 | 0 | 0 |
| publisher.DraftFactoryTest | 10 | 0 | 0 |
| publisher.DraftValidatorTest | 11 | 0 | 0 |
| publisher.PublishServiceTest | 11 | 0 | 0 |
| runtime.HistoryStoreTest | 6 | 0 | 0 |
| runtime.IngressQueueTest | 6 | 0 | 0 |
| runtime.MemoryGovernorTest | 4 | 0 | 0 |
| runtime.PayloadLedgerTest | 5 | 0 | 0 |
| runtime.PreviewTextTest | 9 | 0 | 0 |
| runtime.SelectionTest | 7 | 0 | 0 |
| runtime.StateOwnerTest | 5 | 0 | 0 |
| runtime.TopicIndexTest | 7 | 0 | 0 |
| runtime.UiBridgeMemoryTest | 1 | 0 | 0 |
| runtime.UiBridgeTest | 12 | 0 | 0 |
| tls.TlsMaterialLoaderTest | 11 | 0 | 0 |
| ui.AppWindowTest | 2 | 0 | 0 |
| ui.connection.ConnectionBarUiTest | 1 | 0 | 0 |
| ui.inspect.InspectPaneUiTest | 10 | 0 | 0 |
| ui.inspect.JsonRowHighlighterTest | 1 | 0 | 0 |
| ui.profiles.ProfilesDialogStateTest | 5 | 0 | 0 |
| ui.profiles.ProfilesDialogUiTest | 2 | 0 | 0 |
| ui.publish.PublishPaneUiTest | 8 | 0 | 0 |
| ui.publish.PublisherControllerTest | 7 | 0 | 0 |
| ui.status.StatusStripUiTest | 5 | 0 | 0 |
| ui.subscriptions.SubscriptionStripUiTest | 1 | 0 | 0 |
| ui.tree.AgeFormatTest | 2 | 0 | 0 |
| ui.tree.TreePaneUiTest | 6 | 0 | 0 |

What the broker round trips (`PublishRoundTripIT`) establish:

- **Properties.** User properties keep their order and duplicate names. Content type, response topic and correlation data (including non-UTF-8 bytes) arrive byte-exact. A retained message with no expiry is kept; expiry 0 expires it immediately.
- **D13, Payload Format Indicator.** Omitted, 0 and 1 arrive distinctly: absent, UNSPECIFIED and UTF_8. The editor keeps its three choices.
- **Retained clear.**
  - An empty retained publish on `t` clears `t` only; a fresh subscription to `t/child` still receives its retained value.
  - An empty publish without retain keeps the retained value.
  - The empty retained clear also works on MQTT 3.1.1.
- **Large payloads.** 25 MB JSON and 25 MB text are published and received byte-exact (SHA-256 equal).
- **Broker capabilities.** With retain unavailable or maximum QoS 1, the CONNACK capabilities produce validator messages before anything is dispatched.
- **D14, outcome text.** HiveMQ client 1.4.1 completes a QoS 2 publish at PUBREC, so the outcome reads "PUBREC Success (0x00)". A broker with no matching subscriber answers "No matching subscribers (0x10)", and that text is shown as is.

## Steps 2–3: manual checks (open, for the user)

Never automated here: the GUI is not launched or driven by the agent.

- [ ] Linux, real environment: inspect the latest message and the history; pin an entry while traffic flows; copy it to the publisher, edit it and send it; prepare a retained clear on a scratch topic, send it, and confirm with a fresh subscription that the child retained value remains. Add screenshots.
- [ ] Windows: the same steps. (`ProcessMemoryTest` (D11) passed on Windows 2026-11-07; its Linux-only `VmRSS` case is skipped there.)
- [ ] 25 MB JSON and 25 MB text from a helper while baseline traffic runs: raw and formatted views, Find, copy to the publisher, send unmodified. Record the responsiveness observations and the resident memory shown in the status strip.
- [ ] Task 7's `./gradlew run` check of the inspect pane.
