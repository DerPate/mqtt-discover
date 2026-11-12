package app.mqttdiscover.publisher

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.mqtt.ConnectResult
import app.mqttdiscover.mqtt.ConnectionListener
import app.mqttdiscover.mqtt.ConnectionManager
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.mqtt.HiveMqConnectionFactory
import app.mqttdiscover.mqtt.PublishRequest
import app.mqttdiscover.mqtt.SessionSecrets
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.runtime.TopicIndex
import app.mqttdiscover.runtime.TopicScope
import app.mqttdiscover.runtime.rec
import app.mqttdiscover.testing.HiveMqTlsBroker
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.tls.TlsMaterialLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.TestInstance
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RetainedClearIT {
    private val pki = TestPki(Files.createTempDirectory("pki"))
    private val broker = HiveMqTlsBroker(pki)
    private val loader = TlsMaterialLoader()
    private val factory = HiveMqConnectionFactory()

    @BeforeAll fun start() {
        broker.start()
    }

    @AfterAll fun stop() {
        broker.stop()
    }

    private val identity by lazy { HiveMqTlsBroker.clientFiles(pki).let { IdentityReference.PemFiles(it.cert, it.key) } }

    private fun profile() = EnvironmentProfile(
        "p", "test", broker.host, broker.port, "rc-" + System.nanoTime(), MqttVersion.V5,
        TrustConfig.CaFile(pki.caPem), identity, null, emptyList(),
    )

    private class Inbox : ConnectionListener {
        val records = Channel<MessageRecord>(Channel.UNLIMITED)
        override fun onMessage(record: MessageRecord) {
            records.trySend(record)
        }
        override fun onConnectionLost(cause: Throwable?) = Unit
    }

    /** Topics a new subscriber to [filter] receives as non-empty retained messages. */
    private suspend fun retainedFor(filter: String): Set<String> {
        val inbox = Inbox()
        val p = profile()
        val c = factory.create(p, loader.load(p, null), Generation(1), null, null, inbox)
        c.connect().let { assertIs<ConnectResult.Connected>(it, "$it") }
        try {
            c.subscribe(listOf(SubscriptionSpec(filter, Qos.AT_LEAST_ONCE)))
            val out = HashSet<String>()
            withTimeoutOrNull(2_000) {
                while (true) inbox.records.receive().takeIf { it.retain && it.payloadSize > 0 }?.let { out += it.topic }
            }
            return out
        } finally {
            c.disconnect()
        }
    }

    @Test
    fun `retained messages under a branch are gone for a fresh subscriber`() = runBlocking {
        val p = profile()
        val seed = factory.create(p, loader.load(p, null), Generation(1), null, null, Inbox())
        seed.connect().let { assertIs<ConnectResult.Connected>(it, "$it") }
        val topics = listOf("it/old/a", "it/old/b/c", "it/keep")
        topics.forEach { seed.publish(PublishRequest(it, Payload.utf8("""{"v":1}"""), Qos.AT_LEAST_ONCE, true, null)) }
        seed.disconnect()
        assertEquals(topics.toSet(), retainedFor("it/#"))

        val index = TopicIndex(RuntimeLimits())
        topics.forEach { index.apply(rec(it, """{"v":1}""")) }
        val scope = TopicScope.collect(index, listOf("it/old"))
        assertEquals(listOf("it/old/a", "it/old/b/c"), scope.topics)

        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val connections = ConnectionManager(factory, loader, SessionSecrets(), appScope)
            connections.connect(p)
            withTimeout(15_000) { connections.state.first { it is ConnectionState.Connected } }
            val service = RetainedClearService(connections, appScope, DraftFactory(RuntimeLimits()), { "test" })
            assertTrue(service.start(service.captureTarget()!!, scope.topics))
            val done = withTimeout(15_000) { service.batch.first { it is ClearBatch.Finished } as ClearBatch.Finished }
            assertEquals(2, done.sent)
            connections.disconnect()
        } finally {
            appScope.cancel()
        }

        assertEquals(setOf("it/keep"), retainedFor("it/#"))
    }
}
