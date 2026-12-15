package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mqttdiscover.compare.CompareAgainst
import app.mqttdiscover.compare.CompareView
import app.mqttdiscover.compare.DiffText
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.PropertyRetention
import app.mqttdiscover.core.grouped
import app.mqttdiscover.payload.GutterMode
import app.mqttdiscover.payload.NoticeKind
import app.mqttdiscover.payload.PayloadView
import app.mqttdiscover.payload.SearchState
import app.mqttdiscover.payload.ViewMode
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.runtime.SelectionSnapshot
import app.mqttdiscover.ui.LocalAppContentHeight
import app.mqttdiscover.ui.Rail
import app.mqttdiscover.ui.TextInput
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens
import java.time.ZoneId

/** The Changes view and its comparison base (D33). */
interface ChangesActions {
    fun setBase(id: Long)
    fun clearBase()
    fun copyDiff()
}

interface InspectActions : ChangesActions {
    fun copyTopic()
    fun copyToPublisher(r: MessageRecord)
    fun prepareRetainedClear(topic: String)
    fun pin(id: Long)
    fun followLatest()
    fun setMode(m: ViewMode)
    fun find(q: String)
    fun copyAll()
    fun saveOriginal(r: MessageRecord) {}
    fun export()
}

/** Inspect tab (spec §5, §14): header actions, metadata grid, history column and the payload viewer. */
@Composable
fun InspectPane(
    selection: SelectionSnapshot?,
    view: PayloadView,
    search: SearchState,
    version: MqttVersion,
    connected: Boolean,
    actions: InspectActions,
    zone: ZoneId = ZoneId.systemDefault(),
    compare: CompareView = CompareView.None(0),
    /** The payload view, owned by the caller so it survives leaving Inspect (Publish tab) and coming back. */
    mode: ViewMode = ViewMode.FORMATTED,
    query: String = "",
    /** The user's history fold choice for this workspace; null folds automatically below 560 dp (D44). */
    historyFolded: Boolean? = null,
    onHistoryFold: (Boolean) -> Unit = {},
    /** The user's metadata choice for this workspace; null starts as one line on a short window (D44). */
    metadataOpen: Boolean? = null,
    onMetadataOpen: (Boolean) -> Unit = {},
) {
    if (selection == null) {
        Message(
            if (connected) {
                "Select a topic in the tree to inspect its latest message."
            } else {
                "Connect to an environment to start receiving messages."
            },
        )
        return
    }
    val shown = selection.shown
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < INSPECT_COMPACT_BELOW
        val historyHidden = historyFolded(historyFolded, maxWidth)
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SelectionContainer(Modifier.weight(1f)) {
                    Text(
                        selection.path,
                        color = Tokens.text,
                        fontFamily = Tokens.monoFont,
                        fontSize = Tokens.monoSize,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (shown != null) {
                    ToolButton("Copy topic", actions::copyTopic)
                    ToolButton(
                        "Copy to publisher",
                        { actions.copyToPublisher(shown) },
                        enabled = shown.payload != null && shown.propertyRetention != PropertyRetention.NOT_RETAINED,
                    )
                    if (compact) {
                        MoreMenu(
                            listOf(
                                MoreEntry("Clear retained message…") { actions.prepareRetainedClear(selection.path) },
                                MoreEntry("Export…", onClick = actions::export),
                                MoreEntry("Save original payload…", enabled = shown.payload != null) { actions.saveOriginal(shown) },
                            ),
                        )
                    } else {
                        ToolButton("Clear retained message…", { actions.prepareRetainedClear(selection.path) })
                        ToolButton("Export…", actions::export)
                    }
                }
            }
            HorizontalDivider(color = Tokens.line)
            if (shown == null) {
                Message(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontFamily = Tokens.monoFont)) { append(selection.path) }
                        append(
                            " has no message of its own. It groups ${selection.descendantTopics.grouped()} " +
                                "${plural(selection.descendantTopics.toLong(), "topic", "topics")} with ${selection.messages.grouped()} " +
                                "${plural(selection.messages, "message", "messages")}. Expand it and pick a topic.",
                        )
                    },
                )
                return@Column
            }
            if (metadataOpen(metadataOpen, LocalAppContentHeight.current)) {
                MetadataDetails(shown, version, zone, onLess = { onMetadataOpen(false) })
            } else {
                MetadataSummary(shown, version, zone, onDetails = { onMetadataOpen(true) })
            }
            HorizontalDivider(color = Tokens.line)
            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (historyHidden) {
                    Rail("History · ${selection.history.size}", "history:rail", "Show history", { onHistoryFold(false) }, Tokens.bg)
                } else {
                    HistoryColumn(
                        selection,
                        zone,
                        HistoryActions(actions::pin, actions::setBase, actions::clearBase),
                        markPrevious = mode == ViewMode.CHANGES,
                        compact = compact,
                        onFold = { onHistoryFold(true) },
                    )
                }
                VerticalDivider(color = Tokens.line)
                val current = if (view.selectionRevision ==
                    selection.selectionRevision
                ) {
                    view
                } else {
                    PayloadView.Loading(selection.selectionRevision)
                }
                ViewerColumn(selection, shown, current, search, actions, zone, mode, compare, query, saveInline = !compact)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ViewerColumn(
    selection: SelectionSnapshot,
    shown: MessageRecord,
    view: PayloadView,
    search: SearchState,
    actions: InspectActions,
    zone: ZoneId,
    mode: ViewMode,
    compare: CompareView,
    query: String,
    saveInline: Boolean,
) {
    Column(Modifier.fillMaxHeight()) {
        if (selection.pinned) PinBanner(selection, shown, mode, zone, actions)
        // Wraps in a narrow pane rather than cutting the size info (D44, mockup .vtool).
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            val binary = (view as? PayloadView.Bytes)?.binary == true
            Segmented(mode, binary, actions::setMode)
            if (mode == ViewMode.CHANGES) {
                ChangesToolbar(compare, zone, actions)
                return@FlowRow
            }
            // Search reads text; binary-pattern search is follow-up scope (design §3.5).
            if (view !is PayloadView.Bytes) {
                TextInput(query, actions::find, Modifier.width(130.dp), placeholder = "Find in payload", tag = "find")
                searchInfo(search, query)?.let {
                    Text(it, color = Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont, maxLines = 1)
                }
            }
            Spacer(Modifier.weight(1f))
            if (saveInline) ToolButton("Save original payload…", { actions.saveOriginal(shown) }, enabled = shown.payload != null)
            SizeInfo(view, shown)
            ToolButton("Copy all", actions::copyAll, enabled = view is PayloadView.Ready)
        }
        HorizontalDivider(color = Tokens.line)
        if (mode == ViewMode.CHANGES) {
            ChangesBody(compare)
            return@Column
        }
        (view as? PayloadView.Ready)?.notice?.let { n ->
            Text(
                n.text,
                color = if (n.kind ==
                    NoticeKind.WARN
                ) {
                    Tokens.warn
                } else {
                    Tokens.muted
                },
                fontSize = Tokens.uiSize,
                fontFamily = Tokens.uiFont,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            )
            HorizontalDivider(color = Tokens.line)
        }
        when (view) {
            is PayloadView.Ready -> PayloadViewer(view, search, query, Modifier.weight(1f))
            is PayloadView.Bytes -> EncodedPayloadViewer(view, Modifier.weight(1f))
            is PayloadView.Empty -> Message("Empty payload (0 bytes).")
            is PayloadView.NotRetained -> Message("Payload not kept (over the size or memory limit).")
            is PayloadView.Loading, is PayloadView.None -> Box(Modifier.weight(1f))
        }
    }
}

/** "25.0 MB · 1,562,493 rows" or "120 B · 3 lines" for whatever the viewer currently shows. */
@Composable
private fun SizeInfo(view: PayloadView, shown: MessageRecord) {
    val unit = when (view) {
        is PayloadView.Bytes -> "${view.rows.rowCount.grouped()} rows"

        is PayloadView.Ready -> if (view.gutter == GutterMode.BYTE_OFFSETS) {
            "${view.index.rowCount.grouped()} rows"
        } else {
            "${view.index.lineCount.grouped()} ${plural(view.index.lineCount.toLong(), "line", "lines")}"
        }

        else -> return
    }
    Text(
        "${PreviewText.sizeLabel(shown.payloadSize.toLong())} · $unit",
        color = Tokens.faint,
        fontSize = Tokens.hintSize,
        fontFamily = Tokens.uiFont,
        maxLines = 1,
    )
}

private fun searchInfo(search: SearchState, query: String): String? {
    if (query.isEmpty()) return null
    return when (search) {
        SearchState.Idle -> null

        SearchState.Running -> "Searching in the background…"

        is SearchState.Done -> {
            val n = search.result.total
            when {
                n == 0 -> "No matches"
                search.result.truncated -> "${n.grouped()}+ matches"
                else -> "${n.grouped()} ${plural(n.toLong(), "match", "matches")}"
            }
        }
    }
}

/** Raw and Formatted would be lossy for a [binary] payload: they are disabled, and its Hex rows count as Hex. */
@Composable
private fun Segmented(mode: ViewMode, binary: Boolean, onChange: (ViewMode) -> Unit) {
    val shape = RoundedCornerShape(4.dp)
    val textView = mode == ViewMode.RAW || mode == ViewMode.FORMATTED
    val shown = if (binary && textView) ViewMode.HEX else mode
    Row(Modifier.border(1.dp, Tokens.line, shape)) {
        for ((m, label) in VIEW_MODES) {
            val enabled = !binary || (m != ViewMode.RAW && m != ViewMode.FORMATTED)
            Text(
                label,
                color = if (enabled) Tokens.text else Tokens.faint,
                fontSize = Tokens.uiSize,
                fontFamily = Tokens.uiFont,
                modifier = Modifier.background(if (m == shown) Tokens.accentSoft else Tokens.hover)
                    .clickable(enabled = enabled, role = Role.Tab) { onChange(m) }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

private val VIEW_MODES = listOf(
    ViewMode.RAW to "Raw",
    ViewMode.FORMATTED to "Formatted",
    ViewMode.HEX to "Hex",
    ViewMode.BASE64 to "Base64",
    ViewMode.CHANGES to "Changes",
)

/** "Pinned message from …" (or, with a base in the Changes view, "Comparing with base from …") and Back to latest. */
@Composable
private fun PinBanner(selection: SelectionSnapshot, shown: MessageRecord, mode: ViewMode, zone: ZoneId, actions: InspectActions) {
    val newer = selection.newerSincePinned.toLong()
    val base = selection.base
    val lead = if (mode == ViewMode.CHANGES && base != null) {
        "Comparing with base from ${base.receivedAt.clock(zone)}"
    } else {
        "Pinned message from ${shown.receivedAt.clock(zone)}"
    }
    val since = if (selection.pinnedStillInHistory) {
        "${newer.grouped()} ${plural(newer, "newer message", "newer messages")} since"
    } else {
        "no longer in history, kept while pinned"
    }
    Row(
        Modifier.fillMaxWidth().background(Tokens.pinnedBanner).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$lead · $since", color = Tokens.text, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont, modifier = Modifier.weight(1f))
        // The only way back to live messages (D40); amber so it belongs to the pinned banner.
        ToolButton("Back to latest", actions::followLatest, tint = Tokens.warn)
    }
    HorizontalDivider(color = Tokens.line)
}

/** Info line and Copy diff of the Changes view (design §5.1); replaces the find field and Copy all. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.ChangesToolbar(compare: CompareView, zone: ZoneId, actions: InspectActions) {
    Spacer(Modifier.weight(1f))
    if (compare is CompareView.Ready) {
        Text(changesInfo(compare, zone), color = Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont, maxLines = 1)
    }
    ToolButton("Copy diff", actions::copyDiff, enabled = compare is CompareView.Ready)
}

internal fun changesInfo(v: CompareView.Ready, zone: ZoneId): String {
    if (v.result.identical) return "The two messages are identical."
    val against = if (v.against == CompareAgainst.BASE) "vs base" else "vs previous"
    val n = v.result.changedLines.toLong()
    val json = if (v.formattedJson) " · JSON formatted" else ""
    return "$against · ${v.from.clock(zone)} → ${v.to.clock(zone)} · ${n.grouped()} ${plural(n, "line", "lines")} changed$json"
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.ChangesBody(compare: CompareView) {
    when (compare) {
        is CompareView.Ready -> {
            if (compare.result.truncated) {
                Text(
                    DiffText.truncatedLabel(compare.result),
                    color = Tokens.warn,
                    fontSize = Tokens.uiSize,
                    fontFamily = Tokens.uiFont,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                )
                HorizontalDivider(color = Tokens.line)
            }
            DiffViewer(compare, Modifier.weight(1f))
        }

        is CompareView.NoPredecessor -> Message("No earlier message in history to compare with.")

        is CompareView.SameAsBase -> Message("This is the base.")

        is CompareView.Declined -> Message("Comparison isn’t available: ${compare.reason}.")

        is CompareView.NeedsText -> Message("Changes requires UTF-8 text. View the original bytes in Hex or Base64.")

        is CompareView.Loading, is CompareView.None -> Box(Modifier.weight(1f))
    }
}

@Composable
private fun Message(text: String) = Message(androidx.compose.ui.text.AnnotatedString(text))

@Composable
private fun Message(text: androidx.compose.ui.text.AnnotatedString) {
    Text(text, color = Tokens.muted, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont, modifier = Modifier.padding(16.dp))
}
