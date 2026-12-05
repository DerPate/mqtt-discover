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

/** Payload and MQTT 5 properties of [r], each counted once by identity; for records that were admitted already. */
fun PayloadLedger.retainRecord(r: MessageRecord, h: Holder) {
    r.payload?.let { retain(it, h) }
    r.properties?.let { retainMetadata(it, RecordFootprint.propertiesBytes(it), h) }
}

/** Like [retainRecord], but all or nothing when payload or properties don't fit. */
fun PayloadLedger.tryRetainRecord(r: MessageRecord, h: Holder): Boolean {
    val payload = r.payload
    if (payload != null && !tryRetain(payload, h)) return false
    val properties = r.properties
    if (properties != null && !tryRetainMetadata(properties, RecordFootprint.propertiesBytes(properties), h)) {
        payload?.let { release(it, h) }
        return false
    }
    return true
}

fun PayloadLedger.releaseRecord(r: MessageRecord, h: Holder) {
    r.payload?.let { release(it, h) }
    r.properties?.let { releaseMetadata(it, h) }
}

/** True when evicting [r] from [h] would free bytes: its payload or properties have no other holder. */
fun PayloadLedger.freesOnRelease(r: MessageRecord, h: Holder): Boolean =
    r.payload?.let { isHeldOnlyBy(it, h) } == true || r.properties?.let { isHeldOnlyBy(it, h) } == true
