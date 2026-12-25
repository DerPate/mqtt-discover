package app.mqttdiscover

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.mqttdiscover.diag.Logging
import app.mqttdiscover.profiles.ConfigLocation
import app.mqttdiscover.profiles.WindowSettings
import app.mqttdiscover.ui.AppDocument
import app.mqttdiscover.ui.DisplayScale
import app.mqttdiscover.ui.WindowsTitleBar
import app.mqttdiscover.ui.applyMinimumSize
import app.mqttdiscover.ui.initialWindowSize
import app.mqttdiscover.ui.primaryScreenArea
import app.mqttdiscover.ui.theme.AppTheme
import app.mqttdiscover.ui.theme.Theme
import app.mqttdiscover.ui.theme.Tokens
import app.mqttdiscover.ui.workspace.WorkspaceHost
import app.mqttdiscover.ui.workspace.missingWorkspacesNotice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jboss.logging.Logger
import java.io.IOException

fun main() {
    Logging.configureProviders()
    val logDir = ConfigLocation.logDirectory()
    val logFile = Logging.init(logDir)
    DisplayScale.apply()
    try {
        if (ConfigLocation.migrateLegacyProfiles()) {
            LOG.infof(
                "Copied profiles of the former mqtt-explorer from %s",
                ConfigLocation.legacyProfilesFile(),
            )
        }
    } catch (e: IOException) {
        LOG.warnf("Could not copy profiles of the former mqtt-explorer from %s: %s", ConfigLocation.legacyProfilesFile(), e.message)
    }
    val graph = AppGraph(loggingWarning = if (logFile == null) Logging.warning(logDir) else null)
    graph.startReleaseUpdateCheck()
    val document = AppDocument(graph.settingsStore.load())
    Tokens.theme = Theme.byId(document.doc.theme)
    graph.profileNames = document.doc.profiles.associate { it.id to it.name }
    // Saved tabs come back disconnected; an older document opens its last active profile (D34).
    val startupNotice = missingWorkspacesNotice(graph.workspaces.restore(document.doc))
    graph.reportPath?.let { path ->
        // A load run ends the app with SIGTERM / taskkill, which skips the window close path.
        Runtime.getRuntime().addShutdownHook(Thread { graph.diagnostics.write(path) })
    }
    application {
        val saved = document.doc.window
        val windowState = rememberWindowState(
            position = WindowPosition(Alignment.Center),
            size = initialWindowSize(saved?.let { DpSize(it.width.dp, it.height.dp) }, primaryScreenArea()),
        )
        var treeFraction by remember { mutableFloatStateOf(saved?.treeWidthFraction ?: 0.56f) }
        val scope = rememberCoroutineScope()
        var closing by remember { mutableStateOf(false) }
        Window(
            onCloseRequest = {
                if (closing) return@Window
                closing = true
                if (document.writable) saveWindow(graph, document, windowState.size, treeFraction)
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { graph.shutdown() }
                    } finally {
                        exitApplication()
                    }
                }
            },
            title = "MQTT Discover",
            icon = remember { appIcon() },
            state = windowState,
        ) {
            LaunchedEffect(window, Tokens.theme) { WindowsTitleBar.apply(window) }
            LaunchedEffect(window) { window.applyMinimumSize() }
            AppTheme { WorkspaceHost(graph, document, treeFraction, { treeFraction = it }, startupNotice) }
        }
    }
}

private fun saveWindow(graph: AppGraph, document: AppDocument, size: DpSize, treeFraction: Float) {
    val window = WindowSettings(size.width.value.toInt(), size.height.value.toInt(), treeFraction)
    try {
        graph.settingsStore.save(document.doc.copy(window = window))
    } catch (_: IOException) {
        // Window size is a convenience; failing to store it must not block closing the app.
    }
}

/** Null keeps the platform default rather than failing startup over a missing icon. */
private fun appIcon(): BitmapPainter? = object {}.javaClass.getResourceAsStream("/icons/mqtt-discover.png")
    ?.use { BitmapPainter(it.readAllBytes().decodeToImageBitmap()) }

private val LOG: Logger = Logger.getLogger("app.mqttdiscover.Main")
