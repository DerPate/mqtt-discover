package app.mqttexplorer.profiles

data class ProfilesDocument(
    val schemaVersion: Int = 1,
    val profiles: List<EnvironmentProfile>,
    val lastActiveProfileId: String?,
    val window: WindowSettings? = null,
)

data class WindowSettings(val width: Int, val height: Int, val treeWidthFraction: Float)
