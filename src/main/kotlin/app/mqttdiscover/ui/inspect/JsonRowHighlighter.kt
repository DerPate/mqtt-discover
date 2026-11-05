package app.mqttdiscover.ui.inspect

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import app.mqttdiscover.ui.theme.Tokens

/** Colors one visible row only (spec §5). [startsInString] comes from the row index, so wrapped strings stay colored. */
object JsonRowHighlighter {
    fun highlight(row: String, startsInString: Boolean): AnnotatedString = buildAnnotatedString {
        append(row)
        var i = 0
        if (startsInString) {
            val end = stringEnd(row, 0)
            style(this, row, 0, end)
            i = end
        }
        while (i < row.length) {
            val c = row[i]
            when {
                c == '"' -> {
                    val end = stringEnd(row, i + 1)
                    style(this, row, i, end)
                    i = end
                }

                (c.isDigit() || (c == '-' && i + 1 < row.length && row[i + 1].isDigit())) && boundaryBefore(row, i) -> {
                    val end = numberEnd(row, i)
                    if (boundaryAfter(row, end)) addStyle(SpanStyle(color = Tokens.jsonNumber), i, end)
                    i = maxOf(end, i + 1)
                }

                c.isLetter() && boundaryBefore(row, i) -> {
                    var end = i
                    while (end < row.length && row[end].isLetterOrDigit()) end++
                    if (row.substring(i, end) in LITERALS) addStyle(SpanStyle(color = Tokens.jsonLiteral), i, end)
                    i = end
                }

                else -> i++
            }
        }
    }

    private val LITERALS = setOf("true", "false", "null")

    /** Index just past the closing quote, or the row end when the string continues on the next row. */
    private fun stringEnd(row: String, from: Int): Int {
        var i = from
        while (i < row.length) {
            when (row[i]) {
                '\\' -> i += 2
                '"' -> return i + 1
                else -> i++
            }
        }
        return row.length
    }

    private fun style(b: AnnotatedString.Builder, row: String, start: Int, end: Int) {
        var k = end
        while (k < row.length && row[k] == ' ') k++
        val color: Color = if (k < row.length && row[k] == ':') Tokens.jsonKey else Tokens.jsonString
        if (end > start) b.addStyle(SpanStyle(color = color), start, minOf(end, row.length))
    }

    private fun numberEnd(row: String, from: Int): Int {
        var i = from
        if (row[i] == '-') i++
        while (i < row.length && row[i].isDigit()) i++
        if (i + 1 < row.length && row[i] == '.' && row[i + 1].isDigit()) {
            i++
            while (i < row.length && row[i].isDigit()) i++
        }
        if (i < row.length && (row[i] == 'e' || row[i] == 'E')) {
            var j = i + 1
            if (j < row.length && (row[j] == '+' || row[j] == '-')) j++
            if (j < row.length && row[j].isDigit()) {
                while (j < row.length && row[j].isDigit()) j++
                i = j
            }
        }
        return i
    }

    private fun boundaryBefore(row: String, i: Int) = i == 0 || !(row[i - 1].isLetterOrDigit() || row[i - 1] == '_' || row[i - 1] == '.')

    private fun boundaryAfter(row: String, i: Int) = i >= row.length || !(row[i].isLetterOrDigit() || row[i] == '_')
}
