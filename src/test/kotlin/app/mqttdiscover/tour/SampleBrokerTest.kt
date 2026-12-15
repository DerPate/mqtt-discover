package app.mqttdiscover.tour

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.mqtt.ConnectResult
import app.mqttdiscover.mqtt.ConnectionListener
import app.mqttdiscover.mqtt.MqttConnection
import app.mqttdiscover.mqtt.PublishOutcome
import app.mqttdiscover.mqtt.PublishRequest
import app.mqttdiscover.mqtt.SubscribeOutcome
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SampleBrokerTest {
    private val received = CopyOnWriteArrayList<MessageRecord>()
    private val listener = object : ConnectionListener {
        override fun onMessage(record: MessageRecord) {
            received += record
        }

        override fun onConnectionLost(cause: Throwable?) = Unit
    }
    private val connection: MqttConnection =
        SampleBroker(intervalMillis = 20).create(TourSample.profile, null, Generation(1), null, null, listener)

    @AfterTest
    fun close() = runBlocking { connection.disconnect() }

    @Test
    fun `connects without a network and grants subscriptions`() = runBlocking {
        assertIs<ConnectResult.Connected>(connection.connect())
        val outcomes = connection.subscribe(
            listOf(SubscriptionSpec("#", Qos.AT_MOST_ONCE), SubscriptionSpec("fleet/+/gps", Qos.AT_LEAST_ONCE)),
        )
        assertEquals(
            listOf(SubscribeOutcome.Granted("#", Qos.AT_MOST_ONCE), SubscribeOutcome.Granted("fleet/+/gps", Qos.AT_LEAST_ONCE)),
            outcomes,
        )
    }

    @Test
    fun `delivers one retained message per sample topic, then live ones`() = runBlocking {
        connection.connect()
        connection.subscribe(listOf(SubscriptionSpec("plant/#", Qos.AT_MOST_ONCE)))
        withTimeout(2_000) { while (received.none { !it.retain }) delay(10) }
        val retained = received.takeWhile { it.retain }
        assertEquals(16, retained.size)
        assertEquals(16, retained.map { it.topic }.distinct().size)
        assertTrue(received.all { it.topic.startsWith("plant/") }, "only topics matching the filter")
        assertTrue(received.all { it.generation == Generation(1) && it.payload != null })
    }

    @Test
    fun `stops delivering after disconnect`() = runBlocking {
        connection.connect()
        connection.subscribe(listOf(SubscriptionSpec("#", Qos.AT_MOST_ONCE)))
        withTimeout(2_000) { while (received.none { !it.retain }) delay(10) }
        connection.disconnect()
        val count = received.size
        delay(200)
        assertEquals(count, received.size)
    }

    @Test
    fun `publish succeeds and delivers nothing`() = runBlocking {
        connection.connect()
        val outcome = connection.publish(PublishRequest("plant/cmd", Payload.utf8("{}"), Qos.AT_MOST_ONCE, false, null))
        assertEquals(PublishOutcome.Submitted, outcome)
        delay(100)
        assertTrue(received.isEmpty())
    }
}
