package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.sequence.catalog.validateSequenceNode
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SequenceHfrTriggerTest {
    @Test fun returnFromFocusRequiresTheOriginalDestinationAndOwnedIntermediateSlot() {
        val decision = SequenceHfrDecision(listOf(1), SessionFrame("first.fits", "Ha", 1.0, 2.0), "2:Ha")
        assertTrue(!decision.restoresFilter("Ha", 2, "2:Ha"))
        decision.switchedFilter("0:L", "wheel-1")
        assertEquals(2, decision.originalSlot)
        assertTrue(decision.matchesTrain("wheel-1"))
        assertTrue(!decision.matchesTrain("wheel-2"))
        assertTrue(!decision.matchesTrain(null))
        decision.committedFocus(1)
        assertTrue(decision.restoresFilter("ha", null, "0:L"))
        assertTrue(decision.restoresFilter("", 2, "0:L"))
        assertTrue(!decision.restoresFilter("OIII", 2, "0:L"))
        assertTrue(!decision.restoresFilter("Ha", null, "3:OIII"))
    }

    @Test fun coldMediaGuardReadsOnlyTheLatestManifestHeader() {
        val root = java.nio.file.Files.createTempDirectory("cold-sequence").toFile()
        try {
            val dir = root.resolve("target-123456789-abcd").apply { mkdir() }
            val file = dir.resolve("session.json")
            for (phase in listOf("Running", "Paused", "Interrupted", "Completed")) {
                file.writeText("""{"runId":"test","phase":"$phase","frames":[${" ".repeat(9000)}]}""")
                assertEquals(dir.takeUnless { phase == "Completed" }, recoverableSequenceDirectory(root))
            }
            file.writeText("{")
            assertEquals(dir, recoverableSequenceDirectory(root))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun noTriggerOrDisabledTriggerNeverReadsQualityOrRunsFocus() = runTest {
        val disabled = hfr().apply { fields["Status"] = NinaValue.Num(SEQUENCE_STATUS_DISABLED.toDouble(), true) }
        for (configured in listOf(emptyList(), listOf(disabled))) {
            val port = Replay(listOf(2.0, 4.0, 6.0))
            port.run(plan(lights(3), configured))
            assertEquals(emptyList<Int>(), port.reads)
            assertEquals(listOf("1", "2", "3"), port.events)
        }
    }

    @Test
    fun manualAndTriggeredFocusEachUseOnlyTheFirstSubsequentValidLightAsBaseline() = runTest {
        val port = Replay(listOf(1.0, 3.0, 2.0, 2.4, 3.0, 7.0))
        val steps = lights(2) + SequenceCatalog.create("RunAutofocus") + lights(4)
        port.run(plan(steps, listOf(hfr(), hfr())))
        assertEquals(listOf("1", "2", "AF", "3", "4", "AF", "5", "6"), port.events)
        assertEquals(listOf(null, 1), port.hfrSegments)
        // No read after the last frame or during the manual focus itself.
        assertEquals(listOf(1, 3, 4, 5), port.reads)
    }

    @Test
    fun firstEverLightIsAReferenceAndEarlierRunDoesNotLeak() = runTest {
        val port = Replay(listOf(2.0, 2.5, 5.0, 5.0))
        val root = plan(lights(2))
        val engine = SequenceEngine(port, world = port)
        repeat(2) { assertEquals(SequencePhase.Completed, engine.run(root).phase) }
        assertEquals(listOf("1", "2", "3", "4"), port.events)
        assertEquals(listOf(1, 3), port.reads)
    }

    @Test
    fun waitsAndCenterDoNotConsumeAReadingAndCalibrationDoesNotSupplyOne() = runTest {
        val steps = lights(2) + listOf(SequenceCatalog.create("WaitForTimeSpan"), SequenceCatalog.create("Center")) +
            lights(2) + light("DARK") + lights(1)
        val port = Replay(listOf(2.0, 2.4, 1.0, 9.0, 8.0, 4.0))
        port.run(plan(steps))
        assertEquals(listOf("1", "2", "WaitForTimeSpan", "Center", "AF", "3", "4", "5", "6"), port.events)
        assertEquals(listOf(1, 2, 3), port.reads)
    }

    @Test
    fun timeoutMissingMetadataDuplicateNotificationsAndSimulatedFramesCannotDriveFocus() = runTest {
        val port = Replay(List(12) { if (it == 0) 2.0 else 6.0 })
        port.adjust = { n, row ->
            when (n) {
                2 -> row.copy(measurement = "pending")
                3 -> row.copy(frameId = "2") // The result for 2 arrived after its decision.
                4 -> row.copy(decisionMissed = true)
                5 -> row.copy(filterKnown = false)
                6 -> row.copy(acquisition = FrameAcquisition(simulated = true))
                7 -> row.copy(available = false)
                8 -> row.copy(measurement = "legacy")
                9 -> row.copy(opticalSignature = null)
                10 -> row.copy(measurementVersion = 0)
                11 -> row.copy(focusSegment = 4)
                else -> row
            }
        }
        port.run(plan(lights(12)))
        assertEquals((1..12).map { it.toString() }, port.events)
        assertEquals((1..11).toList(), port.reads)
    }

    @Test
    fun opticalAndMeasurementChangesUseDistinctWindows() = runTest {
        val port = Replay(listOf(2.0, 6.0, 7.0, 2.3, 2.4))
        port.adjust = { n, row ->
            when (n) {
                2 -> row.copy(opticalSignature = "different roi")
                3 -> row.copy(measurementVersion = 2)
                else -> row
            }
        }
        port.run(plan(lights(5)))
        assertEquals(listOf("1", "2", "3", "4", "AF", "5"), port.events)
    }

    @Test
    fun perFilterIsReadFromTheImportedTriggerAndOnlyRelaxesTheFilterBoundary() = runTest {
        val steps = listOf(filter("L"), light(), filter("R"), light(), light())
        for (perFilter in listOf(true, false)) {
            val port = Replay(listOf(2.0, 4.0, 4.0))
            val trigger = hfr().apply { fields["TrendPerFilter"] = NinaValue.Bool(perFilter) }
            port.run(parseNinaSequence(plan(steps, listOf(trigger)).toJson()))
            assertEquals(if (perFilter) 0 else 1, port.events.count { it == "AF" })
        }
    }

    @Test
    fun rotatingFiltersUseTheTimelyReadingOnceBeforeTheNextMatchingLight() = runTest {
        val port = Replay(listOf(2.0, 4.0, 3.0, 7.0, 3.0, 7.0))
        val steps = listOf("L", "R", "L", "R", "L", "R").flatMap { listOf(filter(it), light()) }
        port.run(parseNinaSequence(plan(steps, listOf(hfr(), hfr())).toJson()))
        // The R result would also qualify. A successful AF clears both windows.
        assertEquals(listOf("1", "2", "3", "4", "AF", "5", "6"), port.events)
        assertEquals(listOf(Triple("3", "4", "L")), port.focusSources)
        assertEquals(listOf(1, 2, 3, 4, 5), port.reads)
    }

    @Test
    fun physicalSlotsCanShareALabelWithoutSharingAReference() = runTest {
        val port = Replay(listOf(2.0, 5.0, 2.0, 7.0, 2.0, 7.0))
        port.label = { "L" }
        val steps = listOf("slot-1", "slot-2", "slot-1", "slot-2", "slot-1", "slot-2")
            .flatMap { listOf(filter(it), light()) }
        port.run(plan(steps))
        assertEquals(listOf(Triple("4", "5", "slot-2")), port.focusSources)
    }

    @Test
    fun lateMissingDuplicateOrIncompatibleInputsCannotDeferAnAction() = runTest {
        val steps = listOf("L", "R", "L", "R", "B", "L", "R").flatMap { listOf(filter(it), light()) }
        val invalid = listOf<(SessionFrame) -> SessionFrame>(
            { it.copy(measurement = "pending") }, { it.copy(measurement = "timeout") },
            { it.copy(measurement = "few", hfr = null) }, { it.copy(decisionMissed = true) },
            { it.copy(frameId = "2") }, { it.copy(available = false) },
            { it.copy(filterKnown = false) }, { it.copy(measurementVersion = 2) },
            { it.copy(opticalSignature = "different camera") }, { it.copy(focusSegment = 1) }
        )
        for (mutation in invalid) {
            for (changeAt in listOf(3, 4)) {
                val port = Replay(listOf(2.0, 4.0, 3.0, 4.0, 1.0, 2.0, 4.0))
                port.adjust = { index, row -> if (index == changeAt) mutation(row) else row }
                port.run(plan(steps))
                assertTrue(port.focusSources.isEmpty())
            }
        }
    }

    @Test
    fun interruptedRotationAndNewSessionDoNotInheritReadyDecisions() = runTest {
        val rotating = listOf("L", "R", "L", "R", "B", "L").flatMap { listOf(filter(it), light()) }
        val interrupted = Replay(listOf(2.0, 4.0, 3.0, 4.0, 1.0, 2.0))
        interrupted.failExposure = 4
        rotating[7].fields["Attempts"] = NinaValue.Num(1.0, true)
        rotating[7].fields["ErrorBehavior"] = NinaValue.Num(0.0, true)
        interrupted.run(plan(rotating))
        assertTrue(interrupted.focusSources.isEmpty())

        val port = Replay(listOf(2.0, 4.0, 3.0, 4.0, 5.0, 7.0))
        val engine = SequenceEngine(port, world = port)
        val first = plan(rotating.take(8))
        val next = plan(listOf(filter("B"), light(), filter("L"), light()))
        assertEquals(SequencePhase.Completed, engine.run(first).phase)
        assertEquals(SequencePhase.Completed, engine.run(next).phase)
        assertTrue(port.focusSources.isEmpty())
    }

    @Test
    fun sameNamedTargetsWithOneRootTriggerHaveSeparateReferences() = runTest {
        val root = plan(lights(2), emptyList())
        root.setChildren("Triggers", listOf(hfr()))
        val area = root.childItems().first { it.className == "TargetAreaContainer" }
        val first = area.childItems().single()
        val second = plan(lights(3), emptyList()).find("DeepSkyObjectContainer").single()
        area.setChildren("Items", listOf(first, second))
        val port = Replay(listOf(2.0, 2.0, 6.0, 6.0, 6.0))
        port.run(root)
        assertEquals(listOf("1", "2", "3", "4", "5"), port.events)
        assertEquals(listOf(1, 3, 4), port.reads)
    }

    @Test
    fun parallelDirectExposuresRespectTheirOwnTriggerInDispatchOrder() = runTest {
        val parallel = SequenceCatalog.create("ParallelContainer")
        parallel.setChildren("Items", lights(3))
        parallel.setChildren("Triggers", listOf(hfr()))
        val port = Replay(listOf(2.0, 2.6, 5.0))
        port.run(plan(listOf(parallel), emptyList()))
        assertEquals(listOf("1", "2", "AF", "3"), port.events)
        assertEquals(listOf(1, 2), port.reads)
    }

    @Test
    fun skippedParallelSiblingCannotDiscardAnotherLightsDeferredDecision() = runTest {
        checkSkippedParallelSibling(wrapped = false)
        checkSkippedParallelSibling(wrapped = true)
    }

    private suspend fun checkSkippedParallelSibling(wrapped: Boolean) {
        val skipped = light()
        val sibling = if (wrapped) SequenceCatalog.create("SequentialContainer").apply {
            setChildren("Items", listOf(skipped))
        } else skipped
        val parallel = SequenceCatalog.create("ParallelContainer").apply {
            setChildren("Items", listOf(light(), sibling))
        }
        val steps = listOf(filter("L"), light(), filter("R"), light(), filter("L"), light(),
            filter("R"), parallel, filter("L"), light())
        val port = Replay(listOf(2.0, 4.0, 3.0, 4.0, 2.0))
        val engine = SequenceEngine(port, world = port)
        port.beforeRead = { n ->
            if (n == 3) {
                // Deliver a targeted skip while the first sibling owns HFR dispatch.
                engine.control.setPromptOwner(skipped)
                engine.control.requestSkip()
                engine.control.setPromptOwner(null)
            }
        }
        val result = engine.run(plan(steps))
        assertEquals(SequencePhase.Completed, result.phase)
        assertEquals(listOf("1", "2", "3", "4", "AF", "5"), port.events)
        assertEquals(listOf(Triple("3", "4", "L")), port.focusSources)
    }

    @Test
    fun successfulCountFocusSuppressesThePreviousSegmentsDueHfr() = runTest {
        val count = SequenceCatalog.create("AutofocusAfterExposures")
        putExpression(count.fields, "AfterExposures", 2.0)
        val port = Replay(listOf(2.0, 3.0, 2.0, 3.0))
        port.run(plan(lights(4), listOf(hfr(), count)))
        assertEquals(listOf("1", "2", "AF", "3", "4"), port.events)
        assertEquals(listOf(1, 3), port.reads)
    }

    @Test
    fun failedFocusKeepsTheReferenceAndFailedExposureCannotReplayItsPredecessor() = runTest {
        val fail = SequenceCatalog.create("RunAutofocus").apply {
            fields["Attempts"] = NinaValue.Num(1.0, true)
            fields["ErrorBehavior"] = NinaValue.Num(0.0, true)
        }
        val port = Replay(listOf(2.0, 2.0, 2.5, 7.0))
        port.failNextFocus = true
        port.run(plan(lights(2) + fail + lights(2)))
        assertEquals(listOf("1", "2", "AF", "3", "AF", "4"), port.events)
        val failed = Replay(listOf(2.0, 2.0, 4.0))
        failed.failExposure = 2
        val steps = lights(3)
        steps[1].fields["Attempts"] = NinaValue.Num(1.0, true)
        steps[1].fields["ErrorBehavior"] = NinaValue.Num(0.0, true)
        failed.run(plan(steps))
        assertEquals(listOf(1), failed.reads)
        assertEquals(listOf("1", "2", "3"), failed.events)
    }

    @Test
    fun stopOrSkipDuringTheReadCannotDispatchFocus() = runTest {
        for (stop in listOf(true, false)) {
            val port = Replay(listOf(2.0, 3.0, 2.0))
            val engine = SequenceEngine(port, world = port)
            port.beforeRead = { n ->
                if (n == 2) {
                    if (stop) engine.control.stop() else engine.control.requestSkip()
                }
            }
            val result = engine.run(plan(lights(3)))
            assertEquals(if (stop) SequencePhase.Stopped else SequencePhase.Completed, result.phase)
            assertEquals(listOf("1", "2"), port.events)
        }
    }

    @Test
    fun skipDuringCommittedFocusCheckpointStillStartsANewSegment() = runTest {
        val port = Replay(listOf(1.0, 2.0, 3.0, 4.0))
        val engine = SequenceEngine(port, world = port)
        var cancelledSave = false
        port.afterCommit = { count ->
            if (count == 1) {
                engine.control.requestSkip()
                try {
                    delay(2_500)
                    error("The skip must interrupt the pending save")
                } finally {
                    cancelledSave = true
                }
            }
        }
        val plan = plan(lights(1) + SequenceCatalog.create("RunAutofocus") + lights(3))
        assertEquals(SequencePhase.Completed, engine.run(plan).phase)
        assertTrue(cancelledSave)
        // 2.0 starts a new reference. 3.0 crossing the threshold triggers exactly once.
        assertEquals(listOf("1", "AF", "2", "3", "AF", "4"), port.events)
        assertEquals(listOf(null, 1), port.hfrSegments)
    }

    @Test
    fun malformedImportedSettingsPauseAndRequireSkipBeforeImaging() = runTest {
        val invalid = listOf(
            hfr().apply { putExpression(fields, "SampleSize", 1.5) },
            hfr().apply { putExpression(fields, "Amount", "-4") },
            hfr().apply { putExpression(fields, "SampleSize", "target + 1") },
            hfr().apply { fields["TrendPerFilter"] = NinaValue.Text("false") }
        )
        for (trigger in invalid) {
            val hardware = SequenceHardwareSnapshot(focuserConnected = true)
            assertTrue(validateSequenceNode(trigger, hardware).isNotEmpty())
            val port = Replay(listOf(2.0, 4.0, 6.0))
            val engine = SequenceEngine(port, world = port)
            val job = launch { engine.run(plan(lights(3), listOf(trigger))) }
            testScheduler.runCurrent()
            assertEquals(SequencePhase.Paused, engine.state.phase)
            assertTrue(engine.control.requiresSkip)
            assertTrue(port.events.isEmpty())
            engine.control.requestSkip()
            job.join()
            assertEquals(listOf("1", "2", "3"), port.events)
            assertTrue(port.reads.isEmpty())
        }
    }

    private fun plan(steps: List<NinaNode>, triggers: List<NinaNode> = listOf(hfr())): NinaNode {
        val root = SimpleSequenceDraft("A", 1.0, 2.0, listOf(SimpleExposureRow(null, 1.0, 0, 0, 1)))
            .toNinaSequence()
        val target = root.find("DeepSkyObjectContainer").single()
        target.setChildren("Items", steps)
        target.setChildren("Triggers", triggers)
        return root
    }

    private fun NinaNode.setChildren(field: String, children: List<NinaNode>) {
        val old = fields.getValue(field) as NinaValue.Collection
        fields[field] = old.copy(values = children.map { NinaValue.Obj(it) })
    }

    private fun light(type: String = "LIGHT") = SequenceCatalog.create("TakeExposure").apply {
        fields["ImageType"] = NinaValue.Text(type)
    }

    private fun lights(n: Int) = List(n) { light() }

    private fun hfr() = SequenceCatalog.create(HFR_TRIGGER).apply {
        putExpression(fields, "SampleSize", 1.0)
    }

    private fun filter(name: String) = SequenceCatalog.create("SwitchFilter").apply {
        fields["ComboBoxText"] = NinaValue.Text(name)
    }

    private class Replay(private val samples: List<Double>) : SequenceDevicePort, SequenceWorld {
        val events = mutableListOf<String>()
        val reads = mutableListOf<Int>()
        val hfrSegments = mutableListOf<Int?>()
        val focusSources = mutableListOf<Triple<String, String, String?>>()
        var label: (String?) -> String? = { it }
        var adjust: (Int, SessionFrame) -> SessionFrame = { _, row -> row }
        var beforeRead: (Int) -> Unit = {}
        var afterCommit: (suspend (Int) -> Unit)? = null
        override fun committedFocusSegment(): Int? = if (afterCommit != null) segment else null
        var failNextFocus = false
        var failExposure: Int? = null
        private var filter: String? = null
        private var segment = 0
        private var exposures = 0
        private var saved: SessionFrame? = null

        suspend fun run(root: NinaNode) {
            val result = SequenceEngine(this, world = this).run(root)
            assertEquals(result.message, SequencePhase.Completed, result.phase)
        }

        override fun filterName(): String? = label(filter)
        override fun hfrFilterKey(): String? = filter

        override suspend fun hfrFrameBeforeLight(next: NinaNode, target: NinaNode?): SessionFrame? {
            assertEquals("TakeExposure", next.className)
            assertEquals("LIGHT", next.textField("ImageType"))
            reads += exposures
            beforeRead(exposures)
            return saved
        }

        override suspend fun execute(instruction: NinaNode, className: String) {
            when (className) {
                "TakeExposure" -> {
                    val index = ++exposures
                    events += index.toString()
                    if (index == failExposure) error("exposure failed")
                    delay(1)
                    val row = SessionFrame(
                        "capture-$index.fits", filterName(), 1.0, samples[index - 1], hfrFilterKey = filter,
                        frameId = index.toString(), filterKnown = true, focusSegment = segment,
                        opticalSignature = "camera/roi/bin", measurement = "valid", measurementVersion = 1,
                        imageType = instruction.textField("ImageType") ?: "LIGHT"
                    )
                    saved = adjust(index, row)
                }
                "RunAutofocus" -> {
                    events += "AF"
                    val decision = currentCoroutineContext()[SequenceTriggerTarget]?.hfrDecision
                    hfrSegments += decision?.frame?.focusSegment
                    if (decision != null) {
                        focusSources += Triple(decision.frame.frameId, decision.precedingFrameId, decision.filterName)
                    }
                    if (failNextFocus) {
                        failNextFocus = false
                        error("focus failed")
                    }
                    segment++
                    afterCommit?.invoke(segment)
                }
                "SwitchFilter" -> filter = instruction.textField("ComboBoxText")
                else -> events += className
            }
        }
    }
}
