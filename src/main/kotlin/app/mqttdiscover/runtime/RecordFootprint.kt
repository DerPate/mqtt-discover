package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.PublishProperties

/**
 * Conservative heap estimates for what a message keeps alive (spec §6), shared by ingress and retained accounting.
 * Strings count two bytes per char plus object overhead, whatever the JVM's compact-string encoding; nothing is
 * serialized to measure it. Sums are in Long and cannot overflow for MQTT-sized inputs.
 */
object RecordFootprint {
    /** Record object, Instant, generation and queue/list slots. */
    const val ENVELOPE_BYTES = 128L
    private const val PROPERTIES_BYTES = 64L
    private const val STRING_BYTES = 40L
    private const val ARRAY_BYTES = 32L
    private const val USER_PROPERTY_BYTES = 24L
    private const val LIST_SLOT_BYTES = 8L

    fun propertiesBytes(p: PublishProperties?): Long {
        if (p == null) return 0
        var n = PROPERTIES_BYTES + string(p.contentType) + string(p.responseTopic)
        p.correlationData?.let { n += ARRAY_BYTES + it.size }
        if (p.userProperties.isNotEmpty()) n += ARRAY_BYTES + LIST_SLOT_BYTES * p.userProperties.size
        for (u in p.userProperties) n += USER_PROPERTY_BYTES + string(u.name) + string(u.value)
        return n
    }

    /** Everything one record holds: envelope, topic, kept payload and properties. */
    fun retainedBytes(r: MessageRecord): Long = metadataBytes(r) + (r.payload?.size ?: 0)

    /** The record without its payload: envelope, topic and properties. */
    fun metadataBytes(r: MessageRecord): Long = ENVELOPE_BYTES + 2L * r.topic.length + propertiesBytes(r.properties)

    private fun string(s: String?): Long = if (s == null) 0 else STRING_BYTES + 2L * s.length
}
