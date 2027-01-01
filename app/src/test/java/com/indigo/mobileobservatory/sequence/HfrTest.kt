package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.quality.StarQualityReader
import com.indigo.mobileobservatory.quality.starRevision
import com.indigo.mobileobservatory.recording.FITSWriter
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Exercise the production FITS writer, reader, JNI contract and ledger together. */
class HfrTest {
    @get:Rule val sandbox = TemporaryFolder()

    private suspend fun read(file: File) =
        StarQualityReader.measure(file, requireNotNull(file.starRevision()), details = true)

    @Test fun measurementActionsRequireAHeaderAcceptedByTheNativeReader() {
        val file = sandbox.newFile("header.fits")
        writeStarFixture(file, 16)
        val base = requireNotNull(StarQualityReader.header(file))
        fun request(vararg entries: Pair<String, String>, offset: Long = base.dataOffset) =
            StarQualityReader.fitsRequest(file, base.copy(cards = base.cards + entries, dataOffset = offset))
        for (card in listOf("IMAGETYP" to " Simulation ", "BSCALE" to "0", "BSCALE" to "-1",
            "BSCALE" to "1D302", "NAXIS1" to "3", "NAXIS2" to "65537", "XBAYROFF" to "bad")) {
            assertNull(card.first, request(card))
        }
        assertNull(request(offset = 0L))
        assertNull(request(offset = 2879L))
        assertNull(request("VALIDBIT" to "12", "BZERO" to "1000"))
        assertNotNull(request("VALIDBIT" to "12", "BZERO" to "0"))
        assertNotNull(request("VALIDBIT" to "12", "BSCALE" to "2", "BZERO" to "65536"))
        val signed = requireNotNull(request("BAYERPAT" to "RGGB", "XBAYROFF" to "-1", "YBAYROFF" to "-2"))
        assertEquals(1, signed.getInt("xPhase"))
        assertEquals(0, signed.getInt("yPhase"))
    }

    @Test fun oddDimensionsAndUnsignedFitsKeepNativePixelScale() = runBlocking {
        for (bits in listOf(8, 16)) {
            val file = sandbox.newFile("$bits.fits")
            writeStarFixture(file, bits)
            val result = read(file)
            val expected = 2.5 * sqrt(2 * ln(2.0))
            assertEquals("valid", result.getString("status"))
            assertEquals(9, result.getInt("validStars"))
            assertEquals(9, result.getInt("coverage"))
            assertEquals(expected, result.getDouble("hfr"), 0.1)
            assertEquals(2 * expected, result.getDouble("fwhm"), 0.2)
            assertEquals(9, result.getJSONArray("regions").length())
            RandomAccessFile(file, "rw").use { it.setLength(2_880L + 321L * 314 * bits / 8) }
            assertNull(StarQualityReader.fitsRequest(file))
        }
    }

    @Test fun unverifiedScienceLayoutKeepsTheFileButCannotSeedAnAutofocusBaseline() = runBlocking {
        val file = sandbox.newFile("unverified.fits")
        val frame = FrameData(ByteArray(128 * 128), 128, 128, PixelFormat.MONO8, 1, 0)
        val unknown = com.indigo.mobileobservatory.camera.CameraCfaLayout.ownedSnapshot(frame, null)
        assertTrue(!unknown.verifiedSamples)
        FITSWriter().write(file, frame, 2f, 120f, verifiedSamples = unknown.verifiedSamples)
        assertTrue(file.length() > frame.data.size)
        assertNull(StarQualityReader.fitsRequest(file))
        assertEquals("unmeasurable", read(file).getString("status"))
        val row = SessionFrame(file.name, null, 2.0, null, measurement = "unsupported")
            .indexed(sandbox.root, "light", "M31", "LIGHT", 1, 0)
        assertTrue(row.available)
        assertEquals("unsupported", row.measurement)
        assertNull(row.hfr)
    }

    @Test fun singleGaussianHasAnIndividualRadiusButNoFieldValue() = runBlocking {
        val file = sandbox.newFile("single.fits")
        writeStarFixture(file, stars = 1)
        val result = read(file)
        assertTrue(result.isNull("hfr"))
        assertEquals(1, result.getInt("validStars"))
        val star = result.getJSONArray("stars").getJSONObject(0)
        assertEquals(2.5 * sqrt(2 * ln(2.0)), star.getDouble("hfr"), 0.1)
        assertEquals(160.0, star.getDouble("x"), 0.1)
        assertEquals(157.0, star.getDouble("y"), 0.1)
    }

    @Test fun blankFrameNeverBecomesAZeroRadiusOrBaseline() = runBlocking {
        for (bits in listOf(8, 16)) {
            val file = sandbox.newFile("blank-$bits.fits")
            writeStarFixture(file, bits, stars = 0)
            val result = read(file)
            assertEquals("few_stars", result.getString("status"))
            assertTrue(result.isNull("hfr"))
            assertTrue(result.isNull("fwhm"))
            assertEquals(0, result.getInt("validStars"))
            val pending = SessionFrame(file.name, null, 30.0, null, filterKnown = true)
                .indexed(sandbox.root, "light", "M42", "LIGHT", 1, 0)
            assertNull(pending.trendGroup)
            val row = StarQualityReader.measureFrame(file, pending)
            assertEquals("few", row.measurement)
            assertNull(row.hfr)
            assertFalse(row.historyJson().has("trendGroup"))
        }
        val empty = sandbox.newFile("empty.fits")
        assertNull(StarQualityReader.fitsRequest(empty))
        assertNull(empty.starRevision())
        val row = SessionFrame(empty.name, null, 30.0, null)
            .indexed(sandbox.root, "light", "M42", "LIGHT", 1, 0)
        assertFalse(row.available)
        assertEquals("unmeasured", row.measurement)
        empty.writeText("SIMPLE  =                    T")
        assertNull(StarQualityReader.fitsRequest(empty))
    }

    @Test fun captureCommitThenMeasureKeepsDistinctExposureIdsAndAStableTerminalState() = runBlocking {
        val sessions = sandbox.newFolder("sessions")
        val world = VirtualSequenceHardware()
        var captured = 0
        val camera = object : SequenceHardware by world {
            override suspend fun takeExposure(seconds: Double, gain: Int, offset: Int, destDir: File,
                                              binning: Int, imageType: String): SessionFrame {
                val file = writeSequenceFits(destDir, "field-" + ++captured) { writeStarFixture(it) }
                return SessionFrame(file.name, "L", seconds, null, filterKnown = true)
            }
        }
        val runtime = SequenceRuntime(sandbox.newFolder("plans"), sessions, this, camera, world)
        runtime.updateDraft(SimpleSequenceDraft(title = "Field", raHours = 1.0, decDegrees = 36.0, rows = listOf(SimpleExposureRow("L", 2.0, 120, 0, 3))))
        runtime.start()
        val final = withTimeout(20_000) { runtime.state.first { it.phase != SequencePhase.Running } }
        assertEquals(final.message, SequencePhase.Completed, final.phase)
        assertEquals(3, captured)
        val archive = requireNotNull(runtime.localArchive())
        val manifest = JSONObject(archive.directory.resolve("session.json").readText())
        val rows = manifest.getJSONArray("frames")
        assertEquals(3, rows.length())
        assertEquals("Completed", manifest.getString("phase"))
        assertEquals(3, archive.frames.map { it.frameId }.toSet().size)
        archive.frames.forEachIndexed { index, row ->
            val file = requireNotNull(archive.resolve(row.frameId))
            assertEquals("valid", row.measurement)
            assertEquals(9, row.starCount)
            assertEquals(9, row.quality!!.coverage)
            assertEquals(row, rows.getJSONObject(index).sessionFrame(file))
            assertFalse(row.historyJson().has("acquisition"))
            assertFalse(row.historyJson().has("opticalSignature"))
        }
        val one = archive.frames.first()
        val first = requireNotNull(archive.resolve(one.frameId))
        first.appendText("changed")
        assertNull(archive.resolve(one.frameId))
        assertFalse(rows.getJSONObject(0).sessionFrame(first).available)
        assertNull(archive.resolve("../${one.name}"))
        assertNull(sequenceMember(archive.directory, "../${one.name}"))
        assertEquals(3, archive.page(3).size)
        assertTrue(archive.page(Int.MAX_VALUE).isEmpty())
    }

    @Test fun duplicateLabelsNeverJoinDifferentFilterSlotsOrTargetsInLocalOrRemoteHistory() {
        val source = sandbox.newFile("raw.fits").also { writeStarFixture(it) }
        fun row(slot: String = "3:L", target: String = "same-name-1", bin: Int = 1, run: String = "run") =
            SessionFrame(source.name, "L", 30.0, null, opticalSignature = "private-optics",
                filterKnown = true, hfrFilterKey = slot)
                .indexed(sandbox.root, "light", "M31", "LIGHT", bin, 0, target, run)
        val first = row()
        val token = requireNotNull(first.trendGroup)
        assertEquals(token, row().trendGroup)
        assertEquals(token, first.historyJson().getString("trendGroup"))
        assertEquals(token, first.manifestJson().sessionFrame(source).trendGroup)
        assertNull(first.manifestJson().put("filterKnown", false).sessionFrame(source).trendGroup)
        assertNull(first.manifestJson().put("opticalSignature", JSONObject.NULL).sessionFrame(source).trendGroup)
        val scan = java.util.UUID.randomUUID().toString()
        val linked = first.copy(acquisition = requireNotNull(first.acquisition).copy(focusScan = scan))
        assertEquals(scan, linked.manifestJson().sessionFrame(source).acquisition?.focusScan)
        assertFalse(linked.historyJson().toString().contains(scan))
        assertNotEquals(token, row(slot = "4:L").trendGroup)
        assertNotEquals(token, row(target = "same-name-2").trendGroup)
        assertNotEquals(token, row(bin = 2).trendGroup)
        assertNotEquals(token, row(run = "another-run").trendGroup)
        val wire = first.historyJson().toString()
        for (sensitive in listOf("3:L", "private-optics", "same-name-1", "hfrFilterKey", "targetId")) {
            assertFalse(wire.contains(sensitive))
        }
        assertFalse(first.manifestJson().toString().contains("3:L"))
    }

    @Test fun missingAndLegacyRecordsKeepTheirIdentityButCannotPretendToBeCurrent() {
        val legacy = JSONObject("""{"name":"one.fits","filter":"L","hfr":2.5,"exposureSeconds":1.5,"instructionId":"a"}""")
            .sessionFrame(null)
        assertFalse(legacy.available)
        assertEquals("legacy", legacy.measurement)
        assertEquals(0, legacy.measurementVersion)
        assertEquals("a", legacy.instructionId)
        assertEquals(legacy.frameId, legacy.manifestJson().sessionFrame(null).frameId)
        assertEquals("cancelled", legacy.copy(measurement = "pending").manifestJson().sessionFrame(null).measurement)
    }
}

internal fun writeStarFixture(file: File, bits: Int = 16, stars: Int = 9, sigma: Double = 2.5) {
    val width = 321
    val height = 315
    val raw = ByteBuffer.allocate(width * height * (bits / 8)).order(ByteOrder.LITTLE_ENDIAN)
    repeat(height) { y ->
        repeat(width) { x ->
            val dx = x % 107 - 53
            val dy = y % 105 - 52
            val visible = stars == 9 || (stars == 1 && x / 107 == 1 && y / 105 == 1)
            val flux = if (visible) exp(-(dx * dx + dy * dy) / (2 * sigma * sigma)) else 0.0
            if (bits == 8) raw.put((14 + 215 * flux).roundToInt().toByte())
            else raw.putShort((1200 + 41_000 * flux).roundToInt().toShort())
        }
    }
    val format = if (bits == 8) PixelFormat.MONO8 else PixelFormat.MONO16
    val frame = FrameData(data = raw.array(), width = width, height = height, pixelFormat = format,
        frameId = 1L, timestamp = System.nanoTime())
    FITSWriter().write(file, frame, 2.0f, 120f, imageType = "LIGHT")
}
