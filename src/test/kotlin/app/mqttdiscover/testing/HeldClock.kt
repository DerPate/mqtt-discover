package app.mqttdiscover.testing

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Holds the test clock, for UI tests with heavy frames (the tour's dim layer and card). With the clock advancing on
 * its own, waiting for idle runs animations to their end; but the status strip's activity dot restarts its fade on
 * every UI bridge flush, which comes in real time (every 250 ms). On the slow CI agent the fade's frames took longer
 * than that, so the UI never went idle and the test hung until runComposeUiTest's 60 s timeout.
 */
@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.holdClock() {
    mainClock.autoAdvance = false
}

/** Moves a held clock past the tour's fades and reveal (200 ms each) and lets the UI settle. */
@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.settle() {
    mainClock.advanceTimeBy(SETTLE_MILLIS)
    waitForIdle()
}

private const val SETTLE_MILLIS = 600L

/** For the tour UI tests: on the slow CI agent one ran 30 s where it takes 5 s locally; 60 s, the default, is too close. */
val SLOW_UI_TEST_TIMEOUT: Duration = 150.seconds

/** Below [SLOW_UI_TEST_TIMEOUT], so a hang fails through JUnit's @Timeout and HangReport, with the stacks. */
const val SLOW_UI_JUNIT_TIMEOUT_SECONDS = 140L
