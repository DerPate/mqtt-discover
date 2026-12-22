package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.grouped
import app.mqttdiscover.core.isValidUtf8
import app.mqttdiscover.runtime.Holder
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.runtime.StateOwner
import app.mqttdiscover.runtime.release
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.heavyWork
import app.mqttdiscover.workspace.withTransient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * Runs row indexing, formatting and search as cancellable jobs (spec §5, §15). One slot for the view and one for
 * search; a new request cancels and joins the previous job, and a result is published only while its request is
 * still the latest, so a stale result never overwrites a newer selection.
 */
class PayloadJobs(
    private val owner: StateOwner,
    private val limits: RuntimeLimits,
    dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(2),
    parent: Job? = null,
    private val budget: AppResourceBudget? = null,
) {
    private val scope = CoroutineScope(SupervisorJob(parent) + dispatcher)
    private val lock = Any()
    private val _view = MutableStateFlow<PayloadView>(PayloadView.None(0))
    val view: StateFlow<PayloadView> = _view.asStateFlow()
    private val _search = MutableStateFlow<SearchState>(SearchState.Idle)
    val search: StateFlow<SearchState> = _search.asStateFlow()

    // Guarded by lock.
    private var viewToken = 0L
    private var searchToken = 0L
    private var query = ""
    private var viewJob: Job? = null
    private var wrap: RowWrap? = null
    private var rewrapJob: Job? = null
    private var searchJob: Job? = null

    // Touched only by view jobs, which run one after another (each joins its predecessor first).
    private var heldFormatted: ByteSource? = null

    private val cancelled = AtomicLong()
    internal val cancelledJobs: Long get() = cancelled.get()

    fun show(record: MessageRecord?, mode: ViewMode, selectionRevision: Long) {
        synchronized(lock) {
            val token = ++viewToken
            val prev = viewJob
            cancelSearchLocked()
            prev?.cancel()
            rewrapJob?.cancel()
            viewJob = scope.launch {
                // A cancellable join would let a cancelled successor finish early and break the one-at-a-time chain.
                withContext(NonCancellable) { prev?.join() }
                ensureActive()
                releaseFormatted()
                val used = synchronized(lock) { wrap }
                val result = compute(record, mode, selectionRevision, token, used) ?: return@launch
                val publish = synchronized(lock) {
                    if (token != viewToken) return@synchronized false
                    _view.value = result
                    // The pane was resized while this was computed.
                    if (wrap != used) rewrapLocked(0)
                    true
                }
                if (publish && result is PayloadView.Ready) synchronized(lock) { if (token == viewToken) startSearchLocked(token) }
            }.also(::countCancellation)
        }
    }

    /** The pane's width changed (D50): the shown text gets new rows, once the width has been still for a moment. */
    fun wrap(wrap: RowWrap) {
        synchronized(lock) {
            if (wrap == this.wrap) return
            val wait = if (this.wrap == null) 0 else REWRAP_AFTER_MS
            this.wrap = wrap
            rewrapLocked(wait)
        }
    }

    private fun rewrapLocked(waitMs: Long) {
        val w = wrap ?: return
        val v = _view.value as? PayloadView.Ready ?: return
        val token = viewToken
        rewrapJob?.cancel()
        rewrapJob = scope.launch {
            delay(waitMs)
            val job = currentCoroutineContext().job
            val columns = w.columnsFor(v.src)
            if (columns == v.index.wrapColumns) return@launch
            val index = RowIndex.build(v.src, columns) { job.isActive } ?: return@launch
            val notice = v.notice?.takeIf { it.kind == NoticeKind.WARN } ?: longLine(v.src, index, limits.editLimitBytes)
            synchronized(lock) {
                if (token != viewToken || _view.value !== v) return@synchronized
                cancelSearchLocked()
                _view.value = v.copy(index = index, gutter = index.gutter, notice = notice)
                startSearchLocked(token)
            }
        }
    }

    internal suspend fun releaseAfterClose() {
        releaseFormatted()
        _view.value = PayloadView.None(0)
        _search.value = SearchState.Idle
    }

    fun find(query: String) {
        synchronized(lock) {
            this.query = query
            cancelSearchLocked()
            startSearchLocked(viewToken)
        }
    }

    private fun startSearchLocked(token: Long) {
        val v = _view.value as? PayloadView.Ready ?: return
        if (query.isEmpty()) return
        val q = query
        val sToken = ++searchToken
        _search.value = SearchState.Running
        searchJob = scope.launch {
            val job = currentCoroutineContext().job
            val result = PayloadSearch.find(v.src, v.index, q) { job.isActive } ?: return@launch
            synchronized(lock) {
                if (sToken == searchToken && token == viewToken) _search.value = SearchState.Done(v.index, q, result)
            }
        }.also(::countCancellation)
    }

    private fun cancelSearchLocked() {
        searchJob?.cancel()
        searchJob = null
        searchToken++
        _search.value = SearchState.Idle
    }

    private fun countCancellation(job: Job) {
        job.invokeOnCompletion { if (it is CancellationException) cancelled.incrementAndGet() }
    }

    private suspend fun compute(record: MessageRecord?, mode: ViewMode, rev: Long, token: Long, wrap: RowWrap?): PayloadView? {
        if (record == null || mode == ViewMode.CHANGES) return PayloadView.None(rev)
        val payload = record.payload ?: return if (record.payloadSize == 0) PayloadView.Empty(rev) else PayloadView.NotRetained(rev)
        if (payload.size == 0) return PayloadView.Empty(rev)
        synchronized(lock) { if (token == viewToken && _view.value.selectionRevision != rev) _view.value = PayloadView.Loading(rev) }
        byteView(record, payload, mode, rev)?.let { return it }
        val job = currentCoroutineContext().job
        val isActive = { job.isActive }

        var src: ByteSource = payload
        var json = looksLikeJson(payload)
        var notice: Notice? = null
        var blocks: JsonBlocks? = null
        if (mode == ViewMode.FORMATTED) {
            // The formatter's buffers are transient until the result is held as FORMATTED storage (D34).
            val reserve = minOf(limits.formatBudgetBytes.toLong(), FORMAT_GROWTH * payload.size)
            val recorder = JsonBlocks.Recorder()
            val formatted = budget.heavyWork {
                budget.withTransient(reserve) { JsonStreamFormatter.format(payload, limits.formatBudgetBytes, recorder, isActive) }
            }
            when (val f = formatted) {
                null -> notice = NO_MEMORY

                is FormatResult.Formatted -> {
                    blocks = recorder.build()?.takeIf { hold(f.output, it.bytes) }
                    if (blocks != null || hold(f.output)) {
                        src = f.output
                        json = true
                    } else {
                        notice = NO_MEMORY
                    }
                }

                is FormatResult.TooLarge -> notice = Notice(
                    NoticeKind.WARN,
                    "Formatted view isn’t available: ${PreviewText.sizeLabel(f.size.toLong())} is above the " +
                        "${PreviewText.sizeLabel(f.budget.toLong())} formatting budget. The raw view below is complete.",
                )

                is FormatResult.Unsupported -> notice = unsupported(f.limit)

                is FormatResult.Invalid -> {
                    json = false
                    notice = Notice(NoticeKind.WARN, "Not valid JSON. Showing the payload as text.")
                }

                FormatResult.Cancelled -> return null
            }
        }
        val index = RowIndex.build(src, wrap?.columnsFor(src) ?: limits.wrapColumns, isActive) ?: return null
        return PayloadView.Ready(
            rev, record, src, index, mode, json, index.gutter,
            notice ?: longLine(
                src,
                index,
                limits.editLimitBytes,
            ),
            blocks,
        )
    }

    /** The formatted copy is new bytes; the governor makes room for it or refuses (D34). */
    private suspend fun hold(formatted: ByteSource, extraBytes: Long = 0): Boolean = withContext(NonCancellable) {
        owner.withState {
            governor.hold(formatted, formatted.size + extraBytes, Holder.FORMATTED)
        }.also { if (it) heldFormatted = formatted }
    }

    private suspend fun releaseFormatted() {
        val f = heldFormatted ?: return
        withContext(NonCancellable) { owner.withState { ledger.release(f, Holder.FORMATTED) } }
        heldFormatted = null
    }
}

/** Explains the rows of a large text that is one line. */
private fun longLine(src: ByteSource, index: RowIndex, aboveBytes: Int): Notice? =
    if (index.gutter == GutterMode.BYTE_OFFSETS && src.size > aboveBytes) {
        Notice(
            NoticeKind.INFO,
            "${src.size.grouped()} bytes · one line, wrapped into ${index.rowCount.grouped()} rows of ${index.wrapColumns} " +
                "characters · rows are decoded as you scroll · gutter shows byte offset",
        )
    } else {
        null
    }

/** Highlighting hint only: the first non-whitespace byte opens an object or array. */
private fun looksLikeJson(src: ByteSource): Boolean {
    val first = (0 until minOf(src.size, 1_024)).firstOrNull { src.byteAt(it).toInt().toChar() !in " \t\r\n" } ?: return false
    return src.byteAt(first).toInt().toChar() in "{["
}

private fun unsupported(limit: FormatLimit): Notice {
    val what = when (limit) {
        FormatLimit.NESTING -> "nesting deeper than 1,000 levels"
        FormatLimit.NUMBER -> "a number longer than 10,000 digits"
        FormatLimit.KEY -> "a key longer than 50,000 characters"
    }
    return Notice(NoticeKind.WARN, "Formatted view isn’t available: $what. The raw view below is complete.")
}

/** Hex/Base64 rows when asked for, or when the payload is not UTF-8 and a text view would be lossy (design §3.5). */
private fun byteView(record: MessageRecord, payload: ByteSource, mode: ViewMode, rev: Long): PayloadView.Bytes? {
    val binary = !payload.isValidUtf8()
    val encoding = when {
        mode == ViewMode.BASE64 -> PayloadEncoding.BASE64
        mode == ViewMode.HEX || binary -> PayloadEncoding.HEX
        else -> return null
    }
    return PayloadView.Bytes(rev, record, EncodedPayloadRows(payload, encoding), binary)
}

/** Indentation grows JSON; four times the input bounds the formatter's working buffers. */
private const val FORMAT_GROWTH = 4L

/** Pause after the last width change before the rows are rebuilt; a drag changes it on every frame. */
internal const val REWRAP_AFTER_MS = 150L

private val NO_MEMORY = Notice(
    NoticeKind.WARN,
    "Formatted view isn’t available: there isn’t enough memory for it right now. The raw view below is complete.",
)
