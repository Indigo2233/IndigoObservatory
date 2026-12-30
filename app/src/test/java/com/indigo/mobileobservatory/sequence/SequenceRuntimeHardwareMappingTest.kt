package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SequenceRuntimeHardwareMappingTest {
    @Test
    fun guideOnlyPlanRoundTripsAndDispatchesWithoutMainExposureOrImplicitSlew() = runTest {
        val requested = SequenceCenterPolicy(SequenceCenterPath.AUX_TO_PRIMARY, null, true)
        val draft = SimpleSequenceDraft("M42", 5.5, -5.0, emptyList(),
            centerBefore = true, slewBefore = true, guideBefore = true, centerPolicy = requested)
        val json = draft.toNinaSequence().toJson()
        assertTrue("OpticalCenter" in json)
        val parsed = parseNinaSequence(json)
        assertEquals(requested, SimpleSequenceDraft.fromNina(parsed)?.centerPolicy)
        assertEquals(0, parsed.plannedFrames())
        assertFalse("SlewScopeToRaDec" in json)
        val recording = RecordingSequenceHardware()
        val calls = mutableListOf<SequenceCenterPolicy>()
        val hardware = object : SequenceHardware by recording {
            override suspend fun center(raHours: Double, decDeg: Double, policy: SequenceCenterPolicy) {
                assertEquals(5.5, raHours, 1e-6)
                assertEquals(-5.0, decDeg, 1e-6)
                calls += policy
            }
            override fun guidingLocked() = true
        }
        val directory = Files.createTempDirectory("sequence-aux-only").toFile()
        try {
            val runtime = SequenceRuntime(directory, directory, this, hardware)
            runtime.importUnsavedDocument(json)
            assertTrue("OpticalCenter" in runtime.exportJson())
            runtime.start()
            val state = runtime.state.first { it.phase != SequencePhase.Running }
            assertEquals(state.message, SequencePhase.Completed, state.phase)
            assertEquals(0, state.framesDone)
            assertEquals(listOf(requested), calls)
            assertEquals(0, recording.centerCalls)
            assertTrue("No second StartGuiding after a restored lock", recording.guideEnabled == null)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun nestedParallelCenterBlocksExposureThroughFailureAndResume() = runTest {
        val requested = SequenceCenterPolicy(SequenceCenterPath.AUX_VERIFY_PRIMARY, 4)
        val draft = SimpleSequenceDraft("M42", 5.5, -5.0, emptyList())
        val root = draft.toNinaSequence()
        val start = root.childItems().first()
        assertTrue(addSequenceNode(root, checkNotNull(start.id), "ParallelContainer"))
        val parallel = start.childItems().single()
        assertTrue(addSequenceNode(root, checkNotNull(parallel.id), "TakeExposure"))
        assertTrue(addSequenceNode(root, checkNotNull(parallel.id), "SequentialContainer"))
        val nested = parallel.childItems().last()
        assertTrue(addSequenceNode(root, checkNotNull(nested.id), "Center"))
        val center = nested.childItems().single()
        center.fields["Inherited"] = NinaValue.Bool(true)
        assertTrue(center.setCenterPolicy(requested))
        val calls = mutableListOf<String>()
        val hardware = object : SequenceHardware by RecordingSequenceHardware() {
            override suspend fun center(raHours: Double, decDeg: Double, policy: SequenceCenterPolicy) {
                assertEquals(requested, policy)
                calls += "center"
                if (calls.size == 1) throw DeviceUnavailable("sequence_center_handoff")
            }
            override suspend fun takeExposure(seconds: Double, gain: Int, offset: Int, destDir: File,
                binning: Int, imageType: String): SessionFrame {
                calls += "expose"
                return SessionFrame("test.fits", null, seconds, null)
            }
        }
        val directory = Files.createTempDirectory("sequence-aux-retry").toFile()
        try {
            val runtime = SequenceRuntime(directory, directory, this, hardware)
            runtime.importUnsavedDocument(root.toJson())
            runtime.start()
            val paused = runtime.state.first { it.phase != SequencePhase.Running }
            assertEquals("sequence_center_handoff", paused.message)
            assertEquals(listOf("center"), calls)
            runtime.resume()
            val completed = runtime.state.first { it.phase != SequencePhase.Running }
            assertEquals(completed.message, SequencePhase.Completed, completed.phase)
            assertEquals(listOf("center", "center", "expose"), calls)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun skippedFailedCenterBlocksOnlyItsOwnTargetEvenWithDuplicateTargetNames() = runTest {
        checkSkippedCenter(inSetup = false)
    }

    @Test
    fun unscopedSetupFailureStillBlocksImagingUntilASuccessfulCenter() = runTest {
        checkSkippedCenter(inSetup = true)
    }

    private suspend fun TestScope.checkSkippedCenter(inSetup: Boolean) {
        val root = SimpleSequenceDraft("Night", 1.0, 2.0,
            listOf(SimpleExposureRow(null, 1.0, -1, -1, 1)),
            targets = listOf(SimpleSequenceTarget("Panel", 1.0, 2.0), SimpleSequenceTarget("Panel", 3.0, 4.0)),
            centerBefore = true, centerPolicy = SequenceCenterPolicy(SequenceCenterPath.AUX_ONLY, 3)
        ).toNinaSequence()
        val (first, second) = root.find("DeepSkyObjectContainer")
        if (inSetup) {
            // A start-area center without a DSO must protect the first exposure too.
            val setup = first.find("Center").single()
            setup.fields["RAHours"] = NinaValue.Num(1.0, true)
            setup.fields["DecDegrees"] = NinaValue.Num(2.0, true)
            val start = root.childItems().first()
            assertTrue(relocateSequenceNode(root, checkNotNull(setup.id), checkNotNull(start.id), "Items", 0))
        } else {
            assertTrue(deleteSequenceNode(root, checkNotNull(second.find("Center").single().id)))
        }
        val blocked = first.find("TakeExposure").single().id
        val allowed = second.find("TakeExposure").single().id
        val hardware = object : SequenceHardware by RecordingSequenceHardware() {
            override suspend fun center(raHours: Double, decDeg: Double, policy: SequenceCenterPolicy) {
                if (raHours == 1.0) throw DeviceUnavailable("alignment unavailable")
            }
        }
        val directory = Files.createTempDirectory("sequence-target-skip").toFile()
        try {
            val runtime = SequenceRuntime(directory, directory, this, hardware)
            runtime.importUnsavedDocument(root.toJson())
            runtime.start()
            assertEquals("alignment unavailable", runtime.state.first { it.phase != SequencePhase.Running }.message)
            runtime.skip()
            val paused = runtime.state.first { it.phase != SequencePhase.Running && it.message != "alignment unavailable" }
            assertEquals("sequence_center_failed", paused.message)
            assertEquals(blocked, paused.currentNodeId)
            runtime.resume()
            assertEquals("sequence_center_failed", runtime.state.first { it.phase != SequencePhase.Running }.message)
            assertTrue(runtime.frames.value.isEmpty())
            runtime.skip()
            val end = runtime.state.first { it.phase != SequencePhase.Running && it.currentNodeId != blocked }
            assertEquals(end.message, SequencePhase.Completed, end.phase)
            assertEquals("SKIPPED", end.nodeStatus[blocked])
            assertEquals(listOf(allowed), runtime.frames.value.map { it.instructionId })
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun aGuideRunningBetweenMeasurementsStillNeedsRelockAfterCenterRetry() = runTest {
        val directory = Files.createTempDirectory("sequence-relock").toFile()
        var attempts = 0
        var guideLocked = false
        val hardware = object : SequenceHardware by RecordingSequenceHardware() {
            override fun guidingActive() = attempts == 0 || guideLocked
            override fun guidingLocked() = guideLocked
            override suspend fun center(raHours: Double, decDeg: Double, policy: SequenceCenterPolicy) {
                if (++attempts == 1) throw DeviceUnavailable("restore failed")
            }
        }
        try {
            val runtime = SequenceRuntime(directory, directory, this, hardware)
            runtime.updateDraft(SimpleSequenceDraft("M42", 5.5, -5.0, listOf(SimpleExposureRow(null, 1.0, -1, -1, 1)),
                centerBefore = true, centerPolicy = SequenceCenterPolicy(SequenceCenterPath.AUX_TO_PRIMARY, 5, true)))
            runtime.start()
            assertEquals("restore failed", runtime.state.first { it.phase != SequencePhase.Running }.message)
            runtime.resume()
            val waiting = runtime.state.first { it.phase != SequencePhase.Running }
            assertEquals("guide lost", waiting.message)
            assertEquals(0, waiting.framesDone)
            guideLocked = true
            runtime.resume()
            assertEquals(SequencePhase.Completed, runtime.state.first { it.phase != SequencePhase.Running }.phase)
            assertEquals(2, attempts)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun malformedAndMisplacedCenterPolicyNeverBecomeSyncOrRotation() = runTest {
        val recording = RecordingSequenceHardware()
        val directory = Files.createTempDirectory("sequence-aux-invalid").toFile()
        try {
            val runtime = SequenceRuntime(directory, directory, this, recording)
            for (name in listOf("Center", "SolveAndSync", "SolveAndRotate", "CenterAndRotate")) {
                val node = SequenceCatalog.create(name)
                node.fields[SequenceCenterPolicy.FIELD] = NinaValue.Text(
                    if (name == "Center") "v42/NEW/1/KEEP" else "v1/AUX_ONLY/3/KEEP")
                val result = runCatching { runtime.execute(node, name) }
                assertEquals("sequence_center_invalid", result.exceptionOrNull()?.message)
            }
            assertEquals(0, recording.plateSolveCalls)
            assertEquals(0, recording.centerCalls)
            assertTrue(recording.rotatorAngles.isEmpty())
            val legacy = SequenceCatalog.create("Center")
            assertEquals(SequenceCenterPolicy.LEGACY, parseNinaSequence(legacy.toJson()).centerPolicy())
            val broken = NinaNode("Indigo.Sequence.OpticalCenter", "42")
            assertTrue(parseNinaSequence(broken.toJson()).centerPolicy() == null)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun skipCancelsTheExposureBeforeRunningTheQueuedCommand() = runTest {
        val root = emptyAdvancedSequence("Parallel exposure")
        val start = root.childItems().first()
        assertTrue(addSequenceNode(root, checkNotNull(start.id), "ParallelContainer"))
        val parallel = start.childItems().single()
        val parallelId = checkNotNull(parallel.id)
        assertTrue(addSequenceNode(root, parallelId, "TakeExposure"))
        assertTrue(addSequenceNode(root, parallelId, "FindHome"))
        val (exposure, home) = parallel.childItems()

        val calls = mutableListOf<String>()
        val hardware = object : SequenceHardware by RecordingSequenceHardware() {
            override suspend fun takeExposure(
                seconds: Double, gain: Int, offset: Int, destDir: File, binning: Int, imageType: String
            ): SessionFrame {
                calls += "exposure started"
                try {
                    delay(10_000)
                    return SessionFrame("test.fits", null, seconds, null)
                } finally {
                    calls += "exposure ended"
                }
            }

            override suspend fun goHome() {
                calls += "home"
            }
        }
        val directory = Files.createTempDirectory("sequence-skip-active").toFile()
        try {
            val runtime = SequenceRuntime(directory, directory, this, hardware)
            val engine = SequenceEngine(runtime, runtime.control)
            val result = CompletableDeferred<SequenceRunState>()
            launch { result.complete(engine.run(root)) }
            testScheduler.runCurrent()
            assertEquals("RUNNING", engine.state.nodeStatus[home.id])
            assertEquals(listOf("exposure started"), calls)

            runtime.skip()

            val state = result.await()
            assertEquals(SequencePhase.Completed, state.phase)
            assertEquals("SKIPPED", state.nodeStatus[exposure.id])
            assertEquals("FINISHED", state.nodeStatus[home.id])
            assertEquals(listOf("exposure started", "exposure ended", "home"), calls)
            assertTrue(runtime.frames.value.isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun skipPreventsQueuedHomeFromSendingACommand() = runTest {
        val finish = CompletableDeferred<Unit>()
        var homeCalls = 0
        val hardware = object : SequenceHardware by RecordingSequenceHardware() {
            override suspend fun takeExposure(seconds: Double, gain: Int, offset: Int, destDir: File,
                binning: Int, imageType: String): SessionFrame {
                finish.await()
                return SessionFrame("test.fits", null, seconds, null)
            }

            override suspend fun goHome() { homeCalls++ }
        }
        val directory = Files.createTempDirectory("sequence-skip-queue").toFile()
        try {
            val runtime = SequenceRuntime(directory, directory, this, hardware)
            val capture = launch(start = CoroutineStart.UNDISPATCHED) {
                runtime.execute(SequenceCatalog.create("TakeExposure"), "TakeExposure")
            }
            val home = launch(start = CoroutineStart.UNDISPATCHED) {
                runtime.execute(SequenceCatalog.create("FindHome"), "FindHome")
            }
            runtime.pauseForMountStop()
            finish.complete(Unit)
            testScheduler.advanceUntilIdle()
            runtime.skip()
            capture.join()
            home.join()
            assertTrue(home.isCancelled)
            assertEquals(0, homeCalls)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun driftSolveWaitsForTheExposureAndRechecksPauseBeforeTouchingTheCamera() = runTest {
        val finish = CompletableDeferred<Unit>()
        val recording = RecordingSequenceHardware()
        val hardware = object : SequenceHardware by recording {
            override suspend fun takeExposure(seconds: Double, gain: Int, offset: Int, destDir: File,
                binning: Int, imageType: String): SessionFrame {
                finish.await()
                return SessionFrame("test.fits", null, seconds, null)
            }
        }
        val directory = Files.createTempDirectory("sequence-drift-queue").toFile()
        try {
            val runtime = SequenceRuntime(directory, directory, this, hardware)
            val capture = launch(start = CoroutineStart.UNDISPATCHED) {
                runtime.execute(SequenceCatalog.create("TakeExposure"), "TakeExposure")
            }
            val solve = launch(start = CoroutineStart.UNDISPATCHED) {
                runtime.measurePointing(SequenceCatalog.create("CenterAfterDriftTrigger"))
            }
            assertEquals(0, recording.plateSolveCalls)
            runtime.pause()
            finish.complete(Unit)
            capture.join()
            testScheduler.runCurrent()
            assertEquals(0, recording.plateSolveCalls)
            runtime.resume()
            solve.join()
            assertEquals(1, recording.plateSolveCalls)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun driftRunnerShapesRetainAuxiliaryIntentAndRejectMisplacedPolicyBeforeDispatch() = runTest {
        val requested = SequenceCenterPolicy(SequenceCenterPath.AUX_ONLY, 3, true)
        for (shape in listOf("container", "collection", "trigger", "runner", "array")) {
            val root = SimpleSequenceDraft("M42", 5.5, -5.0,
                listOf(SimpleExposureRow(null, 1.0, -1, -1, 2))).toNinaSequence()
            val trigger = SequenceCatalog.create("CenterAfterDriftTrigger")
            val runner = (trigger.fields.getValue("TriggerRunner") as NinaValue.Obj).node
            val items = runner.fields.getValue("Items") as NinaValue.Collection
            val action = runner.childItems().single()
            when (shape) {
                "trigger" -> trigger.fields[SequenceCenterPolicy.FIELD] = NinaValue.Text(requested.wire)
                "runner" -> runner.fields[SequenceCenterPolicy.FIELD] = NinaValue.Text(requested.wire)
                else -> {
                    assertTrue(action.setCenterPolicy(requested))
                    if (shape == "collection") trigger.fields["TriggerRunner"] = items
                    if (shape == "array") trigger.fields["TriggerRunner"] = NinaValue.Array(items.values)
                }
            }
            root.fields["Triggers"] = NinaValue.Collection("", null, listOf(NinaValue.Obj(trigger)))
            val json = root.toJson()
            assertTrue(parseNinaSequence(json).usesCenterPolicy())
            val recording = RecordingSequenceHardware()
            val calls = mutableListOf<SequenceCenterPolicy>()
            val hardware = object : SequenceHardware by recording {
                override suspend fun center(raHours: Double, decDeg: Double, policy: SequenceCenterPolicy) {
                    calls += policy
                }
            }
            val directory = Files.createTempDirectory("sequence-drift-policy").toFile()
            try {
                val runtime = SequenceRuntime(directory, directory, this, hardware)
                runtime.importUnsavedDocument(json)
                runtime.start()
                val state = runtime.state.first { it.phase != SequencePhase.Running }
                assertEquals(shape, 0, recording.centerCalls)
                if (shape == "container" || shape == "collection") {
                    assertEquals(shape, SequencePhase.Completed, state.phase)
                    assertEquals(shape, 2, state.framesDone)
                    assertEquals(shape, listOf(requested), calls)
                } else {
                    assertEquals(shape, SequencePhase.Failed, state.phase)
                    assertEquals(shape, "sequence_center_invalid", state.message)
                    assertEquals(shape, 0, state.framesDone)
                    assertEquals(shape, 0, recording.plateSolveCalls)
                    assertTrue(shape, calls.isEmpty())
                }
            } finally {
                directory.deleteRecursively()
            }
        }
    }

    @Test
    fun rootDriftAndFlipUseTheActiveDsoForMeasurementAndMountCommands() = runTest {
        val a = 1.0 to 2.0
        val b = 4.0 to -18.0
        val root = SimpleSequenceDraft("Night", a.first, a.second,
            listOf(SimpleExposureRow(null, 1.0, -1, -1, 2)),
            targets = listOf(SimpleSequenceTarget("A", a.first, a.second), SimpleSequenceTarget("B", b.first, b.second))
        ).toNinaSequence()
        val triggers = listOf("CenterAfterDriftTrigger", "MeridianFlipTrigger").map(SequenceCatalog::create)
        root.fields["Triggers"] = (root.fields.getValue("Triggers") as NinaValue.Collection)
            .copy(values = triggers.map { NinaValue.Obj(it) })
        val world = object : SequenceWorld {
            override fun minutesToMeridian(target: Pair<Double, Double>?) = if (target == b) -1.0 else 10.0
        }
        val calls = mutableListOf<Pair<String, Pair<Double, Double>>>()
        var measurements = 0
        val hardware = object : SequenceHardware by RecordingSequenceHardware() {
            override suspend fun plateSolve(): Pair<Double, Double> {
                measurements++
                return b // Off target A. Already centered on B.
            }
            override suspend fun slew(raHours: Double, decDeg: Double) { calls += "slew" to (raHours to decDeg) }
            override suspend fun center(raHours: Double, decDeg: Double) { calls += "center" to (raHours to decDeg) }
        }
        val directory = Files.createTempDirectory("sequence-root-triggers").toFile()
        try {
            val runtime = SequenceRuntime(directory, directory, this, hardware, world)
            runtime.importJson("night", root.toJson())
            runtime.start()
            val state = runtime.state.first { it.phase == SequencePhase.Completed || it.phase == SequencePhase.Failed }
            assertEquals(SequencePhase.Completed, state.phase)
            assertEquals(4, state.framesDone)
            assertEquals(2, measurements)
            assertEquals(listOf("center" to a, "slew" to b, "center" to b), calls)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rootMountTriggersWithoutADsoNeverProbeOrMoveEvenIfMeridianIsDue() = runTest {
        val root = emptyAdvancedSequence("No target")
        val start = root.childItems().first()
        repeat(2) { assertTrue(addSequenceNode(root, checkNotNull(start.id), "TakeExposure")) }
        val triggers = listOf("CenterAfterDriftTrigger", "MeridianFlipTrigger").map(SequenceCatalog::create)
        root.fields["Triggers"] = (root.fields.getValue("Triggers") as NinaValue.Collection)
            .copy(values = triggers.map { NinaValue.Obj(it) })
        val hardware = RecordingSequenceHardware()
        val world = object : SequenceWorld {
            override fun minutesToMeridian(target: Pair<Double, Double>?) = -1.0
        }
        val directory = Files.createTempDirectory("sequence-no-target").toFile()
        try {
            val runtime = SequenceRuntime(directory, directory, this, hardware, world)
            runtime.importJson("no-target", root.toJson())
            runtime.start()
            val state = runtime.state.first { it.phase == SequencePhase.Completed || it.phase == SequencePhase.Failed }
            assertEquals(SequencePhase.Completed, state.phase)
            assertEquals(0, hardware.plateSolveCalls)
            assertEquals(0, hardware.centerCalls)
            assertTrue(hardware.guideEnabled == null)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun exposureRechecksPauseAndGuideLockAfterSettling() = runTest {
        val settled = CompletableDeferred<Unit>()
        val recording = RecordingSequenceHardware()
        var exposureCalls = 0
        val hardware = object : SequenceHardware by recording {
            override suspend fun awaitExposureReady() { settled.await() }

            override suspend fun takeExposure(seconds: Double, gain: Int, offset: Int, destDir: File,
                binning: Int, imageType: String): SessionFrame {
                exposureCalls++
                return SessionFrame("test.fits", null, seconds, null)
            }
        }
        val directory = Files.createTempDirectory("sequence-dither-pause").toFile()
        try {
            val runtime = SequenceRuntime(directory, directory, this, hardware)
            runtime.execute(SequenceCatalog.create("StartGuiding"), "StartGuiding")
            val failure = CompletableDeferred<Throwable?>()
            val capture = launch(start = CoroutineStart.UNDISPATCHED) {
                failure.complete(runCatching {
                    runtime.execute(SequenceCatalog.create("TakeExposure"), "TakeExposure")
                }.exceptionOrNull())
            }
            runtime.pauseForMountStop()
            recording.guideEnabled = false
            settled.complete(Unit)
            testScheduler.advanceUntilIdle()
            assertTrue(!capture.isCompleted)
            assertEquals(0, exposureCalls)
            runtime.resume()
            capture.join()
            assertTrue(failure.await() is GuideLost)
            assertEquals(0, exposureCalls)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun queuedOpticalCommandWaitsForResumeAfterMountStop() = runTest {
        val finish = CompletableDeferred<Unit>()
        val recording = RecordingSequenceHardware()
        val hardware = object : SequenceHardware by recording {
            override suspend fun takeExposure(seconds: Double, gain: Int, offset: Int, destDir: File,
                binning: Int, imageType: String): SessionFrame {
                finish.await()
                return SessionFrame("test.fits", null, seconds, null)
            }
        }
        val directory = Files.createTempDirectory("sequence-stop-queue").toFile()
        try {
            val runtime = SequenceRuntime(directory, directory, this, hardware)
            val capture = launch(start = CoroutineStart.UNDISPATCHED) {
                runtime.execute(SequenceCatalog.create("TakeExposure"), "TakeExposure")
            }
            val home = launch(start = CoroutineStart.UNDISPATCHED) {
                runtime.execute(SequenceCatalog.create("FindHome"), "FindHome")
            }
            runtime.pauseForMountStop()
            finish.complete(Unit)
            testScheduler.advanceUntilIdle()
            assertTrue(capture.isCompleted)
            assertTrue(!home.isCompleted)
            runtime.resume()
            home.join()
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun parallelTrackingAndGuidingCommandsWaitForTheExposure() = runTest {
        val finish = CompletableDeferred<Unit>()
        val hardware = object : SequenceHardware by RecordingSequenceHardware() {
            override suspend fun takeExposure(seconds: Double, gain: Int, offset: Int, destDir: File,
                binning: Int, imageType: String): SessionFrame {
                finish.await()
                return SessionFrame("test.fits", null, seconds, null)
            }
        }
        val directory = Files.createTempDirectory("sequence-tracking").toFile()
        try {
            val runtime = SequenceRuntime(directory, directory, this, hardware)
            val capture = launch(start = CoroutineStart.UNDISPATCHED) {
                runtime.execute(SequenceCatalog.create("TakeExposure"), "TakeExposure")
            }
            val commands = listOf("SetTracking", "StartGuiding", "StopGuiding").map { name ->
                launch(start = CoroutineStart.UNDISPATCHED) { runtime.execute(SequenceCatalog.create(name), name) }
            }
            assertTrue(commands.none { it.isCompleted })
            finish.complete(Unit)
            capture.join()
            commands.forEach { it.join() }
        } finally {
            finish.complete(Unit)
            directory.deleteRecursively()
        }
    }

    @Test
    fun repeatedStartAndStopBeforeDispatchCreateOneStoppedSession() = runTest {
        val sessions = Files.createTempDirectory("sequence-double-start").toFile()
        val runtime = SequenceRuntime(sessions.resolve("templates"), sessions, this, RecordingSequenceHardware())
        runtime.start()
        runtime.start()
        runtime.stop()
        val stopped = runtime.state.first { it.phase == SequencePhase.Stopped }
        assertEquals(0, stopped.framesDone)
        val json = org.json.JSONObject(sessions.listFiles()!!.single().resolve("session.json").readText())
        assertEquals("Stopped", json.getString("phase"))
        assertEquals(0, json.getJSONArray("frames").length())
    }

    @Test
    fun interruptedSessionRestoresPlanAndFramesWithoutLaunchingHardware() = runTest {
        val sessions = Files.createTempDirectory("sequence-interrupted").toFile()
        val runtime = SequenceRuntime(sessions.resolve("templates"), sessions, this, RecordingSequenceHardware())
        val root = emptyAdvancedSequence("Saved run")
        val dir = sessions.resolve("run").apply { mkdirs() }
        val json = org.json.JSONObject().put("sequence", org.json.JSONObject(root.toJson())).put("phase", "Running")
            .put("frames", org.json.JSONArray().put(org.json.JSONObject().put("name", "first.fits")
                .put("exposureSeconds", 30.0))).put("autofocus", org.json.JSONArray())
        dir.resolve("session.json").writeText(json.toString())
        dir.resolve("first.fits").createNewFile()
        val edited = SequenceRuntime(sessions.resolve("templates"), sessions, this, RecordingSequenceHardware())
        edited.addTarget("M31", 0.71, 41.3)
        assertEquals(false, edited.restoreInterruptedSession())
        assertEquals("M31", edited.draft.value.title)
        assertEquals(SequencePhase.Idle, edited.state.value.phase)
        assertTrue(runtime.restoreInterruptedSession())
        assertEquals(SequencePhase.Interrupted, runtime.state.value.phase)
        assertEquals("Saved run", runtime.document.value?.textField("Name"))
        assertEquals(listOf("first.fits"), runtime.frames.value.map { it.name })
        assertEquals(false, runtime.running())
    }

    @Test
    fun storageFailureTerminatesRunAndUnlocksEditor() = runTest {
        val invalidDirectory = Files.createTempFile("sequence", ".file").toFile()
        val runtime = SequenceRuntime(invalidDirectory, invalidDirectory, this, RecordingSequenceHardware())
        runtime.start()
        runtime.state.first { it.phase == SequencePhase.Failed }
        assertTrue(!runtime.locked.value)
        assertTrue(!runtime.state.value.message.isNullOrBlank())
    }

    @Test
    fun fitsWritesWithSameNameAreDistinctAndOnlyCompleteFilesArePublished() {
        val dir = Files.createTempDirectory("sequence-fits").toFile()
        val first = writeSequenceFits(dir, "same") { it.writeText("first") }
        val second = writeSequenceFits(dir, "same") { it.writeText("second") }
        val failure = runCatching { writeSequenceFits(dir, "same") { throw java.io.IOException("full") } }.exceptionOrNull()
        assertTrue(failure is SequenceStorageFailure)
        assertEquals("first", first.readText())
        assertEquals("second", second.readText())
        assertEquals(setOf(first, second), dir.listFiles()!!.toSet())
    }

    @Test
    fun cameraDurationAndGuideCalibrationFieldsReachHardware() = runTest {
        val hardware = RecordingSequenceHardware()
        val runtime = SequenceRuntime(
            templatesDir = Files.createTempDirectory("sequence-templates").toFile(),
            sessionsDir = Files.createTempDirectory("sequence-sessions").toFile(),
            scope = this,
            hardware = hardware
        )

        val cool = SequenceCatalog.create("CoolCamera")
        putExpression(cool.fields, "Temperature", -12.0, "cool-temperature")
        putExpression(cool.fields, "Duration", 6.0, "cool-duration")
        runtime.execute(cool, "CoolCamera")

        val warm = SequenceCatalog.create("WarmCamera")
        putExpression(warm.fields, "Duration", 4.0, "warm-duration")
        runtime.execute(warm, "WarmCamera")

        val guide = SequenceCatalog.create("StartGuiding")
        guide.fields["ForceCalibration"] = NinaValue.Bool(true)
        runtime.execute(guide, "StartGuiding")

        assertEquals(-12.0, checkNotNull(hardware.coolTargetC), 0.0001)
        assertEquals(6.0, checkNotNull(hardware.coolDurationMinutes), 0.0001)
        assertEquals(4.0, checkNotNull(hardware.warmDurationMinutes), 0.0001)
        assertTrue(hardware.guideEnabled == true)
        assertTrue(hardware.guideForceCalibration == true)
    }


    @Test
    fun deviceControlFieldsReachHardware() = runTest {
        val hardware = RecordingSequenceHardware()
        val runtime = SequenceRuntime(
            templatesDir = Files.createTempDirectory("sequence-templates").toFile(),
            sessionsDir = Files.createTempDirectory("sequence-sessions").toFile(),
            scope = this,
            hardware = hardware
        )

        val dew = SequenceCatalog.create("DewHeater")
        dew.fields["OnOff"] = NinaValue.Bool(true)
        runtime.execute(dew, "DewHeater")

        val usb = SequenceCatalog.create("SetUSBLimit")
        usb.fields["USBLimit"] = NinaValue.Num(64.0, true)
        runtime.execute(usb, "SetUSBLimit")

        val light = SequenceCatalog.create("ToggleLight")
        light.fields["OnOff"] = NinaValue.Bool(true)
        runtime.execute(light, "ToggleLight")

        val brightness = SequenceCatalog.create("SetBrightness")
        putExpression(brightness.fields, "Brightness", 72.0, "flat-brightness")
        runtime.execute(brightness, "SetBrightness")

        assertEquals(true, hardware.dewHeaterOn)
        assertEquals(64, hardware.usbLimitValue)
        assertEquals(true, hardware.flatLightOn)
        assertEquals(72, hardware.flatBrightnessValue)
    }

    @Test
    fun rotationInstructionsAreIgnoredWhenCaaIsDisconnected() = runTest {
        val hardware = RecordingSequenceHardware(rotatorAvailable = false)
        val runtime = SequenceRuntime(
            templatesDir = Files.createTempDirectory("sequence-templates").toFile(),
            sessionsDir = Files.createTempDirectory("sequence-sessions").toFile(),
            scope = this,
            hardware = hardware
        )
        runtime.addTarget("Target", 1.25, 10.0, destination = SequenceEditorMode.Advanced)
        val centerAndRotate = SequenceCatalog.create("CenterAndRotate")
        putExpression(centerAndRotate.fields, "PositionAngle", 42.0, "position-angle")
        val solveAndRotate = SequenceCatalog.create("SolveAndRotate")
        putExpression(solveAndRotate.fields, "PositionAngle", 84.0, "position-angle")
        val moveRotator = SequenceCatalog.create("MoveRotatorMechanical")
        putExpression(moveRotator.fields, "MechanicalAngle", 21.0, "mechanical-angle")

        runtime.execute(centerAndRotate, "CenterAndRotate")
        runtime.execute(solveAndRotate, "SolveAndRotate")
        runtime.execute(moveRotator, "MoveRotatorMechanical")

        assertEquals(1, hardware.centerCalls)
        assertEquals(1, hardware.plateSolveCalls)
        assertTrue(hardware.rotatorAngles.isEmpty())
    }

    @Test
    fun importedSequenceIsSavedAndShareable() = runTest {
        val templatesDir = Files.createTempDirectory("sequence-templates").toFile()
        val runtime = SequenceRuntime(
            templatesDir = templatesDir,
            sessionsDir = Files.createTempDirectory("sequence-sessions").toFile(),
            scope = this,
            hardware = RecordingSequenceHardware()
        )
        val incoming = emptyAdvancedSequence("Imported Target").toJson()

        runtime.importJson("Downloaded Sequence.json", incoming)

        assertEquals(SequenceEditorMode.Advanced, runtime.mode.value)
        assertEquals(listOf("Downloaded Sequence"), runtime.templateNames())
        assertEquals("Imported Target", parseNinaSequence(runtime.exportJson()).textField("Name"))
        val share = runtime.shareFile()
        assertTrue(share.isFile)
        assertTrue(share.name.endsWith(".json"))
    }

    @Test
    fun starMapTargetUsesTheChosenEditorMode() = runTest {
        val runtime = SequenceRuntime(
            templatesDir = Files.createTempDirectory("sequence-templates").toFile(),
            sessionsDir = Files.createTempDirectory("sequence-sessions").toFile(),
            scope = this,
            hardware = RecordingSequenceHardware()
        )

        runtime.setMode(SequenceEditorMode.Advanced)
        runtime.addTarget("Simple target", 1.25, -2.5, 30.0, SequenceEditorMode.Simple)
        assertEquals(SequenceEditorMode.Simple, runtime.mode.value)
        assertEquals("Simple target", runtime.draft.value.title)
        assertEquals(30.0, runtime.draft.value.positionAngleDeg, 0.0)

        runtime.addTarget("Advanced target", 3.5, 4.5, 90.0, SequenceEditorMode.Advanced)
        assertEquals(SequenceEditorMode.Advanced, runtime.mode.value)
        val targets = checkNotNull(runtime.document.value)
            .childItems()
            .first { it.className == "TargetAreaContainer" }
            .childItems()
        assertTrue(targets.any { dsoTargetName(it) == "Advanced target" })
    }

    @Test
    fun mosaicImportCreatesOrderedExecutableTargetsInBothEditors() = runTest {
        val hardware = RecordingSequenceHardware()
        val runtime = SequenceRuntime(
            templatesDir = Files.createTempDirectory("sequence-templates").toFile(),
            sessionsDir = Files.createTempDirectory("sequence-sessions").toFile(),
            scope = this,
            hardware = hardware
        )
        val plan = SequenceMosaicPlan(
            name = "M31 mosaic",
            centerRaHours = 0.7,
            centerDecDeg = 41.2,
            positionAngleDeg = 32.0,
            rows = 1,
            columns = 2,
            overlapPercent = 15,
            panels = listOf(
                SequenceMosaicPanel(1, 1, 1, 0.65, 41.2),
                SequenceMosaicPanel(2, 1, 2, 0.75, 41.2)
            )
        )

        runtime.addMosaic(plan, SequenceEditorMode.Simple)
        assertEquals(SequenceEditorMode.Simple, runtime.mode.value)
        assertEquals(listOf("M31 mosaic · P1", "M31 mosaic · P2"), runtime.draft.value.targets.map { it.name })
        assertEquals(2, runtime.draft.value.plannedFrames())
        assertEquals(plan, runtime.mosaicPlan())
        val simpleRoot = runtime.draft.value.toNinaSequence()
        val simpleTargets = simpleRoot.childItems()
            .first { it.className == "TargetAreaContainer" }
            .childItems()
        assertEquals(2, simpleTargets.size)
        assertEquals(2, simpleTargets[1].intField("MosaicPanelNumber"))
        assertTrue(simpleTargets.all { target ->
            target.childItems().any { it.className == "SlewScopeToRaDec" } &&
                target.childItems().any { it.className == "Center" } &&
                target.childItems().any { it.className == "SequentialContainer" }
        })

        runtime.importJson("mosaic.json", simpleRoot.toJson())
        val importedSecond = runtime.document.value!!.childItems()
            .first { it.className == "TargetAreaContainer" }
            .childItems()[1]
        val center = importedSecond.childItems().first { it.className == "Center" }
        runtime.execute(center, "Center")
        assertEquals(0.75, checkNotNull(hardware.centerRaHours), 1e-9)
        assertEquals(41.2, checkNotNull(hardware.centerDecDeg), 1e-9)

        val advancedRuntime = SequenceRuntime(
            templatesDir = Files.createTempDirectory("sequence-templates").toFile(),
            sessionsDir = Files.createTempDirectory("sequence-sessions").toFile(),
            scope = this,
            hardware = RecordingSequenceHardware()
        )
        advancedRuntime.addMosaic(plan, SequenceEditorMode.Advanced)
        advancedRuntime.addMosaic(
            plan.copy(positionAngleDeg = 40.0),
            SequenceEditorMode.Advanced
        )
        val advancedTargets = advancedRuntime.document.value!!.childItems()
            .first { it.className == "TargetAreaContainer" }
            .childItems()
        assertEquals(2, advancedTargets.size)
        assertEquals(40.0, checkNotNull(dsoPositionAngle(advancedTargets.first())), 1e-9)
        assertTrue(advancedTargets.all { it.childItems().any { child -> child.className == "SequentialContainer" } })
        assertEquals(40.0, checkNotNull(advancedRuntime.mosaicPlan()).positionAngleDeg, 1e-9)
    }

    @Test
    fun advancedMosaicRebuildKeepsPerCellPoliciesAndRequiresReviewForNewPanels() = runTest {
        val directory = Files.createTempDirectory("sequence-mosaic-centering").toFile()
        try {
            val runtime = SequenceRuntime(directory, directory, this, RecordingSequenceHardware())
            val first = SequenceCenterPolicy(SequenceCenterPath.AUX_ONLY, 3, true)
            val second = SequenceCenterPolicy(SequenceCenterPath.AUX_VERIFY_PRIMARY, 4)
            val a = SequenceMosaicPanel(1, 1, 1, 0.65, 41.2)
            val b = SequenceMosaicPanel(2, 1, 2, 0.75, 41.2)
            val plan = SequenceMosaicPlan("M31", 0.7, 41.2, 32.0, 1, 2, 15, panels = listOf(a, b))
            fun panels(root: NinaNode) = root.childItems().first { it.className == "TargetAreaContainer" }.childItems()
            fun center(panel: NinaNode) = panel.childItems().single { it.className == "Center" }
            runtime.updateDraft(runtime.draft.value.copy(guideBefore = true))
            runtime.addMosaic(plan, SequenceEditorMode.Advanced)
            runtime.editSequence { root ->
                val targets = panels(root)
                center(targets[0]).setCenterPolicy(first) && center(targets[1]).setCenterPolicy(second)
            }
            runtime.importUnsavedDocument(runtime.exportJson())
            runtime.addMosaic(plan.copy(columns = 3, panels = listOf(
                b.copy(number = 1), a.copy(number = 2), SequenceMosaicPanel(3, 1, 3, 0.85, 41.2)
            )), SequenceEditorMode.Advanced)
            val saved = parseNinaSequence(runtime.exportJson())
            val rebuilt = panels(saved)
            assertEquals(listOf(second, first, null), rebuilt.map { center(it).centerPolicy() })
            fun enabledSteps(panel: NinaNode) = panel.childItems().filterNot(::sequenceNodeDisabled).map { it.className }
            assertTrue(rebuilt.take(2).all { panel ->
                "SlewScopeToRaDec" !in enabledSteps(panel) && "StopGuiding" !in enabledSteps(panel)
            })
            assertTrue(saved.invalidCenterPolicyNode() === center(rebuilt.last()))
            assertTrue(center(rebuilt.last()).setCenterPolicy(SequenceCenterPolicy.LEGACY))
            assertTrue(saved.invalidCenterPolicyNode() == null)
            assertEquals(listOf("StopGuiding", "SlewScopeToRaDec", "Center", "StartGuiding"),
                enabledSteps(rebuilt.last()).take(4))
            runtime.editSequence { root -> center(panels(root).last()).setCenterPolicy(first) }
            assertEquals("Center", enabledSteps(panels(runtime.document.value!!).last()).first())
            runtime.editSequence { root -> center(panels(root).last()).setCenterPolicy(SequenceCenterPolicy.LEGACY) }
            assertEquals("SlewScopeToRaDec", enabledSteps(panels(runtime.document.value!!).last())[1])
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun legacyMosaicMatchesCoordinatesAndKeepsMixedRotationCustomRowsAndTriggers() = runTest {
        val dir = Files.createTempDirectory("mosaic-custom").toFile()
        try {
            val runtime = SequenceRuntime(dir, dir, this, RecordingSequenceHardware())
            val a = SequenceMosaicPanel(1, 1, 1, 2.0, 40.0)
            val b = SequenceMosaicPanel(2, 1, 2, 3.0, 40.0)
            val plan = SequenceMosaicPlan("Old", 2.5, 40.0, 30.0, 1, 2, 10, panels = listOf(a, b))
            runtime.addMosaic(plan, SequenceEditorMode.Advanced)
            fun panels() = runtime.document.value!!.childItems()[1].childItems()
            val policy = SequenceCenterPolicy(SequenceCenterPath.AUX_ONLY, 3)
            val ids = panels().map { it.id }
            runtime.editSequence { root ->
                val (left, right) = panels()
                for (panel in panels()) {
                    panel.fields.remove("MosaicRow")
                    panel.fields.remove("MosaicColumn")
                }
                assertTrue(left.find("Center").single().setCenterPolicy(policy))
                val rotate = SequenceCatalog.create("CenterAndRotate")
                val steps = right.fields.getValue("Items") as NinaValue.Collection
                right.fields["Items"] = steps.copy(values = steps.values.map {
                    if ((it as NinaValue.Obj).node.className == "Center") NinaValue.Obj(rotate) else it
                })
                assertTrue(addSequenceNode(root, checkNotNull(left.id), "CenterAfterDriftTrigger"))
                assertTrue(left.collectionNodes("Triggers").single().triggerInstructions().single().setCenterPolicy(policy))
                putExpression(left.find("TakeExposure").single().fields, "ExposureTime", 71.0)
                true
            }
            runtime.importUnsavedDocument(runtime.exportJson())
            runtime.addMosaic(plan.copy(rotateWithRotator = true, traversal = "COLUMNS", columns = 3,
                panels = listOf(b.copy(number = 1), a.copy(number = 2), SequenceMosaicPanel(3, 1, 3, 4.0, 40.0))),
                SequenceEditorMode.Advanced)
            val (right, left, added) = panels()
            assertEquals(ids.reversed(), listOf(right.id, left.id))
            assertEquals(1, right.find("CenterAndRotate").size)
            assertEquals(listOf(policy, policy), left.find("Center").map { it.centerPolicy() })
            assertEquals(71.0, expressionNumber(left.find("TakeExposure").single(), "ExposureTime")!!, 0.0)
            assertTrue(left.find("CenterAndRotate").isEmpty())
            assertTrue(added.find("Center").single().centerPolicy() == null)
            runtime.undoEdit()
            assertEquals(ids, panels().map { it.id })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun importUnsavedDocumentLoadsClientPlanWithoutOverwritingSavedTemplate() = runTest {
        val templatesDir = Files.createTempDirectory("sequence-templates").toFile()
        val savedFile = File(templatesDir, "Shared Plan.json")
        val savedJson = emptyAdvancedSequence("Saved Plan").toJson(indent = 0)
        savedFile.writeText(savedJson)
        val runtime = SequenceRuntime(
            templatesDir = templatesDir,
            sessionsDir = Files.createTempDirectory("sequence-sessions").toFile(),
            scope = this,
            hardware = RecordingSequenceHardware()
        )

        runtime.importUnsavedDocument(emptyAdvancedSequence("Client Plan").toJson(indent = 0))

        assertEquals(savedJson, savedFile.readText())
        assertEquals(listOf("Shared Plan"), runtime.templateNames())
        assertEquals(SequenceEditorMode.Advanced, runtime.mode.value)
        assertEquals("Client Plan", parseNinaSequence(runtime.exportJson()).textField("Name"))
    }

    @Test
    fun remoteSequenceRoutesSkipCommandsAndMirrorsRequiresSkip() = runTest {
        val runtime = SequenceRuntime(
            templatesDir = Files.createTempDirectory("sequence-templates").toFile(),
            sessionsDir = Files.createTempDirectory("sequence-sessions").toFile(),
            scope = this,
            hardware = RecordingSequenceHardware()
        )
        val remoteState = MutableStateFlow(SequenceRunState(SequencePhase.Paused))
        val remoteRequiresSkip = MutableStateFlow(true)
        var startCalls = 0
        var stopCalls = 0
        var skipCalls = 0
        var skipToEndCalls = 0
        val session = object : SequenceRemoteSession {
            override val state: StateFlow<SequenceRunState> = remoteState
            override val plannedFrames: StateFlow<Int?> = MutableStateFlow(12)
            override val requiresSkip: StateFlow<Boolean> = remoteRequiresSkip
            override val templateCatalog: StateFlow<SequenceTemplateCatalog> =
                MutableStateFlow(SequenceTemplateCatalog())
            override fun start(
                draft: SimpleSequenceDraft,
                mode: SequenceEditorMode,
                documentJson: String?,
                confirmRestart: Boolean
            ) {
                startCalls += 1
            }
            override fun pause() = Unit
            override fun resume() = Unit
            override fun stop() {
                stopCalls += 1
            }
            override fun skip() {
                skipCalls += 1
            }
            override fun skipToEnd() {
                skipToEndCalls += 1
            }
            override fun saveTemplate(kind: SequenceTemplateKind, name: String, json: String) = Unit
            override fun loadTemplate(
                kind: SequenceTemplateKind,
                name: String,
                onLoaded: (Result<String>) -> Unit
            ) = Unit
        }

        runtime.attachRemote(session)

        assertTrue(runtime.running())
        assertEquals(12, runtime.plannedFrameCount())
        assertTrue(runtime.requiresSkip())
        runtime.skip()
        runtime.skipToEnd()
        runtime.stop()
        assertEquals(0, startCalls)
        assertEquals(1, skipCalls)
        assertEquals(1, skipToEndCalls)
        assertEquals(1, stopCalls)

        runtime.attachRemote(null)
        assertFalse(runtime.requiresSkip())
    }

    @Test
    fun remoteSequenceTemplatesUseHostCatalogAndDocument() = runTest {
        val runtime = SequenceRuntime(
            templatesDir = Files.createTempDirectory("sequence-templates").toFile(),
            sessionsDir = Files.createTempDirectory("sequence-sessions").toFile(),
            scope = this,
            hardware = RecordingSequenceHardware()
        )
        val catalog = MutableStateFlow(
            SequenceTemplateCatalog(
                templates = listOf("Host Plan"),
                setTemplates = listOf("Host Set"),
                savedTargets = listOf("M42")
            )
        )
        val saves = mutableListOf<Triple<SequenceTemplateKind, String, String>>()
        val loads = mutableListOf<Pair<SequenceTemplateKind, String>>()
        var templateResponse: String? = null
        val session = object : SequenceRemoteSession {
            override val state: StateFlow<SequenceRunState> =
                MutableStateFlow(SequenceRunState(SequencePhase.Idle))
            override val plannedFrames: StateFlow<Int?> = MutableStateFlow(null)
            override val requiresSkip: StateFlow<Boolean> = MutableStateFlow(false)
            override val templateCatalog: StateFlow<SequenceTemplateCatalog> = catalog
            override fun start(
                draft: SimpleSequenceDraft,
                mode: SequenceEditorMode,
                documentJson: String?,
                confirmRestart: Boolean
            ) = Unit
            override fun pause() = Unit
            override fun resume() = Unit
            override fun stop() = Unit
            override fun skip() = Unit
            override fun skipToEnd() = Unit
            override fun saveTemplate(kind: SequenceTemplateKind, name: String, json: String) {
                saves += Triple(kind, name, json)
            }
            override fun loadTemplate(
                kind: SequenceTemplateKind,
                name: String,
                onLoaded: (Result<String>) -> Unit
            ) {
                loads += kind to name
                val response = templateResponse
                if (response != null) onLoaded(Result.success(response))
            }
        }

        runtime.attachRemote(session)
        assertEquals(listOf("Host Plan"), runtime.templateNames())
        assertEquals(listOf("Host Set"), runtime.setTemplateNames())
        assertEquals(listOf("M42"), runtime.savedTargetNames())

        runtime.updateDraft(runtime.draft.value.copy(title = "M31 Plan"))
        runtime.save("M31 Plan")
        assertEquals(1, saves.size)
        assertEquals(SequenceTemplateKind.SEQUENCE, saves.single().first)
        assertEquals("M31 Plan", saves.single().second)
        assertEquals("SequenceRootContainer", parseNinaSequence(saves.single().third).className)

        templateResponse = emptyAdvancedSequence("Host Loaded").toJson()
        runtime.load("Host Plan")
        testScheduler.advanceUntilIdle()
        assertEquals(SequenceTemplateKind.SEQUENCE to "Host Plan", loads.single())
        assertEquals(SequenceEditorMode.Advanced, runtime.mode.value)
        assertEquals("Host Loaded", runtime.document.value?.textField("Name"))

        runtime.attachRemote(null)
        assertTrue(runtime.templateNames().isEmpty())
    }
}

private class RecordingSequenceHardware(
    private val rotatorAvailable: Boolean = true
) : SequenceHardware {
    var coolTargetC: Double? = null
    var coolDurationMinutes: Double? = null
    var warmDurationMinutes: Double? = null
    var guideEnabled: Boolean? = null
    var guideForceCalibration: Boolean? = null
    var dewHeaterOn: Boolean? = null
    var usbLimitValue: Int? = null
    var flatLightOn: Boolean? = null
    var flatBrightnessValue: Int? = null
    var centerRaHours: Double? = null
    var centerDecDeg: Double? = null
    var centerCalls: Int = 0
    var plateSolveCalls: Int = 0
    val rotatorAngles = mutableListOf<Double>()

    override suspend fun takeExposure(
        seconds: Double,
        gain: Int,
        offset: Int,
        destDir: File,
        binning: Int,
        imageType: String
    ): SessionFrame = SessionFrame("recording.fits", null, seconds, null)

    override suspend fun switchFilter(name: String) = Unit

    override suspend fun cool(targetC: Double, durationMinutes: Double) {
        coolTargetC = targetC
        coolDurationMinutes = durationMinutes
    }

    override suspend fun warm(durationMinutes: Double) {
        warmDurationMinutes = durationMinutes
    }

    override suspend fun slew(raHours: Double, decDeg: Double) = Unit
    override suspend fun center(raHours: Double, decDeg: Double) {
        centerCalls += 1
        centerRaHours = raHours
        centerDecDeg = decDeg
    }
    override suspend fun plateSolve(): Pair<Double, Double> {
        plateSolveCalls += 1
        return 0.0 to 0.0
    }
    override suspend fun syncMount(raHours: Double, decDeg: Double) = Unit

    override suspend fun guide(enabled: Boolean, forceCalibration: Boolean) {
        guideEnabled = enabled
        guideForceCalibration = forceCalibration
    }

    override suspend fun dither(radiusPx: Double) = Unit
    override suspend fun tracking(mode: Int) = Unit
    override suspend fun goHome() = Unit
    override suspend fun cover(open: Boolean) = Unit

    override suspend fun dewHeater(on: Boolean) {
        dewHeaterOn = on
    }

    override suspend fun usbLimit(value: Int) {
        usbLimitValue = value
    }

    override suspend fun flatLight(on: Boolean) {
        flatLightOn = on
    }

    override suspend fun flatBrightness(value: Int) {
        flatBrightnessValue = value
    }

    override suspend fun moveFocuser(position: Int) = Unit
    override suspend fun rotateTo(angleDeg: Double) {
        rotatorAngles += angleDeg
    }
    override fun isRotatorConnected(): Boolean = rotatorAvailable
    override suspend fun autofocus(destDir: File): AutofocusRun =
        AutofocusRun(0L, null, null, 0, 0.0, emptyList())

    override suspend fun waitUntil(epochMillis: Long) = Unit
    override fun guidingLocked(): Boolean = guideEnabled == true
    override fun raHours(): Double? = null
    override fun decDeg(): Double? = null
}
