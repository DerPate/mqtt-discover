package app.mqttdiscover.packaging

import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.setPosixFilePermissions
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** `package-arch.sh` against a disposable repository and a fake makepkg; never runs the real one. */
class PackageArchScriptTest {
    @TempDir
    lateinit var dir: Path
    private lateinit var repo: Path
    private lateinit var bin: Path
    private lateinit var pkgbuild: Path

    private val committed = "pkgname=mqtt-discover\npkgver=1.0.0\npkgdesc=\"MQTT Discover\"\n"

    @BeforeEach
    fun setUp() {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"), "Arch packaging is not supported on Windows")
        repo = dir.resolve("repo").createDirectories()
        bin = dir.resolve("bin").createDirectories()
        val script = repo.resolve("package-arch.sh")
        Files.copy(Paths.get("package-arch.sh"), script)
        executable(script)
        pkgbuild = repo.resolve("packaging/arch").createDirectories().resolve("PKGBUILD")
        pkgbuild.writeText(committed)
        git("init", "-q")
        git("add", ".")
        git("-c", "user.name=t", "-c", "user.email=t@example.invalid", "commit", "-qm", "init")
        // Fake makepkg: rewrites pkgver like the real pkgver() step, then runs an optional hook and exits as told.
        val fake = bin.resolve("makepkg")
        fake.writeText(
            """
            #!/bin/sh
            if [ "${'$'}1" = "--packagelist" ]; then echo "${'$'}PWD/mqtt-discover-9.9.9-1-x86_64.pkg.tar.zst"; exit 0; fi
            sed 's/^pkgver=.*/pkgver=9.9.9/' PKGBUILD > PKGBUILD.tmp && mv PKGBUILD.tmp PKGBUILD
            [ -n "${'$'}{FAKE_HOOK:-}" ] && eval "${'$'}FAKE_HOOK"
            touch mqtt-discover-9.9.9-1-x86_64.pkg.tar.zst
            exit ${'$'}{FAKE_EXIT:-0}
            """.trimIndent() + "\n",
        )
        executable(fake)
    }

    private fun executable(p: Path) = p.setPosixFilePermissions(java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"))

    private fun git(vararg args: String) {
        val p = ProcessBuilder(listOf("git", "-C", repo.toString()) + args).redirectErrorStream(true).start()
        val out = p.inputStream.readAllBytes().decodeToString()
        check(p.waitFor() == 0) { "git ${args.joinToString(" ")}: $out" }
    }

    private class Run(val exit: Int, val output: String)

    private fun run(env: Map<String, String> = emptyMap()): Run {
        val pb = ProcessBuilder("sh", repo.resolve("package-arch.sh").toString()).redirectErrorStream(true)
        pb.environment()["PATH"] = "$bin:" + System.getenv("PATH")
        pb.environment().putAll(env)
        val p = pb.start()
        val out = p.inputStream.readAllBytes().decodeToString()
        check(p.waitFor(30, TimeUnit.SECONDS)) { "package-arch.sh did not finish" }
        return Run(p.exitValue(), out)
    }

    private val dirty = committed.replace("pkgdesc=\"MQTT Discover\"", "pkgdesc=\"MQTT Discover, edited\"")

    @Test
    fun `a failing build keeps an uncommitted pkgdesc edit`() {
        pkgbuild.writeText(dirty)
        val r = run(mapOf("FAKE_EXIT" to "1"))
        assertNotEquals(0, r.exit, r.output)
        assertEquals(dirty, pkgbuild.readText())
    }

    @Test
    fun `a successful build keeps edits and restores the generated pkgver`() {
        pkgbuild.writeText(dirty)
        val r = run()
        assertEquals(0, r.exit, r.output)
        assertEquals(dirty, pkgbuild.readText())
        assertTrue(repo.resolve("build/release/mqtt-discover-9.9.9-1-x86_64.pkg.tar.zst").exists())
    }

    @Test
    fun `an uncommitted pkgver edit survives`() {
        val edited = dirty.replace("pkgver=1.0.0", "pkgver=2.0.0")
        pkgbuild.writeText(edited)
        assertEquals(0, run().exit)
        assertEquals(edited, pkgbuild.readText())
    }

    @Test
    fun `an edit made while makepkg runs survives`() {
        val r = run(mapOf("FAKE_HOOK" to "echo '# added during the build' >> PKGBUILD"))
        assertEquals(0, r.exit, r.output)
        assertEquals("$committed# added during the build\n", pkgbuild.readText())
    }

    @Test
    fun `an interrupted build still restores the file`() {
        pkgbuild.writeText(dirty)
        val r = run(mapOf("FAKE_HOOK" to "kill -TERM \$PPID; sleep 1"))
        assertNotEquals(0, r.exit, r.output)
        assertEquals(dirty, pkgbuild.readText())
    }

    @Test
    fun `a concurrent run is refused without touching the file`() {
        repo.resolve("build/package-arch.lock").createDirectories()
        pkgbuild.writeText(dirty)
        val r = run()
        assertNotEquals(0, r.exit, r.output)
        assertTrue(r.output.contains("already running"), r.output)
        assertEquals(dirty, pkgbuild.readText())
        assertTrue(repo.resolve("build/package-arch.lock").exists(), "the other run's lock stays")
    }
}
