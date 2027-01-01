package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.camera.CameraCfaLayout
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.remote.RemoteCommand
import com.indigo.mobileobservatory.remote.RemoteCommandCodec
import com.indigo.mobileobservatory.remote.RemoteCommandException
import com.indigo.mobileobservatory.stacking.PixelTraits
import com.indigo.mobileobservatory.stacking.SampleAlignment
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FocusFieldSurveyTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun matchingIsCapturedBeforeTheExposureAndNeverGuessedFromACurrentCamera() {
        val scan = FocusFieldSurvey("private", "L", 1, opticalKey = "optics", filterKey = "1:L")
        assertNull(scan.link())
        scan.completed = true
        val link = requireNotNull(scan.link())
        assertEquals(scan.id, link.id)
        assertTrue(link.matches("optics", "1:L"))
        assertFalse(link.matches("optics", "2:L"))
        assertFalse(link.matches("changed", "1:L"))
        assertFalse(link.matches(null, "1:L"))
        scan.interruption = "cancelled"
        assertNull(scan.link())
        val simulated = FocusFieldSurvey("private", null, 1, simulated = true, opticalKey = "optics")
        simulated.completed = true
        assertNull(simulated.link())

        val history = FocusFieldHistory(kotlinx.coroutines.Dispatchers.Unconfined) { files.root }
        val photo = files.newFile("one.fits").apply { writeText("first") }
        val revision = requireNotNull(photo.starRevision())
        history.attach(photo, scan.id)
        assertEquals(scan.id, history.linkedScan(photo, revision))
        assertNull(history.linkedScan(files.newFile("another.fits"), revision))
        photo.appendText("replaced")
        assertNull(history.linkedScan(photo, requireNotNull(photo.starRevision())))
    }

    /** Five independent star groups in a real little-endian 12-bit camera payload. */
    private fun snapshot(position: Int): CameraCfaLayout.Snapshot {
        val n = 768
        val buffer = ByteBuffer.allocate(2 * n * n).order(ByteOrder.LITTLE_ENDIAN)
        repeat(n * n) { buffer.putShort(180) }
        for (cell in listOf(0, 2, 4, 6, 8)) {
            val col = cell % 3
            val row = cell / 3
            val optimum = 1_000 + 20 * (col - 1) - 10 * (row - 1) + if (cell == 4) 0 else 12
            val sigma = 2.2 * hypot(1.0, (position - optimum) / 135.0)
            for (x in listOf(80, 176)) for (y in listOf(80, 176)) {
                for (dy in -20..20) for (dx in -20..20) {
                    val index = (row * 256 + y + dy) * n + col * 256 + x + dx
                    val v = 180 + (2_700.0 * exp(-(dx * dx + dy * dy) / (2 * sigma * sigma))).roundToInt()
                    buffer.putShort(2 * index, v.toShort())
                }
            }
        }
        return CameraCfaLayout.Snapshot(
            FrameData(buffer.array(), n, n, PixelFormat.BAYER_RG12, position.toLong(), 0L),
            PixelTraits(alignment = SampleAlignment.RIGHT, validBits = 12)
        )
    }

    private suspend fun sweep(filter: String = "L"): FocusFieldSurvey {
        val scan = FocusFieldSurvey("scope-$filter", filter, 1, fieldCoverage = JSONObject()
            .put("x", 0).put("y", 0).put("cropX", 0).put("cropY", 0).put("scale", 2)
            .put("width", 768).put("height", 768).put("outputWidth", 768).put("outputHeight", 768)
            .put("sensorWidth", 1536).put("sensorHeight", 1536))
        scan.sample(snapshot(1000), 1000, true, true) // baseline must not become a sample
        scan.sampling = true
        for (p in 1_200 downTo 800 step 50) {
            scan.moved(p + 50, p)
            val frame = snapshot(p)
            val before = frame.frame.data.contentHashCode()
            scan.sample(frame, p, stable = true, sameSetup = true)
            assertEquals(before, frame.frame.data.contentHashCode())
        }
        scan.completed = true
        return scan
    }

    @Test fun capturesOnlyTheExistingSweepAndComparesLikeForLike() = runBlocking {
        val history = FocusFieldHistory(kotlinx.coroutines.Dispatchers.Unconfined) { files.root }
        assertFalse(history.recording)
        history.setRecording(true)
        assertTrue(history.recording)
        val scan = sweep()
        history.publish(scan)
        val report = JSONObject(requireNotNull(history.report(scan.id)))
        assertEquals(report.toString(), "valid", report.getString("status"))
        assertEquals(9, report.getInt("sampleCount"))
        val plane = report.getJSONObject("plane")
        assertEquals(40.0, plane.getDouble("leftRight"), 3.0)
        assertEquals(-20.0, plane.getDouble("topBottom"), 3.0)
        assertEquals(12.0, plane.getDouble("cornerCenter"), 3.0)
        val repeated = sweep()
        history.publish(repeated)
        val remote = history.response(mapOf("action" to "focusReport", "id" to repeated.id))
        assertFalse(remote.has("signature"))
        assertEquals("consistent", remote.getJSONObject("repeatability").getString("status"))
        val different = sweep("Ha")
        history.publish(different)
        val other = JSONObject(requireNotNull(history.report(different.id)))
        assertEquals("unavailable", other.getJSONObject("repeatability").getString("status"))
        assertNull(history.report("../" + repeated.id))
        assertFalse(FocusFieldHistory { files.root }.recording)
        assertEquals(3, history.response(mapOf("action" to "focusList")).getJSONArray("scans").length())
        assertTrue(files.root.listFiles()!!.all { it.extension == "json" && it.length() < 64_000 })
    }

    @Test fun limitsUnverifiedPositionsAndChangedSetupCannotInventACurve() = runBlocking {
        val scan = FocusFieldSurvey("scope", "L", 1)
        scan.sampling = true
        val frame = snapshot(1000)
        scan.moved(990, 1000)
        scan.sample(frame, 1000, true, true) // outward, preload not possible
        assertEquals("non_monotonic", scan.report(JSONArray()).getJSONArray("regions")
            .getJSONObject(0).getJSONArray("omitted").getJSONObject(0).getString("reason"))
        scan.moved(1050, 1000)
        scan.sample(frame, 999, true, true)
        scan.sample(frame, 1000, false, true)
        scan.sample(frame.copy(traits = null), 1000, true, true)
        scan.sample(frame, 1000, true, false)
        scan.completed = true
        val report = scan.report(JSONArray())
        assertEquals(0, report.getInt("sampleCount"))
        assertTrue(report.isNull("plane"))
        assertEquals("setup_changed", report.getString("interruption"))
    }

    @Test fun stoppingMidSweepKeepsTheMeasuredPointsButDoesNotLinkLaterPhotos() = runBlocking {
        val history = FocusFieldHistory(kotlinx.coroutines.Dispatchers.Unconfined) { files.root }
        val scan = FocusFieldSurvey("scope-L", "L", 1, opticalKey = "scope", filterKey = "slot-L")
        scan.sampling = true
        for (p in 1_100 downTo 1_000 step 50) {
            scan.moved(p + 50, p)
            scan.sample(snapshot(p), p, stable = true, sameSetup = true)
        }
        scan.interruption = "cancelled"
        history.publish(scan)
        val report = JSONObject(requireNotNull(history.report(scan.id)))
        assertEquals("cancelled", report.getString("interruption"))
        assertEquals(3, report.getInt("sampleCount"))
        val regions = report.getJSONArray("regions")
        assertEquals(5, regions.length())
        repeat(regions.length()) { index ->
            assertEquals(3, regions.getJSONObject(index).getJSONArray("samples").length())
        }
        assertFalse(report.getBoolean("validated"))
        assertTrue(report.isNull("plane"))
        assertNull(scan.link())
    }

    @Test fun interruptedAndSimulatedReportsStayBoundedAndCannotBeBaselines() = runBlocking {
        val history = FocusFieldHistory(kotlinx.coroutines.Dispatchers.Unconfined) { files.root }
        val interrupted = sweep().apply { completed = false; interruption = "cancelled" }
        history.publish(interrupted)
        val report = JSONObject(requireNotNull(history.report(interrupted.id)))
        assertFalse(report.getBoolean("validated"))
        assertTrue(report.isNull("plane"))
        assertEquals("cancelled", history.scans().single().reason)
        repeat(14) { history.publish(FocusFieldSurvey("scope", "R", 1, simulated = true)) }
        assertEquals(12, history.scans().size)
        assertTrue(history.scans().all { it.reason == "simulated" })
        assertEquals(12, files.root.listFiles()!!.size)
    }

    @Test fun optionalSamplingStopsAfterTwoTimeoutsOrTheCumulativeBudget() {
        val repeated = FieldSampleBudget()
        assertEquals(120L, repeated.timeoutMs)
        repeated.record(121_000_000, true)
        assertFalse(repeated.exhausted)
        repeated.record(12_000_000, false)
        repeated.record(130_000_000, true)
        assertTrue(repeated.exhausted)
        val slow = FieldSampleBudget()
        repeat(14) { slow.record(102_000_000, false) }
        assertEquals(72L, slow.timeoutMs)
        slow.record(72_000_000, false)
        assertTrue(slow.exhausted)
    }

    @Test fun oldControllersNeverArmAnOptionalScan() {
        val af = RemoteCommand.StartAutofocus(2.0, 50, 4, 1)
        val encoded = RemoteCommandCodec.encode(af)
        assertFalse(encoded.has("recordField"))
        assertEquals(af, RemoteCommandCodec.parse(encoded.toString()))
        val armed = af.copy(recordField = true)
        assertEquals(armed, RemoteCommandCodec.parse(RemoteCommandCodec.encode(armed).toString()))
        for (ambiguous in listOf(1, "true", JSONObject.NULL)) {
            assertThrows(RemoteCommandException::class.java) {
                RemoteCommandCodec.parse(encoded.put("recordField", ambiguous).toString())
            }
        }
    }
}
