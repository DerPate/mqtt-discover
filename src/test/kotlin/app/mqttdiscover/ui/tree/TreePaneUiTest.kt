package app.mqttdiscover.ui.tree

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.Generation
import app.mqttdiscover.profiles.TreeColumn
import app.mqttdiscover.profiles.TreeLayout
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.runtime.RowSummary
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.runtime.TopicQuery
import app.mqttdiscover.runtime.UiRevision
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TreePaneUiTest {
    @Test
    fun `typing and clearing a topic search keep its text and result count distinct`() = runComposeUiTest {
        var query by mutableStateOf("")
        setContent {
            AppTheme {
                TreePane(
                    revision(collapsed).copy(topicQuery = TopicQuery(query, 1), matchCount = 0),
                    null,
                    0,
                    { _, _ -> },
                    {},
                    {},
                    {},
                    onQueryChange = { query = it },
                )
            }
        }
        onNodeWithTag("topic-search").performTextInput("NOT PRESENT")
        onNodeWithText("0 matches").assertExists()
        onNodeWithText("Clear search").performClick()
        assertEquals("", query)
    }

    private fun row(
        path: String,
        depth: Int,
        hasChildren: Boolean,
        expanded: Boolean = false,
        topics: Int = 0,
        preview: PreviewText = PreviewText.None,
        segment: String = path.substringAfterLast('/'),
    ) = RowSummary(path, segment, depth, hasChildren, expanded, topics, 3, 0, preview)

    private fun revision(rows: List<RowSummary>, complete: Boolean = true, topics: Int = 1_234, messages: Long = 56_789) =
        UiRevision(Generation(1), 1, rows, topics, messages, complete, StatusCounters.ZERO.copy(untrackedDeliveries = 42), null, 0)

    @Test
    fun `summary uses singular for one`() = runComposeUiTest {
        var counts by mutableStateOf(1 to 1L)
        setContent {
            AppTheme { TreePane(revision(collapsed, topics = counts.first, messages = counts.second), null, 0, { _, _ -> }, {}, {}, {}) }
        }
        onNodeWithText("1 topic · 1 message").assertExists()
        counts = 0 to 0L
        waitForIdle()
        onNodeWithText("0 topics · 0 messages").assertExists()
        counts = 2 to 2L
        waitForIdle()
        onNodeWithText("2 topics · 2 messages").assertExists()
    }

    private val collapsed = listOf(row("fleet", 1, true, topics = 2), row("plant", 1, false, preview = PreviewText.Text("{\"bar\":4.2}")))
    private val expanded = listOf(
        row("fleet", 1, true, expanded = true, topics = 2),
        row("fleet/truck-001", 2, false, preview = PreviewText.Text("online")),
        row("fleet/truck-002", 2, false, preview = PreviewText.Empty),
    )

    @Test
    fun `twisty toggles expansion without selecting, row click selects without expanding`() = runComposeUiTest {
        val toggles = mutableListOf<Pair<String, Boolean>>()
        val selects = mutableListOf<String>()
        setContent { AppTheme { TreePane(revision(collapsed), null, 0, { p, e -> toggles += p to e }, { selects += it }, {}, {}) } }
        onNodeWithTag("twisty:fleet").performClick()
        assertEquals(listOf("fleet" to true), toggles)
        assertEquals(emptyList(), selects)
        onNodeWithTag("row:plant").performClick()
        assertEquals(listOf("plant"), selects)
        assertEquals(1, toggles.size)
    }

    @Test
    fun `the whole indent and the full row height left of the name toggle a nested level`() = runComposeUiTest {
        val nested = listOf(
            row("plant", 1, true, expanded = true, topics = 1),
            row("plant/line1", 2, true, topics = 1),
        )
        val toggles = mutableListOf<Pair<String, Boolean>>()
        val selects = mutableListOf<String>()
        setContent {
            AppTheme {
                Box(Modifier.size(1_200.dp, 400.dp)) {
                    TreePane(revision(nested), null, 0, { p, e -> toggles += p to e }, {
                        selects +=
                            it
                    }, {}, {})
                }
            }
        }
        // Mouse, not touch: Compose widens touch targets to a minimum size but not mouse targets.
        // Row padding is 10 dp and a depth-2 row is indented by 14 dp before its 16 dp triangle.
        onNodeWithTag("row:plant/line1").performMouseInput { click(Offset(14.dp.toPx(), 1.dp.toPx())) } // in the indent, top edge
        // At the triangle, bottom edge.
        onNodeWithTag("row:plant/line1").performMouseInput { click(Offset(38.dp.toPx(), height - 1.dp.toPx())) }
        assertEquals(listOf("plant/line1" to true, "plant/line1" to true), toggles)
        assertEquals(emptyList(), selects)
    }

    @Test
    fun `the triangle is a solid shape large enough to see and hovering its target highlights it`() = runComposeUiTest {
        setContent { AppTheme { Box(Modifier.size(1_200.dp, 400.dp)) { TreePane(revision(collapsed), null, 0, { _, _ -> }, {}, {}, {}) } } }
        onNodeWithTag("twisty-glyph:fleet", useUnmergedTree = true).assertWidthIsAtLeast(8.dp).assertHeightIsAtLeast(8.dp)
        onNodeWithTag("twisty-hover:fleet", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithTag("twisty:fleet").performMouseInput { moveTo(center) }
        onNodeWithTag("twisty-hover:fleet", useUnmergedTree = true).assertExists()
        onNodeWithTag("twisty:fleet").performMouseInput { exit() }
        onNodeWithTag("twisty-hover:fleet", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `arrow keys move, right expands, left collapses or goes to parent`() = runComposeUiTest {
        var rows by mutableStateOf(collapsed)
        var selected by mutableStateOf<String?>("fleet")
        val toggles = mutableListOf<Pair<String, Boolean>>()
        setContent {
            AppTheme {
                Box(Modifier.size(900.dp, 400.dp)) {
                    TreePane(revision(rows), selected, 0, { p, e -> toggles += p to e }, { selected = it }, {}, {})
                }
            }
        }
        onNodeWithTag("row:fleet").performClick()
        onNodeWithTag("tree").performKeyInput { pressKey(Key.DirectionRight) }
        assertEquals(listOf("fleet" to true), toggles)
        rows = expanded
        waitForIdle()
        onNodeWithTag("tree").performKeyInput { pressKey(Key.DirectionRight) }
        assertEquals("fleet/truck-001", selected)
        onNodeWithTag("tree").performKeyInput { pressKey(Key.DirectionDown) }
        assertEquals("fleet/truck-002", selected)
        onNodeWithTag("tree").performKeyInput { pressKey(Key.DirectionLeft) }
        assertEquals("fleet", selected)
        onNodeWithTag("tree").performKeyInput { pressKey(Key.DirectionLeft) }
        assertEquals("fleet" to false, toggles.last())
        onNodeWithTag("tree").performKeyInput { pressKey(Key.DirectionUp) }
        assertEquals("fleet", selected)
    }

    @Test
    fun `structural row shows no preview and zero topics shows en dash`() = runComposeUiTest {
        setContent { AppTheme { TreePane(revision(expanded), null, 0, { _, _ -> }, {}, {}, {}) } }
        onNodeWithText("online").assertExists()
        onNodeWithText("0 bytes").assertExists()
        onNodeWithTag("topics:fleet/truck-001", useUnmergedTree = true).assertTextEqualsCompat("–")
        onNodeWithTag("topics:fleet", useUnmergedTree = true).assertTextEqualsCompat("2")
        onNodeWithTag("preview:fleet", useUnmergedTree = true).assertTextEqualsCompat("")
    }

    @Test
    fun `empty level is labelled and large or dropped payloads say so`() = runComposeUiTest {
        val rows = listOf(
            row("", 1, true, expanded = true, segment = ""),
            row("/a", 2, false, preview = PreviewText.Large("25.0 MB", "{\"frames\":[")),
            row("/b", 2, false, preview = PreviewText.NotRetained),
        )
        setContent { AppTheme { TreePane(revision(rows), null, 0, { _, _ -> }, {}, {}, {}) } }
        onNodeWithText("(empty level)").assertExists()
        onNodeWithText("25.0 MB", substring = true).assertExists()
        onNodeWithText("not kept", substring = true).assertExists()
    }

    @Test
    fun `header and footer copy`() = runComposeUiTest {
        var cleared = false
        var collapsedAll = false
        setContent {
            AppTheme {
                TreePane(revision(collapsed, complete = false), null, 0, { _, _ -> }, {}, { collapsedAll = true }, {
                    cleared =
                        true
                })
            }
        }
        onAllNodesWithText("Topics").assertCountEquals(2) // pane title and column header, as in the mockup
        listOf(
            "Topic",
            "Messages",
            "Last",
            "Payload on this exact topic",
            "1,234 topics · 56,789 messages",
            "Counts are received deliveries since the workspace started. Structural rows show no payload.",
            "Topic limit reached: 42 deliveries to new topics are not shown.",
        ).forEach { onNodeWithText(it).assertExists() }
        onNodeWithText("Collapse all").performClick()
        onNodeWithText("Clear workspace").performClick()
        assertEquals(true, collapsedAll)
        assertEquals(true, cleared)
    }

    @Test
    fun `structural capacity has its own marker`() = runComposeUiTest {
        setContent {
            AppTheme {
                TreePane(revision(collapsed, complete = false).copy(topicCapacityReached = true), null, 0, { _, _ -> }, {}, {}, {})
            }
        }
        onNodeWithText("Topic capacity reached: 42 deliveries to new topics are not shown.").assertExists()
        onNodeWithText("Topic limit reached: 42 deliveries to new topics are not shown.").assertDoesNotExist()
    }

    @Test
    fun `a narrow tree drops columns, names them and moves the summary next to the search`() = runComposeUiTest {
        setContent {
            AppTheme {
                Box(Modifier.size(400.dp, 500.dp)) {
                    TreePane(revision(collapsed), null, 0, { _, _ -> }, {}, {}, {}, onQueryChange = {})
                }
            }
        }
        onNodeWithTag("preview:plant").assertDoesNotExist()
        onNodeWithTag("topics:fleet").assertDoesNotExist()
        onNodeWithTag("messages:fleet").assertExists()
        onNodeWithText("Last").assertExists()
        onNodeWithText("Hidden: Payload · Topics").assertExists()
        onNodeWithText("Payload on this exact topic").assertDoesNotExist()
        onAllNodesWithText("1,234 topics · 56,789 messages").assertCountEquals(1)
        onNodeWithTag("tree-summary:search").assertExists()
    }

    @Test
    fun `a wide tree shows every column and no hidden line`() = runComposeUiTest {
        setContent {
            AppTheme {
                Box(Modifier.size(700.dp, 500.dp)) {
                    TreePane(revision(collapsed), null, 0, { _, _ -> }, {}, {}, {}, onQueryChange = {})
                }
            }
        }
        onNodeWithTag("preview:plant").assertExists()
        onNodeWithTag("topics:fleet").assertExists()
        onNodeWithText("Hidden:", substring = true).assertDoesNotExist()
        onNodeWithTag("tree-summary:search").assertDoesNotExist()
    }

    @Test
    fun `the fold button hides the tree`() = runComposeUiTest {
        var folded = 0
        setContent { AppTheme { TreePane(revision(collapsed), null, 0, { _, _ -> }, {}, {}, {}, onFold = { folded++ }) } }
        onNodeWithTag("tree:fold").performClick()
        assertEquals(1, folded)
    }

    private fun androidx.compose.ui.test.ComposeUiTest.assertWhole(text: String) {
        val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        onNodeWithText(text).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        val r = results.single()
        kotlin.test.assertTrue(r.size.width >= kotlin.math.floor(r.multiParagraph.intrinsics.maxIntrinsicWidth), "$text is cut")
    }

    @Test
    fun `in a narrow tree the search field keeps its width and the summary stays whole, also while searching`() {
        for (width in listOf(340, 400, 540)) {
            runComposeUiTest {
                setContent {
                    AppTheme {
                        Box(Modifier.size(width.dp, 500.dp)) {
                            TreePane(
                                revision(collapsed, topics = 123_456, messages = 98_765_432),
                                null,
                                0,
                                { _, _ -> },
                                {},
                                {},
                                {},
                                onQueryChange = {},
                            )
                        }
                    }
                }
                onNodeWithTag("topic-search").assertWidthIsAtLeast(160.dp)
                assertWhole("123,456 topics · 98,765,432 messages")
                onNodeWithTag("topic-search").performTextInput("fleet")
                onNodeWithTag("topic-search").assertWidthIsAtLeast(160.dp)
                assertWhole("123,456 topics · 98,765,432 messages")
                onNodeWithText("Clear search").assertExists()
            }
        }
    }

    @Test
    fun `the tree keeps the scroll position it is given`() = runComposeUiTest {
        val many = (1..80).map { row("t$it", 1, false) }
        val state = androidx.compose.foundation.lazy.LazyListState(firstVisibleItemIndex = 40)
        setContent {
            AppTheme {
                Box(Modifier.size(700.dp, 400.dp)) { TreePane(revision(many), null, 0, { _, _ -> }, {}, {}, {}, listState = state) }
            }
        }
        onNodeWithTag("row:t41").assertExists()
        onNodeWithTag("row:t1").assertDoesNotExist()
    }

    @Test
    fun `count columns widen for large counts instead of cutting them`() = runComposeUiTest {
        val big = RowSummary("fleet", "fleet", 1, true, false, 1_234_567, 123_456_789, 0, PreviewText.None)
        setContent {
            AppTheme {
                Box(Modifier.size(900.dp, 400.dp)) {
                    TreePane(revision(listOf(big), topics = 1_234_567, messages = 123_456_789), null, 0, { _, _ -> }, {}, {}, {})
                }
            }
        }
        for (tag in listOf("topics:fleet", "messages:fleet")) {
            val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            onNodeWithTag(tag).fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            val r = results.single()
            kotlin.test.assertFalse(
                r.hasVisualOverflow && r.size.width < kotlin.math.floor(r.multiParagraph.intrinsics.maxIntrinsicWidth),
                "$tag is cut",
            )
            kotlin.test.assertTrue(
                r.multiParagraph.width >= kotlin.math.floor(r.multiParagraph.intrinsics.maxIntrinsicWidth),
                "$tag is cut: ${r.multiParagraph.width}",
            )
        }
    }

    private var layout by mutableStateOf(TreeLayout())
    private var keep by mutableStateOf(false)

    private fun androidx.compose.ui.test.ComposeUiTest.columnsPane(width: Int = 530) = setContent {
        AppTheme {
            Box(Modifier.size(width.dp, 500.dp)) {
                TreePane(
                    revision(collapsed),
                    null,
                    0,
                    { _, _ -> },
                    {},
                    {},
                    {},
                    onQueryChange = {},
                    columns = TreeColumnsControl(layout, { layout = it }, keep, { keep = it }, "eu_prod"),
                )
            }
        }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.dragGrip(byDp: Int) = onNodeWithTag("columns:grip").performMouseInput {
        moveTo(center)
        press()
        moveBy(Offset(byDp.dp.toPx() / 2, 0f))
        moveBy(Offset(byDp.dp.toPx() / 2, 0f))
        release()
    }

    @Test
    fun `dragging the grip sets the Topic width and brings the preview back`() = runComposeUiTest {
        columnsPane()
        onNodeWithTag("preview:plant").assertDoesNotExist()
        dragGrip(-150)
        // Automatic at 530 dp: 510 - (58 + 76 + 58) - 3 × 10 = 288; the edge follows the pointer exactly.
        assertEquals(138, layout.topicWidthDp)
        onNodeWithTag("preview:plant").assertExists()
    }

    @Test
    fun `the grip shows a line at rest that thickens while hovered`() = runComposeUiTest {
        columnsPane()
        onNodeWithTag("columns:grip-line", useUnmergedTree = true).assertWidthIsEqualTo(1.dp).assertHeightIsAtLeast(12.dp)
        onNodeWithTag("columns:grip").assertWidthIsEqualTo(8.dp).performMouseInput { moveTo(center) }
        onNodeWithTag("columns:grip-line", useUnmergedTree = true).assertWidthIsEqualTo(2.dp)
    }

    @Test
    fun `dragging the grip with the right button leaves the width alone`() = runComposeUiTest {
        columnsPane()
        onNodeWithTag("columns:grip").performMouseInput {
            moveTo(center)
            press(MouseButton.Secondary)
            moveBy(Offset(-75.dp.toPx(), 0f))
            moveBy(Offset(-75.dp.toPx(), 0f))
            release(MouseButton.Secondary)
        }
        assertEquals(null, layout.topicWidthDp)
    }

    @Test
    fun `the grip stops at 100 dp`() = runComposeUiTest {
        columnsPane()
        dragGrip(-1_000)
        assertEquals(100, layout.topicWidthDp)
    }

    @Test
    fun `double-clicking the grip returns to automatic width`() = runComposeUiTest {
        layout = TreeLayout(topicWidthDp = 120)
        columnsPane()
        onNodeWithTag("columns:grip").performMouseInput { doubleClick() }
        assertEquals(null, layout.topicWidthDp)
    }

    @Test
    fun `unticking Last hides the column, names it, gives the preview its room and keeps the menu open`() = runComposeUiTest {
        columnsPane()
        onNodeWithTag("columns:button").performClick()
        onNodeWithTag("columns:box:LAST").performClick()
        assertEquals(setOf(TreeColumn.LAST), layout.off)
        onNodeWithText("Hidden: Last (off)").assertExists()
        onNodeWithTag("preview:plant").assertExists()
        onAllNodesWithText("Last").assertCountEquals(1) // the menu entry; the column header is gone
        onNodeWithTag("columns:menu").assertExists()
    }

    @Test
    fun `the hidden line opens the menu`() = runComposeUiTest {
        columnsPane()
        onNodeWithTag("columns:hidden").performClick()
        onNodeWithTag("columns:menu").assertExists()
    }

    @Test
    fun `ticking the last hidden column from the hidden-line menu keeps the menu open and it never reopens on its own`() =
        runComposeUiTest {
            layout = TreeLayout(off = setOf(TreeColumn.LAST))
            columnsPane(width = 700)
            onNodeWithTag("columns:hidden").performClick()
            onNodeWithTag("columns:box:LAST").performClick()
            onNodeWithText("Hidden:", substring = true).assertDoesNotExist()
            onNodeWithTag("columns:menu").assertExists()
            onNodeWithTag("row:fleet").performMouseInput { click(Offset(600.dp.toPx(), center.y)) }
            onNodeWithTag("columns:menu").assertDoesNotExist()
            layout = TreeLayout(off = setOf(TreeColumn.TOPICS))
            waitForIdle()
            onNodeWithTag("columns:menu").assertDoesNotExist()
        }

    @Test
    fun `a right-click on the column header opens the menu`() = runComposeUiTest {
        columnsPane()
        onNodeWithTag("columns:header").performMouseInput { rightClick(center) }
        onNodeWithTag("columns:menu").assertExists()
    }

    @Test
    fun `the width row names the Topic width and offers Automatic only for a set width`() = runComposeUiTest {
        columnsPane()
        onNodeWithTag("columns:button").performClick()
        onNodeWithText("Topic width: automatic").assertExists()
        onNodeWithText("· drag the line after Topic").assertExists()
        onNodeWithTag("columns:auto").assertDoesNotExist()
        layout = TreeLayout(topicWidthDp = 150)
        waitForIdle()
        onNodeWithText("Topic width: 150 dp").assertExists()
        onNodeWithTag("columns:auto").assertTextEquals("Automatic").performClick()
        assertEquals(null, layout.topicWidthDp)
        onNodeWithTag("columns:menu").assertDoesNotExist()
    }

    @Test
    fun `the keep hint names the profile`() = runComposeUiTest {
        columnsPane()
        onNodeWithTag("columns:button").performClick()
        onNodeWithText("Off: every start begins with all columns and automatic width.").assertExists()
        onNodeWithTag("columns:keep").performClick()
        assertTrue(keep)
        onNodeWithText("Columns and Topic width are saved with the profile eu_prod.").assertExists()
    }

    @Test
    fun `a control that can't keep shows no Keep box`() = runComposeUiTest {
        setContent {
            AppTheme {
                Box(Modifier.size(700.dp, 400.dp)) {
                    TreePane(
                        revision(collapsed), null, 0, { _, _ -> }, {}, {}, {}, onQueryChange = {},
                        columns = TreeColumnsControl(layout, { layout = it }, false, {}, "Tour sample", canKeep = false),
                        columnsMenuOpen = true,
                    )
                }
            }
        }
        onNodeWithTag("columns:menu").assertExists()
        onNodeWithTag("columns:keep").assertDoesNotExist()
        onNodeWithText("Off: every start", substring = true).assertDoesNotExist()
    }

    @Test
    fun `without a columns control there is no button and no grip`() = runComposeUiTest {
        setContent {
            AppTheme {
                Box(Modifier.size(700.dp, 400.dp)) { TreePane(revision(collapsed), null, 0, { _, _ -> }, {}, {}, {}, onQueryChange = {}) }
            }
        }
        onNodeWithTag("columns:button").assertDoesNotExist()
        onNodeWithTag("columns:grip").assertDoesNotExist()
    }
}

private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertTextEqualsCompat(expected: String) {
    val texts = fetchSemanticsNode().config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }
    assertEquals(expected, texts.joinToString("") { it.text })
}
