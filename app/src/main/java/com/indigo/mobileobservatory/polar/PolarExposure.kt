package com.indigo.mobileobservatory.polar

import java.math.BigDecimal

object PolarExposure {
    // SDKs can quantize exposure to their hardware step. A retained old setting must fail visibly.
    fun matchesReadback(requestedUs: Float, actualUs: Float): Boolean =
        requestedUs.isFinite() && actualUs.isFinite() && requestedUs > 0f && actualUs > 0f &&
            kotlin.math.abs(requestedUs - actualUs) <= maxOf(1f, requestedUs * .01f)

    fun parseUs(seconds: String, minimumUs: Float, maximumUs: Float): Float? =
        com.indigo.mobileobservatory.ui.screens.parseExposureInputUs(seconds, minimumUs, maximumUs)

    fun secondsText(us: Float): String = BigDecimal.valueOf(us.toDouble() / 1_000_000).stripTrailingZeros().toPlainString()
}
