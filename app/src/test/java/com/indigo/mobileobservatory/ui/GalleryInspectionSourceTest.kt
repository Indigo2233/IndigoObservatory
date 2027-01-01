package com.indigo.mobileobservatory.ui

import com.indigo.mobileobservatory.quality.inspectionMembers
import com.indigo.mobileobservatory.quality.matchesInspectionOriginal
import com.indigo.mobileobservatory.quality.openSavedInspection
import com.indigo.mobileobservatory.quality.starRevision
import com.indigo.mobileobservatory.recording.MediaCategory
import com.indigo.mobileobservatory.recording.MediaLibrary
import com.indigo.mobileobservatory.stacking.fitsSequenceMembers
import com.indigo.mobileobservatory.ui.screens.inspectionSnapshot
import com.indigo.mobileobservatory.ui.screens.recordingSnapshot
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GalleryInspectionSourceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val recordings get() = tmp.root.resolve("recordings")
    private val captures get() = tmp.root.resolve("captures")

    private fun recording(directory: File = recordings.resolve("FITS/run")) = directory.apply {
        mkdirs()
        resolve("B.FITS").writeText("two")
        resolve("a.fit").writeText("one")
    }

    private fun describe(file: File, excluded: File? = null) =
        MediaLibrary.describePlayerTarget(file, recordings, captures, excluded)

    @Test fun viewerInspectionAndStackingAgreeOnMixedCaseOrderAndVisibleMembers() {
        val dir = recording()
        dir.resolve("foo.partial.fit").writeText("unpublished")
        dir.resolve(".hidden.FITS").writeText("hidden")
        dir.resolve("notes.json").writeText("{}")
        dir.resolve("nested.fit").mkdir()
        val expected = listOf(dir.resolve("a.fit"), dir.resolve("B.FITS"))
        val source = dir.recordingSnapshot()
        assertEquals(expected, inspectionMembers(dir))
        assertEquals(expected, fitsSequenceMembers(dir))
        assertEquals(expected.map { it.name }, source.originals?.map { it.name })
        assertEquals(expected.map { it.starRevision() }, source.originals?.map { it.revision })
        assertEquals(dir.absolutePath, source.id)
        assertEquals(6L, requireNotNull(describe(dir)).size)
        assertEquals("FITS", describe(recording(captures.resolve("FITS/session")))?.format)
        assertNull(MediaLibrary.describe(dir))
    }

    @Test fun directRecordingOpenRejectsOtherDirectoriesAndActiveSources() {
        val dir = recording()
        assertNull(describe(dir, dir))
        assertNull(describe(dir, dir.resolve("a.fit")))
        val active = dir.resolve("a.fit")
        assertNull(describe(active, dir))
        // Whole-recording consumers must not reopen the active file. The separate
        // still picker can still select the other, already finished exposure.
        for (kind in listOf(MediaCategory.FITS, MediaCategory.VIDEOS, MediaCategory.RECENT)) {
            assertTrue(MediaLibrary.browse(recordings, captures, kind, active).isEmpty())
        }
        assertTrue(MediaLibrary.list(recordings, captures, MediaCategory.RECENT, active).isEmpty())
        val finished = dir.resolve("B.FITS")
        assertEquals(listOf(finished), MediaLibrary.listImages(recordings, captures, active).map { it.file })
        assertEquals(finished.length(), MediaLibrary.list(recordings, captures, MediaCategory.FITS, active).single().size)
        assertNull(describe(dir.resolve("../run")))
        assertNull(describe(recording(recordings.resolve("FITS/run/nested"))))
        assertNull(describe(recording(captures.resolve("sequences/session"))))
        assertNull(describe(recording(recordings.resolve("FITS/.hidden"))))
        assertNull(describe(recording(recordings.resolve("FITS/new.partial"))))
        assertNull(describe(recordings.resolve("FITS/empty").apply { mkdirs() }))
        assertNull(describe(recording(tmp.root.resolve("external/FITS/run"))))
        assertEquals("FIT", describe(dir.resolve("a.fit"))?.format)
    }

    @Test fun symlinkedDirectoryAndMembersNeverEnterARecordingSnapshot() {
        val dir = recording()
        val external = recording(tmp.root.resolve("external"))
        val link = recordings.resolve("FITS/link")
        try {
            Files.createSymbolicLink(link.toPath(), external.toPath())
            Files.createSymbolicLink(dir.resolve("alias.fit").toPath(), external.resolve("a.fit").toPath())
        } catch (failure: java.nio.file.FileSystemException) {
            if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) throw failure
            assumeNoException(failure)
        }
        assertNull(describe(link))
        assertTrue(inspectionMembers(link).isEmpty())
        assertEquals(listOf("a.fit", "B.FITS"), inspectionMembers(dir).map { it.name })
    }

    private fun secondFrame(dir: File): Map<String, String> {
        val source = dir.recordingSnapshot()
        val entries = requireNotNull(source.originals)
        return mapOf(
            "member" to "1",
            "modified" to requireNotNull(source.modified).toString(),
            "expectedDirectory" to requireNotNull(source.recordingRevision),
            "expectedName" to entries[1].name,
            "expectedRevision" to entries[1].revision,
            "expectedCount" to entries.size.toString()
        )
    }

    @Test fun switchingMembersChecksJustThePinnedFileAndItsDirectoryWithoutListingAgain() {
        val dir = recording()
        val request = secondFrame(dir)
        val noListing = object : File(dir.path) {
            override fun listFiles(): Array<File>? = error("Re-enumerated the FITS recording")
        }
        val second = dir.resolve("B.FITS")
        var active = false
        requireNotNull(openSavedInspection(noListing, request, remote = false) { !active }).use { pinned ->
            assertEquals(second, pinned.file)
            assertEquals(1, pinned.member)
            assertEquals(2, pinned.count)
            assertTrue(pinned.matches())
            active = true
            assertFalse(pinned.matches())
            active = false
            second.writeText("changed while open")
            assertFalse(pinned.matches())
        }
        assertNull(openSavedInspection(noListing, request, remote = false) { true })
    }

    @Test fun recordingSnapshotRejectsRemoteUseMalformedNamesAndStaleDirectoryIdentity() {
        val dir = recording()
        val request = secondFrame(dir)
        assertNull(openSavedInspection(dir, request, remote = true) { true })
        assertNull(openSavedInspection(dir, request, remote = false) { false })
        listOf("expectedName", "expectedRevision", "expectedDirectory", "expectedCount", "modified").forEach { key ->
            assertNull(openSavedInspection(dir, request - key, remote = false) { true })
        }
        listOf("../B.FITS", "..\\B.FITS", "nested/B.FITS", ".secret.fit", "new.partial.fits", "other.png").forEach { name ->
            val bad = request + ("expectedName" to name)
            assertNull(openSavedInspection(dir, bad, remote = false) { error("Unsafe name reached the reader") })
        }
        listOf("member" to "-1", "member" to "2", "member" to "invalid", "expectedCount" to "0",
            "expectedDirectory" to "other", "modified" to "-1", "expectedRevision" to "other").forEach { bad ->
            assertNull(openSavedInspection(dir, request + bad, remote = false) { true })
        }
        requireNotNull(openSavedInspection(dir, mapOf("member" to "1"), remote = false) { true }).use {
            assertEquals("B.FITS", it.file.name)
        }
    }

    @Test fun pinnedNamesAndRevisionsAreLocalAndFailClosedOnReplacement() {
        val file = recording().resolve("a.fit")
        val source = file.inspectionSnapshot()
        val member = requireNotNull(source.originals).single()
        val check = mapOf("expectedName" to member.name, "expectedRevision" to member.revision)
        assertEquals(file.absolutePath, source.id)
        assertTrue(matchesInspectionOriginal(file, check, remote = false))
        assertFalse(matchesInspectionOriginal(file, check, remote = true))
        assertFalse(matchesInspectionOriginal(file, check - "expectedName", remote = false))
        assertFalse(matchesInspectionOriginal(file, check - "expectedRevision", remote = false))
        assertFalse(matchesInspectionOriginal(file, check + ("expectedName" to "B.FITS"), remote = false))
        assertTrue(matchesInspectionOriginal(file, emptyMap(), remote = true))
        file.writeText("new and longer")
        assertFalse(matchesInspectionOriginal(file, check, remote = false))
        assertEquals("new and longer", file.readText())
    }
}
