package com.indigo.mobileobservatory.remote

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RemoteFileRepositoryTest {
    private lateinit var root: File
    private lateinit var captures: File
    private lateinit var recordings: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("indigo-remote-repository").toFile()
        captures = File(root, "captures").apply { mkdirs() }
        recordings = File(root, "recordings").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun listsOnlyAllowedMediaAndHidesHiddenPartialAndTrash() {
        write(File(captures, "JPG/a.jpg"), "a")
        write(File(captures, "FITS/target.fit"), "fit")
        write(File(captures, "FITS/alt.fts"), "fts")
        write(File(captures, "WEBP/preview.webp"), "webp")
        write(File(captures, "JPG/.hidden.jpg"), "hidden")
        write(File(captures, "JPG/b.jpg.partial"), "partial")
        write(File(captures, "JPG/b.partial.jpg"), "partial")
        write(File(captures, ".trash/old.jpg"), "old")
        write(File(recordings, "SER/run.ser"), "ser")
        write(File(recordings, "MP4/clip.mp4"), "mp4")
        write(File(captures, "notes.txt"), "text")

        val repository = RemoteFileRepository(captures, recordings)
        val page = repository.list(null, 0, 100, null)
        assertEquals(
            setOf("a.jpg", "target.fit", "alt.fts", "preview.webp", "run.ser", "clip.mp4"),
            page.files.map { it.name }.toSet()
        )
        assertTrue(page.files.all { it.id.matches(Regex("f-[0-9a-f]{24}")) })
        assertTrue(page.files.none { it.relativePath.contains(".trash") })
        assertTrue(page.files.none { it.relativePath.contains(".partial") })
        assertTrue(page.files.none { it.relativePath.contains(".hidden") })
    }

    @Test
    fun filtersByScopeQueryAndPagination() {
        write(File(captures, "JPG/stack-m42.jpg"), "stack")
        write(File(captures, "JPG/target-m42.jpg"), "target")
        write(File(captures, "FITS/target-m13.fit"), "fits")
        write(File(recordings, "MP4/recording.mP4"), "video")
        val repository = RemoteFileRepository(captures, recordings)

        assertEquals(1, repository.list("stack", 0, 10, null).total)
        assertEquals(1, repository.list("recordings", 0, 10, null).total)
        assertEquals(2, repository.list("captures", 0, 10, "m42").total)
        assertEquals(2, repository.list("all", 0, 10, "target").total)
        assertEquals(0, repository.list("unknown", 0, 10, null).total)

        val page = repository.list(null, 1, 1, null)
        assertEquals(1, page.files.size)
        assertEquals(4, page.total)
        assertEquals(1, page.offset)
        assertEquals(1, page.limit)
    }

    @Test
    fun opaqueIdResolvesOnlyListedFiles() {
        val file = File(captures, "JPG/shot.jpg").also { write(it, "shot") }
        val repository = RemoteFileRepository(captures, null)
        val entry = repository.list("captures", 0, 10, null).files.single()
        assertEquals(file.canonicalPath, entry.file.canonicalPath)
        assertNotNull(repository.find(entry.id))
        assertNull(repository.find("f-000000000000000000000000"))
        assertNull(repository.find(file.absolutePath))
        assertNull(repository.find(""))
        assertEquals("image/jpeg", RemoteFileRepository.mimeType("JPG"))
        assertEquals("image/webp", RemoteFileRepository.mimeType("WEBP"))
        assertEquals("application/fits", RemoteFileRepository.mimeType("FIT"))
        assertEquals("application/fits", RemoteFileRepository.mimeType("FTS"))
    }

    @Test
    fun mediaSuffixedDirectoriesAreNeverListedOrResolvedAsFiles() {
        val directory = File(captures, "FITS/sequence.fits").apply { mkdirs() }
        val nested = File(directory, "frame_000001.fits").also { write(it, "frame") }
        write(File(captures, "WEBP/real.webp"), "webp")
        val repository = RemoteFileRepository(captures, recordings)

        val page = repository.list("captures", 0, 100, null)
        assertTrue(page.files.none { it.file.isDirectory })
        assertEquals(
            setOf(nested.name, "real.webp"),
            page.files.map { it.name }.toSet()
        )
        assertNull(repository.findByFile(directory, "captures"))
        assertNull(repository.findByFile(captures, "captures"))
        assertNull(repository.findByFile(directory, "recordings"))
    }

    @Test
    fun indexRefreshesAfterCacheWindow() {
        val repository = RemoteFileRepository(captures, null)
        write(File(captures, "JPG/first.jpg"), "1")
        assertEquals(1, repository.list(null, 0, 10, null, nowMs = 1_000L).total)
        write(File(captures, "JPG/second.jpg"), "2")
        assertEquals(1, repository.list(null, 0, 10, null, nowMs = 2_000L).total)
        assertEquals(2, repository.list(null, 0, 10, null, nowMs = 3_500L).total)
    }

    @Test
    fun activeRecordingIsHiddenFromListAndFindUntilComplete() {
        val active = File(recordings, "SER/live.ser").also { write(it, "growing") }
        write(File(recordings, "SER/done.ser"), "done")
        var excluded: File? = active
        val repository = RemoteFileRepository(captures, recordings) { listOfNotNull(excluded) }
        val activeId = RemoteFileRepository(captures, recordings)
            .list("recordings", 0, 10, null)
            .files.first { it.name == "live.ser" }
            .id

        assertEquals(setOf("done.ser"), repository.list("recordings", 0, 10, null).files.map { it.name }.toSet())
        assertEquals(0, repository.list("recordings", 0, 10, "live").total)
        assertNull(repository.find(activeId))

        excluded = null
        assertEquals(setOf("live.ser", "done.ser"), repository.list("recordings", 0, 10, null).files.map { it.name }.toSet())
        assertNotNull(repository.find(activeId))
        assertEquals(active.canonicalPath, repository.find(activeId)?.file?.canonicalPath)
    }

    @Test
    fun activeFitsSequenceDirectoryExcludesAllFrameFiles() {
        val activeDir = File(recordings, "FITS/live-run").apply { mkdirs() }
        write(File(activeDir, "frame_000001.fits"), "frame-1")
        write(File(activeDir, "frame_000002.fits"), "frame-2")
        write(File(recordings, "FITS/done-run/frame_000001.fits"), "done")
        var excluded: File? = activeDir
        val repository = RemoteFileRepository(captures, recordings) { listOfNotNull(excluded) }
        val liveRepo = RemoteFileRepository(captures, recordings)
        val activeIds = liveRepo.list("recordings", 0, 10, null).files
            .filter { it.relativePath.startsWith("FITS/live-run/") }
            .map { it.id }
        assertEquals(2, activeIds.size)

        val filtered = repository.list("recordings", 0, 10, null)
        assertEquals(listOf("FITS/done-run/frame_000001.fits"), filtered.files.map { it.relativePath })
        assertEquals(1, filtered.total)
        activeIds.forEach { assertNull(repository.find(it)) }

        excluded = null
        assertEquals(3, repository.list("recordings", 0, 10, null).total)
        activeIds.forEach { assertNotNull(repository.find(it)) }
    }

    @Test
    fun multipleActiveWriteTargetsAreProtectedTogether() {
        val activeRecording = File(recordings, "SER/live.ser").also { write(it, "growing") }
        val activeSequence = File(captures, "Sequences/run-1").apply { mkdirs() }
        val activeFrame = File(activeSequence, "frame_000001.fits").also { write(it, "frame") }
        val completed = File(captures, "FITS/done.fits").also { write(it, "done") }
        var excluded = listOf(activeRecording, activeSequence)
        val repository = RemoteFileRepository(captures, recordings) { excluded }

        assertEquals(
            setOf("done.fits"),
            repository.list(null, 0, 10, null).files.map { it.name }.toSet()
        )
        assertTrue(repository.isExcluded(activeRecording))
        assertTrue(repository.isExcluded(activeFrame))
        assertTrue(!repository.isExcluded(completed))

        excluded = emptyList()
        assertEquals(
            setOf("done.fits", "live.ser", "frame_000001.fits"),
            repository.list(null, 0, 10, null).files.map { it.name }.toSet()
        )
        assertTrue(!repository.isExcluded(activeFrame))
    }

    @Test
    fun transientSolveFramesAreDownloadableButNeverListedAndExpire() {
        val frame = File(root, "polar_align/solve-frame.fits").also { write(it, "fits-bytes") }
        val repository = RemoteFileRepository(captures, recordings)
        val entry = repository.registerTransient(frame, "solve", nowMs = 10_000L)
        assertNotNull(entry)
        assertEquals("FITS", entry!!.kind)
        assertEquals(0, repository.list(null, 0, 10, null, nowMs = 10_000L).total)
        assertEquals(frame.canonicalPath, repository.find(entry.id, nowMs = 10_001L)?.file?.canonicalPath)
        assertNull(repository.find(entry.id, nowMs = 10_000L + 10 * 60_000L + 1L))
        assertTrue(!frame.exists())
    }

    @Test
    fun trashEntriesAreListedByOpaqueIdAndExcludeSidecars() {
        val trash = File(recordings, ".trash").apply { mkdirs() }
        write(File(trash, "old.jpg"), "old")
        write(File(trash, "clip.mp4"), "clip")
        write(File(trash, ".entry-secret.json"), "{}")
        write(File(trash, "old.jpg.capture.json"), "{}")
        write(File(trash, "frame.fits.hdr"), "hdr")
        val repository = RemoteFileRepository(captures, recordings)

        val page = repository.listTrash(0, 10, null)
        assertEquals(setOf("old.jpg", "clip.mp4"), page.files.map { it.name }.toSet())
        val entry = page.files.first { it.name == "old.jpg" }
        assertTrue(entry.id.matches(Regex("f-[0-9a-f]{24}")))
        assertEquals("JPG", entry.kind)
        assertEquals(entry.file.canonicalPath, repository.findTrash(entry.id)?.file?.canonicalPath)
        assertNull(repository.findTrash("f-000000000000000000000000"))
        assertEquals(0, repository.listTrash(0, 10, "missing").total)
        val json = org.json.JSONObject(RemoteFileRepository.trashPageJson(page))
        val first = json.getJSONArray("files").getJSONObject(0)
        assertEquals("trash", first.getString("scope"))
        assertTrue(first.has("expiresAtMs"))
    }

    @Test
    fun trashRestoreFallbacksCoverFtsAndWebpAndDoNotResolveMissingRoots() {
        fun entry(name: String, kind: String) = RemoteFileRepository.TrashEntry(
            id = "t-$name",
            file = File(recordings, ".trash/$name"),
            name = name,
            kind = kind,
            size = 1L,
            modifiedMs = 1L,
            expiresAtMs = null
        )

        assertEquals(
            File(recordings, "FITS").canonicalPath,
            remoteTrashRestoreFallback(entry("target.fts", "FTS"), recordings, captures)?.canonicalPath
        )
        assertEquals(
            File(captures, "FITS").canonicalPath,
            remoteTrashRestoreFallback(entry("stack-target.fts", "FTS"), recordings, captures)?.canonicalPath
        )
        assertEquals(
            File(captures, "JPG").canonicalPath,
            remoteTrashRestoreFallback(entry("preview.webp", "WEBP"), recordings, captures)?.canonicalPath
        )
        assertEquals(
            File(recordings, "SER").canonicalPath,
            remoteTrashRestoreFallback(entry("run.ser", "ser"), recordings, captures)?.canonicalPath
        )
        assertNull(remoteTrashRestoreFallback(entry("target.fts", "FTS"), null, captures))
        assertNull(remoteTrashRestoreFallback(entry("preview.webp", "WEBP"), recordings, null))
    }

    private fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        file.writeText(text)
    }
}
