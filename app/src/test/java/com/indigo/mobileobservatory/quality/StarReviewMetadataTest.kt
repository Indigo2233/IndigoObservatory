package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.sequence.FrameAcquisition
import com.indigo.mobileobservatory.sequence.CompletedSequenceIndex
import com.indigo.mobileobservatory.sequence.SessionFrame
import java.io.File
import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StarReviewMetadataTest {
    @get:Rule val folder = TemporaryFolder()
    private val notes by lazy { StarReviewNotes(folder.newFolder("files"), folder.newFolder("cache")) }

    private fun fits(name: String, vararg extra: Pair<String, String>): File {
        val cards = listOf("SIMPLE" to "T", "BITPIX" to "16", "NAXIS" to "2", "NAXIS1" to "16",
            "NAXIS2" to "16", "IMAGETYP" to "'LIGHT'") + extra
        val text = cards.joinToString("") { (key, value) -> (key.padEnd(8) + "= " + value).padEnd(80) }
        return folder.newFile("$name.fits").apply {
            writeBytes((text + "END").padEnd(2880).toByteArray(Charsets.US_ASCII) + ByteArray(2880))
        }
    }

    private fun item(file: File, n: Int = 1, saved: SessionFrame? = null) =
        StarReviewMember.build(file, "group", n, saved, notes)

    @Test fun sameGeometryUsesTheSameStampRegardlessOfLedgerTypeAndNeverInheritsUnknownGeometry() {
        val saved = SessionFrame("light.fits", "L", 10.0, 1.4, measurement = "valid",
            measurementVersion = StarQualityReader.VERSION, acquisition = FrameAcquisition(pixelFormat = "MONO16"))
        fun window(x: Int) = fits("light$x", "INDGCROP" to "T", "INDGWINX" to "$x", "INDGWINY" to "0")
        val first = window(0)
        val normal = item(first, 1, saved)
        val unknown = item(first, 2, saved.copy(imageType = "UNKNOWN"))
        assertTrue(normal.cropped)
        assertNotNull(normal.stamp)
        assertEquals(normal.stamp, unknown.stamp)
        assertEquals(normal.row.getString("signature"), unknown.row.getString("signature"))
        assertNotEquals(normal.stamp, item(window(4), 3, saved).stamp)
        assertNull(item(fits("incomplete", "INDGCROP" to "T"), 4, saved).stamp)
        assertNull(item(folder.newFile("image.jpg")).stamp)
        for (card in listOf("EDITED" to "T", "INDGRAW" to "F", "BUNIT" to "'display'")) {
            val edited = item(fits(card.first, card), 5, saved)
            assertEquals("unsupported", edited.status)
            assertFalse(edited.light)
        }
    }

    @Test fun reviewAndSingleFrameRejectTheSameUnsupportedMetadataEvenWithCachedMetrics() {
        val saved = SessionFrame("old.fits", "L", 10.0, 1.4, measurement = "valid",
            measurementVersion = StarQualityReader.VERSION)
        val invalid = item(fits("badscale", "BSCALE" to "0"), saved = saved)
        assertEquals("unsupported", invalid.status)
        assertFalse(invalid.row.has("hfr"))
        assertEquals("simulated", item(fits("demo", "IMAGETYP" to "'Simulation'")).status)
        assertEquals("unmeasured", item(fits("negative", "XBAYROFF" to "-1")).status)
    }

    @Test fun importedFramesUseExposureTimeAndStableNumbersAcrossUtcMidnight() {
        val times = listOf("2026-04-10T23:55:00", "2026-04-10T23:55:00.250", "2026-04-10T23:59:59Z",
            "2026-04-11T00:01:00", "2026-04-11T00:03:00", "2026-04-11T00:05:00")
        val input = listOf(5, 3, 1, 4, 0, 2).mapIndexed { i, index ->
            val file = fits("sky$index", "DATE-OBS" to "'${times[index]}'")
            assertTrue(file.setLastModified(1_700_000_000_000L - index * 5_000L))
            item(file, i + 1)
        }
        val rows = StarReviewMember.inCaptureOrder(input)
        assertEquals(times.indices.map { "sky$it.fits" }, rows.map { it.name })
        assertEquals((1..6).toList(), rows.map { it.number })
        assertEquals(Instant.parse("2026-04-10T23:55:00.250Z").toEpochMilli(), rows[1].time)
        val index = StarReviewIndex(rows)
        val filter = JSONObject().put("night", "2026-04-10 UTC")
        val page = index.page(JSONObject().put("filters", filter).put("sort", "capture")
            .put("descending", true).put("keptOnly", false), 0)
        assertEquals(6, page.getInt("total"))
        assertEquals(6, page.getJSONArray("frames").getJSONObject(0).getInt("number"))
    }

    @Test fun explicitCaptureZoneWinsAndInvalidDatesDontInventANight() {
        val local = item(fits("zone", "DATE-OBS" to "'2026-04-11T05:00:00'", "TIMEZONE" to "'Asia/Shanghai'"))
        assertEquals("2026-04-11", local.row.getString("night"))
        val offset = item(fits("offset", "DATE-OBS" to "'2026-04-11T00:05:00+08:00'"))
        assertEquals(Instant.parse("2026-04-10T16:05:00Z").toEpochMilli(), offset.time)
        assertEquals("2026-04-10 UTC+08:00", offset.row.getString("night"))
        val unknown = item(fits("unknown", "DATE-OBS" to "'not a date'"))
        assertNull(unknown.time)
        assertFalse(unknown.row.has("night"))
    }

    @Test fun legacyDirectoryAndGalleryAgreeAfterRecopyingFilesInReverseOrder() {
        val earlier = fits("second", "DATE-OBS" to "'2026-04-10T23:59:00'")
        val later = fits("first", "DATE-OBS" to "'2026-04-11T00:01:00'")
        assertTrue(later.setLastModified(1_700_000_000_000L))
        val files = CompletedSequenceIndex.readUnlistedFrames(folder.root, sequenceOf(later.name, earlier.name), false)
        assertEquals(listOf(earlier.name, later.name), files.map { it.name })
        files.forEachIndexed { i, row ->
            val file = folder.root.resolve(row.name)
            val archived = item(file, i + 1, row)
            assertEquals(item(file).time, archived.time)
            assertEquals("2026-04-10 UTC", archived.row.getString("night"))
        }
    }
}
