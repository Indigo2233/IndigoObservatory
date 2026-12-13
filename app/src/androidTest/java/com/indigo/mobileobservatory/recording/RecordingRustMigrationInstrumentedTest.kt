package com.indigo.mobileobservatory.recording

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.FrameProcessor
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.stacking.PixelTraits
import com.indigo.mobileobservatory.stacking.SampleAlignment
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordingRustMigrationInstrumentedTest {
    @Test
    fun rawRecordingNormalizationRunsThroughRustJni() {
        assertTrue(RawRecordingNormalizerNative.available)
        val values = intArrayOf(0, 1 shl 4, 2048 shl 4, 4095 shl 4)
        val source = FrameData(
            ByteBuffer.allocate(values.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                .apply { values.forEach { putShort(it.toShort()) } }.array(),
            2, 2, PixelFormat.MONO12, 1, 2
        )
        val normalized = RawRecordingNormalizer.normalize(
            source,
            PixelTraits(validBits = 12, alignment = SampleAlignment.LEFT)
        )
        assertEquals(PixelFormat.MONO12, normalized.pixelFormat)
        val words = ByteBuffer.wrap(normalized.data).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(listOf(0, 1, 2048, 4095), List(4) { words.short.toInt() and 0xffff })

        val owned = source.copy(data = source.data.copyOf())
        val inPlace = RawRecordingNormalizer.normalizeOwnedInPlace(
            owned,
            PixelTraits(validBits = 12, alignment = SampleAlignment.LEFT)
        )
        assertSame(owned.data, inPlace.data)
        assertEquals(PixelFormat.MONO12, inPlace.pixelFormat)
    }

    @Test
    fun nv12AndPreviewHistogramRunThroughRustJni() {
        val rgb = byteArrayOf(
            255.toByte(), 0, 0, 20, 30, 40,
            50, 60, 70, 80, 90, 100,
            110, 120, 130.toByte(), 140.toByte(), 150.toByte(), 160.toByte(),
            170.toByte(), 180.toByte(), 190.toByte(), 200.toByte(), 210.toByte(), 220.toByte(),
            230.toByte(), 240.toByte(), 250.toByte(), 255.toByte(), 128.toByte(), 64,
            32, 16, 8, 4, 2, 1,
            3, 5, 7, 9, 11, 13,
            15, 17, 19, 21, 23, 25
        )
        val rgbFrame = FrameData(rgb, 4, 4, PixelFormat.RGB24, 2, 3)
        val yuv = Mp4YuvConverter().convert(rgbFrame, 4, 4)
        assertEquals(82, yuv.y[0].toInt() and 0xff)
        assertEquals(90, yuv.uv[0].toInt() and 0xff)
        assertEquals(240, yuv.uv[1].toInt() and 0xff)

        val histogram = FrameProcessor().computeHistogram(
            FrameData(rgb, 4, 4, PixelFormat.RGB24, 3, 4)
        )
        assertEquals(1, histogram.bins[76])
        assertEquals(16, histogram.bins.sum())
    }

    @Test
    fun bayerNv12ParallelAndSequentialPathsMatch() {
        val uniform = FrameData(ByteArray(16) { 200.toByte() }, 4, 4, PixelFormat.BAYER_RG8, 4, 5)
        val uniformOutput = Mp4YuvConverter().convert(uniform, 4, 4)
        assertTrue(uniformOutput.y.copyOf(16).all { (it.toInt() and 255) == 188 })
        assertTrue(uniformOutput.uv.copyOf(8).all { (it.toInt() and 255) == 128 })

        val width = 1200
        val height = 835
        val source = ByteArray(width * height * 2) { ((it * 37 + it / 17) and 255).toByte() }
        val frame = FrameData(source, width, height, PixelFormat.BAYER_GR16, 4, 5)
        fun converter(parallel: Boolean) = Mp4YuvConverter().apply {
            parallelBayerEnabled = parallel
            wbRedGain = 1.4f
            wbGreenGain = .8f
            wbBlueGain = 1.2f
        }
        val sequential = converter(false).convert(frame, width, height)
        val parallel = converter(true).convert(frame, width, height)
        assertArrayEquals(sequential.y.copyOf(width * height), parallel.y.copyOf(width * height))
        assertArrayEquals(sequential.uv.copyOf(width * (height / 2)), parallel.uv.copyOf(width * (height / 2)))
    }
}
