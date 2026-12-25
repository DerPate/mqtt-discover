package app.mqttdiscover.workspace

import app.mqttdiscover.AppGraph
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.ProfileLoadResult
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Settings
import app.mqttdiscover.profiles.SettingsStore
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.tour.TourSample
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class WorkspaceRegistryTest {
    @TempDir lateinit var dir: Path

    private fun profile(id: String) =
        EnvironmentProfile(id, id, "localhost", 1883, id, MqttVersion.V5, null, null, null, emptyList(), security = SecurityMode.NONE)

    private fun document(vararg ids: String) = Settings(profiles = ids.map(::profile), lastActiveProfileId = null)

    @Test
    fun `the sample workspace opens with no saved profiles and is focused when opened again`(): Unit = runBlocking {
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = FakeBroker())
        try {
            val registry = graph.workspaces
            registry.restore(document())
            val sample = registry.openSample()
            assertEquals(TourSample.PROFILE_ID, sample.profileId)
            assertEquals(sample.id, registry.state.value.selected)
            assertSame(sample, registry.openSample())
            assertEquals(1, registry.state.value.descriptors.size)
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `the sample workspace opens even when four workspaces are open`(): Unit = runBlocking {
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = FakeBroker())
        try {
            val registry = graph.workspaces
            registry.restore(document("a", "b", "c", "d").copy(workspaces = emptyList()))
            listOf("a", "b", "c", "d").forEach { assertIs<OpenResult.Opened>(registry.open(it)) }
            val sample = registry.openSample()
            assertEquals(sample.id, registry.state.value.selected)
            assertEquals(5, registry.state.value.descriptors.size)
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun openingAndSelectingBDoesNotDisconnectA(): Unit = runBlocking {
        val broker = FakeBroker()
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = broker)
        try {
            val registry = graph.workspaces
            registry.restore(document("a", "b", "c", "d", "e").copy(workspaces = emptyList()))
            val a = assertIs<OpenResult.Opened>(registry.open("a")).runtime
            a.connections.connect(profile("a"))
            withTimeout(5.seconds) { a.connections.state.first { it is ConnectionState.Connected } }
            val b = assertIs<OpenResult.Opened>(registry.open("b")).runtime
            assertEquals(b.id, registry.state.value.selected)
            assertFalse(broker.last.disconnected)
            assertSame(a, assertIs<OpenResult.AlreadyOpen>(registry.open("a")).runtime)
            assertEquals(a.id, registry.state.value.selected)
            assertIs<OpenResult.Opened>(registry.open("c"))
            assertIs<OpenResult.Opened>(registry.open("d"))
            assertIs<OpenResult.CapacityReached>(registry.open("e"))
            assertIs<OpenResult.MissingProfile>(registry.open("unknown"))

            registry.select(a.id)
            registry.close(a.id)
            assertTrue(broker.last.disconnected)
            assertEquals(b.id, registry.state.value.selected)
            assertNull(registry.get(a.id))
            val reopened = assertIs<OpenResult.Opened>(registry.open("a")).runtime
            assertNotEquals(a.id, reopened.id)
            for (descriptor in registry.state.value.descriptors) registry.close(descriptor.id)
            assertNull(registry.state.value.selected)
            assertTrue(registry.state.value.descriptors.isEmpty())
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `restore skips missing profiles and opens the others disconnected`() {
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null)
        try {
            val previous = WorkspaceDescriptor(WorkspaceId("previous-run"), "b")
            val missing = WorkspaceDescriptor(WorkspaceId("missing-tab"), "missing")
            val written = document("a", "b").copy(workspaces = listOf(missing, previous), lastActiveProfileId = "b")
            val store = SettingsStore(dir.resolve("profiles.json"))
            store.save(written)
            val read = assertIs<ProfileLoadResult.Loaded>(store.load()).settings
            assertEquals(written.workspaces, read.workspaces)
            assertEquals(listOf("missing"), graph.workspaces.restore(read))
            val selected = graph.workspaces.state.value
            val visible = selected.descriptors.single()
            assertEquals("b", visible.profileId)
            assertEquals(visible.id, selected.selected)
            assertNotEquals(previous.id, visible.id)
            val runtime = graph.workspaces.get(visible.id)!!
            assertEquals(ConnectionState.Disconnected, runtime.connections.state.value)
            assertEquals(0, runtime.uiBridge.revisions.value.totalTopics)
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `restore distinguishes legacy last active profile from a deliberately empty workspace list`() {
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null)
        try {
            val legacy = document("a").copy(lastActiveProfileId = "a")
            graph.workspaces.restore(legacy)
            assertEquals("a", graph.workspaces.state.value.descriptors.single().profileId)
            val another = WorkspaceRegistry(graph::createWorkspace)
            another.restore(legacy.copy(workspaces = emptyList()))
            assertTrue(another.state.value.descriptors.isEmpty())
        } finally {
            graph.shutdown()
        }
    }
}
