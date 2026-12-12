package app.mqttdiscover.update

import com.fasterxml.jackson.core.JacksonException
import com.fasterxml.jackson.databind.ObjectMapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.future.await
import kotlinx.coroutines.launch
import org.jboss.logging.Logger
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlin.io.path.readText

/** A newer final release the status strip offers (release update hint design). */
data class ReleaseNotice(val version: String, val security: Boolean)

/** The part of the public `release.json` the app reads. */
data class ReleaseManifest(val version: String, val security: Boolean = false)

/** The public release manifest written by the OneDev release job (site/scripts/release-data.mjs, D32). */
val RELEASE_MANIFEST_URI: URI = URI.create("https://mqtt-discover.dominikbreu.dev/release.json")

/** The downloads page the notice opens. */
val DOWNLOADS_PAGE_URI: URI = URI.create("https://mqtt-discover.dominikbreu.dev/downloads/")

private val CHECK_INTERVAL: Duration = Duration.ofHours(24)
private val HTTP_TIMEOUT: Duration = Duration.ofSeconds(5)
private const val MAX_MANIFEST_BYTES = 65_536
private val SUCCESS = 200..299
private val MAPPER = ObjectMapper()
private val LOG: Logger = Logger.getLogger(ReleaseUpdateService::class.java)

/**
 * Checks the public release manifest once per process, at most once in 24 hours across restarts (D42).
 * Only the time of the last attempt is stored, in [checkFile]; a failed attempt counts too, so restarts never
 * cause a burst of requests. A failure shows nothing. The check runs on [context], never on the UI or state-owner thread.
 */
class ReleaseUpdateService(
    private val installedVersion: String,
    private val checkFile: Path,
    private val clock: Clock,
    private val context: CoroutineContext = Dispatchers.IO,
    private val fetchManifest: suspend () -> ReleaseManifest,
) {
    private val mutableNotice = MutableStateFlow<ReleaseNotice?>(null)
    val notice: StateFlow<ReleaseNotice?> = mutableNotice.asStateFlow()
    private val started = AtomicBoolean(false)

    /** Starts the check in [scope] and returns at once; later calls do nothing. */
    fun checkAtStartup(scope: CoroutineScope): Job? {
        if (!started.compareAndSet(false, true)) return null
        return scope.launch(context) { check() }
    }

    private suspend fun check() {
        val now = clock.instant()
        val last = lastAttempt()
        if (last != null && !last.isAfter(now) && Duration.between(last, now) < CHECK_INTERVAL) return
        recordAttempt(now)
        val manifest = try {
            fetchManifest()
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            // IOException for network, status and manifest errors; anything else HttpClient or Jackson throws must fail
            // just as quietly (no notice), not reach the app scope.
            LOG.debugf("Release check failed: %s", e.message)
            return
        }
        mutableNotice.value = noticeFor(installedVersion, manifest)
    }

    private fun lastAttempt(): Instant? = try {
        Instant.parse(checkFile.readText().trim())
    } catch (_: IOException) {
        null
    } catch (_: DateTimeParseException) {
        null
    }

    private fun recordAttempt(now: Instant) {
        try {
            Files.createDirectories(checkFile.parent)
            val tmp = Files.createTempFile(checkFile.parent, "update-check", ".tmp")
            try {
                Files.writeString(tmp, now.toString())
                Files.move(tmp, checkFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(tmp)
            }
        } catch (e: IOException) {
            // Still checks once in this run; the started flag keeps it to one.
            LOG.debugf("Could not record the release check time: %s", e.message)
        }
    }
}

/** The notice for [manifest], or null unless it is a final release newer than [installedVersion]. */
internal fun noticeFor(installedVersion: String, manifest: ReleaseManifest): ReleaseNotice? {
    val installed = SemVer.parse(installedVersion) ?: return null
    val available = SemVer.parse(manifest.version) ?: return null
    if (available.preRelease.isNotEmpty() || available <= installed) return null
    return ReleaseNotice(manifest.version, manifest.security)
}

/** Reads `version` and `security` from `release.json`; security is true only for the JSON boolean true. */
internal fun parseManifest(bytes: ByteArray): ReleaseManifest {
    val root = try {
        MAPPER.readTree(bytes)
    } catch (e: JacksonException) {
        throw IOException("The release manifest is not JSON.", e)
    }
    val version = root?.get("version")
    if (version == null || !version.isTextual) throw IOException("The release manifest has no version.")
    return ReleaseManifest(version.textValue(), security = root.get("security")?.isBoolean == true && root.get("security").booleanValue())
}

/** Fetches [uri] with a five-second connect and request timeout; anything but a 2xx JSON manifest is an [IOException]. */
internal fun httpManifestFetch(uri: URI = RELEASE_MANIFEST_URI): suspend () -> ReleaseManifest = {
    HttpClient.newBuilder()
        .connectTimeout(HTTP_TIMEOUT)
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()
        .use { client ->
            val request = HttpRequest.newBuilder(uri).timeout(HTTP_TIMEOUT).header("Accept", "application/json").GET().build()
            val response = client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream()).await()
            val body = response.body().use { it.readNBytes(MAX_MANIFEST_BYTES + 1) }
            if (response.statusCode() !in SUCCESS) throw IOException("The release manifest answered HTTP ${response.statusCode()}.")
            if (body.size > MAX_MANIFEST_BYTES) throw IOException("The release manifest is larger than $MAX_MANIFEST_BYTES bytes.")
            parseManifest(body)
        }
}

/** Semantic Versioning 2.0.0 precedence; build metadata is ignored. */
internal data class SemVer(val major: Long, val minor: Long, val patch: Long, val preRelease: List<String>) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int = compareValuesBy(this, other, SemVer::major, SemVer::minor, SemVer::patch)
        .takeIf { it != 0 }
        ?: comparePreRelease(preRelease, other.preRelease)

    companion object {
        private const val PRE_RELEASE = 4
        private val PATTERN = Regex(
            """^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?$""",
        )

        fun parse(text: String): SemVer? {
            val groups = PATTERN.matchEntire(text)?.groupValues ?: return null
            val preRelease = groups[PRE_RELEASE].takeIf { it.isNotEmpty() }?.split('.').orEmpty()
            val core = groups.subList(1, PRE_RELEASE).map { it.toLongOrNull() }
            val leadingZero = preRelease.any { it.length > 1 && it.startsWith('0') && it.all(Char::isDigit) }
            return if (leadingZero || core.any { it == null }) null else SemVer(core[0]!!, core[1]!!, core[2]!!, preRelease)
        }

        private fun comparePreRelease(a: List<String>, b: List<String>): Int {
            if (a.isEmpty() || b.isEmpty()) return b.size.compareTo(0) - a.size.compareTo(0)
            for (i in 0 until minOf(a.size, b.size)) {
                val result = compareIdentifier(a[i], b[i])
                if (result != 0) return result
            }
            return a.size.compareTo(b.size)
        }

        private fun compareIdentifier(a: String, b: String): Int {
            val na = a.takeIf { it.all(Char::isDigit) }?.toBigInteger()
            val nb = b.takeIf { it.all(Char::isDigit) }?.toBigInteger()
            return when {
                na != null && nb != null -> na.compareTo(nb)
                na != null -> -1
                nb != null -> 1
                else -> a.compareTo(b)
            }
        }
    }
}
