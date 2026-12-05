package app.mqttdiscover.runtime

data class TopicQuery(val text: String = "", val revision: Long = 0)

/** Search operates on the state owner. Cached nodes keep their live counts and latest payloads. */
internal class TopicFilter {
    private var query = TopicQuery()
    private var topology = -1L
    private var visible = emptyList<TopicNode>()
    var matchCount = 0
        private set

    fun nodes(index: TopicIndex, next: TopicQuery): List<TopicNode> {
        if (next == query && topology == index.topologyRevision) return visible
        query = next
        topology = index.topologyRevision
        matchCount = 0
        visible = if (query.text.isEmpty()) emptyList() else findVisible(index.root)
        return visible
    }

    private fun findVisible(root: TopicNode): List<TopicNode> {
        val included = HashSet<TopicNode>()
        val stack = ArrayDeque<TopicNode>()
        stack.addAll(root.children.values)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            stack.addAll(node.children.values)
            if (matches(node.path, query.text)) {
                matchCount++
                var ancestor: TopicNode? = node
                while (ancestor != null && ancestor !== root && included.add(ancestor)) ancestor = ancestor.parent
            }
        }
        val ordered = ArrayList<TopicNode>(included.size)
        fun pushChildren(parent: TopicNode) {
            val children = parent.children.values.filter { it in included }.sortedWith(UiBridge.SEGMENT_ORDER)
            for (i in children.indices.reversed()) stack.addLast(children[i])
        }
        pushChildren(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            ordered.add(node)
            if (node.children.isNotEmpty()) pushChildren(node)
        }
        return ordered
    }

    companion object {
        fun matches(path: String, query: String): Boolean = path.contains(query, ignoreCase = true)
    }
}
