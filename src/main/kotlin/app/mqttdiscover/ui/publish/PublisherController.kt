package app.mqttdiscover.ui.publish

import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.grouped
import app.mqttdiscover.core.utf8LengthExceeds
import app.mqttdiscover.mqtt.BrokerCapabilities
import app.mqttdiscover.payload.GutterMode
import app.mqttdiscover.payload.RowIndex
import app.mqttdiscover.publisher.DraftFactory
import app.mqttdiscover.publisher.DraftField
import app.mqttdiscover.publisher.DraftPayload
import app.mqttdiscover.publisher.DraftValidator
import app.mqttdiscover.publisher.OperationStatus
import app.mqttdiscover.publisher.PublishSink
import app.mqttdiscover.publisher.PublisherDraft
import app.mqttdiscover.publisher.SendResult
import app.mqttdiscover.publisher.text
import app.mqttdiscover.runtime.Holder
import app.mqttdiscover.runtime.StateOwner
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where a Send would go right now; built by the UI from the active profile and connection state. */
data class PublishTarget(
    val profileId: String,
    val profileName: String,
    val host: String,
    val version: MqttVersion,
    val connected: Boolean,
    val capabilities: BrokerCapabilities?,
)

/** An Original payload indexed for the read-only viewer. */
data class ReadOnlyPayload(val src: ByteSource, val index: RowIndex, val gutter: GutterMode)

enum class ResultKind { BUSY, OK, ERR }

data class ResultLine(val text: String, val kind: ResultKind)

/**
 * Owns the single draft (spec §5 Publisher). Validation, byte counting and row indexing run on [compute], latest
 * wins; an Original payload is held in the ledger as DRAFT for as long as the draft references it.
 */
class PublisherController(
    private val factory: DraftFactory,
    private val service: PublishSink,
    private val owner: StateOwner,
    private val scope: CoroutineScope,
    private val limits: RuntimeLimits = RuntimeLimits(),
    private val compute: CoroutineDispatcher = Dispatchers.Default,
) {
    private val target = MutableStateFlow<PublishTarget?>(null)
    private val _draft = MutableStateFlow(factory.blank(""))
    val draft: StateFlow<PublisherDraft> = _draft.asStateFlow()
    private val _errors = MutableStateFlow<Map<DraftField, String>>(emptyMap())
    val errors: StateFlow<Map<DraftField, String>> = _errors.asStateFlow()
    private val _summary = MutableStateFlow("")
    val summary: StateFlow<String> = _summary.asStateFlow()
    private val _canSend = MutableStateFlow(false)
    val canSend: StateFlow<Boolean> = _canSend.asStateFlow()
    private val _original = MutableStateFlow<ReadOnlyPayload?>(null)
    private val _editRejected = MutableStateFlow(false)
    val editRejected: StateFlow<Boolean> = _editRejected.asStateFlow()

    /** Read-only view of an Original payload, or `null` for text drafts. */
    val original: StateFlow<ReadOnlyPayload?> = _original.asStateFlow()
    private val blocked = MutableStateFlow<String?>(null)
    private val sentOpId = MutableStateFlow<Long?>(null)
    private val _result = MutableStateFlow<ResultLine?>(null)
    val result: StateFlow<ResultLine?> = _result.asStateFlow()

    // Only touched by the hold collector, which handles drafts one at a time.
    private var held: ByteSource? = null

    /** Bumped by every draft replacement or edit; a queued copy applies only if nothing happened since it was asked for. */
    private var intent = 0L
    private val lock = Any()
    private var copyJob: Job? = null

    init {
        scope.launch(compute) {
            combine(_draft, target) { d, t -> d to t }.collectLatest { (d, t) ->
                val version = t?.version ?: MqttVersion.V5
                val job = coroutineContext[Job]
                val errs = DraftValidator.validate(d, version, t?.capabilities) { job?.isActive != false }
                val bytes = DraftValidator.encodedPayloadBytes(d)
                val kind = if (d.payload is DraftPayload.Original) "original bytes, unmodified" else "UTF-8"
                val retain = if (d.retain) " · retain" else ""
                val env = t?.profileName ?: "no environment"
                val offline = if (t?.connected == true) "" else " · not connected"
                _errors.value = errs
                _summary.value = "${bytes.grouped()} bytes · $kind · QoS ${d.qos.code}$retain → $env$offline"
                _canSend.value = errs.isEmpty() && t?.connected == true && t.profileId == d.profileId
            }
        }
        scope.launch(compute) {
            _draft.collect { d ->
                val payload = (d.payload as? DraftPayload.Original)?.payload
                if (payload !== held) {
                    withContext(NonCancellable) {
                        owner.withState {
                            held?.let { ledger.release(it, Holder.DRAFT) }
                            payload?.let { ledger.retain(it, Holder.DRAFT) }
                        }
                    }
                    held = payload
                    _original.value = null
                    if (payload != null) {
                        val index = RowIndex.build(payload, limits.wrapColumns) { true }!!
                        val gutter = if (index.lineCount == 1 && index.rowCount > 1) GutterMode.BYTE_OFFSETS else GutterMode.LINE_NUMBERS
                        _original.value = ReadOnlyPayload(payload, index, gutter)
                    }
                }
            }
        }
        scope.launch {
            combine(blocked, sentOpId, service.operations) { b, id, ops -> Triple(b, id, ops) }.collect { (b, id, ops) ->
                _result.value = when {
                    b != null -> ResultLine(b, ResultKind.ERR)

                    id == null -> null

                    else -> ops.firstOrNull { it.id == id }?.let { op ->
                        ResultLine(
                            op.text(),
                            when (op.status) {
                                OperationStatus.Sending -> ResultKind.BUSY
                                is OperationStatus.Done -> ResultKind.OK
                                is OperationStatus.Failed, is OperationStatus.Unknown -> ResultKind.ERR
                            },
                        )
                    }
                }
            }
        }
    }

    internal suspend fun releaseAfterClose() {
        held?.let { owner.withState { ledger.release(it, Holder.DRAFT) } }
        held = null
        _original.value = null
        resetWorkspace()
    }

    fun setTarget(t: PublishTarget?) {
        val previous = target.value
        target.value = t
        if (previous?.profileId != t?.profileId) replace { null }
        if (t != null && previous?.profileId != t.profileId && _draft.value.profileId != t.profileId) {
            replace { factory.blank(t.profileId) }
            clearResult()
        }
    }

    /**
     * Applies a user edit. An edit that would make a Text payload exceed the edit limit is rejected as a whole (D26):
     * draft and revision stay, nothing is truncated, and [editRejected] turns on until the next accepted change.
     */
    fun edit(transform: (PublisherDraft) -> PublisherDraft) {
        var rejected = false
        synchronized(lock) {
            val d = _draft.value
            val next = transform(d)
            val text = (next.payload as? DraftPayload.Text)?.text
            rejected = text != null && text != (d.payload as? DraftPayload.Text)?.text && utf8LengthExceeds(text, limits.editLimitBytes)
            if (!rejected) replace { next.copy(revision = d.revision + 1) }
        }
        _editRejected.value = rejected
    }

    /**
     * Builds the draft on [compute] (JSON recognition can take a while for a large payload). The target profile is
     * captured now; any later copy, edit, reset or environment change discards the result.
     */
    fun copyFrom(r: MessageRecord) {
        val (asked, profileId) = synchronized(lock) {
            copyJob?.cancel()
            ++intent to profileId()
        }
        val job = scope.launch(compute) {
            val job = coroutineContext[Job]
            val d = factory.copyFrom(r, profileId) { job?.isActive != false }
            val applied = synchronized(lock) {
                (intent == asked).also {
                    if (it) {
                        _draft.value = d
                        _editRejected.value = false
                    }
                }
            }
            if (applied) clearResult()
        }
        synchronized(lock) { if (intent == asked) copyJob = job }
    }

    fun prepareRetainedClear(topic: String) {
        replace { factory.retainedClear(topic, profileId()) }
        clearResult()
    }

    /** A new environment discards the draft together with the workspace (spec §5, Review Focus 5). */
    fun resetWorkspace() {
        replace { factory.blank(profileId()) }
        clearResult()
    }

    /** Applies [next] to the draft (or only invalidates a queued copy when it returns `null`). */
    private fun replace(next: (PublisherDraft) -> PublisherDraft?) {
        synchronized(lock) {
            intent++
            copyJob?.cancel()
            copyJob = null
            next(_draft.value)?.let {
                _draft.value = it
                _editRejected.value = false
            }
        }
    }

    fun send() {
        val d = _draft.value
        val t = target.value ?: return
        scope.launch(compute) {
            if (!t.connected || t.profileId != d.profileId) return@launch
            if (DraftValidator.validate(d, t.version, t.capabilities).isNotEmpty()) return@launch
            when (val r = service.send(d, t.version)) {
                is SendResult.Started -> {
                    blocked.value = null
                    sentOpId.value = r.op.id
                }

                is SendResult.Blocked -> blocked.value = r.message
            }
        }
    }

    /** An operation still sending keeps its line: its outcome (possibly "Outcome unknown…") must stay visible. */
    private fun clearResult() {
        blocked.value = null
        val id = sentOpId.value
        if (id == null || service.operations.value.firstOrNull { it.id == id }?.status != OperationStatus.Sending) sentOpId.value = null
    }

    private fun profileId() = target.value?.profileId ?: _draft.value.profileId
}
