package com.indigo.mobileobservatory.camera

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.indigo.mobileobservatory.stacking.PixelTraits
import java.nio.ByteOrder
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SoftwareBinningInstrumentedTest {
    @Test
    fun rustCorpusMatchesGoldenDigestOnAndroid() {
        assertTrue(SoftwareBinningNative.available)
        val binning = SoftwareBinning(8)
        val digest = MessageDigest.getInstance("SHA-256")
        for (format in PixelFormat.entries) for (factor in listOf(2, 3, 4)) for (bigEndian in listOf(false, true)) {
            val source = syntheticFrame(format, 23, 17, bigEndian)
            val original = source.data.copyOf()
            val traits = PixelTraits(
                byteOrder = if (bigEndian) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
            )
            val actual = binning.apply(source, traits, factor)

            assertEquals("$format bin$factor endian=$bigEndian", source.width / factor, actual.width)
            assertEquals(source.height / factor, actual.height)
            assertEquals(source.pixelFormat, actual.pixelFormat)
            assertEquals(source.frameId, actual.frameId)
            assertEquals(source.timestamp, actual.timestamp)
            assertEquals(source.captureGeneration, actual.captureGeneration)
            assertEquals(source.previewOnly, actual.previewOnly)
            assertArrayEquals(original, source.data)
            updateDigest(digest, format, factor, bigEndian, actual.data)
            assertTrue(binning.release(actual.data))
        }
        assertEquals(SOFTWARE_BINNING_CORPUS_DIGEST, digest.digest().toHex())
    }

    @Test
    fun representativeBayerFrameReportsRustTiming() {
        val source = syntheticFrame(PixelFormat.BAYER_RG16, 2048, 2048, false)
        val original = source.data.copyOf()
        val traits = PixelTraits(byteOrder = ByteOrder.LITTLE_ENDIAN)
        val rust = SoftwareBinning(8).apply { factor = 2 }

        repeat(3) {
            rust.apply(source, traits).also { rust.release(it.data) }
        }
        val rustTimes = LongArray(5)
        fun measureRust(index: Int) {
            val started = SystemClock.elapsedRealtimeNanos()
            val frame = rust.apply(source, traits)
            rustTimes[index] = SystemClock.elapsedRealtimeNanos() - started
            rust.release(frame.data)
        }
        repeat(5) { index -> measureRust(index) }
        assertArrayEquals(original, source.data)
        Log.i(
            "SoftwareBinningBenchmark",
            "2048x2048 BAYER_RG16 bin2 rustMs=${rustTimes.toList()}"
        )
    }

    private fun syntheticFrame(format: PixelFormat, width: Int, height: Int, bigEndian: Boolean): FrameData {
        val sampleBytes = if (format.isHighBit) 2 else 1
        val channels = if (format.isRgb) 3 else 1
        val maximum = (1 shl format.nativeBits) - 1
        val data = ByteArray(width * height * format.bytesPerPixel)
        for (y in 0 until height) for (x in 0 until width) for (channel in 0 until channels) {
            val pixel = y * width + x
            val value = (pixel * 977 + channel * 7919 + (pixel xor y) * 37) and maximum
            val offset = (pixel * channels + channel) * sampleBytes
            if (sampleBytes == 1) {
                data[offset] = value.toByte()
            } else if (bigEndian) {
                data[offset] = (value ushr 8).toByte()
                data[offset + 1] = value.toByte()
            } else {
                data[offset] = value.toByte()
                data[offset + 1] = (value ushr 8).toByte()
            }
        }
        return FrameData(
            data,
            width,
            height,
            format,
            frameId = 73,
            timestamp = 9_876_543,
            captureGeneration = 23,
            previewOnly = true
        )
    }

    private fun updateDigest(
        digest: MessageDigest,
        format: PixelFormat,
        factor: Int,
        bigEndian: Boolean,
        bytes: ByteArray
    ) {
        digest.update(format.name.toByteArray(Charsets.US_ASCII))
        digest.update(factor.toByte())
        digest.update(if (bigEndian) 1 else 0)
        digest.update(bytes)
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    private companion object {
        const val SOFTWARE_BINNING_CORPUS_DIGEST =
            "c59634a888bbb044052e2e319934bfa2c0996c663df595199a7d1dad0c6f3d11"
    }
}
