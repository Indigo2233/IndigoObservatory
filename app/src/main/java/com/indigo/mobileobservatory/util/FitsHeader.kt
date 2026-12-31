package com.indigo.mobileobservatory.util

import java.io.File
import java.io.RandomAccessFile

/** A parsed FITS header whose reader is positioned at the associated data block. */
data class FitsHeader(
    val cards: Map<String, String>,
    val dataOffset: Long
) {
    operator fun get(key: String): String? = cards[key]

    operator fun contains(key: String): Boolean = cards.containsKey(key)

    fun intValue(key: String): Int? = cards[key]?.toIntOrNull()

    fun longValue(key: String): Long? = cards[key]?.toLongOrNull()

    fun doubleValue(key: String): Double? =
        cards[key]?.replace('D', 'E', ignoreCase = true)?.toDoubleOrNull()
}

/** BITDEPTH can name the ADC resolution even when the data have already been shifted
 * to fill the container. Only VALIDBIT declares a right-aligned sample range. */
internal val FitsHeader.ambiguousIntegerDepth: Boolean
    get() = "VALIDBIT" !in this && "BITDEPTH" in this && intValue("BITDEPTH") != intValue("BITPIX")

/** The two origins are intentionally independent. The first is relative to the camera
 * readout, the second to the delivered frame. Neither is a CFA phase or XORGSUBF. */
data class FitsReadoutCrop(
    val readoutX: Int?, val readoutY: Int?, val scale: Int?,
    val windowX: Int?, val windowY: Int?
) {
    internal val valid: Boolean get() =
        (readoutX != null || windowX != null) &&
            (if (readoutX == null) readoutY == null && scale == null
             else readoutX >= 0 && readoutY != null && readoutY >= 0 && scale != null && scale > 0) &&
            (if (windowX == null) windowY == null else windowX >= 0 && windowY != null && windowY >= 0)
}

internal data class FitsSubframeMetadata(
    val originX: Int?, val originY: Int?, val indigo: FitsReadoutCrop?,
    val cropped: Boolean, val valid: Boolean
)

/** Keep missing coordinates unknown. A legacy header without any crop cards is
 * readable, whereas an explicit but incomplete Indigo crop cannot prove alignment. */
internal val FitsHeader.subframe: FitsSubframeMetadata
    get() {
        var valid = true
        fun coordinate(key: String): Int? {
            if (key !in this) return null
            return intValue(key)?.takeIf { it >= 0 } ?: run { valid = false; null }
        }
        val x = coordinate("XORGSUBF")
        val y = coordinate("YORGSUBF")
        val flag = this["INDGCROP"]
        val hasCrop = flag == "T" || "INDGROIX" in this || "INDGROIY" in this || "INDGRSCL" in this ||
            "INDGWINX" in this || "INDGWINY" in this
        val crop = if (hasCrop) FitsReadoutCrop(
            coordinate("INDGROIX"), coordinate("INDGROIY"), coordinate("INDGRSCL"),
            coordinate("INDGWINX"), coordinate("INDGWINY")
        ) else null
        val cropped = hasCrop || (x ?: 0) > 0 || (y ?: 0) > 0
        return FitsSubframeMetadata(x, y, crop, cropped, valid && crop?.valid != false &&
            (flag == null || flag == "T" || flag == "F" && !cropped))
    }

/** Shared bounded parser for FITS primary and extension headers. */
object FitsHeaderParser {
    const val BLOCK_SIZE = 2880
    const val CARD_SIZE = 80
    const val DEFAULT_MAX_CARDS = 12_000

    fun read(file: File, maxCards: Int = DEFAULT_MAX_CARDS): FitsHeader =
        RandomAccessFile(file, "r").use { read(it, maxCards) }

    /** Reads from the current HDU and advances [reader] to the first byte of its data block. */
    fun read(reader: RandomAccessFile, maxCards: Int = DEFAULT_MAX_CARDS): FitsHeader {
        require(maxCards > 0) { "FITS header card limit must be positive" }
        val cards = linkedMapOf<String, String>()
        // Read the padded header one block at a time. Review can inspect hundreds
        // of files and should not need separate stat/seek/read calls per card.
        val bytes = ByteArray(BLOCK_SIZE)
        val length = reader.length()
        repeat(maxCards) { index ->
            val offset = index % (BLOCK_SIZE / CARD_SIZE) * CARD_SIZE
            if (offset == 0) {
                require(length - reader.filePointer >= BLOCK_SIZE) { "Truncated FITS header block" }
                reader.readFully(bytes)
            }
            val card = String(bytes, offset, CARD_SIZE, Charsets.US_ASCII)
            val key = card.substring(0, 8).trim()
            if (key == "END") {
                return FitsHeader(cards.toMap(), reader.filePointer)
            }
            if (key.isNotEmpty() && card.getOrNull(8) == '=') {
                cards[key] = parseValue(card.substring(10))
            }
        }
        error("FITS header exceeds safe card limit")
    }

    /** FITS comments start at `/` only outside quoted string values. */
    private fun parseValue(field: String): String {
        val value = field.trimStart()
        if (!value.startsWith('\'')) return value.substringBefore('/').trim()

        val parsed = StringBuilder()
        var index = 1
        while (index < value.length) {
            val character = value[index]
            if (character == '\'') {
                if (value.getOrNull(index + 1) == '\'') {
                    parsed.append('\'')
                    index += 2
                    continue
                }
                return parsed.toString().trimEnd()
            }
            parsed.append(character)
            index++
        }
        return parsed.toString().trimEnd()
    }
}
