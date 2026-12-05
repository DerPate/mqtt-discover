package app.mqttdiscover.core

/** Configurable resource limits; defaults from the master plan §5. */
data class RuntimeLimits(
    val flushIntervalMs: Long = 250,
    val maxPayloadBytes: Int = 26_214_400,
    val editLimitBytes: Int = 1_000_000,
    val formatBudgetBytes: Int = 16_000_000,
    val wrapColumns: Int = 100,
    val payloadBudgetBytes: Long = 536_870_912L,
    val ingressMaxBytes: Long = 134_217_728L,
    val ingressMaxCount: Int = 200_000,
    val historyMaxCount: Int = 100_000,
    val topologyMaxTopics: Int = 100_000,
    /** Estimated bytes of topic nodes and their path strings (D25). */
    val topologyBudgetBytes: Long = 67_108_864L,
    val previewBytes: Int = 2_048,
    val previewChars: Int = 140,
    val transientBudgetBytes: Long = 134_217_728L,
) {
    init {
        require(flushIntervalMs in 1..1000) { "flushIntervalMs must be between 1 and 1000 ms (spec §6), was $flushIntervalMs" }
    }
}
