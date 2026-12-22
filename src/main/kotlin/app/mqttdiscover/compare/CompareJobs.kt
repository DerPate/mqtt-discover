package app.mqttdiscover.compare

import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.isValidUtf8
import app.mqttdiscover.payload.FormatResult
import app.mqttdiscover.payload.JsonStreamFormatter
import app.mqttdiscover.runtime.Holder
import app.mqttdiscover.runtime.RecordFootprint
import app.mqttdiscover.runtime.StateAccess
import app.mqttdiscover.runtime.StateOwner
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.heavyWork
import app.mqttdiscover.workspace.withTransient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val NO_MEMORY = "there isn’t enough memory for it right now"

/** Formatting both sides and building rows; four times the inputs bounds the working buffers. */
private const val DIFF_GROWTH = 4L

/** A finished computation; [view] is null when it was cancelled. */
private class Outcome(val view: CompareView?)

/**
 * Runs the Changes-view diff as a cancellable job (design §5). One job at a time: a new request cancels and joins the
 * previous one, releases its ledger holds, and publishes only while it is still the latest request, so a stale diff
 * never shows for a selection the user has left. Both records, any formatted copies and the result are held as
 * [Holder.COMPARE] until the next request or [stop].
 */
class CompareJobs(
    private val owner: StateOwner,
    private val limits: RuntimeLimits,
    private val diffLimits: DiffLimits = DiffLimits(),
    dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    parent: Job? = null,
    private val budget: AppResourceBudget? = null,
) {
    private val scope = CoroutineScope(SupervisorJob(parent) + dispatcher)
    private val lock = Any()
    private val _view = MutableStateFlow<CompareView>(CompareView.None(0))
    val view: StateFlow<CompareView> = _view.asStateFlow()

    // Guarded by lock.
    private var token = 0L
    private var job: Job? = null

    // Touched only by jobs, which run one after another (each joins its predecessor first).
    private val held = Held()

    fun show(shown: MessageRecord?, other: MessageRecord?, against: CompareAgainst, compareRevision: Long) {
        launchNext { t ->
            val result = compute(shown, other, against, compareRevision, t) ?: return@launchNext
            synchronized(lock) { if (t == token) _view.value = result }
        }
    }

    /** Leaves the Changes view: cancels any running diff and releases every hold. */
    fun stop() {
        launchNext { t -> synchronized(lock) { if (t == token) _view.value = CompareView.None(0) } }
    }

    internal suspend fun releaseAfterClose() {
        held.releaseAll()
        _view.value = CompareView.None(0)
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun launchNext(block: suspend (Long) -> Unit) {
        synchronized(lock) {
            val t = ++token
            val prev = job
            prev?.cancel()
            // ATOMIC: a request cancelled before it is dispatched still joins its predecessor and releases its holds, so the
            // next request never overtakes a job that is still running (review finding, slice 5).
            job = scope.launch(start = CoroutineStart.ATOMIC) {
                // A cancellable join would let a cancelled successor finish early and break the one-at-a-time chain.
                withContext(NonCancellable) {
                    prev?.join()
                    held.releaseAll()
                }
                ensureActive()
                block(t)
            }
        }
    }

    private suspend fun compute(shown: MessageRecord?, other: MessageRecord?, against: CompareAgainst, rev: Long, t: Long): CompareView? {
        if (shown == null) return CompareView.None(rev)
        if (other == null) return CompareView.NoPredecessor(rev)
        if (other === shown) return CompareView.SameAsBase(rev)
        val right = shown.payload ?: return notKept(rev)
        val left = other.payload ?: return notKept(rev)
        synchronized(lock) { if (t == token) _view.value = CompareView.Loading(rev) }
        val job = currentCoroutineContext().job
        val isActive = { job.isActive }
        if (!right.isValidUtf8() || !left.isValidUtf8()) return CompareView.NeedsText(rev)
        // Formatted copies of both sides and the diff rows are transient until the result is held (D34).
        val outcome = budget.heavyWork {
            budget.withTransient(DIFF_GROWTH * (left.size.toLong() + right.size)) {
                Outcome(if (held.records(shown, other)) diff(shown, other, against, left, right, rev, isActive) else notKept(rev))
            }
        }
        return if (outcome == null) CompareView.Declined(rev, NO_MEMORY) else outcome.view
    }

    private suspend fun diff(
        shown: MessageRecord,
        other: MessageRecord,
        against: CompareAgainst,
        left: ByteSource,
        right: ByteSource,
        rev: Long,
        isActive: () -> Boolean,
    ): CompareView? {
        val formatting = formatBoth(left, right, isActive)
        if (formatting == Formatting.Cancelled) return null
        val json = formatting as? Formatting.Json
        val l = json?.left ?: left
        val r = json?.right ?: right
        currentCoroutineContext().ensureActive()
        val d = if (json == null || held.sources(l, r)) TextDiff.compare(l, r, diffLimits, isActive) else DiffResult.Declined(NO_MEMORY)
        return when (d) {
            DiffResult.Cancelled -> null

            is DiffResult.Declined -> CompareView.Declined(rev, d.reason)

            is DiffResult.Rows -> {
                currentCoroutineContext().ensureActive()
                if (held.result(d)) {
                    CompareView.Ready(rev, against, other.receivedAt, shown.receivedAt, json != null, d)
                } else {
                    CompareView.Declined(rev, NO_MEMORY)
                }
            }
        }
    }

    private fun notKept(rev: Long) = CompareView.Declined(rev, "the payload was not kept (over the size or memory limit)")

    private sealed interface Formatting {
        data object Cancelled : Formatting

        /** Either side isn't JSON or is over the formatting budget: compare the raw payloads. */
        data object Raw : Formatting

        data class Json(val left: ByteSource, val right: ByteSource) : Formatting
    }

    private fun formatBoth(left: ByteSource, right: ByteSource, isActive: () -> Boolean): Formatting {
        val l = JsonStreamFormatter.format(left, limits.formatBudgetBytes, isActive = isActive)
        val r = if (l is FormatResult.Formatted) JsonStreamFormatter.format(right, limits.formatBudgetBytes, isActive = isActive) else null
        return when {
            l == FormatResult.Cancelled || r == FormatResult.Cancelled -> Formatting.Cancelled
            l is FormatResult.Formatted && r is FormatResult.Formatted -> Formatting.Json(l.output, r.output)
            else -> Formatting.Raw
        }
    }

    /**
     * The ledger holds of the current job; each is retained and released on the owner thread. Records the inspector
     * shows are normally held already; anything new goes through the governor and can be refused (D34).
     */
    private inner class Held {
        private val identities = ArrayList<Any>()

        suspend fun records(vararg r: MessageRecord) = onOwner {
            r.all { rec ->
                (rec.payload?.let { hold(it, it.size.toLong()) } ?: true) &&
                    (rec.properties?.let { hold(it, RecordFootprint.propertiesBytes(it)) } ?: true)
            }
        }

        suspend fun sources(vararg s: ByteSource) = onOwner { s.all { hold(it, it.size.toLong()) } }

        suspend fun result(d: DiffResult.Rows) = onOwner { hold(d, d.estimatedBytes) }

        suspend fun releaseAll() = onOwner {
            identities.forEach { ledger.releaseMetadata(it, Holder.COMPARE) }
            identities.clear()
        }

        private fun StateAccess.hold(identity: Any, bytes: Long): Boolean =
            governor.hold(identity, bytes, Holder.COMPARE).also { if (it) identities += identity }

        private suspend fun <T> onOwner(block: StateAccess.() -> T): T = withContext(NonCancellable) { owner.withState(block) }
    }
}
