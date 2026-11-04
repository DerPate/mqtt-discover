package app.mqttexplorer.mqtt

import com.hivemq.client.mqtt.exceptions.ConnectionClosedException
import com.hivemq.client.mqtt.exceptions.MqttClientStateException
import com.hivemq.client.mqtt.exceptions.MqttSessionExpiredException
import java.util.concurrent.CompletionException

/** What the protocol said about one publish (spec §5 Dispatch and feedback); never a claim about consumers. */
sealed interface PublishOutcome {
    /** [text] such as "PUBACK Success (0x00)". */
    data class Acknowledged(val text: String) : PublishOutcome

    /** QoS 0: handed to the connection; there is no acknowledgment. */
    data object Submitted : PublishOutcome

    /** [reason] such as "Not authorized (0x87)". */
    data class Refused(val reason: String) : PublishOutcome

    /** The connection closed before an outcome arrived; the message may or may not have reached the broker. */
    data object ConnectionLost : PublishOutcome

    companion object {
        internal fun isConnectionLoss(e: Throwable): Boolean {
            val cause = if (e is CompletionException) e.cause ?: e else e
            return cause is ConnectionClosedException || cause is MqttSessionExpiredException || cause is MqttClientStateException
        }
    }
}
