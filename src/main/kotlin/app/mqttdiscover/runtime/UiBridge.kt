package app.mqttdiscover.runtime

import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.diag.LatencyRecorder
import app.mqttdiscover.diag.LatencyStage
import app.mqttdiscover.diag.ProcessMemory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Periodic, arrival-independent flush (§6): every [RuntimeLimits.flushIntervalMs] it builds a full [UiRevision] on the
 * state-owner thread. Only dirty nodes or rows whose expansion changed are rebuilt; other rows are reused as-is.
 */
class UiBridge(
    private val owner: StateOwner,
    private val limits: RuntimeLimits,
    private val latency: LatencyRecorder,
    private val clock: () -> Long = System::nanoTime,
    private val memory: () -> Long? = ProcessMemory::residentBytes,
) {
    private lateinit var scope: CoroutineScope
    private val filter = TopicFilter()
    private val _revisions = MutableStateFlow(UiRevision.EMPTY)
    val revisions: StateFlow<UiRevision> = _revisions.asStateFlow()

    // Owner thread only.
    private var revision = 0L
    private var lastProcessed = 0L
    private var rate = 0.0
    private var epoch = 0
    private var memorySampledAt: Long? = null
    private var residentBytes: Long? = null

    private class Handoff(val handoffNanos: Long, val oldestReceiveNanos: Long?)

    private val handoffs = ConcurrentHashMap<Long, Handoff>()

    @Volatile
    private var displayLagMs = 0L

    fun start(scope: CoroutineScope) {
        this.scope = scope
        scope.launch {
            while (isActive) {
                delay(limits.flushIntervalMs)
                tickNow()
            }
        }
    }

    /** Extra flush after a user action (expand/collapse/clear) so it shows without waiting for the next tick. */
    fun refresh() {
        scope.launch { tickNow() }
    }

    internal suspend fun tickNow() {
        // Published on the owner thread: builds are serialized there, so a stale revision can never land last.
        owner.withState { _revisions.value = build() }
    }

    fun reportDisplayed(revision: Long, displayedNanos: Long) {
        val h = handoffs.remove(revision) ?: return
        latency.record(LatencyStage.HANDOFF_TO_DISPLAY, displayedNanos - h.handoffNanos)
        h.oldestReceiveNanos?.let { displayLagMs = (displayedNanos - it) / 1_000_000 }
    }

    private fun StateAccess.build(): UiRevision {
        index.drainDirty().forEach { it.cachedRow = null }
        val window = index.takePendingWindow()
        val rows = ArrayList<RowSummary>()
        val filtered = filter.nodes(index, topicQuery)
        if (topicQuery.text.isEmpty()) {
            appendVisible(index.root, expanded, rows)
        } else {
            filtered.forEachIndexed { i, node ->
                val hasVisibleChildren = filtered.getOrNull(i + 1)?.parent === node
                rows += row(node, hasVisibleChildren, hasVisibleChildren)
            }
        }

        val handoff = clock()
        window?.let { latency.record(LatencyStage.PROCESSED_TO_HANDOFF, handoff - it.firstProcessedNanos) }
        if (workspaceEpoch != epoch) {
            epoch = workspaceEpoch
            rate = 0.0
            lastProcessed = 0
        }
        val processed = owner.processedCount
        rate = 0.6 * rate + 0.4 * ((processed - lastProcessed) * 1000.0 / limits.flushIntervalMs)
        lastProcessed = processed
        revision++
        handoffs[revision] = Handoff(handoff, window?.oldestReceiveNanos)
        handoffs.keys.removeIf { it < revision - KEPT_HANDOFFS }

        val sampledAt = memorySampledAt
        if (sampledAt == null || handoff - sampledAt >= MEMORY_SAMPLE_NANOS) {
            residentBytes = memory()
            memorySampledAt = handoff
        }
        val ingress = owner.ingressSnapshot()
        val status = StatusCounters(
            receivedPerSecond = rate,
            processed = processed,
            queuedCount = ingress.queuedCount,
            queuedBytes = ingress.queuedBytes,
            ingressLoss = ingress.droppedCount,
            payloadsRejected = ingress.payloadsRejected + governor.payloadsRejected,
            untrackedDeliveries = index.untrackedDeliveries,
            historyCount = history.count.toLong(),
            historyBytes = history.bytes,
            oldestHistoryAt = history.oldestAt,
            evicted = history.evicted,
            latestPayloadsDropped = governor.latestPayloadsDropped,
            residentBytes = residentBytes,
            countsIncompleteSince = ingress.lossSince,
            displayLagMs = displayLagMs,
        )
        return UiRevision(
            generation, revision, rows, index.exactTopicCount, index.root.messageCount, index.inventoryComplete,
            status, window?.oldestReceiveNanos, handoff, selectionSnapshot(),
            topicCapacityReached = index.lastRejection == TopicAdmission.STRUCTURE_LIMIT,
            topicQuery = topicQuery,
            matchCount = filter.matchCount,
        )
    }

    private fun appendVisible(node: TopicNode, expanded: Set<String>, out: MutableList<RowSummary>) {
        val children = node.sortedCache ?: node.children.values.sortedWith(SEGMENT_ORDER).also { node.sortedCache = it }
        for (c in children) {
            val isExpanded = c.path in expanded
            val hasChildren = c.children.isNotEmpty()
            out += row(c, isExpanded, hasChildren)
            if (isExpanded && hasChildren) appendVisible(c, expanded, out)
        }
    }

    private fun row(node: TopicNode, expanded: Boolean, hasChildren: Boolean): RowSummary =
        node.cachedRow?.takeIf { it.expanded == expanded && it.hasChildren == hasChildren }
            ?: RowSummary(
                node.path, node.segment, node.depth, hasChildren, expanded, node.descendantTopicCount, node.messageCount,
                node.lastActivityNanos, PreviewText.of(node.latest, limits),
            ).also { node.cachedRow = it }

    companion object {
        private const val KEPT_HANDOFFS = 16
        private const val MEMORY_SAMPLE_NANOS = 1_000_000_000L

        /** Case-insensitive, with digit runs compared as numbers ("truck-2" before "truck-10"); exact string breaks ties. */
        val SEGMENT_ORDER: Comparator<TopicNode> = Comparator { a, b -> compareSegments(a.segment, b.segment) }

        fun compareSegments(a: String, b: String): Int {
            var i = 0
            var j = 0
            while (i < a.length && j < b.length) {
                val ca = a[i]
                val cb = b[j]
                if (ca.isDigit() && cb.isDigit()) {
                    val ei = runEnd(a, i)
                    val ej = runEnd(b, j)
                    val na = a.substring(i, ei).trimStart('0')
                    val nb = b.substring(j, ej).trimStart('0')
                    val c = if (na.length != nb.length) na.length - nb.length else na.compareTo(nb)
                    if (c != 0) return c
                    i = ei
                    j = ej
                } else {
                    val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                    if (c != 0) return c
                    i++
                    j++
                }
            }
            val rest = (a.length - i) - (b.length - j)
            return if (rest != 0) rest else a.compareTo(b)
        }

        private fun runEnd(s: String, from: Int): Int {
            var k = from
            while (k < s.length && s[k].isDigit()) k++
            return k
        }
    }
}
