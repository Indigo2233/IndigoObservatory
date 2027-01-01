package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.quality.StarQualityReader
import com.indigo.mobileobservatory.recording.FITSWriter
import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.catalog.attachChildren
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Simulate the camera dispatch boundary without giving the measurement worker any device access. */
class SequenceFrameCommitTest {
    @get:Rule val temporary = TemporaryFolder()

    private val world = VirtualSequenceHardware()
    private val sessions by lazy { temporary.newFolder("sessions") }
    private val plans by lazy { temporary.newFolder("plans") }
    private val directory get() = sessions.listFiles()!!.single()
    private val manifest get() = JSONObject(directory.resolve("session.json").readText())
    private val saved get() = directory.listFiles()!!.filter { it.extension == "fits" }
    private var attempts = 0

    private fun camera(capture: suspend (File) -> SessionFrame) = object : SequenceHardware by world {
        override fun opticalSignature() = "same-optical-path"
        override suspend fun takeExposure(seconds: Double, gain: Int, offset: Int, destDir: File,
                                          binning: Int, imageType: String): SessionFrame {
            attempts++
            return capture(destDir)
        }
    }

    private fun SequenceRuntime.configure(count: Int = 1, allowRetries: Boolean = false) {
        updateDraft(SimpleSequenceDraft("Field", 1.5, 36.0, listOf(SimpleExposureRow(null, 2.0, 120, 0, count))))
        if (allowRetries) {
            importSimpleDraft()
            val node = currentDocument().find("TakeExposure").single()
            node.fields["Attempts"] = NinaValue.Num(3.0, true)
            node.fields["ErrorBehavior"] = NinaValue.Num(2.0, true)
        }
    }

    private suspend fun SequenceRuntime.finished() = withTimeout(10_000) {
        state.first { it.phase != SequencePhase.Running && it.phase != SequencePhase.Paused }
    }

    private suspend fun save(dest: File): SessionFrame {
        val data = ByteArray(321 * 315) { index ->
            val x = index % 321 % 107 - 53
            val y = index / 321 % 105 - 52
            (14 + 215 * exp(-(x * x + y * y) / 12.5)).roundToInt().toByte()
        }
        val output = writeSequenceFits(dest, "committed") {
            FITSWriter().write(it, FrameData(data, 321, 315, PixelFormat.MONO8, 9, 10),
                2f, 120f, imageType = "LIGHT")
        }
        val row = SessionFrame(output.name, null, 2.0, null, opticalSignature = "same-optical-path",
            filterKnown = true, acquisition = FrameAcquisition(bin = 1, width = 321, height = 315))
        requireNotNull(currentCoroutineContext()[SavedSequenceExposure]).saved = row
        return row
    }

    @Test fun cancelledAfterFitsRenameBeforeDispatcherReturnIsIndexedOnceAndNeverReplayed() = runBlocking {
        val committed = CompletableDeferred<Unit>()
        val hardware = camera { dir ->
            withContext(Dispatchers.IO) {
                save(dir)
                committed.complete(Unit)
                awaitCancellation()
            }
        }
        val owner = SupervisorJob()
        val runtime = SequenceRuntime(plans, sessions, CoroutineScope(coroutineContext + owner), hardware, world)
        runtime.configure(count = 2)
        try {
            runtime.start()
            withTimeout(10_000) { committed.await() }
        } finally {
            owner.cancelAndJoin()
        }
        assertEquals(1, attempts)
        assertEquals(1, saved.size)
        val frame = runtime.frames.value.single()
        assertEquals(saved.single().name, frame.name)
        assertFalse(frame.targetId.isNullOrBlank())
        val rows = manifest.getJSONArray("frames")
        assertEquals(1, rows.length())
        assertEquals(frame.frameId, rows.getJSONObject(0).getString("frameId"))

        val recovered = SequenceRuntime(plans, sessions, this, hardware, world)
        assertTrue(recovered.restoreInterruptedSession())
        assertEquals(frame.frameId, recovered.frames.value.single().frameId)
        assertEquals(frame.targetId, recovered.frames.value.single().targetId)
        assertEquals(SequencePhase.Interrupted, recovered.state.value.phase)
        assertFalse(recovered.unconfirmedExposure.value)
        assertEquals(1, recovered.remainingDraft.value!!.rows.single().count)
        recovered.start()
        assertEquals(SequencePhase.Interrupted, recovered.state.value.phase)
        assertTrue(recovered.prepareRemainingDraft())
        assertEquals(1, recovered.draft.value.rows.single().count)
        assertEquals(1, attempts)
        assertEquals(1, saved.size)
    }

    @Test fun lateMeasurementWritesPausedCheckpointAndCannotUndoCompletion() = runBlocking {
        val held = CountDownLatch(1)
        val queued = CompletableDeferred<Unit>()
        val blocker = launch(StarQualityReader.fastLane) {
            queued.complete(Unit)
            held.await(10, TimeUnit.SECONDS)
        }
        val captured = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val runtime = SequenceRuntime(plans, sessions, this, camera(::save), world, runLifetime = { run ->
            run()
            captured.complete(Unit)
            resume.await()
        })
        runtime.configure()
        try {
            withTimeout(5_000) { queued.await() }
            runtime.start()
            withTimeout(5_000) { captured.await() }
            assertEquals("pending", manifest.getJSONArray("frames").getJSONObject(0).getString("measurement"))
            runtime.pause()
            held.countDown()
            withTimeout(10_000) {
                runtime.frames.first { it.single().measurement != "pending" }
                while (manifest.getJSONArray("frames").getJSONObject(0).getString("measurement") == "pending") {
                    delay(80)
                }
            }
            assertEquals("Paused", manifest.getString("phase"))
            assertEquals("valid", manifest.getJSONArray("frames").getJSONObject(0).getString("measurement"))
        } finally {
            held.countDown()
            runtime.resume()
            resume.complete(Unit)
            blocker.join()
        }
        assertEquals(SequencePhase.Completed, runtime.finished().phase)
        assertEquals("Completed", manifest.getString("phase"))
        assertEquals(1, attempts)
    }

    @Test fun slowRecoveryScanCannotRedirectALaterRunIntoTheOldDirectory() = runBlocking {
        val old = sessions.resolve("old").apply { check(mkdir()) }
        val previous = JSONObject().put("phase", "Running").put("frames", org.json.JSONArray())
            .put("autofocus", org.json.JSONArray()).put("runId", "old-session")
            .put("sequence", JSONObject(SimpleSequenceDraft("Past", 1.0, 2.0,
                listOf(SimpleExposureRow(null, 2.0, 120, 0, 1))).toNinaSequence().toJson())).toString()
        old.resolve("session.json").writeText(previous)
        val scanning = CompletableDeferred<Unit>()
        val finishScan = CountDownLatch(1)
        val oldSnapshot = object : File(sessions.path) {
            override fun listFiles(): Array<File>? {
                val entries = super.listFiles()
                scanning.complete(Unit)
                finishScan.await(10, TimeUnit.SECONDS)
                return entries
            }
        }
        val writing = CompletableDeferred<File>()
        val proceed = CompletableDeferred<Unit>()
        val hardware = camera { dir ->
            writing.complete(dir)
            proceed.await()
            save(dir)
        }
        val runtime = SequenceRuntime(plans, oldSnapshot, this, hardware, world)
        val restoring = async { runtime.restoreInterruptedSession() }
        try {
            withTimeout(5_000) { scanning.await() }
            runtime.start()
            val active = withTimeout(5_000) { writing.await() }
            finishScan.countDown()
            assertFalse(restoring.await())
            assertNotEquals(old, active)
            assertEquals(active, runtime.activeSessionDirectory())
            proceed.complete(Unit)
            assertEquals(SequencePhase.Completed, runtime.finished().phase)
            assertEquals(active, runtime.localArchive()!!.directory)
            assertEquals(previous, old.resolve("session.json").readText())
            assertEquals(1, attempts)
        } finally {
            finishScan.countDown()
            proceed.complete(Unit)
        }
    }

    @Test fun queuedHfrFocusCannotRefocusAfterASuccessfulParallelFocus() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var focusCalls = 0
        val filterMoves = mutableListOf<String>()
        val hardware = object : SequenceHardware by world {
            override fun opticalSignature() = "optical"
            override suspend fun switchFilter(name: String, fallbackPosition: Int?) {
                filterMoves += name
            }
            override suspend fun takeExposure(seconds: Double, gain: Int, offset: Int, destDir: File,
                                              binning: Int, imageType: String): SessionFrame =
                SessionFrame("test.fits", "L", seconds, 2.0, frameId = "focus-$focusCalls",
                    focusSegment = focusCalls, opticalSignature = opticalSignature())
            override suspend fun autofocus(destDir: File): AutofocusRun {
                focusCalls++
                entered.complete(Unit)
                finish.await()
                return AutofocusRun(1L, null, null, 100, 2.0, emptyList())
            }
        }
        val runtime = SequenceRuntime(plans, sessions, this, hardware, world)
        val explicit = SequenceCatalog.create("RunAutofocus")
        val trigger = SequenceCatalog.create("RunAutofocus")
        suspend fun switch(decision: SequenceHfrDecision, name: String): Boolean {
            val command = SequenceCatalog.create("SwitchFilter").apply {
                fields["ComboBoxText"] = NinaValue.Text(name)
            }
            return try {
                withContext(SequenceTriggerTarget(null, decision)) { runtime.execute(command, "SwitchFilter") }
                true
            } catch (_: SequenceInstructionSkipped) {
                false
            }
        }
        suspend fun focus(frame: SessionFrame, filter: String = "L", target: NinaNode? = null): Boolean {
            val decision = SequenceHfrDecision(listOf(0), frame, filter)
            return try {
                withContext(SequenceTriggerTarget(target, decision)) { runtime.execute(trigger, "RunAutofocus") }
                true
            } catch (_: SequenceInstructionSkipped) {
                false
            }
        }
        runtime.execute(SequenceCatalog.create("TakeExposure"), "TakeExposure")
        val old = runtime.frames.value.single()
        val first = launch(start = CoroutineStart.UNDISPATCHED) { runtime.execute(explicit, "RunAutofocus") }
        withTimeout(2_000) { entered.await() }
        val staleRunner = SequenceHfrDecision(listOf(0), old, "L")
        val staleSwitch = async(start = CoroutineStart.UNDISPATCHED) { switch(staleRunner, "Ha") }
        val stale = async(start = CoroutineStart.UNDISPATCHED) { focus(old) }
        finish.complete(Unit)
        first.join()
        assertFalse(staleSwitch.await())
        assertFalse(stale.await())
        assertFalse(switch(staleRunner, "L"))
        assertTrue(filterMoves.isEmpty())
        runtime.execute(SequenceCatalog.create("TakeExposure"), "TakeExposure")
        val current = runtime.frames.value.last()
        assertFalse(focus(current.copy(opticalSignature = "previous camera")))
        assertFalse(focus(current.copy(frameId = old.frameId)))
        assertFalse(focus(current, filter = "R"))
        assertFalse(focus(current, target = SequenceCatalog.create("DeepSkyObjectContainer")))
        assertEquals(1, focusCalls)
        assertEquals(1, runtime.autofocus.value.size)
        val winner = SequenceHfrDecision(listOf(0), current, "L")
        withContext(SequenceTriggerTarget(null, winner)) { runtime.execute(trigger, "RunAutofocus") }
        assertEquals(2, focusCalls)
        assertEquals(2, runtime.autofocus.value.size)
        // A second sibling sweep must invalidate even this runner's own pending restore.
        runtime.execute(explicit, "RunAutofocus")
        assertFalse(switch(winner, "L"))
        assertTrue(filterMoves.isEmpty())
    }

    @Test fun transientDeviceFailureBeforeCommitStillUsesTheConfiguredRetry() = runBlocking {
        val hardware = camera { dir ->
            if (attempts == 1) error("Transient setup fault")
            save(dir)
        }
        val runtime = SequenceRuntime(plans, sessions, this, hardware, world)
        runtime.configure(allowRetries = true)
        runtime.start()
        assertEquals(SequencePhase.Completed, runtime.finished().phase)
        assertEquals(2, attempts)
        assertEquals(1, saved.size)
        assertEquals(1, manifest.getJSONArray("frames").length())
    }

    @Test fun previewRestartFailureAfterCommitCannotTriggerAnAutomaticRetake() = runBlocking {
        val hardware = camera { dir ->
            save(dir)
            error("Preview failed to restart after writing the file")
        }
        val runtime = SequenceRuntime(plans, sessions, this, hardware, world)
        runtime.configure(allowRetries = true)
        runtime.start()
        val result = runtime.finished()
        assertEquals(SequencePhase.Failed, result.phase)
        assertEquals(1, attempts)
        assertEquals(1, result.framesDone)
        assertEquals(1, saved.size)
        assertEquals(1, manifest.getJSONArray("frames").length())
        assertEquals(saved.single().name, runtime.frames.value.single().name)
    }

    @Test fun nativeFitsFlushFailureNeverPublishesAPartialFileOrRetriesTheExposure() = runBlocking {
        val hardware = camera { dir ->
            writeSequenceFits(dir, "storage-failed") { partial ->
                partial.writeBytes(byteArrayOf(1, 2, 3))
                // Same exception class as the FITS writer JNI bridge on a failed flush.
                throw IllegalStateException("FITS flush failed")
            }
            error("Unreachable")
        }
        val runtime = SequenceRuntime(plans, sessions, this, hardware, world)
        runtime.configure(allowRetries = true)
        runtime.start()
        val result = runtime.finished()
        assertEquals(SequencePhase.Failed, result.phase)
        assertEquals(1, attempts)
        assertEquals(0, result.framesDone)
        assertTrue(saved.isEmpty())
        assertFalse(directory.listFiles()!!.any { it.extension == "partial" })
        assertEquals(0, manifest.getJSONArray("frames").length())
    }

    @Test fun manifestReplacementFailureRecoversTheOrphanWithoutGuessingARetry() = runBlocking {
        val hardware = camera { dir ->
            val row = save(dir)
            val session = dir.resolve("session.json")
            check(session.renameTo(dir.resolve("previous.json")))
            check(session.mkdir())
            row
        }
        val runtime = SequenceRuntime(plans, sessions, this, hardware, world)
        runtime.configure(allowRetries = true)
        runtime.start()
        assertEquals(SequencePhase.Failed, runtime.finished().phase)
        assertEquals(1, attempts)
        assertEquals(1, saved.size)
        assertEquals(1, runtime.frames.value.size)
        // Re-open the last durable checkpoint as after an interrupted replacement.
        assertTrue(directory.resolve("session.json").delete())
        assertTrue(directory.resolve("previous.json").renameTo(directory.resolve("session.json")))
        val recovered = SequenceRuntime(plans, sessions, this, hardware, world)
        assertTrue(recovered.restoreInterruptedSession())
        assertEquals(saved.single().name, recovered.frames.value.single().name)
        assertNull(recovered.remainingDraft.value)
        recovered.start()
        assertEquals(SequencePhase.Interrupted, recovered.state.value.phase)
        assertEquals(1, attempts)
    }

    @Test fun missedControlWindowCanStillUpdateOnlyTheOriginalFrameInHistory() = runBlocking {
        val held = CountDownLatch(1)
        val queued = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val blocker = launch(StarQualityReader.fastLane) {
            queued.complete(Unit)
            held.await(10, TimeUnit.SECONDS)
        }
        val captured = CompletableDeferred<Unit>()
        val runtime = SequenceRuntime(plans, sessions, this, camera(::save), world, runLifetime = { run ->
            run()
            captured.complete(Unit)
            release.await()
        })
        runtime.configure(allowRetries = true)
        val root = runtime.currentDocument()
        val target = root.find("DeepSkyObjectContainer").single()
        val command = root.find("TakeExposure").single()
        try {
            withTimeout(5_000) { queued.await() }
            runtime.start()
            withTimeout(5_000) { captured.await() }
            val first = runtime.frames.value.single()
            assertEquals("pending", first.measurement)
            assertNull(runtime.hfrFrameBeforeLight(command, null))
            assertFalse(runtime.frames.value.single().decisionMissed)
            // Force the same contention as a slow disk checkpoint. Let the worker queue its
            // valid result first, so a decision that waited for the lock would wrongly accept it.
            val lock = SequenceRuntime::class.java.getDeclaredField("manifestMutex")
                .apply { isAccessible = true }.get(runtime) as Mutex
            lock.lock()
            try {
                held.countDown()
                withTimeout(5_000) { withContext(StarQualityReader.fastLane) { Unit } }
                assertNull(withTimeout(1_000) { runtime.hfrFrameBeforeLight(command, target) })
            } finally {
                lock.unlock()
            }
            val measured = withTimeout(5_000) {
                runtime.frames.first { it.single().measurement != "pending" && it.single().decisionMissed }.single()
            }
            assertEquals(first.frameId, measured.frameId)
            assertEquals("valid", measured.measurement)
            assertTrue(measured.decisionMissed)
            assertNull(runtime.hfrFrameBeforeLight(command, target))
        } finally {
            held.countDown()
            release.complete(Unit)
            blocker.join()
        }
        assertEquals(SequencePhase.Completed, runtime.finished().phase)
        assertTrue(manifest.getJSONArray("frames").getJSONObject(0).getBoolean("decisionMissed"))
        assertTrue(runtime.autofocus.value.isEmpty())
        assertEquals(1, attempts)
        assertEquals(1, saved.size)
    }

    @Test fun timeoutAlonePersistsAMissedDecisionWhilePausedBeforeWorkerPublishes() = runBlocking {
        val held = CountDownLatch(1)
        val queued = CompletableDeferred<Unit>()
        val blocker = launch(StarQualityReader.fastLane) {
            queued.complete(Unit)
            held.await(15, TimeUnit.SECONDS)
        }
        val captured = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val runtime = SequenceRuntime(plans, sessions, this, camera(::save), world, runLifetime = { run ->
            run()
            captured.complete(Unit)
            release.await()
        })
        runtime.configure(count = 2, allowRetries = true)
        val root = runtime.currentDocument()
        val target = root.find("DeepSkyObjectContainer").single()
        attachChildren(target, "Triggers", listOf(SequenceCatalog.create(HFR_TRIGGER)))
        try {
            withTimeout(5_000) { queued.await() }
            runtime.start()
            withTimeout(5_000) { captured.await() }
            // The real engine dispatched a second LIGHT without waiting for a stalled reader.
            assertEquals(2, attempts)
            assertEquals(listOf(true, false), runtime.frames.value.map { it.decisionMissed })
            // No further exposure checkpoint will rescue a failure to persist this last miss.
            assertNull(runtime.hfrFrameBeforeLight(root.find("TakeExposure").single(), target))
            runtime.pause()
            withTimeout(5_000) {
                while (!manifest.getJSONArray("frames").getJSONObject(1).optBoolean("decisionMissed")) delay(40)
            }
            assertEquals("Paused", manifest.getString("phase"))
            assertEquals("pending", manifest.getJSONArray("frames").getJSONObject(1).getString("measurement"))
            runtime.stop()
            release.complete(Unit)
            withTimeout(1_000) { runtime.finished() }
            assertEquals("cancelled", manifest.getJSONArray("frames").getJSONObject(1).getString("measurement"))
            assertTrue(runtime.autofocus.value.isEmpty())
        } finally {
            held.countDown()
            release.complete(Unit)
            blocker.join()
        }
    }
}
