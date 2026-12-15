package app.mqttdiscover.workspace

import app.mqttdiscover.profiles.ProfilesDocument
import app.mqttdiscover.tour.TourSample
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface OpenResult {
    data class Opened(val runtime: WorkspaceRuntime) : OpenResult
    data class AlreadyOpen(val runtime: WorkspaceRuntime) : OpenResult
    data object CapacityReached : OpenResult
    data object MissingProfile : OpenResult
}

data class WorkspaceRegistryState(
    val descriptors: List<WorkspaceDescriptor> = emptyList(),
    val selected: WorkspaceId? = null,
    val closing: Set<WorkspaceId> = emptySet(),
)

/** Owns tab order and selection. Connections remain owned by their runtimes. */
class WorkspaceRegistry internal constructor(private val create: (String) -> WorkspaceRuntime) {
    private val runtimes = LinkedHashMap<WorkspaceId, WorkspaceRuntime>()
    private val _state = MutableStateFlow(WorkspaceRegistryState())
    val state = _state.asStateFlow()
    private var profiles = emptySet<String>()

    @Synchronized
    fun updateProfiles(ids: Collection<String>) {
        profiles = ids.toSet()
    }

    /** Returns the IDs of saved tabs whose profiles are missing. */
    @Synchronized
    fun restore(document: ProfilesDocument): List<String> {
        check(runtimes.isEmpty())
        updateProfiles(document.profiles.map { it.id })
        val saved = document.workspaces
        if (saved == null) {
            val first = document.lastActiveProfileId ?: document.profiles.firstOrNull()?.id
            first?.let { open(it) }
            return emptyList()
        }
        val missing = saved.filter { it.profileId !in profiles }.map { it.profileId }.distinct()
        for (descriptor in saved.distinctBy { it.profileId }) {
            if (runtimes.size >= MAX_WORKSPACES) break
            if (descriptor.profileId in profiles) {
                val runtime = create(descriptor.profileId)
                runtimes[runtime.id] = runtime
            }
        }
        val formerSelection = saved.firstOrNull { it.id == document.selectedWorkspaceId }?.profileId
            ?: document.lastActiveProfileId
        val selected = runtimes.values.firstOrNull { it.profileId == formerSelection }?.id ?: runtimes.keys.firstOrNull()
        publish(selected)
        return missing
    }

    @Synchronized
    fun open(profileId: String): OpenResult {
        if (profileId !in profiles) return OpenResult.MissingProfile
        val existing = runtimes.values.firstOrNull { it.profileId == profileId }
        return when {
            existing != null -> {
                select(existing.id)
                OpenResult.AlreadyOpen(existing)
            }

            runtimes.size >= MAX_WORKSPACES -> OpenResult.CapacityReached

            else -> {
                val runtime = create(profileId)
                runtimes[runtime.id] = runtime
                publish(runtime.id)
                OpenResult.Opened(runtime)
            }
        }
    }

    /** The tour's temporary workspace (D45): no saved profile and outside the four-workspace limit. */
    @Synchronized
    fun openSample(): WorkspaceRuntime {
        runtimes.values.firstOrNull { it.profileId == TourSample.PROFILE_ID }?.let {
            select(it.id)
            return it
        }
        val runtime = create(TourSample.PROFILE_ID)
        runtimes[runtime.id] = runtime
        publish(runtime.id)
        return runtime
    }

    @Synchronized
    fun get(id: WorkspaceId): WorkspaceRuntime? = runtimes[id]

    @Synchronized
    fun select(id: WorkspaceId) {
        if (id in runtimes && id !in _state.value.closing) publish(id)
    }

    suspend fun close(id: WorkspaceId) {
        val runtime = synchronized(this) {
            val target = runtimes[id] ?: return
            if (id in _state.value.closing) return
            _state.value = _state.value.copy(closing = _state.value.closing + id)
            target
        }
        try {
            runtime.close()
        } finally {
            synchronized(this) {
                val position = runtimes.keys.indexOf(id)
                runtimes.remove(id)
                val closing = _state.value.closing - id
                val remaining = runtimes.keys.filterNot { it in closing }
                val selected = _state.value.selected
                publish(if (selected == id) remaining.getOrNull(position) ?: remaining.lastOrNull() else selected, closing)
            }
        }
    }

    private fun publish(selected: WorkspaceId?, closing: Set<WorkspaceId> = _state.value.closing) {
        _state.value = WorkspaceRegistryState(runtimes.values.map { WorkspaceDescriptor(it.id, it.profileId) }, selected, closing)
    }

    private companion object {
        const val MAX_WORKSPACES = 4
    }
}
