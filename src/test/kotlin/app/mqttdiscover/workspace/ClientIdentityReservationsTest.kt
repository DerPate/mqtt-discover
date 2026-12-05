package app.mqttdiscover.workspace

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ClientIdentityReservationsTest {
    @Test
    fun simultaneousConnectAndRecoveryShareAtomicIdentityReservations() {
        val pool = ClientIdentityReservations()
        val a = WorkspaceId("a")
        val b = WorkspaceId("b")
        val key = BrokerClientKey.of("BROKER.Test.", 1883, "collector")
        val equivalent = BrokerClientKey.of("broker.test", 1883, "collector")
        val ready = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { threads ->
            val first = threads.submit<IdentityLease?> {
                ready.await()
                pool.tryAcquire(a, key)
            }
            val second = threads.submit<IdentityLease?> {
                ready.await()
                pool.tryAcquire(b, equivalent)
            }
            ready.countDown()
            val winner = listOf(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS)).filterNotNull().single()
            val loser = if (winner.owner == a) b else a
            assertEquals(winner.owner, pool.owner(equivalent))
            val replacement = assertNotNull(pool.tryAcquire(winner.owner, key))
            winner.close()
            assertNull(pool.tryAcquire(loser, key))
            replacement.close()
            assertNotNull(pool.tryAcquire(loser, key)).close()
            assertNull(pool.owner(equivalent))
        }
    }

    @Test
    fun `IPv6 literal normalization does not change client ID casing`() {
        assertEquals(BrokerClientKey.of("[0:0:0:0:0:0:0:1]", 1883, "Id"), BrokerClientKey.of("::1", 1883, "Id"))
        val pool = ClientIdentityReservations()
        assertNotNull(pool.tryAcquire(WorkspaceId("a"), BrokerClientKey.of("::1", 1883, "Id"))).use {
            assertNotNull(pool.tryAcquire(WorkspaceId("b"), BrokerClientKey.of("::1", 1883, "id"))).close()
        }
    }
}
