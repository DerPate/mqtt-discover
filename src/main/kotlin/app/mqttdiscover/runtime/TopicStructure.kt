package app.mqttdiscover.runtime

/**
 * Node allocation for [TopicIndex] under the structural budget (D25). [cost] preflights the nodes a path would add,
 * overflow-safe and without allocating; [create] adds them and accounts what it allocated. Owner thread only.
 */
internal class TopicStructure(private val budgetBytes: Long) {
    var root = TopicNode("", "", 0, null)
        private set

    var bytes = 0L
        private set

    /** Deepest existing node on the path and how many levels it matched. */
    fun walk(levels: List<String>): Pair<TopicNode, Int> {
        var n = root
        var i = 0
        while (i < levels.size) {
            n = n.mutableChildren[levels[i]] ?: break
            i++
        }
        return n to i
    }

    /** What [create] would add, or `null` above [room]; stops at the limit, so even a 65,535-level path costs O(levels). */
    fun cost(levels: List<String>, deepest: TopicNode, matched: Int, room: Long = budgetBytes - bytes): Long? {
        var cost = 0L
        var pathLength = deepest.path.length.toLong()
        for (i in matched until levels.size) {
            pathLength += levels[i].length + if (i == 0) 0 else 1
            cost += nodeBytes(levels[i].length.toLong(), pathLength)
            if (cost > room) return null
        }
        return cost
    }

    /** Adds the missing nodes below [deepest]; the leaf reuses [topic] as its path. */
    fun create(levels: List<String>, topic: String, deepest: TopicNode, matched: Int): TopicNode {
        var n = deepest
        for (i in matched until levels.size) {
            val parent = n
            val l = levels[i]
            val path = when {
                i == levels.size - 1 -> topic
                parent === root -> l
                else -> parent.path + "/" + l
            }
            parent.sortedCache = null
            n = TopicNode(l, path, i + 1, parent)
            parent.mutableChildren[l] = n
            bytes += nodeBytes(l.length.toLong(), path.length.toLong())
        }
        return n
    }

    fun clear() {
        root = TopicNode("", "", 0, null)
        bytes = 0
    }

    private companion object {
        /** TopicNode object, its children map, the parent's map entry and table slot; checked against heap use. */
        const val NODE_BYTES = 240L
        const val STRING_BYTES = 40L

        /** UTF-16 sizes (two bytes per char) whatever the JVM's compact-string encoding. */
        fun nodeBytes(segmentChars: Long, pathChars: Long) = NODE_BYTES + STRING_BYTES + 2 * segmentChars + STRING_BYTES + 2 * pathChars
    }
}
