package app.mqttdiscover.ui.about

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import app.mqttdiscover.ui.theme.AppTheme
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class AboutUiTest {
    private val info = AboutInfo(
        version = "1.2.0-rc.1",
        commit = "44ebf58a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e",
        commitDate = "2026-11-05",
        java = "25.0.1 · Eclipse Adoptium",
        os = "Linux 7.2.14 · amd64",
        hivemqClient = "1.4.1",
        configDirectory = Path("/home/u/.config/mqtt-discover"),
        logDirectory = Path("/home/u/.local/state/mqtt-discover"),
    )

    @Test
    fun `About shows build, runtime and folders and wires its actions`() = runComposeUiTest {
        var copied = 0
        var licenses = 0
        var closed = 0
        val opened = mutableListOf<Path>()
        setContent {
            AppTheme {
                AboutDialogContent(info, note = null, onCopy = {
                    copied++
                }, onOpenFolder = { opened.add(it) }, onShowLicenses = { licenses++ }, onClose = { closed++ })
            }
        }
        onNodeWithText("1.2.0-rc.1").assertIsDisplayed()
        onNodeWithText("44ebf58 · 2026-11-05").assertIsDisplayed()
        onNodeWithText("25.0.1 · Eclipse Adoptium").assertIsDisplayed()
        onNodeWithText("Bouncy Castle").assertIsDisplayed()
        onAllNodesWithText("Open folder")[1].performClick()
        onNodeWithText("All third-party licenses…").performClick()
        onNodeWithText("Copy").performClick()
        onNodeWithText("Close").performClick()
        assertEquals(listOf(info.logDirectory), opened)
        assertEquals(listOf(1, 1, 1), listOf(licenses, copied, closed))
    }

    @Test
    fun `Take the tour starts the tour`() = runComposeUiTest {
        var tours = 0
        setContent {
            AppTheme {
                AboutDialogContent(info, note = null, onCopy = {
                }, onOpenFolder = {}, onShowLicenses = {}, onClose = {}, onTakeTour = { tours++ })
            }
        }
        onNodeWithText("Take the tour").performClick()
        assertEquals(1, tours)
    }

    @Test
    fun `no tour link without a tour`() = runComposeUiTest {
        setContent { AppTheme { AboutDialogContent(info, note = null, onCopy = {}, onOpenFolder = {}, onShowLicenses = {}, onClose = {}) } }
        onNodeWithText("Take the tour").assertDoesNotExist()
    }

    @Test
    fun `About shows the note in place of the footer hint`() = runComposeUiTest {
        setContent {
            AppTheme {
                AboutDialogContent(info, note = "Build information copied.", onCopy = {
                }, onOpenFolder = {}, onShowLicenses = {}, onClose = {})
            }
        }
        onNodeWithText("Build information copied.").assertIsDisplayed()
    }

    @Test
    fun `the license window filters and counts`() = runComposeUiTest {
        val entries = listOf(
            LicenseEntry("com.hivemq:hivemq-mqtt-client", "1.4.1", "Apache-2.0"),
            LicenseEntry("org.bouncycastle:bcprov-jdk18on", "1.86", "Bouncy Castle Licence"),
            LicenseEntry("Font: Inter", "", "OFL-1.1"),
        )
        var closed = false
        setContent { AppTheme { LicensesContent(entries, onClose = { closed = true }) } }
        onNodeWithText("3 of 3").assertIsDisplayed()
        onNodeWithTag("licenses-filter").performTextInput("bouncy")
        onNodeWithText("1 of 3").assertIsDisplayed()
        onNodeWithText("org.bouncycastle:bcprov-jdk18on").assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("com.hivemq:hivemq-mqtt-client").fetchSemanticsNodes().size)
        onNodeWithText("Close").performClick()
        assertEquals(true, closed)
    }
}
