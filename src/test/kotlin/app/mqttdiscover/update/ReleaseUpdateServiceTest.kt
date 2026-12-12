package app.mqttdiscover.update

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReleaseUpdateServiceTest {
    @TempDir
    lateinit var dir: Path

    private val now: Instant = Instant.parse("2026-12-12T10:00:00Z")

    private fun clockAt(instant: Instant): Clock = Clock.fixed(instant, ZoneOffset.UTC)

    private val checkFile get() = dir.resolve("config/update-check.txt")

    @Test
    fun `SemVer precedence follows the specification`() {
        val ordered = listOf(
            "1.0.0-alpha",
            "1.0.0-alpha.1",
            "1.0.0-alpha.beta",
            "1.0.0-beta",
            "1.0.0-beta.2",
            "1.0.0-beta.11",
            "1.0.0-rc.1",
            "1.0.0",
            "1.0.1",
            "1.1.0",
            "2.0.0",
            "10.0.0",
        ).map { requireNotNull(SemVer.parse(it)) { it } }
        assertEquals(ordered, ordered.shuffled(kotlin.random.Random(1)).sorted())
        assertEquals(0, SemVer.parse("1.2.3+build.5")!!.compareTo(SemVer.parse("1.2.3")!!))
        for (bad in listOf("unknown", "", "1.2", "v1.2.3", "01.2.3", "1.2.3-")) assertNull(SemVer.parse(bad), bad)
    }

    @Test
    fun `a newer final release produces a notice`() {
        assertEquals(ReleaseNotice("0.3.0", security = false), noticeFor("0.2.2", ReleaseManifest("0.3.0")))
        assertEquals(ReleaseNotice("0.3.0", security = false), noticeFor("0.3.0-rc.1", ReleaseManifest("0.3.0")))
    }

    @Test
    fun `the same, an older or a preview release produces no notice`() {
        assertNull(noticeFor("0.2.2", ReleaseManifest("0.2.2")))
        assertNull(noticeFor("0.2.2", ReleaseManifest("0.2.1", security = true)))
        assertNull(noticeFor("0.2.2", ReleaseManifest("0.3.0-rc.1")))
        assertNull(noticeFor("0.2.2", ReleaseManifest("not a version")))
        assertNull(noticeFor("unknown", ReleaseManifest("0.3.0")), "a build without version info never claims an update")
    }

    @Test
    fun `the security flag is carried into the notice`() {
        assertEquals(ReleaseNotice("0.3.0", security = true), noticeFor("0.2.2", ReleaseManifest("0.3.0", security = true)))
    }

    @Test
    fun `the manifest is parsed with security false unless it is the boolean true`() {
        val base = """"tag":"v0.3.0","version":"0.3.0","linux":{},"windows":null"""
        assertEquals(ReleaseManifest("0.3.0", security = false), parseManifest("{$base}".toByteArray()))
        assertEquals(ReleaseManifest("0.3.0", security = false), parseManifest("""{$base,"security":false}""".toByteArray()))
        assertEquals(ReleaseManifest("0.3.0", security = false), parseManifest("""{$base,"security":"true"}""".toByteArray()))
        assertEquals(ReleaseManifest("0.3.0", security = true), parseManifest("""{$base,"security":true}""".toByteArray()))
        for (bad in listOf("", "<html>", "[]", """{"version":3}""", """{"tag":"v0.3.0"}""")) {
            assertFailsWith<IOException>(bad) { parseManifest(bad.toByteArray()) }
        }
    }

    @Test
    fun `a first check fetches the manifest, shows the notice and records the attempt`() = runTest {
        var fetches = 0
        val service = ReleaseUpdateService("0.2.2", checkFile, clockAt(now), StandardTestDispatcher(testScheduler)) {
            fetches++
            ReleaseManifest("0.3.0", security = true)
        }
        assertNull(service.notice.value)

        service.checkAtStartup(this)
        testScheduler.advanceUntilIdle()

        assertEquals(1, fetches)
        assertEquals(ReleaseNotice("0.3.0", security = true), service.notice.value)
        assertEquals(now, Instant.parse(checkFile.readText().trim()))
    }

    @Test
    fun `a failed or malformed response shows no notice and still counts as an attempt`() = runTest {
        for (failure in listOf(IOException("HTTP 503"), IOException("malformed manifest"))) {
            checkFile.toFile().delete()
            val service = ReleaseUpdateService("0.2.2", checkFile, clockAt(now), StandardTestDispatcher(testScheduler)) { throw failure }

            service.checkAtStartup(this)
            testScheduler.advanceUntilIdle()

            assertNull(service.notice.value)
            assertTrue(checkFile.exists(), failure.message)
        }
    }

    @Test
    fun `an unexpected error in the fetch shows no notice and does not escape`() = runTest {
        val service = ReleaseUpdateService("0.2.2", checkFile, clockAt(now), StandardTestDispatcher(testScheduler)) {
            throw IllegalStateException("broken client")
        }

        service.checkAtStartup(this)
        testScheduler.advanceUntilIdle()

        assertNull(service.notice.value)
        assertTrue(checkFile.exists())
    }

    @Test
    fun `a restart within 24 hours of an attempt, even a failed one, makes no request`() = runTest {
        ReleaseUpdateService("0.2.2", checkFile, clockAt(now), StandardTestDispatcher(testScheduler)) { throw IOException("down") }
            .checkAtStartup(this)
        testScheduler.advanceUntilIdle()

        var fetches = 0
        val restarted = ReleaseUpdateService(
            "0.2.2",
            checkFile,
            clockAt(now.plus(Duration.ofHours(23))),
            StandardTestDispatcher(testScheduler),
        ) {
            fetches++
            ReleaseManifest("0.3.0")
        }
        restarted.checkAtStartup(this)
        testScheduler.advanceUntilIdle()

        assertEquals(0, fetches)
        assertNull(restarted.notice.value)
        assertEquals(now, Instant.parse(checkFile.readText().trim()))
    }

    @Test
    fun `a start 24 hours after the last attempt checks again`() = runTest {
        checkFile.parent.toFile().mkdirs()
        checkFile.writeText(now.toString())
        val later = now.plus(Duration.ofHours(24))
        var fetches = 0
        val service = ReleaseUpdateService("0.2.2", checkFile, clockAt(later), StandardTestDispatcher(testScheduler)) {
            fetches++
            ReleaseManifest("0.3.0")
        }

        service.checkAtStartup(this)
        testScheduler.advanceUntilIdle()

        assertEquals(1, fetches)
        assertEquals(ReleaseNotice("0.3.0", security = false), service.notice.value)
        assertEquals(later, Instant.parse(checkFile.readText().trim()))
    }

    @Test
    fun `an unreadable or future check time does not block checking`() = runTest {
        checkFile.parent.toFile().mkdirs()
        for (stored in listOf("garbage", now.plus(Duration.ofDays(3)).toString())) {
            checkFile.writeText(stored)
            var fetches = 0
            ReleaseUpdateService("0.2.2", checkFile, clockAt(now), StandardTestDispatcher(testScheduler)) {
                fetches++
                ReleaseManifest("0.2.2")
            }.checkAtStartup(this)
            testScheduler.advanceUntilIdle()
            assertEquals(1, fetches, stored)
        }
    }

    @Test
    fun `starting twice in one process checks once`() = runTest {
        var fetches = 0
        val service = ReleaseUpdateService("0.2.2", checkFile, clockAt(now), StandardTestDispatcher(testScheduler)) {
            fetches++
            ReleaseManifest("0.3.0")
        }
        service.checkAtStartup(this)
        service.checkAtStartup(this)
        testScheduler.advanceUntilIdle()
        assertEquals(1, fetches)
    }

    @Test
    fun `the HTTP fetch reads a 2xx manifest and rejects other statuses`() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/release.json") { exchange ->
            val body = """{"version":"0.3.0","security":true}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/missing.json") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            assertEquals(ReleaseManifest("0.3.0", security = true), httpManifestFetch(URI.create("$base/release.json"))())
            assertFailsWith<IOException> { httpManifestFetch(URI.create("$base/missing.json"))() }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `the production endpoint is the public release manifest`() {
        assertEquals(URI.create("https://mqtt-discover.dominikbreu.dev/release.json"), RELEASE_MANIFEST_URI)
        assertFalse(RELEASE_MANIFEST_URI.toString().contains("api.github.com"))
    }
}
