package app.mqttdiscover.load

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.diag.ProcessMemory
import app.mqttdiscover.payload.EncodedPayloadRows
import app.mqttdiscover.payload.FoldedRows
import app.mqttdiscover.payload.FormatResult
import app.mqttdiscover.payload.GutterMode
import app.mqttdiscover.payload.JsonBlocks
import app.mqttdiscover.payload.JsonFolds
import app.mqttdiscover.payload.JsonStreamFormatter
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.payload.PayloadView
import app.mqttdiscover.payload.RowIndex
import app.mqttdiscover.payload.RowWrap
import app.mqttdiscover.payload.SearchState
import app.mqttdiscover.payload.ViewMode
import app.mqttdiscover.runtime.rec
import app.mqttdiscover.ui.inspect.EncodedPayloadViewer
import app.mqttdiscover.ui.inspect.JsonFoldState
import app.mqttdiscover.ui.inspect.PayloadRows
import app.mqttdiscover.ui.inspect.PayloadViewer
import app.mqttdiscover.ui.inspect.rememberFolding
import java.lang.management.ManagementFactory

/**
 * Headless stand-in for the manual "scroll the 25 MB minified JSON" check (docs/evidence/memory.md): renders the real
 * [PayloadRows] off-screen with Skia and scrolls it with in-scene wheel events, sampling RSS and used heap. The `hex`
 * and `base64` variants scroll the same payload through [EncodedPayloadViewer] (design §3.5).
 * `formatted` scrolls a formatted copy just below the 16 MB limit; `folding` does the same with the fold column and
 * folds or opens everything every 100 frames (D49).
 * Usage: `./gradlew viewerProbe -Pvariant=styled|plain|hex|base64|formatted|folding [-Pframes=6000]`.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    val variant = args.getOrElse(0) { "styled" }
    val frames = args.getOrElse(1) { "6000" }.toInt()
    val payload = Payload.takeOwnership(minifiedJson(25_000_000))
    val encoding = mapOf("hex" to PayloadEncoding.HEX, "base64" to PayloadEncoding.BASE64)[variant]
    val heap = ManagementFactory.getMemoryMXBean()
    val rows: Int
    val folds = JsonFoldState()
    val formatted = variant == "formatted" || variant == "folding"
    val scene = if (formatted) {
        val view = formattedView()
        rows = view.index.rowCount
        ImageComposeScene(1200, 900, Density(1.5f)) {
            val folding = if (variant == "folding") rememberFolding(view, folds) else null
            PayloadViewer(view, SearchState.Idle, query = "", folding = folding)
        }
    } else if (encoding != null) {
        val encoded = EncodedPayloadRows(payload, encoding)
        rows = encoded.rowCount
        val view = PayloadView.Bytes(1, rec("probe"), encoded, binary = false)
        ImageComposeScene(1200, 900, Density(1.5f)) { EncodedPayloadViewer(view) }
    } else {
        val index = RowIndex.build(payload, 100) { true }!!
        val rewrap = (1..10).map {
            val t = System.nanoTime()
            RowIndex.build(payload, RowWrap(200 + it, 40).columnsFor(payload)) { true }
            (System.nanoTime() - t) / 1_000_000
        }
        println("rewrapMs first=${rewrap.first()} median=${rewrap.sorted()[5]}")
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
        if (variant == "folding" && f % 100 == 99) folds.folds = if (f % 200 == 99) JsonFolds.COLLAPSED else JsonFolds()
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

private fun formattedView(): PayloadView.Ready {
    val limits = RuntimeLimits()
    val recorder = JsonBlocks.Recorder()
    val payload = Payload.takeOwnership(minifiedJson(8_300_000))
    val start = System.nanoTime()
    val src = (JsonStreamFormatter.format(payload, limits.formatBudgetBytes, recorder) { true } as FormatResult.Formatted).output
    val blocks = recorder.build()!!
    val millis = (System.nanoTime() - start) / 1_000_000
    val index = RowIndex.build(src, limits.wrapColumns) { true }!!
    println("formattedBytes=${src.size} blocks=${blocks.count} blockBytes=${blocks.bytes} formatMs=$millis")
    val collapse = (1..20).map {
        val t = System.nanoTime()
        FoldedRows.of(blocks, index, JsonFolds.COLLAPSED)
        (System.nanoTime() - t) / 1_000
    }
    println("collapseAllMicros first=${collapse.first()} median=${collapse.sorted()[10]}")
    return PayloadView.Ready(1, rec("probe"), src, index, ViewMode.FORMATTED, true, GutterMode.LINE_NUMBERS, null, blocks)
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
