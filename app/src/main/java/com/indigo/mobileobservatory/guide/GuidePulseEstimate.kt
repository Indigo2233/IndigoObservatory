package com.indigo.mobileobservatory.guide

/** Both axes use the same Rust PHD2 calibration pulse. */
internal fun guidePulseEstimate(steps: Int, distance: Float, pulse: Int, scale: Float?, rate: Float, dec: Double?): Int? {
    if (scale == null) return null
    return GuideCalibrationConfig(steps, distance, pulse, scale, rate,
        dec?.takeIf { it.isFinite() }?.toFloat()?.coerceIn(-90f, 90f) ?: 0f).pulseMs(true)
}
