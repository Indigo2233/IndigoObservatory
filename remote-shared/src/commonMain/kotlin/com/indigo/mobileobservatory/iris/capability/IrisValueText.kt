package com.indigo.mobileobservatory.iris.capability

import kotlin.math.abs
import kotlin.math.round

/**
 * Stable textual projection used by legacy `read_state` callers. Structured
 * callers consume the typed value directly; this renderer never adds fields.
 */
fun IrisValue.Record.toStateText(maxChars: Int = 1_200): String =
    fields.entries.joinToString(" ") { (name, value) -> "$name=${value.toStateToken()}" }.take(maxChars)

fun IrisValue.toStateToken(): String = when (this) {
    is IrisValue.Quantity -> "${formatDecimal(value)} $unit" + (uncertainty?.let { " ±${formatDecimal(it)}" } ?: "")
    is IrisValue.Instant -> "@${epochMillis}ms/$timeScale"
    is IrisValue.Duration -> "${formatDecimal(seconds)}s"
    is IrisValue.Flag -> value.toString()
    is IrisValue.Text -> textToken(value)
    is IrisValue.Record -> fields.entries.joinToString(",", "{", "}") { (name, field) ->
        "$name=${field.toStateToken()}"
    }
    is IrisValue.Sequence -> values.joinToString(",", "[", "]") { it.toStateToken() }
}

private fun formatDecimal(value: Double): String {
    if (!value.isFinite()) return value.toString()
    if (abs(value) >= 1e15) return value.toString()
    val rounded = round(value * 10_000.0) / 10_000.0
    if (rounded == rounded.toLong().toDouble()) return rounded.toLong().toString()
    val text = rounded.toString()
    if ('.' !in text || 'e' in text || 'E' in text) return text
    return text.trimEnd('0').trimEnd('.')
}

private fun textToken(value: String): String {
    val clean = buildString {
        value.forEach { character ->
            append(if (character == '\n' || character == '\r' || character.code < 0x20 || character.code == 0x7f) ' ' else character)
        }
    }.trim()
    if (clean.length <= 64 && clean.all { it.isLetterOrDigit() || it in "._-+:/%" }) return clean
    return buildString {
        append('"')
        clean.forEach { character ->
            when (character) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                else -> append(character)
            }
        }
        append('"')
    }
}
