package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.recording.FITSWriter
import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.catalog.attachChildren
import java.io.File
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Real FITS writes and Rust measurements. Only the camera, wheel and motor are simulated. */
class SequenceHfrRotationIntegrationTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun rotatingLightsFocusOnceOnTheMatchingSlotAndCommitTheNewSegment() = runBlocking {
        withTimeout(30_000) {
            val sessions = temporary.newFolder("sessions")
            val events = mutableListOf<String>()
            val decisions = mutableListOf<SequenceHfrDecision>()
            var filter = "L"
            var captures = 0
            lateinit var runtime: SequenceRuntime

            // Gate the simulated wheel on publication, not elapsed time. This tests
            // ready results even on a slow debug host. Deadline misses are tested separately.
            suspend fun awaitMeasurement() {
                if (captures == 0) return
                runtime.frames.first { it.size == captures && it.last().measurement != "pending" }
            }

            val world = object : SequenceWorld {
                override fun filterName() = filter
                override fun hfrFilterKey() = "slot:$filter"
            }
            val hardware = object : SequenceHardware by VirtualSequenceHardware() {
                override fun opticalSignature() = "same-optical-path"

                override suspend fun switchFilter(name: String, fallbackPosition: Int?) {
                    awaitMeasurement()
                    filter = name
                }

                override suspend fun takeExposure(
                    seconds: Double, gain: Int, offset: Int, destDir: File, binning: Int, imageType: String
                ): SessionFrame {
                    val frame = nineStars(if (captures < 2) 2.0 else 3.1)
                    events += filter + (++captures)
                    val file = writeSequenceFits(destDir, "field") {
                        FITSWriter().write(it, frame, seconds.toFloat(), gain.toFloat(),
                            imageType = imageType, filterName = filter, binning = binning)
                    }
                    return SessionFrame(file.name, filter, seconds, hfr = null, filterKnown = true,
                        opticalSignature = opticalSignature(), hfrFilterKey = world.hfrFilterKey(),
                        acquisition = FrameAcquisition(bin = binning, width = frame.width, height = frame.height))
                }

                override suspend fun autofocus(destDir: File): AutofocusRun {
                    events += "AF-$filter"
                    decisions += checkNotNull(currentCoroutineContext()[SequenceTriggerTarget]?.hfrDecision)
                    return AutofocusRun(1L, null, filter, 3200, 2.0, emptyList())
                }
            }
            runtime = SequenceRuntime(temporary.newFolder("plans"), sessions, this, hardware, world) { run ->
                run()
                awaitMeasurement()
            }
            val rows = listOf("L", "R").map { SimpleExposureRow(it, 2.0, 120, 0, 1) }
            val target = SimpleSequenceTarget("Field", 1.5, 36.0, loopExposures = true, loopCount = 3)
            val root = SimpleSequenceDraft("Field", 1.5, 36.0, rows, targets = listOf(target)).toNinaSequence()
            attachChildren(root.find("DeepSkyObjectContainer").single(), "Triggers", List(2) {
                SequenceCatalog.create(HFR_TRIGGER).apply { putExpression(fields, "SampleSize", 1.0) }
            })
            runtime.importUnsavedDocument(root.toJson())
            runtime.start()
            val done = runtime.state.first { it.phase != SequencePhase.Running }
            assertEquals(done.message, SequencePhase.Completed, done.phase)
            val frames = runtime.frames.value
            assertEquals(listOf("L1", "R2", "L3", "R4", "AF-L", "L5", "R6"), events)
            assertTrue(frames.all { it.measurement == "valid" && !it.decisionMissed })
            assertTrue(checkNotNull(frames[2].hfr) > checkNotNull(frames[0].hfr) * 1.25)
            assertEquals(frames[2].frameId, decisions.single().frame.frameId)
            assertEquals(frames[3].frameId, decisions.single().precedingFrameId)
            assertEquals("slot:L", decisions.single().filterName)
            assertEquals(listOf(0, 0, 0, 0, 1, 1), frames.map { it.focusSegment })

            val directory = sessions.listFiles()!!.single()
            val manifest = JSONObject(directory.resolve("session.json").readText())
            assertEquals(1, manifest.getJSONArray("autofocus").length())
            val saved = manifest.getJSONArray("frames")
            assertEquals(6, saved.length())
            frames.forEachIndexed { index, frame ->
                val row = saved.getJSONObject(index)
                assertEquals(frame.frameId, row.getString("frameId"))
                assertEquals(frame.focusSegment, row.getInt("focusSegment"))
                assertEquals(checkNotNull(frame.hfr), row.getDouble("hfr"), 1e-8)
                assertFalse(row.has("hfrFilterKey"))
            }
        }
    }

    private fun nineStars(sigma: Double): FrameData {
        val data = ByteArray(321 * 315) { index ->
            val x = index % 321 % 107 - 53
            val y = index / 321 % 105 - 52
            (14 + 215 * exp(-(x * x + y * y) / (2 * sigma * sigma))).roundToInt().toByte()
        }
        return FrameData(data, 321, 315, PixelFormat.MONO8, 9, 10)
    }
}
