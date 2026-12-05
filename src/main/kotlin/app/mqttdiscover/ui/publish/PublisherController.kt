package app.mqttdiscover.ui.publish

import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.grouped
import app.mqttdiscover.mqtt.BrokerCapabilities
import app.mqttdiscover.payload.DecodeResult
import app.mqttdiscover.payload.EncodeResult
import app.mqttdiscover.payload.GutterMode
import app.mqttdiscover.payload.PayloadCodec
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.payload.RowIndex
import app.mqttdiscover.publisher.DraftFactory
import app.mqttdiscover.publisher.DraftField
import app.mqttdiscover.publisher.DraftPayload
import app.mqttdiscover.publisher.DraftValidator
import app.mqttdiscover.publisher.OriginalReason
import app.mqttdiscover.publisher.PublishRecall
import app.mqttdiscover.publisher.PublishSink
import app.mqttdiscover.publisher.PublisherDraft
import app.mqttdiscover.publisher.SendResult
import app.mqttdiscover.runtime.Holder
import app.mqttdiscover.runtime.StateOwner
import app.mqttdiscover.runtime.release
import app.mqttdiscover.workspace.AppResourceBudget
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
    private val recall: PublishRecall? = null,
    budget: AppResourceBudget? = null,
) : PublishActions {
    private val editor = EditorReservation(budget)

    private val target = MutableStateFlow<PublishTarget?>(null)
    private val _draft = MutableStateFlow(factory.blank(""))
    val draft: StateFlow<PublisherDraft> = _draft.asStateFlow()
    private val _errors = MutableStateFlow<Map<DraftField, String>>(emptyMap())
    val errors: StateFlow<Map<DraftField, String>> = _errors.asStateFlow()
    private val _conversionError = MutableStateFlow<String?>(null)
    val conversionError = _conversionError.asStateFlow()
    private val _decodedBytes = MutableStateFlow<Int?>(null)
    val decodedBytes = _decodedBytes.asStateFlow()
    private val _summary = MutableStateFlow("")
    val summary: StateFlow<String> = _summary.asStateFlow()
    private val _canSend = MutableStateFlow(false)
    val canSend: StateFlow<Boolean> = _canSend.asStateFlow()
    private val _original = MutableStateFlow<ReadOnlyPayload?>(null)
    private val _editRejected = MutableStateFlow(false)
    val editRejected: StateFlow<Boolean> = _editRejected.asStateFlow()

    /** Read-only view of an Original payload, or `null` for text drafts. */
    val original: StateFlow<ReadOnlyPayload?> = _original.asStateFlow()
    private val results = SendResultLine(service, scope)
    val result: StateFlow<ResultLine?> = results.result

    // Only touched by the hold collector, which handles drafts one at a time.
    private var held: ByteSource? = null
    private var heldDraft: PublisherDraft? = null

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
                val bytes = DraftValidator.decodedPayloadBytes(d)
                val kind = when (val p = d.payload) {
                    is DraftPayload.Original -> "original bytes, unmodified"
                    is DraftPayload.Text -> if (p.format.binary) p.format.label else "UTF-8"
                }
                val retain = if (d.retain) " · retain" else ""
                val env = t?.profileName ?: "no environment"
                val offline = if (t?.connected == true) "" else " · not connected"
                synchronized(lock) {
                    if (_draft.value === d && target.value == t) {
                        _errors.value = errs
                        _decodedBytes.value = bytes
                        val size = bytes?.let { "${it.grouped()} bytes" } ?: "Invalid payload"
                        _summary.value = "$size · $kind · QoS ${d.qos.code}$retain → $env$offline"
                        _canSend.value = errs.isEmpty() && t?.connected == true && t.profileId == d.profileId
                    }
                }
            }
        }
        scope.launch(compute) {
            _draft.collect { d ->
                val payload = (d.payload as? DraftPayload.Original)?.payload
                if (payload !== held) {
                    val kept = withContext(NonCancellable) {
                        owner.withState {
                            (payload == null || governor.hold(payload, payload.size.toLong(), Holder.DRAFT)).also { ok ->
                                if (ok) held?.let { ledger.release(it, Holder.DRAFT) }
                            }
                        }
                    }
                    if (!kept) {
                        // No memory for the original bytes (D34): back to the last kept draft, unless the user moved on.
                        synchronized(lock) {
                            if (_draft.value === d) {
                                heldDraft?.let(::applyDraft)
                                _conversionError.value = "There isn’t enough memory to keep this payload in the publisher right now."
                            }
                        }
                        return@collect
                    }
                    held = payload
                    _original.value = null
                    if (payload != null) {
                        val index = RowIndex.build(payload, limits.wrapColumns) { true }!!
                        val gutter = if (index.lineCount == 1 && index.rowCount > 1) GutterMode.BYTE_OFFSETS else GutterMode.LINE_NUMBERS
                        _original.value = ReadOnlyPayload(payload, index, gutter)
                    }
                }
                heldDraft = d
            }
        }
    }

    internal suspend fun releaseAfterClose() {
        held?.let { owner.withState { ledger.release(it, Holder.DRAFT) } }
        held = null
        _original.value = null
        resetWorkspace()
        synchronized(lock) { editor.close() }
    }

    fun setTarget(t: PublishTarget?) {
        val previous = target.value
        target.value = t
        if (previous?.profileId != t?.profileId) replace { null }
        if (t != null && previous?.profileId != t.profileId && _draft.value.profileId != t.profileId) {
            replace { factory.blank(t.profileId) }
            results.clear()
        }
    }

    /**
     * Applies a user edit. An edit that would make a Text payload exceed the edit limit is rejected as a whole (D26):
     * draft and revision stay, nothing is truncated, and [editRejected] turns on until the next accepted change.
     */
    override fun edit(transform: (PublisherDraft) -> PublisherDraft) {
        synchronized(lock) {
            val d = _draft.value
            val next = transform(d)
            val editor = next.payload as? DraftPayload.Text
            if (editor != null && editor !== d.payload &&
                PayloadCodec.exceedsEditorBounds(editor.text, editor.format, limits.editLimitBytes)
            ) {
                _editRejected.value = true
                return
            }
            val payload = if (editor != null &&
                editor.maxBytes != limits.editLimitBytes
            ) {
                editor.copy(maxBytes = limits.editLimitBytes)
            } else {
                next.payload
            }
            if (!replace { next.copy(revision = d.revision + 1, payload = payload) }) _editRejected.value = true
        }
    }

    override fun switchEncoding(encoding: PayloadEncoding) {
        synchronized(lock) {
            val d = _draft.value
            copyJob?.cancel()
            val asked = ++intent
            if ((d.payload as? DraftPayload.Text)?.format == encoding) {
                _conversionError.value = null
                return
            }
            copyJob = scope.launch(compute) {
                val result = when (val source = d.payload.decoded) {
                    is DecodeResult.Invalid -> EncodeResult.Invalid(source.error)

                    is DecodeResult.Valid -> if (source.payload.size <= limits.editLimitBytes) {
                        PayloadCodec.encode(source.payload, encoding)
                    } else {
                        EncodeResult.Invalid("This payload exceeds the edit limit.")
                    }
                }
                synchronized(lock) {
                    if (asked != intent) return@launch
                    when (result) {
                        is EncodeResult.Invalid -> _conversionError.value = result.error

                        is EncodeResult.Valid -> {
                            val converted = d.copy(
                                revision = d.revision + 1,
                                payload = DraftPayload.Text(result.text, encoding, limits.editLimitBytes),
                            )
                            if (!applyDraft(converted)) {
                                _conversionError.value =
                                    "There isn’t enough memory to convert this payload right now."
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Builds the draft on [compute] (JSON recognition can take a while for a large payload). The target profile is
     * captured now; any later copy, edit, reset or environment change discards the result.
     */
    fun copyFrom(r: MessageRecord, editBinary: Boolean = false) {
        val (asked, profileId) = synchronized(lock) {
            copyJob?.cancel()
            ++intent to currentProfileId
        }
        val job = scope.launch(compute) {
            val job = coroutineContext[Job]
            val d = factory.copyFrom(r, profileId, editBinary) { job?.isActive != false }
            val applied = synchronized(lock) {
                (intent == asked).also {
                    if (it &&
                        !applyDraft(d)
                    ) {
                        _conversionError.value =
                            "There isn’t enough memory to keep this payload in the publisher right now."
                    }
                }
            }
            if (applied) results.clear()
        }
        synchronized(lock) { if (intent == asked) copyJob = job }
    }

    /** Taken before a file chooser opens; [replacePayload] applies only if the draft has not changed since. */
    val payloadTicket: Long get() = synchronized(lock) { intent }

    val editLimitBytes: Int get() = limits.editLimitBytes

    /** Whether replacing the draft would discard anything the user entered (design §3.6 discard decision). */
    val isDirty: Boolean get() {
        val d = _draft.value
        val blank = factory.blank(d.profileId)
        return d.copy(revision = blank.revision) != blank
    }

    /**
     * Replaces the draft with [next] of the current one, unless the draft was edited, copied, reset or retargeted
     * after [ticket]; then nothing changes and the result is false. File loads and recalls use this, so a late
     * result can never overwrite newer work. Never sends.
     */
    fun replaceIfCurrent(ticket: Long, next: (PublisherDraft) -> PublisherDraft?): Boolean = synchronized(lock) {
        if (ticket != intent) return false
        val draft = next(_draft.value) ?: return false
        replace { draft.copy(revision = it.revision + 1) }.also { if (it) results.clear() }
    }

    fun prepareRetainedClear(topic: String) {
        replace { factory.retainedClear(topic, currentProfileId) }
        results.clear()
    }

    /** A new environment discards the draft together with the workspace (spec §5, Review Focus 5). */
    fun resetWorkspace() {
        replace { factory.blank(currentProfileId) }
        results.clear()
    }

    /**
     * Applies [next] to the draft (or only invalidates a queued copy when it returns `null`). False when the new
     * draft's editor text does not fit the transient envelope; the old draft stays.
     */
    private fun replace(next: (PublisherDraft) -> PublisherDraft?): Boolean = synchronized(lock) {
        intent++
        copyJob?.cancel()
        copyJob = null
        next(_draft.value)?.let(::applyDraft) ?: true
    }

    private fun applyDraft(d: PublisherDraft): Boolean {
        if (_draft.value == d) return true
        if (!editor.fits(d)) return false
        _canSend.value = false
        _decodedBytes.value = null
        _conversionError.value = null
        _editRejected.value = false
        _draft.value = d
        return true
    }

    override fun send() {
        val d = _draft.value
        val t = target.value ?: return
        scope.launch(compute) {
            if (!t.connected || t.profileId != d.profileId) return@launch
            if (DraftValidator.validate(d, t.version, t.capabilities).isNotEmpty()) return@launch
            val result = synchronized(lock) {
                if (_draft.value !== d || target.value != t) return@launch
                service.send(d, t.version)
            }
            if (result is SendResult.Started) recall?.recordAccepted(result.op, d, limits.editLimitBytes)
            results.record(result)
        }
    }

    private val currentProfileId: String get() = target.value?.profileId ?: _draft.value.profileId
}

/**
 * Puts [payload] into the draft as [encoding] text, or as view-only original bytes above the edit limit (design §3.5).
 * False without any change when the draft moved on after [ticket], or the bytes have no [encoding] form.
 */
fun PublisherController.replacePayload(payload: Payload, encoding: PayloadEncoding, ticket: Long): Boolean {
    val next = if (payload.size > editLimitBytes) {
        DraftPayload.Original(payload, OriginalReason.ABOVE_EDIT_LIMIT)
    } else {
        when (val text = PayloadCodec.encode(payload, encoding)) {
            is EncodeResult.Valid -> DraftPayload.Text(text.text, encoding, editLimitBytes)
            is EncodeResult.Invalid -> return false
        }
    }
    return replaceIfCurrent(ticket) { it.copy(payload = next) }
}

/** A recalled or saved message, addressed to the current destination, never the one it was sent to (design §3.6). */
fun PublisherController.loadDraft(message: PublisherDraft, ticket: Long): Boolean =
    replaceIfCurrent(ticket) { current -> message.copy(profileId = current.profileId) }
