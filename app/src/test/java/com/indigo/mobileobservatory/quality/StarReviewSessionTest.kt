package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.recording.FitsSequenceWriter
import com.indigo.mobileobservatory.recording.FitsSubframe
import com.indigo.mobileobservatory.util.FitsHeaderParser
import com.indigo.mobileobservatory.sequence.*
import com.indigo.mobileobservatory.stacking.FitsDraftCommit
import com.indigo.mobileobservatory.stacking.FitsDraftMember
import com.indigo.mobileobservatory.stacking.FitsDraftResult
import com.indigo.mobileobservatory.stacking.FitsDraftFailure
import java.io.File
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StarReviewSessionTest {
    @Test fun cancellationBeforeRegistrationIsScopedToTheExactLeaseFrameAndRequest() {
        val gate = MeasurementCancellations()
        gate.cancel(1L, "a", "m")
        gate.check(2L, "a", "m")
        gate.check(1L, "b", "m")
        gate.check(1L, "a", "n")
        assertTrue(runCatching { gate.check(1L, "a", "m") }.exceptionOrNull() is java.util.concurrent.CancellationException)
    }

    @Test fun explicitOriginsDistinguishASubframeFromBayerPhaseOrUnknownCoverage() {
        fun crop(vararg cards: Pair<String, String>) =
            com.indigo.mobileobservatory.util.FitsHeader(mapOf(*cards), 2880L).hasSubframeOrigin()
        org.junit.Assert.assertTrue(crop("XORGSUBF" to "8"))
        org.junit.Assert.assertTrue(crop("YORGSUBF" to "32"))
        org.junit.Assert.assertFalse(crop("XORGSUBF" to "0", "XBAYROFF" to "1"))
        org.junit.Assert.assertFalse(crop())
        org.junit.Assert.assertTrue(previewFrameLabel(123, 43210000).matches(Regex("#123 · [0-9]{2}:[0-9]{2}:[0-9]{2}")))
    }

    @Test fun trackedRecordingKeepsCameraAndMovingWindowOriginsSeparate() {
        val dir = folder.newFolder("recording")
        val writer = FitsSequenceWriter(dir, subframe = FitsSubframe(Roi(0, 4, 32, 32), 2))
        writer.open()
        val frame = FrameData(ByteArray(64), 8, 8, PixelFormat.BAYER_RG8, 1, 0)
        writer.writeFrame(frame, recordingCrop = Roi(0, 0, 8, 8))
        writer.writeFrame(frame, recordingCrop = Roi(4, 2, 8, 8))
        writer.close()
        val first = FitsHeaderParser.read(dir.resolve("frame_000001.fits"))
        val next = FitsHeaderParser.read(dir.resolve("frame_000002.fits"))
        assertTrue(first.hasSubframeOrigin())
        assertEquals(4, next.intValue("INDGROIY"))
        assertEquals(2, next.intValue("INDGRSCL"))
        assertEquals(4, next.intValue("INDGWINX"))
        assertEquals(2, next.intValue("INDGWINY"))
        assertEquals("RGGB", next["BAYERPAT"])
        assertNotEquals(geometryStamp(null, first, null), geometryStamp(null, next, null))
    }

    @get:Rule val folder = TemporaryFolder()
    private val notes by lazy { StarReviewNotes(folder.newFolder("files"), folder.newFolder("cache")) }

    private class Drafts : ReviewDrafts {
        var issue: FitsDraftFailure? = null
        var beforeCommit: suspend () -> Unit = {}
        var staged: List<FitsDraftMember>? = null
        var confirmed: List<FitsDraftMember>? = null
        override suspend fun prepare(members: List<FitsDraftMember>, current: () -> Boolean): FitsDraftResult {
            check(current())
            issue?.let { return FitsDraftResult("failed", failures = listOf(it)) }
            staged = members
            return FitsDraftResult("conflict", "confirmation")
        }
        override suspend fun confirm(token: String, members: List<FitsDraftMember>, replace: Boolean,
            commit: FitsDraftCommit, current: () -> Boolean): FitsDraftResult {
            check(replace && token == "confirmation" && current() && staged == members)
            beforeCommit()
            if (!current()) return FitsDraftResult("cancelled")
            if (!commit.sourceCurrent() || !commit.publish { confirmed = members }) return FitsDraftResult("stale")
            return FitsDraftResult("ready")
        }
        override fun cancel(token: String) { staged = null }
    }

    private val drafts = Drafts()
    private val query = JSONObject().put("filters", JSONObject()).put("sort", "capture")
        .put("descending", false).put("keptOnly", false)

    private fun group(rows: List<StarReviewMember>) = StarReviewSession(6, StarReviewIndex(rows), notes, drafts) { true }

    private suspend fun StarReviewSession.call(
        action: String, data: JSONObject = JSONObject(), allowed: () -> Boolean = { true }
    ) = handle(data.put("key", key).put("action", action).put("query", query), allowed)

    private fun member(file: File, i: Int, targetId: String = "a", filter: String = "L"): StarReviewMember {
        val saved = SessionFrame(file.name, filter, 30.0, null, target = "M31", targetId = targetId,
            capturedAtMillis = Instant.parse("2026-01-14T15:30:00Z").plusSeconds(60L * i).toEpochMilli(),
            measurement = "unmeasured", frameId = "frame-$i", opticalSignature = "main",
            acquisition = FrameAcquisition(revision = file.starRevision(), zoneId = "Asia/Shanghai",
                bin = 1, camera = "Main", pixelFormat = "MONO16"))
        return StarReviewMember.build(file, "one-run", i, saved, notes)
    }

    @Test fun simultaneousThumbnailReadsNeverMixTwoMeasurementsOrAdoptAReplacement() = runBlocking {
        val file = folder.newFile("parallel.fits").also { writeStarFixture(it) }
        val row = member(file, 1)
        val session = group(listOf(row))
        fun report(count: Int) = JSONObject().put("version", StarQualityReader.VERSION)
            .put("status", "valid").put("validStars", count).put("coverage", count / 4).put("hfr", count / 10.0)
        val samples = listOf(report(12), report(36))
        row.update(samples.first())
        session.inspect(row.id).use { pin ->
            val start = CountDownLatch(1)
            val writer = async(Dispatchers.Default) {
                check(start.await(5, TimeUnit.SECONDS))
                repeat(2_000) { row.update(samples[it % 2]) }
            }
            start.countDown()
            repeat(2_000) {
                val read = requireNotNull(row.savedSummary())
                val stars = read.getInt("validStars")
                assertTrue(stars == 12 || stars == 36)
                assertEquals(stars / 4, read.getInt("coverage"))
                assertEquals(stars / 10.0, read.getDouble("hfr"), 0.0)
            }
            writer.await()
            assertEquals(12, requireNotNull(pin.summary).getInt("validStars"))
            assertEquals(36, requireNotNull(row.savedSummary()).getInt("validStars"))
            assertTrue(pin.matches())
            val time = file.lastModified()
            java.io.RandomAccessFile(file, "rw").use { it.seek(file.length() / 2); it.writeInt(0x12345678) }
            assertTrue(file.setLastModified(time))
            assertFalse(pin.matches())
            assertThrows(IllegalStateException::class.java) { session.inspect(row.id) }
        }
        session.close()
    }

    @Test fun historySelectionRequiresTheSameSnapshotAndOriginalMemberEvenIfMissing() {
        val frames = (1..60).map {
            SessionFrame("same.fits", "L", 30.0, null, frameId = "frame-$it", available = it != 36)
        }
        val archive = SequenceFrameArchive("group", folder.root, 912L, frames)
        fun history() = JSONObject().put("revision", 912L).put("count", 60)
        fun selected() = history().put("number", 36).put("frame", "frame-36")
        archive.requireReviewHistory(history())
        archive.requireReviewHistory(selected())
        for (stale in listOf(selected().put("revision", 913L), selected().put("count", 59),
            selected().put("number", 0), selected().put("number", 61),
            selected().put("number", 35), selected().put("frame", "same.fits"))) {
            assertThrows(IllegalArgumentException::class.java) { archive.requireReviewHistory(stale) }
        }
    }

    @Test fun sameNameDifferentTargetNodesRequireAGroupBeforeCreatingOneStack() = runBlocking {
        val a = member(folder.newFile("a.fits").also { writeStarFixture(it) }, 1)
        val b = member(folder.newFile("b.fits").also { writeStarFixture(it) }, 2, "another")
        val session = group(listOf(a, b))
        query.put("keptOnly", true)
        val all = session.call("page", JSONObject().put("offset", 0))
        assertEquals(2, all.getJSONObject("options").getJSONArray("group").length())
        assertTrue(all.getBoolean("mixedGroups"))
        assertFalse(all.getBoolean("canSubmit"))
        val data = JSONObject().put("revision", all.getLong("revision")).put("replace", true)
        assertEquals("stale", session.call("submit", data).getString("status"))
        assertNull(drafts.confirmed)
        query.put("filters", JSONObject().put("group", b.row.getString("group")))
        assertTrue(session.call("page", JSONObject().put("offset", 0)).getBoolean("canSubmit"))
        assertEquals("stale", session.call("submit", data).getString("status"))
        assertEquals("conflict", session.call("submit", data.put("replace", false)).also {
            data.put("proposal", it.getString("proposal"))
        }.getString("status"))
        assertEquals("stale", session.call("submit", JSONObject(data.toString()).put("replace", true)
            .apply { remove("proposal") }).getString("status"))
        assertNull(drafts.confirmed)
        assertEquals("ready", session.call("submit", data.put("replace", true)).getString("status"))
        assertEquals(listOf(b.id), drafts.confirmed!!.map { it.frameId })
    }

    @Test fun preflightPinpointsTheOriginalMemberWithoutPublishingAPath() = runBlocking {
        val a = member(folder.newFile("a.fits").also { writeStarFixture(it) }, 1)
        val b = member(folder.newFile("b.fits").also { writeStarFixture(it) }, 36)
        val session = group(listOf(a, b))
        query.put("keptOnly", true)
        val page = session.call("page", JSONObject().put("offset", 0))
        drafts.issue = FitsDraftFailure(b.id, "layout_mismatch")
        val data = JSONObject().put("revision", page.getLong("revision")).put("replace", false)
        val result = session.call("submit", data)
        val issue = result.getJSONObject("issue")
        assertEquals("failed", result.getString("status"))
        assertEquals(36, issue.getInt("number"))
        assertEquals(b.id, issue.getString("id"))
        assertEquals("layout_mismatch", issue.getString("reason"))
        assertFalse(result.toString().contains("b.fits"))
        assertNull(drafts.confirmed)

        val gone = member(File(folder.root, "absent.fits"), 37)
        val other = group(listOf(a, gone))
        val missing = other.call("page", JSONObject().put("offset", 0))
        assertFalse(missing.getBoolean("canSubmit"))
        assertEquals(37, missing.getJSONObject("issue").getInt("number"))
        assertEquals("missing", missing.getJSONObject("issue").getString("reason"))
        other.call("mark", JSONObject().put("id", gone.id).put("excluded", true))
        assertTrue(other.call("page", JSONObject().put("offset", 0)).getBoolean("canSubmit"))
    }

    @Test fun sixtyLightsUseOneNightAndKeepTheExactApprovedSubset() = runBlocking {
        val source = folder.newFile("fixture.fits").also { writeStarFixture(it) }
        val rows = (1..60).map { i ->
            member(source.copyTo(File(folder.root, "$i.fits")), i, "a",
                if (i % 2 == 0) "L" else "R")
        }
        val session = group(rows)
        suspend fun page() = session.call("page", JSONObject().put("offset", 0))
        val first = page()
        assertEquals(60, first.getInt("kept"))
        assertEquals(1, first.getJSONObject("options").getJSONArray("group").length())
        assertEquals(listOf("2026-01-14"), first.getJSONObject("options").getJSONArray("night").strings())
        assertEquals(1800.0, first.getDouble("seconds"), 0.0)
        val row = rows[35]
        val mark = JSONObject().put("id", row.id)
        session.call("mark", mark.put("excluded", true))
        assertTrue(member(row.file!!, 36).excluded)
        assertEquals(59, page().getInt("kept"))
        assertEquals(60, page().getJSONArray("frames").length())
        session.call("mark", mark.put("excluded", false))
        assertEquals(60, page().getInt("kept"))
        session.call("mark", mark.put("excluded", true))
        query.put("keptOnly", true)
        val selected = page()
        assertEquals(59, selected.getInt("total"))
        val data = JSONObject().put("revision", first.getLong("revision")).put("replace", false)
        assertEquals("stale", session.call("submit", data).getString("status"))
        data.put("revision", selected.getLong("revision"))
        assertEquals("conflict", session.call("submit", data).also {
            data.put("proposal", it.getString("proposal"))
        }.getString("status"))
        assertNull(drafts.confirmed)
        assertEquals("ready", session.call("submit", data.put("replace", true)).getString("status"))
        assertEquals(rows.filterNot { it === row }.map { it.id }, drafts.confirmed!!.map { it.frameId })
        assertTrue(rows.all { it.valid() && it.file!!.readBytes().contentEquals(source.readBytes()) })
        query.put("keptOnly", false).put("filters", JSONObject().put("filter", "R"))
        assertEquals(30, page().getInt("kept"))
    }

    @Test fun losingAKeptLightRevealsItsOriginalRowAndLetsTheRestBeSubmitted() = runBlocking {
        val rows = (1..5).map { i -> member(folder.newFile("$i.fits").also { writeStarFixture(it) }, i) }
        val session = group(rows)
        suspend fun page() = session.call("page", JSONObject().put("offset", 0))
        query.put("keptOnly", true)
        val first = page()
        val submit = JSONObject().put("revision", first.getLong("revision")).put("replace", false)
        assertEquals("conflict", session.call("submit", submit).also {
            submit.put("proposal", it.getString("proposal"))
        }.getString("status"))
        val bad = rows[2]
        assertTrue(requireNotNull(bad.file).delete())
        val reply = session.call("submit", submit.put("replace", true))
        assertEquals("stale", reply.getString("status"))
        assertEquals(bad.id, reply.getJSONObject("issue").getString("id"))
        assertEquals(3, reply.getJSONObject("issue").getInt("number"))
        assertNull(drafts.staged)
        assertNull(drafts.confirmed)
        query.put("keptOnly", false)
        val refreshed = page()
        assertTrue(refreshed.getLong("revision") > first.getLong("revision"))
        val row = refreshed.getJSONArray("frames").getJSONObject(2)
        assertEquals(bad.id, row.getString("id"))
        assertFalse(row.getBoolean("available"))
        assertEquals("missing", row.getString("status"))
        assertFalse(refreshed.getBoolean("canSubmit"))
        session.call("mark", JSONObject().put("id", bad.id).put("excluded", true))
        query.put("keptOnly", true)
        val remaining = page()
        assertEquals(4, remaining.getInt("total"))
        submit.put("revision", remaining.getLong("revision")).put("replace", false)
        assertEquals("conflict", session.call("submit", submit).also {
            submit.put("proposal", it.getString("proposal"))
        }.getString("status"))
        assertEquals("ready", session.call("submit", submit.put("replace", true)).getString("status"))
        assertEquals(rows.filterNot { it === bad }.map { it.id }, drafts.confirmed!!.map { it.frameId })
    }

    @Test fun galleryMarksFollowTheSharedFileRevisionNotTheSelectionOrSequenceIdentity() = runBlocking {
        val file = folder.newFile("shared.fits").also { writeStarFixture(it) }
        val row = member(file, 36)
        val local = group(listOf(row))
        val remoteNotes = StarReviewNotes(folder.root.resolve("files"), folder.root.resolve("cache"))
        fun galleryRow() = StarReviewMember.build(File(folder.root, "./shared.fits"),
            reviewId(file.canonicalFile.parent), 1, null, remoteNotes)
        val entry = galleryRow()
        assertNotEquals(row.id, entry.id)
        assertEquals(row.markId, entry.markId)
        val remote = StarReviewSession(7, StarReviewIndex(listOf(entry)), remoteNotes, Drafts()) { true }
        val page = JSONObject().put("offset", 0)
        query.put("keptOnly", true)
        val stale = JSONObject().put("revision", local.call("page", page).getLong("revision")).put("replace", false)
        remote.call("mark", JSONObject().put("id", entry.id).put("excluded", true))
        assertEquals("stale", local.call("submit", stale).getString("status"))
        assertNull(drafts.staged)
        query.put("keptOnly", false)
        assertTrue(local.call("page", page).getJSONArray("frames").getJSONObject(0).getBoolean("excluded"))
        assertTrue(member(file, 36).excluded)
        file.appendBytes(byteArrayOf(0))
        assertFalse(galleryRow().excluded)
    }

    @Test fun unrelatedMarkCanBeWritingOrCommittedWhilePublishingThisGroup() {
        val version = notes.change.version
        val remote = StarReviewNotes(folder.root.resolve("files"), folder.root.resolve("cache"))
        val mine = setOf("in-my-group")
        val other = setOf("other")
        var count = 0
        remote.mark("other", true) {
            assertTrue(notes.publishIfUnchanged(version, mine) { count++ })
            assertFalse(notes.publishIfUnchanged(version, other) { count++ })
            true
        }
        assertTrue(notes.publishIfUnchanged(version, mine) { count++ })
        assertFalse(notes.publishIfUnchanged(version, other) { count++ })
        assertEquals(2, count)
    }

    @Test fun inFlightMarkBlocksPublicationEvenBeforeItsVersionIsVisible() = runBlocking {
        val row = member(folder.newFile("concurrent.fits").also { writeStarFixture(it) }, 1)
        val local = group(listOf(row))
        val remote = StarReviewNotes(folder.root.resolve("files"), folder.root.resolve("cache"))
        query.put("keptOnly", true)
        val data = JSONObject().put("revision", local.index.revision).put("replace", false)
        assertEquals("conflict", local.call("submit", data).also {
            data.put("proposal", it.getString("proposal"))
        }.getString("status"))
        val begin = CountDownLatch(1)
        val locked = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val writer = async(Dispatchers.IO) {
            check(begin.await(10, TimeUnit.SECONDS))
            remote.mark(row.markId, true) {
                locked.countDown()
                finish.await(10, TimeUnit.SECONDS)
            }
        }
        val version = notes.change.version
        drafts.beforeCommit = {
            begin.countDown()
            assertTrue(locked.await(10, TimeUnit.SECONDS))
            assertEquals(version, notes.change.version)
        }
        try {
            val reply = local.call("submit", data.put("replace", true))
            assertEquals("stale", reply.getString("status"))
            assertNull(drafts.confirmed)
            assertNull(drafts.staged)
        } finally { finish.countDown() }
        writer.await()
        assertTrue(notes.isExcluded(row.markId))
        assertEquals(0, local.call("page", JSONObject().put("offset", 0)).getInt("kept"))
    }

    @Test fun localAndRemoteReviewsRefreshSharedMarksAndRejectInFlightReplacement() = runBlocking {
        val a = folder.newFile("first.fits").also { writeStarFixture(it) }
        val b = a.copyTo(File(folder.root, "frame-36.fits"))
        val local = group(listOf(member(a, 1), member(b, 36)))
        val remoteNotes = StarReviewNotes(folder.root.resolve("files"), folder.root.resolve("cache"))
        val other = member(b, 36)
        val remote = StarReviewSession(7, StarReviewIndex(listOf(member(a, 1), other)), remoteNotes, Drafts()) { true }
        suspend fun mark(excluded: Boolean) {
            remote.call("mark", JSONObject().put("id", other.id).put("excluded", excluded))
        }
        suspend fun page() = local.call("page", JSONObject().put("offset", 0))
        var proposal: String? = null
        suspend fun submit(preview: JSONObject, replace: Boolean = false): String {
            val reply = local.call("submit", JSONObject().put("revision", preview.getLong("revision"))
                .put("replace", replace).put("proposal", if (replace) checkNotNull(proposal) else null))
            proposal = if (reply.has("proposal")) reply.getString("proposal") else null
            return reply.getString("status")
        }

        query.put("keptOnly", true)
        val both = page()
        assertEquals(2, both.getInt("kept"))
        mark(true)
        assertEquals("stale", submit(both))
        val one = page()
        assertEquals(1, one.getInt("kept"))
        assertTrue(one.getLong("revision") > both.getLong("revision"))
        assertEquals("conflict", submit(one))
        mark(false)
        assertEquals("stale", submit(one, replace = true))
        assertNull(drafts.staged)

        val restored = page()
        assertEquals(2, restored.getInt("kept"))
        assertEquals("conflict", submit(restored))
        drafts.beforeCommit = { mark(true) }
        assertEquals("stale", submit(restored, replace = true))
        assertNull(drafts.confirmed)
        assertNull(drafts.staged)
        drafts.beforeCommit = {}
        val updated = page()
        assertEquals(1, updated.getInt("kept"))
        assertEquals("conflict", submit(updated))
        assertEquals("ready", submit(updated, replace = true))
        assertEquals(listOf(a), drafts.confirmed!!.map { it.file })
    }

    @Test fun cancellationAndRevisionChangeCannotReuseDecisionsOrLaunchASecondJob() = runBlocking {
        val file = folder.newFile("raw.fits").also { writeStarFixture(it) }
        val a = member(file, 1)
        val b = member(file.copyTo(File(folder.root, "b.fits")), 2)
        val session = group(listOf(a, b))
        session.call("mark", JSONObject().put("id", a.id).put("excluded", true))
        val batch = session.call("begin")
        assertEquals(2, batch.getInt("total"))
        val token = batch.getString("batch")
        val next = JSONObject().put("batch", token).put("index", 0)
        assertEquals(1, session.call("next", next).getInt("done"))
        assertEquals("valid", a.status)
        assertTrue(a.excluded)
        session.stop(token)
        assertTrue(runCatching { session.call("next", next.put("index", 1)) }.isFailure)
        assertEquals("unmeasured", b.status)
        assertEquals("valid", member(file, 1).status)
        assertTrue(member(file, 1).excluded)
        val mark = JSONObject().put("id", b.id).put("excluded", true)
        assertTrue(runCatching { session.call("mark", mark) { false } }.isFailure)
        assertFalse(b.excluded)
        file.appendBytes(byteArrayOf(0))
        assertFalse(a.valid())
        assertTrue(runCatching { session.inspect(a.id) }.isFailure)
        val changed = member(file, 1)
        assertFalse(changed.excluded)
        assertEquals("unmeasured", changed.status)
        session.close()
        assertTrue(runCatching { session.call("begin") }.isFailure)
    }

    @Test fun dismissingAProposalFreesOnlyItsOwnDraftAndAnOldConfirmationCannotReplaceTheNext() = runBlocking {
        val row = member(folder.newFile("proposal.fits").also { writeStarFixture(it) }, 1)
        val session = group(listOf(row))
        query.put("keptOnly", true)
        suspend fun submit(id: String? = null) = session.call("submit", JSONObject()
            .put("revision", session.index.revision).put("replace", id != null).put("proposal", id))
        val first = submit().getString("proposal")
        assertNotEquals("confirmation", first)
        assertNotNull(drafts.staged)
        session.cancelReplacement(first)
        assertNull(drafts.staged)
        val second = submit().getString("proposal")
        assertNotEquals(first, second)
        session.cancelReplacement(first)
        assertEquals("stale", submit(first).getString("status"))
        assertNotNull(drafts.staged)
        assertNull(drafts.confirmed)
        val changed = session.call("submit", JSONObject().put("revision", session.index.revision + 1)
            .put("replace", true).put("proposal", second))
        assertEquals("stale", changed.getString("status"))
        assertNull(drafts.staged)
        assertEquals("ready", submit(submit().getString("proposal")).getString("status"))
        assertEquals(1, drafts.confirmed?.size)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun idleDeadlineOnlyExpiresRemoteGroupsAndReleasesTheirPendingDraft() = runTest {
        val row = member(folder.newFile("expire.fits").also { writeStarFixture(it) }, 1)
        val session = group(listOf(row))
        val local = StarReviewSession(StarInspectionService.LOCAL, StarReviewIndex(listOf(row)), notes, drafts) { true }
        local.expireWhenIdle(this, { testScheduler.currentTime }) { fail("local workspace expired") }
        session.expireWhenIdle(this, { testScheduler.currentTime }) { session.close() }
        advanceTimeBy(14 * 60_000L)
        query.put("keptOnly", true)
        assertEquals("conflict", session.call("submit", JSONObject().put("revision", session.index.revision)
            .put("replace", false)).getString("status"))
        advanceTimeBy(14 * 60_000L)
        assertTrue(session.current())
        assertNotNull(drafts.staged)
        advanceTimeBy(60_000L)
        runCurrent()
        assertFalse(session.current())
        assertTrue(runCatching { session.call("page", JSONObject().put("offset", 0)) }
            .exceptionOrNull() is NoSuchElementException)
        assertNull(drafts.staged)
        assertTrue(local.current())
        local.close()
    }

    @Test fun refreshRecoversALostLegacyBatchButCannotCancelATicketedBatch() = runBlocking {
        val row = member(folder.newFile("abandoned.fits").also { writeStarFixture(it) }, 1)
        val session = group(listOf(row))
        suspend fun page() = session.call("page", JSONObject().put("offset", 0)).getString("batchTicket")
        suspend fun mark() = session.call("mark", JSONObject().put("id", row.id).put("excluded", false))
        session.call("begin")
        assertTrue(runCatching { mark() }.isFailure)
        page()
        assertTrue(mark().getBoolean("ok"))
        val token = page()
        session.call("begin", JSONObject().put("batchTicket", token))
        page()
        assertTrue(runCatching { mark() }.isFailure)
        session.stop(token)
        assertTrue(mark().getBoolean("ok"))
    }

    @Test fun batchTicketsAreSingleUseEvenWhenStopOvertakesBeginOrItsReplyIsLost() = runBlocking {
        val row = member(folder.newFile("ticket.fits").also { writeStarFixture(it) }, 1)
        val session = group(listOf(row))
        suspend fun page(release: String? = null) = session.call("page",
            JSONObject().put("offset", 0).put("stopBatch", release)).getString("batchTicket")
        suspend fun begin(ticket: String) = session.call("begin",
            JSONObject().put("batchTicket", ticket)).getString("batch")
        suspend fun next(ticket: String) = session.call("next",
            JSONObject().put("batch", ticket).put("index", 0)).getInt("done")
        suspend fun mark(excluded: Boolean) = session.call("mark",
            JSONObject().put("id", row.id).put("excluded", excluded))

        val early = page()
        session.stop(early)
        assertTrue(runCatching { begin(early) }.isFailure)
        val lost = page()
        assertNotEquals(early, lost)
        assertEquals(lost, begin(lost))
        assertTrue(runCatching { mark(true) }.isFailure)
        // Simulate losing both the begin response and the first stop packet.
        val nextTicket = page(lost)
        assertNotEquals(lost, nextTicket)
        assertTrue(runCatching { next(lost) }.isFailure)
        assertEquals("unmeasured", row.status)
        mark(true)
        assertTrue(row.excluded)
        mark(false)
        query.put("keptOnly", true)
        val data = JSONObject().put("revision", session.index.revision).put("replace", false)
        assertEquals("conflict", session.call("submit", data).getString("status"))
        assertNotNull(drafts.staged)
        query.put("keptOnly", false)
        assertTrue(runCatching { begin(lost) }.isFailure)
        assertNotNull(drafts.staged)

        val current = page()
        assertEquals(current, begin(current))
        assertNull(drafts.staged)
        assertTrue(runCatching { begin(lost) }.isFailure)
        assertTrue(runCatching { begin(current) }.isFailure)
        assertTrue(runCatching { session.call("begin") }.isFailure)
        session.stop(lost)
        session.stop(early)
        page(lost)
        assertEquals(1, next(current))
        assertTrue(runCatching { begin(current) }.isFailure)
        assertEquals("valid", row.status)
        assertFalse(row.excluded)
    }

    @Test fun groupChangeAndLateStopsCannotClaimAnotherGroupsBatch() = runBlocking {
        val row = member(folder.newFile("same.fits").also { writeStarFixture(it) }, 1)
        val old = group(listOf(row))
        val prior = old.call("page", JSONObject().put("offset", 0)).getString("batchTicket")
        old.close()
        val fresh = group(listOf(row))
        val active = fresh.call("page", JSONObject().put("offset", 0)).getString("batchTicket")
        assertTrue(runCatching { fresh.call("begin", JSONObject().put("batchTicket", prior)) }.isFailure)
        fresh.call("begin", JSONObject().put("batchTicket", active))
        fresh.stop(prior)
        val mark = JSONObject().put("id", row.id).put("excluded", true)
        assertTrue(runCatching { fresh.call("mark", mark) }.isFailure)
        fresh.stop(active)
        fresh.stop(active)
        fresh.call("mark", mark)
        assertTrue(row.excluded)
        assertEquals("unmeasured", row.status)
    }

    private fun quickReport() = JSONObject().put("version", StarQualityReader.VERSION).put("scope", "full_frame")
        .put("status", "valid").put("method", "mono").put("hfr", 2.2).put("fwhm", 3.4)
        .put("validStars", 32).put("coverage", 7).put("eccentricity", 0.44)
        .put("psf", JSONObject().put("status", "valid").put("model", "gaussian").put("fwhm", 7.9))

    @Test fun oneDetailedInspectionUpdatesTheCorrectReviewAndRetainsOrderOnlyWhileViewing() = runBlocking {
        val source = folder.newFile("field.fits").also { writeStarFixture(it) }
        val rows = (1..101).map { member(source.copyTo(File(folder.root, "field-$it.fits")), it) }
        val session = group(rows)
        val row = rows[99]
        query.put("sort", "hfr")
        val original = session.call("page", JSONObject().put("offset", 96))
        val revision = original.getLong("revision")
        val report = quickReport()
        session.inspect(row.id).use { pin ->
            assertTrue(session.recordInspection(row.id, pin, report) { true })
            assertFalse(session.recordInspection(row.id, pin, report) { true })
        }
        assertEquals(revision + 1, session.index.revision)
        assertEquals(3.4, row.row.getDouble("fwhm"), 0.0)
        assertFalse(notes.cached(row.cacheId)!!.has("psf"))
        assertEquals("valid", member(row.file!!, 100).status)
        assertTrue(runCatching { session.call("begin", JSONObject().put("batchTicket", "stale")) }.isFailure)
        val viewer = session.call("page", JSONObject().put("offset", 0).put("viewing", revision))
        assertEquals(revision, viewer.getLong("revision"))
        assertEquals(rows[0].id, viewer.getJSONArray("frames").getJSONObject(0).getString("id"))
        val page = session.call("page", JSONObject().put("offset", 96).put("anchor", row.id))
        assertEquals(0, page.getInt("offset"))
        assertEquals(row.id, page.getJSONArray("frames").getJSONObject(0).getString("id"))
        assertEquals(100, page.getInt("unmeasured"))
        assertEquals(revision + 1, page.getLong("revision"))
        val remaining = session.call("begin", JSONObject().put("batchTicket", page.getString("batchTicket")))
        assertEquals(100, remaining.getInt("total"))
        session.stop(remaining.getString("batch"))
    }

    @Test fun revokedStaleOrIncompatibleReportsDoNotEnterTheReviewCache() = runBlocking {
        val a = member(folder.newFile("old.fits").also { writeStarFixture(it) }, 1)
        val b = member(folder.newFile("new.fits").also { writeStarFixture(it) }, 2)
        val session = group(listOf(a, b))
        session.inspect(a.id).use { pin ->
            assertFalse(session.recordInspection(a.id, pin, quickReport()) { false })
            assertFalse(session.recordInspection(b.id, pin, quickReport()) { true })
            assertFalse(session.recordInspection(a.id, pin, quickReport().put("version", -1)) { true })
            assertFalse(session.recordInspection(a.id, pin, quickReport().put("scope", "region")) { true })
            assertFalse(session.recordInspection(a.id, pin, quickReport().put("status", "timeout")) { true })
            assertFalse(session.recordInspection(a.id, pin, quickReport().put("hfr", JSONObject.NULL)) { true })
            assertFalse(session.recordInspection(a.id, pin, quickReport().getJSONObject("psf")) { true })
            val batch = session.call("begin")
            assertFalse(session.recordInspection(a.id, pin, quickReport()) { true })
            session.stop(batch.getString("batch"))
            a.file!!.appendBytes(byteArrayOf(0))
            assertFalse(session.recordInspection(a.id, pin, quickReport()) { true })
        }
        assertNull(notes.cached(a.cacheId))
        assertNull(notes.cached(b.cacheId))
        assertEquals(1L, session.index.revision)
        val few = quickReport().put("status", "few_stars").put("hfr", JSONObject.NULL).put("validStars", 1)
        query.put("filters", JSONObject().put("status", "unmeasured"))
        session.call("page", JSONObject().put("offset", 0))
        session.inspect(b.id).use { pin ->
            assertTrue(session.recordInspection(b.id, pin, few) { true })
        }
        val filtered = session.call("page", JSONObject().put("offset", 0).put("anchor", b.id))
        assertEquals(1, filtered.getInt("total"))
        assertEquals(a.id, filtered.getJSONArray("frames").getJSONObject(0).getString("id"))
        assertEquals("few", b.status)
        assertEquals("few", member(b.file!!, 2).status)
    }

    @Test fun calibratedMissingOrReplacedInputsNeverSilentlyEnterTheStack() = runBlocking {
        assertNull(observingNight(0L, null))
        assertNull(observingNight(null, "Asia/Shanghai"))
        assertEquals("2026-01-15", observingNight(Instant.parse("2026-01-15T04:00:00Z").toEpochMilli(), "Asia/Shanghai"))
        val light = member(folder.newFile("one.fits").also { writeStarFixture(it) }, 1)
        val dark = folder.newFile("dark.fits").also { writeStarFixture(it) }
        val data = SessionFrame(dark.name, null, 1.0, null, imageType = "DARK",
            acquisition = FrameAcquisition(pixelFormat = "MONO16", revision = dark.starRevision()))
        val other = StarReviewMember.build(dark, "run", 2, data, notes)
        val missing = StarReviewMember.build(null, "run", 3, data.copy(name = "missing.fits"), notes)
        assertEquals("unsupported", other.status)
        assertEquals("missing", missing.status)
        val mixed = group(listOf(light, other, missing))
        assertFalse(mixed.call("page", JSONObject().put("offset", 0)).getBoolean("canSubmit"))
        val single = group(listOf(light))
        query.put("keptOnly", true)
        val submit = JSONObject().put("revision", 1).put("replace", false)
        assertEquals("conflict", single.call("submit", submit).also {
            submit.put("proposal", it.getString("proposal"))
        }.getString("status"))
        light.file!!.appendBytes(byteArrayOf(0))
        val denied = single.call("submit", submit.put("replace", true))
        assertEquals("stale", denied.getString("status"))
        assertEquals(light.id, denied.getJSONObject("issue").getString("id"))
        assertFalse(light.available)
        assertNull(drafts.confirmed)
    }
}
