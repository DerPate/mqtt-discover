package app.mqttdiscover.publisher

import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.payload.PayloadEncoding
import org.junit.jupiter.api.io.TempDir
import java.io.FilterOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SavedMessageStoreTest {
    @TempDir
    lateinit var dir: Path

    private val file get() = dir.resolve("saved-messages.json")

    private fun message(name: String = "Start press", profileId: String = "p1", bytes: ByteArray = byteArrayOf(0, -1, 127)) = SavedMessage(
        id = "",
        profileId = profileId,
        name = name,
        topic = "plant/press/cmd",
        payload = Payload.takeOwnership(bytes),
        encoding = PayloadEncoding.HEX,
        qos = Qos.EXACTLY_ONCE,
        retain = true,
        properties = DraftProperties(
            userProperties = listOf(UserProperty("k", "2"), UserProperty("k", "1"), UserProperty("a", "x")),
            contentType = "application/octet-stream",
        ),
    )

    @Test
    fun savedBinaryMessageSurvivesRestartWithOrderedProperties() {
        val saved = SavedMessageStore(file).save(message())
        val restarted = SavedMessageStore(file)
        val index = assertIs<SavedIndex.Loaded>(restarted.loadIndex())
        assertEquals(listOf("Start press"), index.messages.map { it.name })
        val loaded = restarted.load(saved.id)!!
        assertContentEquals(byteArrayOf(0, -1, 127), loaded.payload.copyBytes())
        assertEquals(message().properties.userProperties, loaded.properties.userProperties)
        assertEquals(message().copy(id = saved.id, payload = loaded.payload), loaded)
    }

    @Test
    fun `messages belong to one profile, ids are unique and names unique per profile`() {
        val store = SavedMessageStore(file)
        val a = store.save(message("Same"))
        val b = store.save(message("Same", profileId = "p2"))
        assertNotEquals(a.id, b.id)
        val e = assertFailsWith<SavedMessageException> { store.save(message("Same")) }
        assertEquals("A saved message already has this name.", e.message)
        assertEquals(listOf(a.id), store.forProfile("p1").map { it.id })
        assertEquals(listOf(b.id), store.forProfile("p2").map { it.id })
    }

    @Test
    fun `rename and delete are explicit and checked`() {
        val store = SavedMessageStore(file)
        val a = store.save(message("One"))
        store.save(message("Two"))
        assertFailsWith<SavedMessageException> { store.rename(a.id, "Two") }
        store.rename(a.id, "Renamed")
        assertEquals(setOf("Renamed", "Two"), store.forProfile("p1").map { it.name }.toSet())
        store.delete(a.id)
        assertNull(SavedMessageStore(file).load(a.id))
    }

    @Test
    fun `payloads are limited to the edit limit and the library to its size`() {
        val store = SavedMessageStore(file)
        store.save(message("Max", bytes = ByteArray(1_000_000)))
        val e = assertFailsWith<SavedMessageException> { store.save(message("Over", bytes = ByteArray(1_000_001))) }
        assertEquals("Saved messages are limited to 1,000,000 payload bytes.", e.message)

        val small = SavedMessageStore(dir.resolve("small.json"), maxLibraryBytes = 3_000)
        small.save(message("A", bytes = ByteArray(1_000)))
        val full = assertFailsWith<SavedMessageException> { small.save(message("B", bytes = ByteArray(1_000))) }
        assertEquals("The saved messages library is limited to 3,000 bytes. Delete messages you no longer need.", full.message)
    }

    @Test
    fun `a malformed or newer library is read-only and never overwritten`() {
        file.writeText("{ not json")
        val broken = SavedMessageStore(file)
        assertIs<SavedIndex.Malformed>(broken.loadIndex())
        assertFailsWith<SavedMessageException> { broken.save(message()) }
        assertEquals("{ not json", file.readText())

        file.writeText("""{"schemaVersion":99,"messages":[]}""")
        val newer = SavedMessageStore(file)
        assertEquals(99, assertIs<SavedIndex.Unsupported>(newer.loadIndex()).version)
        assertFailsWith<SavedMessageException> { newer.save(message()) }
        assertTrue("99" in file.readText())

        val huge = dir.resolve("huge.json").also { Files.write(it, ByteArray(4_000)) }
        assertIs<SavedIndex.Malformed>(SavedMessageStore(huge, maxLibraryBytes = 3_000).loadIndex())
    }

    @Test
    fun `an interrupted save leaves the previous library`() {
        val first = SavedMessageStore(file).save(message("Kept"))
        val before = file.readText()
        val failing = SavedMessageStore(file, openOutput = { p ->
            object : FilterOutputStream(Files.newOutputStream(p)) {
                override fun write(b: ByteArray, off: Int, len: Int) = throw IOException("No space left on device")
            }
        })
        val e = assertFailsWith<SavedMessageException> { failing.save(message("Lost")) }
        assertTrue("No space left on device" in e.message!!)
        assertEquals(before, file.readText())
        assertEquals(listOf(file), dir.listDirectoryEntries())
        assertEquals(first.id, SavedMessageStore(file).forProfile("p1").single().id)
    }
}
