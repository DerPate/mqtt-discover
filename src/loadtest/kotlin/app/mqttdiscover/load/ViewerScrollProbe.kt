package app.mqttdiscover.load

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import app.mqttdiscover.core.Payload
import app.mqttdiscover.diag.ProcessMemory
import app.mqttdiscover.payload.EncodedPayloadRows
import app.mqttdiscover.payload.GutterMode
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.payload.PayloadView
import app.mqttdiscover.payload.RowIndex
import app.mqttdiscover.runtime.rec
import app.mqttdiscover.ui.inspect.EncodedPayloadViewer
import app.mqttdiscover.ui.inspect.PayloadRows
import java.lang.management.ManagementFactory

/**
 * Headless stand-in for the manual "scroll the 25 MB minified JSON" check (docs/evidence/memory.md): renders the real
 * [PayloadRows] off-screen with Skia and scrolls it with in-scene wheel events, sampling RSS and used heap. The `hex`
 * and `base64` variants scroll the same payload through [EncodedPayloadViewer] (design §3.5).
 * Usage: `./gradlew viewerProbe -Pvariant=styled|plain|hex|base64 [-Pframes=6000]`.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    val variant = args.getOrElse(0) { "styled" }
    val frames = args.getOrElse(1) { "6000" }.toInt()
    val payload = Payload.takeOwnership(minifiedJson(25_000_000))
    val encoding = mapOf("hex" to PayloadEncoding.HEX, "base64" to PayloadEncoding.BASE64)[variant]
    val heap = ManagementFactory.getMemoryMXBean()
    val rows: Int
    val scene = if (encoding != null) {
        val encoded = EncodedPayloadRows(payload, encoding)
        rows = encoded.rowCount
        val view = PayloadView.Bytes(1, rec("probe"), encoded, binary = false)
        ImageComposeScene(1200, 900, Density(1.5f)) { EncodedPayloadViewer(view) }
    } else {
        val index = RowIndex.build(payload, 100) { true }!!
        rows = index.rowCount
        val json = variant == "styled"
        ImageComposeScene(1200, 900, Density(1.5f)) {
            PayloadRows(payload, index, json, GutterMode.BYTE_OFFSETS, key = Unit, firstMatch = null, query = "")
        }
    }
    var peakRss = 0L
    val start = System.nanoTime()
    println("variant=$variant rows=$rows frames=$frames")
    for (f in 0 until frames) {
        scene.sendPointerEvent(PointerEventType.Scroll, Offset(600f, 450f), scrollDelta = Offset(0f, 20f))
        scene.render(System.nanoTime() - start).close()
        if (f % 250 == 0 || f == frames - 1) {
            val rss = ProcessMemory.residentBytes() ?: 0
            peakRss = maxOf(peakRss, rss)
            println("frame=$f rssMB=${rss / 1_000_000} heapUsedMB=${heap.heapMemoryUsage.used / 1_000_000}")
        }
    }
    println("RESULT variant=$variant peakRssMB=${peakRss / 1_000_000} seconds=${(System.nanoTime() - start) / 1_000_000_000}")
    scene.close()
}

private fun minifiedJson(size: Int): ByteArray {
    val sb = StringBuilder(size + 256).append('[')
    var i = 0
    while (sb.length < size - 200) {
        if (i > 0) sb.append(',')
        sb.append("{\"id\":").append(i).append(",\"device\":\"press-").append(i % 97)
            .append("\",\"values\":[1.5,2.25,3.125],\"ok\":true,\"note\":null}")
        i++
    }
    sb.append(']')
    return sb.toString().encodeToByteArray()
}
