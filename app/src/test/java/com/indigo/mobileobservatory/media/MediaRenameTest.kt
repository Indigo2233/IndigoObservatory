package com.indigo.mobileobservatory.media

import com.indigo.mobileobservatory.stacking.LinearImage
import com.indigo.mobileobservatory.stacking.StackFitsReader
import com.indigo.mobileobservatory.stacking.StackFitsWriter
import com.indigo.mobileobservatory.recording.MediaLibrary
import com.indigo.mobileobservatory.util.FitsHeaderParser
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MediaRenameTest {
    @Test fun sameStemAndDirectoryDeletionPreserveUnrelatedNotes() = directory { root ->
        val fits = root.resolve("pair.fits").apply { writeText("original") }
        val png = root.resolve("pair.png").apply { writeText("display") }
        val notes = MediaLineage.sidecar(png).apply { writeText("""{"processedPng":"pair.png"}""") }
        MediaRename.rename(fits, "linear")
        assertTrue(notes.isFile)
        fits.writeText("replacement")
        assertTrue(MediaTrash.move(fits, root.resolve(".trash")))
        assertTrue(notes.isFile)
        assertTrue(MediaTrash.delete(root.resolve("pair").apply { mkdir() }))
        assertEquals("""{"processedPng":"pair.png"}""", notes.readText())
    }

    @Test fun renameCannotAdoptAnotherFilesSidecar() = directory { root ->
        val source = root.resolve("ordinary.jpg").apply { writeText("pixels") }
        for (stem in listOf("a.jpg.capture", "rendered", "solar-scan")) {
            val notes = root.resolve("$stem.json").apply { writeText("preserve") }
            val error = runCatching { MediaRename.rename(source, stem) }.exceptionOrNull()
            assertEquals("name_exists", error?.message)
            assertTrue(source.isFile)
            if (stem != "rendered") {
                assertTrue(MediaTrash.delete(root.resolve("$stem.jpg").apply { writeText("pixels") }))
                assertEquals("preserve", notes.readText())
            }
        }
    }

    @Test fun renameRejectsUnownedOrReservedRecipeDestinations() = directory { root ->
        val source = root.resolve("rendered.png").apply { writeText("pixels") }
        val recipe = MediaLineage.sidecar(source).apply { writeText("""{"schema":"indigo-edit-1"}""") }
        root.resolve("photo.jpg").writeText("pixels")
        for (stem in listOf("photo", "a.jpg.capture", "solar-scan")) {
            assertEquals("name_exists", runCatching { MediaRename.rename(source, stem) }.exceptionOrNull()?.message)
            assertTrue(source.isFile && recipe.isFile)
        }
    }

    private fun directory(block: (File) -> Unit) {
        val root = Files.createTempDirectory("media-rename").toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }

    @Test fun renameMovesCaptureAndEditSidecarsAndUpdatesMetadataReferences() = directory { root ->
        val source = File(root, "capture.ser").apply { writeText("frames") }
        File(root, "capture.ser.capture.json").writeText(JSONObject()
            .put("valid", true).put("headerIdentity", "hash").toString())
        val solveLog = com.indigo.mobileobservatory.astrometry.SolveFailureArchive.logFor(source).apply { writeText("log") }
        val sibling = File(root, "stack-linear.fits").apply { writeText("pixels") }
        MediaLineage.sidecar(sibling).writeText(JSONObject()
            .put("sourceFingerprint", MediaImageEditing.fingerprint(source))
            .put("source", source.name).toString())
        val indexed = listOf(MediaLibrary.describe(source)!!, MediaLibrary.describe(sibling)!!)

        val renamed = MediaRename.rename(source, " M42 H-alpha ", indexed)

        assertEquals("M42 H-alpha.ser", renamed.name)
        assertFalse(source.exists())
        assertTrue(File(root, "M42 H-alpha.ser.capture.json").isFile)
        assertTrue(File(root, "M42 H-alpha.ser.solve.txt").isFile)
        assertFalse(solveLog.exists())
        val metadata = JSONObject(MediaLineage.sidecar(sibling).readText())
        assertEquals("M42 H-alpha.ser", metadata.getString("source"))
        assertEquals("${renamed.absolutePath}:${requireNotNull(renamed.mediaRevision())}",
            metadata.getString("sourceFingerprint"))
    }

    @Test fun renameRejectsInvalidOrExistingNamesWithoutChangingFiles() = directory { root ->
        val source = File(root, "capture.png").apply { writeText("pixels") }
        File(root, "taken.png").writeText("other")
        for (candidate in listOf("", "   ", "bad/name", "bad?name", ".".repeat(2), ".hidden", ".M42", "taken")) {
            try {
                MediaRename.rename(source, candidate)
                fail("Expected rejection for '$candidate'")
            } catch (_: IllegalArgumentException) {
                assertTrue(source.isFile)
            }
        }
        assertFalse(File(root, "taken.png").readText() == "pixels")
    }

    @Test fun refreshesTransitiveFitsAndPngFingerprintsInReverseLibraryOrder() = directory { root ->
        val source = File(root, "source.png").apply { writeText("pixels") }
        fun derive(name: String, parent: File) = File(root, "$name.fits").also { result ->
            StackFitsWriter.write(result, LinearImage(2, 2, 1, FloatArray(4)), mapOf(
                "source" to parent.name, "sourceFingerprint" to MediaImageEditing.fingerprint(parent)))
        }
        val first = derive("first", source)
        val second = derive("second", first)
        val png = File(root, "preview.png").apply { writeText("preview") }
        val notes = MediaLineage.sidecar(png)
        notes.writeText(JSONObject().put("sourceFingerprint", MediaImageEditing.fingerprint(second))
            .put("old", "${second.absolutePath}:r2-stale").toString())
        val indexed = listOf(png, second, first, source).map { MediaLibrary.describe(it)!! }
        val moved = MediaRename.rename(source, "renamed", indexed)
        assertEquals(MediaImageEditing.fingerprint(moved), StackFitsReader.readMetadata(first)["sourceFingerprint"])
        assertEquals(MediaImageEditing.fingerprint(first), StackFitsReader.readMetadata(second)["sourceFingerprint"])
        assertEquals(MediaImageEditing.fingerprint(second), JSONObject(notes.readText()).getString("sourceFingerprint"))
        assertEquals("${second.absolutePath}:r2-stale", JSONObject(notes.readText()).getString("old"))
    }

    @Test fun renameKeepsPipeSeparatedSourceIdentityAndAlbumGrouping() = directory { root ->
        val recording = File(root, "capture.ser").apply { writeText("frames") }
        val identity = "${recording.canonicalPath}|${recording.length()}|${recording.lastModified()}|prefix-sha256:abc"
        val linear = File(root, "stack-linear.fits")
        StackFitsWriter.write(linear, LinearImage(2, 2, 1, floatArrayOf(.1f, .2f, .3f, .4f)), mapOf(
            "schema" to "indigo-stack-1", "source" to recording.name, "sourceIdentity" to identity,
            "linearFits" to linear.name, "processedPng" to "stack.png"))
        val png = File(root, "stack.png").apply { writeText("pixels") }
        val displayMetadata = JSONObject()
            .put("schema", "indigo-stack-1").put("source", recording.name).put("sourceIdentity", identity)
            .put("linearFits", linear.name).put("processedPng", png.name)
        MediaLineage.sidecar(png).writeText(displayMetadata.toString())
        val indexed = listOf(recording, linear, png).map { MediaLibrary.describe(it)!! }
        assertEquals(1, MediaLineage.groups(indexed).size)

        val renamed = MediaRename.rename(recording, "M42 Flat", indexed)

        val expectedPrefix = "${renamed.canonicalPath}|"
        assertTrue(StackFitsReader.readMetadata(linear)["sourceIdentity"]!!.startsWith(expectedPrefix))
        assertTrue(JSONObject(MediaLineage.sidecar(png).readText()).getString("sourceIdentity").startsWith(expectedPrefix))
        val regrouped = listOf(renamed, linear, png).map { MediaLibrary.describe(it)!! }
        assertEquals(1, MediaLineage.groups(regrouped).size)
    }

    @Test fun renameUpdatesFitsMetadataAndPreservesImageBytes() = directory { root ->
        val recording = File(root, "capture.ser").apply { writeText("frames") }
        val identity = "${recording.canonicalPath}|${recording.length()}|${recording.lastModified()}|prefix-sha256:abc"
        val linear = File(root, "stack-linear.fits")
        val pixels = FloatArray(64 * 64) { it / 4096f }
        StackFitsWriter.write(linear, LinearImage(64, 64, 1, pixels), mapOf(
            "schema" to "indigo-stack-1", "source" to recording.name, "sourceIdentity" to identity,
            "padding" to "x".repeat(2500)))
        val before = StackFitsReader.read(linear).pixels

        val renamed = MediaRename.rename(recording, "A".repeat(96), listOf(MediaLibrary.describe(linear)!!))

        assertArrayEquals(before, StackFitsReader.read(linear).pixels, 0f)
        assertTrue(StackFitsReader.readMetadata(linear)["sourceIdentity"]!!.startsWith("${renamed.canonicalPath}|"))
    }

    @Test fun shorterMetadataKeepsFollowingFitsExtensionAtItsDeclaredOffset() = directory { root ->
        val source = File(root, "A".repeat(96) + ".ser").apply { writeText("frames") }
        val image = File(root, "stack.fits")
        StackFitsWriter.write(image, LinearImage(2, 2, 1, FloatArray(4)), mapOf(
            "source" to source.name, "padding" to "x".repeat(2800)))
        val nextHeader = listOf("XTENSION= 'IMAGE   '", "BITPIX  = 8", "NAXIS   = 0", "PCOUNT  = 0",
            "GCOUNT  = 1", "EXTNAME = 'NEXT'", "END").joinToString("") { it.padEnd(80) }.padEnd(2880)
        val expected = image.length()
        image.appendText(nextHeader, Charsets.US_ASCII)
        val renamed = MediaRename.rename(source, "b", listOf(requireNotNull(MediaLibrary.describe(image))))
        assertEquals(renamed.name, StackFitsReader.readMetadata(image)["source"])
        RandomAccessFile(image, "r").use { input ->
            input.seek(2 * 2880L) // primary header and pixels
            val size = requireNotNull(FitsHeaderParser.read(input)["NAXIS1"]).toLong()
            val next = input.filePointer + ((size + 2879L) / 2880L) * 2880L
            assertEquals(expected, next)
            input.seek(next)
            assertEquals("NEXT", FitsHeaderParser.read(input)["EXTNAME"])
        }
    }

    @Test fun renameKeepsSavedEditRecipeLoadableForRewrittenFits() = directory { root ->
        val linear = File(root, "stack-linear.fits")
        val identity = "${linear.canonicalPath}|1|1|prefix-sha256:abc"
        StackFitsWriter.write(linear, LinearImage(4, 4, 1, FloatArray(16) { it / 16f }), mapOf(
            "schema" to "indigo-stack-1", "source" to "capture.ser", "sourceIdentity" to identity))
        val store = MediaEditRecipeStore(File(root, "recipes"))
        val settings = MediaImageEditSettings(gamma = 1.4f)
        store.save(com.indigo.mobileobservatory.media.MediaImageEditing.prepare(linear), settings)

        val renamed = MediaRename.rename(linear, "stack-renamed", listOf(MediaLibrary.describe(linear)!!), store)

        // FITS metadata rewriting changes length/mtime, so the recipe must be re-fingerprinted
        // from the renamed file instead of reusing the stale tail of the old fingerprint.
        assertEquals(settings, store.load(renamed)!!.settings)
    }

    @Test fun renamingSiblingRefreshesRecipeOfRewrittenFits() = directory { root ->
        val recording = File(root, "capture.ser").apply { writeText("frames") }
        val linear = File(root, "stack-linear.fits")
        val identity = "${recording.canonicalPath}|${recording.length()}|${recording.lastModified()}|prefix-sha256:abc"
        StackFitsWriter.write(linear, LinearImage(4, 4, 1, FloatArray(16) { it / 16f }), mapOf(
            "schema" to "indigo-stack-1", "source" to recording.name, "sourceIdentity" to identity))
        val store = MediaEditRecipeStore(File(root, "recipes"))
        val settings = MediaImageEditSettings(gamma = 1.25f)
        store.save(com.indigo.mobileobservatory.media.MediaImageEditing.prepare(linear), settings)
        val indexed = listOf(MediaLibrary.describe(linear)!!)

        // Renaming the recording rewrites the sibling FITS metadata, which changes its
        // length/mtime; the recipe fingerprint must follow the rewritten content.
        MediaRename.rename(recording, "M42 Light", indexed, store)

        assertEquals(settings, store.load(linear)!!.settings)
    }

    @Test fun renameLeasesOnlyTheDependenciesThatItRewrites() = directory { root ->
        val source = File(root, "capture.ser").apply { writeText("recording") }
        val stack = File(root, "stack.fits")
        StackFitsWriter.write(stack, LinearImage(2, 2, 1, FloatArray(4)), mapOf("source" to source.name))
        val image = File(root, "derived.png").apply { writeText("pixels") }
        val json = MediaLineage.sidecar(image).apply { writeText("""{"source":"capture.ser"}""") }
        val unrelated = File(root, "other.png").apply { writeText("other") }
        MediaLineage.sidecar(unrelated).writeText("""{"source":"other.ser"}""")
        val indexed = listOf(image, stack, unrelated).map { requireNotNull(MediaLibrary.describe(it)) }
        for (held in listOf(stack, image, json)) {
            MediaUsageRegistry.acquire(held).use {
                val failure = runCatching { MediaRename.rename(source, "renamed", indexed) }.exceptionOrNull()
                assertEquals(held.name, MediaRename.BUSY, failure?.message)
                assertTrue(source.exists())
                assertEquals(source.name, StackFitsReader.readMetadata(stack)["source"])
                assertEquals(source.name, JSONObject(json.readText()).getString("source"))
            }
        }
        MediaUsageRegistry.acquire(unrelated).use {
            val renamed = MediaRename.rename(source, "renamed", indexed)
            assertEquals(renamed.name, StackFitsReader.readMetadata(stack)["source"])
            assertEquals(renamed.name, JSONObject(json.readText()).getString("source"))
        }
    }

    @Test fun lateSidecarFailureRestoresFitsBytesSidecarsAndSavedRecipes() = directory { root ->
        val source = File(root, "capture.ser").apply { writeText("recording") }
        val notes = MediaLineage.sidecar(source).apply { writeText("""{"source":"capture.ser"}""") }
        val stack = File(root, "stack.fits")
        StackFitsWriter.write(stack, LinearImage(4, 4, 1, FloatArray(16) { it / 16f }),
            mapOf("schema" to "indigo-stack-1", "source" to source.name))
        val store = MediaEditRecipeStore(File(root, "recipes"))
        val settings = MediaImageEditSettings(gamma = 1.35f)
        store.save(MediaImageEditing.prepare(stack), settings)
        val first = File(root, "first.png").apply { writeText("pixels") }
        val last = File(root, "last.png").apply { writeText("pixels") }
        val sidecars = listOf(first, last).map { image ->
            MediaLineage.sidecar(image).apply { writeText("""{"source":"capture.ser"}""") }
        }
        val original = (sidecars + listOf(notes, source, stack)).associateWith(File::readBytes)
        val indexed = listOf(stack, first, last).map { requireNotNull(MediaLibrary.describe(it)) }
        // Make the last atomic write fail after the FITS extension and two JSON files changed.
        val blocked = root.resolve(".last.json.rename.partial").apply { mkdir() }
        assertTrue(runCatching { MediaRename.rename(source, "renamed", indexed, store) }.isFailure)
        original.forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
        assertFalse(root.resolve("renamed.ser").exists())
        assertFalse(root.resolve("renamed.json").exists())
        assertEquals(settings, store.load(stack)!!.settings)
        assertTrue(root.listFiles()!!.none { it.name.startsWith(".rename-") })
        blocked.delete()
        assertTrue(MediaRename.rename(source, "renamed", indexed, store).exists())
    }
}
