package app.mqttdiscover.ui.tour

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Which stop the tour shows and how it ended (D45). Nothing is stored. */
class TourController(var onEnd: (TourOrigin, TourEnd) -> Unit = { _, _ -> }) {
    var origin by mutableStateOf<TourOrigin?>(null)
        private set
    var index by mutableStateOf(0)
        private set

    val running: Boolean get() = origin != null
    val step: TourStop? get() = if (running) STOPS[index] else null
    val isLast: Boolean get() = index == STOPS.lastIndex

    fun start(origin: TourOrigin) {
        index = 0
        this.origin = origin
    }

    fun next() {
        if (running && !isLast) index++
    }

    fun back() {
        if (running && index > 0) index--
    }

    fun skip() = end(TourEnd.SKIPPED)

    fun done() = end(TourEnd.DONE)

    fun createProfile() {
        if (origin == TourOrigin.WELCOME && isLast) end(TourEnd.CREATE_PROFILE)
    }

    private fun end(how: TourEnd) {
        val from = origin ?: return
        origin = null
        index = 0
        onEnd(from, how)
    }

    companion object {
        val STOPS = TourStop.entries
    }
}
