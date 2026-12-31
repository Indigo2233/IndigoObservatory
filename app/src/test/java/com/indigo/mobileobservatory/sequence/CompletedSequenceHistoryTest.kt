package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.remote.RemoteFileRepository
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CompletedSequenceHistoryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val captures get() = temporary.root.resolve("captures")
    private val sessions get() = captures.resolve("Sequences")
    private val templates get() = temporary.root.resolve("templates")

    private fun CoroutineScope.editorRuntime(): SequenceRuntime {
        val virtual = VirtualSequenceHardware()
        val camera = object : SequenceHardware by virtual {
            override suspend fun takeExposure(
                seconds: Double, gain: Int, offset: Int, destDir: File, binning: Int, imageType: String
            ): SessionFrame {
                val file = sequenceFitsFixture(destDir.resolve("light.fits"))
                return SessionFrame(file.name, "L", seconds, hfr = null, acquisition = FrameAcquisition(simulated = true))
            }

            override suspend fun autofocus(destDir: File) = AutofocusRun(10, null, "L", 1200, 2.0, emptyList())
        }
        return SequenceRuntime(templates, sessions, this, camera, virtual).apply {
            updateDraft(SimpleSequenceDraft("M42", 5.5, -5.0, listOf(
                SimpleExposureRow(null, 45.5, 100, 10, 1)
            ), autofocusBefore = true))
        }
    }

    private suspend fun SequenceRuntime.completeRun(): SequenceFrameArchive {
        start()
        val result = withTimeout(8_000) { state.first { it.phase != SequencePhase.Running } }
        assertEquals(result.message, SequencePhase.Completed, result.phase)
        assertEquals(1, frames.value.size)
        assertEquals(1, autofocus.value.size)
        return requireNotNull(localArchive())
    }

    private fun SequenceRuntime.assertDetached() {
        assertEquals(SequencePhase.Idle, state.value.phase)
        assertNull(localArchive())
        assertTrue(frames.value.isEmpty())
        assertTrue(autofocus.value.isEmpty())
    }

    @Test
    fun modeSwitchAndRealEditsDetachOnlyTheFinishedRunAndKeepItsFiles() = runBlocking {
        val runtime = editorRuntime()
        runtime.importSimpleDraft()
        runtime.setMode(SequenceEditorMode.Simple)
        val archive = runtime.completeRun()
        val original = archive.frames.single()
        val file = requireNotNull(archive.resolve(original.frameId))
        runtime.setMode(SequenceEditorMode.Simple)
        runtime.updateDraft(runtime.draft.value)
        assertFalse(runtime.replaceTarget("simple:99", "M31", 0.7, 41.0))
        assertEquals(archive.runId, runtime.localArchive()?.runId)
        runtime.setMode(SequenceEditorMode.Advanced)
        runtime.assertDetached()
        val index = CompletedSequenceIndex(captures, { runtime })
        assertEquals(file, index.resolve(index.list().single().id)?.resolve(original.frameId))

        val advanced = runtime.completeRun()
        runtime.editSequence { false }
        runtime.undoEdit()
        assertEquals(advanced.runId, runtime.localArchive()?.runId)
        runtime.editSequence { root ->
            root.fields["Name"] = NinaValue.Text("Updated")
            true
        }
        runtime.assertDetached()
        runtime.completeRun()
        runtime.undoEdit()
        runtime.assertDetached()
        runtime.completeRun()
        runtime.redoEdit()
        runtime.assertDetached()
        assertEquals("Updated", runtime.currentDocument().textField("Name"))
    }

    @Test
    fun skyMapDraftChangesAndImportCannotDisplayTheLastRunsCounts() = runBlocking {
        val changes: List<SequenceRuntime.() -> Unit> = listOf(
            { addTarget("M31", 0.7, 41.0) },
            { assertTrue(replaceTarget("simple:primary", "M31", 0.7, 41.0)) },
            { addMosaic(SequenceMosaicPlan("M31", 0.7, 41.0, 0.0, 1, 1, 10,
                panels = listOf(SequenceMosaicPanel(1, 0, 0, 0.7, 41.0)))) },
            { importSimpleDraft() }
        )
        for (change in changes) {
            val runtime = editorRuntime()
            runtime.completeRun()
            runtime.change()
            runtime.assertDetached()
        }
    }

    @Test
    fun latestInterruptedRunRejectsIncompleteOrTemporaryFilesAndKeepsCommittedOrphans() = runBlocking {
        val directory = sessions.resolve("current").apply { mkdirs() }
        val manifest = directory.resolve("session.json")
        val rows = JSONArray().put(JSONObject().put("name", "missing.fits").put("exposureSeconds", 30.0))
        val root = SimpleSequenceDraft("M42", 5.5, -5.0, listOf(SimpleExposureRow(null, 30.0, 100, 10, 3)))
        val source = JSONObject().put("phase", "Running").put("frames", rows).put("autofocus", JSONArray())
            .put("sequence", JSONObject(root.toNinaSequence().toJson())).toString()
        manifest.writeText(source)
        val committed = sequenceFitsFixture(directory.resolve("saved.fits"), "EXPOSURE")
        val alternate = sequenceFitsFixture(directory.resolve("legacy.FITS"))
        directory.resolve("truncated.fits").writeBytes(committed.readBytes().copyOf(2880))
        for (name in listOf(".hidden.fits", "writing.partial.fits", "autofocus/other.fits")) {
            sequenceFitsFixture(directory.resolve(name), "EXPOSURE")
        }
        val virtual = VirtualSequenceHardware()
        val runtime = SequenceRuntime(templates, sessions, this, virtual, virtual)
        assertTrue(runtime.restoreInterruptedSession())
        assertEquals(SequencePhase.Interrupted, runtime.state.value.phase)
        assertEquals(2, runtime.state.value.framesDone)
        val archive = requireNotNull(runtime.localArchive())
        assertEquals(3, archive.frames.size)
        assertFalse(archive.frames.first().available)
        assertEquals("missing.fits", archive.frames.first().name)
        for (file in listOf(committed, alternate)) {
            val frame = archive.frames.single { it.name == file.name }
            assertEquals("unmeasured", frame.measurement)
            assertNull(frame.instructionId)
            assertEquals(file.canonicalFile, archive.resolve(frame.frameId))
        }
        assertNull(runtime.remainingDraft.value)
        assertTrue(CompletedSequenceIndex(captures, { runtime }).list().isEmpty())
        assertEquals(source, manifest.readText())
    }

    @Test
    fun remainingDraftAndItsNewRunKeepTheOriginalCheckpointSeparatelyReadable() = runBlocking {
        val virtual = VirtualSequenceHardware()
        val issuedSecond = CompletableDeferred<Unit>()
        val supplementalIssued = CompletableDeferred<Unit>()
        val finishSupplement = CompletableDeferred<Unit>()
        var exposures = 0
        val camera = object : SequenceHardware by virtual {
            override suspend fun takeExposure(
                seconds: Double, gain: Int, offset: Int, destDir: File, binning: Int, imageType: String
            ): SessionFrame {
                when (++exposures) {
                    2 -> {
                        issuedSecond.complete(Unit)
                        awaitCancellation()
                    }
                    3 -> {
                        supplementalIssued.complete(Unit)
                        finishSupplement.await()
                    }
                }
                return virtual.takeExposure(seconds, gain, offset, destDir, binning, imageType)
            }
        }
        val parent = SupervisorJob()
        var runtime = SequenceRuntime(templates, sessions, CoroutineScope(coroutineContext + parent), camera, virtual)
        val index = CompletedSequenceIndex(captures, { runtime })
        val remote = RemoteFileRepository(captures, null, { runtime })
        fun remoteGroups() = remote.list("captures", 0, 10, null).files
        val row = SimpleExposureRow(null, 0.2, 100, 10, 3, 2, 2)
        runtime.updateDraft(SimpleSequenceDraft("M42", 5.5, -5.0, listOf(row)))
        try {
            runtime.start()
            withTimeout(8_000) { issuedSecond.await() }
            assertEquals(1, runtime.frames.value.size)
            assertTrue(index.list().isEmpty())
            assertTrue(remoteGroups().isEmpty())
        } finally {
            parent.cancelAndJoin()
        }
        val directory = sessions.listFiles()!!.single()
        val manifest = directory.resolve("session.json")
        val ledger = directory.resolve("exposure-starts.json")
        val originalManifest = manifest.readBytes()
        val originalLedger = ledger.readBytes()
        assertEquals("Running", JSONObject(manifest.readText()).getString("phase"))

        fun reboot() = SequenceRuntime(templates, sessions, this, camera, virtual)
        runtime = reboot()
        assertTrue(index.list().isEmpty()) // The newest checkpoint is reserved even before restoration.
        assertTrue(runtime.restoreInterruptedSession())
        val frame = runtime.frames.value.single()
        val original = directory.resolve(frame.name).canonicalFile
        assertEquals(original, runtime.localArchive()?.resolve(frame.frameId))
        assertTrue(index.list().isEmpty())
        assertTrue(remoteGroups().isEmpty())
        assertTrue(runtime.unconfirmedExposure.value)
        assertTrue(runtime.prepareRemainingDraft())
        assertEquals(1, runtime.draft.value.rows.single().count)
        assertNull(runtime.localArchive())
        val snapshot = index.list().single()
        assertTrue(snapshot.historyOnly)
        assertEquals("Running", snapshot.originalPhase)
        assertTrue(CompletedSequenceIndex.isGroupId(snapshot.id))
        assertFalse(CompletedSequenceIndex.isReviewGroupId(snapshot.id))
        assertEquals(original, index.resolve(snapshot.id)?.resolve(frame.frameId))
        assertEquals(original, index.resolveCover(snapshot.id))
        assertEquals(snapshot, remoteGroups().single().archive)
        assertEquals(original, remote.completedSequences.resolve(snapshot.id)?.resolve(frame.frameId))
        assertNull(remote.find(snapshot.id))
        assertNull(remote.findByFile(original, "captures"))
        assertNull(remote.registerTransient(original))
        assertArrayEquals(originalManifest, manifest.readBytes())
        assertArrayEquals(originalLedger, ledger.readBytes())

        // A restart before the follow-up was launched returns the checkpoint
        // to the editor. No previous browser or thumbnail handle can bypass it.
        runtime = reboot()
        assertFalse(index.isCurrent(snapshot.id))
        assertNull(index.resolve(snapshot.id))
        assertNull(index.resolveCover(snapshot.id))
        assertNull(remote.completedSequences.resolve(snapshot.id))
        assertTrue(runtime.restoreInterruptedSession())
        assertEquals(original, runtime.localArchive()?.resolve(frame.frameId))
        assertTrue(runtime.prepareRemainingDraft())
        assertEquals(snapshot, index.list().single())
        runtime.start()
        try {
            withTimeout(8_000) { supplementalIssued.await() }
            assertEquals(snapshot, index.list().single())
            assertEquals(snapshot, remoteGroups().single().archive)
            assertEquals(original, index.resolve(snapshot.id)?.resolve(frame.frameId))
        } finally {
            finishSupplement.complete(Unit)
        }
        val finished = withTimeout(8_000) {
            runtime.state.first { it.phase == SequencePhase.Completed || it.phase == SequencePhase.Failed }
        }
        assertEquals(SequencePhase.Completed, finished.phase)
        assertEquals(3, exposures)
        assertEquals(2, sessions.listFiles()!!.size)
        val after = index.list()
        assertEquals(2, after.size)
        assertEquals(snapshot, after.single { it.historyOnly })
        val supplemental = after.single { !it.historyOnly }
        assertTrue(CompletedSequenceIndex.isReviewGroupId(supplemental.id))
        val archive = requireNotNull(index.resolve(supplemental.id))
        assertNotEquals(directory.canonicalFile, archive.directory)
        assertNotEquals(frame.frameId, archive.frames.single().frameId)
        assertNull(archive.resolve(frame.frameId))

        runtime = reboot()
        assertFalse(runtime.restoreInterruptedSession())
        val rebuilt = CompletedSequenceIndex(captures, { runtime })
        assertEquals(after.toSet(), rebuilt.list().toSet())
        assertEquals(after.toSet(), remoteGroups().map { it.archive }.toSet())
        assertEquals(original, rebuilt.resolve(snapshot.id)?.resolve(frame.frameId))
        assertArrayEquals(originalManifest, manifest.readBytes())
        assertArrayEquals(originalLedger, ledger.readBytes())
    }

    @Test
    fun detachedInterruptedAndPausedSessionsRetainOnlyCompleteUnlistedFrames() = runBlocking {
        fun checkpoint(phase: String, modified: Long, rows: JSONArray = JSONArray()): File {
            val dir = sessions.resolve(phase).apply { mkdirs() }
            val data = JSONObject().put("phase", phase).put("frames", rows)
                .put("sequence", JSONObject().put("Name", "M42"))
            dir.resolve("session.json").apply {
                writeText(data.toString())
                assertTrue(setLastModified(modified))
            }
            return dir
        }
        val orphan = sequenceFitsFixture(checkpoint("Interrupted", 1000).resolve("committed.fits"))
        val paused = checkpoint("Paused", 2000, JSONArray().put(JSONObject().put("name", "malformed.fits")))
        val last = sequenceFitsFixture(paused.resolve("last.fits"))
        sequenceFitsFixture(paused.resolve("malformed.fits"))
        sequenceFitsFixture(paused.resolve("autofocus/other.fits"))
        sequenceFitsFixture(paused.resolve(".hidden.fits"))
        sequenceFitsFixture(paused.resolve("writing.partial.fits"))
        paused.resolve("truncated.fits").writeBytes(last.readBytes().copyOf(2880))
        sequenceFitsFixture(checkpoint("Unknown", 3000).resolve("unknown.fits"))
        sequenceFitsFixture(checkpoint("Running", 4000).resolve("current.fits"))

        var runtime: SequenceRuntime? = null
        val index = CompletedSequenceIndex(captures, { runtime })
        assertTrue(index.list().isEmpty())
        val virtual = VirtualSequenceHardware()
        runtime = SequenceRuntime(templates, sessions, this, virtual, virtual)
        val groups = index.list().associateBy { it.originalPhase }
        assertEquals(setOf("Interrupted", "Paused"), groups.keys)
        for ((phase, expected) in listOf("Interrupted" to orphan, "Paused" to last)) {
            val group = groups.getValue(phase)
            assertTrue(group.historyOnly)
            assertFalse(CompletedSequenceIndex.isReviewGroupId(group.id))
            val archive = requireNotNull(index.resolve(group.id))
            val frame = archive.frames.single()
            assertEquals("unmeasured", frame.measurement)
            assertEquals(expected.canonicalFile, archive.resolve(frame.frameId))
            assertEquals(expected.canonicalFile, index.resolveCover(group.id))
        }
        // Losing ownership during a slow browse must also invalidate rows
        // already read at the beginning of that same browse.
        var initial = true
        val switching = CompletedSequenceIndex(captures, {
            if (initial) runtime.also { initial = false } else null
        })
        assertTrue(switching.list().isEmpty())
        runtime = null
        assertFalse(index.isCurrent(groups.getValue("Paused").id))
        assertTrue(index.list().isEmpty())
    }
}
