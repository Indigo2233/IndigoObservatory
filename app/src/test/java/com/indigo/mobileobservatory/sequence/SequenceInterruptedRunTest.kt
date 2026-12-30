package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.catalog.attachChildren
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SequenceInterruptedRunTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun recoveryNeverReplacesAnUnreadableCenterWithPrimary() = runBlocking {
        val directory = temporary.newFolder("invalid-policy")
        ExposureDispatchLedger(directory).create()
        val policy = SequenceCenterPolicy(SequenceCenterPath.AUX_ONLY, 4)
        val root = SimpleSequenceDraft("M42", 5.5, -5.0, listOf(SimpleExposureRow(null, 5.0, 10, 0, 3)),
            centerBefore = true, centerPolicy = policy).toNinaSequence()
        fun recover() = ExposureDispatchLedger.recover(directory, root, emptyList(), 0)
        assertEquals(policy, recover()?.draft?.centerPolicy)
        root.find("Center").single().fields[SequenceCenterPolicy.FIELD] = NinaValue.Null
        assertNull(recover())
    }

    @Test fun reviewSubtractsSavedAndUncertainExposuresWithoutReplayingEquipment() = runBlocking {
        val virtual = VirtualSequenceHardware()
        val issuedSecond = CompletableDeferred<Unit>()
        var exposures = 0
        val hardware = object : SequenceHardware by virtual {
            override suspend fun takeExposure(
                seconds: Double, gain: Int, offset: Int, destDir: File, binning: Int, imageType: String
            ): SessionFrame {
                if (++exposures == 2) {
                    issuedSecond.complete(Unit)
                    awaitCancellation()
                }
                return virtual.takeExposure(seconds, gain, offset, destDir, binning, imageType)
            }
        }
        val parent = SupervisorJob()
        val templates = temporary.newFolder("templates")
        val sessions = temporary.newFolder("sessions")
        val runtime = SequenceRuntime(templates, sessions, CoroutineScope(coroutineContext + parent), hardware, virtual)
        val rows = listOf(
            SimpleExposureRow("R", 0.2, 100, 11, 1, 2, 2),
            SimpleExposureRow(null, 0.3, -1, -1, 3, 2, 2, imageType = "DARK")
        )
        runtime.updateDraft(SimpleSequenceDraft("M42", 5.5, -5.0, rows, slewBefore = true, endGoHome = true))
        try {
            runtime.start()
            withTimeout(8_000) { issuedSecond.await() }
        } finally {
            parent.cancelAndJoin()
        }
        fun restored() = SequenceRuntime(templates, sessions, this, hardware, virtual)
        val recovered = restored()
        assertTrue(recovered.restoreInterruptedSession())
        assertEquals(1, recovered.frames.value.size)
        assertTrue(recovered.unconfirmedExposure.value)
        recovered.start()
        assertEquals(SequencePhase.Interrupted, recovered.state.value.phase)
        assertTrue(recovered.prepareRemainingDraft())
        assertEquals(SequencePhase.Idle, recovered.state.value.phase)
        val remaining = recovered.draft.value
        assertEquals(listOf(SimpleExposureRow("R", 0.3, 100, 11, 2, 2, 2, imageType = "DARK")), remaining.rows)
        assertEquals("M42", remaining.title)
        assertFalse(remaining.slewBefore || remaining.endGoHome)
        assertEquals(2, exposures)
        assertEquals(1, sessions.listFiles()!!.size)

        val session = sessions.listFiles()!!.single()
        val original = session.listFiles()!!.single { it.extension == "fits" }
        // FITS renamed before a crash, without a corresponding manifest entry.
        val orphan = original.copyTo(File(session, "unattributed.fits"))
        val ambiguous = restored()
        assertTrue(ambiguous.restoreInterruptedSession())
        assertEquals(2, ambiguous.frames.value.size)
        assertNull(ambiguous.remainingDraft.value)
        assertTrue(orphan.delete())
        val complete = original.readBytes()
        original.writeBytes(complete.copyOf(2880))
        val truncated = restored()
        assertTrue(truncated.restoreInterruptedSession())
        assertNull(truncated.remainingDraft.value)
        original.writeBytes(complete)
        // A saved calibration/light frame may never satisfy an unrelated row.
        val manifest = File(session, "session.json")
        val json = JSONObject(manifest.readText())
        val root = parseNinaSequence(json.getJSONObject("sequence").toString())
        val targetArea = root.childItems().single { it.className == "TargetAreaContainer" }
        val secondRowId = targetArea.childItems().single().childItems().last().childItems().last().id
        json.getJSONArray("frames").getJSONObject(0).put("instructionId", secondRowId)
        manifest.writeText(json.toString())
        val wrongType = restored()
        assertTrue(wrongType.restoreInterruptedSession())
        assertNull(wrongType.remainingDraft.value)
        assertEquals(2, exposures)
    }

    @Test fun sameSecondCheckpointsUseRunStartTimeAndNeverReviveAnOlderRun() = runBlocking {
        val sessions = temporary.newFolder("rounded-timestamps")
        val epoch = 1_797_096_250_000L
        val older = sessions.resolve("Z-run-${epoch + 10}-901").apply { mkdir() }.resolve("session.json")
        val newer = sessions.resolve("A-run-${epoch + 50}-102").apply { mkdir() }.resolve("session.json")
        fun write(file: File, phase: String, modified: Long = epoch) {
            file.writeText(JSONObject()
                .put("phase", phase)
                .put("sequence", JSONObject(emptyAdvancedSequence("Recovery").toJson()))
                .put("frames", JSONArray())
                .put("autofocus", JSONArray())
                .toString())
            assertTrue(file.setLastModified(modified))
        }
        fun restored() = SequenceRuntime(temporary.root, sessions, this, VirtualSequenceHardware())
        write(older, "Completed")
        write(newer, "Running")
        assertEquals(older.lastModified(), newer.lastModified())
        val review = restored()
        assertTrue(review.restoreInterruptedSession())
        assertEquals(SequencePhase.Interrupted, review.state.value.phase)
        assertFalse(review.running())

        write(older, "Running")
        write(newer, "Completed")
        assertFalse(restored().restoreInterruptedSession())
        // Preserve the primary ordering when the filesystem can distinguish the checkpoints.
        write(older, "Running", epoch + 2000)
        assertTrue(restored().restoreInterruptedSession())
    }

    @Test fun serviceLossShowsTheSameRecoveryInMemoryAndAfterRelaunch() = runBlocking {
        val virtual = VirtualSequenceHardware()
        val issued = CompletableDeferred<Unit>()
        val hardware = object : SequenceHardware by virtual {
            override suspend fun takeExposure(
                seconds: Double, gain: Int, offset: Int, destDir: File, binning: Int, imageType: String
            ): SessionFrame {
                issued.complete(Unit)
                awaitCancellation()
            }
        }
        val sessions = temporary.newFolder("disconnected")
        val runtime = SequenceRuntime(temporary.root, sessions, this, hardware, virtual, runLifetime = { run ->
            coroutineScope {
                val active = launch { run() }
                issued.await()
                active.cancelAndJoin()
                throw SequenceRunInterrupted("Device session ended")
            }
        })
        runtime.updateDraft(runtime.draft.value.copy(rows = listOf(SimpleExposureRow(null, 5.0, 10, 0, 3))))
        runtime.start()
        val state = withTimeout(8_000) { runtime.state.first { it.phase == SequencePhase.Interrupted } }
        assertEquals("Device session ended", state.message)
        assertTrue(runtime.unconfirmedExposure.value)
        assertEquals(2, runtime.remainingDraft.value?.plannedFrames())
        val manifest = JSONObject(sessions.listFiles()!!.single().resolve("session.json").readText())
        assertEquals("Interrupted", manifest.getString("phase"))
        val reopened = SequenceRuntime(temporary.root, sessions, this, hardware)
        assertEquals(
            sessions.listFiles()!!.single().canonicalPath,
            reopened.activeSessionDirectory()?.canonicalPath
        )
        assertTrue(reopened.restoreInterruptedSession())
        assertEquals(runtime.remainingDraft.value, reopened.remainingDraft.value)
        assertEquals(state.message, reopened.state.value.message)
        assertTrue(runtime.prepareRemainingDraft())
        assertNull(runtime.activeSessionDirectory())
        assertEquals(SequencePhase.Idle, runtime.state.value.phase)
    }

    @Test fun serviceLossDuringOperatorStopKeepsTheSessionStopped() = runBlocking {
        val virtual = VirtualSequenceHardware()
        val sessions = temporary.newFolder("stopped")
        lateinit var runtime: SequenceRuntime
        runtime = SequenceRuntime(temporary.root, sessions, this, virtual, runLifetime = {
            runtime.stop()
            throw SequenceRunInterrupted("Device session ended")
        })
        runtime.start()
        withTimeout(8_000) { runtime.state.first { it.phase == SequencePhase.Stopped } }
        assertFalse(SequenceRuntime(temporary.root, sessions, this, virtual).restoreInterruptedSession())
    }

    @Test fun activeSessionDirectoryFindsRecoverableSessionBeforeRestore() = runBlocking {
        val sessions = temporary.newFolder("recoverable-before-restore")
        fun writeSession(directory: File, phase: String): File {
            directory.mkdirs()
            return directory.resolve("session.json").apply {
                writeText(JSONObject()
                    .put("phase", phase)
                    .put("sequence", JSONObject(emptyAdvancedSequence("Recovery").toJson()))
                    .put("frames", JSONArray())
                    .put("autofocus", JSONArray())
                    .toString())
            }
        }
        val interrupted = sessions.resolve("M42-100-901").apply { mkdirs() }
        writeSession(interrupted, "Interrupted")
        val runtime = SequenceRuntime(temporary.root, sessions, this, VirtualSequenceHardware())

        assertEquals(interrupted.canonicalPath, runtime.activeSessionDirectory()?.canonicalPath)
        assertTrue(runtime.restoreInterruptedSession())
        assertEquals(interrupted.canonicalPath, runtime.activeSessionDirectory()?.canonicalPath)
        // This synthetic manifest has no dispatch ledger, so no follow-up draft is proposed.
        assertFalse(runtime.prepareRemainingDraft())

        val completed = sessions.resolve("M42-200-902").apply { mkdirs() }
        writeSession(completed, "Completed")
        assertNull(SequenceRuntime(temporary.root, sessions, this, VirtualSequenceHardware())
            .activeSessionDirectory())
    }

    @Test fun leaseDecisionUsesTheFrozenPlanIncludingEnabledChildrenAndTriggerRunners() = runBlocking {
        val virtual = VirtualSequenceHardware()
        suspend fun requiresEquipment(plan: NinaNode): Boolean {
            var result = false
            lateinit var runtime: SequenceRuntime
            runtime = SequenceRuntime(temporary.newFolder(), temporary.newFolder(), this, virtual, runLifetime = {
                result = runtime.runRequiresEquipment()
                error("Inspected preflight without dispatching equipment")
            })
            runtime.importJson("check", plan.toJson())
            runtime.start()
            withTimeout(8_000) { runtime.state.first { it.phase == SequencePhase.Failed } }
            return result
        }
        val plan = emptyAdvancedSequence("Nested")
        val area = plan.childItems().first()
        val loop = SequenceCatalog.create("SequentialContainer")
        attachChildren(area, "Items", listOf(loop))
        attachChildren(loop, "Items", listOf(SequenceCatalog.create("TakeExposure")))
        assertTrue(requiresEquipment(plan))
        loop.fields["Status"] = NinaValue.Num(SEQUENCE_STATUS_DISABLED.toDouble(), true)
        assertFalse(requiresEquipment(plan))
        attachChildren(area, "Items", listOf(SequenceCatalog.create("ParkScope"))) // Not executable on mobile.
        assertFalse(requiresEquipment(plan))
        val trigger = SequenceCatalog.create("DitherAfterExposures")
        attachChildren(plan, "Triggers", listOf(trigger))
        assertTrue(requiresEquipment(plan))
        trigger.fields["Status"] = NinaValue.Num(SEQUENCE_STATUS_DISABLED.toDouble(), true)
        assertFalse(requiresEquipment(plan))
    }

    @Test fun failedForegroundAcquisitionOrReleasePublishesTerminalManifestAndUnlocks() = runBlocking {
        for (after in listOf(false, true)) {
            val virtual = VirtualSequenceHardware()
            val sessions = temporary.newFolder("sessions-$after")
            val sequence = SequenceRuntime(temporary.root, sessions, this, virtual, virtual, runLifetime = { run ->
                if (after) run()
                error("foreground unavailable")
            })
            sequence.start()
            val terminal = withTimeout(8_000) { sequence.state.first { it.phase == SequencePhase.Failed } }
            assertFalse(sequence.locked.value)
            assertEquals(if (after) 1 else 0, terminal.framesDone)
            val manifest = JSONObject(sessions.listFiles()!!.single().resolve("session.json").readText())
            assertEquals("Failed", manifest.getString("phase"))
            assertEquals(terminal.framesDone, manifest.getJSONArray("frames").length())
            assertFalse(SequenceRuntime(temporary.root, sessions, this, virtual).restoreInterruptedSession())
        }
    }
}
