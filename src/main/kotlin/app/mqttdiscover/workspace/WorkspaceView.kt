package app.mqttdiscover.workspace

import app.mqttdiscover.runtime.StateOwner
import app.mqttdiscover.runtime.UiBridge
import app.mqttdiscover.runtime.UiRevision
import kotlinx.coroutines.flow.StateFlow

/**
 * What the screen shows of this workspace, and the commands that change it. Each command reaches the state owner and
 * then publishes a new revision at once, instead of waiting for the next periodic flush.
 */
class WorkspaceView internal constructor(private val owner: StateOwner, private val bridge: UiBridge) {
    val revisions: StateFlow<UiRevision> get() = bridge.revisions

    fun select(path: String?) = changed { owner.select(path) }

    fun setExpanded(path: String, expanded: Boolean) = changed { owner.setExpanded(path, expanded) }

    fun collapseAll() = changed { owner.collapseAll() }

    fun setTopicQuery(text: String) = changed { owner.setTopicQuery(text) }

    fun pin(receiveId: Long) = changed { owner.pin(receiveId) }

    fun followLatest() = changed { owner.followLatest() }

    fun setBase(receiveId: Long) = changed { owner.setBase(receiveId) }

    fun clearBase() = changed { owner.clearBase() }

    fun reportDisplayed(revision: Long, displayedNanos: Long) = bridge.reportDisplayed(revision, displayedNanos)

    /** The command is queued on the owner thread before the refresh, so the refresh sees it. */
    private inline fun changed(command: () -> Unit) {
        command()
        bridge.refresh()
    }
}
