package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord

/** One topic level. Mutated only on the state-owner thread (spec §6). Equality is identity. */
class TopicNode internal constructor(val segment: String, val path: String, val depth: Int, val parent: TopicNode?) {
    internal val mutableChildren = HashMap<String, TopicNode>()
    val children: Map<String, TopicNode> get() = mutableChildren

    /** Latest message on this exact topic; never taken from a descendant (§5). */
    var latest: MessageRecord? = null
        internal set

    /** Deliveries on this exact topic plus all descendants. */
    var messageCount = 0L
        internal set

    /** Distinct descendant exact topics with messages, excluding this node. */
    var descendantTopicCount = 0
        internal set

    var lastActivityNanos = Long.MIN_VALUE
        internal set

    val isExactTopic: Boolean get() = latest != null

    /** Last row built for this node; dropped when the node is dirty (UiBridge, owner thread). */
    internal var cachedRow: RowSummary? = null

    /** Children in display order; dropped when a child is added. */
    internal var sortedCache: List<TopicNode>? = null
}
