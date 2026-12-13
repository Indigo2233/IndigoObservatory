package com.indigo.mobileobservatory.media

import com.indigo.mobileobservatory.util.FitsHeaderParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StillFitsMetadataTest {

    @Test
    fun `extracts camera EXIF from both big-endian Nikon JPEG and little-endian Canon-Sony TIFF RAW`() {
        val dir = Files.createTempDirectory("still-exif-test").toFile()
        try {
            val nikonJpg = File(dir, "nikon-30s.jpg")
            nikonJpg.writeBytes(
                buildSyntheticExifJpeg(
                    bigEndian = true,
                    make = "NIKON CORPORATION",
                    model = "NIKON D610",
                    software = "Ver.1.04",
                    dateTimeOriginal = "2026:12:13 22:42:13",
                    expNum = 300L,
                    expDen = 10L,
                    iso = 800,
                    fNum = 160L,
                    fDen = 10L,
                    focalNum = 4000L,
                    focalDen = 10L,
                    width = 6016,
                    height = 4016
                )
            )
            val snapJpg = StillFitsMetadata.extractCameraExif(nikonJpg)
            assertEquals("NIKON CORPORATION", snapJpg.make)
            assertEquals("NIKON D610", snapJpg.model)
            assertEquals("Ver.1.04", snapJpg.software)
            assertEquals(30.0, snapJpg.exposureTimeSec ?: 0.0, 1e-6)
            assertEquals("300/10", snapJpg.exposureRational)
            assertEquals(800, snapJpg.isoSpeed)
            assertEquals(16.0, snapJpg.fNumber ?: 0.0, 1e-4)
            assertEquals(400.0, snapJpg.focalLengthMm ?: 0.0, 1e-4)
            assertEquals(6016, snapJpg.width)
            assertEquals(4016, snapJpg.height)

            val rawTiff = File(dir, "mirrorless-5s.nef")
            rawTiff.writeBytes(
                buildSyntheticTiffExif(
                    bigEndian = false,
                    make = "NIKON CORPORATION",
                    model = "NIKON Z 6",
                    software = "Ver.3.80",
                    dateTimeOriginal = "2026:12:13 22:55:00",
                    expNum = 50L,
                    expDen = 10L,
                    iso = 3200,
                    reiIso = 6400,
                    width = 6048,
                    height = 4024
                )
            )
            val snapRaw = StillFitsMetadata.extractCameraExif(rawTiff)
            assertEquals("NIKON Z 6", snapRaw.model)
            assertEquals("Ver.3.80", snapRaw.software)
            assertEquals(5.0, snapRaw.exposureTimeSec ?: 0.0, 1e-6)
            assertEquals("50/10", snapRaw.exposureRational)
            // Mirrorless bodies reporting RecommendedExposureIndex (0x8832) take priority over capped 16-bit 0x8827
            assertEquals(6400, snapRaw.isoSpeed)
            assertEquals(6048, snapRaw.width)
            assertEquals(4024, snapRaw.height)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `writes 2880-byte aligned standard FITS header sidecar and classifies overexposed vs dark frames`() {
        val dir = Files.createTempDirectory("still-hdr-test").toFile()
        try {
            val whiteJpg = File(dir, "overexposed-30s.jpg")
            whiteJpg.writeBytes(
                buildSyntheticExifJpeg(
                    bigEndian = true,
                    make = "NIKON CORPORATION",
                    model = "NIKON D610",
                    software = "Ver.1.04",
                    dateTimeOriginal = "2026:12:13 22:42:13",
                    expNum = 300L,
                    expDen = 10L,
                    iso = 800,
                    fNum = 160L,
                    fDen = 10L,
                    focalNum = 6000L,
                    focalDen = 10L,
                    width = 6016,
                    height = 4016
                )
            )
            val overStats = StillFitsMetadata.computeStatsFromRgb24Bytes(
                ByteArray(64 * 64 * 3) { 0xFF.toByte() },
                64,
                64
            )
            assertEquals(ExposureDiagnosticStatus.OVEREXPOSED, overStats.status)
            assertEquals(100.0, overStats.saturatedPercent, 0.01)

            val hdrFile = StillFitsMetadata.writeCompanionFitsHeaderForStill(
                imageFile = whiteJpg,
                context = CaptureFitsContext(
                    requestedExposureSec = 30.0,
                    requestedIso = 800,
                    bulbMode = false,
                    cameraName = "Nikon D610",
                    targetName = "M42",
                    imageType = "LIGHT",
                    exposureStartedAt = Instant.parse("2026-12-13T14:42:13Z"),
                    sourceFormat = "JPEG"
                ),
                precomputedStats = overStats
            )

            assertTrue(hdrFile.isFile)
            assertEquals(0L, hdrFile.length() % StillFitsMetadata.FITS_BLOCK_BYTES)
            val parsed = FitsHeaderParser.read(hdrFile)
            assertEquals("T", parsed["SIMPLE"])
            assertEquals("6016", parsed["NAXIS1"])
            assertEquals("4016", parsed["NAXIS2"])
            assertEquals(30.0, parsed.doubleValue("EXPTIME") ?: 0.0, 1e-6)
            assertEquals(30.0, parsed.doubleValue("REQEXP") ?: 0.0, 1e-6)
            assertEquals("800", parsed["ISOSPEED"])
            assertEquals("OVEREXPOSED", parsed["EXPCHECK"])
            assertEquals("100.00", parsed["SATPCT"])
            assertEquals("NIKON D610", parsed["INSTRUME"])

            val inspection = StillFitsMetadata.inspectForViewer(whiteJpg)
            assertEquals(ExposureDiagnosticStatus.OVEREXPOSED, inspection.status)
            assertTrue(
                "Expected 30.00s in '${inspection.headlineSummary}'",
                inspection.headlineSummary.contains("30.00s")
            )
            assertTrue(inspection.headlineSummary.contains("ISO 800"))
            assertTrue(inspection.headerText.contains("EXPTIME ="))
            assertTrue(inspection.headerText.trimEnd().endsWith("END"))

            // Dark frame check
            val darkStats = StillFitsMetadata.computeStatsFromRgb24Bytes(
                ByteArray(64 * 64 * 3) { (it % 2).toByte() },
                64,
                64
            )
            assertEquals(ExposureDiagnosticStatus.DARK_FRAME, darkStats.status)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `standard 3-plane DSLR FITS writer round-trips through MediaImageFitsCodec and MediaRename and MediaTrash`() {
        val dir = Files.createTempDirectory("still-fits-roundtrip").toFile()
        val trash = Files.createTempDirectory("still-fits-trash").toFile()
        try {
            val width = 32
            val height = 24
            val rgb = ByteArray(width * height * 3)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val idx = (y * width + x) * 3
                    rgb[idx] = (x * 6).coerceIn(0, 200).toByte()
                    rgb[idx + 1] = (y * 8).coerceIn(0, 200).toByte()
                    rgb[idx + 2] = 48.toByte()
                }
            }
            val fitsFile = File(dir, "2026-12-13-LIGHT-Z6.fits")
            val exif = CameraExifSnapshot(
                make = "NIKON CORPORATION",
                model = "NIKON Z 6",
                software = "Ver.3.80",
                exposureTimeSec = 15.0,
                exposureRational = "150/10",
                isoSpeed = 1600,
                width = width,
                height = height,
                bitsPerSample = 8
            )
            StillFitsMetadata.writeRgb24BytesAsStandardFits(
                rgb24 = rgb,
                width = width,
                height = height,
                destFitsFile = fitsFile,
                exif = exif,
                context = CaptureFitsContext(
                    requestedExposureSec = 15.0,
                    requestedIso = 1600,
                    bulbMode = false,
                    cameraName = "Nikon Z 6",
                    targetName = "NGC7000",
                    imageType = "LIGHT",
                    companionRawFileName = "2026-12-13-LIGHT-Z6.nef",
                    sourceFormat = "RAW+FITS"
                )
            )
            StillFitsMetadata.writeCompanionFitsHeaderForStill(
                imageFile = fitsFile,
                context = CaptureFitsContext(
                    requestedExposureSec = 15.0,
                    requestedIso = 1600,
                    companionRawFileName = "2026-12-13-LIGHT-Z6.nef"
                )
            )

            assertEquals(0L, fitsFile.length() % StillFitsMetadata.FITS_BLOCK_BYTES)
            val decoded = MediaImageFitsCodec.read(fitsFile)
            assertEquals(width, decoded.originalWidth)
            assertEquals(height, decoded.originalHeight)
            assertEquals(3, decoded.image.channels)
            assertEquals("15.000000", decoded.header["EXPTIME"])
            assertEquals("1600", decoded.header["ISOSPEED"])
            assertEquals("2026-12-13-LIGHT-Z6.nef", decoded.header["RAWFILE"])
            assertEquals("NORMAL", decoded.header["EXPCHECK"])

            // Verify MediaRename carries .fits.hdr and .capture.json along with the main image
            val renamed = MediaRename.rename(fitsFile, "NGC7000-15s-Z6")
            assertTrue(renamed.isFile)
            assertTrue("Renamed image must keep its .fits.hdr sidecar", StillFitsMetadata.fitsHeaderSidecar(renamed).isFile)
            assertTrue("Renamed image must keep its .capture.json sidecar", StillFitsMetadata.captureJsonSidecar(renamed).isFile)

            // Verify MediaTrash moves and restores .fits.hdr and .capture.json atomically
            assertTrue(MediaTrash.move(renamed, trash))
            assertTrue(!StillFitsMetadata.fitsHeaderSidecar(renamed).exists())
            val trashedFile = File(trash, renamed.name)
            assertTrue(StillFitsMetadata.fitsHeaderSidecar(trashedFile).isFile)
            assertTrue(MediaTrash.restore(trashedFile, dir, listOf(dir)))
            assertTrue(renamed.isFile)
            assertTrue(StillFitsMetadata.fitsHeaderSidecar(renamed).isFile)
        } finally {
            dir.deleteRecursively()
            trash.deleteRecursively()
        }
    }

    private fun buildSyntheticExifJpeg(
        bigEndian: Boolean,
        make: String,
        model: String,
        software: String,
        dateTimeOriginal: String,
        expNum: Long,
        expDen: Long,
        iso: Int,
        fNum: Long,
        fDen: Long,
        focalNum: Long,
        focalDen: Long,
        width: Int,
        height: Int
    ): ByteArray {
        val tiff = buildSyntheticTiffExif(
            bigEndian = bigEndian,
            make = make,
            model = model,
            software = software,
            dateTimeOriginal = dateTimeOriginal,
            expNum = expNum,
            expDen = expDen,
            iso = iso,
            reiIso = null,
            fNum = fNum,
            fDen = fDen,
            focalNum = focalNum,
            focalDen = focalDen,
            width = width,
            height = height
        )
        val app1Payload = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII) + tiff
        val app1Len = app1Payload.size + 2
        val out = ByteArrayOutputStream()
        // SOI
        out.write(0xFF); out.write(0xD8)
        // APP1
        out.write(0xFF); out.write(0xE1)
        out.write((app1Len ushr 8) and 0xFF); out.write(app1Len and 0xFF)
        out.write(app1Payload)
        // SOF0 (8-bit, height, width, 3 components)
        out.write(0xFF); out.write(0xC0)
        out.write(0x00); out.write(17)
        out.write(8)
        out.write((height ushr 8) and 0xFF); out.write(height and 0xFF)
        out.write((width ushr 8) and 0xFF); out.write(width and 0xFF)
        out.write(3)
        repeat(3) { c -> out.write(c + 1); out.write(0x11); out.write(0) }
        // EOI
        out.write(0xFF); out.write(0xD9)
        return out.toByteArray()
    }

    private fun buildSyntheticTiffExif(
        bigEndian: Boolean,
        make: String,
        model: String,
        software: String,
        dateTimeOriginal: String,
        expNum: Long,
        expDen: Long,
        iso: Int,
        reiIso: Int? = null,
        fNum: Long = 28L,
        fDen: Long = 10L,
        focalNum: Long = 2000L,
        focalDen: Long = 10L,
        width: Int,
        height: Int
    ): ByteArray {
        val order = if (bigEndian) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
        val buf = ByteBuffer.allocate(1024).order(order)
        if (bigEndian) {
            buf.put('M'.code.toByte()); buf.put('M'.code.toByte())
        } else {
            buf.put('I'.code.toByte()); buf.put('I'.code.toByte())
        }
        buf.putShort(42)
        buf.putInt(8) // IFD0 at offset 8

        val ifd0Count = 6
        val ifd0Start = 8
        val exifIfdStart = ifd0Start + 2 + ifd0Count * 12 + 4
        val exifCount = if (reiIso != null) 8 else 7
        var heapOffset = exifIfdStart + 2 + exifCount * 12 + 4

        fun putAsciiInHeap(text: String): Pair<Int, Int> {
            val bytes = (text + "\u0000").toByteArray(Charsets.US_ASCII)
            val pos = heapOffset
            val saved = buf.position()
            buf.position(pos); buf.put(bytes); buf.position(saved)
            heapOffset += bytes.size + (bytes.size % 2)
            return pos to bytes.size
        }
        fun putRationalInHeap(num: Long, den: Long): Int {
            val pos = heapOffset
            val saved = buf.position()
            buf.position(pos); buf.putInt(num.toInt()); buf.putInt(den.toInt()); buf.position(saved)
            heapOffset += 8
            return pos
        }
        fun putEntry(tag: Int, type: Int, count: Int, valueOrOffset: Int, inlineShort: Boolean = false) {
            buf.putShort(tag.toShort())
            buf.putShort(type.toShort())
            buf.putInt(count)
            if (inlineShort) {
                buf.putShort(valueOrOffset.toShort())
                buf.putShort(0)
            } else {
                buf.putInt(valueOrOffset)
            }
        }

        buf.position(ifd0Start)
        buf.putShort(ifd0Count.toShort())
        putEntry(0x0100, 4, 1, width)
        putEntry(0x0101, 4, 1, height)
        val (makeOff, makeLen) = putAsciiInHeap(make)
        putEntry(0x010F, 2, makeLen, makeOff)
        val (modelOff, modelLen) = putAsciiInHeap(model)
        putEntry(0x0110, 2, modelLen, modelOff)
        val (swOff, swLen) = putAsciiInHeap(software)
        putEntry(0x0131, 2, swLen, swOff)
        putEntry(0x8769, 4, 1, exifIfdStart)
        buf.putInt(0) // next IFD = 0

        buf.position(exifIfdStart)
        buf.putShort(exifCount.toShort())
        putEntry(0x829A, 5, 1, putRationalInHeap(expNum, expDen))
        putEntry(0x829D, 5, 1, putRationalInHeap(fNum, fDen))
        putEntry(0x8822, 3, 1, 1, inlineShort = true) // Manual
        putEntry(0x8827, 3, 1, iso, inlineShort = true)
        if (reiIso != null) {
            putEntry(0x8832, 4, 1, reiIso)
        }
        val (dtOff, dtLen) = putAsciiInHeap(dateTimeOriginal)
        putEntry(0x9003, 2, dtLen, dtOff)
        putEntry(0x920A, 5, 1, putRationalInHeap(focalNum, focalDen))
        putEntry(0xA002, 4, 1, width)
        buf.putInt(0)

        return buf.array().copyOf(heapOffset)
    }
}
