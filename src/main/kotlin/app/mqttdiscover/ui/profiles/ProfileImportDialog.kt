package app.mqttdiscover.ui.profiles

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.mqttdiscover.profiles.ImportChoice
import app.mqttdiscover.profiles.ImportItem
import app.mqttdiscover.profiles.ImportRead
import app.mqttdiscover.profiles.MergePreview
import app.mqttdiscover.profiles.MergeResult
import app.mqttdiscover.profiles.ProfileMerge
import app.mqttdiscover.profiles.ProfileTransfer
import app.mqttdiscover.profiles.ProfileTransferException
import app.mqttdiscover.ui.Hint
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.publish.Check
import app.mqttdiscover.ui.theme.Tokens
import java.nio.file.Path

/**
 * Import preview and export selection of the profile dialog (design §3.8, mockup). An applied import changes only
 * the dialog's working copy; it is written with Save, and no connection changes.
 */
class ProfileTransferState(private val dialog: ProfilesDialogState) {
    var preview by mutableStateOf<MergePreview?>(null)
        private set
    var fileName by mutableStateOf("")
        private set
    var message by mutableStateOf<String?>(null)
        private set
    val choices = mutableStateMapOf<String, ImportChoice>()
    var exporting by mutableStateOf(false)
        private set
    val exportSelection = mutableStateMapOf<String, Boolean>()

    fun show(file: Path, read: ImportRead) {
        when (read) {
            is ImportRead.Failed -> dialog.error = read.message

            is ImportRead.Ok -> {
                fileName = file.fileName.toString()
                choices.clear()
                message = null
                preview = ProfileMerge.preview(dialog.profiles, read.profiles, dialog.revision)
            }
        }
    }

    fun apply() {
        val p = preview ?: return
        when (val r = ProfileMerge.apply(dialog.profiles, dialog.revision, p, choices.toMap())) {
            is MergeResult.Applied -> {
                dialog.replaceProfiles(r.profiles)
                preview = null
            }

            MergeResult.Stale -> {
                preview = ProfileMerge.preview(dialog.profiles, p.items.map { it.imported }, dialog.revision)
                choices.clear()
                message = "The profiles changed. Check the choices again."
            }

            is MergeResult.Invalid -> message = r.message
        }
    }

    fun cancel() {
        preview = null
        exporting = false
    }

    fun openExport() {
        exportSelection.clear()
        dialog.profiles.forEach { exportSelection[it.id] = it.id == dialog.selected.id }
        message = null
        exporting = true
    }

    /** Writes the selected profiles; true when done. */
    fun export(path: Path): Boolean = try {
        ProfileTransfer.write(path, dialog.profiles.filter { exportSelection[it.id] == true })
        exporting = false
        true
    } catch (e: ProfileTransferException) {
        message = e.message
        false
    }
}

@Composable
internal fun ImportPreviewContent(transfer: ProfileTransferState, preview: MergePreview) {
    TransferPane(
        title = "Preview profile import",
        note = "Changes apply on Save. Connections continue with their current settings.",
        action = "Apply",
        actionEnabled = true,
        transfer = transfer,
        onAction = transfer::apply,
    ) {
        Hint("${transfer.fileName} · format version ${ProfileTransfer.FORMAT_VERSION}")
        preview.items.forEach { ImportRow(it, transfer) }
        Hint("Certificate and key paths refer to local files. Verify those files before connecting.")
    }
}

@Composable
private fun ImportRow(item: ImportItem, transfer: ProfileTransferState) {
    val chosen = transfer.choices[item.key] ?: item.defaultChoice
    val options = if (item.existing != null) {
        listOf(ImportChoice.KEEP to "Keep existing", ImportChoice.REPLACE to "Replace existing", ImportChoice.COPY to "Import as copy")
    } else {
        listOf(ImportChoice.ADD to "Add profile", ImportChoice.KEEP to "Skip")
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(1f)) {
            Text(
                item.imported.name,
                color = Tokens.text,
                fontWeight = FontWeight.SemiBold,
                fontSize = Tokens.uiSize,
                fontFamily = Tokens.uiFont,
            )
            Hint("${item.imported.host} · ${if (item.existing != null) "Existing profile ID" else "New profile"}")
        }
        options.forEach { (choice, label) -> ToolButton(label, { transfer.choices[item.key] = choice }, primary = choice == chosen) }
    }
}

@Composable
internal fun ExportProfilesContent(transfer: ProfileTransferState, profiles: List<Pair<String, String>>, onSaveTo: () -> Unit) {
    TransferPane(
        title = "Export profiles",
        note = "MQTT Discover JSON · format version ${ProfileTransfer.FORMAT_VERSION}",
        action = "Save to file…",
        actionEnabled = transfer.exportSelection.values.any { it },
        transfer = transfer,
        onAction = onSaveTo,
    ) {
        Hint("Includes connection settings, usernames, Will payloads, subscription defaults and local certificate paths.")
        profiles.forEach { (id, name) -> Check(name, transfer.exportSelection[id] == true) { transfer.exportSelection[id] = it } }
    }
}

@Composable
private fun TransferPane(
    title: String,
    note: String,
    action: String,
    actionEnabled: Boolean,
    transfer: ProfileTransferState,
    onAction: () -> Unit,
    body: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(Tokens.panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, color = Tokens.text, fontWeight = FontWeight.SemiBold, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            body()
        }
        transfer.message?.let { Text(it, color = Tokens.err, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Hint(note)
            Spacer(Modifier.weight(1f))
            ToolButton("Cancel", transfer::cancel)
            ToolButton(action, onAction, primary = true, enabled = actionEnabled)
        }
    }
}
