package app.mqttdiscover.ui.tree

import app.mqttdiscover.runtime.ScopeEntry
import app.mqttdiscover.runtime.rec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LatestCopyTest {
    private fun entry(topic: String, text: String?) = ScopeEntry(topic, rec(topic, text))

    private fun entry(topic: String, bytes: ByteArray) = ScopeEntry(topic, rec(topic, payload = bytes))

    @Test
    fun `two topics`() {
        val r = LatestCopy.format(listOf(entry("a/b", """{"v":1}"""), entry("c", "hi")))
        assertEquals("## a/b\n{\"v\":1}\n## c\nhi\n", r.text)
        assertEquals(2, r.copied)
        assertEquals(2, r.total)
    }

    @Test
    fun `empty payload is an empty line`() {
        assertEquals("## t\n\n", LatestCopy.format(listOf(entry("t", ""))).text)
    }

    @Test
    fun `not retained payload gets a placeholder`() {
        val e = ScopeEntry("t", rec("t", text = null, size = 10))
        assertEquals("## t\n<payload not retained (memory limit)>\n", LatestCopy.format(listOf(e)).text)
    }

    @Test
    fun `binary payload gets a placeholder`() {
        val e = entry("t", byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0))
        assertEquals("## t\n<binary payload, 3 bytes, not copied>\n", LatestCopy.format(listOf(e)).text)
    }

    @Test
    fun `large payload is copied whole`() {
        val big = "a".repeat(25_000_000)
        val r = LatestCopy.format(listOf(entry("big", big), entry("s", "x")))
        assertEquals(2, r.copied)
        assertTrue(r.text.startsWith("## big\n$big\n"))
    }

    @Test
    fun `cap stops before the entry that would cross it`() {
        val r = LatestCopy.format(listOf(entry("t1", "1234567"), entry("t2", "1234567"), entry("t3", "1234567")), capBytes = 30)
        assertEquals(2, r.copied)
        assertEquals(3, r.total)
        assertEquals("## t1\n1234567\n## t2\n1234567\n", r.text)
    }

    @Test
    fun notice() {
        assertEquals("Copied latest messages of 3 topics.", LatestCopy.notice(LatestCopyResult("", 3, 3)))
        assertEquals("Copied the latest message of 1 topic.", LatestCopy.notice(LatestCopyResult("", 1, 1)))
        assertEquals("Copied 2 of 3 topics; the clipboard limit is 64 MB.", LatestCopy.notice(LatestCopyResult("", 2, 3)))
    }
}
