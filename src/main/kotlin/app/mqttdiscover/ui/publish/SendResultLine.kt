package app.mqttdiscover.ui.publish

import app.mqttdiscover.publisher.OperationStatus
import app.mqttdiscover.publisher.PublishSink
import app.mqttdiscover.publisher.SendResult
import app.mqttdiscover.publisher.text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The line under Send (D14): why a Send was blocked, or the live status of the operation it started. */
internal class SendResultLine(private val service: PublishSink, scope: CoroutineScope) {
    private val blocked = MutableStateFlow<String?>(null)
    private val sentOpId = MutableStateFlow<Long?>(null)
    private val _result = MutableStateFlow<ResultLine?>(null)
    val result: StateFlow<ResultLine?> = _result.asStateFlow()

    init {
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

    fun record(result: SendResult) {
        when (result) {
            is SendResult.Started -> {
                blocked.value = null
                sentOpId.value = result.op.id
            }

            is SendResult.Blocked -> blocked.value = result.message
        }
    }

    /** An operation still sending keeps its line: its outcome (possibly "Outcome unknown…") must stay visible. */
    fun clear() {
        blocked.value = null
        val id = sentOpId.value
        if (id == null || service.operations.value.firstOrNull { it.id == id }?.status != OperationStatus.Sending) sentOpId.value = null
    }
}
