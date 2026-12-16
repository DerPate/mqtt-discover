package app.mqttdiscover.ui.tree

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.mqttdiscover.core.grouped
import app.mqttdiscover.profiles.TreeLayout
import app.mqttdiscover.runtime.RowSummary
import app.mqttdiscover.runtime.UiRevision
import app.mqttdiscover.ui.FoldButton
import app.mqttdiscover.ui.Hint
import app.mqttdiscover.ui.TextInput
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.Tooltip
import app.mqttdiscover.ui.theme.Tokens
import app.mqttdiscover.ui.tour.TourStop
import kotlinx.coroutines.launch
import java.awt.Cursor
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

/** "Export messages…" for a node without children, "Export subtree…" otherwise (D33). */
class TreeExportEntry(val label: String, val enabled: Boolean, val onClick: () -> Unit)

/**
 * Multi-select and context menu (D28). [hint] is the line under the entries, filled in by the caller after [onOpen];
 * [canClear] is false while disconnected or while a clear runs.
 */
class TreeMenu(
    val selection: TreeSelection,
    val canClear: Boolean,
    val onClearRetained: () -> Unit,
    val onCopyLatest: () -> Unit,
    val hint: String? = null,
    val onOpen: () -> Unit = {},
    val canCopy: Boolean = true,
    val export: TreeExportEntry? = null,
)

@Composable
fun TreePane(
    revision: UiRevision,
    selectedPath: String?,
    nowNanos: Long,
    onToggle: (String, Boolean) -> Unit,
    onSelect: (String) -> Unit,
    onCollapseAll: () -> Unit,
    onClear: () -> Unit,
    menu: TreeMenu? = null,
    onQueryChange: ((String) -> Unit)? = null,
    /** Folds the tree to its rail (D44); null shows no fold button. */
    onFold: (() -> Unit)? = null,
    /** Owned by the caller so folding the tree to its rail and back keeps the scroll position. */
    listState: LazyListState = rememberLazyListState(),
    /** Columns ▾, the Topic grip and the clickable hidden line (D47); null shows none of them. */
    columns: TreeColumnsControl? = null,
    /** The tour's columns stop shows the menu (D47); it doesn't take focus, so the tour keeps its keys. */
    columnsMenuOpen: Boolean = false,
) {
    var query by remember(revision.generation) { mutableStateOf(revision.topicQuery.text) }
    val filtering = query.isNotEmpty() || revision.topicQuery.text.isNotEmpty()
    var menuAt by remember { mutableStateOf<IntOffset?>(null) }
    var columnsMenu by remember { mutableStateOf<ColumnsAnchor?>(null) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val rows = revision.rows

    fun select(path: String) {
        menu?.selection?.click(path, ctrl = false, shift = false, visible = emptyList())
        onSelect(path)
        val i = rows.indexOfFirst { it.path == path }
        val visible = listState.layoutInfo.visibleItemsInfo
        if (i >= 0 &&
            (visible.isEmpty() || i < visible.first().index || i > visible.last().index)
        ) {
            scope.launch { listState.scrollToItem(i) }
        }
    }

    var columnsRegion by remember { mutableStateOf(Rect.Zero) }
    var menuBounds by remember { mutableStateOf<Rect?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        val counts = countWidths(revision.totalTopics, revision.totalMessages)
        val layout = columns?.layout ?: TreeLayout()
        val arranged = TreeColumns.layout(maxWidth, counts, layout)
        val visible = arranged.visible
        val paneWidth = maxWidth
        val columnsMenuAt: @Composable (ColumnsAnchor, IntOffset) -> Unit = { anchor, offset ->
            val open = if (columnsMenuOpen) (if (onQueryChange != null) ColumnsAnchor.BUTTON else ColumnsAnchor.HEADER) else columnsMenu
            if (columns != null && open == anchor) {
                ColumnsMenuPopup(columns, offset, focusable = !columnsMenuOpen, onBounds = { menuBounds = it }) {
                    if (!columnsMenuOpen) columnsMenu = null
                }
            }
        }
        val openColumns: ((ColumnsAnchor) -> Unit)? = columns?.let { { a: ColumnsAnchor -> columnsMenu = a } }
        // A narrow header has no room for the summary; it moves next to the search instead of being cut off (D44).
        val summaryInHeader = visible.preview || onQueryChange == null
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                onFold?.let { FoldButton("tree:fold", "Hide topic tree", it) }
                Text("Topics", color = Tokens.text, fontWeight = FontWeight.SemiBold, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
                if (summaryInHeader) Summary(revision, Modifier)
                Spacer(Modifier.weight(1f))
                ToolButton("Collapse all", onCollapseAll, enabled = !filtering)
                ToolButton("Clear workspace", {
                    query = ""
                    onClear()
                })
            }
            Column(Modifier.fillMaxWidth().onGloballyPositioned { columnsRegion = it.boundsInWindow() }) {
                if (onQueryChange != null) {
                    TopicSearch(query, revision, visible, showSummary = !summaryInHeader, openColumns, columnsMenuAt) {
                        query = it
                        onQueryChange(it)
                    }
                }
                if (!revision.inventoryComplete) {
                    val what = if (revision.topicCapacityReached) "Topic capacity reached" else "Topic limit reached"
                    Banner("$what: ${revision.status.untrackedDeliveries.grouped()} deliveries to new topics are not shown.")
                }
                revision.status.countsIncompleteSince?.let { since ->
                    val n = revision.status.ingressLoss
                    Banner(
                        "Counts incomplete since ${INCOMPLETE_TIME.format(since.atZone(ZoneId.systemDefault()))}: " +
                            "${n.grouped()} ${if (n == 1L) "message was" else "messages were"} dropped before processing.",
                    )
                }
                HorizontalDivider(color = Tokens.line)
                val onTopicWidth: ((Dp?) -> Unit)? = columns?.let { c ->
                    { width ->
                        val w = width?.coerceIn(TreeColumns.minTopicSet, TreeColumns.maxTopicWidth(paneWidth, counts, layout))
                        c.onLayoutChange(layout.copy(topicWidthDp = w?.value?.roundToInt()))
                    }
                }
                ColumnHeader(arranged, counts, openColumns, columnsMenuAt, onTopicWidth)
            }
            HorizontalDivider(color = Tokens.line)
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .onReleaseFirst { pointer = it },
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize()
                        .testTag("tree")
                        .focusRequester(focus)
                        .focusable()
                        .onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            if (menu?.onEscape(e.key) == true) return@onPreviewKeyEvent true
                            when (val a = TreeKeyboard.action(e.key, rows, selectedPath)) {
                                is TreeAction.Select -> select(a.path)
                                is TreeAction.Toggle -> if (!filtering) onToggle(a.path, a.expand)
                                null -> return@onPreviewKeyEvent false
                            }
                            true
                        },
                ) {
                    items(rows, key = { it.path }) { row ->
                        val selected = menu?.selection?.selected?.contains(row.path) ?: (row.path == selectedPath)
                        TreeRow(
                            row,
                            selected,
                            nowNanos,
                            onToggle,
                            canExpand = !filtering,
                            columns = visible,
                            counts = counts,
                            topicWidth = arranged.topicWidth,
                        ) { c ->
                            focus.requestFocus()
                            val anchor = if (menu ==
                                null
                            ) {
                                c.path.takeUnless { c.secondary }
                            } else {
                                menu.apply(c, rows) { menuAt = pointer.rounded() }
                            }
                            anchor?.let(onSelect)
                        }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                val at = menuAt
                if (menu != null && at != null) {
                    Popup(offset = at, onDismissRequest = { menuAt = null }, properties = PopupProperties(focusable = true)) {
                        ContextMenu(menu) { menuAt = null }
                    }
                }
            }
            HorizontalDivider(color = Tokens.line)
            Text(
                "Counts are received deliveries since the workspace started. Structural rows show no payload.",
                color = Tokens.faint,
                fontSize = Tokens.hintSize,
                fontFamily = Tokens.uiFont,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        // The tour's columns stop spotlights the search line, the column header and, while it shows, the menu (D47).
        val menu = menuBounds?.takeIf { columnsMenuOpen }
        TourSpot(
            TourStop.COLUMNS,
            menu?.let {
                Rect(
                    minOf(it.left, columnsRegion.left),
                    minOf(it.top, columnsRegion.top),
                    maxOf(it.right, columnsRegion.right),
                    maxOf(it.bottom, columnsRegion.bottom),
                )
            } ?: columnsRegion,
            origin,
        )
    }
}

@Composable
private fun Summary(revision: UiRevision, modifier: Modifier) {
    Text(
        "${revision.totalTopics.grouped()} ${if (revision.totalTopics == 1) "topic" else "topics"} · " +
            "${revision.totalMessages.grouped()} ${if (revision.totalMessages == 1L) "message" else "messages"}",
        color = Tokens.faint,
        fontSize = Tokens.uiSize,
        fontFamily = Tokens.uiFont,
        maxLines = 1,
        softWrap = false,
        modifier = modifier,
    )
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun TopicSearch(
    query: String,
    revision: UiRevision,
    columns: VisibleColumns,
    showSummary: Boolean,
    openColumns: ((ColumnsAnchor) -> Unit)?,
    columnsMenuAt: @Composable (ColumnsAnchor, IntOffset) -> Unit,
    onChange: (String) -> Unit,
) {
    val matches = if (query.isNotEmpty() && query == revision.topicQuery.text) {
        if (revision.matchCount == 1) "1 match" else "${revision.matchCount.grouped()} matches"
    } else {
        null
    }
    val narrow = showSummary || columns.hiddenLabel != null
    // The hidden-line menu hangs on the whole search block: ticking the last hidden column removes the line, and the
    // menu must stay open (D47).
    Anchored(ColumnsAnchor.HIDDEN, columnsMenuAt) {
        SearchBlock(query, matches, narrow, revision, columns, showSummary, openColumns, columnsMenuAt, onChange)
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun SearchBlock(
    query: String,
    matches: String?,
    narrow: Boolean,
    revision: UiRevision,
    columns: VisibleColumns,
    showSummary: Boolean,
    openColumns: ((ColumnsAnchor) -> Unit)?,
    columnsMenuAt: @Composable (ColumnsAnchor, IntOffset) -> Unit,
    onChange: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextInput(query, onChange, Modifier.weight(1f), placeholder = "Search observed topic paths", tag = "topic-search")
            if (!narrow) matches?.let { Hint(it) }
            if (query.isNotEmpty()) ToolButton("Clear search", { onChange("") })
            if (openColumns != null) {
                Anchored(ColumnsAnchor.BUTTON, columnsMenuAt) {
                    ToolButton("Columns ▾", { openColumns(ColumnsAnchor.BUTTON) }, Modifier.testTag("columns:button"))
                }
            }
        }
        // A narrow tree keeps the field usable: counts and the hidden columns go to a line of their own, wrapping, never cut (D44).
        if (narrow) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                matches?.let { Hint(it) }
                if (showSummary) Summary(revision, Modifier.testTag("tree-summary:search"))
                columns.hiddenLabel?.let { label ->
                    if (openColumns == null) {
                        Hint(label)
                    } else {
                        Text(
                            label,
                            color = Tokens.faint,
                            fontSize = Tokens.hintSize,
                            fontFamily = Tokens.uiFont,
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                .clickable(role = Role.Button) { openColumns(ColumnsAnchor.HIDDEN) }
                                .testTag("columns:hidden"),
                        )
                    }
                }
            }
        }
    }
}

/** Applies a row click to the selection; returns the anchor Inspect should show. Opens the menu on a right click. */
private fun TreeMenu.apply(c: RowClick, rows: List<RowSummary>, openMenu: () -> Unit): String? {
    if (c.secondary) {
        selection.rightClick(c.path)
        openMenu()
        onOpen()
    } else {
        selection.click(c.path, c.ctrl, c.shift, rows.map { it.path })
    }
    return selection.anchor
}

private fun TreeMenu.onEscape(key: Key): Boolean {
    if (key != Key.Escape) return false
    selection.reduceToAnchor()
    return true
}

private fun Offset.rounded() = IntOffset(x.roundToInt(), y.roundToInt())

/** Initial pass: the list box sees the pointer position before a row handles the release. */
@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.onReleaseFirst(block: (Offset) -> Unit) =
    onPointerEvent(PointerEventType.Release, PointerEventPass.Initial) { block(it.changes.first().position) }

@Composable
private fun ContextMenu(menu: TreeMenu, close: () -> Unit) {
    Column(
        Modifier.width(220.dp).background(Tokens.panel, RoundedCornerShape(5.dp))
            .border(1.dp, Tokens.line, RoundedCornerShape(5.dp)).padding(vertical = 4.dp),
    ) {
        MenuEntry("Clear retained…", "menu:clear", menu.canClear) {
            close()
            menu.onClearRetained()
        }
        MenuEntry("Copy latest message", "menu:copy", menu.canCopy) {
            close()
            menu.onCopyLatest()
        }
        menu.export?.let { e ->
            MenuEntry(e.label, "menu:export", e.enabled) {
                close()
                e.onClick()
            }
        }
        menu.hint?.let {
            HorizontalDivider(color = Tokens.line, modifier = Modifier.padding(top = 4.dp))
            Text(
                it,
                color = Tokens.faint,
                fontSize = Tokens.hintSize,
                fontFamily = Tokens.uiFont,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
internal fun MenuEntry(text: String, tag: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        text,
        color = if (enabled) Tokens.text else Tokens.faint,
        fontSize = Tokens.uiSize,
        fontFamily = Tokens.uiFont,
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(tag).padding(horizontal = 14.dp, vertical = 4.dp),
    )
}

private val INCOMPLETE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

@Composable
private fun Banner(text: String) {
    Text(
        text,
        color = Tokens.text,
        fontSize = Tokens.uiSize,
        fontFamily = Tokens.uiFont,
        modifier = Modifier.fillMaxWidth().background(Tokens.warn.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}
