package app.mqttdiscover.ui.publish

import app.mqttdiscover.publisher.DraftPayload
import app.mqttdiscover.publisher.PublisherDraft
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.ResourceKind

/**
 * The transient bytes the draft's editor text occupies (UTF-16, two bytes per char), resized with every new draft
 * (design §3.9). A draft that does not fit is refused, so the previous one stays. Guarded by the controller's lock.
 */
internal class EditorReservation(private val budget: AppResourceBudget?) {
    private var held = 0L

    fun fits(d: PublisherDraft): Boolean {
        val need = (d.payload as? DraftPayload.Text)?.let { 2L * it.text.length } ?: 0L
        val more = need - held
        if (budget != null) {
            if (more > 0 && !budget.tryAcquire(ResourceKind.TRANSIENT_BYTES, more)) return false
            if (more < 0) budget.release(ResourceKind.TRANSIENT_BYTES, -more)
        }
        held = need
        return true
    }

    fun close() {
        budget?.release(ResourceKind.TRANSIENT_BYTES, held)
        held = 0
    }
}
