package app.mqttdiscover.ui.profiles

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.profiles.ImportRead
import app.mqttdiscover.profiles.ProfileTransfer
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.tls.TlsMaterialLoader
import app.mqttdiscover.ui.theme.AppTheme
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.exists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ProfileImportDialogUiTest {
    @TempDir
    lateinit var dir: Path

    private val prod = sampleProfile(id = "1", name = "prod-eu")
    private val staging = sampleProfile(id = "2", name = "staging")

    @Test
    fun `export writes the chosen profiles`() = runComposeUiTest {
        val out = dir.resolve("out.json")
        val state = ProfilesDialogState(listOf(prod, staging), "1", TlsMaterialLoader())
        setContent {
            AppTheme {
                Box(Modifier.size(1_000.dp, 900.dp)) {
                    ProfilesDialogContent(state, Path("/p.json"), { null }, {}, {}, chooseImport = { null }, chooseExport = { out })
                }
            }
        }
        onNodeWithText("Export…").performClick()
        onNodeWithText(
            "Includes connection settings, usernames, Will payloads, subscription defaults and local certificate paths.",
        ).assertExists()
        onNodeWithText("MQTT Discover JSON · format version 1").assertExists()
        onNodeWithText("Save to file…").performClick()
        waitUntil(timeoutMillis = 5_000) { out.exists() }
        assertEquals(listOf(prod), assertIs<ImportRead.Ok>(ProfileTransfer.read(out)).profiles)
    }

    @Test
    fun `import previews each profile, applies the choices to the working copy and does not save`() = runComposeUiTest {
        val file = dir.resolve("in.json")
        val importedProd = prod.copy(host = "prod-v2.example.test")
        val west = sampleProfile(id = "3", name = "plant-west").copy(host = "west.example.test")
        ProfileTransfer.write(file, listOf(importedProd, west))
        val state = ProfilesDialogState(listOf(prod, staging), "1", TlsMaterialLoader())
        var saved = 0
        setContent {
            AppTheme {
                Box(Modifier.size(1_000.dp, 900.dp)) {
                    ProfilesDialogContent(state, Path("/p.json"), {
                        null
                    }, {}, { saved++ }, chooseImport = { file }, chooseExport = { null })
                }
            }
        }
        onNodeWithText("Import…").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Preview profile import")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("in.json · format version 1").assertExists()
        onNodeWithText("prod-v2.example.test · Existing profile ID").assertExists()
        onNodeWithText("west.example.test · New profile").assertExists()
        onNodeWithText("Certificate and key paths refer to local files. Verify those files before connecting.").assertExists()
        onNodeWithText("Changes apply on Save. Connections continue with their current settings.").assertExists()
        onNodeWithText("Replace existing").performClick()
        onNodeWithText("Apply").performClick()
        waitForIdle()
        assertEquals(listOf(importedProd, staging, west), state.profiles)
        assertEquals(0, saved)
        assertTrue(onAllNodes(hasText("Preview profile import")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `opened to import, the dialog asks for the file once and shows the preview`() = runComposeUiTest {
        val file = dir.resolve("in.json")
        ProfileTransfer.write(file, listOf(prod))
        val state = ProfilesDialogState(emptyList(), null, TlsMaterialLoader())
        var asked = 0
        setContent {
            AppTheme {
                Box(Modifier.size(1_000.dp, 900.dp)) {
                    ProfilesDialogContent(state, Path("/p.json"), { null }, {}, {}, chooseImport = {
                        asked++
                        file
                    }, chooseExport = { null }, startWithImport = true)
                }
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Preview profile import")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, asked)
    }

    @Test
    fun `cancelling the preview changes nothing`() = runComposeUiTest {
        val file = dir.resolve("in.json")
        ProfileTransfer.write(file, listOf(prod.copy(host = "other.example.test")))
        val state = ProfilesDialogState(listOf(prod, staging), "1", TlsMaterialLoader())
        val revision = state.revision
        setContent {
            AppTheme {
                Box(Modifier.size(1_000.dp, 900.dp)) {
                    ProfilesDialogContent(state, Path("/p.json"), { null }, {}, {}, chooseImport = { file }, chooseExport = { null })
                }
            }
        }
        onNodeWithText("Import…").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Preview profile import")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Replace existing").performClick()
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        assertEquals(listOf(prod, staging), state.profiles)
        assertEquals(revision, state.revision)
    }
}
