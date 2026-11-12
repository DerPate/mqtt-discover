package app.mqttdiscover.ui.tree

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.mqtt.MqttConnection
import app.mqttdiscover.publisher.ClearBatch
import app.mqttdiscover.publisher.ClearTarget
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TreeActionsTest {
    private fun conn() = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(MqttConnection::class.java)) { _, m, _ ->
        if (m.name == "getVersion") MqttVersion.V5 else error("unused")
    } as MqttConnection

    private val old = ClearTarget("1", "prod-eu", Generation(1), conn())
    private val finished = ClearBatch.Finished(
        old,
        3,
        1,
        listOf("b" to "Not authorized (0x87)"),
        emptyList(),
        listOf("c"),
        false,
        listOf("b", "c"),
    )

    @Test
    fun `retry goes to the current connection of the same environment`() {
        val reconnected = ClearTarget("1", "prod-eu", Generation(1), conn())
        assertEquals(reconnected, TreeActions.retryTarget(reconnected, finished))
    }

    @Test
    fun `no retry after an environment switch or while disconnected`() {
        assertNull(TreeActions.retryTarget(ClearTarget("2", "staging", Generation(2), conn()), finished))
        assertNull(TreeActions.retryTarget(null, finished))
    }

    @Test
    fun `menu hint`() {
        assertEquals("147 topics including those below", TreeActions.hint(147))
        assertEquals("1 topic", TreeActions.hint(1))
        assertEquals("No topics with messages", TreeActions.hint(0))
    }
}
