package com.indigo.mobileobservatory.camera.uvc

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.indigo.mobileobservatory.BuildConfig
import com.indigo.mobileobservatory.camera.CameraScienceLayouts
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.FrameProcessor
import com.indigo.mobileobservatory.camera.NativePreviewRenderer
import com.indigo.mobileobservatory.camera.NativePreviewRequest
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.Roi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the JNI sum conversion and both Android preview renderers without a USB camera. */
@RunWith(AndroidJUnit4::class)
class UvcSumPreviewInstrumentedTest {
    private val traits = CameraScienceLayouts.fullContainer(PixelFormat.MONO16)

    @Before fun requireNativeLibraries() {
        assumeFalse(BuildConfig.EMULATOR_TEST)
    }

    @Test fun inverseTransferPrecedesSummingAndSaturation() {
        val limited = checkNotNull(UvcNative.linearFrame(byteArrayOf(16, 235.toByte()), 2, 1, 256 or 6))
        assertArrayEquals(byteArrayOf(0, 0, -1, -1), limited)
        for ((curve, native, summed) in listOf(Triple(1, 10944, 43777), Triple(7, 8351, 33406), Triple(6, 25700, 65535))) {
            val single = checkNotNull(UvcNative.linearFrame(byteArrayOf(100), 1, 1, curve))
            assertEquals(native, ByteBuffer.wrap(single).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff)
            val burst = UvcBurst(4, 2, 1, curve, UvcBurstApi.Native)
            // Pixel two changes so identical images are not counted more than once.
            for (i in 0..3) check(burst.accept(byteArrayOf(100, i.toByte()), i.toLong()) == null)
            val result = checkNotNull(burst.accept(byteArrayOf(100, 4), 4L))
            assertEquals(summed, ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff)
        }
    }

    @Test fun stretchOffRendersFixedScaleThroughTheStandardMono16Path() {
        // A masked sensor edge must not alter the brightness of the rest of the image.
        val frame = sumFrame(blackRows = 32) { x -> x }
        val original = frame.data.copyOf()
        val processor = processor()
        val image = processor.frameToBitmap(frame, traits)
        for (x in 0 until frame.width) {
            val sample = ByteBuffer.wrap(frame.data).order(ByteOrder.LITTLE_ENDIAN).getShort((32 * frame.width + x) * 2)
            val value = sample.toInt() and 0xffff
            assertEquals((x * 257).coerceAtMost(65535).toDouble(), value.toDouble(), 1.0)
            val gray = (value shr 6) * 255 / 1023
            assertEquals(Color.BLACK, image.getPixel(x, 0))
            assertEquals("column $x", Color.rgb(gray, gray, gray), image.getPixel(x, 32))
        }
        assertCropMatches(processor, frame, image, Roi(230, 32, 90, 16))
        assertArrayEquals(original, frame.data)
    }

    @Test fun stretchUsesTheScienceFrameAndSwitchingItOffRestoresBrightness() {
        val processor = processor()
        for (base in listOf(1, 252)) {
            // The second field crosses the saturation point for both preview and FITS.
            val frame = sumFrame { x -> base + x / 40 }
            val original = frame.data.copyOf()
            processor.autoStretchEnabled = true
            val stretched = processor.frameToBitmap(frame, traits)
            for (i in 1..7) {
                val x = i * 40
                if (base + i > 255) {
                    assertEquals(Color.WHITE, stretched.getPixel(x, 0))
                } else {
                    assertTrue("Lost increment at ${base + i}",
                        Color.red(stretched.getPixel(x, 0)) > Color.red(stretched.getPixel(x - 1, 0)))
                }
            }
            assertEquals(Color.BLACK, stretched.getPixel(0, 0))
            assertEquals(Color.WHITE, stretched.getPixel(319, 0))
            val roi = Roi(80, 20, 160, 16)
            assertCropMatches(processor, frame, stretched, roi)
            processor.autoStretchEnabled = false
            val linear = processor.frameToBitmap(frame, traits)
            for (i in 0..7) {
                assertEquals((base + i).coerceAtMost(255).toDouble(), Color.red(linear.getPixel(i * 40, 0)).toDouble(), 1.0)
            }
            assertCropMatches(processor, frame, linear, roi)
            assertArrayEquals(original, frame.data)
        }
    }

    @Test fun ordinaryMono16StillUsesFullScaleAfterUvcPreview() {
        val processor = processor()
        processor.frameToBitmap(sumFrame { 255 }, traits)
        val raw = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        for (level in intArrayOf(0, 255, 32768, 65535)) raw.putShort(level.toShort())
        val image = processor.frameToBitmap(FrameData(raw.array(), 4, 1, PixelFormat.MONO16, 2, 0))
        assertEquals(Color.BLACK, image.getPixel(0, 0))
        assertTrue(Color.red(image.getPixel(1, 0)) <= 1)
        assertTrue(Color.red(image.getPixel(2, 0)) in 127..128)
        assertEquals(Color.WHITE, image.getPixel(3, 0))
    }

    private fun processor() = FrameProcessor().apply {
        resetBitShiftDetection()
        autoStretchEnabled = false
    }

    private fun assertCropMatches(processor: FrameProcessor, frame: FrameData, image: Bitmap, roi: Roi) {
        val renderer = NativePreviewRenderer(processor)
        val request = NativePreviewRequest(frame.width, frame.height, roi)
        val input = checkNotNull(renderer.copyRegion(frame, traits, request))
        val tile = checkNotNull(renderer.render(input))
        for (x in 0 until roi.width) {
            assertEquals("crop column $x", image.getPixel(roi.x + x, roi.y), tile.bitmap.getPixel(x, 0))
        }
    }

    private fun sumFrame(blackRows: Int = 0, level: (Int) -> Int): FrameData {
        val first = ByteArray(320 * 240)
        val second = ByteArray(first.size)
        for (y in blackRows until 240) {
            for (x in 0 until 320) {
                val value = level(x)
                first[y * 320 + x] = (value / 2).toByte()
                second[y * 320 + x] = (value - value / 2).toByte()
            }
        }
        val burst = UvcBurst(2, 320, 240, 6, UvcBurstApi.Native)
        check(burst.accept(ByteArray(first.size), 0) == null)
        check(burst.accept(first, 1) == null)
        check(burst.accept(first, 2) == null)
        val pixels = checkNotNull(burst.accept(second, 3))
        return FrameData(pixels, 320, 240, PixelFormat.MONO16, 1, 0, captureGeneration = 1)
    }
}
