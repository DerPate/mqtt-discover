package app.mqttdiscover.profiles

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mqttdiscover.tour.TourSample
import app.mqttdiscover.workspace.WorkspaceDescriptor
import app.mqttdiscover.workspace.WorkspaceId
import org.jboss.logging.Logger
import java.io.IOException
import java.nio.file.Path

/** The outcome of "Save profiles". */
sealed interface ProfilesSave {
    data object Saved : ProfilesSave

    /** The file has a newer schema: nothing was written. */
    data object Refused : ProfilesSave

    data class Failed(val message: String?) : ProfilesSave
}

/**
 * The saved settings (GLOSSARY.md): loaded once, held as Compose state, and the only writer of their file. A file
 * that failed to load is never written over; only "Save profiles" moves a broken file aside and starts a new one.
 */
class SavedSettings(private val store: SettingsStore) {
    var loadResult by mutableStateOf(store.load())
        private set
    private var current by mutableStateOf(
        (loadResult as? ProfileLoadResult.Loaded)?.settings ?: Settings(profiles = emptyList(), lastActiveProfileId = null),
    )

    /** Read by workspaces off the UI thread (publish, retained clear, client identity), so kept outside snapshot state. */
    @Volatile private var names: Map<String, String> = namesOf(current)

    var settings: Settings
        get() = current
        private set(value) {
            current = value
            names = namesOf(value)
        }

    val writable: Boolean get() = loadResult is ProfileLoadResult.Loaded || loadResult == ProfileLoadResult.NotFound
    val file: Path get() = store.file

    /** The display name of profile [id], or null when no such profile is saved. Safe from any thread. */
    fun profileName(id: String): String? = names[id]

    /** Applies at once; written now when the file is writable, otherwise kept for the session (D48). */
    fun setTheme(id: String) {
        settings = settings.copy(theme = id)
        if (writable) write("The theme")
    }

    /** Writes [profiles]; a broken file is moved aside first, a newer one is refused. */
    fun saveProfiles(profiles: List<EnvironmentProfile>, activeId: String?): ProfilesSave {
        if (loadResult is ProfileLoadResult.Unsupported) return ProfilesSave.Refused
        val selected = activeId?.takeIf { id -> profiles.any { it.id == id } } ?: profiles.firstOrNull()?.id
        val kept = profiles.map { it.id }.toSet()
        val next = settings.copy(
            profiles = profiles,
            lastActiveProfileId = selected,
            treeLayouts = settings.treeLayouts?.filterKeys { it in kept }?.takeIf { it.isNotEmpty() },
        )
        try {
            if (!writable) {
                store.quarantineBrokenFile()
                loadResult = ProfileLoadResult.NotFound
            }
            store.save(next)
        } catch (e: IOException) {
            return ProfilesSave.Failed(e.message)
        }
        settings = next
        return ProfilesSave.Saved
    }

    /** The tree layout kept for [profileId] (D47), or null when its workspaces start fresh. */
    fun savedTreeLayout(profileId: String): TreeLayout? = settings.treeLayouts?.get(profileId)

    /** Keeps [layout] for [profileId], or forgets it when null; written with the window when the app closes. */
    fun keepTreeLayout(profileId: String, layout: TreeLayout?) {
        val next = (settings.treeLayouts.orEmpty() - profileId).let { if (layout == null) it else it + (profileId to layout) }
        settings = settings.copy(treeLayouts = next.takeIf { it.isNotEmpty() })
    }

    /** Remembers the open tabs (D34) for the next start; the tour's sample workspace is never kept (D45). */
    fun rememberTabs(workspaces: List<WorkspaceDescriptor>, selected: WorkspaceId?, activeProfileId: String?) {
        settings = settings.copy(
            workspaces = workspaces.filterNot { it.profileId == TourSample.PROFILE_ID },
            selectedWorkspaceId = selected,
            lastActiveProfileId = activeProfileId?.takeIf { it != TourSample.PROFILE_ID } ?: settings.lastActiveProfileId,
        )
    }

    /** Writes everything with the window size when the app closes; a failure must not block closing. */
    fun saveOnClose(window: WindowSettings) {
        settings = settings.copy(window = window)
        if (writable) write("The settings")
    }

    /** Moves a broken file aside and begins empty settings; the theme picked meanwhile stays (D48). */
    @Throws(IOException::class)
    fun startOver() {
        store.quarantineBrokenFile()
        loadResult = ProfileLoadResult.NotFound
        settings = Settings(profiles = emptyList(), lastActiveProfileId = null, theme = settings.theme)
    }

    private fun write(what: String) {
        try {
            store.save(settings)
        } catch (e: IOException) {
            LOG.warnf("%s could not be saved: %s", what, e.message)
        }
    }

    private companion object {
        fun namesOf(settings: Settings) = settings.profiles.associate { it.id to it.name }

        val LOG: Logger = Logger.getLogger(SavedSettings::class.java)
    }
}
