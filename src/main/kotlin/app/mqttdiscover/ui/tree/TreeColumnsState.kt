package app.mqttdiscover.ui.tree

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mqttdiscover.profiles.TreeLayout

/**
 * A workspace's tree column layout for the session (D47). With [keep] every change is handed to the store, which
 * saves it with the profile; unticking hands it null.
 */
class TreeColumnsState {
    var layout by mutableStateOf(TreeLayout())
        private set
    var keep by mutableStateOf(false)
        private set
    private var seeded = false

    /** The profile's kept layout, if any, applied once when the workspace first shows its tree. */
    fun seed(saved: TreeLayout?) {
        if (seeded) return
        seeded = true
        if (saved != null) {
            layout = saved
            keep = true
        }
    }

    fun change(next: TreeLayout, store: (TreeLayout?) -> Unit) {
        layout = next
        if (keep) store(next)
    }

    fun setKeep(on: Boolean, store: (TreeLayout?) -> Unit) {
        keep = on
        store(if (on) layout else null)
    }
}
