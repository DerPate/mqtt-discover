# Slice 2 evidence: topic tree

Date: 2026-11-03 · Commits ebb6ff6..HEAD on `slice-2-topic-tree`.

## Step 1: automated suite

`./gradlew test integrationTest`: **131 tests, 0 failures, 0 errors** (121 unit/UI, 10 integration against `hivemq/hivemq-ce:2026.5` with mTLS client auth REQUIRED).

| Suite | Tests | Failures | Errors |
|---|---|---|---|
| core.PayloadTest | 3 | 0 | 0 |
| core.TopicNamesTest | 4 | 0 | 0 |
| diag.ProcessMemoryTest | 2 | 0 | 0 |
| mqtt.ConnectionManagerTest | 17 | 0 | 0 |
| mqtt.SubscriptionManagerTest | 8 | 0 | 0 |
| profiles.ConfigLocationTest | 1 | 0 | 0 |
| profiles.ProfileStoreTest | 4 | 0 | 0 |
| profiles.ProfileValidatorTest | 11 | 0 | 0 |
| runtime.IngressQueueTest | 6 | 0 | 0 |
| runtime.PreviewTextTest | 8 | 0 | 0 |
| runtime.StateOwnerTest | 5 | 0 | 0 |
| runtime.TopicIndexTest | 7 | 0 | 0 |
| runtime.UiBridgeMemoryTest | 1 | 0 | 0 |
| runtime.UiBridgeTest | 11 | 0 | 0 |
| tls.TlsMaterialLoaderTest | 11 | 0 | 0 |
| ui.AppWindowTest | 2 | 0 | 0 |
| ui.connection.ConnectionBarUiTest | 1 | 0 | 0 |
| ui.profiles.ProfilesDialogStateTest | 5 | 0 | 0 |
| ui.profiles.ProfilesDialogUiTest | 2 | 0 | 0 |
| ui.status.StatusStripUiTest | 4 | 0 | 0 |
| ui.subscriptions.SubscriptionStripUiTest | 1 | 0 | 0 |
| ui.tree.AgeFormatTest | 2 | 0 | 0 |
| ui.tree.TreePaneUiTest | 5 | 0 | 0 |
| AppGraphIT | 1 | 0 | 0 |
| TreeIT | 1 | 0 | 0 |
| mqtt.HiveMqConnectionIT | 8 | 0 | 0 |

## Step 2: TreeIT (sustained traffic)

`TreeIT` runs on the app's real wiring (`AppGraph`: HiveMQ callback → ingress queue → state-owner thread → UI bridge). A helper client publishes 10,000 QoS 1 messages over 250 topics, paced at 500 msg/s for 20 s.

| Measurement | Gate | Result |
|---|---|---|
| Messages in the final revision | = published (10,000) | 10,000 |
| Topics in the final revision | 250 | 250 |
| Ingress loss | 0 | 0 |
| Longest gap between revisions during traffic | ≤ 300 ms | 251 ms (81 revisions) |
| Callback → processed, p95 | – | 1 ms (max 6.7 ms) |
| Processed → handoff, p95 | – | 251 ms (the 250 ms tick) |
| Callback → handoff, sum of p95s | < 1,000 ms | 252 ms |

The first build after a burst of 20,000 new top-level topics (fresh sort, JIT warmed on another namespace) stays under the 50 ms budget (`UiBridgeTest`).

## Step 3: real environment (open, for the user)

Not automated: GUI automation on this machine is off-limits (user decision, slice 1). To do:

- Run `./gradlew run` against the internal environment.
- During traffic, expand and collapse deep branches.
- Record a screen capture showing the 250 ms updates (flush dot in the status strip) and correct counts on collapsed parents.
- Check "Memory … of 4.00 GB" on Windows. Done 2026-11-07: the packaged app showed "Memory 438.7 MB of 4.00 GB" right after start (OSHI working set), and `ProcessMemoryTest` passes on Windows.
