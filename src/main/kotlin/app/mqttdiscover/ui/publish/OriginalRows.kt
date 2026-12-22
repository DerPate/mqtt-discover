package app.mqttdiscover.ui.publish

import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.payload.GutterMode
import app.mqttdiscover.payload.REWRAP_AFTER_MS
import app.mqttdiscover.payload.RowIndex
import app.mqttdiscover.payload.RowWrap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** An Original payload indexed for the read-only viewer. */
data class ReadOnlyPayload(val src: ByteSource, val index: RowIndex, val gutter: GutterMode)

/** The rows of the draft's read-only payload, wrapped at the width of their pane (D50). */
class OriginalRows(scope: CoroutineScope, compute: CoroutineDispatcher, private val unmeasuredColumns: Int) {
    private val _view = MutableStateFlow<ReadOnlyPayload?>(null)
    val view: StateFlow<ReadOnlyPayload?> = _view.asStateFlow()
    private val wrap = MutableStateFlow<RowWrap?>(null)

    init {
        scope.launch(compute) {
            combine(wrap, _view) { w, v -> w to v }.collectLatest { (w, v) ->
                if (w == null || v == null) return@collectLatest
                delay(REWRAP_AFTER_MS)
                val columns = w.columnsFor(v.src)
                if (columns == v.index.wrapColumns) return@collectLatest
                val job = coroutineContext[Job]
                val index = RowIndex.build(v.src, columns) { job?.isActive != false } ?: return@collectLatest
                _view.compareAndSet(v, ReadOnlyPayload(v.src, index, index.gutter))
            }
        }
    }

    fun wrap(wrap: RowWrap) {
        this.wrap.value = wrap
    }

    /** Scans [src] on the calling thread. */
    fun show(src: ByteSource?) {
        _view.value = null
        if (src == null) return
        val index = RowIndex.build(src, wrap.value?.columnsFor(src) ?: unmeasuredColumns) { true }!!
        _view.value = ReadOnlyPayload(src, index, index.gutter)
    }
}
