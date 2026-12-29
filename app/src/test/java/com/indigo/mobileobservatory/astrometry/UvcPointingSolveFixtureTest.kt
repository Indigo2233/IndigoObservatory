package com.indigo.mobileobservatory.astrometry

import com.indigo.mobileobservatory.astro.EquatorialCoordinates
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.pointing.PhoneBrightStarCatalog
import com.indigo.mobileobservatory.recording.FITSWriter
import com.indigo.mobileobservatory.util.FitsHeaderParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** File-backed MONO16 camera fixture and simulated ASTAP sidecars. No native solver or D20 catalog required. */
class UvcPointingSolveFixtureTest {
    @get:Rule val temporary = TemporaryFolder()

    // docs/testing/SSE_CAMERA2_FIELD_WALK.md describes the HYG M45 scene. Only the left
    // 720×960 area contains sky. Take a 640×480 test frame centered on its optical axis.
    private suspend fun captureM45(): File {
        // Android's test compile classpath omits java.desktop. Use the host JDK's
        // PNG reader at test runtime without shipping a second copy of this scene.
        val scene = Class.forName("javax.imageio.ImageIO").getMethod("read", File::class.java)
            .invoke(null, File("src/androidTest/assets/push_to_m45_camera.png"))
        val readRegion = scene.javaClass.methods.single { it.name == "getRGB" && it.parameterTypes.size == 7 }
        val rgb = readRegion.invoke(scene, 40, 240, 640, 480, null, 0, 640) as IntArray
        // Supply full-range linear MONO16 samples at the camera boundary. The fixture
        // has identical RGB channels, so expand the low byte to the full 16-bit range.
        val pixels = ByteBuffer.allocate(rgb.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (pixel in rgb) pixels.putShort(((pixel and 255) * 257).toShort())
        val fresh = FrameData(pixels.array(), 640, 480, PixelFormat.MONO16, 3, 1400, captureGeneration = 2)
        val late = fresh.copy(data = ByteArray(rgb.size * 2), frameId = 2, timestamp = 1099)
        val frames = listOf(late, fresh).iterator()
        val frame = requireNotNull(awaitFreshPlateSolveFrame(
            exposureUs = 100_000f, requestedAtMs = 1000, elapsedMs = { 1400 }, checkCamera = {},
            read = { frames.next() }
        ))
        assertEquals(3L, frame.frameId)
        return File(temporary.root, "m45.fits").also {
            FITSWriter().write(it, frame, exposureSeconds = .1f, gain = 64f,
                cameraName = "UVC", focalLengthMm = 1.5f, pixelSizeUm = 4f)
        }
    }

    @Test fun freshM45FramePreservesScaleAndCatalogStarsThroughTheAstapFileContract() = runTest {
        val input = captureM45()
        assertNull(AstapGrayInput.inspect(input)) // Already luminance, no Bayer conversion.
        val hints = FitsSolveHintReader.read(input)
        val fov = requireNotNull(PlateSolveOptics.astapFovDeg(hints, null, null))
        val output = createAstapOutputBase(temporary.root)
        val command = buildAstapCommand(astapNativeExecutable(temporary.root), input, fov,
            temporary.root, AstapDatabase.D20, null, 180.0, output)
        assertEquals(input.absolutePath, command[command.indexOf("-f") + 1])
        // The command uses the nominal vertical extent from the center scale (550.04″/px).
        assertEquals(73.339, command[command.indexOf("-fov") + 1].toDouble(), 0.001)

        // Mock the CLI boundary with the known J2000 field and its rotated TAN axes.
        val base = command[command.indexOf("-o") + 1]
        File("$base.ini").writeText("PLTSOLVD=T")
        File("$base.wcs").writeText(m45Wcs)
        val parsed = requireNotNull(parseAstapSolution(0, astapOutputFiles(output), hints.width, hints.height))
        assertEquals(56.85, parsed.raDeg, 1e-8)
        assertEquals(24.1, parsed.decDeg, 1e-8)
        assertEquals(97.785, parsed.fovWidthDeg!!, 0.001)
        assertEquals(fov, parsed.fovHeightDeg!!, 0.001)
        assertEquals(550.04, parsed.arcsecPerPixel!!, 0.001)
        val wcs = requireNotNull(SolvedImageWcs.parse(FitsHeaderReader.read(parsed.source), hints.width, hints.height))
        val center = wcs.centeredFootprint().center
        assertEquals(3.79, center.raDeg / 15, 1e-8)
        assertEquals(24.1, center.decDeg, 1e-8)

        // The catalog positions must land on bright pixels in the written plane. This catches
        // row reversal, transposition and incorrect scale even if the mock reports success.
        val catalog = PhoneBrightStarCatalog.fromCsvLines(File("src/main/assets", PhoneBrightStarCatalog.ASSET_PATH).readLines())
        RandomAccessFile(input, "r").use { reader ->
            val header = FitsHeaderParser.read(reader)
            assertEquals(16, header.intValue("BITPIX"))
            val offset = header.dataOffset
            for (name in listOf("Capella", "Rigel", "Aldebaran", "Algol")) {
                val star = catalog.stars.single { it.name == name }
                val point = requireNotNull(wcs.pixel(EquatorialCoordinates(star.raDeg, star.decDeg)))
                reader.seek(offset + 2L * (point.y.roundToInt() * hints.width + point.x.roundToInt()))
                assertTrue(name, reader.readShort() + 32768 > 70 * 257)
            }
        }
    }

    @Test fun previousM45SolutionCannotRescueAnEmptyFailedOrInvalidAttempt() {
        val old = createAstapOutputBase(temporary.root)
        File("$old.ini").writeText("PLTSOLVD=T")
        File("$old.wcs").writeText(m45Wcs)
        val current = createAstapOutputBase(temporary.root)
        val summary = File("$current.ini").apply { writeText("PLTSOLVD=T") }
        fun solve() = parseAstapSolution(0, astapOutputFiles(current), 640, 480)
        assertNull(solve())
        val sidecar = File("$current.wcs").apply { writeText(m45Wcs.replace("24.1", "NaN")) }
        assertNull(solve())
        sidecar.writeText(m45Wcs)
        summary.writeText("PLTSOLVD=F")
        assertNull(solve())
    }

    private val m45Wcs = """
        CTYPE1=RA---TAN
        CTYPE2=DEC--TAN
        CRPIX1=320.5
        CRPIX2=240.5
        CRVAL1=56.85
        CRVAL2=24.1
        CD1_1=0
        CD1_2=-0.15278875
        CD2_1=0.15278875
        CD2_2=0
    """.trimIndent()
}
