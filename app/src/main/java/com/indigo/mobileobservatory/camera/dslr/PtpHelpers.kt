package com.indigo.mobileobservatory.camera.dslr

import com.indigo.mobileobservatory.camera.DslrStillFormat

object PtpJpeg {
    /** Known Nikon Live View binary header lengths: 384 (D5100/D610/D750/D850/Z6/D6), 128 (D90/D5000), 64 (D300/D700). */
    private val KNOWN_NIKON_LV_OFFSETS = intArrayOf(0, 64, 128, 384)

    fun isJpegHeader(bytes: ByteArray): Boolean =
        bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()

    /** Matches little-endian (`II*\0`) and big-endian (`MM\0*`) TIFF headers used by Nikon `.NEF`/`.NRW` & `.DNG`. */
    fun isTiffRawHeader(bytes: ByteArray): Boolean =
        bytes.size >= 4 && (
            (bytes[0] == 0x49.toByte() &&
                bytes[1] == 0x49.toByte() &&
                bytes[2] == 0x2A.toByte() &&
                bytes[3] == 0x00.toByte()) ||
                (bytes[0] == 0x4D.toByte() &&
                    bytes[1] == 0x4D.toByte() &&
                    bytes[2] == 0x00.toByte() &&
                    bytes[3] == 0x2A.toByte())
            )

    fun extract(payload: ByteArray): ByteArray? {
        if (payload.size < 24) return null
        val start = findJpegSoi(payload) ?: return null
        // Use the LAST FF D9 marker so an embedded EXIF thumbnail EOI never truncates the main JPEG.
        val eoi = lastIndexOfEoi(payload, start + 2)
        val end = if (eoi != null) eoi + 2 else payload.size
        if (end - start < 24) return null
        return payload.copyOfRange(start, end)
    }

    private fun findJpegSoi(data: ByteArray): Int? {
        for (offset in KNOWN_NIKON_LV_OFFSETS) {
            if (isJpegSoiAt(data, offset)) return offset
        }
        for (i in 0..data.size - 3) {
            if (isJpegSoiAt(data, i)) return i
        }
        // Fallback for synthetic 2-byte SOI test vectors without a third 0xFF marker.
        for (i in 0..data.size - 2) {
            if (data[i] == 0xFF.toByte() && data[i + 1] == 0xD8.toByte()) return i
        }
        return null
    }

    private fun isJpegSoiAt(data: ByteArray, index: Int): Boolean {
        if (index < 0 || index + 2 >= data.size) return false
        return data[index] == 0xFF.toByte() &&
            data[index + 1] == 0xD8.toByte() &&
            data[index + 2] == 0xFF.toByte()
    }

    private fun lastIndexOfEoi(data: ByteArray, minIndex: Int): Int? {
        for (i in data.size - 2 downTo minIndex) {
            if (data[i] == 0xFF.toByte() && data[i + 1] == 0xD9.toByte()) {
                return i
            }
        }
        return null
    }
}

object PtpExposureTime {
    /**
     * Filters out Nikon/PTP special shutter sentinels:
     * 0xFFFFFFFF = Bulb, 0xFFFFFFFE = Time, 0xFFFFFFFD = Extended/Time (Z 6 / Z 7 / D6 / D850).
     */
    fun isTimedValue(value: Long): Boolean {
        if (value <= 0L) return false
        val u32 = value and 0xFFFFFFFFL
        return u32 < 0xFFFFFFF0L
    }

    fun hasBulb(enumValues: List<Long>): Boolean =
        enumValues.any { (it and 0xFFFFFFFFL) == PtpConstants.SHUTTER_BULB }

    fun toMicroseconds(native: Long, enumValues: List<Long>): Float {
        if (!isTimedValue(native)) {
            val legalMax = enumValues.filter(::isTimedValue).maxOrNull() ?: return 30_000_000f
            return toMicroseconds(legalMax, enumValues)
        }
        val positive = (enumValues + native).filter(::isTimedValue)
        val max = positive.maxOrNull() ?: return native.toFloat()
        val us = when {
            max >= 1_000_000L -> native.toFloat()
            max >= 50_000L -> native * 100f
            else -> native.toFloat()
        }
        return us.coerceAtLeast(1f)
    }

    fun fromMicroseconds(us: Float, enumValues: List<Long>): Long {
        val legal = enumValues.filter(::isTimedValue)
        if (legal.isEmpty()) return us.toLong().coerceAtLeast(1L)
        return legal.minBy { kotlin.math.abs(toMicroseconds(it, legal) - us) }
    }

    /** Decodes Nikon 0xD100 rational shutter speed ((numerator shl 16) or denominator) to microseconds. */
    fun nikonRationalToMicroseconds(packed: Long): Float? {
        val u32 = packed and 0xFFFFFFFFL
        if (u32 >= 0xFFFFFFF0L) return null
        val numerator = ((u32 ushr 16) and 0xFFFFL).toInt()
        val denominator = (u32 and 0xFFFFL).toInt()
        if (numerator <= 0 || denominator <= 0 || numerator == 0xFFFF || denominator >= 0xFFFE) {
            return null
        }
        return (numerator.toDouble() * 1_000_000.0 / denominator.toDouble()).toFloat()
    }

    fun nikonRationalFromMicroseconds(us: Float, enumValues: List<Long>): Long? {
        val candidates = enumValues.mapNotNull { raw ->
            nikonRationalToMicroseconds(raw)?.let { raw to it }
        }
        if (candidates.isEmpty()) return null
        return candidates.minBy { kotlin.math.abs(it.second - us) }.first
    }
}

object NikonCompression {
    /**
     * Nikon 0x5004 CompressionSetting conventions across D-series & Z-series:
     * 0..3 = JPEG Basic / Normal / Fine / Fine* (Z-series adds extra star/size variants, RAW typically 4 on D610 or 4..13 on Z6).
     * Specifically:
     * - D5000/D5100/D610/D750/D810: 0=Basic, 1=Normal, 2=Fine, 4=RAW, 5=RAW+Basic, 6=RAW+Normal, 7=RAW+Fine.
     * - Z 6 / Z 7 / D850 / D6: 0..5=JPEG variants, 6=RAW, 7..13=RAW+JPEG variants (or 4=RAW when max<=8).
     */
    fun chooseOverride(desc: PtpPropertyDesc?, requested: DslrStillFormat): Long? {
        if (desc == null || !desc.writable || desc.enumValues.isEmpty()) return null
        val allowed = desc.enumValues
        val maxVal = allowed.maxOrNull() ?: return null
        val rawCode = if (maxVal >= 10L && 6L in allowed) 6L else 4L
        val current = desc.currentValue

        val currentHasJpeg = current < rawCode || current > rawCode
        val currentHasRaw = current >= rawCode

        return when (requested) {
            DslrStillFormat.JPEG -> {
                if (current < rawCode) null
                else allowed.filter { it < rawCode }.maxOrNull()
            }
            DslrStillFormat.RAW -> {
                if (currentHasRaw) null
                else if (rawCode in allowed) rawCode
                else allowed.filter { it >= rawCode }.minOrNull()
            }
            DslrStillFormat.JPEG_PLUS_RAW -> {
                if (currentHasRaw && currentHasJpeg) null
                else allowed.filter { it > rawCode }.maxOrNull()
            }
        }
    }
}

object NikonSerialNumber {
    /** Cleans Nikon 32-char zero-padded PTP serial strings while keeping distinct camera IDs intact. */
    fun clean(ptpSerial: String, usbSerial: String?, fallback: String): String {
        val usb = usbSerial?.trim()?.trimStart('0')?.takeIf { it.isNotEmpty() }
        if (usb != null) return usb
        val raw = ptpSerial.trim()
        if (raw.isEmpty()) return fallback
        if (raw.length >= 20 && raw.endsWith("000000000000")) {
            val trimmedRight = raw.trimEnd('0')
            if (trimmedRight.length >= 5) return trimmedRight
        }
        if (raw.length >= 20 && raw.startsWith("000000000000")) {
            val trimmedLeft = raw.trimStart('0')
            if (trimmedLeft.length >= 5) return trimmedLeft
        }
        return raw
    }
}

data class NikonLiveViewOps(val start: Int, val end: Int, val getImage: Int)

object NikonLiveView {
    fun detect(info: PtpDeviceInfo?): NikonLiveViewOps? {
        if (info == null) return null
        val start = listOf(
            PtpConstants.OC_NIKON_START_LIVE_VIEW,
            0x90C7
        ).firstOrNull { it == PtpConstants.OC_NIKON_START_LIVE_VIEW && info.hasOperation(it) }
        val end = listOf(
            PtpConstants.OC_NIKON_END_LIVE_VIEW,
            0x90C8
        ).firstOrNull { it == PtpConstants.OC_NIKON_END_LIVE_VIEW && info.hasOperation(it) }
        val getImage = listOf(
            PtpConstants.OC_NIKON_GET_LIVE_VIEW_IMAGE
        ).firstOrNull { info.hasOperation(it) }
        if (start != null && end != null && getImage != null) {
            return NikonLiveViewOps(start, end, getImage)
        }
        val nikon = info.manufacturer.contains("Nikon", ignoreCase = true) ||
            info.vendorExtensionId == 10L
        return if (nikon) {
            NikonLiveViewOps(
                PtpConstants.OC_NIKON_START_LIVE_VIEW,
                PtpConstants.OC_NIKON_END_LIVE_VIEW,
                PtpConstants.OC_NIKON_GET_LIVE_VIEW_IMAGE
            )
        } else {
            null
        }
    }
}

object NikonUsbModels {
    private val KNOWN_PIDS = mapOf(
        0x0406 to "Nikon D70",
        0x040A to "Nikon D50",
        0x040E to "Nikon D70s",
        0x0410 to "Nikon D200",
        0x0412 to "Nikon D80",
        0x0414 to "Nikon D40",
        0x0418 to "Nikon D40X",
        0x041A to "Nikon D300",
        0x041C to "Nikon D3",
        0x041E to "Nikon D60",
        0x0420 to "Nikon D3X",
        0x0421 to "Nikon D90",
        0x0422 to "Nikon D700",
        0x0423 to "Nikon D5000",
        0x0424 to "Nikon D3000",
        0x0425 to "Nikon D300S",
        0x0426 to "Nikon D3S",
        0x0427 to "Nikon D3100",
        0x0428 to "Nikon D7000",
        0x0429 to "Nikon D5100",
        0x042A to "Nikon D4",
        0x042B to "Nikon D800",
        0x042C to "Nikon D3200",
        0x042D to "Nikon D600",
        0x042E to "Nikon D800E",
        0x042F to "Nikon D5200",
        0x0430 to "Nikon D7100",
        0x0431 to "Nikon D5300",
        0x0432 to "Nikon Df",
        0x0433 to "Nikon D3300",
        0x0434 to "Nikon D610",
        0x0435 to "Nikon D4S",
        0x0436 to "Nikon D810",
        0x0437 to "Nikon D750",
        0x0438 to "Nikon D5500",
        0x0439 to "Nikon D7200",
        0x043A to "Nikon D810A",
        0x043B to "Nikon D5",
        0x043C to "Nikon D500",
        0x043D to "Nikon D3400",
        0x043F to "Nikon D5600",
        0x0440 to "Nikon D7500",
        0x0441 to "Nikon D850",
        0x0442 to "Nikon D3500",
        0x0443 to "Nikon Z 6",
        0x0444 to "Nikon Z 7",
        0x0446 to "Nikon Z 50",
        0x0448 to "Nikon D780",
        0x044A to "Nikon D6",
        0x044C to "Nikon Z 5",
        0x044D to "Nikon Z 6 II",
        0x044E to "Nikon Z 7 II",
        0x044F to "Nikon Z fc",
        0x0450 to "Nikon Z 9",
        0x0451 to "Nikon Z 30",
        0x0452 to "Nikon Z 8",
        0x0454 to "Nikon Z f",
        0x0456 to "Nikon Z 6 III",
        0x0458 to "Nikon Z 50 II",
        0x045A to "Nikon Z 5 II"
    )

    fun modelName(productId: Int, usbProductName: String?): String {
        KNOWN_PIDS[productId]?.let { return it }
        val cleaned = usbProductName?.trim()?.takeIf { it.isNotEmpty() }
        if (cleaned != null) {
            return if (cleaned.startsWith("Nikon", ignoreCase = true)) cleaned else "Nikon $cleaned"
        }
        return "Nikon PTP (0x${productId.toString(16).uppercase()})"
    }
}
