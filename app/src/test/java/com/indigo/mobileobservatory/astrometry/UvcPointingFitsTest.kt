package com.indigo.mobileobservatory.astrometry

import com.indigo.mobileobservatory.camera.CameraCfaLayout
import com.indigo.mobileobservatory.camera.CameraScienceLayouts
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.recording.FITSWriter
import com.indigo.mobileobservatory.util.FitsHeaderParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant

class UvcPointingFitsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun completedLinearExposureSurvivesTheStandardSnapshotWriterAndSpatialRetry() {
        // Camera output after additive integration, including low bits, a saturated star
        // and the four-frame sRGB reference value for Y=100. The solver gets one plane.
        val samples = intArrayOf(33_406, 32_768, 0, 1, 65_535, 32_767, 255, 256)
        val pixels = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in samples) pixels.putShort(sample.toShort())
        val frame = FrameData(pixels.array(), 4, 2, PixelFormat.MONO16, 123, 9000, captureGeneration = 17)
        val snapshot = CameraCfaLayout.ownedSnapshot(frame, CameraScienceLayouts.fullContainer(frame.pixelFormat))
        frame.data.fill(0) // The reader may recycle its buffer as soon as capture returns.
        val started = Instant.parse("2026-12-24T03:04:05Z")
        val file = File(temp.root, "burst.fits")
        FITSWriter().write(file, snapshot.frame, exposureSeconds = 2f, gain = 16f,
            cameraName = "UVC", focalLengthMm = 50f, pixelSizeUm = 2.9f, exposureStartedAt = started)
        val full = FitsHeaderParser.read(file)
        assertEquals(16, full.intValue("BITPIX"))
        assertEquals(32768, full.intValue("BZERO"))
        assertEquals(1, full.intValue("BSCALE"))
        assertNull(full["BAYERPAT"])
        assertEquals(0L, file.length() % 2880L)
        assertEquals(1, FitsSolveHintReader.read(file).binning)
        assertEquals(started.plusSeconds(1), FitsHeaderReader.midExposureTime(file))
        RandomAccessFile(file, "r").use { reader ->
            reader.seek(full.dataOffset)
            assertArrayEquals(samples, IntArray(samples.size) { reader.readShort() + 32768 })
        }

        val before = file.readBytes()
        val retry = File(temp.root, "retry.fits")
        requireNotNull(AstapSum2Input.inspect(file)).write(retry)
        val binned = FitsHeaderParser.read(retry)
        assertEquals(32, binned.intValue("BITPIX"))
        assertEquals(2, binned.intValue("XBINNING"))
        assertEquals(2, binned.intValue("NAXIS1"))
        assertEquals(1, binned.intValue("NAXIS2"))
        RandomAccessFile(retry, "r").use {
            it.seek(binned.dataOffset)
            assertEquals(33_406 + 32_768 + 65_535 + 32_767, it.readInt())
            assertEquals(512, it.readInt())
        }
        assertEquals(50.0, binned.doubleValue("FOCALLEN")!!, 0.0)
        assertEquals(2.9, binned.doubleValue("YPIXSZ")!!, 0.0)
        assertEquals(2.0, binned.doubleValue("EXPOSURE")!!, 0.0)
        assertEquals("UVC", binned["INSTRUME"])
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun currentFrameCanBeReopenedWithDifferentOpticsAfterCapture() {
        val file = File(temp.root, "current.fits")
        val frame = FrameData(ByteArray(640 * 480 * 2), 640, 480, PixelFormat.MONO16, 1, 1000)
        FITSWriter().write(file, frame, exposureSeconds = .5f, gain = 0f)
        val hints = FitsSolveHintReader.read(file)
        assertEquals(640, hints.width)
        assertEquals(480, hints.height)
        assertNull(hints.focalLengthMm)
        assertNull(hints.pixelSizeUm)
        assertNull(PlateSolveOptics.imageSensor(hints, "Image"))
        assertNull(PlateSolveOptics.astapFovDeg(hints, 50.0, null))
        assertEquals(1.595116, PlateSolveOptics.astapFovDeg(hints, 50.0, 2.9)!!, 0.00001)
        val again = FitsSolveHintReader.read(file)
        assertEquals(PlateSolveOptics.astapFovDeg(hints, 100.0, 2.9),
            PlateSolveOptics.astapFovDeg(again, 200.0, 5.8))
    }

    @Test fun writesOneFullResolutionMono16PlaneWithEffectiveOptics() {
        val data = ByteArray(1920 * 1080 * 2)
        data[0] = 1
        data[data.lastIndex] = 0x7f
        val frame = FrameData(data, 1920, 1080, PixelFormat.MONO16, 12, 500)
        val file = File(temp.root, "pointing.fits")
        FITSWriter().write(file, frame, exposureSeconds = .5f, gain = 0f,
            focalLengthMm = 50f, pixelSizeUm = 2.9f)
        val header = FitsHeaderParser.read(file)
        assertEquals(header.dataOffset + data.size, file.length()) // Exact FITS block boundary.
        assertEquals("T", header["SIMPLE"])
        assertEquals(2, header.intValue("NAXIS"))
        assertEquals(16, header.intValue("BITPIX"))
        val hints = FitsSolveHintReader.read(file)
        assertEquals(1920, hints.width)
        assertEquals(1080, hints.height)
        assertEquals(1, hints.binning)
        assertEquals(50.0, hints.focalLengthMm!!, 0.0)
        assertEquals(2.9, hints.pixelSizeUm!!, 0.0)
        assertEquals(3.589011, PlateSolveOptics.astapFovDeg(hints, null, null)!!, 1e-8)
        assertNull(AstapGrayInput.inspect(file))
        assertEquals(32, AstapSum2Input.inspect(file)?.outputBitpix)
        RandomAccessFile(file, "r").use { fits ->
            fits.seek(header.dataOffset)
            assertEquals(1, fits.readShort() + 32768)
            fits.seek(file.length() - 2)
            assertEquals(0x7f00, fits.readShort() + 32768)
        }
    }
}
