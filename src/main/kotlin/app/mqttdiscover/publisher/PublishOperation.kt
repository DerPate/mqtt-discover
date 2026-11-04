package app.mqttdiscover.publisher

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.grouped

/** One Send, bound to the environment and connection generation captured at that moment (spec §5, §15). */
data class PublishOperation(
    val id: Long,
    val profileId: String,
    val profileName: String,
    val generation: Generation,
    val topic: String,
    val bytes: Int,
    val qos: Qos,
    val retain: Boolean,
    val status: OperationStatus,
)

sealed interface OperationStatus {
    data object Sending : OperationStatus
    data class Done(val message: String) : OperationStatus
    data class Failed(val message: String) : OperationStatus
    data class Unknown(val message: String) : OperationStatus
}

sealed interface SendResult {
    data class Started(val op: PublishOperation) : SendResult
    data class Blocked(val message: String) : SendResult
}

/** The result line shown above the publish bar. */
fun PublishOperation.text(): String = when (val s = status) {
    OperationStatus.Sending -> "Sending ${bytes.grouped()} bytes to $topic on $profileName…"
    is OperationStatus.Done -> s.message
    is OperationStatus.Failed -> s.message
    is OperationStatus.Unknown -> s.message
}
