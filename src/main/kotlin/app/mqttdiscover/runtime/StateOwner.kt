package app.mqttdiscover.runtime

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.diag.LatencyRecorder
import app.mqttdiscover.diag.LatencyStage
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.WorkspacePressureCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext

interface StateAccess {
    val index: TopicIndex
    val history: HistoryStore
    val ledger: PayloadLedger
    val governor: MemoryGovernor

    fun selectionSnapshot(): SelectionSnapshot?
    val expanded: Set<String>
    val topicQuery: TopicQuery
    val generation: Generation

    /** Changes on every clear or environment reset, so readers know counters restarted. */
    val workspaceEpoch: Int
}

/**
 * A single named daemon thread for a [StateOwner]; the caller owns it and must [close][ExecutorCoroutineDispatcher.close]
 * it. Built exactly like `newSingleThreadContext` (a one-thread scheduled pool, so `delay` stays on this thread),
 * without its delicate-API opt-in.
 */
fun stateOwnerThread(name: String): ExecutorCoroutineDispatcher =
    Executors.newScheduledThreadPool(1) { r -> Thread(r, name).apply { isDaemon = true } }.asCoroutineDispatcher()

/**
 * The only mutator of runtime state (spec §6, §15). Everything that reads or changes the index runs on [context],
 * which must be single-threaded and is owned by the caller; the MQTT callback only offers to [ingress].
 */
class StateOwner(
    limits: RuntimeLimits,
    private val ingress: IngressQueue,
    private val context: CoroutineContext,
    private val latency: LatencyRecorder? = null,
    budget: AppResourceBudget = AppResourceBudget(limits),
    private val pressure: WorkspacePressureCoordinator? = null,
) {
    private val ledger = PayloadLedger(limits.payloadBudgetBytes, budget)
    private val index = TopicIndex(limits, ledger)
    private val history = HistoryStore(limits, ledger)
    private val governor = MemoryGovernor(ledger, history, index) { pressure?.requestReclaim(ingress.workspaceId, it) }
    private var reclaimRegistration: AutoCloseable? = null
    private val selection = Selection(history, ledger)
    private val expanded = HashSet<String>()
    private var topicQuery = TopicQuery()
    private var generation = Generation(1)
    private var workspaceEpoch = 0
    private val access = object : StateAccess {
        override val index get() = this@StateOwner.index
        override val history get() = this@StateOwner.history
        override val ledger get() = this@StateOwner.ledger
        override val governor get() = this@StateOwner.governor
        override fun selectionSnapshot() = selection.snapshot(index)
        override val expanded: Set<String> get() = this@StateOwner.expanded
        override val topicQuery get() = this@StateOwner.topicQuery
        override val generation get() = this@StateOwner.generation
        override val workspaceEpoch get() = this@StateOwner.workspaceEpoch
    }
    private lateinit var scope: CoroutineScope

    @Volatile
    var processedCount = 0L
        private set

    internal var batches = 0
        private set

    /** Test hook, called on every applied record. */
    internal var onApply: (() -> Unit)? = null

    fun start(scope: CoroutineScope) {
        this.scope = scope
        reclaimRegistration = pressure?.register(ingress.workspaceId, scope, context) { governor.reclaim(it) }
        scope.launch(context) {
            val buf = ArrayList<MessageRecord>(BATCH)
            while (isActive) {
                ingress.awaitNonEmpty()
                do {
                    val n = ingress.drainTo(buf, BATCH)
                    batches++
                    for (r in buf) apply(r)
                    buf.clear()
                    yield()
                } while (n == BATCH)
            }
        }
    }

    fun ingressSnapshot() = ingress.counters.snapshot()

    suspend fun <T> withState(block: StateAccess.() -> T): T = withContext(context) { access.block() }

    fun setExpanded(path: String, expanded: Boolean) = post { if (expanded) this.expanded += path else this.expanded -= path }

    fun collapseAll() = post { expanded.clear() }

    fun setTopicQuery(text: String) = post { updateQuery(text) }

    private fun updateQuery(text: String) {
        if (topicQuery.text != text) topicQuery = TopicQuery(text, topicQuery.revision + 1)
    }

    fun select(path: String?) = post { selection.select(path) }

    fun pin(receiveId: Long) = post { selection.pin(receiveId, index) }

    fun followLatest() = post { selection.unpin() }

    fun setBase(receiveId: Long) = post { selection.setBase(receiveId, index) }

    fun clearBase() = post { selection.clearBase() }

    fun clearWorkspace() = post {
        ingress.clear()
        clearState()
    }

    /** New environment: old-generation records still queued are discarded as they are drained. */
    fun resetFor(generation: Generation) = post {
        this.generation = generation
        clearState()
    }

    internal suspend fun releaseAfterClose() = withContext(context) {
        reclaimRegistration?.close()
        reclaimRegistration = null
        ingress.clear()
        expanded.clear()
        clearState()
    }

    private fun clearState() {
        updateQuery("")
        selection.clear()
        index.clear()
        history.clear()
        governor.resetCounters()
        restartCounters()
    }

    private fun restartCounters() {
        processedCount = 0
        ingress.counters.resetTotals()
        workspaceEpoch++
    }

    private fun apply(received: MessageRecord) {
        if (received.generation != generation) return
        val r = index.canonical(received)
        // Topology admission comes first, so an untracked delivery can never evict useful history (Review Focus 2).
        val tracked = index.wouldTrack(r.topic)
        val admitted = if (tracked) governor.admit(r) else r
        if (index.apply(admitted) != ApplyResult.UNTRACKED) {
            history.add(admitted)
            selection.onApplied(admitted)
        }
        if (tracked) ledger.releaseRecord(admitted, Holder.ADMISSION)
        processedCount++
        onApply?.invoke()
        latency?.record(LatencyStage.CALLBACK_TO_PROCESSED, System.nanoTime() - received.receivedNanos)
    }

    private fun post(block: () -> Unit) {
        scope.launch(context) { block() }
    }

    private companion object {
        const val BATCH = 2_000
    }
}
