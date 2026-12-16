package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.PropertyRetention
import app.mqttdiscover.core.grouped
import app.mqttdiscover.core.strictUtf8
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens
import java.time.ZoneId
import java.util.Base64

/** The full metadata grid with Less ▴ to fold it to [MetadataSummary] (D44). */
@Composable
fun MetadataDetails(r: MessageRecord, version: MqttVersion, zone: ZoneId, onLess: (() -> Unit)? = null) {
    Box(Modifier.fillMaxWidth()) {
        MetadataGrid(r, version, zone, Modifier.padding(end = if (onLess != null) LESS_ROOM else 0.dp))
        onLess?.let { ToolButton("Less ▴", it, Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 12.dp), sidePadding = 8.dp) }
    }
}

/** One line for a short window (D44): time, bytes, QoS, retained and how many properties are set; Details ▾ opens the grid. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MetadataSummary(r: MessageRecord, version: MqttVersion, zone: ZoneId, onDetails: () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().testTag("metadata-summary").padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        for (v in listOf(
            r.receivedAt.clock(zone),
            "${r.payloadSize.grouped()} bytes",
            "QoS ${r.qos.code}",
            if (r.retain) "Retained" else "Not retained",
        )) {
            Text(v, color = Tokens.text, fontFamily = Tokens.monoFont, fontSize = Tokens.monoSize, softWrap = false)
        }
        Text(propertiesSummary(r, version), color = Tokens.faint, fontFamily = Tokens.uiFont, fontSize = Tokens.hintSize, softWrap = false)
        Spacer(Modifier.weight(1f))
        ToolButton("Details ▾", onDetails, sidePadding = 8.dp)
    }
}

/** "2 properties · 1 user property", or why there are none to count. */
fun propertiesSummary(r: MessageRecord, version: MqttVersion): String {
    if (version == MqttVersion.V3_1_1) return "MQTT 3.1.1: no properties"
    if (r.propertyRetention == PropertyRetention.NOT_RETAINED) return "Properties not retained"
    val p = r.properties
    val set = listOf(p?.contentType, p?.payloadFormat, p?.messageExpirySeconds, p?.responseTopic, p?.correlationData).count { it != null }
    val user = p?.userProperties.orEmpty().size
    return "$set ${if (set == 1) "property" else "properties"} · $user ${if (user == 1) "user property" else "user properties"}"
}

/** The user's [choice] wins; without one, the grid starts as one line when the app is less than 760 dp high (D44). */
internal fun metadataOpen(choice: Boolean?, appHeight: Dp): Boolean = choice ?: !(appHeight != Dp.Unspecified && appHeight < SHORT_WINDOW)

private val SHORT_WINDOW = 760.dp
private val LESS_ROOM = 70.dp

/** Metadata of the shown record (spec §5, §14); absent values are a faint "not set". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MetadataGrid(r: MessageRecord, version: MqttVersion, zone: ZoneId, modifier: Modifier = Modifier) {
    val faint = SpanStyle(color = Tokens.faint)
    fun notSet() = buildAnnotatedString { withStyle(faint) { append("not set") } }
    fun plain(s: String?) = s?.let(::AnnotatedString) ?: notSet()

    FlowRow(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Cell("Received", plain(r.receivedAt.clock(zone)))
        Cell("Size", plain("${r.payloadSize.grouped()} bytes"))
        Cell("QoS", plain(r.qos.code.toString()))
        Cell("Retain flag", plain(if (r.retain) "set (retained delivery)" else "not set"))
        val unavailable = when {
            version == MqttVersion.V3_1_1 -> "Not available on an MQTT 3.1.1 connection"
            r.propertyRetention == PropertyRetention.NOT_RETAINED -> "MQTT 5 properties were not retained because of the memory limit."
            else -> null
        }
        if (unavailable != null) {
            Wide("MQTT 5 properties") {
                Text(unavailable, color = Tokens.faint, fontFamily = Tokens.monoFont, fontSize = Tokens.monoSize)
            }
            return@FlowRow
        }
        val p = r.properties
        Cell("Content type", plain(p?.contentType))
        Cell(
            "Payload format",
            plain(
                when (p?.payloadFormat) {
                    PayloadFormat.UTF_8 -> "UTF-8 (1)"
                    PayloadFormat.UNSPECIFIED -> "unspecified (0)"
                    null -> null
                },
            ),
        )
        Cell(
            "Message expiry",
            p?.messageExpirySeconds?.let { s ->
                buildAnnotatedString {
                    append("${s.grouped()} s ")
                    withStyle(faint) { append("(as received)") }
                }
            }
                ?: notSet(),
        )
        Cell("Response topic", plain(p?.responseTopic))
        Cell(
            "Correlation data",
            p?.correlationData?.let { c ->
                val bytes = c.copyBytes()
                val text = strictUtf8(bytes)
                buildAnnotatedString {
                    append(text ?: Base64.getEncoder().encodeToString(bytes))
                    withStyle(faint) { append(if (text != null) " UTF-8" else " Base64") }
                }
            } ?: notSet(),
        )
        val ups = p?.userProperties.orEmpty()
        Wide("User properties (${ups.size}, in received order)") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (ups.isEmpty()) Text("none", color = Tokens.faint, fontFamily = Tokens.monoFont, fontSize = Tokens.monoSize)
                for (u in ups) {
                    Text(
                        "${u.name} = ${u.value}",
                        color = Tokens.text,
                        fontFamily = Tokens.monoFont,
                        fontSize = Tokens.monoSize,
                        modifier = Modifier.testTag("userprop"),
                    )
                }
            }
        }
    }
}

@Composable
private fun Cell(label: String, value: AnnotatedString) {
    Column(Modifier.width(150.dp)) {
        Text(label, color = Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
        Text(
            value,
            color = Tokens.text,
            fontFamily = Tokens.monoFont,
            fontSize = Tokens.monoSize,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Wide(label: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, color = Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
        content()
    }
}
