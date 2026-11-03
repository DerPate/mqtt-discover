# Slice 1 evidence: profiles and connection

Date: 2026-11-03 · Commits f421913..HEAD on the working branch.

## Step 1: automated suite

`./gradlew test integrationTest`: **72 tests, 0 failures, 0 errors** (64 unit/UI, 8 integration against `hivemq/hivemq-ce:2026.5` with mTLS client auth REQUIRED).

| Suite | Tests | Failures | Errors |
|---|---|---|---|
| AppGraphIT | 1 | 0 | 0 |
| core.PayloadTest | 3 | 0 | 0 |
| core.TopicNamesTest | 4 | 0 | 0 |
| mqtt.ConnectionManagerTest | 13 | 0 | 0 |
| mqtt.HiveMqConnectionIT | 7 | 0 | 0 |
| mqtt.SubscriptionManagerTest | 8 | 0 | 0 |
| profiles.ConfigLocationTest | 1 | 0 | 0 |
| profiles.ProfileStoreTest | 4 | 0 | 0 |
| profiles.ProfileValidatorTest | 11 | 0 | 0 |
| tls.TlsMaterialLoaderTest | 10 | 0 | 0 |
| ui.AppWindowTest | 2 | 0 | 0 |
| ui.profiles.ProfilesDialogStateTest | 5 | 0 | 0 |
| ui.profiles.ProfilesDialogUiTest | 2 | 0 | 0 |
| ui.subscriptions.SubscriptionStripUiTest | 1 | 0 | 0 |

The integration suites cover:
- `HiveMqConnectionIT`: MQTT 5 over mTLS with PEM, including all publish properties; MQTT 3.1.1 over mTLS with PFX and retained messages; host name mismatch; untrusted broker; client certificate from a foreign CA; closed port within the 10 s timeout; granted QoS per filter.
- `AppGraphIT` replaces the manual `./gradlew run` walk-through (user decision). It runs on the app's real wiring: PFX password prompt → wrong password shown → Connected → profile filter active → added filter active → duplicate refused → message received with the current generation → disconnect resets the strip.

A single screenshot of the running app (Xvfb, before Connect) matched the agreed mockup layout. The add-filter field was then widened so its placeholder no longer wraps.

## Steps 2–4: manual checks (open, need the user)

| Step | Check | Result |
|---|---|---|
| 2 | Linux: connect to an internal HiveMQ environment with a PEM profile and with a password-protected PFX profile; screenshot of the connected bar and active subscriptions | _open_ |
| 3 | Windows `./gradlew run`: same as step 2, with certificate paths containing a space | _open_ |
| 4 | Restart: profiles restored, passwords asked again | _open_ |
