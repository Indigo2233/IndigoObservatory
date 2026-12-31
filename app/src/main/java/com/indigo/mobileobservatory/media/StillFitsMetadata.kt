package com.indigo.mobileobservatory.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import com.indigo.mobileobservatory.util.FitsHeaderParser
import com.indigo.mobileobservatory.util.ImageUtils
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt
import org.json.JSONObject

enum class ExposureDiagnosticStatus(val fitsCode: String) {
    NORMAL("NORMAL"),
    CLIPPED_HIGHLIGHTS("CLIPPED_HI"),
    OVEREXPOSED("OVEREXPOSED"),
    DARK_FRAME("DARK_FRAME"),
    UNKNOWN("UNKNOWN")
}

data class CameraExifSnapshot(
    val make: String? = null,
    val model: String? = null,
    val software: String? = null,
    val dateTimeOriginal: String? = null,
    val subSecOriginal: String? = null,
    val exposureTimeSec: Double? = null,
    val exposureRational: String? = null,
    val isoSpeed: Int? = null,
    val fNumber: Double? = null,
    val focalLengthMm: Double? = null,
    val exposureProgram: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val bitsPerSample: Int? = null
) {
    val dateObsUtcIso: String?
        get() {
            val raw = dateTimeOriginal?.trim()?.takeIf { it.length >= 19 } ?: return null
            val normalized = raw.take(10).replace(':', '-') + "T" + raw.substring(11, 19)
            val sub = subSecOriginal?.trim()?.filter(Char::isDigit)?.take(3)
            val withSub = if (!sub.isNullOrEmpty()) "$normalized.${sub.padEnd(3, '0')}" else normalized
            return runCatching {
                val ldt = LocalDateTime.parse(withSub)
                DateTimeFormatter.ISO_INSTANT.format(ldt.atZone(ZoneId.systemDefault()).toInstant())
            }.getOrNull()
        }

    val exposureProgramName: String?
        get() = when (exposureProgram) {
            0 -> "Undefined/Bulb"
            1 -> "Manual"
            2 -> "Program AE"
            3 -> "Aperture Priority"
            4 -> "Shutter Priority"
            5 -> "Creative"
            6 -> "Action"
            7 -> "Portrait"
            8 -> "Landscape"
            else -> null
        }
}

data class ExposurePixelStats(
    val minVal: Double,
    val maxVal: Double,
    val meanVal: Double,
    val fullScale: Double,
    val saturatedPercent: Double,
    val darkPercent: Double,
    val status: ExposureDiagnosticStatus
) {
    companion object {
        fun classify(
            minVal: Double,
            maxVal: Double,
            meanVal: Double,
            fullScale: Double,
            saturatedPercent: Double,
            darkPercent: Double
        ): ExposurePixelStats {
            val safeScale = if (fullScale > 0.0) fullScale else 255.0
            val meanNorm = (meanVal / safeScale) * 255.0
            val maxNorm = (maxVal / safeScale) * 255.0
            val status = when {
                saturatedPercent >= 85.0 || meanNorm >= 248.0 -> ExposureDiagnosticStatus.OVEREXPOSED
                saturatedPercent >= 15.0 -> ExposureDiagnosticStatus.CLIPPED_HIGHLIGHTS
                maxNorm <= 8.0 || (darkPercent >= 98.0 && meanNorm <= 2.5) -> ExposureDiagnosticStatus.DARK_FRAME
                else -> ExposureDiagnosticStatus.NORMAL
            }
            return ExposurePixelStats(
                minVal = minVal,
                maxVal = maxVal,
                meanVal = meanVal,
                fullScale = safeScale,
                saturatedPercent = saturatedPercent,
                darkPercent = darkPercent,
                status = status
            )
        }
    }
}

data class CaptureFitsContext(
    val requestedExposureSec: Double? = null,
    val requestedIso: Int? = null,
    val requestedGain: Double? = null,
    val gainDb: Double? = null,
    val bulbMode: Boolean = false,
    val cameraName: String? = null,
    val filterName: String? = null,
    val targetName: String? = null,
    val imageType: String? = null,
    val focalLengthMm: Double? = null,
    val pixelSizeUm: Double? = null,
    val binning: Int = 1,
    val exposureStartedAt: Instant? = null,
    val companionRawFileName: String? = null,
    val sourceFormat: String = "JPEG"
)

data class StillFitsInspection(
    val cards: Map<String, String>,
    val headerLines: List<String>,
    val headerText: String,
    val headlineSummary: String,
    val listRowSummary: String,
    val status: ExposureDiagnosticStatus,
    val fitsHeaderFile: File?
)

/**
 * Camera-agnostic EXIF/TIFF verifier, standard 80-column 2880-byte FITS header sidecar generator,
 * and streaming full-resolution 3-plane standard FITS writer for DSLR/mirrorless & astro captures.
 */
object StillFitsMetadata {
    const val FITS_BLOCK_BYTES = 2880
    const val FITS_CARD_BYTES = 80

    private data class RowSummary(val revision: String, val text: String)
    private val rowSummaryCache = ConcurrentHashMap<String, RowSummary>()

    fun fitsHeaderSidecar(file: File): File = File(file.parentFile, "${file.name}.fits.hdr")
    fun captureJsonSidecar(file: File): File = File(file.parentFile, "${file.name}.capture.json")

    /** Writes `<image>.fits.hdr` (2880-byte FITS primary header) and `<image>.capture.json` for a saved still. */
    fun writeCompanionFitsHeaderForStill(
        imageFile: File,
        rawExifSource: File? = null,
        context: CaptureFitsContext,
        precomputedStats: ExposurePixelStats? = null
    ): File {
        val rawExif = rawExifSource?.takeIf { it.isFile }?.let(::extractCameraExif)
        val imgExif = if (imageFile.isFile) extractCameraExif(imageFile) else CameraExifSnapshot()
        val mergedExif = mergeExif(primary = rawExif, fallback = imgExif)
        val stats = precomputedStats ?: sampleBitmapStatsOnAndroid(imageFile)
        val width = mergedExif.width ?: decodeDimensionsOnAndroid(imageFile)?.first ?: 0
        val height = mergedExif.height ?: decodeDimensionsOnAndroid(imageFile)?.second ?: 0
        val bitpix = mergedExif.bitsPerSample?.takeIf { it in listOf(8, 16) } ?: 8

        val cards = buildStandardFitsCards(
            width = width,
            height = height,
            channels = 3,
            bitpix = bitpix,
            exif = mergedExif,
            context = context,
            stats = stats,
            fileSizeBytes = imageFile.length(),
            forDisplayNormalizedFits = false
        )
        val headerBytes = encodeFitsHeaderBlock(cards)
        val hdrFile = fitsHeaderSidecar(imageFile)
        writeBytesAtomically(hdrFile, headerBytes)

        val parsed = FitsHeaderParser.read(hdrFile).cards
        val json = JSONObject().apply {
            put("schema", "indigo-still-capture-1")
            put("imageFile", imageFile.name)
            context.companionRawFileName?.let { put("rawFile", it) }
            put("fitsHeaderFile", hdrFile.name)
            parsed.forEach { (k, v) -> put("fits.$k", v) }
        }
        writeBytesAtomically(captureJsonSidecar(imageFile), json.toString(2).toByteArray(Charsets.UTF_8))
        rowSummaryCache.remove(imageFile.absolutePath)
        return hdrFile
    }

    /**
     * Streams a full-resolution raster capture (from any DSLR/mirrorless camera) in 32-row bands into a
     * standard 3-plane FITS 4.0 file (`captures/FITS/<name>.fits`) with verified EXIF + pixel statistics,
     * keeping transient memory bounded even on 45-61 MP full-frame sensors.
     */
    fun writeRasterAsStandardFits(
        rasterSourceFile: File,
        destFitsFile: File,
        rawExifSource: File? = null,
        context: CaptureFitsContext,
        check: () -> Unit = {}
    ): File {
        val rawExif = rawExifSource?.takeIf { it.isFile }?.let(::extractCameraExif)
        val imgExif = extractCameraExif(rasterSourceFile)
        val mergedExif = mergeExif(primary = rawExif, fallback = imgExif)

        destFitsFile.parentFile?.mkdirs()
        val tempFits = File(destFitsFile.parentFile, ".${destFitsFile.name}.${UUID.randomUUID()}.partial")
        try {
            openMediaSource(rasterSourceFile, check = check).use { source ->
                val width = source.width
                val height = source.height
                val channels = source.channels.coerceIn(1, 3)

                // Quick sampled pass from bounded 640px region to embed accurate pixel verification cards in primary header.
                val previewStep = kotlin.math.ceil(maxOf(width, height).toDouble() / 640.0).toInt().coerceAtLeast(1)
                val sampled = source.read(MediaImageRegion(0, 0, width, height, previewStep), check)
                val stats = computeStatsFromPixels(sampled)

                val cards = buildStandardFitsCards(
                    width = width,
                    height = height,
                    channels = channels,
                    bitpix = 8,
                    exif = mergedExif.copy(width = width, height = height),
                    context = context.copy(sourceFormat = if (context.companionRawFileName != null) "RAW+FITS" else "FITS"),
                    stats = stats,
                    fileSizeBytes = null,
                    forDisplayNormalizedFits = true
                )
                val headerBytes = encodeFitsHeaderBlock(cards)
                val planeBytes = Math.multiplyExact(width.toLong(), height.toLong())
                val totalDataBytes = Math.multiplyExact(planeBytes, channels.toLong())
                val paddingBytes = ((FITS_BLOCK_BYTES - (totalDataBytes % FITS_BLOCK_BYTES)) % FITS_BLOCK_BYTES).toInt()

                RandomAccessFile(tempFits, "rw").use { out ->
                    out.write(headerBytes)
                    val dataStart = out.filePointer
                    out.setLength(dataStart + totalDataBytes + paddingBytes)
                    val rowBuf = ByteArray(width)
                    for (top in 0 until height step 32) {
                        check()
                        val bandH = minOf(32, height - top)
                        val band = source.read(MediaImageRegion(0, top, width, bandH), check)
                        for (c in 0 until channels) {
                            val planeOffset = dataStart + c.toLong() * planeBytes
                            out.seek(planeOffset + top.toLong() * width)
                            for (y in 0 until bandH) {
                                val rowBase = y * width * channels
                                for (x in 0 until width) {
                                    val u16 = band.unsigned(rowBase + x * channels + c)
                                    rowBuf[x] = ((u16 + 128) / 257).coerceIn(0, 255).toByte()
                                }
                                out.write(rowBuf)
                            }
                        }
                    }
                    if (paddingBytes > 0) {
                        out.seek(dataStart + totalDataBytes)
                        out.write(ByteArray(paddingBytes))
                    }
                    out.fd.sync()
                }

                // Also emit companion .fits.hdr and .capture.json for consistent quick metadata lookup.
                val hdrFile = fitsHeaderSidecar(destFitsFile)
                writeBytesAtomically(hdrFile, headerBytes)
                val parsed = FitsHeaderParser.read(hdrFile).cards
                val json = JSONObject().apply {
                    put("schema", "indigo-still-capture-1")
                    put("imageFile", destFitsFile.name)
                    context.companionRawFileName?.let { put("rawFile", it) }
                    put("fitsHeaderFile", hdrFile.name)
                    parsed.forEach { (k, v) -> put("fits.$k", v) }
                }
                writeBytesAtomically(captureJsonSidecar(destFitsFile), json.toString(2).toByteArray(Charsets.UTF_8))
            }
            if (destFitsFile.exists()) destFitsFile.delete()
            check(tempFits.renameTo(destFitsFile)) { "Failed to commit FITS file ${destFitsFile.name}" }
            rowSummaryCache.remove(destFitsFile.absolutePath)
            return destFitsFile
        } finally {
            if (tempFits.exists()) tempFits.delete()
        }
    }

    /** Pure-JVM-testable 8-bit planar RGB FITS writer from interleaved RGB24 bytes (`width * height * 3`). */
    fun writeRgb24BytesAsStandardFits(
        rgb24: ByteArray,
        width: Int,
        height: Int,
        destFitsFile: File,
        exif: CameraExifSnapshot = CameraExifSnapshot(width = width, height = height, bitsPerSample = 8),
        context: CaptureFitsContext = CaptureFitsContext(sourceFormat = "FITS")
    ): File {
        require(width > 0 && height > 0 && rgb24.size >= width * height * 3) { "Invalid RGB24 buffer" }
        val stats = computeStatsFromRgb24Bytes(rgb24, width, height)
        val cards = buildStandardFitsCards(
            width = width,
            height = height,
            channels = 3,
            bitpix = 8,
            exif = exif.copy(width = width, height = height),
            context = context,
            stats = stats,
            fileSizeBytes = null,
            forDisplayNormalizedFits = true
        )
        val headerBytes = encodeFitsHeaderBlock(cards)
        val planePixels = width * height
        val totalDataBytes = planePixels.toLong() * 3L
        val padding = ((FITS_BLOCK_BYTES - (totalDataBytes % FITS_BLOCK_BYTES)) % FITS_BLOCK_BYTES).toInt()
        destFitsFile.parentFile?.mkdirs()
        BufferedOutputStream(FileOutputStream(destFitsFile), 65536).use { out ->
            out.write(headerBytes)
            val row = ByteArray(width)
            for (c in 0..2) {
                for (y in 0 until height) {
                    val base = y * width * 3
                    for (x in 0 until width) {
                        row[x] = rgb24[base + x * 3 + c]
                    }
                    out.write(row)
                }
            }
            if (padding > 0) out.write(ByteArray(padding))
        }
        return destFitsFile
    }

    /** Fast cached one-line exposure & diagnostic summary for shared media list rows. */
    fun quickRowSummary(file: File): String? {
        if (!file.isFile) return null
        val ext = file.extension.lowercase()
        if (ext !in setOf("fit", "fits", "jpg", "jpeg", "png")) return null
        val key = file.absolutePath
        val revision = summaryRevision(file) ?: return null
        rowSummaryCache[key]?.takeIf { it.revision == revision }?.let { return it.text.ifEmpty { null } }

        var synthesizedHeader = false
        val summary = runCatching {
            val cards = when {
                ext in setOf("fit", "fits") -> FitsHeaderParser.read(file).cards
                fitsHeaderSidecar(file).isFile -> FitsHeaderParser.read(fitsHeaderSidecar(file)).cards
                else -> {
                    val exif = extractCameraExif(file)
                    val stats = sampleBitmapStatsOnAndroid(file)
                    val w = exif.width ?: decodeDimensionsOnAndroid(file)?.first ?: 0
                    val h = exif.height ?: decodeDimensionsOnAndroid(file)?.second ?: 0
                    val synthesized = buildStandardFitsCards(
                        width = w,
                        height = h,
                        channels = 3,
                        bitpix = exif.bitsPerSample ?: 8,
                        exif = exif,
                        context = CaptureFitsContext(sourceFormat = ext.uppercase()),
                        stats = stats,
                        fileSizeBytes = file.length(),
                        forDisplayNormalizedFits = false
                    )
                    val hdrBytes = encodeFitsHeaderBlock(synthesized)
                    val hdrFile = fitsHeaderSidecar(file)
                    if (file.parentFile?.canWrite() == true && !hdrFile.exists()) {
                        synthesizedHeader = runCatching { writeBytesAtomically(hdrFile, hdrBytes) }.isSuccess
                    }
                    parseCardsFromLines(synthesized)
                }
            }
            formatCompactListSummary(cards)
        }.getOrDefault("")

        // Do not publish a mixed header if the file changed during the read. A synthesized
        // raster sidecar is a new input as well. Read that sidecar on the next lookup.
        val after = summaryRevision(file) ?: return null
        if (revision != after) {
            if (!synthesizedHeader || after.substringBefore(':') != revision) return null
        } else rowSummaryCache[key] = RowSummary(revision, summary)
        return summary.ifEmpty { null }
    }

    /**
     * Full FITS header inspection for `PlayerScreen` (`ImageViewScreen`).
     * Works universally on `.fits`/`.fit`, `.jpg`/`.jpeg`, and `.png` (both new shots and legacy files).
     */
    fun inspectForViewer(file: File, prepared: PreparedMediaImage? = null): StillFitsInspection {
        val target = if (file.isDirectory) {
            file.listFiles().orEmpty()
                .filter { it.isFile && it.extension.lowercase() in setOf("fit", "fits") }
                .sortedBy { it.name }
                .firstOrNull() ?: file
        } else file

        val ext = target.extension.lowercase()
        val livePixelStats = prepared?.preview?.let(::computeStatsFromPixels)
        val sidecarHdr = if (target.isFile) fitsHeaderSidecar(target) else null

        if (ext in setOf("fit", "fits") && target.isFile) {
            val rawHeaderLines = readRawFitsCardLines(target)
            var cards = FitsHeaderParser.read(target).cards
            val enrichedLines = rawHeaderLines.toMutableList()
            if (livePixelStats != null && "SATPCT" !in cards) {
                val endIdx = enrichedLines.indexOfLast { it.startsWith("END") }.let { if (it >= 0) it else enrichedLines.size }
                val extra = buildStatsCards(livePixelStats)
                enrichedLines.addAll(endIdx, extra)
                cards = cards + parseCardsFromLines(extra)
            }
            var persistedHdr: File? = sidecarHdr?.takeIf { it.isFile }
            if (persistedHdr == null && sidecarHdr != null && target.parentFile?.canWrite() == true) {
                val withoutEnd = enrichedLines.filterNot { it.trim() == "END" }
                runCatching {
                    writeBytesAtomically(sidecarHdr, encodeFitsHeaderBlock(withoutEnd))
                    persistedHdr = sidecarHdr
                }
            }
            val formattedText = enrichedLines.joinToString("\n") { it.trimEnd() }
            val status = diagnosticFromCards(cards, livePixelStats)
            return StillFitsInspection(
                cards = cards,
                headerLines = enrichedLines,
                headerText = formattedText,
                headlineSummary = formatViewerHeadline(cards, prepared),
                listRowSummary = formatCompactListSummary(cards),
                status = status,
                fitsHeaderFile = persistedHdr ?: target
            )
        }

        // Raster image (.jpg / .jpeg / .png)
        if (sidecarHdr != null && sidecarHdr.isFile) {
            val lines = readRawFitsCardLines(sidecarHdr)
            var cards = FitsHeaderParser.read(sidecarHdr).cards
            if (livePixelStats != null && "SATPCT" !in cards) {
                val withoutEnd = lines.filterNot { it.trim() == "END" } + buildStatsCards(livePixelStats)
                val updatedBytes = encodeFitsHeaderBlock(withoutEnd)
                if (target.parentFile?.canWrite() == true) {
                    runCatching { writeBytesAtomically(sidecarHdr, updatedBytes) }
                }
                val updatedLines = withoutEnd + fitsEndCard()
                cards = cards + parseCardsFromLines(buildStatsCards(livePixelStats))
                return StillFitsInspection(
                    cards = cards,
                    headerLines = updatedLines,
                    headerText = updatedLines.joinToString("\n") { it.trimEnd() },
                    headlineSummary = formatViewerHeadline(cards, prepared),
                    listRowSummary = formatCompactListSummary(cards),
                    status = diagnosticFromCards(cards, livePixelStats),
                    fitsHeaderFile = sidecarHdr
                )
            }
            return StillFitsInspection(
                cards = cards,
                headerLines = lines,
                headerText = lines.joinToString("\n") { it.trimEnd() },
                headlineSummary = formatViewerHeadline(cards, prepared),
                listRowSummary = formatCompactListSummary(cards),
                status = diagnosticFromCards(cards, livePixelStats),
                fitsHeaderFile = sidecarHdr
            )
        }

        // Synthesize standard FITS header dynamically from camera EXIF + pixel stats (e.g. existing tablet JPEGs!)
        val exif = if (target.isFile) extractCameraExif(target) else CameraExifSnapshot()
        val stats = livePixelStats ?: if (target.isFile) sampleBitmapStatsOnAndroid(target) else null
        val w = prepared?.originalWidth ?: exif.width ?: decodeDimensionsOnAndroid(target)?.first ?: 0
        val h = prepared?.originalHeight ?: exif.height ?: decodeDimensionsOnAndroid(target)?.second ?: 0
        val ch = prepared?.preview?.channels ?: 3
        val cardLinesWithoutEnd = buildStandardFitsCards(
            width = w,
            height = h,
            channels = ch,
            bitpix = exif.bitsPerSample?.takeIf { it in listOf(8, 16) } ?: 8,
            exif = exif.copy(width = w.takeIf { it > 0 }, height = h.takeIf { it > 0 }),
            context = CaptureFitsContext(sourceFormat = ext.uppercase().ifEmpty { "IMAGE" }),
            stats = stats,
            fileSizeBytes = target.takeIf { it.isFile }?.length(),
            forDisplayNormalizedFits = false
        )
        var persisted: File? = null
        if (sidecarHdr != null && target.isFile && target.parentFile?.canWrite() == true) {
            runCatching {
                writeBytesAtomically(sidecarHdr, encodeFitsHeaderBlock(cardLinesWithoutEnd))
                persisted = sidecarHdr
            }
        }
        val allLines = cardLinesWithoutEnd + fitsEndCard()
        val cards = parseCardsFromLines(cardLinesWithoutEnd)
        return StillFitsInspection(
            cards = cards,
            headerLines = allLines,
            headerText = allLines.joinToString("\n") { it.trimEnd() },
            headlineSummary = formatViewerHeadline(cards, prepared),
            listRowSummary = formatCompactListSummary(cards),
            status = diagnosticFromCards(cards, stats),
            fitsHeaderFile = persisted
        )
    }

    fun computeStatsFromPixels(image: MediaImagePixels): ExposurePixelStats {
        val totalPixels = image.width * image.height
        if (totalPixels <= 0) {
            return ExposurePixelStats(0.0, 0.0, 0.0, 255.0, 0.0, 0.0, ExposureDiagnosticStatus.UNKNOWN)
        }
        val step = (totalPixels / 32_768).coerceAtLeast(1)
        var minU16 = 65535
        var maxU16 = 0
        var sumU16 = 0.0
        var countSamples = 0L
        var satPixels = 0L
        var darkPixels = 0L
        var pixelSamples = 0L

        for (p in 0 until totalPixels step step) {
            val base = p * image.channels
            var pixMax = 0
            for (c in 0 until image.channels) {
                val u = image.unsigned(base + c)
                if (u < minU16) minU16 = u
                if (u > maxU16) maxU16 = u
                if (u > pixMax) pixMax = u
                sumU16 += u.toDouble()
                countSamples++
            }
            if (pixMax >= 64_950) satPixels++
            if (pixMax <= 771) darkPixels++
            pixelSamples++
        }
        val min8 = minU16 / 257.0
        val max8 = maxU16 / 257.0
        val mean8 = if (countSamples > 0) (sumU16 / countSamples) / 257.0 else 0.0
        val satPct = if (pixelSamples > 0) satPixels * 100.0 / pixelSamples else 0.0
        val darkPct = if (pixelSamples > 0) darkPixels * 100.0 / pixelSamples else 0.0
        return ExposurePixelStats.classify(min8, max8, mean8, 255.0, satPct, darkPct)
    }

    fun computeStatsFromRgb24Bytes(rgb24: ByteArray, width: Int, height: Int): ExposurePixelStats {
        val totalPixels = width * height
        if (totalPixels <= 0 || rgb24.size < 3) {
            return ExposurePixelStats(0.0, 0.0, 0.0, 255.0, 0.0, 0.0, ExposureDiagnosticStatus.UNKNOWN)
        }
        val step = (totalPixels / 32_768).coerceAtLeast(1)
        var minV = 255
        var maxV = 0
        var sumV = 0L
        var sampleChannels = 0L
        var satPixels = 0L
        var darkPixels = 0L
        var sampledPixels = 0L
        for (p in 0 until totalPixels step step) {
            val base = p * 3
            if (base + 2 >= rgb24.size) break
            val r = rgb24[base].toInt() and 0xFF
            val g = rgb24[base + 1].toInt() and 0xFF
            val b = rgb24[base + 2].toInt() and 0xFF
            minV = minOf(minV, r, g, b)
            maxV = maxOf(maxV, r, g, b)
            sumV += r + g + b
            sampleChannels += 3
            val pMax = maxOf(r, g, b)
            if (pMax >= 253) satPixels++
            if (pMax <= 3) darkPixels++
            sampledPixels++
        }
        val mean = if (sampleChannels > 0) sumV.toDouble() / sampleChannels else 0.0
        val satPct = if (sampledPixels > 0) satPixels * 100.0 / sampledPixels else 0.0
        val darkPct = if (sampledPixels > 0) darkPixels * 100.0 / sampledPixels else 0.0
        return ExposurePixelStats.classify(minV.toDouble(), maxV.toDouble(), mean, 255.0, satPct, darkPct)
    }

    /**
     * Universal pure-Kotlin binary JPEG (`APP1 Exif` + `SOF`) & raw TIFF (`.NEF`, `.CR2`, `.ARW`, `.DNG`, `.TIFF`)
     * EXIF extractor, with optional Android `ExifInterface` fallback. Works identically in JVM unit tests and on Android.
     */
    fun extractCameraExif(file: File): CameraExifSnapshot {
        if (!file.isFile || file.length() < 12) return CameraExifSnapshot()
        val binary = runCatching { RandomAccessFile(file, "r").use(::parseBinaryExif) }.getOrDefault(CameraExifSnapshot())
        val androidFallback = runCatching { parseAndroidExifFallback(file) }.getOrNull()
        return mergeExif(primary = binary, fallback = androidFallback)
    }

    internal fun buildStandardFitsCards(
        width: Int,
        height: Int,
        channels: Int,
        bitpix: Int,
        exif: CameraExifSnapshot,
        context: CaptureFitsContext,
        stats: ExposurePixelStats?,
        fileSizeBytes: Long?,
        forDisplayNormalizedFits: Boolean
    ): List<String> {
        val cards = mutableListOf<String>()
        val safeChannels = if (channels == 3) 3 else 1
        cards += fitsCard("SIMPLE", "T", "conforms to FITS standard")
        cards += fitsCard("BITPIX", bitpix.toString(), "bits per sample")
        cards += fitsCard("NAXIS", if (safeChannels == 3) "3" else "2", "number of axes")
        cards += fitsCard("NAXIS1", width.coerceAtLeast(0).toString(), "image width in pixels")
        cards += fitsCard("NAXIS2", height.coerceAtLeast(0).toString(), "image height in pixels")
        if (safeChannels == 3) {
            cards += fitsCard("NAXIS3", "3", "RGB color planes")
        }
        if (forDisplayNormalizedFits) {
            cards += fitsCard("EXTEND", "T", "FITS extensions permitted")
            cards += fitsCard("BSCALE", "1", "linear scale factor")
            cards += fitsCard("BZERO", if (bitpix == 16) "32768" else "0", "sample zero offset")
            cards += fitsCard("BUNIT", fitsQuote("display intensity"), "sRGB camera intensity")
            cards += fitsCard("COLORSPC", fitsQuote(if (safeChannels == 3) "RGB" else "MONO"), "color space")
            cards += fitsCard("EDITED", "T", "display-toned samples")
        }

        val verifiedExpSec = exif.exposureTimeSec ?: context.requestedExposureSec
        if (verifiedExpSec != null && verifiedExpSec.isFinite() && verifiedExpSec >= 0.0) {
            val formatted = "%.6f".format(Locale.ROOT, verifiedExpSec)
            val expSource = if (exif.exposureTimeSec != null) "verified camera EXIF exposure [s]" else "exposure time [s]"
            cards += fitsCard("EXPOSURE", formatted, expSource)
            cards += fitsCard("EXPTIME", formatted, expSource)
        }
        context.requestedExposureSec?.takeIf { it.isFinite() && it >= 0.0 }?.let { req ->
            cards += fitsCard("REQEXP", "%.6f".format(Locale.ROOT, req), "host requested exposure [s]")
        }
        exif.exposureRational?.takeIf { it.isNotBlank() }?.let { rat ->
            val secNote = exif.exposureTimeSec?.let { " (${"%.6f".format(Locale.ROOT, it)}s)" }.orEmpty()
            cards += fitsCard("EXIFEXP", fitsQuote("$rat$secNote"), "camera hardware EXIF ExposureTime")
        }

        val verifiedIso = exif.isoSpeed ?: context.requestedIso
        if (verifiedIso != null && verifiedIso > 0) {
            cards += fitsCard("ISOSPEED", verifiedIso.toString(), if (exif.isoSpeed != null) "verified camera EXIF ISO" else "camera ISO speed")
        }
        context.requestedIso?.takeIf { it > 0 }?.let { reqIso ->
            cards += fitsCard("REQISO", reqIso.toString(), "host requested ISO speed")
        }
        if (verifiedIso == null && context.requestedGain != null && context.requestedGain.isFinite()) {
            cards += fitsCard("GAIN", "%.2f".format(Locale.ROOT, context.requestedGain), "sensor gain")
            context.gainDb?.takeIf { it.isFinite() }?.let { db ->
                cards += fitsCard("GAINDB", "%.2f".format(Locale.ROOT, db), "gain in dB")
            }
        }

        exif.fNumber?.takeIf { it.isFinite() && it > 0.0 }?.let { fn ->
            cards += fitsCard("FNUMBER", "%.2f".format(Locale.ROOT, fn), "lens focal ratio f-number")
        }
        val focalMm = context.focalLengthMm?.takeIf { it > 0.0 } ?: exif.focalLengthMm?.takeIf { it > 0.0 }
        if (focalMm != null && focalMm.isFinite()) {
            cards += fitsCard("FOCALLEN", "%.3f".format(Locale.ROOT, focalMm), "optical focal length [mm]")
            val pixUm = context.pixelSizeUm?.takeIf { it > 0.0 }
            if (pixUm != null && width > 0 && height > 0) {
                val arcsec = 206.265 * pixUm * context.binning.coerceAtLeast(1) / focalMm
                cards += fitsCard("XPIXSZ", "%.4f".format(Locale.ROOT, pixUm), "pixel size [um]")
                cards += fitsCard("YPIXSZ", "%.4f".format(Locale.ROOT, pixUm), "pixel size [um]")
                cards += fitsCard("PIXSCALE", "%.6f".format(Locale.ROOT, arcsec), "arcsec per pixel")
                cards += fitsCard("FOVW", "%.6f".format(Locale.ROOT, arcsec * width / 3600.0), "field width [deg]")
                cards += fitsCard("FOVH", "%.6f".format(Locale.ROOT, arcsec * height / 3600.0), "field height [deg]")
            }
        }
        cards += fitsCard("XBINNING", context.binning.coerceAtLeast(1).toString(), "horizontal binning")
        cards += fitsCard("YBINNING", context.binning.coerceAtLeast(1).toString(), "vertical binning")

        exif.exposureProgramName?.let { prog ->
            cards += fitsCard("EXIFPROG", fitsQuote(prog), "camera exposure program")
        }
        cards += fitsCard("BULBMODE", if (context.bulbMode) "T" else "F", "USB Bulb timed shutter used")

        val dateObs = context.exposureStartedAt?.let { DateTimeFormatter.ISO_INSTANT.format(it.atOffset(ZoneOffset.UTC)) }
            ?: exif.dateObsUtcIso
            ?: DateTimeFormatter.ISO_INSTANT.format(Instant.now().atOffset(ZoneOffset.UTC))
        cards += fitsCard("DATE-OBS", fitsQuote(dateObs), "observation timestamp UTC")

        val instrument = exif.model?.takeIf { it.isNotBlank() }
            ?: context.cameraName?.takeIf { it.isNotBlank() }
            ?: "Camera"
        cards += fitsCard("INSTRUME", fitsQuote(instrument), "camera instrument")
        exif.make?.takeIf { it.isNotBlank() }?.let { mk ->
            cards += fitsCard("CAMMAKE", fitsQuote(mk), "camera manufacturer")
        }
        exif.software?.takeIf { it.isNotBlank() }?.let { fw ->
            cards += fitsCard("CAMFW", fitsQuote(fw), "camera firmware")
        }
        context.imageType?.takeIf { it.isNotBlank() }?.let { t ->
            cards += fitsCard("IMAGETYP", fitsQuote(t.uppercase(Locale.ROOT)), "frame type")
        }
        context.targetName?.takeIf { it.isNotBlank() }?.let { obj ->
            cards += fitsCard("OBJECT", fitsQuote(obj), "observation target")
        }
        context.filterName?.takeIf { it.isNotBlank() }?.let { flt ->
            cards += fitsCard("FILTER", fitsQuote(flt), "optical filter")
        }
        cards += fitsCard("SRCFORMT", fitsQuote(context.sourceFormat), "capture container format")
        context.companionRawFileName?.takeIf { it.isNotBlank() }?.let { rawName ->
            cards += fitsCard("RAWFILE", fitsQuote(rawName), "archived raw sensor file")
        }
        fileSizeBytes?.takeIf { it > 0L }?.let { sz ->
            cards += fitsCard("FILESIZE", sz.toString(), "stored image size [bytes]")
        }

        if (stats != null) {
            cards += buildStatsCards(stats)
        }
        cards += fitsCard("SOFTWARE", fitsQuote("MobileObservatory"), "capture software")
        return cards
    }

    private fun buildStatsCards(stats: ExposurePixelStats): List<String> = listOf(
        fitsCard("DATAMIN", stats.minVal.roundToInt().toString(), "minimum sample (0-255 eq)"),
        fitsCard("DATAMAX", stats.maxVal.roundToInt().toString(), "maximum sample (0-255 eq)"),
        fitsCard("DATAMEAN", "%.2f".format(Locale.ROOT, stats.meanVal), "mean sample (0-255 eq)"),
        fitsCard("SATPCT", "%.2f".format(Locale.ROOT, stats.saturatedPercent), "[%] clipped highlight pixels"),
        fitsCard("DARKPCT", "%.2f".format(Locale.ROOT, stats.darkPercent), "[%] near-zero dark pixels"),
        fitsCard("EXPCHECK", fitsQuote(stats.status.fitsCode), "pixel exposure diagnostic")
    )

    fun encodeFitsHeaderBlock(cardsWithoutEnd: List<String>): ByteArray {
        val text = (cardsWithoutEnd.map { it.padEnd(FITS_CARD_BYTES).take(FITS_CARD_BYTES) } + fitsEndCard())
            .joinToString("")
        val paddedLen = ((text.length + FITS_BLOCK_BYTES - 1) / FITS_BLOCK_BYTES) * FITS_BLOCK_BYTES
        return text.padEnd(paddedLen, ' ').toByteArray(Charsets.US_ASCII)
    }

    fun fitsCard(keyword: String, value: String, comment: String? = null): String {
        val kw = keyword.trim().uppercase(Locale.ROOT).padEnd(8).take(8)
        val body = if (value.startsWith("'")) {
            "$kw= ${value.padEnd(20)}"
        } else {
            "$kw= ${value.padStart(20)}"
        }
        val full = if (!comment.isNullOrBlank()) "$body / $comment" else body
        return full.padEnd(FITS_CARD_BYTES, ' ').take(FITS_CARD_BYTES)
    }

    fun fitsQuote(value: String): String = buildString {
        append('\'')
        for (c in value) {
            val esc = when {
                c == '\'' -> "''"
                c.code in 32..126 -> c.toString()
                else -> "?"
            }
            if (length + esc.length > 66) break
            append(esc)
        }
        while (length < 9) append(' ')
        append('\'')
    }

    private fun fitsEndCard(): String = "END".padEnd(FITS_CARD_BYTES, ' ')

    private fun formatViewerHeadline(cards: Map<String, String>, prepared: PreparedMediaImage?): String {
        val parts = mutableListOf<String>()
        val w = cards["NAXIS1"]?.toIntOrNull()?.takeIf { it > 0 } ?: prepared?.originalWidth
        val h = cards["NAXIS2"]?.toIntOrNull()?.takeIf { it > 0 } ?: prepared?.originalHeight
        val bitpix = cards["BITPIX"]?.takeIf { it.isNotBlank() }
        val planes = cards["NAXIS3"]?.toIntOrNull() ?: prepared?.preview?.channels ?: 1
        if (w != null && h != null && w > 0 && h > 0) {
            val depth = if (bitpix != null) " ${bitpix}bit" else ""
            val color = when {
                planes == 3 || cards["BAYERPAT"]?.trim()?.let { it.isNotEmpty() && !it.equals("MONO", true) } == true -> " RGB"
                else -> " Mono"
            }
            parts += "${w}×${h}$depth$color"
        }
        val expSec = (cards["EXPTIME"] ?: cards["EXPOSURE"])?.toDoubleOrNull()
        if (expSec != null && expSec > 0.0) {
            val exifRaw = cards["EXIFEXP"]?.substringBefore(' ')?.takeIf { it.isNotBlank() }
            val expLabel = ImageUtils.formatExposure((expSec * 1_000_000.0).toFloat())
            parts += if (exifRaw != null) "EXPTIME $expLabel ($exifRaw)" else "EXPTIME $expLabel"
        }
        cards["ISOSPEED"]?.takeIf { it.isNotBlank() }?.let { parts += "ISO $it" }
            ?: cards["GAIN"]?.takeIf { it.isNotBlank() }?.let { parts += "Gain $it" }
        val mean = cards["DATAMEAN"]?.toDoubleOrNull()
        if (mean != null) {
            parts += "MEAN ${"%.1f".format(Locale.ROOT, mean)}"
        }
        return parts.joinToString(" · ")
    }

    private fun formatCompactListSummary(cards: Map<String, String>): String {
        val parts = mutableListOf<String>()
        val expSec = (cards["EXPTIME"] ?: cards["EXPOSURE"])?.toDoubleOrNull()
        if (expSec != null && expSec > 0.0) {
            val expLabel = ImageUtils.formatExposure((expSec * 1_000_000.0).toFloat())
            val exifRaw = cards["EXIFEXP"]?.substringBefore(' ')?.takeIf { it.isNotBlank() }
            parts += if (exifRaw != null) "EXPTIME $expLabel ($exifRaw)" else "EXPTIME $expLabel"
        }
        cards["ISOSPEED"]?.takeIf { it.isNotBlank() }?.let { parts += "ISO $it" }
            ?: cards["GAIN"]?.takeIf { it.isNotBlank() }?.let { parts += "Gain $it" }
        val w = cards["NAXIS1"]?.toIntOrNull()
        val h = cards["NAXIS2"]?.toIntOrNull()
        if (w != null && h != null && w > 0 && h > 0) {
            parts += "${w}×${h}"
        }
        cards["DATAMEAN"]?.toDoubleOrNull()?.let { mean ->
            parts += "MEAN ${"%.1f".format(Locale.ROOT, mean)}"
        }
        return parts.joinToString(" · ")
    }

    private fun diagnosticFromCards(cards: Map<String, String>, fallback: ExposurePixelStats?): ExposureDiagnosticStatus {
        val code = cards["EXPCHECK"]
        return ExposureDiagnosticStatus.entries.firstOrNull { it.fitsCode == code }
            ?: fallback?.status
            ?: ExposureDiagnosticStatus.UNKNOWN
    }

    private fun readRawFitsCardLines(file: File): List<String> = RandomAccessFile(file, "r").use { raf ->
        val lines = mutableListOf<String>()
        val buf = ByteArray(FITS_CARD_BYTES)
        repeat(FitsHeaderParser.DEFAULT_MAX_CARDS) {
            if (raf.length() - raf.filePointer < FITS_CARD_BYTES) return@use lines
            raf.readFully(buf)
            val card = String(buf, Charsets.US_ASCII)
            lines += card
            if (card.substring(0, 8).trim() == "END") return@use lines
        }
        lines
    }

    private fun parseCardsFromLines(lines: List<String>): Map<String, String> {
        val block = encodeFitsHeaderBlock(lines.filterNot { it.trim() == "END" })
        val cards = linkedMapOf<String, String>()
        var offset = 0
        while (offset + FITS_CARD_BYTES <= block.size) {
            val card = String(block, offset, FITS_CARD_BYTES, Charsets.US_ASCII)
            val key = card.substring(0, 8).trim()
            if (key == "END") break
            if (key.isNotEmpty() && card.getOrNull(8) == '=') {
                val raw = card.substring(10).trimStart()
                val value = if (raw.startsWith('\'')) {
                    val sb = StringBuilder()
                    var i = 1
                    while (i < raw.length) {
                        if (raw[i] == '\'') {
                            if (raw.getOrNull(i + 1) == '\'') { sb.append('\''); i += 2; continue }
                            break
                        }
                        sb.append(raw[i]); i++
                    }
                    sb.toString().trimEnd()
                } else raw.substringBefore('/').trim()
                cards[key] = value
            }
            offset += FITS_CARD_BYTES
        }
        return cards
    }

    private fun mergeExif(primary: CameraExifSnapshot?, fallback: CameraExifSnapshot?): CameraExifSnapshot {
        if (primary == null) return fallback ?: CameraExifSnapshot()
        if (fallback == null) return primary
        return CameraExifSnapshot(
            make = primary.make ?: fallback.make,
            model = primary.model ?: fallback.model,
            software = primary.software ?: fallback.software,
            dateTimeOriginal = primary.dateTimeOriginal ?: fallback.dateTimeOriginal,
            subSecOriginal = primary.subSecOriginal ?: fallback.subSecOriginal,
            exposureTimeSec = primary.exposureTimeSec ?: fallback.exposureTimeSec,
            exposureRational = primary.exposureRational ?: fallback.exposureRational,
            isoSpeed = primary.isoSpeed ?: fallback.isoSpeed,
            fNumber = primary.fNumber ?: fallback.fNumber,
            focalLengthMm = primary.focalLengthMm ?: fallback.focalLengthMm,
            exposureProgram = primary.exposureProgram ?: fallback.exposureProgram,
            width = primary.width ?: fallback.width,
            height = primary.height ?: fallback.height,
            bitsPerSample = primary.bitsPerSample ?: fallback.bitsPerSample
        )
    }

    // ── Pure-Kotlin TIFF & JPEG EXIF / SOF parser (zero native dependencies) ─────────────────────────

    private fun parseBinaryExif(raf: RandomAccessFile): CameraExifSnapshot {
        if (raf.length() < 8) return CameraExifSnapshot()
        val b0 = raf.readUnsignedByte()
        val b1 = raf.readUnsignedByte()

        // Case 1: JPEG container (FF D8)
        if (b0 == 0xFF && b1 == 0xD8) {
            var exifSnap = CameraExifSnapshot()
            var sofWidth: Int? = null
            var sofHeight: Int? = null
            var sofBits: Int? = null
            while (raf.filePointer + 4 <= raf.length()) {
                var markerPrefix = raf.readUnsignedByte()
                while (markerPrefix != 0xFF && raf.filePointer < raf.length()) {
                    markerPrefix = raf.readUnsignedByte()
                }
                if (raf.filePointer >= raf.length()) break
                var marker = raf.readUnsignedByte()
                while (marker == 0xFF && raf.filePointer < raf.length()) {
                    marker = raf.readUnsignedByte()
                }
                if (marker == 0xD9 || marker == 0xDA) break // EOI or SOS (entropy data begins)
                if (marker == 0x00 || marker in 0xD0..0xD8) continue
                if (raf.filePointer + 2 > raf.length()) break
                val segLen = raf.readUnsignedShort()
                if (segLen < 2) break
                val segStart = raf.filePointer
                val payloadLen = segLen - 2
                if (marker == 0xE1 && payloadLen >= 14 && segStart + payloadLen <= raf.length()) {
                    val hdr = ByteArray(6)
                    raf.readFully(hdr)
                    if (hdr[0] == 'E'.code.toByte() && hdr[1] == 'x'.code.toByte() &&
                        hdr[2] == 'i'.code.toByte() && hdr[3] == 'f'.code.toByte() &&
                        hdr[4] == 0.toByte() && hdr[5] == 0.toByte()
                    ) {
                        val tiffBase = raf.filePointer
                        val tiffLimit = segStart + payloadLen
                        exifSnap = mergeExif(parseTiffAt(raf, tiffBase, tiffLimit), exifSnap)
                    }
                } else if (marker in setOf(0xC0, 0xC1, 0xC2, 0xC3) && payloadLen >= 6) {
                    sofBits = raf.readUnsignedByte()
                    sofHeight = raf.readUnsignedShort()
                    sofWidth = raf.readUnsignedShort()
                }
                val nextPos = segStart + payloadLen
                if (nextPos > raf.length()) break
                raf.seek(nextPos)
            }
            return exifSnap.copy(
                width = sofWidth ?: exifSnap.width,
                height = sofHeight ?: exifSnap.height,
                bitsPerSample = sofBits ?: exifSnap.bitsPerSample
            )
        }

        // Case 2: Raw TIFF container (.NEF, .NRW, .CR2, .ARW, .PEF, .DNG, .TIFF)
        if ((b0 == 0x49 && b1 == 0x49) || (b0 == 0x4D && b1 == 0x4D)) {
            return parseTiffAt(raf, 0L, raf.length())
        }
        return CameraExifSnapshot()
    }

    private class MutableExifAcc {
        var make: String? = null
        var model: String? = null
        var software: String? = null
        var dateTime: String? = null
        var dateTimeOriginal: String? = null
        var subSecOriginal: String? = null
        var exposureTimeSec: Double? = null
        var exposureRational: String? = null
        var isoSpeed: Int? = null
        var reiIso: Int? = null
        var fNumber: Double? = null
        var focalLengthMm: Double? = null
        var exposureProgram: Int? = null
        var maxWidth: Int = 0
        var maxHeight: Int = 0
        var maxBits: Int = 0
    }

    private fun parseTiffAt(raf: RandomAccessFile, base: Long, limit: Long): CameraExifSnapshot {
        if (base + 8 > limit) return CameraExifSnapshot()
        raf.seek(base)
        val endian0 = raf.readUnsignedByte()
        val endian1 = raf.readUnsignedByte()
        val little = when {
            endian0 == 0x49 && endian1 == 0x49 -> true
            endian0 == 0x4D && endian1 == 0x4D -> false
            else -> return CameraExifSnapshot()
        }
        fun u16(pos: Long): Int {
            raf.seek(pos)
            val a = raf.readUnsignedByte()
            val b = raf.readUnsignedByte()
            return if (little) (b shl 8) or a else (a shl 8) or b
        }
        fun u32(pos: Long): Long {
            raf.seek(pos)
            val a = raf.readUnsignedByte().toLong()
            val b = raf.readUnsignedByte().toLong()
            val c = raf.readUnsignedByte().toLong()
            val d = raf.readUnsignedByte().toLong()
            return if (little) (d shl 24) or (c shl 16) or (b shl 8) or a
            else (a shl 24) or (b shl 16) or (c shl 8) or d
        }
        if (u16(base + 2) != 42) return CameraExifSnapshot()
        val firstIfdRel = u32(base + 4)
        val acc = MutableExifAcc()
        val visited = HashSet<Long>()

        fun readIfd(relOffset: Long, depth: Int) {
            if (depth > 4 || relOffset <= 0L || !visited.add(relOffset)) return
            val ifdAbs = base + relOffset
            if (ifdAbs + 2 > limit) return
            val count = u16(ifdAbs)
            if (count <= 0 || count > 512) return
            val subIfds = mutableListOf<Long>()
            var exifIfdRel: Long? = null

            for (i in 0 until count) {
                val entry = ifdAbs + 2L + i * 12L
                if (entry + 12L > limit) break
                val tag = u16(entry)
                val type = u16(entry + 2)
                val valueCount = u32(entry + 4)
                val typeBytes = when (type) {
                    1, 2, 6, 7 -> 1
                    3, 8 -> 2
                    4, 9, 11 -> 4
                    5, 10, 12 -> 8
                    else -> 0
                }
                if (typeBytes == 0 || valueCount <= 0 || valueCount > 65_536) continue
                val totalBytes = valueCount * typeBytes
                val valPos = if (totalBytes <= 4L) entry + 8L else (base + u32(entry + 8L))
                if (valPos < base || valPos + totalBytes > limit) continue

                fun readAscii(): String {
                    val buf = ByteArray(totalBytes.toInt())
                    raf.seek(valPos)
                    raf.readFully(buf)
                    val nul = buf.indexOf(0)
                    val end = if (nul >= 0) nul else buf.size
                    return String(buf, 0, end, Charsets.US_ASCII).trim()
                }
                fun readFirstInt(): Int = when (type) {
                    1 -> { raf.seek(valPos); raf.readUnsignedByte() }
                    3 -> u16(valPos)
                    4 -> u32(valPos).toInt()
                    9 -> u32(valPos).toInt()
                    else -> 0
                }
                fun readRational(): Pair<Long, Long>? {
                    if (type != 5 && type != 10) return null
                    val num = u32(valPos)
                    val den = u32(valPos + 4)
                    if (type == 10) {
                        val sNum = num.toInt().toLong()
                        val sDen = den.toInt().toLong()
                        return if (sDen != 0L) sNum to sDen else null
                    }
                    return if (den > 0L) num to den else null
                }

                when (tag) {
                    0x0100, 0xA002 -> {
                        val w = readFirstInt()
                        if (w > acc.maxWidth) acc.maxWidth = w
                    }
                    0x0101, 0xA003 -> {
                        val h = readFirstInt()
                        if (h > acc.maxHeight) acc.maxHeight = h
                    }
                    0x0102 -> {
                        val bps = readFirstInt()
                        if (bps in 8..16 && bps > acc.maxBits) acc.maxBits = bps
                    }
                    0x010F -> if (type == 2) acc.make = readAscii().takeIf { it.isNotEmpty() } ?: acc.make
                    0x0110 -> if (type == 2) acc.model = readAscii().takeIf { it.isNotEmpty() } ?: acc.model
                    0x0131 -> if (type == 2) acc.software = readAscii().takeIf { it.isNotEmpty() } ?: acc.software
                    0x0132 -> if (type == 2) acc.dateTime = readAscii().takeIf { it.isNotEmpty() } ?: acc.dateTime
                    0x9003 -> if (type == 2) acc.dateTimeOriginal = readAscii().takeIf { it.isNotEmpty() } ?: acc.dateTimeOriginal
                    0x9291 -> if (type == 2) acc.subSecOriginal = readAscii().takeIf { it.isNotEmpty() } ?: acc.subSecOriginal
                    0x829A -> readRational()?.let { (n, d) ->
                        if (n >= 0L && d > 0L) {
                            acc.exposureTimeSec = n.toDouble() / d.toDouble()
                            acc.exposureRational = "$n/$d"
                        }
                    }
                    0x8827 -> {
                        val v = readFirstInt()
                        if (v in 6..6_553_500 && v != 65535) acc.isoSpeed = v
                    }
                    0x8831, 0x8832 -> {
                        val v = readFirstInt()
                        if (v in 6..50_000_000) acc.reiIso = v
                    }
                    0x829D -> readRational()?.let { (n, d) ->
                        if (n > 0L && d > 0L) acc.fNumber = n.toDouble() / d.toDouble()
                    }
                    0x920A -> readRational()?.let { (n, d) ->
                        if (n > 0L && d > 0L) acc.focalLengthMm = n.toDouble() / d.toDouble()
                    }
                    0x8822 -> acc.exposureProgram = readFirstInt()
                    0x8769 -> exifIfdRel = u32(valPos)
                    0x014A -> {
                        val nSubs = minOf(valueCount.toInt(), 8)
                        for (s in 0 until nSubs) {
                            subIfds += u32(valPos + s * 4L)
                        }
                    }
                }
            }
            exifIfdRel?.let { readIfd(it, depth + 1) }
            subIfds.forEach { readIfd(it, depth + 1) }
        }

        readIfd(firstIfdRel, 0)
        return CameraExifSnapshot(
            make = acc.make,
            model = acc.model,
            software = acc.software,
            dateTimeOriginal = acc.dateTimeOriginal ?: acc.dateTime,
            subSecOriginal = acc.subSecOriginal,
            exposureTimeSec = acc.exposureTimeSec,
            exposureRational = acc.exposureRational,
            isoSpeed = acc.reiIso ?: acc.isoSpeed,
            fNumber = acc.fNumber,
            focalLengthMm = acc.focalLengthMm,
            exposureProgram = acc.exposureProgram,
            width = acc.maxWidth.takeIf { it > 0 },
            height = acc.maxHeight.takeIf { it > 0 },
            bitsPerSample = acc.maxBits.takeIf { it > 0 }
        )
    }

    private fun parseAndroidExifFallback(file: File): CameraExifSnapshot {
        val exif = ExifInterface(file.absolutePath)
        val expRaw = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.trim()
        val expSec = expRaw?.let { raw ->
            if ('/' in raw) {
                val p = raw.split('/', limit = 2)
                val n = p[0].toDoubleOrNull(); val d = p[1].toDoubleOrNull()
                if (n != null && d != null && d > 0.0) n / d else null
            } else raw.toDoubleOrNull()
        }
        val iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.toIntOrNull()
            ?: exif.getAttribute("RecommendedExposureIndex")?.toIntOrNull()
        val fn = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0.0 }
        val fl = exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH)?.let { raw ->
            if ('/' in raw) {
                val p = raw.split('/', limit = 2)
                val n = p[0].toDoubleOrNull(); val d = p[1].toDoubleOrNull()
                if (n != null && d != null && d > 0.0) n / d else null
            } else raw.toDoubleOrNull()
        }?.takeIf { it > 0.0 }
        val w = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0).takeIf { it > 0 }
            ?: exif.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, 0).takeIf { it > 0 }
        val h = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0).takeIf { it > 0 }
            ?: exif.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, 0).takeIf { it > 0 }
        return CameraExifSnapshot(
            make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()?.takeIf { it.isNotEmpty() },
            model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()?.takeIf { it.isNotEmpty() },
            software = exif.getAttribute(ExifInterface.TAG_SOFTWARE)?.trim()?.takeIf { it.isNotEmpty() },
            dateTimeOriginal = (exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME))?.trim()?.takeIf { it.isNotEmpty() },
            subSecOriginal = exif.getAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL)?.trim()?.takeIf { it.isNotEmpty() },
            exposureTimeSec = expSec,
            exposureRational = expRaw?.takeIf { '/' in it },
            isoSpeed = iso,
            fNumber = fn,
            focalLengthMm = fl,
            width = w,
            height = h
        )
    }

    private fun decodeDimensionsOnAndroid(file: File): Pair<Int, Int>? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
    }.getOrNull()

    private fun sampleBitmapStatsOnAndroid(file: File): ExposurePixelStats? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 640) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: return null
        try {
            val w = bmp.width
            val h = bmp.height
            val row = IntArray(w)
            var minV = 255
            var maxV = 0
            var sumV = 0L
            var chSamples = 0L
            var satPix = 0L
            var darkPix = 0L
            var pixSamples = 0L
            for (y in 0 until h) {
                bmp.getPixels(row, 0, w, 0, y, w, 1)
                for (x in 0 until w) {
                    val px = row[x]
                    val r = (px ushr 16) and 0xFF
                    val g = (px ushr 8) and 0xFF
                    val b = px and 0xFF
                    minV = minOf(minV, r, g, b)
                    maxV = maxOf(maxV, r, g, b)
                    sumV += r + g + b
                    chSamples += 3
                    val pMax = maxOf(r, g, b)
                    if (pMax >= 253) satPix++
                    if (pMax <= 3) darkPix++
                    pixSamples++
                }
            }
            val mean = if (chSamples > 0) sumV.toDouble() / chSamples else 0.0
            val satPct = if (pixSamples > 0) satPix * 100.0 / pixSamples else 0.0
            val darkPct = if (pixSamples > 0) darkPix * 100.0 / pixSamples else 0.0
            ExposurePixelStats.classify(minV.toDouble(), maxV.toDouble(), mean, 255.0, satPct, darkPct)
        } finally {
            bmp.recycle()
        }
    }.getOrNull()

    private fun writeBytesAtomically(dest: File, bytes: ByteArray) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, ".${dest.name}.${UUID.randomUUID()}.partial")
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.fd.sync()
            }
            if (dest.exists()) dest.delete()
            check(tmp.renameTo(dest)) { "Could not atomically write ${dest.name}" }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun summaryRevision(file: File): String? {
        val image = file.mediaRevision() ?: return null
        if (file.extension.lowercase() in setOf("fit", "fits")) return image
        val header = fitsHeaderSidecar(file)
        if (!header.exists()) return image
        return image + ":" + (header.mediaRevision() ?: return null)
    }
}
