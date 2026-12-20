package com.indigo.mobileobservatory.ui.components

/** Native alias for the shared focus trace scale; keeps the existing JVM test entry. */
internal fun focusPlotRange(
    values: List<Float?>,
    percent: Boolean
): ClosedFloatingPointRange<Float>? = previewFocusPlotRange(values, percent)
