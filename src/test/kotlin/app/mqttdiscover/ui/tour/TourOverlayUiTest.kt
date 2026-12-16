package app.mqttdiscover.ui.tour

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TourOverlayUiTest {
    private val ends = mutableListOf<Pair<TourOrigin, TourEnd>>()
    private val tour = TourController { origin, end -> ends += origin to end }
    private var clicks = 0

    /** Eight targets in a 960×600 window: the four corners, the middle, a full-width strip at the bottom. */
    private val spots = mapOf(
        TourStop.WORKSPACES to Triple(0, 0, 200),
        TourStop.CONNECTION to Triple(760, 0, 200),
        TourStop.SUBSCRIPTIONS to Triple(0, 520, 200),
        TourStop.TREE to Triple(760, 520, 200),
        TourStop.COLUMNS to Triple(560, 300, 200),
        TourStop.INSPECT to Triple(380, 260, 200),
        TourStop.PUBLISH to Triple(380, 100, 200),
        TourStop.STATUS to Triple(0, 570, 960),
    )

    private fun androidx.compose.ui.test.ComposeUiTest.window() = setContent {
        AppTheme {
            Box(Modifier.size(960.dp, 600.dp)) {
                TourOverlay(tour) {
                    Box(Modifier.size(960.dp, 600.dp)) {
                        spots.forEach { (stop, s) ->
                            val (x, y, w) = s
                            Box(
                                Modifier.offset(x.dp, y.dp).size(w.dp, if (stop == TourStop.STATUS) 30.dp else 80.dp)
                                    .tourTarget(stop).clickable { clicks++ },
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `card shows the stop and moves with Next and Back`() = runComposeUiTest {
        window()
        runOnIdle { tour.start(TourOrigin.ABOUT) }
        onNodeWithText("Step 1 of 8").assertExists()
        onNodeWithText("Workspaces").assertExists()
        onNodeWithText("Back").assertIsNotEnabled()
        onNodeWithText("Next").performClick()
        onNodeWithText("Step 2 of 8").assertExists()
        onNodeWithText("Connection bar").assertExists()
        onNodeWithText("Back").performClick()
        onNodeWithText("Step 1 of 8").assertExists()
    }

    @Test
    fun `last stop shows Done, and Create a profile only from the welcome card`() = runComposeUiTest {
        window()
        runOnIdle {
            tour.start(TourOrigin.ABOUT)
            repeat(7) { tour.next() }
        }
        onNodeWithText("Done").assertExists()
        onNodeWithText("Create a profile").assertDoesNotExist()
        onNodeWithText("Skip tour").assertDoesNotExist()
        runOnIdle {
            tour.start(TourOrigin.WELCOME)
            repeat(7) { tour.next() }
        }
        onNodeWithText("Done").assertExists()
        onNodeWithText("Create a profile").performClick()
        runOnIdle { assertEquals(listOf(TourOrigin.WELCOME to TourEnd.CREATE_PROFILE), ends) }
        onNodeWithTag("tour-card").assertDoesNotExist()
    }

    @Test
    fun `Escape skips and arrow keys move`() = runComposeUiTest {
        window()
        runOnIdle { tour.start(TourOrigin.ABOUT) }
        waitForIdle()
        onNodeWithTag(TOUR_KEYS_TAG).performKeyInput { pressKey(Key.DirectionRight) }
        onNodeWithText("Step 2 of 8").assertExists()
        onNodeWithTag(TOUR_KEYS_TAG).performKeyInput { pressKey(Key.DirectionLeft) }
        onNodeWithText("Step 1 of 8").assertExists()
        onNodeWithTag(TOUR_KEYS_TAG).performKeyInput { pressKey(Key.Escape) }
        runOnIdle { assertEquals(listOf(TourOrigin.ABOUT to TourEnd.SKIPPED), ends) }
        onNodeWithTag("tour-card").assertDoesNotExist()
    }

    @Test
    fun `card stays inside a 960x600 window`() = runComposeUiTest {
        window()
        runOnIdle { tour.start(TourOrigin.WELCOME) }
        for (stop in TourStop.entries) {
            waitForIdle()
            onNodeWithText(stop.title).assertExists()
            val card = onNodeWithTag("tour-card").getUnclippedBoundsInRoot()
            assertTrue(card.left >= 0.dp && card.top >= 0.dp && card.right <= 960.dp && card.bottom <= 600.dp, "$stop: $card")
            runOnIdle { tour.next() }
        }
    }

    @Test
    fun `targets underneath do not receive clicks while the tour runs`() = runComposeUiTest {
        window()
        runOnIdle {
            tour.start(TourOrigin.ABOUT)
            tour.next()
            tour.next()
            tour.next()
            tour.next()
        }
        waitForIdle()
        onNodeWithTag("overlay").performClick()
        runOnIdle {
            assertEquals(0, clicks)
            assertTrue(tour.running, "a click on the dimmed window does not end the tour")
        }
    }
}
