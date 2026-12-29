package com.indigo.mobileobservatory.camera.uvc

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.indigo.mobileobservatory.BuildConfig
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the Android JPEG decoder and ARM64 luma/RGB conversion without a USB grant. */
@RunWith(AndroidJUnit4::class)
class UvcJpegPreviewInstrumentedTest {
    @Test fun decodePreservesQuadrantsAndRejectsInvalidGeometry() {
        assumeFalse(BuildConfig.EMULATOR_TEST)
        val colors = intArrayOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE)
        val pixels = IntArray(32 * 32) { colors[it / 512 * 2 + it % 32 / 16] }
        val bitmap = Bitmap.createBitmap(pixels, 32, 32, Bitmap.Config.ARGB_8888)
        val jpeg = try {
            ByteArrayOutputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it))
                it.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
        val decoder = UvcJpegDecoder()
        assertNull(decoder.decode(jpeg, 16, 64))
        assertNull(decoder.decode(jpeg.copyOf(8), 32, 32))
        val gray = checkNotNull(decoder.decode(jpeg, 32, 32))
        val rgb = checkNotNull(decoder.decode(jpeg, 32, 32, rgb24 = true))
        assertEquals(1024, gray.size)
        assertEquals(3072, rgb.size)
        val expected = intArrayOf(76, 150, 29, 255)
        for ((index, offset) in listOf(264, 280, 776, 792).withIndex()) {
            assertEquals(expected[index].toDouble(), (gray[offset].toInt() and 255).toDouble(), 5.0)
            for (channel in 0..2) {
                val code = if (index == channel || index == 3) 255 else 0
                assertEquals(code.toDouble(), (rgb[offset * 3 + channel].toInt() and 255).toDouble(), 5.0)
            }
        }
        val original = gray.copyOf()
        checkNotNull(decoder.decode(jpeg, 32, 32))[0] = 0
        assertArrayEquals(original, gray)
    }
}
