package app.mqttexplorer.mqtt

import app.mqttexplorer.core.Generation
import app.mqttexplorer.core.MessageRecord
import app.mqttexplorer.core.MqttVersion
import app.mqttexplorer.core.Payload
import app.mqttexplorer.core.SubscriptionSpec
import app.mqttexplorer.profiles.EnvironmentProfile
import com.hivemq.client.mqtt.MqttClient
import com.hivemq.client.mqtt.MqttClientTransportConfig
import com.hivemq.client.mqtt.MqttGlobalPublishFilter
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5SubAckException
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5UnsubAckException
import com.hivemq.client.mqtt.mqtt5.message.subscribe.Mqtt5Subscription
import com.hivemq.client.mqtt.mqtt5.message.subscribe.suback.Mqtt5SubAckReasonCode
import com.hivemq.client.mqtt.mqtt5.message.unsubscribe.unsuback.Mqtt5UnsubAckReasonCode
import com.hivemq.client.mqtt.datatypes.MqttTopicFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.future.await
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal class HiveMq5Connection(
    private val profile: EnvironmentProfile,
    transport: MqttClientTransportConfig,
    override val generation: Generation,
    username: String?,
    password: CharArray?,
    private val listener: ConnectionListener,
    private val receiveIds: AtomicLong,
) : MqttConnection {
    override val version = MqttVersion.V5
    private val connected = AtomicBoolean(false)
    private val closing = AtomicBoolean(false)

    @Volatile
    private var pendingConnect: CompletableFuture<*>? = null

    private val client: Mqtt5AsyncClient = MqttClient.builder().useMqttVersion5()
        .identifier(profile.clientId)
        .transportConfig(transport)
        .addDisconnectedListener { ctx ->
            if (connected.getAndSet(false) && !closing.get()) listener.onConnectionLost(ctx.cause)
        }
        .buildAsync()

    /** Test hook: lets integration tests verify that no socket outlives a cancelled connect. */
    internal val clientState get() = client.state

    private val auth = username?.let { u ->
        com.hivemq.client.mqtt.mqtt5.message.auth.Mqtt5SimpleAuth.builder().username(u)
            .apply { password?.let { password(String(it).toByteArray()) } }.build()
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
                    properties = PropertyMapping.properties(p),
                ),
            )
        }
    }

    override suspend fun connect(): ConnectResult = try {
        val future = client.connectWith().cleanStart(true).sessionExpiryInterval(0).keepAlive(30)
            .apply { auth?.let(::simpleAuth) }
            .send()
        pendingConnect = future
        // await() cancels the future it waits on, but not HiveMQ's handshake; awaiting a copy keeps `future` observable for disconnect().
        val ack = future.thenApply { it }.await()
        connected.set(true)
        val r = ack.restrictions
        ConnectResult.Connected(BrokerCapabilities(PropertyMapping.qos(r.maximumQos), r.isRetainAvailable, r.maximumPacketSize.toLong()))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ConnectResult.Failed(ConnectError.from(e, profile.host, profile.port))
    }

    override suspend fun disconnect() {
        closing.set(true)
        connected.set(false)
        pendingConnect?.takeUnless { it.isDone }?.whenComplete { _, error -> if (error == null) client.disconnect() }
        runCatching { client.disconnect().await() }
    }

    override suspend fun subscribe(specs: List<SubscriptionSpec>): List<SubscribeOutcome> {
        val subscribe = com.hivemq.client.mqtt.mqtt5.message.subscribe.Mqtt5Subscribe.builder()
            .addSubscriptions(specs.map { Mqtt5Subscription.builder().topicFilter(it.filter).qos(PropertyMapping.mqttQos(it.qos)).build() })
            .build()
        val codes = try {
            client.subscribe(subscribe).await().reasonCodes
        } catch (e: Mqtt5SubAckException) {
            e.mqttMessage.reasonCodes
        }
        return specs.zip(codes) { spec, code ->
            when (code) {
                Mqtt5SubAckReasonCode.GRANTED_QOS_0, Mqtt5SubAckReasonCode.GRANTED_QOS_1, Mqtt5SubAckReasonCode.GRANTED_QOS_2 ->
                    SubscribeOutcome.Granted(spec.filter, app.mqttexplorer.core.Qos.of(code.code))
                else -> SubscribeOutcome.Refused(spec.filter, ReasonText.of(code))
            }
        }
    }

    override suspend fun unsubscribe(filters: List<String>): List<UnsubscribeOutcome> {
        val unsubscribe = com.hivemq.client.mqtt.mqtt5.message.unsubscribe.Mqtt5Unsubscribe.builder()
            .addTopicFilters(filters.map(MqttTopicFilter::of)).build()
        val codes = try {
            client.unsubscribe(unsubscribe).await().reasonCodes
        } catch (e: Mqtt5UnsubAckException) {
            e.mqttMessage.reasonCodes
        }
        return filters.zip(codes) { f, code ->
            if (code == Mqtt5UnsubAckReasonCode.SUCCESS || code == Mqtt5UnsubAckReasonCode.NO_SUBSCRIPTIONS_EXISTED) {
                UnsubscribeOutcome.Removed(f)
            } else {
                UnsubscribeOutcome.Refused(f, ReasonText.of(code))
            }
        }
    }
}
