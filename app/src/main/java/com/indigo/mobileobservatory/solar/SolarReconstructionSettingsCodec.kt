package com.indigo.mobileobservatory.solar

import org.json.JSONArray
import org.json.JSONObject

/** Shared wire and manifest representation for solar reconstruction parameters. */
internal object SolarReconstructionSettingsCodec {
    fun encode(settings: SolarReconstructionSettings): JSONObject = JSONObject().apply {
        put("lineShiftPixels", settings.lineShiftPixels)
        put("flipHorizontal", settings.flipHorizontal)
        put("flipVertical", settings.flipVertical)
        put("rotationDegrees", settings.rotationDegrees)
        put("frameStride", settings.frameStride)
        put("correctDisk", settings.correctDisk)
        put("invertProminences", settings.invertProminences)
        put("prominenceStrength", settings.prominenceStrength)
        put("wavelengthAngstrom", settings.wavelengthAngstrom)
        put("dispersionAngstromPerPixel", settings.dispersionAngstromPerPixel)
        put("wingOffsetPixels", settings.wingOffsetPixels)
        put("claheStrength", settings.claheStrength)
        put("displayTone", settings.displayTone.name)
        settings.cropFactor?.let { put("cropFactor", it) }
        put("products", JSONArray(settings.products.map { it.name }.sorted()))
        put("scanCorrection", JSONObject().apply {
            put("bandingAxis", settings.scanCorrection.bandingAxis.name)
            settings.scanCorrection.bandingWidthPixels?.let {
                put("bandingWidthPixels", it)
            }
            put("alignScanRows", settings.scanCorrection.alignScanRows)
            put("correctPeriodicOscillation", settings.scanCorrection.correctPeriodicOscillation)
        })
        put("flat", JSONObject().apply {
            put("synthetic", settings.flat.synthetic)
            put("syntheticStrength", settings.flat.syntheticStrength)
            settings.flat.physicalSourcePath?.let { put("physicalSourcePath", it) }
        })
    }

    fun decode(json: JSONObject): SolarReconstructionSettings {
        val scan = json.optJSONObject("scanCorrection")
        val flat = json.optJSONObject("flat")
        val products = json.optJSONArray("products")
            ?: throw IllegalArgumentException("products is required")
        val parsedProducts = LinkedHashSet<SolarOutputProduct>()
        for (index in 0 until products.length()) {
            val name = products.optString(index)
            val product = SolarOutputProduct.entries.firstOrNull { it.name == name }
                ?: throw IllegalArgumentException("unsupported solar product")
            parsedProducts += product
        }
        return SolarReconstructionSettings(
            lineShiftPixels = json.getDouble("lineShiftPixels"),
            flipHorizontal = json.getBoolean("flipHorizontal"),
            flipVertical = json.getBoolean("flipVertical"),
            rotationDegrees = json.getInt("rotationDegrees"),
            frameStride = json.getInt("frameStride"),
            correctDisk = json.optBoolean("correctDisk", true),
            invertProminences = json.optBoolean("invertProminences", false),
            prominenceStrength = json.optInt("prominenceStrength", 100),
            wavelengthAngstrom = json.optDouble("wavelengthAngstrom", 0.0),
            dispersionAngstromPerPixel = json.optDouble("dispersionAngstromPerPixel", 0.0),
            wingOffsetPixels = json.optDouble("wingOffsetPixels", 2.0),
            // Older manifests describe images rendered with the full upstream CLAHE blend.
            claheStrength = json.optInt("claheStrength", 100).coerceIn(0, 100),
            displayTone = SolarDisplayTone.entries.firstOrNull {
                it.name == json.optString("displayTone")
            } ?: SolarDisplayTone.STANDARD,
            cropFactor = json.optNullableDouble("cropFactor"),
            scanCorrection = scan?.let { scanJson ->
                SolarScanCorrectionSettings(
                    bandingAxis = SolarBandingAxis.entries.firstOrNull {
                        it.name == scanJson.optString("bandingAxis", SolarBandingAxis.OFF.name)
                    } ?: SolarBandingAxis.OFF,
                    bandingWidthPixels = scanJson.optInt("bandingWidthPixels", 0).takeIf { width -> width > 0 },
                    alignScanRows = scanJson.optBoolean("alignScanRows", false),
                    correctPeriodicOscillation = scanJson.optBoolean("correctPeriodicOscillation", false)
                )
            } ?: SolarScanCorrectionSettings(),
            flat = flat?.let {
                SolarFlatSettings(
                    synthetic = it.optBoolean("synthetic", false),
                    syntheticStrength = it.optInt("syntheticStrength", 100),
                    physicalSourcePath = it.optNullableString("physicalSourcePath")
                )
            } ?: SolarFlatSettings(),
            products = parsedProducts
        )
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key).takeIf(String::isNotBlank)

    private fun JSONObject.optNullableDouble(key: String): Double? =
        if (!has(key) || isNull(key)) null else {
            val value = getDouble(key)
            if (!value.isFinite()) throw IllegalArgumentException("$key must be finite")
            value
        }
}
