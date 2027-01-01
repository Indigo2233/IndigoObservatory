package com.indigo.mobileobservatory.stacking

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.media.MediaUsageRegistry
import com.indigo.mobileobservatory.quality.starRevision
import com.indigo.mobileobservatory.recording.FITSWriter
import com.indigo.mobileobservatory.recording.FitsSubframe
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FitsDraftHandoffTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun member(id: String, file: File) =
        FitsDraftMember(id, file, requireNotNull(file.starRevision()))

    private fun light(id: Int, type: String = "LIGHT", value: Int = id, width: Int = 32,
                      exposure: Float = 5f, filter: String? = null, height: Int = 24,
                      subframe: FitsSubframe? = null, window: Roi? = null): FitsDraftMember {
        val file = temporary.newFile("frame-$id.fits")
        val source = FrameData(ByteArray(width * height) { value.toByte() }, width, height, PixelFormat.MONO8,
            id.toLong(), id.toLong())
        FITSWriter().write(file, source, exposure, 100f, cameraName = "Fixture", imageType = type,
            filterName = filter, subframe = subframe, recordingCrop = window)
        return member("id-$id", file)
    }

    private fun touch(member: FitsDraftMember) {
        assertTrue(member.file.setLastModified(member.file.lastModified() + 10_000))
        assertNotEquals(member.revision, member.file.starRevision())
    }

    private class Workspace {
        val monitor = Any()
        var workspace = FitsDraftWorkspace(0, false, StackTarget.PLANETARY, DemosaicAlgorithm.BILINEAR, emptyMap())
        var selected = CalibrationSelection()
        var active = false
        var allowed = true
        var sourceCurrent = true
        var recording: File? = null
        var now = 100L
        var onClock = {}
        var onStage = {}
        var stageCount = 0
        var discardCount = 0
        var installs = 0
        var installed: FitsDraftManifest? = null
        var source: StackSourceInfo? = null
        val handoff = FitsDraftHandoff(
            monitor, { if (active) null else workspace }, { selected }, { it == recording },
            stage = { manifest, algorithm, calibration, check ->
                check(!Thread.holdsLock(monitor))
                val files = manifest.files
                val info = FitsSequenceStackSource(files.first(), files, "approved", algorithm, null, 1,
                    StackTarget.DEEP_SKY, calibration, check).use { it.info }
                stageCount++
                onStage()
                info
            },
            install = { manifest, info ->
                check(Thread.holdsLock(monitor))
                installs++
                installed = manifest
                source = info
                workspace = workspace.copy(generation = workspace.generation + 1, occupied = true,
                    target = StackTarget.DEEP_SKY)
            },
            discard = { discardCount++ },
            now = { onClock(); now }
        )

        suspend fun prepare(members: List<FitsDraftMember>) = handoff.prepare(members) { allowed }
        suspend fun confirm(token: String, members: List<FitsDraftMember>, replace: Boolean = false) =
            handoff.confirm(token, members, replace, FitsDraftCommit({
                check(!Thread.holdsLock(monitor))
                sourceCurrent
            }) { install -> install(); true }) { allowed }

        suspend fun submit(members: List<FitsDraftMember>) {
            val pending = prepare(members)
            assertEquals("prepared", pending.status)
            assertEquals("ready", confirm(requireNotNull(pending.token), members).status)
        }

        fun reader() = requireNotNull(installed).openSource(
            "approved", workspace.algorithm, null, 1, StackTarget.DEEP_SKY, selected, { it == recording }, {}
        )
    }

    @Test fun reviewedFtsExtensionCanOpenInTheStackReader() = runBlocking {
        val workspace = Workspace()
        val file = light(1).file.copyTo(File(temporary.root, "review.fts"))
        workspace.submit(listOf(member("review", file)))
        workspace.reader().use { assertEquals(1L, it.frameCount) }
    }

    @Test fun refusalAtPublicationDiscardsOnlyTheNewPreviewAndConsumesItsTicket() = runBlocking {
        val workspace = Workspace()
        val members = listOf(light(1))
        val token = requireNotNull(workspace.prepare(members).token)
        val result = workspace.handoff.confirm(token, members, false, FitsDraftCommit({ true }) {
            assertTrue(Thread.holdsLock(workspace.monitor))
            false
        }) { true }
        assertEquals("stale", result.status)
        assertEquals(1, workspace.stageCount)
        assertEquals(1, workspace.discardCount)
        assertEquals(0, workspace.installs)
        assertEquals("stale", workspace.confirm(token, members).status)
    }

    @Test fun changedSessionDuringStagingRejectsEvenUnmodifiedFiles() = runBlocking {
        val workspace = Workspace()
        val members = listOf(light(1))
        val token = requireNotNull(workspace.prepare(members).token)
        workspace.onStage = { workspace.sourceCurrent = false }
        assertEquals("stale", workspace.confirm(token, members).status)
        assertEquals(1, workspace.discardCount)
        assertEquals(0, workspace.installs)
    }

    @Test fun sameSizeInPlaceRewriteWithPreservedTimeInvalidatesApprovalAndAnOpenReader() = runBlocking {
        val workspace = Workspace()
        val original = light(1)
        val file = original.file
        val size = file.length()
        val time = file.lastModified()
        val ticket = requireNotNull(workspace.prepare(listOf(original)).token)
        fun overwrite(value: Int) {
            RandomAccessFile(file, "rw").use { input ->
                input.seek(2880L)
                input.write(value)
            }
            assertTrue(file.setLastModified(time))
            assertEquals(time, file.lastModified())
            assertEquals(size, file.length())
        }
        overwrite(98)
        val refused = workspace.confirm(ticket, listOf(original))
        assertEquals("failed", refused.status)
        assertEquals(FitsDraftFailure(original.frameId, "source_changed"), refused.failures.single())
        assertEquals(0, workspace.installs)
        workspace.submit(listOf(member("replacement", file)))
        workspace.reader().use { reader ->
            overwrite(55)
            val failure = runCatching { reader.readFrame(0) }.exceptionOrNull()
            assertTrue(failure is FitsDraftRejected)
            assertEquals("source_changed", failure?.message)
        }
    }

    @Test fun realReaderUsesApprovedOrderFromSixtyFramesAndNeverExpandsOrEditsTheDirectory() = runBlocking {
        val all = (1..60).map { light(it, exposure = it.toFloat(), filter = if (it <= 30) "L" else "R") }
        val original = all.associate { it.file to it.file.readBytes() }
        val kept = listOf(all[36], all[34], all[58], all[0])
        val workspace = Workspace()
        val input = kept.toMutableList()
        val result = workspace.prepare(input)
        assertEquals("prepared", result.status)
        assertNull(workspace.source)
        assertEquals(0, workspace.stageCount)
        input.clear()
        val token = requireNotNull(result.token)
        assertEquals("ready", workspace.confirm(token, kept).status)
        assertEquals(kept.map { it.file }, workspace.source!!.fitsFiles)
        assertEquals("stale", workspace.confirm(token, kept, true).status)
        assertEquals(1, workspace.installs)
        val extra = temporary.newFile("new-unselected.fits")
        workspace.reader().use { reader ->
            assertEquals(4L, reader.frameCount)
            assertEquals(kept.first().file, reader.info.file)
            assertTrue(MediaUsageRegistry.isInUse(temporary.root))
            assertTrue(MediaUsageRegistry.isInUse(kept.first().file))
            assertFalse(MediaUsageRegistry.isInUse(all[35].file))
            assertFalse(MediaUsageRegistry.isInUse(extra))
            for ((index, code) in listOf(37, 35, 59, 1).withIndex()) {
                val image = reader.readFrame(index.toLong())
                assertEquals(code / 255.0, image.pixels.first().toDouble(), 1e-6)
                assertEquals(code.toDouble(), reader.exposureSeconds(index.toLong()), 1e-6)
            }
            reader.verifyDraft()
        }
        assertFalse(MediaUsageRegistry.isInUse(temporary.root))
        assertFalse(MediaUsageRegistry.isInUse(kept.first().file))
        for ((file, bytes) in original) assertArrayEquals(bytes, file.readBytes())
    }

    @Test fun preflightReportsAllInvalidMembersByIdWithoutDroppingOrReorderingAny() = runBlocking {
        val a = light(1)
        val changed = light(3).also(::touch)
        val broken = light(4).file.apply { RandomAccessFile(this, "rw").use { it.setLength(2881) } }
        val other = temporary.newFile("view.jpg").apply { writeText("display") }
        val busy = light(9)
        val workspace = Workspace().apply { recording = busy.file }
        assertEquals("empty", workspace.prepare(emptyList()).failures.single().reason)
        val result = workspace.prepare(listOf(a, light(2).copy(frameId = a.frameId), changed,
            member("broken", broken), light(5, type = "DARK"), light(6, type = "MASTER FLAT"),
            light(7, width = 16), member("view", other), busy, a.copy(frameId = "alias")))
        assertEquals("failed", result.status)
        assertNull(result.token)
        assertEquals(listOf("duplicate", "source_changed", "invalid_fits", "not_light", "not_light",
            "layout_mismatch", "unsupported", "recording_active", "duplicate"), result.failures.map { it.reason })
        assertEquals(listOf("id-1", "id-3", "broken", "id-5", "id-6", "id-7", "view", "id-9", "alias"),
            result.failures.map { it.frameId })
        assertEquals(0, workspace.installs)
        assertFalse(MediaUsageRegistry.isInUse(temporary.root))
    }

    @Test fun readoutAndTrackingOriginsSurviveMasterReloadAndGateEveryDraftMember() = runBlocking {
        val readout = FitsSubframe(Roi(0, 0, 128, 128), 1)
        val window = Roi(0, 0, 64, 64)
        fun shot(id: Int, role: String = "LIGHT", roi: FitsSubframe? = readout, crop: Roi? = window) =
            light(id, type = role, value = 120, width = 64, height = 64, subframe = roi, window = crop)
        val first = shot(1)
        val variants = listOf(
            shot(2, roi = FitsSubframe(Roi(128, 0, 128, 128), 1)),
            shot(3, roi = FitsSubframe(Roi(0, 128, 128, 128), 1)),
            shot(4, roi = readout.copy(scale = 2)),
            shot(5, crop = Roi(32, 0, 64, 64)),
            shot(6, crop = Roi(0, 32, 64, 64)),
            shot(7, roi = null), shot(8, crop = null), shot(9, roi = null, crop = null)
        )
        val workspace = Workspace()
        val files = listOf(first) + variants
        assertEquals(variants.map { FitsDraftFailure(it.frameId, "layout_mismatch") },
            workspace.prepare(files).failures)
        val library = CalibrationLibrary(temporary.newFolder("masters"))
        for (type in listOf(CalibrationType.DARK, CalibrationType.FLAT)) {
            val calibration = shot(100 + type.ordinal, type.name)
            val master = FitsCalibrationInput.build(type, listOf(calibration.file), "crop",
                null, 16L * 1024 * 1024, {}, { _, _ -> })
            val restored = library.load(library.save(master).id)
            assertEquals(master.descriptor.capture, restored.descriptor.capture)
            workspace.selected = if (type == CalibrationType.DARK) CalibrationSelection(dark = restored)
                else CalibrationSelection(flat = restored)
            assertEquals(variants.map { FitsDraftFailure(it.frameId, "calibration_mismatch") },
                workspace.prepare(files).failures)
            assertEquals(0, workspace.installs)
        }
        workspace.submit(listOf(first))
        workspace.reader().use { assertEquals(120f / 255f, it.readFrame(0).pixels.first(), 1e-6f) }
    }

    @Test fun calibrationMismatchOnALaterFrameAndRecordingDirectoryAreRejected() = runBlocking {
        val dark = FitsCalibrationInput.build(CalibrationType.DARK, listOf(light(1, type = "DARK").file),
            "dark", null, 16L * 1024 * 1024, {}, { _, _ -> })
        val workspace = Workspace().apply { selected = CalibrationSelection(dark = dark) }
        val members = listOf(light(2), light(3, exposure = 9f))
        assertEquals(FitsDraftFailure("id-3", "calibration_mismatch"), workspace.prepare(members).failures.single())
        workspace.recording = temporary.root
        assertTrue(workspace.prepare(members).failures.all { it.reason == "recording_active" })
        workspace.recording = null
        workspace.selected = CalibrationSelection()
        workspace.submit(members)
        workspace.selected = CalibrationSelection(dark = dark)
        val error = assertThrows(FitsDraftRejected::class.java) { workspace.reader().close() }
        assertEquals("calibration_mismatch", error.result.failures.single().reason)
        assertFalse(MediaUsageRegistry.isInUse(temporary.root))
    }

    @Test fun replacementRequiresTheSameTokenAndExplicitConfirmationEvenForAnUnstartedDraft() = runBlocking {
        val workspace = Workspace()
        val old = listOf(light(1))
        val next = listOf(light(2))
        workspace.submit(old)
        val conflict = workspace.prepare(next)
        assertEquals("conflict", conflict.status)
        val token = requireNotNull(conflict.token)
        assertEquals("conflict", workspace.confirm(token, next).status)
        assertEquals(old, workspace.installed!!.members)
        assertEquals(1, workspace.stageCount)
        assertTrue(workspace.handoff.cancel(token))
        assertEquals("stale", workspace.confirm(token, next, true).status)
        val fresh = requireNotNull(workspace.prepare(next).token)
        assertEquals("ready", workspace.confirm(fresh, next, true).status)
        assertEquals(next, workspace.installed!!.members)
    }

    @Test fun cancellationDuringTicketIssuanceDoesNotExhaustThePendingSlots() = runBlocking {
        val workspace = Workspace()
        val members = listOf(light(1), light(2))
        repeat(8) {
            val request = async(start = CoroutineStart.LAZY) { workspace.prepare(members) }
            var clocks = 0
            workspace.onClock = { if (++clocks == 3) request.cancel() }
            request.start()
            request.join()
            assertTrue(request.isCancelled)
        }
        workspace.onClock = {}
        assertEquals("prepared", workspace.prepare(members).status)
    }

    @Test fun changeOfOrderIdentityPathRevisionOrWorkspaceInvalidatesTheConfirmation() = runBlocking {
        val members = listOf(light(1), light(2))
        val other = light(3)
        val workspace = Workspace()
        for (replacement in listOf(members.reversed(), members.take(1), members + other,
            listOf(members.first(), members.last().copy(frameId = "other")),
            listOf(members.first(), other.copy(frameId = members.last().frameId)),
            listOf(members.first(), members.last().copy(revision = "other")))) {
            val token = requireNotNull(workspace.prepare(members).token)
            assertEquals("stale", workspace.confirm(token, replacement).status)
            assertEquals("stale", workspace.confirm(token, members).status)
        }
        val token = requireNotNull(workspace.prepare(members).token)
        workspace.workspace = workspace.workspace.copy(generation = 9)
        assertEquals("stale", workspace.confirm(token, members).status)
        val expiring = requireNotNull(workspace.prepare(members).token)
        workspace.now += 300_001
        assertEquals("stale", workspace.confirm(expiring, members).status)
        assertEquals(0, workspace.stageCount)
        assertEquals(0, workspace.installs)
    }

    @Test fun activeWorkOrLostAuthorizationCanNeverBeReplacedEvenAfterStaging() = runBlocking {
        val old = listOf(light(1))
        val next = listOf(light(2))
        val workspace = Workspace()
        workspace.submit(old)
        workspace.active = true
        assertEquals("busy", workspace.prepare(next).status)
        workspace.active = false
        val token = requireNotNull(workspace.prepare(next).token)
        workspace.onStage = { workspace.active = true }
        assertEquals("busy", workspace.confirm(token, next, true).status)
        assertTrue(workspace.active)
        workspace.active = false
        val revoked = requireNotNull(workspace.prepare(next).token)
        workspace.onStage = { workspace.allowed = false }
        assertEquals("cancelled", workspace.confirm(revoked, next, true).status)
        assertEquals(old, workspace.installed!!.members)
        assertEquals(1, workspace.installs)
        assertEquals(2, workspace.discardCount)
        assertFalse(MediaUsageRegistry.isInUse(temporary.root))
    }

    @Test fun changedMemberFailsAtConfirmationAtStartAndDuringActualRead() = runBlocking {
        val first = light(1)
        var second = light(2)
        val workspace = Workspace()
        val pending = requireNotNull(workspace.prepare(listOf(first, second)).token)
        touch(second)
        val failure = workspace.confirm(pending, listOf(first, second))
        assertEquals(FitsDraftFailure(second.frameId, "source_changed"), failure.failures.single())
        second = member(second.frameId, second.file)
        workspace.submit(listOf(first, second))
        workspace.reader().use { reader ->
            assertEquals(1.0 / 255, reader.readFrame(0).pixels.first().toDouble(), 1e-6)
            touch(second)
            assertThrows(FitsDraftRejected::class.java) { reader.readFrame(1) }
            assertThrows(FitsDraftRejected::class.java) { reader.exposureSeconds(1) }
            assertThrows(FitsDraftRejected::class.java) { reader.verifyDraft() }
        }
        val rejected = assertThrows(FitsDraftRejected::class.java) { workspace.reader().close() }
        assertEquals("source_changed", rejected.message)
        assertFalse(MediaUsageRegistry.isInUse(temporary.root))
    }

    @Test fun failureAndConcurrentCancellationNeverPublishAPartialDraft() = runBlocking {
        val members = listOf(light(1), light(2))
        val workspace = Workspace()
        val failed = requireNotNull(workspace.prepare(members).token)
        workspace.onStage = { error("preview read failed") }
        assertEquals("preview_failed", workspace.confirm(failed, members).failures.single().reason)
        val cancelled = requireNotNull(workspace.prepare(members).token)
        workspace.onStage = { assertTrue(workspace.handoff.cancel(cancelled)) }
        assertEquals("cancelled", workspace.confirm(cancelled, members).status)

        val entered = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val inUse = requireNotNull(workspace.prepare(members).token)
        workspace.onStage = { entered.countDown(); proceed.await(5, TimeUnit.SECONDS); Unit }
        val running = async(start = CoroutineStart.UNDISPATCHED) { workspace.confirm(inUse, members) }
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            assertEquals("busy", workspace.confirm(inUse, members).status)
            running.cancel()
        } finally {
            proceed.countDown()
            running.cancelAndJoin()
        }
        assertEquals("stale", workspace.confirm(inUse, members).status)
        assertEquals(0, workspace.installs)
        assertEquals(2, workspace.discardCount)
        assertFalse(MediaUsageRegistry.isInUse(temporary.root))
    }
}
