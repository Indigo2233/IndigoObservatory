package com.indigo.mobileobservatory.media

import com.indigo.mobileobservatory.quality.starRevision
import com.indigo.mobileobservatory.recording.MediaLibrary
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
import java.time.Instant
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MediaRevisionTest {
    @get:Rule val temp = TemporaryFolder()
    private val modified = 1_700_000_000_000L

    @Test fun fractionalChangeTimeMustSettleBeforeCachingTheSample() {
        val changed = FileTime.from(Instant.ofEpochMilli(modified).plusNanos(999_900_000))
        assertFalse(canCacheMediaChangeTime(changed, modified)) // clock behind the file
        assertFalse(canCacheMediaChangeTime(changed, modified + 1_000)) // only 0.1 ms old
        assertFalse(canCacheMediaChangeTime(changed, modified + 1_999))
        assertTrue(canCacheMediaChangeTime(changed, modified + 2_000))
        assertFalse(canCacheMediaChangeTime(FileTime.fromMillis(modified), modified + 60_000))
    }

    @Test fun displayHintsCannotHideRapidRewritesAfterAStrictRead() {
        val file = temp.newFile("rewritten.fits")
        var previous: String? = null
        repeat(32) { value ->
            file.writeBytes(byteArrayOf(value.toByte()))
            assertTrue(file.setLastModified(modified))
            val display = requireNotNull(file.mediaDisplayRevision())
            assertNotEquals(previous, display)
            assertEquals(file.mediaRevision(), display)
            previous = display
        }
    }

    private fun write(file: File, gain: Int) {
        val header = listOf("SIMPLE  = T", "BITPIX  = 8", "NAXIS   = 2", "NAXIS1  = 256",
            "NAXIS2  = 256", "GAIN    = $gain", "END")
            .joinToString("") { it.padEnd(80) }.padEnd(2880)
        file.writeBytes(header.toByteArray() + ByteArray(23 * 2880) { gain.toByte() })
        assertTrue(file.setLastModified(modified))
    }

    @Test fun warmedMetadataAndSavedRecipeFollowNeitherReplacementNorInPlaceOverwrite() {
        val file = temp.newFile("light.fits")
        val store = MediaEditRecipeStore(temp.newFolder("recipes"))
        write(file, 11)
        val size = file.length()
        for (gain in listOf(12, 13)) {
            val revision = requireNotNull(file.starRevision())
            val key = MediaImageEditing.fingerprint(file)
            val indexed = listOf(requireNotNull(MediaLibrary.describe(file)))
            val prepared = PreparedMediaImage(file, key, 256, 256, MediaImagePixels(1, 1, 1, shortArrayOf(1)),
                MediaImageWindow(0f, 65535f), floatArrayOf(1f, 1f, 1f), emptyMap())
            store.save(prepared, MediaImageEditSettings(gamma = 1.5f))
            val recipe = requireNotNull(store.load(file))
            assertEquals(file, MediaLineage.recipeSource(recipe, indexed))
            val old = requireNotNull(StillFitsMetadata.quickRowSummary(file))
            assertTrue(old, old.contains("Gain ${gain - 1}"))
            assertEquals(old, StillFitsMetadata.quickRowSummary(file))
            if (gain == 12) {
                val replacement = temp.newFile("new.fits")
                write(replacement, gain)
                Files.move(replacement.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } else write(file, gain)
            assertEquals(size, file.length())
            assertEquals(modified, file.lastModified())
            assertNotEquals(revision, file.starRevision())
            assertNotEquals(key, MediaImageEditing.fingerprint(file))
            assertNull(store.load(file))
            assertNull(MediaLineage.recipeSource(recipe, indexed))
            assertTrue(requireNotNull(StillFitsMetadata.quickRowSummary(file)).contains("Gain $gain"))
            assertEquals("source_changed", runCatching {
                store.save(prepared, MediaImageEditSettings())
            }.exceptionOrNull()?.message)
        }
        val renamed = MediaRename.rename(file, "renamed", recipes = store)
        assertNull("Renaming B must not reattach A's stale recipe", store.load(renamed))
    }

    @Test fun detectsAChangeInEachSampleWithUnchangedSizeAndTime() {
        val file = temp.newFile("samples.fits")
        assertNull(file.starRevision())
        assertNull(temp.root.starRevision())
        file.writeBytes(ByteArray(512 * 1024))
        assertTrue(file.setLastModified(modified))
        val size = file.length()
        for (offset in listOf(0L, size / 2, size - 1)) {
            val old = requireNotNull(file.starRevision())
            assertEquals(old, file.starRevision())
            RandomAccessFile(file, "rw").use { it.seek(offset); it.write(123) }
            assertTrue(file.setLastModified(modified))
            assertEquals(size, file.length())
            assertNotEquals(old, requireNotNull(file.starRevision()))
        }
        assertTrue(file.delete())
        assertNull(file.starRevision())
    }
}
