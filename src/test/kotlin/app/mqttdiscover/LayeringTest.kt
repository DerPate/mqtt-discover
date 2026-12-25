package app.mqttdiscover

import org.junit.jupiter.api.Disabled
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readLines
import kotlin.test.Test
import kotlin.test.assertEquals

/** `ui` may import `workspace` and `publisher`; they never import `ui` (D52). */
class LayeringTest {
    private val main = Path.of(System.getProperty("user.dir"), "src/main/kotlin/app/mqttdiscover")

    private fun importersOfUi(pkg: String): List<String> = Files.walk(main.resolve(pkg)).use { files ->
        files.filter { it.extension == "kt" }
            .filter { file -> file.readLines().any { it.startsWith("import app.mqttdiscover.ui") } }
            .map { main.relativize(it).toString().replace('\\', '/') }
            .sorted()
            .toList()
    }

    @Test
    fun `publisher sources never import ui`() {
        assertEquals(emptyList(), importersOfUi("publisher"))
    }

    @Test
    @Disabled("until Task 4 of the workspace follow-ups plan")
    fun `workspace sources never import ui`() {
        assertEquals(emptyList(), importersOfUi("workspace"))
    }
}
