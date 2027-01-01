package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.quality.starRevision
import com.indigo.mobileobservatory.recording.MediaCategory
import com.indigo.mobileobservatory.recording.MediaLibrary
import java.io.File
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Minimal, complete primary HDU. Floating point headers must not require a pixel range scan. */
internal fun sequenceFitsFixture(file: File, exposureKey: String = "EXPTIME"): File {
    file.parentFile!!.mkdirs()
    val header = listOf(
        "SIMPLE  = T", "BITPIX  = -32", "NAXIS   = 2", "NAXIS1  = 2", "NAXIS2  = 3",
        "${exposureKey.padEnd(8)}= 45.5", "FILTER  = 'L'", "OBJECT  = 'not a session target'", "END"
    ).joinToString("") { it.padEnd(80) }.padEnd(2880)
    file.writeBytes(header.toByteArray(Charsets.US_ASCII) + ByteArray(2880))
    return file
}

class CompletedSequenceIndexTest {
    @get:Rule val temp = TemporaryFolder()
    private val captures get() = temp.root.resolve("captures")

    private fun directory(name: String) = captures.resolve("Sequences/$name").apply { mkdirs() }

    private fun row(name: String, id: String? = null) =
        JSONObject().put("name", name).put("exposureSeconds", 60.0).put("frameId", id)

    private fun manifest(dir: File, rows: List<JSONObject>, phase: String = "Completed"): File {
        val data = JSONObject().put("phase", phase).put("sequence", JSONObject().put("Name", "M51"))
            .put("frames", JSONArray(rows))
        return dir.resolve("session.json").apply { writeText(data.toString()) }
    }

    @Test
    fun inPlaceCoverRewriteCannotHitCachedGroupOrBorrowAnApprovedRevision() {
        val dir = directory("cover-test")
        val frame = sequenceFitsFixture(dir.resolve("cover.fits"))
        val stamp = frame.lastModified()
        manifest(dir, listOf(row(frame.name).put("acquisition", JSONObject().put("revision", frame.starRevision()))))
        val index = CompletedSequenceIndex(captures)
        val before = index.list().single()
        assertEquals(frame.canonicalFile, index.resolveCover(before.id))
        java.io.RandomAccessFile(frame, "rw").use { it.seek(2880); it.write(1) }
        assertTrue(frame.setLastModified(stamp))
        val after = index.list().single()
        assertEquals(before.id, after.id)
        assertNotEquals(before.revision, after.revision)
        assertNull(index.resolveCover(after.id))
    }

    @Test
    fun onlyCommittedMembersAppearAndTerminalFoldersNeverEnterOrdinaryFileActions() {
        val dir = directory("private-folder-name")
        val good = sequenceFitsFixture(dir.resolve("light.fits"))
        val changed = sequenceFitsFixture(dir.resolve("changed.fits"))
        val recorded = changed.starRevision()
        changed.appendText("replaced")
        sequenceFitsFixture(dir.resolve("unlisted.fits"))
        sequenceFitsFixture(dir.resolve("autofocus/other.fits"))
        val rows = listOf(
            row(good.name, "actual-id").put("hfr", 2.1),
            row(changed.name, "stale").put("acquisition", JSONObject().put("revision", recorded)),
            row("deleted.fits", "missing"), row("../escape.fits"), row("autofocus/other.fits"),
            row(".trash/old.fits"), row(".hidden.fits"), row("image.partial.fits"),
            row("session.json"), row("C:\\escape.fits"), row("chart.png")
        )
        manifest(dir, rows)
        val index = CompletedSequenceIndex(captures)
        val group = MediaLibrary.browseSequences(index, MediaCategory.PHOTOS).single()
        assertTrue(group.name.contains("M51"))
        assertFalse(group.name.contains(dir.name))
        assertEquals(3, group.count)
        assertEquals(group, MediaLibrary.browseSequences(index, MediaCategory.RECENT).single())
        assertTrue(MediaLibrary.browseSequences(index, MediaCategory.VIDEOS).isEmpty())
        assertTrue(MediaLibrary.browseSequences(index, MediaCategory.STACK_RESULTS).isEmpty())
        assertTrue(MediaLibrary.list(null, captures, MediaCategory.RECENT).isEmpty())
        assertTrue(MediaLibrary.listImages(null, captures).isEmpty())
        assertNull(index.resolve(dir.path))
        assertNull(index.resolve("sg-../../" + dir.name))
        val archive = requireNotNull(index.resolve(group.id))
        assertEquals(group.id, archive.runId)
        assertEquals(group.revision, archive.revision)
        assertEquals(listOf(true, false, false), archive.frames.map { it.available })
        assertEquals("legacy", archive.frames.first().measurement)
        assertEquals(good.canonicalFile, archive.resolve("actual-id"))
        assertEquals(good.canonicalFile, index.resolveCover(group.id))
        assertNull(archive.resolve(good.name))
        assertNull(archive.resolve("missing"))
        assertNull(archive.resolve("stale"))
        good.appendText("replacement")
        assertNull(archive.resolve("actual-id"))
        assertNull(index.resolveCover(group.id))
    }

    @Test
    fun reviewGuardKeepsSiblingRowsAfterLossButRejectsNewOwnershipAndManifestChanges() {
        val dir = directory("originals")
        val original = sequenceFitsFixture(dir.resolve("a.fits"))
        val other = sequenceFitsFixture(dir.resolve("b.fits"))
        val rows = listOf(row(original.name, "a"), row(other.name, "b"))
        manifest(dir, rows)
        var active: File? = null
        val index = CompletedSequenceIndex(captures) { listOfNotNull(active) }
        val id = index.list().single().id
        val current = index.reviewGuard(requireNotNull(index.resolve(id)))
        assertTrue(original.delete())
        assertTrue(current())
        active = dir
        assertFalse(current())
        active = null
        manifest(dir, rows, "Paused")
        assertFalse(current())
    }

    @Test
    fun lostControlOfDirectoryOrManifestReplacementImmediatelyInvalidatesPreviouslyListedGroups() {
        val dir = directory("finish")
        val original = sequenceFitsFixture(dir.resolve("a.fits"))
        val rows = listOf(row(original.name, "a"))
        manifest(dir, rows)
        var active: File? = null
        val index = CompletedSequenceIndex(captures) { listOfNotNull(active) }
        val id = index.list().single().id
        assertTrue(index.isCurrent(id))
        active = dir
        assertFalse(index.isCurrent(id))
        assertNull(index.resolve(id))
        assertNull(index.resolveCover(id))
        assertTrue(index.list().isEmpty())
        active = null
        assertEquals(id, index.list().single().id)
        manifest(dir, rows, "Paused")
        assertFalse(index.isCurrent(id))
        assertNull(index.resolve(id))
        assertTrue(index.list().isEmpty())
        manifest(dir, rows, "Stopped")
        val stopped = index.list().single()
        assertNotEquals(id, stopped.id)
        assertTrue(dir.renameTo(temp.root.resolve("recycled")))
        assertNull(index.resolve(stopped.id))
        assertNull(index.resolveCover(stopped.id))
    }

    @Test
    fun duplicateNamesAcrossSessionsStayDistinctButAmbiguousOrRecoverableSessionsStayHidden() {
        for (phase in listOf("Running", "Paused", "Interrupted", "Unknown", "Completed", "Failed")) {
            val dir = directory(phase)
            val file = sequenceFitsFixture(dir.resolve("same.fits"))
            manifest(dir, listOf(row(file.name)), phase)
        }
        val corrupt = directory("corrupt")
        sequenceFitsFixture(corrupt.resolve("same.fits"))
        corrupt.resolve("session.json").writeText("{")
        val ledger = directory("recoverable")
        sequenceFitsFixture(ledger.resolve("same.fits"))
        ledger.resolve("exposure-starts.json").writeText("{}")
        manifest(directory("duplicate"), listOf(row("a.fits", "dup"), row("b.fits", "dup")))
        manifest(directory("repeated"), listOf(row("a.fits", "a"), row("a.fits", "b")))
        val index = CompletedSequenceIndex(captures)
        val groups = index.list()
        assertEquals(2, groups.size)
        val archives = groups.map { requireNotNull(index.resolve(it.id)) }
        assertEquals(2, archives.map { it.frames.single().frameId }.distinct().size)
        for (archive in archives) {
            val id = archive.frames.single().frameId
            assertEquals(archive.directory.resolve("same.fits"), archive.resolve(id))
            val reloaded = CompletedSequenceIndex(captures).also { it.list() }
            assertEquals(id, reloaded.resolve(archive.runId)?.frames?.single()?.frameId)
        }
    }

    @Test
    fun fallbackVerifiesDeclaredExtentOmitsManagementFilesAndDoesNotGuessTarget() {
        val dir = directory("legacy")
        val complete = sequenceFitsFixture(dir.resolve("M42.fits"))
        sequenceFitsFixture(dir.resolve("partial.fits")).apply { writeBytes(readBytes().copyOf(2880)) }
        sequenceFitsFixture(dir.resolve("write.partial.fits"))
        sequenceFitsFixture(dir.resolve(".hidden.fits"))
        sequenceFitsFixture(dir.resolve("autofocus/focus.fits"))
        dir.resolve("data.fits").writeText("bad FITS")
        val index = CompletedSequenceIndex(captures)
        val group = index.list().single()
        val archive = requireNotNull(index.resolve(group.id))
        val frame = archive.frames.single()
        assertNull(frame.target)
        assertNull(frame.capturedTime)
        assertEquals("L", frame.filter)
        assertEquals(45.5, frame.exposureSeconds, 0.0)
        assertEquals("unmeasured", frame.measurement)
        assertEquals(complete.canonicalFile, archive.resolve(frame.frameId))
        assertEquals(complete.canonicalFile, index.resolveCover(group.id))
    }

    @Test
    fun cancelledColdReadDoesNotPublishAPartialArchive() {
        val dir = directory("cancel-open")
        manifest(dir, List(256) { row("$it.fits", "f-$it") })
        val index = CompletedSequenceIndex(captures)
        val id = index.list().single().id
        var checks = 0
        assertNull(index.resolve(id) { ++checks < 3 })
        assertEquals(3, checks)
        checks = 0
        val complete = requireNotNull(index.resolve(id) { checks++; true })
        assertEquals(256, complete.frames.size)
        assertTrue(checks in 4..16)
        assertSame(complete, index.resolve(id))
    }

    @Test
    fun largeManifestReadsSummariesWithoutPixelDecodingAndReusesTheOpenedIndex() {
        val dir = directory("large")
        val first = dir.resolve("0.fits").apply { writeText("metadata-only fixture") }
        manifest(dir, List(2048) { row("$it.fits", "f-$it") })
        val index = CompletedSequenceIndex(captures)
        val group = index.list().single()
        assertEquals(2048, group.count)
        assertEquals(first.canonicalFile, index.resolveCover(group.id))
        val archive = requireNotNull(index.resolve(group.id))
        assertEquals(96, archive.page(2048).size)
        assertEquals("f-2047", archive.page(2048).last().frameId)
        repeat(8) {
            assertEquals(group, index.list().single())
            assertSame(archive, index.resolve(group.id))
        }
    }

    @Test
    fun symbolicLinksNeverExposeAnExternalSessionManifestOrMember() {
        val dir = directory("safe")
        val outside = sequenceFitsFixture(temp.root.resolve("external/outside.fits"))
        val link = dir.resolve("alias.fits")
        assumeTrue(runCatching { Files.createSymbolicLink(link.toPath(), outside.toPath()) }.isSuccess)
        manifest(dir, listOf(row(link.name, "link")))
        val externalManifest = manifest(outside.parentFile!!, listOf(row(outside.name)))
        val other = directory("redirect")
        Files.createSymbolicLink(other.resolve("session.json").toPath(), externalManifest.toPath())
        Files.createSymbolicLink(dir.parentFile!!.resolve("external").toPath(), outside.parentFile!!.toPath())
        val index = CompletedSequenceIndex(captures)
        val group = index.list().single()
        assertNull(index.resolveCover(group.id))
        assertNull(index.resolve(group.id)?.resolve("link"))
    }
}
