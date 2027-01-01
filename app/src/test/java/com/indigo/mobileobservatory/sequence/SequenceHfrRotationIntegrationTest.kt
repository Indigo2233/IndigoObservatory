package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.recording.FITSWriter
import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.catalog.attachChildren
import com.indigo.mobileobservatory.sequence.catalog.triggerRunner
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

    @Test fun mixedBinningPersistsEachSlotsBaselineAndOnlyFocusesBeforeItsOwnLight() = runBlocking {
        // Degrade just one filter at a time. One successful sweep resets all siblings.
        for (filter in listOf("L", "R", "G", "B")) exerciseMixedRotation(filter)
        exerciseMixedRotation("L", switchToFocusFilter = true)
        exerciseMixedRotation("L", switchToFocusFilter = true, verificationLight = true)
        exerciseMixedRotation("L", breakContinuity = true)
    }

    private suspend fun exerciseMixedRotation(
        degraded: String, switchToFocusFilter: Boolean = false, breakContinuity: Boolean = false,
        verificationLight: Boolean = false
    ) = withTimeout(30_000) {
        val filters = listOf("L", "R", "G", "B")
        val rows = filters.map {
            val bin = if (it == "L") 1 else 2
            SimpleExposureRow(it, 2.0, 120, 0, 1, bin, bin)
        }
        val target = SimpleSequenceTarget("Field", 1.5, 36.0, loopExposures = true, loopCount = 3)
        val root = SimpleSequenceDraft("Field", 1.5, 36.0, rows, targets = listOf(target)).toNinaSequence()
        val trigger = SequenceCatalog.create(HFR_TRIGGER).apply { putExpression(fields, "SampleSize", 1.0) }
        if (switchToFocusFilter) {
            fun switch(name: String) = SequenceCatalog.create("SwitchFilter").apply {
                fields["ComboBoxText"] = NinaValue.Text(name)
            }
            trigger.fields["TriggerRunner"] = NinaValue.Obj(triggerRunner(
                buildList {
                    add(switch("Ha"))
                    add(SequenceCatalog.create("RunAutofocus"))
                    if (verificationLight) add(SequenceCatalog.create("TakeExposure").apply {
                        fields["ImageType"] = NinaValue.Text("LIGHT")
                    })
                    add(switch(degraded))
                    if (!verificationLight) add(SequenceCatalog.create("MoveFocuserRelative").apply {
                        putExpression(fields, "RelativePosition", 7.0)
                    })
                }
            ))
        }
        attachChildren(root.find("DeepSkyObjectContainer").single(), "Triggers", listOf(trigger))
        var filter = "L"
        var bin = 1
        val taken = mutableListOf<String>()
        val sweeps = mutableListOf<Pair<Int, String>>()
        val offsets = mutableListOf<Pair<String, Int>>()
        lateinit var runtime: SequenceRuntime
        val world = object : SequenceWorld {
            override fun filterName() = filter
            override fun hfrFilterKey() = "slot:$filter"
        }
        val hardware = object : SequenceHardware by VirtualSequenceHardware() {
            override fun opticalSignature() = "camera/roi/$bin"
            override fun opticalTrainSignature() = "same-camera"
            override fun focuserPosition() = 3200
            override suspend fun moveFocuser(position: Int) { offsets += filter to position }

            override suspend fun switchFilter(name: String, fallbackPosition: Int?) {
                // Simulate the wheel settling after the preceding measurement.
                runtime.frames.first { it.lastOrNull()?.measurement != "pending" }
                filter = name
            }

            override suspend fun takeExposure(
                seconds: Double, gain: Int, offset: Int, destDir: File, binning: Int, imageType: String
            ): SessionFrame {
                val prior = if (breakContinuity && taken.size == 5) "replaced-camera" else opticalSignature()
                val changed = bin != binning
                bin = binning
                val bad = taken.size in 4..7 && filter == degraded
                taken += filter
                val file = writeSequenceFits(destDir, "mixed") {
                    FITSWriter().write(it, nineStars(if (bad) 3.1 else 2.0), 2f, 120f,
                        imageType = imageType, filterName = filter, binning = binning)
                }
                return SessionFrame(file.name, filter, seconds, null, filterKnown = true,
                    opticalSignature = opticalSignature(), hfrFilterKey = world.hfrFilterKey(),
                    acquisition = FrameAcquisition(bin = binning), hfrLayoutBeforeBinChange = prior.takeIf { changed })
            }

            override suspend fun autofocus(destDir: File): AutofocusRun {
                val decision = checkNotNull(currentCoroutineContext()[SequenceTriggerTarget]?.hfrDecision)
                assertEquals(degraded, decision.frame.filter)
                assertEquals(opticalSignature(), decision.dispatchSignature)
                assertEquals(runtime.frames.value.last().frameId, decision.precedingFrameId)
                assertEquals(world.hfrFilterKey(), decision.filterName)
                sweeps += taken.size to filter
                return AutofocusRun(1L, null, filter, 3200, 2.0, emptyList())
            }
        }
        runtime = SequenceRuntime(temporary.newFolder(), temporary.newFolder(), this, hardware, world)
        runtime.importUnsavedDocument(root.toJson())
        runtime.start()
        val done = runtime.state.first { it.phase != SequencePhase.Running }
        assertEquals(done.message, SequencePhase.Completed, done.phase)
        val expectedFrames = (filters + filters + filters).toMutableList()
        if (verificationLight) expectedFrames.add(8 + filters.indexOf(degraded), "Ha")
        assertEquals(expectedFrames, taken)
        assertTrue(runtime.frames.value.all { it.measurement == "valid" && !it.decisionMissed })
        val expected = (8 + filters.indexOf(degraded)) to if (switchToFocusFilter) "Ha" else degraded
        assertEquals(if (breakContinuity) emptyList() else listOf(expected), sweeps)
        assertEquals(if (switchToFocusFilter && !verificationLight) listOf(degraded to 3207) else emptyList(), offsets)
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
