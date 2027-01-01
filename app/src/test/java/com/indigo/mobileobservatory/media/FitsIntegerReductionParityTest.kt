package com.indigo.mobileobservatory.media

import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Compare both native transports to a source-coordinate oracle, including partial CFA cells. */
class FitsIntegerReductionParityTest {
    private fun code(x: Int, y: Int, bits: Int): Int =
        (x * 42851 + y * 15391 + x * y * 71 + 89) and ((1 shl bits) - 1)

    private fun fixture(bits: Int, pattern: String, w: Int = 19, h: Int = 17, block: (File) -> Unit) {
        val file = Files.createTempFile("integer-bands", ".fits").toFile()
        try {
            val cards = linkedMapOf("SIMPLE" to "T", "BITPIX" to "$bits", "NAXIS" to "2",
                "NAXIS1" to "$w", "NAXIS2" to "$h", "BZERO" to if (bits == 8) "0" else "32768")
            if (pattern.isNotEmpty()) {
                cards["BAYERPAT"] = "'$pattern'"
                cards["XBAYROFF"] = "1"
                cards["YBAYROFF"] = "-1"
            }
            DataOutputStream(file.outputStream().buffered()).use { out ->
                val header = cards.entries.joinToString("") { (it.key.padEnd(8) + "= " + it.value).padEnd(80) }
                out.write((header + "END").padEnd(2880).toByteArray())
                for (y in 0 until h) for (x in 0 until w) {
                    val v = code(x, y, bits)
                    if (bits == 8) out.writeByte(v) else out.writeShort(v - 32768)
                }
            }
            block(file)
        } finally {
            file.delete()
        }
    }

    private fun compare(file: File, bits: Int, pattern: String, roi: MediaImageRegion) {
        val frame = MediaImageFitsCodec.readCameraImage(file, region = roi).snapshot.frame
        val expected = ByteArray(roi.outputWidth * roi.outputHeight * (bits / 8))
        val period = if (pattern.isEmpty()) 1 else 2
        val cell = period * roi.step
        for (y in 0 until roi.outputHeight) for (x in 0 until roi.outputWidth) {
            val x0 = x / period * cell
            val y0 = y / period * cell
            var sum = 0L
            var n = 0
            for (sy in y0 + y % period until minOf(roi.height, y0 + cell) step period)
                for (sx in x0 + x % period until minOf(roi.width, x0 + cell) step period) {
                    sum += code(roi.left + sx, roi.top + sy, bits)
                    n++
                }
            val value = ((sum + n / 2) / n).toInt()
            val offset = (y * roi.outputWidth + x) * (bits / 8)
            expected[offset] = value.toByte()
            if (bits == 16) expected[offset + 1] = (value ushr 8).toByte()
        }
        val tag = "$pattern $bits $roi"
        assertArrayEquals(tag, expected, frame.data)
        if (roi.step == 1) return

        MediaImageFitsCodec.open(file).use { source ->
            val reduced = source.read(roi)
            val channels = if (pattern.isEmpty()) 1 else 3
            assertEquals(tag, channels, reduced.channels)
            val sums = LongArray(reduced.pixels.size)
            val counts = IntArray(sums.size)
            for (y in 0 until roi.height) for (x in 0 until roi.width) {
                val sx = x + roi.left
                val sy = y + roi.top
                val c = if (channels == 1) 0 else "RGB".indexOf(pattern[((sy - 1) and 1) * 2 + ((sx + 1) and 1)])
                val index = ((y / roi.step) * roi.outputWidth + x / roi.step) * channels + c
                sums[index] += code(sx, sy, bits) * if (bits == 8) 257L else 1L
                counts[index]++
            }
            val oracle = ShortArray(sums.size) { i ->
                if (counts[i] > 0) ((sums[i] + counts[i] / 2) / counts[i]).toShort()
                else {
                    val x = roi.left + ((i / channels) % roi.outputWidth) * roi.step
                    val y = roi.top + ((i / channels) / roi.outputWidth) * roi.step
                    source.read(MediaImageRegion(x, y, 1, 1)).pixels[i % channels]
                }
            }
            assertArrayEquals(tag, oracle, reduced.pixels)
        }
    }

    @Test fun explicitMonoIsNotAnUnknownBayerMosaic() {
        for (bits in listOf(8, 16)) fixture(bits, "MONO") { file ->
            val area = MediaImageRegion(1, 3, 17, 13)
            compare(file, bits, "", area)
            val image = MediaImageFitsCodec.readCameraImage(file, region = area, includeHalo = true)
            assertEquals(area.width, image.snapshot.frame.width)
            assertEquals("MONO$bits", image.snapshot.frame.pixelFormat.name)
            val header = com.indigo.mobileobservatory.util.FitsHeaderParser.read(file)
            val layout = com.indigo.mobileobservatory.stacking.FitsSensorReader.Layout(header)
            assertEquals(image.snapshot.frame.pixelFormat, layout.format)
            val request = com.indigo.mobileobservatory.quality.StarQualityReader.fitsRequest(file)
            assertEquals("MONO", requireNotNull(request).getString("cfa"))
        }
    }

    @Test fun oddCropsAndSinglePixelEdgesMatchTheOriginalSamplingRules() {
        for (bits in listOf(8, 16)) for (pattern in listOf("", "RGGB", "GRBG", "GBRG", "BGGR")) {
            fixture(bits, pattern) { file ->
                for (roi in listOf(MediaImageRegion(1, 3, 17, 13), MediaImageRegion(0, 0, 19, 17, 2),
                    MediaImageRegion(1, 1, 17, 13, 4), MediaImageRegion(2, 1, 16, 16, 3),
                    MediaImageRegion(0, 0, 1, 1, 2), MediaImageRegion(18, 3, 1, 14, 5),
                    MediaImageRegion(1, 16, 18, 1, 5), MediaImageRegion(2, 3, 11, 9, 42))) {
                    compare(file, bits, pattern, roi)
                }
            }
        }
    }

    @Test fun cellsCanSpanSeveralInputBandsAndCancellationEscapesJniUnchanged() {
        fixture(16, "GBRG", 1025, 257) { file ->
            for (step in listOf(1, 8, 257)) compare(file, 16, "GBRG", MediaImageRegion(0, 0, 1025, 257, step))
            for (camera in listOf(true, false)) {
                var checks = 0
                val stop = CancellationException("second band")
                val check = { if (++checks == 3) throw stop }
                val failure = runCatching {
                    if (camera) MediaImageFitsCodec.readCameraImage(file, 250, check = check)
                    else MediaImageFitsCodec.read(file, 250, check = check)
                }.exceptionOrNull()
                assertSame(stop, failure)
            }
        }
    }
}
