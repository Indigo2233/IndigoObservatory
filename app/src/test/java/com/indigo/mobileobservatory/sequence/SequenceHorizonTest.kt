package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.horizon.HorizonDomainBridge
import com.indigo.mobileobservatory.horizon.HorizonPoint
import com.indigo.mobileobservatory.horizon.HorizonProfile
import com.indigo.mobileobservatory.horizon.HorizonSource
import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.catalog.attachChildren
import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SequenceHorizonTest {

    @Test
    fun aboveHorizonConditionUsesSiteHorizonAndOffsetStrictly() {
        val bareCondition = NinaNode(
            type = "NINA.Sequencer.Conditions.AboveHorizonCondition, NINA.Sequencer",
            id = "above-bare",
            fields = linkedMapOf()
        )
        val offsetCondition = NinaNode(
            type = "NINA.Sequencer.Conditions.AboveHorizonCondition, NINA.Sequencer",
            id = "above-offset",
            fields = linkedMapOf("AltitudeOffset" to NinaValue.Num(3.0, integral = false))
        )
        val dataOffsetCondition = NinaNode(
            type = "NINA.Sequencer.Conditions.AboveHorizonCondition, NINA.Sequencer",
            id = "above-data-offset",
            fields = linkedMapOf(
                "Data" to NinaValue.Obj(
                    NinaNode(
                        type = "NINA.Sequencer.Utility.WaitLoopData, NINA.Sequencer",
                        id = "above-data",
                        fields = linkedMapOf("Offset" to NinaValue.Num(4.5, integral = false))
                    )
                )
            )
        )

        assertEquals(0.0, aboveHorizonOffset(bareCondition), 1e-6)
        assertEquals(3.0, aboveHorizonOffset(offsetCondition), 1e-6)
        assertEquals(4.5, aboveHorizonOffset(dataOffsetCondition), 1e-6)

        // Strictly enforced even while target is rising when horizonAltitudeDeg is supplied.
        val blockedRising = SequenceSignals(
            altitudeDeg = 30.0,
            altitudeRising = true,
            azimuthDeg = 180.0,
            horizonAltitudeDeg = 32.0
        )
        assertFalse(limitAllows(bareCondition, blockedRising, startedAtMillis = 0L))
        assertFalse(limitAllows(offsetCondition, blockedRising, startedAtMillis = 0L))

        // Above bare horizon (34 >= 32) but still below horizon + 3 deg offset (34 < 35).
        val marginal = SequenceSignals(
            altitudeDeg = 34.0,
            altitudeRising = false,
            azimuthDeg = 180.0,
            horizonAltitudeDeg = 32.0
        )
        assertTrue(limitAllows(bareCondition, marginal, startedAtMillis = 0L))
        assertFalse(limitAllows(offsetCondition, marginal, startedAtMillis = 0L))

        val clearWithMargin = marginal.copy(altitudeDeg = 35.5)
        assertTrue(limitAllows(offsetCondition, clearWithMargin, startedAtMillis = 0L))

        // Legacy fallback when no horizon profile is active.
        val noHorizonRising = SequenceSignals(
            altitudeDeg = 10.0,
            altitudeRising = true,
            azimuthDeg = 180.0,
            horizonAltitudeDeg = null
        )
        assertTrue(limitAllows(bareCondition, noHorizonRising, startedAtMillis = 0L))

        // AltitudeCondition continues to ignore site horizonAltitudeDeg.
        val fixedAltitude = NinaNode(
            type = "NINA.Sequencer.Conditions.AltitudeCondition, NINA.Sequencer",
            id = "fixed-alt",
            fields = linkedMapOf("AltitudeOffset" to NinaValue.Num(20.0, integral = false))
        )
        val highWall = SequenceSignals(
            altitudeDeg = 25.0,
            altitudeRising = false,
            azimuthDeg = 180.0,
            horizonAltitudeDeg = 40.0
        )
        assertTrue(limitAllows(fixedAltitude, highWall, startedAtMillis = 0L))
    }

    @Test
    fun engineSkipsObstructedTargetAndStopsWhenTargetDropsBehindSiteHorizon() = runTest {
        val profile = southWallProfile()
        val blockedTarget = SimpleSequenceTarget("SouthBlocked", raHours = 2.0, decDegrees = -10.0)
        val clearTarget = SimpleSequenceTarget("NorthClear", raHours = 10.0, decDegrees = 55.0)
        val root = SimpleSequenceDraft(
            title = "Horizon Multi-Target",
            raHours = blockedTarget.raHours,
            decDegrees = blockedTarget.decDegrees,
            rows = listOf(SimpleExposureRow(null, 15.0, 0, 0, count = 2)),
            targets = listOf(blockedTarget, clearTarget),
            respectSiteHorizon = true
        ).toNinaSequence()

        val world = FakeHorizonWorld(
            profile = profile,
            altitudeByTarget = { target ->
                if (target != null && kotlin.math.abs(target.first - blockedTarget.raHours) < 0.01) 25.0 else 30.0
            },
            azimuthByTarget = { target ->
                if (target != null && kotlin.math.abs(target.first - blockedTarget.raHours) < 0.01) 180.0 else 0.0
            }
        )
        val port = FakeExposurePort()
        val engine = SequenceEngine(port, world = world)

        val state = engine.run(root)

        assertEquals(SequencePhase.Completed, state.phase)
        // SouthBlocked is at 25° behind a 45° south wall; NorthClear is at 30° over a 5° north horizon.
        assertEquals(listOf(15.0, 15.0), port.exposures)

        // Now verify mid-container exit when a target drops behind the site horizon after frame 1.
        var currentAltitude = 50.0
        val singleRoot = SimpleSequenceDraft(
            title = "SouthSetting",
            raHours = 2.0,
            decDegrees = -10.0,
            rows = listOf(SimpleExposureRow(null, 20.0, 0, 0, count = 3)),
            respectSiteHorizon = true
        ).toNinaSequence()
        val settingWorld = FakeHorizonWorld(
            profile = profile,
            altitudeByTarget = { currentAltitude },
            azimuthByTarget = { 180.0 }
        )
        val settingPort = FakeExposurePort { count ->
            if (count == 1) currentAltitude = 35.0 // drops below 45° south wall
        }
        val settingState = SequenceEngine(settingPort, world = settingWorld).run(singleRoot)

        assertEquals(SequencePhase.Completed, settingState.phase)
        assertEquals(listOf(20.0), settingPort.exposures)
    }

    @Test
    fun nestedWaitSurvivesMonitoringAndOnlyThenAdmitsTheExposure() = runTest {
        val port = WaitingPort()
        val nested = group("SequentialContainer", group("SequentialContainer", port.wait), port.exposure)
        val engine = SequenceEngine(port, world = port)
        val job = launch { engine.run(guardedSequence(nested)) }
        testScheduler.advanceTimeBy(1_500)
        assertEquals(listOf("WaitUntilAboveHorizon"), port.calls)
        assertTrue(job.isActive)
        port.altitude = 50.0
        job.join()
        assertEquals(listOf("WaitUntilAboveHorizon", "TakeExposure"), port.calls)
        assertEquals(1, engine.state.framesDone)
    }

    @Test
    fun mixedParallelGroupDefersAnEarlierSiblingAndRechecksTheHorizonAfterWaiting() = runTest {
        for (clearsHorizon in listOf(false, true)) {
            val port = WaitingPort()
            val parallel = group("ParallelContainer", port.exposure, group("SequentialContainer", port.wait))
            val engine = SequenceEngine(port, world = port)
            val job = launch { engine.run(guardedSequence(parallel)) }
            testScheduler.advanceTimeBy(1_500)
            assertTrue(job.isActive)
            assertEquals(listOf("WaitUntilAboveHorizon"), port.calls)
            // A shorter wait offset or a user skip may leave the parent condition false.
            if (clearsHorizon) port.altitude = 50.0 else engine.control.requestSkip()
            job.join()
            assertEquals(SequencePhase.Completed, engine.state.phase)
            assertEquals(if (clearsHorizon) 1 else 0, engine.state.framesDone)
            assertEquals(if (clearsHorizon) "FINISHED" else "SKIPPED", engine.state.nodeStatus[port.exposure.id])
        }
    }

    @Test
    fun clearHorizonPreservesConcurrentDispatchInParallelGroup() = runTest {
        val port = WaitingPort().apply { altitude = 50.0 }
        val parallel = group("ParallelContainer", port.wait, port.exposure)
        val engine = SequenceEngine(port, world = port)
        val job = launch { engine.run(guardedSequence(parallel)) }
        testScheduler.runCurrent()
        assertTrue(job.isActive)
        assertEquals(setOf("WaitUntilAboveHorizon", "TakeExposure"), port.calls.toSet())
        job.join()
        assertEquals(1, engine.state.framesDone)
    }

    @Test
    fun parallelWaitCannotBypassAnIndependentDeadline() = runTest {
        val port = WaitingPort { testScheduler.currentTime }
        val parallel = group("ParallelContainer", port.wait, port.exposure)
        val deadline = NinaNode("Conditions.TimeSpanCondition", "deadline", linkedMapOf(
            "Seconds" to NinaValue.Num(1.0, true)
        ))
        attachChildren(parallel, "Conditions", listOf(deadline))
        val state = SequenceEngine(port, world = port).run(guardedSequence(parallel))
        assertEquals(listOf("WaitUntilAboveHorizon"), port.calls)
        assertEquals("SKIPPED", state.nodeStatus[port.wait.id])
        assertEquals(1_000L, testScheduler.currentTime)
        assertEquals(0, state.framesDone)
    }

    @Test
    fun laterOrDisabledWaitDoesNotOpenTheHorizonGate() = runTest {
        for (disabled in listOf(false, true)) {
            val port = WaitingPort()
            if (disabled) port.wait.fields["Status"] = NinaValue.Num(SEQUENCE_STATUS_DISABLED.toDouble(), true)
            val branch = group(if (disabled) "ParallelContainer" else "SequentialContainer", port.exposure, port.wait)
            val state = SequenceEngine(port, world = port).run(guardedSequence(branch))
            assertTrue(port.calls.isEmpty())
            assertEquals("SKIPPED", state.nodeStatus[branch.id])
        }
    }

    private class WaitingPort(private val clock: () -> Long = { 0L }) : SequenceWorld, SequenceDevicePort {
        val wait = SequenceCatalog.create("WaitUntilAboveHorizon")
        val exposure = SequenceCatalog.create("TakeExposure")
        val calls = mutableListOf<String>()
        var altitude = 40.0
        override fun nowMillis() = clock()
        override fun altitudeDeg() = altitude
        override fun azimuthDeg() = 180.0
        override fun horizonAltitudeDeg(azimuthDeg: Double) = 45.0
        override suspend fun execute(instruction: NinaNode, className: String) {
            calls += className
            if (instruction === wait) delay(2_000)
        }
    }

    private fun group(type: String, vararg items: NinaNode) = SequenceCatalog.create(type).also {
        attachChildren(it, "Items", items.toList())
    }

    private fun guardedSequence(item: NinaNode): NinaNode {
        val root = emptyAdvancedSequence("Horizon")
        val outer = group("SequentialContainer", item)
        val once = NinaNode("Conditions.LoopCondition", "once", linkedMapOf("Iterations" to NinaValue.Num(1.0, true)))
        attachChildren(outer, "Conditions", listOf(once, SequenceCatalog.create("AboveHorizonCondition")))
        attachChildren(root.childItems().first(), "Items", listOf(outer))
        return root
    }

    @Test
    fun runtimeWaitUntilAboveHorizonWaitsUntilTargetClearsSiteHorizonAndOffset() = runTest {
        val tempRoot = Files.createTempDirectory("seq-horizon-runtime-test").toFile()
        try {
            val profile = southWallProfile() // 45° wall at Az 180°
            var altitude = 40.0
            val world = object : SequenceWorld {
                override fun nowMillis(): Long = testScheduler.currentTime
                override fun altitudeDeg(target: Pair<Double, Double>?): Double = altitude
                override fun azimuthDeg(target: Pair<Double, Double>?): Double = 180.0
                override fun horizonAltitudeDeg(azimuthDeg: Double): Double =
                    HorizonDomainBridge.horizonAltitudeAt(profile.points, azimuthDeg)
            }
            val runtime = SequenceRuntime(
                templatesDir = File(tempRoot, "templates"),
                sessionsDir = File(tempRoot, "sessions"),
                scope = this,
                hardware = StubSequenceHardware(),
                world = world
            )
            val waitInstruction = NinaNode(
                type = "NINA.Sequencer.SequenceItem.Utility.WaitUntilAboveHorizon, NINA.Sequencer",
                id = "wait-horizon-1",
                fields = linkedMapOf(
                    "AltitudeOffset" to NinaValue.Num(2.0, integral = false),
                    "RAHours" to NinaValue.Num(2.0, integral = false),
                    "DecDegrees" to NinaValue.Num(-10.0, integral = false)
                )
            )

            var completed = false
            val waitJob = launch {
                runtime.execute(waitInstruction, "WaitUntilAboveHorizon")
                completed = true
            }

            // 40° < 45° + 2° -> still waiting.
            testScheduler.advanceTimeBy(2_500)
            testScheduler.runCurrent()
            assertFalse(completed)
            assertTrue(waitJob.isActive)

            // 46° is above raw horizon (45°) but still below 45° + 2° offset -> still waiting.
            altitude = 46.0
            testScheduler.advanceTimeBy(2_500)
            testScheduler.runCurrent()
            assertFalse(completed)
            assertTrue(waitJob.isActive)

            // 47.5° >= 47° -> unblocks immediately on next poll tick.
            altitude = 47.5
            testScheduler.advanceTimeBy(1_500)
            testScheduler.runCurrent()
            waitJob.join()
            assertTrue(completed)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun simpleSequenceDraftRoundTripsRespectSiteHorizonThroughNinaJson() {
        val withHorizon = SimpleSequenceDraft(
            title = "M42 Horizon Guard",
            raHours = 5.588,
            decDegrees = -5.391,
            rows = listOf(SimpleExposureRow("L", 60.0, 100, 10, count = 12)),
            ditherEvery = 3,
            altitudeEndDeg = 20.0,
            endStopTracking = true,
            respectSiteHorizon = true
        )

        val serialized = withHorizon.toNinaSequence()
        val aboveConditions = serialized.findByClassName("AboveHorizonCondition")
        val altitudeConditions = serialized.findByClassName("AltitudeCondition")
        assertEquals(1, aboveConditions.size)
        assertEquals(1, altitudeConditions.size)
        assertEquals(12, serialized.plannedFrames())

        val reparsed = parseNinaSequence(serialized.toJson())
        val restored = SimpleSequenceDraft.fromNina(reparsed)
        assertNotNull(restored)
        assertEquals("M42 Horizon Guard", restored!!.title)
        assertEquals(5.588, restored.raHours, 1e-4)
        assertEquals(-5.391, restored.decDegrees, 1e-4)
        assertTrue(restored.respectSiteHorizon)
        assertEquals(20.0, restored.altitudeEndDeg!!, 1e-4)
        assertEquals(3, restored.ditherEvery)
        assertTrue(restored.endStopTracking)
        assertEquals(1, restored.rows.size)
        assertEquals("L", restored.rows.single().filterName)
        assertEquals(12, restored.rows.single().count)
        assertEquals(60.0, restored.rows.single().exposureSeconds, 1e-6)

        val withoutHorizon = withHorizon.copy(respectSiteHorizon = false, altitudeEndDeg = null)
        val plainNode = withoutHorizon.toNinaSequence()
        assertTrue(plainNode.findByClassName("AboveHorizonCondition").isEmpty())
        val restoredPlain = SimpleSequenceDraft.fromNina(parseNinaSequence(plainNode.toJson()))
        assertNotNull(restoredPlain)
        assertFalse(restoredPlain!!.respectSiteHorizon)
        assertNull(restoredPlain.altitudeEndDeg)
    }

    @Test
    fun targetAltitudeCurvePopulatesAzimuthAndBatchSamplesHorizonProfile() {
        val profile = southWallProfile()
        val from = Instant.parse("2026-12-10T12:00:00Z")
        val until = Instant.parse("2026-12-10T16:00:00Z")

        val plainCurve = targetAltitudeCurve(
            raHours = 5.588,
            decDeg = -5.391,
            latitudeDeg = 32.0,
            longitudeDeg = 118.75,
            from = from,
            until = until,
            stepMinutes = 30,
            horizonProfile = null
        )
        assertEquals(9, plainCurve.size)
        plainCurve.forEach { sample ->
            assertNotNull(sample.azimuthDeg)
            assertTrue(sample.azimuthDeg!! in 0.0..360.0)
            assertNull(sample.horizonAltitudeDeg)
        }

        val horizonCurve = targetAltitudeCurve(
            raHours = 5.588,
            decDeg = -5.391,
            latitudeDeg = 32.0,
            longitudeDeg = 118.75,
            from = from,
            until = until,
            stepMinutes = 30,
            horizonProfile = profile
        )
        assertEquals(plainCurve.size, horizonCurve.size)
        horizonCurve.forEachIndexed { index, sample ->
            assertEquals(plainCurve[index].altitudeDeg, sample.altitudeDeg, 1e-6)
            assertEquals(plainCurve[index].azimuthDeg!!, sample.azimuthDeg!!, 1e-6)
            assertNotNull(sample.horizonAltitudeDeg)
            val expectedHorizon = HorizonDomainBridge.horizonAltitudeAt(profile.points, sample.azimuthDeg!!)
            assertEquals(expectedHorizon, sample.horizonAltitudeDeg!!, 1e-4)
        }
    }

    private fun southWallProfile(): HorizonProfile = HorizonProfile(
        id = "south-wall",
        name = "South Balcony Wall",
        points = listOf(
            HorizonPoint(0.0, 5.0),
            HorizonPoint(90.0, 10.0),
            HorizonPoint(150.0, 10.0),
            HorizonPoint(160.0, 45.0),
            HorizonPoint(200.0, 45.0),
            HorizonPoint(210.0, 10.0),
            HorizonPoint(270.0, 10.0)
        ),
        source = HorizonSource.MANUAL,
        northCalibrated = true
    )

    private class FakeHorizonWorld(
        private val profile: HorizonProfile,
        private val altitudeByTarget: (Pair<Double, Double>?) -> Double?,
        private val azimuthByTarget: (Pair<Double, Double>?) -> Double?
    ) : SequenceWorld {
        override fun altitudeDeg(target: Pair<Double, Double>?): Double? = altitudeByTarget(target)
        override fun azimuthDeg(target: Pair<Double, Double>?): Double? = azimuthByTarget(target)
        override fun horizonAltitudeDeg(azimuthDeg: Double): Double =
            HorizonDomainBridge.horizonAltitudeAt(profile.points, azimuthDeg)
    }

    private class FakeExposurePort(
        private val afterExposure: (Int) -> Unit = {}
    ) : SequenceDevicePort {
        val exposures = mutableListOf<Double>()

        override suspend fun execute(instruction: NinaNode, className: String) {
            if (className == "TakeExposure") {
                val seconds = expressionNumber(instruction, "ExposureTime") ?: 0.0
                exposures += seconds
                afterExposure(exposures.size)
            }
        }
    }

    private class StubSequenceHardware : SequenceHardware {
        override suspend fun takeExposure(
            seconds: Double,
            gain: Int,
            offset: Int,
            destDir: File,
            binning: Int,
            imageType: String
        ): SessionFrame = SessionFrame("frame.fits", null, seconds, null)

        override suspend fun switchFilter(name: String) = Unit
        override suspend fun cool(targetC: Double, durationMinutes: Double) = Unit
        override suspend fun warm(durationMinutes: Double) = Unit
        override suspend fun slew(raHours: Double, decDeg: Double) = Unit
        override suspend fun center(raHours: Double, decDeg: Double) = Unit
        override suspend fun plateSolve(): Pair<Double, Double> = 0.0 to 0.0
        override suspend fun syncMount(raHours: Double, decDeg: Double) = Unit
        override suspend fun guide(enabled: Boolean, forceCalibration: Boolean) = Unit
        override suspend fun dither(radiusPx: Double) = Unit
        override suspend fun tracking(mode: Int) = Unit
        override suspend fun goHome() = Unit
        override suspend fun cover(open: Boolean) = Unit
        override suspend fun dewHeater(on: Boolean) = Unit
        override suspend fun usbLimit(value: Int) = Unit
        override suspend fun flatLight(on: Boolean) = Unit
        override suspend fun flatBrightness(value: Int) = Unit
        override suspend fun moveFocuser(position: Int) = Unit
        override suspend fun rotateTo(angleDeg: Double) = Unit
        override fun isRotatorConnected(): Boolean = false
        override suspend fun autofocus(destDir: File): AutofocusRun =
            AutofocusRun(0L, null, null, 0, 2.0, emptyList())

        override suspend fun waitUntil(epochMillis: Long) = Unit
        override fun guidingLocked(): Boolean = true
        override fun raHours(): Double? = null
        override fun decDeg(): Double? = null
    }

    private fun NinaNode.findByClassName(className: String): List<NinaNode> {
        val found = mutableListOf<NinaNode>()
        fun walk(node: NinaNode) {
            if (node.className == className) found += node
            node.fields.values.forEach { value ->
                when (value) {
                    is NinaValue.Obj -> walk(value.node)
                    is NinaValue.Collection -> value.values.filterIsInstance<NinaValue.Obj>().forEach { walk(it.node) }
                    else -> Unit
                }
            }
        }
        walk(this)
        return found
    }
}
