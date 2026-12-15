package com.indigo.mobileobservatory.astrometry

import com.indigo.mobileobservatory.util.FitsHeader
import com.indigo.mobileobservatory.util.FitsHeaderParser
import com.indigo.mobileobservatory.recording.ImagingCancelCheck
import com.indigo.mobileobservatory.recording.ImagingCodecNative
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/** Direct bilinear CFA-to-luminance conversion for ASTAP. Only three source rows are retained. */
internal class AstapGrayInput private constructor(
    val source: File,
    val header: FitsHeader,
    val width: Int,
    val height: Int,
    val bayerPattern: String,
    private val bytesPerPixel: Int,
    private val bZero: Double
) {
    companion object {
        private val patterns = setOf("RGGB", "GRBG", "GBRG", "BGGR")

        fun inspect(source: File): AstapGrayInput? {
            if (source.extension.lowercase() !in setOf("fit", "fits")) return null
            val header = runCatching { FitsHeaderParser.read(source) }.getOrNull() ?: return null
            if (header.intValue("NAXIS") != 2) return null
            val pattern = header["BAYERPAT"]?.trim()?.uppercase()?.takeIf { it in patterns } ?: return null
            val bitpix = header.intValue("BITPIX") ?: return null
            if (bitpix !in listOf(8, 16)) return null
            if ((header.doubleValue("BSCALE") ?: 1.0) != 1.0) return null
            val width = header.intValue("NAXIS1") ?: return null
            val height = header.intValue("NAXIS2") ?: return null
            if (width < 2 || height < 2) return null
            val bytesPerPixel = bitpix / 8
            if (source.length() < header.dataOffset + width.toLong() * height * bytesPerPixel) return null
            return AstapGrayInput(source, header, width, height, pattern, bytesPerPixel,
                header.doubleValue("BZERO") ?: 0.0)
        }
    }

    fun write(target: File, check: () -> Unit = {}) {
        require(source.canonicalFile != target.canonicalFile && !target.exists()) {
            "Independent solver input required"
        }
        check()
        require(target.createNewFile()) { "Solver input already exists" }
        try {
            check(ImagingCodecNative.available) { "Rust imaging codec is unavailable" }
            BufferedOutputStream(FileOutputStream(target), 65536).use { output ->
                writeHeader(output)
            }
            val patternCode = when (bayerPattern) {
                "RGGB" -> 0
                "GRBG" -> 1
                "GBRG" -> 2
                "BGGR" -> 3
                else -> error("Unsupported Bayer pattern: $bayerPattern")
            }
            ImagingCodecNative.astapGrayWritePixels(
                source.absolutePath,
                target.absolutePath,
                header.dataOffset,
                width,
                height,
                bytesPerPixel,
                bZero,
                patternCode,
                ImagingCancelCheck {
                    check()
                    false
                }
            )
        } catch (failure: Throwable) {
            target.delete()
            throw failure
        }
    }

    private fun writeHeader(output: OutputStream) {
        val numericKeys = setOf(
            "EXPOSURE", "EXPTIME", "GAIN", "GAINDB", "XPIXSZ", "YPIXSZ",
            "FOCALLEN", "FOVH", "FOVW", "PIXSCALE", "RA", "DEC"
        )
        val stringKeys = setOf(
            "DATE-OBS", "DATE_OBS", "INSTRUME", "SOFTWARE", "OBJECT",
            "FILTER", "TELESCOP", "OBJCTRA", "OBJCTDEC", "IMAGETYP"
        )
        val inputBits = header.intValue("VALIDBIT")?.takeIf { it in 1..16 }
            ?: (if (bytesPerPixel == 1) 8 else 16)
        val cards = mutableListOf(
            fitsCard("SIMPLE", "T"),
            fitsCard("BITPIX", "16"),
            fitsCard("NAXIS", "2"),
            fitsCard("NAXIS1", width.toString()),
            fitsCard("NAXIS2", height.toString()),
            fitsCard("BSCALE", "1"),
            fitsCard("BZERO", "32768"),
            fitsCard("VALIDBIT", if (bytesPerPixel == 1) "16" else inputBits.toString())
        )
        header.cards.forEach { (key, value) ->
            if (key in numericKeys && header.doubleValue(key)?.isFinite() == true) {
                cards += fitsCard(key, value)
            }
            if (key in stringKeys) cards += fitsCard(key, "'${value.replace("'", "''")}'")
        }
        for (key in listOf("XBINNING", "YBINNING")) {
            header.intValue(key)?.let { cards += fitsCard(key, it.toString()) }
        }
        cards += fitsCard("DEBAYER", "'BILINEAR'")
        val text = (cards + "END".padEnd(80)).joinToString("")
        output.write(text.padEnd(((text.length + 2879) / 2880) * 2880).toByteArray(Charsets.US_ASCII))
    }

    private fun fitsCard(key: String, value: String): String =
        (key.padEnd(8) + "= " + if (value.startsWith("'")) value else value.padStart(20)).padEnd(80).take(80)
}
