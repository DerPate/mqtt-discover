package app.mqttdiscover.workspace

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext

/** Schedules bounded, best-effort reclaim on another workspace's owner (design §3.9). */
class WorkspacePressureCoordinator {
    private class Target(val id: WorkspaceId, val requests: Channel<Long>)

    private val targets = CopyOnWriteArrayList<Target>()
    private val turn = AtomicLong()

    internal fun register(id: WorkspaceId, scope: CoroutineScope, dispatcher: CoroutineContext, reclaim: (Long) -> Unit): AutoCloseable {
        val requests = Channel<Long>(Channel.CONFLATED)
        val target = Target(id, requests)
        targets += target
        val job = scope.launch(dispatcher.minusKey(Job)) {
            for (bytes in requests) reclaim(bytes)
        }
        job.invokeOnCompletion {
            targets -= target
            requests.cancel()
        }
        return AutoCloseable {
            targets -= target
            requests.cancel()
            job.cancel()
        }
    }

    fun requestReclaim(requester: WorkspaceId, bytes: Long) {
        if (bytes <= 0) return
        val others = targets.filter { it.id != requester }
        if (others.isEmpty()) return
        val start = Math.floorMod(turn.getAndIncrement(), others.size)
        for (i in others.indices) {
            val target = others[(start + i) % others.size]
            if (target.requests.trySend(minOf(bytes, MAX_REQUEST_BYTES)).isSuccess) return
        }
    }

    private companion object {
        const val MAX_REQUEST_BYTES = 26_214_400L
    }
}
