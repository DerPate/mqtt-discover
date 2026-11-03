package app.mqttexplorer.mqtt

import app.mqttexplorer.core.Generation
import app.mqttexplorer.core.MessageRecord
import app.mqttexplorer.core.MqttVersion
import app.mqttexplorer.core.Payload
import app.mqttexplorer.core.Qos
import app.mqttexplorer.core.SubscriptionSpec
import app.mqttexplorer.profiles.EnvironmentProfile
import com.hivemq.client.mqtt.MqttClient
import com.hivemq.client.mqtt.MqttClientTransportConfig
import com.hivemq.client.mqtt.MqttGlobalPublishFilter
import com.hivemq.client.mqtt.datatypes.MqttTopicFilter
import com.hivemq.client.mqtt.mqtt3.Mqtt3AsyncClient
import com.hivemq.client.mqtt.mqtt3.exceptions.Mqtt3SubAckException
import com.hivemq.client.mqtt.mqtt3.message.auth.Mqtt3SimpleAuth
import com.hivemq.client.mqtt.mqtt3.message.subscribe.Mqtt3Subscribe
import com.hivemq.client.mqtt.mqtt3.message.subscribe.Mqtt3Subscription
import com.hivemq.client.mqtt.mqtt3.message.subscribe.suback.Mqtt3SubAckReturnCode
import com.hivemq.client.mqtt.mqtt3.message.unsubscribe.Mqtt3Unsubscribe
import kotlinx.coroutines.future.await
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal class HiveMq3Connection(
    private val profile: EnvironmentProfile,
    transport: MqttClientTransportConfig,
    override val generation: Generation,
    username: String?,
    password: CharArray?,
    private val listener: ConnectionListener,
    private val receiveIds: AtomicLong,
) : MqttConnection {
    override val version = MqttVersion.V3_1_1
    private val connected = AtomicBoolean(false)
    private val closing = AtomicBoolean(false)

    private val client: Mqtt3AsyncClient = MqttClient.builder().useMqttVersion3()
        .identifier(profile.clientId)
        .transportConfig(transport)
        .addDisconnectedListener { ctx ->
            if (connected.getAndSet(false) && !closing.get()) listener.onConnectionLost(ctx.cause)
        }
        .buildAsync()

    private val auth = username?.let { u ->
        Mqtt3SimpleAuth.builder().username(u).apply { password?.let { password(String(it).toByteArray()) } }.build()
    }

    init {
        client.publishes(MqttGlobalPublishFilter.ALL) { p ->
            val bytes = p.payloadAsBytes
            listener.onMessage(
                MessageRecord(
                    receiveId = receiveIds.incrementAndGet(),
                    generation = generation,
                    topic = p.topic.toString(),
                    receivedAt = Instant.now(),
                    receivedNanos = System.nanoTime(),
                    payload = Payload.takeOwnership(bytes),
                    payloadSize = bytes.size,
                    qos = PropertyMapping.qos(p.qos),
                    retain = p.isRetain,
                    properties = null,
                ),
            )
        }
    }

    override suspend fun connect(): ConnectResult = try {
        client.connectWith().cleanSession(true).keepAlive(30).apply { auth?.let(::simpleAuth) }.send().await()
        connected.set(true)
        ConnectResult.Connected(BrokerCapabilities(null, null, null))
    } catch (e: Exception) {
        ConnectResult.Failed(ConnectError.from(e, profile.host, profile.port))
    }

    override suspend fun disconnect() {
        closing.set(true)
        connected.set(false)
        runCatching { client.disconnect().await() }
    }

    override suspend fun subscribe(specs: List<SubscriptionSpec>): List<SubscribeOutcome> {
        val subscribe = Mqtt3Subscribe.builder()
            .addSubscriptions(specs.map { Mqtt3Subscription.builder().topicFilter(it.filter).qos(PropertyMapping.mqttQos(it.qos)).build() })
            .build()
        val codes = try {
            client.subscribe(subscribe).await().returnCodes
        } catch (e: Mqtt3SubAckException) {
            e.mqttMessage.returnCodes
        }
        return specs.zip(codes) { spec, code ->
            if (code == Mqtt3SubAckReturnCode.FAILURE) SubscribeOutcome.Refused(spec.filter, "Refused by broker (SUBACK 0x80)")
            else SubscribeOutcome.Granted(spec.filter, Qos.of(code.code))
        }
    }

    override suspend fun unsubscribe(filters: List<String>): List<UnsubscribeOutcome> {
        client.unsubscribe(Mqtt3Unsubscribe.builder().addTopicFilters(filters.map(MqttTopicFilter::of)).build()).await()
        return filters.map(UnsubscribeOutcome::Removed)
    }
}
