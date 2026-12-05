package app.mqttdiscover.mqtt

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.profiles.EnvironmentProfile
import com.hivemq.client.mqtt.MqttClient
import com.hivemq.client.mqtt.MqttClientTransportConfig
import com.hivemq.client.mqtt.MqttGlobalPublishFilter
import com.hivemq.client.mqtt.datatypes.MqttTopicFilter
import com.hivemq.client.mqtt.mqtt3.Mqtt3AsyncClient
import com.hivemq.client.mqtt.mqtt3.exceptions.Mqtt3SubAckException
import com.hivemq.client.mqtt.mqtt3.message.auth.Mqtt3SimpleAuth
import com.hivemq.client.mqtt.mqtt3.message.publish.Mqtt3Publish
import com.hivemq.client.mqtt.mqtt3.message.subscribe.Mqtt3Subscribe
import com.hivemq.client.mqtt.mqtt3.message.subscribe.Mqtt3Subscription
import com.hivemq.client.mqtt.mqtt3.message.subscribe.suback.Mqtt3SubAckReturnCode
import com.hivemq.client.mqtt.mqtt3.message.unsubscribe.Mqtt3Unsubscribe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.future.await
import java.time.Instant
import java.util.concurrent.CompletableFuture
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

    @Volatile
    private var pendingConnect: CompletableFuture<*>? = null

    private val client: Mqtt3AsyncClient = MqttClient.builder().useMqttVersion3()
        .identifier(profile.clientId)
        .transportConfig(transport)
        .addDisconnectedListener { ctx ->
            if (connected.getAndSet(false) && !closing.get()) listener.onConnectionLost(ctx.cause)
        }
        .buildAsync()

    /** Test hook: lets integration tests verify that no socket outlives a cancelled connect. */
    internal val clientState get() = client.state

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

    override suspend fun connect(mode: ConnectionAttemptMode): ConnectResult = try {
        val will = profile.will.toWill(MqttVersion.V3_1_1)?.request
        val future = client.connectWith().cleanSession(profile.options.cleanSession).keepAlive(profile.options.keepAliveSeconds).apply {
            auth?.let(::simpleAuth)
            will?.let {
                willPublish(
                    Mqtt3Publish.builder().topic(
                        it.topic,
                    ).qos(PropertyMapping.mqttQos(it.qos)).retain(it.retain).payload(it.payload.copyBytes()).build(),
                )
            }
        }.send()
        pendingConnect = future
        // await() cancels the future it waits on, but not HiveMQ's handshake; awaiting a copy keeps `future` observable for disconnect().
        val ack = future.thenApply { it }.await()
        connected.set(true)
        ConnectResult.Connected(BrokerCapabilities(null, null, null), sessionPresent = ack.isSessionPresent)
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
        val subscribe = Mqtt3Subscribe.builder()
            .addSubscriptions(specs.map { Mqtt3Subscription.builder().topicFilter(it.filter).qos(PropertyMapping.mqttQos(it.qos)).build() })
            .build()
        val codes = try {
            client.subscribe(subscribe).await().returnCodes
        } catch (e: Mqtt3SubAckException) {
            e.mqttMessage.returnCodes
        }
        return specs.zip(codes) { spec, code ->
            if (code == Mqtt3SubAckReturnCode.FAILURE) {
                SubscribeOutcome.Refused(spec.filter, "Refused by broker (SUBACK 0x80)")
            } else {
                SubscribeOutcome.Granted(spec.filter, Qos.of(code.code))
            }
        }
    }

    override suspend fun unsubscribe(filters: List<String>): List<UnsubscribeOutcome> {
        client.unsubscribe(Mqtt3Unsubscribe.builder().addTopicFilters(filters.map(MqttTopicFilter::of)).build()).await()
        return filters.map(UnsubscribeOutcome::Removed)
    }

    /** MQTT 3.1.1 has no reason codes and no properties; [PublishRequest.properties] is ignored by contract (validated as absent). */
    override suspend fun publish(request: PublishRequest): PublishOutcome {
        val publish = Mqtt3Publish.builder()
            .topic(request.topic)
            .qos(PropertyMapping.mqttQos(request.qos))
            .retain(request.retain)
            .payload(request.payload.copyBytes())
            .build()
        try {
            client.publish(publish).thenApply { it }.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return if (PublishOutcome.isConnectionLoss(e)) {
                PublishOutcome.ConnectionLost
            } else {
                PublishOutcome.Refused(e.message ?: e.javaClass.simpleName)
            }
        }
        return when (request.qos) {
            app.mqttdiscover.core.Qos.AT_MOST_ONCE -> PublishOutcome.Submitted
            app.mqttdiscover.core.Qos.AT_LEAST_ONCE -> PublishOutcome.Acknowledged("PUBACK received")
            app.mqttdiscover.core.Qos.EXACTLY_ONCE -> PublishOutcome.Acknowledged("PUBREC received")
        }
    }
}
