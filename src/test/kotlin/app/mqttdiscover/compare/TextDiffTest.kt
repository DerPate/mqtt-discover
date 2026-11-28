package app.mqttdiscover.compare

import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.Payload
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TextDiffTest {
    private fun src(text: String): ByteSource = Payload.takeOwnership(text.encodeToByteArray())

    private fun src(bytes: ByteArray): ByteSource = Payload.takeOwnership(bytes)

    private fun lines(n: Int, change: Map<Int, String> = emptyMap()) = (1..n).joinToString("\n") { i -> change[i] ?: "  \"k$i\": $i," }

    private fun rows(left: String, right: String, limits: DiffLimits = DiffLimits()): DiffResult.Rows =
        assertIs<DiffResult.Rows>(TextDiff.compare(src(left), src(right), limits) { true })

    @Test
    fun `identical inputs are identical with no changed lines`() {
        val r = rows(lines(10), lines(10))
        assertTrue(r.identical)
        assertEquals(0, r.changedLines)
        assertTrue(r.rows.all { it.kind == DiffKind.SAME || it.kind == DiffKind.GAP })
        assertTrue(r.rows.count { it.kind == DiffKind.GAP } <= 1)
    }

    @Test
    fun `one changed value gives one REMOVED then one ADDED row`() {
        val r = rows(lines(22), lines(22, mapOf(4 to "  \"k4\": 40,")))
        assertEquals(
            listOf(
                DiffKind.SAME, DiffKind.SAME, DiffKind.SAME, DiffKind.REMOVED, DiffKind.ADDED,
                DiffKind.SAME, DiffKind.SAME, DiffKind.SAME, DiffKind.GAP,
            ),
            r.rows.map { it.kind },
        )
        val removed = r.rows[3]
        val added = r.rows[4]
        assertEquals(4, removed.leftLine)
        assertEquals(null, removed.rightLine)
        assertEquals("  \"k4\": 4,", removed.text)
        assertEquals(4, added.rightLine)
        assertEquals("  \"k4\": 40,", added.text)
        assertEquals(15, r.rows.last().gapLines)
        assertEquals(1, r.changedLines)
        assertEquals(false, r.identical)
    }

    @Test
    fun `context is three lines and gaps collapse the rest`() {
        val r = rows(lines(22), lines(22, mapOf(4 to "x", 21 to "y")))
        val gaps = r.rows.filter { it.kind == DiffKind.GAP }
        assertEquals(1, gaps.size)
        // Lines 8..17 are more than three lines away from both changes.
        assertEquals(10, gaps.single().gapLines)
        assertEquals(2, r.changedLines)
    }

    @Test
    fun `lines over budget are declined`() {
        val text = "a\n".repeat(50_001)
        assertEquals(
            DiffResult.Declined("each side is limited to 50,000 lines"),
            TextDiff.compare(src(text), src("a"), DiffLimits()) { true },
        )
    }

    @Test
    fun `bytes over budget are declined`() {
        val big = ByteArray(16_000_001) { 'a'.code.toByte() }
        assertEquals(
            DiffResult.Declined("each side is limited to 16.0 MB"),
            TextDiff.compare(src(big), src("a"), DiffLimits()) { true },
        )
    }

    @Test
    fun `two 25 MB inputs are declined quickly`() {
        val big = ByteArray(25 * 1024 * 1024) { 'a'.code.toByte() }
        val start = System.nanoTime()
        assertIs<DiffResult.Declined>(TextDiff.compare(src(big), src(big.copyOf()), DiffLimits()) { true })
        assertTrue(System.nanoTime() - start < 2_000_000_000L)
    }

    @Test
    fun `a long single line is declined`() {
        val line = ByteArray(2_000_000) { 'a'.code.toByte() }
        assertEquals(
            DiffResult.Declined("a single line is longer than 10,000 characters"),
            TextDiff.compare(src(line), src(line.copyOf()), DiffLimits()) { true },
        )
    }

    @Test
    fun `invalid UTF-8 is declined`() {
        assertEquals(
            DiffResult.Declined("the payload is not UTF-8 text"),
            TextDiff.compare(src(byteArrayOf(0xC3.toByte(), 0x28)), src("a"), DiffLimits()) { true },
        )
    }

    @Test
    fun `output over maxOutputRows is truncated`() {
        val changes = (1..50).associateWith { "changed $it" }
        val r = rows(lines(50), lines(50, changes), DiffLimits(maxOutputRows = 10))
        assertTrue(r.truncated)
        assertTrue(r.rows.size <= 10)
    }

    @Test
    fun `output over maxOutputBytes is truncated`() {
        val changes = (1..50).associateWith { "changed $it" }
        val r = rows(lines(50), lines(50, changes), DiffLimits(maxOutputBytes = 200))
        assertTrue(r.truncated)
        assertTrue(r.estimatedBytes <= 200)
    }

    @Test
    fun `cancellation before diffing returns Cancelled`() {
        assertEquals(DiffResult.Cancelled, TextDiff.compare(src("a"), src("b"), DiffLimits()) { false })
    }

    @Test
    fun `nested JSON with repeated closing lines keeps hunks readable`() {
        fun obj(middle: List<String>) = buildString {
            appendLine("{")
            for ((i, name) in listOf("a", "b", "c").withIndex()) {
                appendLine("  \"$name\": {")
                if (name == "b") middle.forEach { appendLine("    $it") }
                appendLine("    \"x\": 1")
                appendLine(if (i < 2) "  }," else "  }")
            }
            append("}")
        }
        val r = rows(obj(emptyList()), obj(listOf("\"w\": 0,")))
        assertEquals(1, r.rows.count { it.kind == DiffKind.ADDED })
        assertEquals(0, r.rows.count { it.kind == DiffKind.REMOVED })
        assertEquals("    \"w\": 0,", r.rows.single { it.kind == DiffKind.ADDED }.text)
    }

    @Test
    fun `windows line endings compare equal to unix ones`() {
        assertTrue(rows("a\r\nb", "a\nb").identical)
    }
}
