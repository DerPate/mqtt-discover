package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord

data class ScopeEntry(val topic: String, val latest: MessageRecord)

/** Exact topics a tree multi-select action applies to, frozen when the action is chosen (D28). */
data class TopicScope(val entries: List<ScopeEntry>, val belowSelected: Int) {
    val topics: List<String> get() = entries.map { it.topic }

    companion object {
        /**
         * The selected exact topics plus every exact topic below a selected node, once each, in tree order. Structural
         * nodes contribute only their descendants. Owner thread only.
         */
        fun collect(index: TopicIndex, selected: Collection<String>): TopicScope {
            val roots = selected.mapNotNull(index::find).toSet()
            if (roots.isEmpty()) return TopicScope(emptyList(), 0)
            return ScopeWalk(roots).run(index.root)
        }
    }
}

private class ScopeWalk(private val roots: Set<TopicNode>) {
    // Ancestors of a selected node, so the walk descends only into branches that hold a selection.
    private val onPath = HashSet<TopicNode>().also { set ->
        for (r in roots) {
            var a = r.parent
            while (a != null && set.add(a)) a = a.parent
        }
    }
    private val out = ArrayList<ScopeEntry>()
    private var below = 0

    fun run(root: TopicNode): TopicScope {
        walk(root, false)
        return TopicScope(out, below)
    }

    private fun walk(node: TopicNode, inSelection: Boolean) {
        val children = node.sortedCache ?: node.children.values.sortedWith(UiBridge.SEGMENT_ORDER).also { node.sortedCache = it }
        for (c in children) {
            val selected = c in roots
            val inside = inSelection || selected
            val latest = c.latest
            if (inside && latest != null) {
                out += ScopeEntry(c.path, latest)
                if (!selected) below++
            }
            if (inside || c in onPath) walk(c, inside)
        }
    }
}
