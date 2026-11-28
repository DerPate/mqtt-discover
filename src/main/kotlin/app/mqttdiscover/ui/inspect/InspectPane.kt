package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
                ToolButton("Clear retained message…", { actions.prepareRetainedClear(selection.path) })
                ToolButton("Export…", actions::export)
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
        MetadataGrid(shown, version, zone)
        HorizontalDivider(color = Tokens.line)
        Row(Modifier.weight(1f).fillMaxWidth()) {
            var mode by remember(selection.path) { mutableStateOf((view as? PayloadView.Ready)?.mode ?: ViewMode.FORMATTED) }
            HistoryColumn(
                selection,
                zone,
                HistoryActions(actions::pin, actions::followLatest, actions::setBase, actions::clearBase),
                markPrevious = mode == ViewMode.CHANGES,
            )
            VerticalDivider(color = Tokens.line)
            val current = if (view.selectionRevision ==
                selection.selectionRevision
            ) {
                view
            } else {
                PayloadView.Loading(selection.selectionRevision)
            }
            ViewerColumn(selection, shown, current, search, actions, zone, mode, compare) { mode = it }
        }
    }
}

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
    onMode: (ViewMode) -> Unit,
) {
    var query by remember(selection.path) { mutableStateOf("") }
    Column(Modifier.fillMaxHeight()) {
        if (selection.pinned) PinBanner(selection, shown, mode, zone, actions)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Segmented(mode) {
                onMode(it)
                actions.setMode(it)
            }
            if (mode == ViewMode.CHANGES) {
                ChangesToolbar(compare, zone, actions)
                return@Row
            }
            TextInput(query, {
                query = it
                actions.find(it)
            }, Modifier.width(130.dp), placeholder = "Find in payload", tag = "find")
            searchInfo(search, query)?.let {
                Text(it, color = Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            (view as? PayloadView.Ready)?.let { v ->
                val unit = if (v.gutter ==
                    GutterMode.BYTE_OFFSETS
                ) {
                    "${v.index.rowCount.grouped()} rows"
                } else {
                    "${v.index.lineCount.grouped()} ${plural(v.index.lineCount.toLong(), "line", "lines")}"
                }
                Text(
                    "${PreviewText.sizeLabel(shown.payloadSize.toLong())} · $unit",
                    color = Tokens.faint,
                    fontSize = Tokens.hintSize,
                    fontFamily = Tokens.uiFont,
                    maxLines = 1,
                )
            }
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
            is PayloadView.Empty -> Message("Empty payload (0 bytes).")
            is PayloadView.NotRetained -> Message("Payload not kept (over the size or memory limit).")
            is PayloadView.Loading, is PayloadView.None -> Box(Modifier.weight(1f))
        }
    }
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

@Composable
private fun Segmented(mode: ViewMode, onChange: (ViewMode) -> Unit) {
    val shape = RoundedCornerShape(4.dp)
    Row(Modifier.border(1.dp, Tokens.line, shape)) {
        for ((m, label) in listOf(ViewMode.RAW to "Raw", ViewMode.FORMATTED to "Formatted", ViewMode.CHANGES to "Changes")) {
            Text(
                label,
                color = Tokens.text,
                fontSize = Tokens.uiSize,
                fontFamily = Tokens.uiFont,
                modifier = Modifier.background(
                    if (m ==
                        mode
                    ) {
                        Tokens.accentSoft
                    } else {
                        Tokens.hover
                    },
                ).clickable(role = Role.Tab) { onChange(m) }.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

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
        ToolButton("Back to latest", actions::followLatest)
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

        is CompareView.Loading, is CompareView.None -> Box(Modifier.weight(1f))
    }
}

@Composable
private fun Message(text: String) = Message(androidx.compose.ui.text.AnnotatedString(text))

@Composable
private fun Message(text: androidx.compose.ui.text.AnnotatedString) {
    Text(text, color = Tokens.muted, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont, modifier = Modifier.padding(16.dp))
}
