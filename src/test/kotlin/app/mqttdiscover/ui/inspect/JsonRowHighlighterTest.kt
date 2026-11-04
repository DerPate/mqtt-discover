package app.mqttdiscover.ui.inspect

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import app.mqttdiscover.ui.theme.Tokens
import kotlin.test.Test
import kotlin.test.assertEquals

class JsonRowHighlighterTest {
    private fun spans(a: AnnotatedString): List<Pair<String, Color>> =
        a.spanStyles.sortedBy { it.start }.map { a.text.substring(it.start, it.end) to it.item.color }

    @Test
    fun `highlighter colors keys strings numbers literals and honors string state`() {
        val row = """  "t": 70.2, "s": "a\"b", "n": null, "ok": true, "x": -1e5"""
        val a = JsonRowHighlighter.highlight(row, startsInString = false)
        assertEquals(row, a.text)
        assertEquals(
            listOf(
                "\"t\"" to Tokens.jsonKey, "70.2" to Tokens.jsonNumber, "\"s\"" to Tokens.jsonKey, "\"a\\\"b\"" to Tokens.jsonString,
                "\"n\"" to Tokens.jsonKey, "null" to Tokens.jsonLiteral, "\"ok\"" to Tokens.jsonKey, "true" to Tokens.jsonLiteral,
                "\"x\"" to Tokens.jsonKey, "-1e5" to Tokens.jsonNumber,
            ),
            spans(a),
        )
        val cont = JsonRowHighlighter.highlight("""lo world", "k": 1""", startsInString = true)
        assertEquals(listOf("lo world\"" to Tokens.jsonString, "\"k\"" to Tokens.jsonKey, "1" to Tokens.jsonNumber), spans(cont))
        val unterminated = JsonRowHighlighter.highlight(""""abc""", startsInString = false)
        assertEquals(listOf("\"abc" to Tokens.jsonString), spans(unterminated))
        assertEquals(listOf("a17" to Tokens.jsonString), spans(JsonRowHighlighter.highlight("a17", startsInString = true)))
        assertEquals(emptyList(), spans(JsonRowHighlighter.highlight("sensor42 truex", startsInString = false)))
    }
}
