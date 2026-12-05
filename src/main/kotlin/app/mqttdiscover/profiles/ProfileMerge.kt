package app.mqttdiscover.profiles

/** Per imported profile: [ADD] or skip ([KEEP]) a new one; [KEEP], [REPLACE] or [COPY] an existing ID (design §3.8). */
enum class ImportChoice { ADD, KEEP, REPLACE, COPY }

/** One imported profile; [key] is its profile ID, [existing] the profile with that ID now, if any. */
data class ImportItem(val key: String, val imported: EnvironmentProfile, val existing: EnvironmentProfile?) {
    val defaultChoice: ImportChoice get() = if (existing == null) ImportChoice.ADD else ImportChoice.KEEP
}

/** Taken against the profile list at [revision]; it applies only while that list is unchanged. */
data class MergePreview(val items: List<ImportItem>, val revision: Long)

sealed interface MergeResult {
    data class Applied(val profiles: List<EnvironmentProfile>) : MergeResult

    /** The profiles changed after the preview: build a new one and choose again. */
    data object Stale : MergeResult
    data class Invalid(val message: String) : MergeResult
}

object ProfileMerge {
    fun preview(existing: List<EnvironmentProfile>, imported: List<EnvironmentProfile>, revision: Long): MergePreview =
        MergePreview(imported.map { p -> ImportItem(p.id, p, existing.firstOrNull { it.id == p.id }) }, revision)

    /**
     * The whole merged list, or nothing: replacements keep their position and ID, copies get new IDs and unique names,
     * additions go to the end, and every other existing profile stays as it is. Choices are keyed by [ImportItem.key];
     * missing ones take [ImportItem.defaultChoice].
     */
    fun apply(existing: List<EnvironmentProfile>, revision: Long, preview: MergePreview, choices: Map<String, ImportChoice>): MergeResult {
        if (revision != preview.revision) return MergeResult.Stale
        var result = existing
        for (item in preview.items) {
            result = when (choices[item.key] ?: item.defaultChoice) {
                ImportChoice.KEEP -> result
                ImportChoice.REPLACE -> result.map { if (it.id == item.key) item.imported else it }
                ImportChoice.ADD -> if (result.any { it.id == item.key }) result else result + item.imported
                ImportChoice.COPY -> result + copyOf(item.imported, result)
            }
        }
        val changed = result.filter { it !in existing }
        val problem = changed.firstNotNullOfOrNull { p ->
            ProfileValidator.validate(result, p).firstOrNull()?.let { "${p.name}: ${it.message}" }
        }
        return problem?.let(MergeResult::Invalid) ?: MergeResult.Applied(result)
    }

    private fun copyOf(p: EnvironmentProfile, all: List<EnvironmentProfile>): EnvironmentProfile {
        var n = 1
        while (all.any { it.id == "${p.id}-copy-$n" || it.name == "${p.name} (copy $n)" }) n++
        return p.copy(id = "${p.id}-copy-$n", name = "${p.name} (copy $n)")
    }
}
