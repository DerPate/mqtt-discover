package app.mqttdiscover.profiles

import com.fasterxml.jackson.core.JsonGenerator
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.DeserializationContext
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonDeserializer
import com.fasterxml.jackson.databind.JsonSerializer
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.SerializerProvider
import com.fasterxml.jackson.databind.module.SimpleModule
import com.fasterxml.jackson.module.kotlin.KotlinFeature
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.fasterxml.jackson.module.kotlin.jacksonMapperBuilder
import com.fasterxml.jackson.module.kotlin.readValue
import org.jboss.logging.Logger
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

sealed interface ProfileLoadResult {
    data class Loaded(val doc: ProfilesDocument) : ProfileLoadResult
    data object NotFound : ProfileLoadResult
    data class Malformed(val message: String) : ProfileLoadResult
}

/** One schema-versioned JSON document, written atomically (spec §16). */
class ProfileStore(val file: Path) {
    fun load(): ProfileLoadResult {
        if (!file.exists()) return ProfileLoadResult.NotFound
        return try {
            ProfileLoadResult.Loaded(mapper.readValue<ProfilesDocument>(file.readText()))
                .also { LOG.infof("Loaded %d profiles from %s", it.doc.profiles.size, file) }
        } catch (e: Exception) {
            LOG.warnf("Profiles document %s can't be read", file)
            ProfileLoadResult.Malformed("${file.name} can’t be read: ${e.message?.lineSequence()?.firstOrNull() ?: e.javaClass.simpleName}")
        }
    }

    fun save(doc: ProfilesDocument) {
        file.toAbsolutePath().parent.createDirectories()
        val tmp = file.resolveSibling("${file.name}.tmp")
        tmp.writeText(mapper.writeValueAsString(doc.copy(schemaVersion = CURRENT_SCHEMA_VERSION)))
        Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        LOG.infof("Profiles saved to %s", file)
    }

    fun quarantineBrokenFile(): Path {
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val target = file.resolveSibling("${file.name}.broken-$stamp")
        Files.move(file, target)
        return target
    }

    private companion object {
        val mapper = jacksonMapperBuilder()
            .addModule(KotlinModule.Builder().enable(KotlinFeature.SingletonSupport).build())
            .addModule(
                SimpleModule()
                    // Paths are stored exactly as chosen; Jackson's default URI form would resolve foreign (e.g. Windows) paths.
                    .addSerializer(
                        Path::class.java,
                        object : JsonSerializer<Path>() {
                            override fun serialize(value: Path, gen: JsonGenerator, serializers: SerializerProvider) =
                                gen.writeString(value.toString())
                        },
                    )
                    .addDeserializer(
                        Path::class.java,
                        object : JsonDeserializer<Path>() {
                            override fun deserialize(p: JsonParser, ctxt: DeserializationContext): Path = Path.of(p.valueAsString)
                        },
                    ),
            )
            .enable(SerializationFeature.INDENT_OUTPUT)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()
    }
}

private val LOG: Logger = Logger.getLogger(ProfileStore::class.java)
