package com.indigo.mobileobservatory.util

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.astrometry.AstapGrayInput
import com.indigo.mobileobservatory.astrometry.AstapSum2Input
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.recording.FITSWriter
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImagingCodecFitsInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun mappedFitsPreviewUsesDirectBufferJniAndCancels() {
        val file = tempFile("preview", ".fits")
        try {
            writeBayerFits(file, 8, 8)
            val preview = FitsIntegerPreviewDecoder.read(file)
            assertEquals(8, preview.width)
            assertEquals(8, preview.height)
            assertTrue(preview.render(applyLp750 = false).all { it ushr 24 == 255 })
            assertTrue(preview.render(applyLp750 = true).all { it ushr 24 == 255 })
            var failure: Throwable? = null
            try {
                FitsIntegerPreviewDecoder.read(file, cancelled = { true })
            } catch (error: Throwable) {
                failure = error
            }
            assertTrue(failure is CancellationException)
        } finally {
            file.delete()
        }
    }

    @Test fun astapInputsUseAndroidFilePathsAndDeleteCancelledOutputs() {
        val source = tempFile("astap-source", ".fits")
        val gray = tempFile("astap-gray", ".fits").apply { delete() }
        val sum = tempFile("astap-sum", ".fits").apply { delete() }
        val cancelled = tempFile("astap-cancelled", ".fits").apply { delete() }
        try {
            writeBayerFits(source, 8, 8)
            assertNotNull(AstapGrayInput.inspect(source))
            requireNotNull(AstapGrayInput.inspect(source)).write(gray)
            assertTrue(gray.isFile)
            assertEquals("BILINEAR", FitsHeaderParser.read(gray)["DEBAYER"])

            assertNotNull(AstapSum2Input.inspect(source))
            requireNotNull(AstapSum2Input.inspect(source)).write(sum)
            assertEquals(4, FitsHeaderParser.read(sum).intValue("NAXIS1"))

            val spec = requireNotNull(AstapGrayInput.inspect(source))
            var failure: Throwable? = null
            try {
                val calls = AtomicInteger()
                spec.write(cancelled) {
                    if (calls.incrementAndGet() >= 3) throw CancellationException("stop")
                }
            } catch (error: Throwable) {
                failure = error
            }
            assertTrue(failure is CancellationException)
            assertFalse(cancelled.exists())
        } finally {
            source.delete()
            gray.delete()
            sum.delete()
            cancelled.delete()
        }
    }

    private fun writeBayerFits(file: File, width: Int, height: Int) {
        val bytes = ByteArray(width * height * 2)
        for (y in 0 until height) for (x in 0 until width) {
            val value = when {
                x % 2 == 0 && y % 2 == 0 -> 20_000
                x % 2 == 1 && y % 2 == 1 -> 9_000
                else -> 13_000
            }
            val index = (y * width + x) * 2
            bytes[index] = value.toByte()
            bytes[index + 1] = (value shr 8).toByte()
        }
        FITSWriter().write(
            file,
            FrameData(bytes, width, height, PixelFormat.BAYER_RG16, 1, 0),
            exposureSeconds = 1f,
            gain = 0f
        )
    }

    private fun tempFile(stem: String, suffix: String): File =
        File(context.cacheDir, "$stem-${UUID.randomUUID()}$suffix")
}
