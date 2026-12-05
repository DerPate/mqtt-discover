package app.mqttdiscover.publisher

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.ResourceKind
import app.mqttdiscover.workspace.WorkspaceId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class PublishRecallTest {
    private val limits = RuntimeLimits()
    private val budget = AppResourceBudget(limits)
    private val pool = RecallPool(budget)
    private val a = PublishRecall(pool, WorkspaceId("a"))
    private val b = PublishRecall(pool, WorkspaceId("b"))
    private var ids = 0L

    private fun draft(text: String = "x", topic: String = "t") = DraftFactory(
        limits,
    ).blank("p").copy(topic = topic, payload = DraftPayload.Text(text, PayloadEncoding.TEXT), qos = Qos.AT_LEAST_ONCE)

    private fun op(d: PublisherDraft, bytes: Int = d.payload.let { (it as? DraftPayload.Text)?.text?.length ?: 0 }) =
        PublishOperation(++ids, "p", "prod", Generation(1), d.topic, bytes, d.qos, d.retain, OperationStatus.Sending)

    @Test
    fun acceptedDraftIsImmutableAndRecallIsNeverSend() {
        val users = listOf(UserProperty("k", "2"), UserProperty("k", "1"), UserProperty("a", "0"))
        val sent = draft("on").copy(properties = DraftProperties(userProperties = users))
        val o = op(sent)
        a.recordAccepted(o, sent, limits.editLimitBytes)
        val entry = assertNotNull(a.get(o.id))
        assertSame(sent, entry.draft, "the accepted draft is an immutable value; later edits make new drafts")
        assertEquals(users, entry.draft!!.properties.userProperties)
        assertEquals("Sending 2 bytes to t on prod…", entry.outcome)

        a.updateOutcome(o.id, "PUBACK 0x87 Not authorized: the broker refused the message.")
        assertEquals("PUBACK 0x87 Not authorized: the broker refused the message.", a.get(o.id)!!.outcome)
        assertNull(b.get(o.id), "another workspace never sees it")
    }

    @Test
    fun `the 51st send evicts the oldest of that workspace only`() {
        val other = op(draft()).also { b.recordAccepted(it, draft(), limits.editLimitBytes) }
        val first = op(draft()).also { a.recordAccepted(it, draft(), limits.editLimitBytes) }
        repeat(50) {
            val d = draft()
            a.recordAccepted(op(d), d, limits.editLimitBytes)
        }
        assertNull(a.get(first.id))
        assertEquals(50, a.entries().size)
        assertNotNull(b.get(other.id))
        assertEquals(a.entries().first().id, ids, "newest first")
    }

    @Test
    fun `two hundred entries across workspaces evict the oldest overall`() {
        val workspaces = (1..5).map { PublishRecall(pool, WorkspaceId("w$it")) }
        val oldest = op(draft()).also { workspaces[0].recordAccepted(it, draft(), limits.editLimitBytes) }
        repeat(200) { i ->
            val d = draft()
            workspaces[i % 5].recordAccepted(op(d), d, limits.editLimitBytes)
        }
        assertNull(workspaces[0].get(oldest.id))
        assertEquals(200, workspaces.sumOf { it.entries().size })
    }

    @Test
    fun `content beyond 16 MiB is evicted across workspaces and accounted as storage`() {
        val big = "x".repeat(1_000_000) // about 2 MB of editor text each
        repeat(5) { a.recordAccepted(op(draft(big)), draft(big), limits.editLimitBytes) }
        repeat(5) { b.recordAccepted(op(draft(big)), draft(big), limits.editLimitBytes) }
        assertEquals(10, a.entries().size + b.entries().size, "metadata stays")
        val kept = (a.entries() + b.entries()).count { it.draft != null }
        assertEquals(8, kept)
        assertEquals(pool.contentBytes, budget.used(ResourceKind.STORAGE_BYTES))
        a.clear()
        b.clear()
        assertEquals(0L, budget.used(ResourceKind.STORAGE_BYTES))
    }

    @Test
    fun `a payload above the edit limit keeps its outcome but no content`() {
        val large = draft().copy(
            payload = DraftPayload.Original(Payload.takeOwnership(ByteArray(2_000_000)), OriginalReason.ABOVE_EDIT_LIMIT),
        )
        val o = op(large, 2_000_000)
        a.recordAccepted(o, large, limits.editLimitBytes)
        val entry = assertNotNull(a.get(o.id))
        assertNull(entry.draft)
        assertEquals(2_000_000, entry.bytes)
        assertEquals(0L, budget.used(ResourceKind.STORAGE_BYTES))
    }
}
