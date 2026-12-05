package app.mqttdiscover.publisher

import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.grouped
import app.mqttdiscover.payload.PayloadEncoding
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.treeToValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jboss.logging.Logger
import java.io.IOException
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.Base64
import java.util.UUID
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.name
import kotlin.io.path.readBytes

/**
 * Named messages of every profile in one versioned JSON file next to the profiles (design §3.6), separate from the
 * profile document so profile import and export never touch it. The file is checked against [maxLibraryBytes]
 * before it is parsed, written through a temporary sibling and an atomic move, and left alone when it is malformed
 * or from a newer version. Listing reads no payload; [load] reads one message when it is loaded into a draft.
 */
class SavedMessageStore(
    val file: Path,
    private val maxLibraryBytes: Long = MAX_LIBRARY_BYTES,
    private val maxPayloadBytes: Int = MAX_PAYLOAD_BYTES,
    private val openOutput: (Path) -> OutputStream = { Files.newOutputStream(it) },
) {
    private data class Record(
        val id: String,
        val profileId: String,
        val name: String,
        val topic: String,
        val payload: String,
        val encoding: PayloadEncoding,
        val qos: Qos,
        val retain: Boolean,
        val properties: DraftProperties,
    )

    private data class Document(val schemaVersion: Int = SCHEMA_VERSION, val messages: List<Record> = emptyList())

    private val _index = MutableStateFlow<SavedIndex>(SavedIndex.Loaded(emptyList()))

    /** The latest [loadIndex] result. */
    val index: StateFlow<SavedIndex> = _index.asStateFlow()

    @Synchronized
    fun loadIndex(): SavedIndex = when (val r = read()) {
        is Read.Ok -> SavedIndex.Loaded(
            r.doc.messages.map {
                SavedMessageInfo(it.id, it.profileId, it.name, it.topic, decodedSize(it.payload), it.qos)
            },
        )

        is Read.Unsupported -> SavedIndex.Unsupported(r.version)

        is Read.Malformed -> SavedIndex.Malformed(r.message)
    }.also { _index.value = it }

    fun forProfile(profileId: String): List<SavedMessageInfo> =
        (loadIndex() as? SavedIndex.Loaded)?.messages?.filter { it.profileId == profileId }.orEmpty()

    @Synchronized
    fun load(id: String): SavedMessage? = (read() as? Read.Ok)?.doc?.messages?.firstOrNull { it.id == id }?.let { r ->
        SavedMessage(
            r.id, r.profileId, r.name, r.topic,
            Payload.takeOwnership(
                decode(r.payload),
            ),
            r.encoding, r.qos, r.retain, r.properties,
        )
    }

    /** Stores [message] under a new id; its name must be unused for its profile. */
    @Synchronized
    fun save(message: SavedMessage): SavedMessage {
        if (message.payload.size > maxPayloadBytes) {
            throw SavedMessageException("Saved messages are limited to ${maxPayloadBytes.grouped()} payload bytes.")
        }
        val doc = writable()
        checkName(doc, message.profileId, message.name, exceptId = null)
        val saved = message.copy(id = UUID.randomUUID().toString())
        val record = Record(
            saved.id, saved.profileId, saved.name, saved.topic, Base64.getEncoder().encodeToString(saved.payload.copyBytes()),
            saved.encoding, saved.qos, saved.retain, saved.properties,
        )
        write(doc.copy(messages = doc.messages + record))
        return saved
    }

    @Synchronized
    fun rename(id: String, name: String) {
        val doc = writable()
        val target = doc.messages.firstOrNull { it.id == id } ?: return
        checkName(doc, target.profileId, name, exceptId = id)
        write(doc.copy(messages = doc.messages.map { if (it.id == id) it.copy(name = name) else it }))
    }

    /** Removes every message in [ids] with one write. */
    @Synchronized
    fun delete(ids: Set<String>) {
        val doc = writable()
        if (doc.messages.none { it.id in ids }) return
        write(doc.copy(messages = doc.messages.filterNot { it.id in ids }))
    }

    private sealed interface Read {
        data class Ok(val doc: Document) : Read
        data class Unsupported(val version: Int) : Read
        data class Malformed(val message: String) : Read
    }

    private fun read(): Read = when {
        !file.exists() -> Read.Ok(Document())

        else -> try {
            parse()
        } catch (e: IOException) {
            LOG.warnf("Saved messages %s can't be read", file)
            Read.Malformed("${file.name} can’t be read: ${e.message?.lineSequence()?.firstOrNull() ?: e.javaClass.simpleName}")
        }
    }

    /** Size first, then version, then content, so neither an oversized nor a newer file is ever mapped. */
    private fun parse(): Read {
        if (file.fileSize() > maxLibraryBytes) return Read.Malformed("${file.name} is larger than ${maxLibraryBytes.grouped()} bytes")
        val root = mapper.readTree(file.readBytes())
        val version = root.path("schemaVersion").asInt(0)
        if (version > SCHEMA_VERSION) return Read.Unsupported(version)
        val doc = mapper.treeToValue<Document>(root)
        val oversized = doc.messages.any { decodedSize(it.payload) > maxPayloadBytes }
        return if (oversized) Read.Malformed("${file.name} holds an oversized payload") else Read.Ok(doc)
    }

    private fun writable(): Document = when (val r = read()) {
        is Read.Ok -> r.doc

        is Read.Unsupported -> throw SavedMessageException(
            "Saved messages are from a newer MQTT Discover (version ${r.version}) and stay unchanged.",
        )

        is Read.Malformed -> throw SavedMessageException("Saved messages can’t be changed: ${r.message}.")
    }

    private fun checkName(doc: Document, profileId: String, name: String, exceptId: String?) {
        if (name.isBlank()) throw SavedMessageException("Enter a name.")
        if (doc.messages.any { it.profileId == profileId && it.id != exceptId && it.name == name }) {
            throw SavedMessageException("A saved message already has this name.")
        }
    }

    private fun write(doc: Document) {
        val bytes = mapper.writeValueAsBytes(doc)
        if (bytes.size > maxLibraryBytes) {
            throw SavedMessageException(
                "The saved messages library is limited to ${maxLibraryBytes.grouped()} bytes. Delete messages you no longer need.",
            )
        }
        val tmp = file.resolveSibling("${file.name}.tmp")
        try {
            file.toAbsolutePath().parent?.let(Files::createDirectories)
            openOutput(tmp).use { it.write(bytes) }
            move(tmp, file)
            LOG.infof("Saved messages written: %d messages", doc.messages.size)
        } catch (e: IOException) {
            deleteQuietly(tmp)
            throw SavedMessageException("Saved messages could not be written: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    private companion object {
        const val SCHEMA_VERSION = 1
        const val MAX_LIBRARY_BYTES = 33_554_432L
        const val MAX_PAYLOAD_BYTES = 1_000_000
        const val BASE64_GROUP = 4
        const val BASE64_BYTES = 3
        val LOG: Logger = Logger.getLogger(SavedMessageStore::class.java)
        val mapper = jacksonObjectMapper()

        fun decode(base64: String): ByteArray = try {
            Base64.getDecoder().decode(base64)
        } catch (e: IllegalArgumentException) {
            throw SavedMessageException("A saved payload is not valid Base64.", e)
        }

        fun decodedSize(base64: String): Int = base64.length / BASE64_GROUP * BASE64_BYTES - base64.takeLast(2).count { it == '=' }
    }
}

private fun move(tmp: Path, dest: Path) {
    try {
        Files.move(tmp, dest, ATOMIC_MOVE, REPLACE_EXISTING)
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(tmp, dest, REPLACE_EXISTING)
    }
}

/** Best effort: the write failure being reported matters more than a leftover temporary file. */
private fun deleteQuietly(tmp: Path) {
    try {
        Files.deleteIfExists(tmp)
    } catch (_: IOException) {
        // Left for the next write, which replaces it.
    }
}

fun SavedMessageStore.delete(id: String) = delete(setOf(id))

/** Removes every saved message of [profileId] with one write, for example when that profile is deleted (D37). */
fun SavedMessageStore.deleteProfile(profileId: String) = delete(forProfile(profileId).map { it.id }.toSet())
