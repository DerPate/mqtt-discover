package app.mqttdiscover.packaging

import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

/** `packaging/ci/release-tag.sh`, the Release job's first step: a release needs a tag that matches the version. */
class ReleaseTagScriptTest {
    @TempDir
    lateinit var dir: Path
    private lateinit var properties: Path

    @BeforeEach
    fun setUp() {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"), "The CI scripts run on Linux")
        properties = dir.resolve("gradle.properties")
    }

    private class Run(val exit: Int, val output: String)

    private fun run(tag: String, version: String = "version=0.1.0"): Run {
        properties.writeText("# The only place the app version is set\n$version\norg.gradle.jvmargs=-Xmx2g\n")
        val script = Paths.get("packaging/ci/release-tag.sh").toString()
        val p = ProcessBuilder("sh", script, tag, properties.toString()).redirectErrorStream(true).start()
        val out = p.inputStream.readAllBytes().decodeToString()
        check(p.waitFor(10, TimeUnit.SECONDS)) { "release-tag.sh did not finish" }
        return Run(p.exitValue(), out)
    }

    @Test
    fun `a tag that matches the version passes`() {
        val run = run("v0.1.0")
        assertEquals(0, run.exit, run.output)
        assertEquals(0, run("v1.2.0-rc.1", "version=1.2.0-rc.1").exit)
        assertEquals(0, run("v0.1.0", "version = 0.1.0\r").exit, "spaces and a Windows line ending are tolerated")
    }

    @Test
    fun `a tag for another version fails before anything is built and says how to fix it`() {
        val run = run("v0.1.1")
        assertEquals(1, run.exit)
        assertContains(run.output, "v0.1.1")
        assertContains(run.output, "version=0.1.0")
        assertContains(run.output, "version=0.1.1")
    }

    @Test
    fun `a run without a release tag fails`() {
        for (tag in listOf("", "main", "0.1.0", "release-0.1.0")) {
            val run = run(tag)
            assertEquals(1, run.exit, "tag '$tag'")
            assertContains(run.output, "v* tag")
        }
    }

    @Test
    fun `a missing version fails`() {
        val run = run("v0.1.0", "")
        assertEquals(1, run.exit)
        assertContains(run.output, "version=")
    }
}
