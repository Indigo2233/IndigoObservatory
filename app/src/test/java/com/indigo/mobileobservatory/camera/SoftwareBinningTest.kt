package com.indigo.mobileobservatory.camera

import com.indigo.mobileobservatory.stacking.PixelTraits
import java.nio.ByteOrder
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SoftwareBinningTest {
    @Test
    fun averagesMono8Blocks() {
        val src = byteArrayOf(
            0, 10, 20, 30,
            40, 50, 60, 70,
            1, 1, 2, 2,
            3, 3, 4, 4
        )
        val dst = ByteArray(4)
        SoftwareBinningOracle.binMono8(src, 4, dst, 2, 2, 2)
        assertEquals(25, dst[0].toInt() and 0xFF)
        assertEquals(45, dst[1].toInt() and 0xFF)
        assertEquals(2, dst[2].toInt() and 0xFF)
        assertEquals(3, dst[3].toInt() and 0xFF)
    }

    @Test
    fun averagesLittleEndianMono16() {
        val src = ByteArray(8)
        writeLe16(src, 0, 100)
        writeLe16(src, 2, 200)
        writeLe16(src, 4, 300)
        writeLe16(src, 6, 400)
        val dst = ByteArray(2)
        SoftwareBinningOracle.binMono16(src, 2, dst, 1, 1, 2)
        assertEquals(250, (dst[0].toInt() and 0xFF) or ((dst[1].toInt() and 0xFF) shl 8))
    }

    @Test
    fun applyReturnsOriginalWhenBinIs1() {
        val binning = SoftwareBinning()
        val frame = FrameData(ByteArray(4), 2, 2, PixelFormat.MONO8, 1, 1)
        assertSame(frame, binning.apply(frame))
    }

    @Test
    fun applyOwnsAndReleasesBinnedBuffers() {
        val binning = SoftwareBinning()
        binning.factor = 2
        val src = ByteArray(16)
        val frame = FrameData(src, 4, 4, PixelFormat.MONO8, 1, 1)
        val binned = binning.apply(frame)
        assertNotSame(frame, binned)
        assertEquals(2, binned.width)
        assertEquals(2, binned.height)
        assertTrue(binning.release(binned.data))
    }

    @Test
    fun averagesRgb24Channels() {
        val src = byteArrayOf(
            10, 0, 0, 20, 0, 0,
            30, 0, 0, 40, 0, 0
        )
        val dst = ByteArray(3)
        SoftwareBinningOracle.binRgb24(src, 2, dst, 1, 1, 2)
        assertArrayEquals(byteArrayOf(25, 0, 0), dst)
    }

    @Test
    fun rustMatchesIndependentKotlinOracleForEveryPixelFormatFactorAndByteOrder() {
        assertTrue(SoftwareBinningNative.available)
        val rust = SoftwareBinning(8)
        val rustDigest = MessageDigest.getInstance("SHA-256")
        val oracleDigest = MessageDigest.getInstance("SHA-256")
        for (format in PixelFormat.entries) for (factor in listOf(2, 3, 4)) for (bigEndian in listOf(false, true)) {
            val source = syntheticFrame(format, 23, 17, bigEndian)
            val sourceBytes = source.data.copyOf()
            val traits = PixelTraits(
                byteOrder = if (bigEndian) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
            )

            val expected = SoftwareBinningOracle.apply(source, traits, factor)
            val actual = rust.apply(source, traits, factor)

            assertEquals("$format bin$factor endian=$bigEndian", expected.pixelFormat, actual.pixelFormat)
            assertEquals(expected.width, actual.width)
            assertEquals(expected.height, actual.height)
            assertEquals(source.frameId, actual.frameId)
            assertEquals(source.timestamp, actual.timestamp)
            assertEquals(source.captureGeneration, actual.captureGeneration)
            assertEquals(source.previewOnly, actual.previewOnly)
            assertArrayEquals("$format bin$factor endian=$bigEndian", expected.data, actual.data)
            assertArrayEquals(sourceBytes, source.data)
            updateDigest(oracleDigest, format, factor, bigEndian, expected.data)
            updateDigest(rustDigest, format, factor, bigEndian, actual.data)
            assertTrue(rust.release(actual.data))
        }
        val expectedDigest = oracleDigest.digest().toHex()
        val actualDigest = rustDigest.digest().toHex()
        assertEquals(expectedDigest, actualDigest)
        assertEquals(SOFTWARE_BINNING_CORPUS_DIGEST, actualDigest)
    }

    @Test
    fun nativeRejectsAliasedAndTruncatedBuffersBeforeWriting() {
        val aliased = ByteArray(16) { it.toByte() }
        val aliasedOriginal = aliased.copyOf()
        assertEquals(
            SOFTWARE_BINNING_NATIVE_INVALID_INPUT,
            SoftwareBinningNative.bin(aliased, aliased, 4, 4, 2, 2, 2, 1, false, true)
        )
        assertArrayEquals(aliasedOriginal, aliased)
        assertEquals(
            SOFTWARE_BINNING_NATIVE_OK,
            SoftwareBinningNative.bin(ByteArray(16), ByteArray(4), 4, 4, 2, 2, 2, 1, false, true)
        )

        val truncatedSource = byteArrayOf(1, 2, 3)
        val destination = ByteArray(1) { 0x5a }
        assertEquals(
            SOFTWARE_BINNING_NATIVE_INVALID_INPUT,
            SoftwareBinningNative.bin(truncatedSource, destination, 2, 2, 1, 1, 2, 1, false, true)
        )
        assertArrayEquals(byteArrayOf(1, 2, 3), truncatedSource)
        assertArrayEquals(byteArrayOf(0x5a), destination)

        assertEquals(
            SOFTWARE_BINNING_NATIVE_INVALID_INPUT,
            SoftwareBinningNative.bin(ByteArray(16), ByteArray(0), 4, 4, 2, 2, 2, 1, false, true)
        )
    }

    @Test
    fun rustRejectsInvalidFrameWithoutKotlinFallback() {
        val binning = SoftwareBinning(8)
        val truncated = FrameData(ByteArray(3), 2, 2, PixelFormat.MONO8, 1, 1)
        assertThrows(IllegalArgumentException::class.java) {
            binning.apply(truncated, bin = 2)
        }
    }

    @Test
    fun binOneReturnsTheOriginalFrame() {
        val binning = SoftwareBinning(8)
        val frame = FrameData(ByteArray(4), 2, 2, PixelFormat.MONO8, 1, 1)
        assertSame(frame, binning.apply(frame, bin = 1))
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
            frameId = 41,
            timestamp = 1_234_567,
            captureGeneration = 19,
            previewOnly = true
        )
    }

    private fun writeLe16(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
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
