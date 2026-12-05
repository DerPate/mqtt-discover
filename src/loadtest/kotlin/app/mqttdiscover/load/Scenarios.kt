package app.mqttdiscover.load

import java.time.Duration

/** Fixtures from spec §17; O1 (real payload distribution, burst size) may replace them. */
data class Scenario(
    val name: String,
    val topics: Int,
    val ratePerSecond: Int,
    val duration: Duration,
    val payloadBytes: Int,
    val retainedPreload: Int = 0,
    val largePayloadBytes: Int = 0,
    val newTopicsPerSecond: Int = 0,
    /** Open workspaces, each with its own connection (D34, task 17). */
    val workspaces: Int = 1,
    /** With several workspaces: the first one receives the retained burst, the others the normal traffic. */
    val burstWorkspace: Boolean = false,
)

object Scenarios {
    val normal = Scenario("normal", topics = 250, ratePerSecond = 500, duration = Duration.ofMinutes(30), payloadBytes = 1_024)

    /** Generator only preloads; the burst is the broker delivering the retained set when the app subscribes. */
    val retainedBurst =
        Scenario(
            "retainedBurst",
            topics = 0,
            ratePerSecond = 0,
            duration = Duration.ofMinutes(2),
            payloadBytes = 1_024,
            retainedPreload = 20_000,
        )

    /** Normal traffic plus 25 MB text, pretty JSON and single-line minified JSON halfway through. */
    val largeMessage = normal.copy(name = "largeMessage", duration = Duration.ofMinutes(5), largePayloadBytes = 25_000_000)

    /** One new topic per message until well past the default topology limit of 100,000. */
    val cardinalityGrowth =
        Scenario(
            "cardinalityGrowth",
            topics = 0,
            ratePerSecond = 1_000,
            duration = Duration.ofSeconds(130),
            payloadBytes = 64,
            newTopicsPerSecond = 1_000,
        )

    /** One workspace takes a 20,000-message retained burst while three receive normal traffic; tabs rotate every 10 s. */
    val workspacesMixed = normal.copy(
        name = "workspacesMixed",
        duration = Duration.ofMinutes(5),
        retainedPreload = 20_000,
        workspaces = 4,
        burstWorkspace = true,
    )

    /** Four workspaces, each receiving the full normal stream. */
    val workspacesNormal = normal.copy(name = "workspacesNormal", duration = Duration.ofMinutes(5), workspaces = 4)

    val all = listOf(normal, retainedBurst, largeMessage, cardinalityGrowth, workspacesMixed, workspacesNormal).associateBy { it.name }
}
