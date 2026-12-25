package app.mqttdiscover

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.mqtt.SubscriptionStatus
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.publisher.SendResult
import app.mqttdiscover.testing.HiveMqTlsBroker
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.testing.use
import app.mqttdiscover.ui.publish.PublishTarget
import app.mqttdiscover.workspace.WorkspaceRuntime
import com.hivemq.client.mqtt.datatypes.MqttQos
import com.hivemq.client.mqtt.mqtt5.Mqtt5BlockingClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.TestInstance
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** §9: environment switches never mix data or destinations; §15: reconnect is bounded and re-subscribes. */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IsolationIT {
    private val dir: Path = Files.createTempDirectory("isolation")
    private val pki = TestPki(dir)
    private val client = HiveMqTlsBroker.clientFiles(pki)
    private val brokerA = HiveMqTlsBroker(pki)
    private val brokerB = HiveMqTlsBroker(pki)

    @BeforeAll
    fun start() {
        brokerA.start()
        brokerB.start()
    }

    @AfterAll
    fun stop() {
        brokerA.close()
        brokerB.close()
    }

    private fun profile(id: String, broker: HiveMqTlsBroker, filter: String) = EnvironmentProfile(
        id, "env-$id", broker.host, broker.port, "iso-$id-${System.nanoTime()}", MqttVersion.V5,
        TrustConfig.CaFile(pki.caPem), IdentityReference.PemFiles(client.cert, client.key), null,
        listOf(SubscriptionSpec(filter, Qos.AT_LEAST_ONCE)),
    )

    private fun graph() = AppGraph(configFile = dir.resolve("profiles-${System.nanoTime()}.json"), reportPath = null, autoConnect = false)

    private suspend fun WorkspaceRuntime.awaitState(timeout: Duration = 20.seconds, p: (ConnectionState) -> Boolean) =
        withTimeout(timeout) { connections.state.first(p) }

    private suspend fun WorkspaceRuntime.awaitActiveSubscriptions(timeout: Duration = 20.seconds) = withTimeout(timeout) {
        subscriptions.subscriptions.first { s -> s.isNotEmpty() && s.all { it.status is SubscriptionStatus.Active } }
    }

    private suspend fun WorkspaceRuntime.connectTo(p: EnvironmentProfile) {
        subscriptions.load(p.subscriptions)
        connections.connect(p)
        awaitState { it is ConnectionState.Connected && it.profileId == p.id }
        awaitActiveSubscriptions()
    }

    /** Publishes [prefix]/dev-N at about 100 msg/s on [broker] until [stop] returns true. */
    private fun traffic(broker: HiveMqTlsBroker, prefix: String, stop: () -> Boolean) = thread(isDaemon = true) {
        broker.helperClient().use { h ->
            var i = 0
            while (!stop()) {
                h.publishWith().topic("$prefix/dev-${i++ % 50}").payload("v$i".toByteArray()).send()
                Thread.sleep(10)
            }
        }
    }

    private fun topLevel(g: WorkspaceRuntime): Set<String> = runBlocking { g.stateOwner.withState { index.root.children.keys.toSet() } }

    @Test
    fun `rapid profile switching never mixes trees, history or callbacks`(): Unit = runBlocking {
        val a = profile("a", brokerA, "a/#")
        val b = profile("b", brokerB, "b/#")
        val done = java.util.concurrent.atomic.AtomicBoolean()
        val ta = traffic(brokerA, "a") { done.get() }
        val tb = traffic(brokerB, "b") { done.get() }
        val app = graph()
        val g = app.createWorkspace(a.id)
        val violations = Collections.synchronizedList(mutableListOf<String>())
        val byGeneration = Collections.synchronizedMap(mutableMapOf<Generation, MutableSet<String>>())
        val watcher = CoroutineScope(Dispatchers.Default)
        try {
            g.connectTo(a)
            watcher.launch {
                g.uiBridge.revisions.collect { rev ->
                    val prefixes = rev.rows.map { it.path.substringBefore('/') }.toSet()
                    if (prefixes.size > 1) violations += "revision ${rev.revision} mixes $prefixes"
                    val seen = byGeneration.getOrPut(rev.generation) { mutableSetOf() }.apply { addAll(prefixes) }
                    if (seen.size > 1) violations += "generation ${rev.generation} showed $seen"
                }
            }
            watcher.launch {
                while (isActive) {
                    val (tree, history) = g.stateOwner.withState {
                        index.root.children.keys.toSet() to index.root.children.keys.flatMap { top ->
                            (0 until 50).flatMap { history.forTopic("$top/dev-$it") }.map { it.topic.substringBefore('/') }
                        }.toSet()
                    }
                    if (tree.size > 1 || history.size > 1 || (tree.isNotEmpty() && history.isNotEmpty() && tree != history)) {
                        violations += "workspace tree=$tree history=$history"
                    }
                    delay(25)
                }
            }
            repeat(20) { i ->
                val next = if (i % 2 == 0) b else a
                g.connections.switchTo(next)
                g.subscriptions.load(next.subscriptions)
                delay(500)
            }
            // The last switch went to a.
            g.awaitState { it is ConnectionState.Connected && it.profileId == "a" }
            g.awaitActiveSubscriptions()
            withTimeout(10.seconds) { while (topLevel(g) != setOf("a")) delay(50) }
            delay(1_000)
            assertEquals(setOf("a"), topLevel(g))
            assertEquals(emptyList(), violations.toList())
        } finally {
            done.set(true)
            watcher.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            app.shutdown()
            ta.join(5_000)
            tb.join(5_000)
        }
    }

    @Test
    fun `draft from A is never published to B`(): Unit = runBlocking {
        val a = profile("a", brokerA, "a/#")
        val b = profile("b", brokerB, "b/#")
        val app = graph()
        val g = app.createWorkspace(a.id)
        val received = Collections.synchronizedList(mutableListOf<String>())
        app.settings.saveProfiles(listOf(a.copy(name = "env-a"), b.copy(name = "env-b")), null)
        val spy: Mqtt5BlockingClient = brokerB.helperClient()
        try {
            spy.subscribeWith().topicFilter("#").send()
            val publishes = spy.publishes(com.hivemq.client.mqtt.MqttGlobalPublishFilter.ALL)
            val reader = thread(isDaemon = true) {
                while (!Thread.currentThread().isInterrupted) {
                    runCatching { publishes.receive(100, TimeUnit.MILLISECONDS).ifPresent { received += it.topic.toString() } }
                }
            }
            g.connectTo(a)
            brokerA.helperClient().use {
                it.publishWith().topic("a/source").qos(MqttQos.AT_LEAST_ONCE).payload("from-a".toByteArray()).send()
            }
            val source = withTimeout(10.seconds) {
                var r = g.stateOwner.withState { history.forTopic("a/source").firstOrNull() }
                while (r == null) {
                    delay(50)
                    r = g.stateOwner.withState { history.forTopic("a/source").firstOrNull() }
                }
                r
            }
            val connected = g.connections.state.value as ConnectionState.Connected
            g.publisher.setTarget(PublishTarget("a", "env-a", a.host, MqttVersion.V5, true, connected.capabilities))
            g.publisher.copyFrom(source)
            val draftA = g.publisher.draft.value
            assertEquals("a", draftA.profileId)

            g.connections.switchTo(b)
            // Racing the switch: either refused, or sent on A's captured connection; never on B.
            val raced = g.publishService.send(draftA, MqttVersion.V5)
            g.subscriptions.load(b.subscriptions)
            g.awaitState { it is ConnectionState.Connected && it.profileId == "b" }
            val bConnected = g.connections.state.value as ConnectionState.Connected
            g.publisher.setTarget(PublishTarget("b", "env-b", b.host, MqttVersion.V5, true, bConnected.capabilities))
            g.publisher.send()
            val after = g.publishService.send(draftA, MqttVersion.V5)
            assertIs<SendResult.Blocked>(after)
            assertEquals("Not sent: env-a is no longer the active environment.", after.message)
            assertEquals("b", g.publisher.draft.value.profileId, "the A draft is discarded with the workspace")
            delay(3_000)
            assertEquals(emptyList(), received.filter { it.startsWith("a/") }, "raced send was $raced")
            reader.interrupt()
        } finally {
            spy.disconnect()
            app.shutdown()
        }
    }

    @Test
    fun `network drop and resume reconnects with backoff and re-subscribes`(): Unit = runBlocking {
        val a = profile("a", brokerA, "a/#")
        brokerA.helperClient().use { h ->
            (1..10).forEach {
                h.publishWith().topic("a/r/$it").retain(true).qos(MqttQos.AT_LEAST_ONCE).payload("r$it".toByteArray()).send()
            }
        }
        val app = graph()
        val g = app.createWorkspace(a.id)
        val states = Collections.synchronizedList(mutableListOf<ConnectionState>())
        val watcher = CoroutineScope(Dispatchers.Default).launch { g.connections.state.collect { states += it } }
        try {
            g.connectTo(a)
            withTimeout(10.seconds) { while (g.uiBridge.revisions.value.totalTopics < 10) delay(50) }
            val generation = g.connections.generation.value
            brokerA.pause()
            try {
                // Keep-alive is 30 s, so the client notices the dead link after about 45 s; the attempts then time out.
                g.awaitState(120.seconds) { it is ConnectionState.Reconnecting && it.attempt >= 2 }
            } finally {
                brokerA.unpause()
            }
            g.awaitState(60.seconds) { it is ConnectionState.Connected }
            g.awaitActiveSubscriptions()
            withTimeout(10.seconds) { while (g.stateOwner.withState { index.root.messageCount } < 20) delay(50) }
            delay(500)
            assertEquals(generation, g.connections.generation.value, "a reconnect keeps the workspace")
            assertEquals(10, g.uiBridge.revisions.value.totalTopics, "retained values arrive again on the same topics, no duplicate tree")
            val attempts = states.filterIsInstance<ConnectionState.Reconnecting>()
            assertEquals((1..attempts.size).toList(), attempts.map { it.attempt }, "one attempt at a time, counted up")
            assertEquals(attempts.map { it.nextAttemptInMs }.sorted(), attempts.map { it.nextAttemptInMs }, "backoff never shrinks")
            assertTrue(attempts.size <= 10)
        } finally {
            watcher.cancel()
            app.shutdown()
        }
    }

    @Test
    fun `broker restart during retained burst recovers`(): Unit = runBlocking {
        val restartPki = TestPki(Files.createTempDirectory("restart"))
        val files = HiveMqTlsBroker.clientFiles(restartPki)
        HiveMqTlsBroker(restartPki, fixedPorts = true).start().use { broker ->
            val p = EnvironmentProfile(
                "r", "env-r", broker.host, broker.port, "iso-restart", MqttVersion.V5, TrustConfig.CaFile(restartPki.caPem),
                IdentityReference.PemFiles(files.cert, files.key), null, listOf(SubscriptionSpec("burst/#", Qos.AT_LEAST_ONCE)),
            )
            broker.helperClient().use { h ->
                val async = h.toAsync()
                (0 until 20_000).map { i ->
                    async.publishWith().topic(
                        "burst/b-${i / 100}/t-$i",
                    ).retain(true).qos(MqttQos.AT_LEAST_ONCE).payload(ByteArray(256)).send()
                }.forEach { it.join() }
            }
            val app = graph()
            val g = app.createWorkspace(p.id)
            try {
                g.subscriptions.load(p.subscriptions)
                g.connections.connect(p)
                withTimeout(30.seconds) { while (app.callbackRate.snapshot().total < 2_000) delay(1) }
                broker.crash()
                g.awaitState(30.seconds) { it is ConnectionState.Reconnecting }
                val atDrop = app.callbackRate.snapshot().total
                assertTrue(atDrop < 20_000, "the crash must cut the first burst short, but $atDrop deliveries had arrived")
                g.awaitState(90.seconds) { it is ConnectionState.Connected }
                g.awaitActiveSubscriptions(30.seconds)
                withTimeout(30.seconds) { while (g.stateOwner.processedCount < atDrop) delay(50) }
                g.uiBridge.tickNow()
                val topicsBefore = g.uiBridge.revisions.value.totalTopics
                // This broker keeps retained messages in memory only, so fresh ones prove that ingress and subscriptions are back.
                broker.helperClient().use { h ->
                    val async = h.toAsync()
                    (0 until 1_000).map { i ->
                        async.publishWith().topic("burst/after/t-$i").retain(true).qos(MqttQos.AT_LEAST_ONCE).payload(ByteArray(256)).send()
                    }.forEach { it.join() }
                }
                withTimeout(60.seconds) { while (g.uiBridge.revisions.value.totalTopics < topicsBefore + 1_000) delay(100) }
                withTimeout(30.seconds) {
                    while (g.stateOwner.processedCount < app.callbackRate.snapshot().total) delay(100)
                }
                g.uiBridge.tickNow()
                val rev = g.uiBridge.revisions.value
                assertEquals(topicsBefore + 1_000, rev.totalTopics, "pre-crash topics stay, and each new one appears once")
                assertEquals(0, rev.status.ingressLoss)
                assertNull(rev.status.countsIncompleteSince)
                assertEquals(app.callbackRate.snapshot().total, rev.status.processed, "every callback delivery was processed once")
                assertEquals(rev.status.processed, rev.totalMessages, "tree counts match processed deliveries")
            } finally {
                app.shutdown()
            }
        }
    }

    @Test
    fun `user disconnect during reconnect stops retries`(): Unit = runBlocking {
        val b = profile("b", brokerB, "b/#")
        val app = graph()
        val g = app.createWorkspace(b.id)
        val states = Collections.synchronizedList(mutableListOf<ConnectionState>())
        try {
            g.connectTo(b)
            brokerB.pause()
            try {
                g.awaitState(120.seconds) { it is ConnectionState.Reconnecting }
                g.connections.disconnect()
                g.awaitState { it == ConnectionState.Disconnected }
            } finally {
                brokerB.unpause()
            }
            val watcher = CoroutineScope(Dispatchers.Default).launch { g.connections.state.collect { states += it } }
            delay(15_000)
            watcher.cancel()
            assertEquals(listOf<ConnectionState>(ConnectionState.Disconnected), states.distinct())
            assertNull(g.connections.activeConnection)
        } finally {
            app.shutdown()
        }
    }
}
