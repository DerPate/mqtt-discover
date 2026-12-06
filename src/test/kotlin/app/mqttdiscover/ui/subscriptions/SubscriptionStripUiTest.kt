package app.mqttdiscover.ui.subscriptions

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.mqtt.SubscriptionState
import app.mqttdiscover.mqtt.SubscriptionStatus
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class SubscriptionStripUiTest {
    private val subs = listOf(
        SubscriptionState(SubscriptionSpec("plant/#", Qos.AT_LEAST_ONCE), SubscriptionStatus.Active(Qos.AT_LEAST_ONCE)),
        SubscriptionState(SubscriptionSpec("fleet/#", Qos.AT_MOST_ONCE), SubscriptionStatus.Failed("Not authorized (0x87)")),
    )

    @Test
    fun `strip shows failed filter reason and blocks duplicates`() = runComposeUiTest {
        val added = mutableListOf<SubscriptionSpec>()
        setContent {
            AppTheme {
                SubscriptionStrip(
                    subscriptions = subs,
                    onAdd = { spec -> if (spec.filter == "plant/#") "plant/# is already in the list." else null.also { added += spec } },
                    onRemove = {},
                )
            }
        }
        onNodeWithText("✓ active").assertExists()
        onNodeWithText("✕ Not authorized (0x87)").assertExists()
        onNodeWithTag("new-filter").performTextInput("plant/#")
        onNodeWithText("Subscribe").performClick()
        onNodeWithText("plant/# is already in the list.").assertExists()
        assertEquals(emptyList(), added)
        onNodeWithText("Hide").performClick()
        onNodeWithText("2 filters · 1 active · 1 failed").assertExists()
        onNodeWithText("Show").performClick()
        onNodeWithText("✓ active").assertExists()
        onNodeWithTag("new-filter").assertTextEquals("plant/#") // rejected input stays for correction
    }

    @Test
    fun `a filter whose removal failed reads as still subscribed with the reason`() = runComposeUiTest {
        val list = listOf(
            SubscriptionState(
                SubscriptionSpec("plant/#", Qos.AT_LEAST_ONCE),
                SubscriptionStatus.RemoveFailed(Qos.AT_LEAST_ONCE, "Not authorized (0x87)"),
            ),
        )
        setContent { AppTheme { SubscriptionStrip(subscriptions = list, onAdd = { null }, onRemove = {}) } }
        onNodeWithText("✕ still subscribed: Not authorized (0x87)").assertExists()
        onNodeWithText("Hide").performClick()
        onNodeWithText("1 filters · 0 active · 1 failed").assertExists()
    }
}
