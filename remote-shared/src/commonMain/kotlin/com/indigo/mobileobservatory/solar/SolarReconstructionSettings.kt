package com.indigo.mobileobservatory.solar

import kotlinx.serialization.json.*

enum class SolarOutputProduct(val nativeMask: Int) {
    DISPLAY_PNG(1),
    LINEAR_FITS(4),
    LINEAR_PNG(2),
    ENHANCED_PNG(8),
    NEGATIVE_PNG(16),
    ECLIPSE_PNG(32),
    HYDROGEN_PNG(64),
    CALCIUM_PNG(128),
    HELIUM_PNG(256),
    DOPPLER_PNG(512),
    HYDROGEN_CLAHE_PNG(1024),
    CALCIUM_CLAHE_PNG(2048),
    HELIUM_CLAHE_PNG(4096),
    SAMPLED_FITS(8192);

    val usesClahe: Boolean get() = when (this) {
        ENHANCED_PNG, HYDROGEN_CLAHE_PNG, CALCIUM_CLAHE_PNG, HELIUM_CLAHE_PNG -> true
        else -> false
    }

    val bytesPerPixelEstimate: Int get() = when (this) {
        HYDROGEN_PNG, CALCIUM_PNG, HELIUM_PNG, DOPPLER_PNG,
        HYDROGEN_CLAHE_PNG, CALCIUM_CLAHE_PNG, HELIUM_CLAHE_PNG -> 3
        else -> 2
    }
}

enum class SolarDisplayTone(val nativeId: Int) {
    STANDARD(0),
    DARKER(1),
    BRIGHTER(2)
}

enum class SolarBandingAxis {
    OFF,
    AUTO,
    VERTICAL,
    HORIZONTAL
}

data class SolarScanCorrectionSettings(
    val bandingAxis: SolarBandingAxis = SolarBandingAxis.OFF,
    val bandingWidthPixels: Int? = null,
    val alignScanRows: Boolean = false,
    val correctPeriodicOscillation: Boolean = false
) {
    init {
        require(bandingWidthPixels == null || (bandingWidthPixels in 7..51 && bandingWidthPixels % 2 == 1)) {
            "Banding reference width must be an odd value from 7 to 51 pixels."
        }
    }
}

data class SolarFlatSettings(
    val synthetic: Boolean = false,
    val syntheticStrength: Int = 100,
    val physicalSourcePath: String? = null
) {
    init {
        require(syntheticStrength in 1..100)
        require(physicalSourcePath == null || physicalSourcePath.isNotBlank())
        require(!synthetic || physicalSourcePath == null) {
            "Synthetic and physical flat correction are mutually exclusive."
        }
    }
}

data class SolarReconstructionSettings(
    val lineShiftPixels: Double = 0.0,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val rotationDegrees: Int = 0,
    val frameStride: Int = 1,
    val scanCorrection: SolarScanCorrectionSettings = SolarScanCorrectionSettings(),
    val flat: SolarFlatSettings = SolarFlatSettings(),
    val products: Set<SolarOutputProduct> = setOf(
        SolarOutputProduct.DISPLAY_PNG,
        SolarOutputProduct.LINEAR_FITS
    ),
    val correctDisk: Boolean = true,
    val invertProminences: Boolean = false,
    val prominenceStrength: Int = 100,
    val wavelengthAngstrom: Double = 0.0,
    val dispersionAngstromPerPixel: Double = 0.0,
    val wingOffsetPixels: Double = 2.0,
    val cropFactor: Double? = null,
    val claheStrength: Int = DEFAULT_CLAHE_STRENGTH,
    val displayTone: SolarDisplayTone = SolarDisplayTone.STANDARD
) {
    companion object {
        const val DEFAULT_CLAHE_STRENGTH = 50
    }

    val hasRequiredDispersion: Boolean
        get() = SolarOutputProduct.DOPPLER_PNG !in products || dispersionAngstromPerPixel != 0.0

    init {
        require(lineShiftPixels.isFinite())
        require(rotationDegrees % 90 == 0 && rotationDegrees in 0..270)
        require(frameStride in 1..64)
        require(prominenceStrength in 1..100)
        require(wavelengthAngstrom.isFinite() && wavelengthAngstrom >= 0.0)
        require(dispersionAngstromPerPixel.isFinite())
        require(wingOffsetPixels.isFinite() && wingOffsetPixels >= 0.5)
        require(cropFactor == null || cropFactor in 1.0..2.0)
        require(claheStrength in 0..100)
        require(products.isNotEmpty())
    }
}

/** A physical flat is supplied separately as an opaque Host ID, never a local path. */
fun SolarReconstructionSettings.toRemoteSettings(): JsonObject = buildJsonObject {
    put("lineShiftPixels", lineShiftPixels)
    put("flipHorizontal", flipHorizontal)
    put("flipVertical", flipVertical)
    put("rotationDegrees", rotationDegrees)
    put("frameStride", frameStride)
    put("correctDisk", correctDisk)
    put("invertProminences", invertProminences)
    put("prominenceStrength", prominenceStrength)
    put("wavelengthAngstrom", wavelengthAngstrom)
    put("dispersionAngstromPerPixel", dispersionAngstromPerPixel)
    put("wingOffsetPixels", wingOffsetPixels)
    put("claheStrength", claheStrength)
    put("displayTone", displayTone.name)
    cropFactor?.let { put("cropFactor", it) }
    put("products", JsonArray(products.map { it.name }.sorted().map { JsonPrimitive(it) }))
    put("scanCorrection", buildJsonObject {
        put("bandingAxis", scanCorrection.bandingAxis.name)
        scanCorrection.bandingWidthPixels?.let {
            put("bandingWidthPixels", it)
        }
        put("alignScanRows", scanCorrection.alignScanRows)
        put("correctPeriodicOscillation", scanCorrection.correctPeriodicOscillation)
    })
    put("flat", buildJsonObject {
        put("synthetic", flat.synthetic)
        put("syntheticStrength", flat.syntheticStrength)
    })
}

data class SolarProductFileUi(
    val fileId: String,
    val name: String,
    val product: String,
    val scope: String = "captures",
    val kind: String = "",
    val size: Long = 0,
    val modifiedMs: Long = 0
)
