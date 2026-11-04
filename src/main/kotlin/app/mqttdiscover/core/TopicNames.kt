package app.mqttdiscover.core

/** MQTT topic name and filter rules. Topics are never trimmed, case-folded or normalized (spec §15). */
object TopicNames {
    private const val MAX_UTF8_BYTES = 65_535

    fun levels(topic: String): List<String> = topic.split('/')

    fun validateTopicName(topic: String): String? = when {
        topic.isEmpty() -> "Enter a topic."
        topic.contains('+') || topic.contains('#') -> "Wildcards (+ and #) can’t be used in a publish topic."
        else -> commonProblem(topic)
    }

    fun validateFilter(filter: String): String? {
        if (filter.isEmpty()) return "Enter a topic filter."
        val parts = levels(filter)
        parts.forEachIndexed { i, level ->
            if (level.contains('#') && (level != "#" || i != parts.lastIndex)) return "# must be a whole level and the last one."
            if (level.contains('+') && level != "+") return "+ must be a whole level."
        }
        return commonProblem(filter)
    }

    fun matches(filter: String, topic: String): Boolean {
        val f = levels(filter)
        val t = levels(topic)
        if (topic.startsWith('$') && (f[0] == "+" || f[0] == "#")) return false
        for (i in f.indices) {
            if (f[i] == "#") return true
            if (i >= t.size) return false
            if (f[i] != "+" && f[i] != t[i]) return false
        }
        return f.size == t.size
    }

    private fun commonProblem(s: String): String? = when {
        s.contains('\u0000') -> "Topics can’t contain the null character (U+0000)."
        s.encodeToByteArray().size > MAX_UTF8_BYTES -> "Too long: ${s.encodeToByteArray().size.grouped()} bytes, the limit is 65,535."
        else -> null
    }
}
