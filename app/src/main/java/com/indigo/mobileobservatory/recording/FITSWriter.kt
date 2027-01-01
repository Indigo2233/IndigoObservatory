package com.indigo.mobileobservatory.recording

import com.indigo.mobileobservatory.camera.Camera
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.GainControlKind
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.Roi
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Origin relative to the current camera readout. It need not be an absolute sensor
 * coordinate (e.g. an effective area excluding overscan), nor a CFA phase. */
data class FitsSubframe(val roi: Roi, val scale: Int)

internal fun Camera.fitsSubframe(roi: Roi = currentRoi): FitsSubframe? {
    if (!supportsHostRoi) return null
    val info = cameraInfo
    val scale = roiSensorScale
    val cropped = roi.x != 0 || roi.y != 0 || info != null &&
        (roi.width.toLong() * scale < info.sensorWidth || roi.height.toLong() * scale < info.sensorHeight)
    return if (cropped) FitsSubframe(roi, scale) else null
}

class FITSWriter {

    companion object {
        private const val CARD_LEN = 80
    }

    fun write(
        file: File,
        frame: FrameData,
        exposureSeconds: Float,
        gain: Float,
        gainKind: GainControlKind = GainControlKind.NATIVE_GAIN,
        gainLabel: String = "Gain",
        gainUnit: String? = null,
        gainDbEquivalent: Float? = null,
        cameraName: String? = null,
        filterName: String? = null,
        configuredFormat: PixelFormat? = null,
        pixelSizeUm: Float? = null,
        focalLengthMm: Float? = null,
        binning: Int = 1,
        exposureStartedAt: Instant? = null,
        imageType: String? = null,
        verifiedSamples: Boolean = true,
        subframe: FitsSubframe? = null,
        recordingCrop: Roi? = null
    ): Long {
        val effectiveFormat = configuredFormat ?: frame.pixelFormat
        if (effectiveFormat.isRgb || frame.pixelFormat.isRgb) {
            error("RGB frames cannot be written as single-channel FITS")
        }
        val is16 = effectiveFormat.isHighBit
        val bitpix = if (is16) 16 else 8
        val naxis1 = frame.width
        val naxis2 = frame.height
        // DATE-OBS is the start of the exposure. The frame reaches us once it has finished, so
        // without an explicit start time we walk back by the exposure length.
        val startedAt = exposureStartedAt
            ?: Instant.now().minusMillis((exposureSeconds.toDouble() * 1000.0).toLong())
        val dateObs = DateTimeFormatter.ISO_INSTANT.format(startedAt.atOffset(ZoneOffset.UTC))

        val cards = mutableListOf<String>()
        cards.add(fitsCard("SIMPLE", "T", "conforms to FITS standard"))
        cards.add(fitsCard("BITPIX", bitpix.toString(), "bits per pixel"))
        cards.add(fitsCard("NAXIS", "2", "number of axes"))
        cards.add(fitsCard("NAXIS1", naxis1.toString(), "width"))
        cards.add(fitsCard("NAXIS2", naxis2.toString(), "height"))
        // Keep readout and tracking origins separate. BAYERPAT already refers to the saved pixels.
        if (subframe != null || recordingCrop != null) {
            cards.add(fitsCard("INDGCROP", "T", "Cropped field"))
            subframe?.let {
                cards.add(fitsCard("INDGROIX", it.roi.x.toString(), "ROI X in camera readout units"))
                cards.add(fitsCard("INDGROIY", it.roi.y.toString(), "ROI Y in camera readout units"))
                cards.add(fitsCard("INDGRSCL", it.scale.toString(), "Sensor pixels per ROI unit"))
            }
            recordingCrop?.let {
                cards.add(fitsCard("INDGWINX", it.x.toString(), "Tracking X in delivered pixels"))
                cards.add(fitsCard("INDGWINY", it.y.toString(), "Tracking Y in delivered pixels"))
            }
        }
        if (!verifiedSamples) cards.add(fitsCard("INDGRAW", "F", "Unverified sampling, display only"))
        cards.add(fitsCard("VALIDBIT", effectiveFormat.nativeBits.toString(), "valid sensor bits before FITS container"))
        if (is16) {
            cards.add(fitsCard("BZERO", "32768", "offset for unsigned 16-bit"))
            cards.add(fitsCard("BSCALE", "1", "default scaling"))
        }
        cards.add(fitsCard("EXPOSURE", "%.6f".format(java.util.Locale.ROOT, exposureSeconds), "exposure time in seconds"))
        if (gainKind == GainControlKind.ISO) {
            cards.add(fitsCard("ISOSPEED", gain.toInt().toString(), "camera ISO speed"))
        } else {
            val gainComment = listOfNotNull(gainLabel, gainUnit?.takeIf { it.isNotBlank() })
                .joinToString(" ") + " native value"
            cards.add(fitsCard("GAIN", "%.2f".format(java.util.Locale.ROOT, gain), gainComment))
            gainDbEquivalent?.let { db ->
                cards.add(fitsCard("GAINDB", "%.2f".format(java.util.Locale.ROOT, db), "gain equivalent in dB"))
            }
        }
        cards.add(fitsCard("DATE-OBS", "'$dateObs'", "observation date"))
        cards.add(fitsCard("INSTRUME", "'${cameraName ?: "Camera"}'", "instrument"))
        imageType?.takeIf { it.isNotBlank() }?.let { type ->
            cards.add(fitsCard("IMAGETYP", "'${type.uppercase()}'", "image type"))
        }
        if (pixelSizeUm != null && pixelSizeUm > 0f) {
            cards.add(fitsCard("XPIXSZ", "%.4f".format(java.util.Locale.ROOT, pixelSizeUm), "pixel size in microns"))
            cards.add(fitsCard("YPIXSZ", "%.4f".format(java.util.Locale.ROOT, pixelSizeUm), "pixel size in microns"))
        }
        cards.add(fitsCard("XBINNING", binning.coerceAtLeast(1).toString(), "binning factor"))
        cards.add(fitsCard("YBINNING", binning.coerceAtLeast(1).toString(), "binning factor"))
        if (focalLengthMm != null && focalLengthMm > 0f) {
            cards.add(fitsCard("FOCALLEN", "%.3f".format(java.util.Locale.ROOT, focalLengthMm), "focal length in mm"))
            if (pixelSizeUm != null && pixelSizeUm > 0f) {
                val arcsecPerPixel = 206.265 * pixelSizeUm * binning.coerceAtLeast(1) / focalLengthMm
                cards.add(fitsCard("PIXSCALE", "%.6f".format(java.util.Locale.ROOT, arcsecPerPixel), "arcsec per pixel"))
                cards.add(fitsCard("FOVW", "%.6f".format(java.util.Locale.ROOT, arcsecPerPixel * naxis1 / 3600.0), "field width in degrees"))
                cards.add(fitsCard("FOVH", "%.6f".format(java.util.Locale.ROOT, arcsecPerPixel * naxis2 / 3600.0), "field height in degrees"))
            }
        }
        if (filterName != null) {
            cards.add(fitsCard("FILTER", "'$filterName'", "filter name"))
        }
        if (effectiveFormat.isBayer) {
            val bayerPat = when {
                effectiveFormat.name.startsWith("BAYER_RG") -> "RGGB"
                effectiveFormat.name.startsWith("BAYER_GR") -> "GRBG"
                effectiveFormat.name.startsWith("BAYER_GB") -> "GBRG"
                effectiveFormat.name.startsWith("BAYER_BG") -> "BGGR"
                else -> null
            }
            if (bayerPat != null) {
                cards.add(fitsCard("BAYERPAT", "'$bayerPat'", "Bayer pattern"))
            }
        }
        cards.add(fitsCard("SOFTWARE", "'MobileObservatory'", "capture software"))
        cards.add(fitsEndCard())

        val pixels = frame.width.toLong() * frame.height.toLong()
        require(frame.width > 0 && frame.height > 0 && pixels <= Int.MAX_VALUE) { "Invalid FITS dimensions" }
        val pixelCount = pixels.toInt()
        val frameBpp = frame.pixelFormat.bytesPerPixel
        if (is16 && frameBpp >= 2) {
            require(pixels * 2 <= frame.data.size) { "Truncated FITS frame" }
        }
        val headerBytes = buildHeader(cards)
        return ImagingCodecNative.fitsWriteFile(
            path = file.absolutePath,
            header = headerBytes,
            source = frame.data,
            pixelCount = pixelCount,
            frameBytesPerPixel = frameBpp,
            is16Bit = is16,
            targetBits = effectiveFormat.nativeBits
        )
    }

    private fun buildHeader(cards: List<String>): ByteArray {
        return ImagingCodecNative.fitsHeader(cards.toTypedArray())
    }

    private fun fitsCard(keyword: String, value: String, comment: String): String {
        val kw = keyword.padEnd(8).take(8)
        val card = if (value.startsWith("'")) {
            "$kw= $value"
        } else {
            "$kw= ${value.padStart(20)}"
        }
        val withComment = "$card / $comment"
        return withComment.padEnd(CARD_LEN).take(CARD_LEN)
    }

    private fun fitsEndCard(): String = "END".padEnd(CARD_LEN)
}
