package com.indigo.mobileobservatory.ui.settings

import kotlin.math.roundToInt

/** Display precision and input bounds for guide settings; device values remain in native units. */
class GuideNumberSpec(
    minimum: String,
    maximum: String,
    step: String,
    val decimalPlaces: Int = 0,
    private val blankIsZero: Boolean = false,
) {
    // Keep decimal UI steps as whole ticks. Never accumulate repeated 0.01f additions.
    private val ticks = when (decimalPlaces) { 0 -> 1; 1 -> 10; 2 -> 100; else -> error("Unsupported precision") }
    private val lower = minimum.toDouble()
    private val upper = maximum.toDouble()
    private val stepTicks = (step.toDouble() * ticks).roundToInt()
    val minimumText: String = minimum
    val maximumText: String = maximum
    val stepText = step

    class Input internal constructor(private val value: String) {
        fun toPlainString() = value
        fun toFloat() = value.toFloat()
    }

    fun parse(text: String): Input? {
        val input = text.trim().replace(',', '.')
        if (blankIsZero && input.isEmpty()) return Input("0")
        if (input.length !in 1..32 || input.any { it !in '0'..'9' && it != '.' }) return null
        if ('.' in input && (decimalPlaces == 0 || input.substringAfter('.').length > decimalPlaces)) return null
        val value = input.toDoubleOrNull() ?: return null
        return if (value in lower..upper) Input(input) else null
    }

    fun format(input: Input) = format(input.toFloat())

    fun format(value: Float): String {
        if (!value.isFinite()) return ""
        val units = (value.toString().toDouble() * ticks).roundToInt()
        val fraction = (units % ticks).toString().padStart(decimalPlaces, '0').trimEnd('0')
        return (units / ticks).toString() + if (fraction.isEmpty()) "" else ".$fraction"
    }

    fun adjusted(text: String, current: Float, direction: Int): Float {
        val units = ((parse(text)?.toFloat() ?: current) * ticks).roundToInt()
        return ((units + direction * stepTicks).toDouble() / ticks).coerceIn(lower, upper).toFloat()
    }
}
