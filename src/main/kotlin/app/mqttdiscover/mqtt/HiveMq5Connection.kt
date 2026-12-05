package app.mqttdiscover.mqtt

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.WillMessage
import com.hivemq.client.mqtt.MqttClient
import com.hivemq.client.mqtt.MqttClientTransportConfig
import com.hivemq.client.mqtt.MqttGlobalPublishFilter
import com.hivemq.client.mqtt.datatypes.MqttTopicFilter
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient
import com.hivemq.client.mqtt.mqtt5.datatypes.Mqtt5UserProperties
import com.hivemq.client.mqtt.mqtt5.datatypes.Mqtt5UserProperty
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5PubAckException
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5PubRecException
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5SubAckException
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5UnsubAckException
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5PayloadFormatIndicator
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5PublishBuilderBase
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5PublishResult
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5WillPublish
import com.hivemq.client.mqtt.mqtt5.message.subscribe.Mqtt5Subscription
import com.hivemq.client.mqtt.mqtt5.message.subscribe.suback.Mqtt5SubAckReasonCode
import com.hivemq.client.mqtt.mqtt5.message.unsubscribe.unsuback.Mqtt5UnsubAckReasonCode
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

    override suspend fun connect(mode: ConnectionAttemptMode): ConnectResult = try {
        val will = profile.will.toWill(MqttVersion.V5)
        val future = client.connectWith().cleanStart(
            profile.options.cleanStartFor(mode),
        ).sessionExpiryInterval(profile.options.sessionExpirySeconds).keepAlive(profile.options.keepAliveSeconds)
            .apply { auth?.let(::simpleAuth) }
            .apply { will?.let { willPublish(willPublish(it)) } }
            .send()
        pendingConnect = future
        // await() cancels the future it waits on, but not HiveMQ's handshake; awaiting a copy keeps `future` observable for disconnect().
        val ack = future.thenApply { it }.await()
        connected.set(true)
        val r = ack.restrictions
        ConnectResult.Connected(
            BrokerCapabilities(PropertyMapping.qos(r.maximumQos), r.isRetainAvailable, r.maximumPacketSize.toLong()),
            ack.isSessionPresent,
            ack.serverKeepAlive.let { if (it.isPresent) it.asInt else null },
            ack.sessionExpiryInterval.let { if (it.isPresent) it.asLong else null },
        )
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
                    SubscribeOutcome.Granted(spec.filter, app.mqttdiscover.core.Qos.of(code.code))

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

    override suspend fun publish(request: PublishRequest): PublishOutcome {
        val props = request.properties
        val publish = Mqtt5Publish.builder()
            .topic(request.topic)
            .qos(PropertyMapping.mqttQos(request.qos))
            .retain(request.retain)
            .payload(request.payload.copyBytes())
            .withProperties(props)
            .build()
        val result = try {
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
        result.error.orElse(null)?.let { error ->
            return when (error) {
                is Mqtt5PubAckException -> PublishOutcome.Refused(ReasonText.of(error.mqttMessage.reasonCode))

                is Mqtt5PubRecException -> PublishOutcome.Refused(ReasonText.of(error.mqttMessage.reasonCode))

                else -> if (PublishOutcome.isConnectionLoss(error)) {
                    PublishOutcome.ConnectionLost
                } else {
                    PublishOutcome.Refused(error.message ?: error.javaClass.simpleName)
                }
            }
        }
        return when (result) {
            is Mqtt5PublishResult.Mqtt5Qos2CompleteResult -> PublishOutcome.Acknowledged(
                "PUBREC/PUBCOMP ${ReasonText.of(result.pubComp.reasonCode)}",
            )

            is Mqtt5PublishResult.Mqtt5Qos2Result -> PublishOutcome.Acknowledged("PUBREC ${ReasonText.of(result.pubRec.reasonCode)}")

            is Mqtt5PublishResult.Mqtt5Qos1Result -> PublishOutcome.Acknowledged("PUBACK ${ReasonText.of(result.pubAck.reasonCode)}")

            else -> PublishOutcome.Submitted
        }
    }
}

/** MQTT 5 publish properties on a PUBLISH or Will builder; omitted values stay omitted. */
private fun <C : Mqtt5PublishBuilderBase.Complete<C>> C.withProperties(props: PublishProperties?): C {
    if (props == null) return this
    props.contentType?.let(::contentType)
    props.payloadFormat?.let {
        payloadFormatIndicator(
            if (it ==
                PayloadFormat.UTF_8
            ) {
                Mqtt5PayloadFormatIndicator.UTF_8
            } else {
                Mqtt5PayloadFormatIndicator.UNSPECIFIED
            },
        )
    }
    props.messageExpirySeconds?.let(::messageExpiryInterval) ?: noMessageExpiry()
    props.responseTopic?.let(::responseTopic)
    props.correlationData?.let { correlationData(it.copyBytes()) }
    if (props.userProperties.isNotEmpty()) {
        userProperties(Mqtt5UserProperties.of(props.userProperties.map { Mqtt5UserProperty.of(it.name, it.value) }))
    }
    return this
}

private fun willPublish(will: WillMessage): Mqtt5WillPublish {
    val r = will.request
    return Mqtt5WillPublish.builder().topic(r.topic).qos(PropertyMapping.mqttQos(r.qos)).retain(r.retain).payload(r.payload.copyBytes())
        .withProperties(r.properties)
        .apply { will.delaySeconds?.let(::delayInterval) }
        .build()
}
