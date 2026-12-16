package app.mqttdiscover.profiles

/** Optional topic tree columns, in the order the "Hidden: …" line names them (D47). Topic itself can't be switched off. */
enum class TreeColumn { PREVIEW, TOPICS, MESSAGES, LAST }

/** The user's tree column layout: switched-off columns and a set Topic width, or null for automatic (D47). */
data class TreeLayout(val off: Set<TreeColumn> = emptySet(), val topicWidthDp: Int? = null)
