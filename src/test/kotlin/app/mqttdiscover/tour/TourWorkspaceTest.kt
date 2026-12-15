package app.mqttdiscover.tour

import app.mqttdiscover.AppGraph
import app.mqttdiscover.profiles.ProfilesDocument
import app.mqttdiscover.testing.FakeBroker
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertTrue

class TourWorkspaceTest {
    @TempDir lateinit var dir: Path

    @Test
    fun `the sample workspace receives sample topics without the real connection factory`(): Unit = runBlocking {
        val broker = FakeBroker()
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = broker)
        try {
            graph.workspaces.restore(ProfilesDocument(profiles = emptyList(), lastActiveProfileId = null))
            val sample = graph.workspaces.openSample()
            sample.initializeProfile(TourSample.profile, connect = true)
            withTimeout(5_000) { while (sample.uiBridge.revisions.value.status.processed == 0L) delay(20) }
            assertTrue(broker.connections.isEmpty(), "the real factory is never asked")
        } finally {
            graph.shutdown()
        }
    }
}
