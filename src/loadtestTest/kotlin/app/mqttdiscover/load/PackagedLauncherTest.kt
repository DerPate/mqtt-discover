package app.mqttdiscover.load

import org.junit.jupiter.api.io.TempDir
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PackagedLauncherTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `Windows reads app folder rather than the Linux layout`() {
        val image = dir.resolve("image with Å").createDirectories()
        config(image, "lib/app/mqtt-discover.cfg", "java-options=-Xmx1g\n")
        config(
            image,
            "app/mqtt-discover.cfg",
            "[Application]\napp.mainclass=example.Main\n[JavaOptions]\njava-options=-Xmx2g\n" +
                "java-options=-Dresources=${'$'}APPDIR/resources with spaces\n",
        )
        assertEquals(listOf("-Xmx2g", "-Dresources=${'$'}APPDIR/resources with spaces"), readPackagedJvmArgs(image, windows = true))
    }

    @Test
    fun `Linux keeps only java options without changing their values`() {
        config(
            dir,
            "lib/app/mqtt-discover.cfg",
            "[Application]\napp.mainclass=example.Main\n[JavaOptions]\njava-options=-Xmx2g\n" +
                "java-options=-Dresources=${'$'}APPDIR/resources with spaces\n[ArgOptions]\narguments=example\n",
        )
        assertEquals(listOf("-Xmx2g", "-Dresources=${'$'}APPDIR/resources with spaces"), readPackagedJvmArgs(dir, windows = false))
    }

    @Test
    fun `a missing launcher configuration is reported instead of guessing its options`() {
        assertFailsWith<NoSuchFileException> { readPackagedJvmArgs(dir, windows = true) }
        assertFailsWith<NoSuchFileException> { readPackagedJvmArgs(dir, windows = false) }
    }

    private fun config(image: Path, relative: String, text: String) {
        val file = image.resolve(relative)
        file.parent.createDirectories()
        file.writeText(text)
    }
}
