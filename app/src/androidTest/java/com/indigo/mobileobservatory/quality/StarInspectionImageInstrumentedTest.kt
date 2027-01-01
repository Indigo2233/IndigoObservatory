package com.indigo.mobileobservatory.quality

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.os.Debug
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.camera.CameraPreviewSettings
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.PreviewPipeline
import com.indigo.mobileobservatory.media.CameraImagePreview
import com.indigo.mobileobservatory.media.MediaImageMemory
import com.indigo.mobileobservatory.media.MediaImageRegion
import com.indigo.mobileobservatory.media.MediaThumbnailLoader
import com.indigo.mobileobservatory.media.StillFitsMetadata
import com.indigo.mobileobservatory.media.CameraRegionSource
import com.indigo.mobileobservatory.recording.FITSWriter
import com.indigo.mobileobservatory.recording.MediaLibrary
import com.indigo.mobileobservatory.sequence.CompletedSequenceIndex
import com.indigo.mobileobservatory.stacking.LinearImage
import com.indigo.mobileobservatory.stacking.StackFitsWriter
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** Exercise the real FITS writer, native layout, Android decoder and Canvas composition together. */
@RunWith(AndroidJUnit4::class)
class StarInspectionImageInstrumentedTest {
    @get:Rule val folder = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)

    @Test fun thumbnailCancellationAndFailedValidationRecycleOnlyUnpublishedImages() {
        fun raw() = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        for (failure in listOf(CancellationException(), OutOfMemoryError(), IllegalStateException())) {
            val image = raw()
            assertSame(failure, runCatching {
                MediaThumbnailLoader.transfer(image) { throw failure }
            }.exceptionOrNull())
            assertTrue(image.isRecycled)
        }
        val stale = raw()
        assertNull(MediaThumbnailLoader.transfer(stale) { null })
        assertTrue(stale.isRecycled)
        val valid = raw()
        assertSame(valid, MediaThumbnailLoader.transfer(valid) { it })
        assertFalse(valid.isRecycled)
        val smaller = MediaThumbnailLoader.transfer(valid) { MediaThumbnailLoader.centerCropSquareBitmap(it, 32) }!!
        assertTrue(valid.isRecycled)
        assertFalse(smaller.isRecycled)
        smaller.recycle()
    }

    private fun source(
        width: Int, height: Int, format: PixelFormat = PixelFormat.MONO8,
        rotation: Int = 0, flipH: Boolean = false, flipV: Boolean = false,
        flat: Boolean = false, settings: CameraPreviewSettings = CameraPreviewSettings()
    ): InspectionFile {
        val file = folder.newFile("field-${width}x$height-$format.fits")
        val data = ByteArray(width * height * format.bytesPerPixel)
        for (y in 0 until height) for (x in 0 until width) {
            // A distinct pattern along each axis and a strong CFA phase difference expose
            // transposed slots, one-pixel offsets, missing neighbour samples and colour swaps.
            val base = if (flat) 60 else 15 + (17 * x + 29 * y + x / 31 * 13 + y / 17 * 7) % 131
            val phase = if (format.isBayer) 24 * ((x and 1) + (y and 1)) else 0
            val value = (base + phase) shl (format.nativeBits - 8)
            val offset = (y * width + x) * format.bytesPerPixel
            data[offset] = value.toByte()
            if (format.isHighBit) data[offset + 1] = (value ushr 8).toByte()
        }
        FITSWriter().write(file, FrameData(data, width, height, format, 1, 1), 1f, 100f, imageType = "LIGHT")
        return InspectionFile(file, rotation = rotation, flipH = flipH, flipV = flipV, settings = settings,
            sourceCurrent = { true })
    }

    private inline fun InspectionFile.inspect(
        locked: CameraRegionSource? = null, block: (InspectionImage) -> Unit
    ) = use {
        val image = InspectionImage.prepare(it, locked) { false }
        try {
            block(image)
        } finally {
            image.cachedOverview?.recycle()
        }
    }

    private inline fun Bitmap.checkPixels(block: (Bitmap) -> Unit) {
        try { block(this) } finally { recycle() }
    }

    private fun JSONObject.rect(display: Boolean = false): Rect {
        fun dim(name: String) = getInt(if (display) "display" + name.replaceFirstChar { it.uppercaseChar() } else name)
        val x = dim("left")
        val y = dim("top")
        return Rect(x, y, x + dim("width"), y + dim("height"))
    }

    private fun assertPixels(label: String, original: Bitmap, area: Rect, actual: Bitmap, x: Int = 0, y: Int = 0) {
        val expected = IntArray(area.width() * area.height())
        val pixels = IntArray(expected.size)
        original.getPixels(expected, 0, area.width(), area.left, area.top, area.width(), area.height())
        actual.getPixels(pixels, 0, area.width(), x, y, area.width(), area.height())
        assertArrayEquals(label, expected, pixels)
    }

    private fun verify(source: InspectionFile) = source.inspect { image ->
        val plan = mapOf("block" to "128")
        val layout = image.layout(plan)
        val reference = CameraImagePreview.prepare(source.file, source.settings)
        reference.bitmap.checkPixels { full ->
            assertEquals(reference.window, image.preview.window)
            assertTrue(full.sameAs(image.overview { false }))
            assertNotEquals(full.getPixel(8, 11), full.getPixel(25, 21))
            assertEquals(full.width, layout.getInt("width"))
            assertEquals(full.height, layout.getInt("height"))
            val side = layout.getInt("blockSize")
            assertEquals(128, side)
            val tiles = layout.getJSONArray("tiles")
            assertEquals(9, tiles.length())
            image.atlas(plan) { false }.checkPixels { atlas ->
                assertEquals(side * 3, atlas.width)
                assertEquals(side * 3, atlas.height)
                for (i in 0..8) {
                    val tile = tiles.getJSONObject(i)
                    val left = (full.width - side) * (i % 3) / 2
                    val top = (full.height - side) * (i / 3) / 2
                    assertEquals(i, tile.getInt("index"))
                    assertEquals(Rect(left, top, left + side, top + side), tile.rect())
                    assertPixels("source tile $i", full, tile.rect(), atlas, i % 3 * side, i / 3 * side)
                }
                verifyDisplay(image, layout, full, atlas)
            }
            for ((x, y) in listOf(173 to 169, 0 to 0, full.width - 1 to full.height - 1)) {
                val query = plan + mapOf("x" to x.toString(), "y" to y.toString())
                val window = image.layout(query).getJSONObject("window")
                val left = (x - side / 2).coerceIn(0, full.width - side)
                val top = (y - side / 2).coerceIn(0, full.height - side)
                assertEquals(Rect(left, top, left + side, top + side), window.rect())
                image.window(query) { false }.checkPixels { sample ->
                    assertEquals(side, sample.width)
                    assertEquals(side, sample.height)
                    assertPixels("window at $x,$y", full, window.rect(), sample)
                }
            }
        }
    }

    /** The encoded atlas stays in sensor order. Apply the display transform once on both
     * bitmaps, then verify all nine displayed slots against the Android-transformed image. */
    private fun verifyDisplay(image: InspectionImage, layout: JSONObject, full: Bitmap, atlas: Bitmap) {
        val matrix = Matrix().apply {
            setRotate(image.rotation.toFloat())
            postScale(if (image.flipH) -1f else 1f, if (image.flipV) -1f else 1f)
        }
        if (matrix.isIdentity) return
        val displayed = Bitmap.createBitmap(full, 0, 0, full.width, full.height, matrix, false)
        displayed.checkPixels { reference ->
            assertEquals(reference.width, layout.getInt("displayWidth"))
            assertEquals(reference.height, layout.getInt("displayHeight"))
            val bounds = RectF(0f, 0f, full.width.toFloat(), full.height.toFloat())
            matrix.mapRect(bounds)
            val tiles = layout.getJSONArray("tiles")
            val slots = mutableSetOf<Int>()
            Bitmap.createBitmap(atlas, 0, 0, atlas.width, atlas.height, matrix, false).checkPixels { transformed ->
                val side = transformed.width / 3
                for (i in 0..8) {
                    val tile = tiles.getJSONObject(i)
                    val slot = tile.getInt("displayIndex")
                    assertTrue(slot in 0..8 && slots.add(slot))
                    val expected = RectF(tile.rect())
                    matrix.mapRect(expected)
                    expected.offset(-bounds.left, -bounds.top)
                    assertEquals(Rect().also { expected.round(it) }, tile.rect(display = true))
                    assertPixels("display tile $i in slot $slot", reference, tile.rect(display = true),
                        transformed, slot % 3 * side, slot / 3 * side)
                }
            }
        }
    }

    @Test fun thumbnailFollowsAtomicReplacementWithIdenticalSizeAndTimestamp() = runBlocking {
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun getCacheDir() = folder.root
        }
        fun write(name: String, brightLeft: Boolean) = folder.newFile(name).also { file ->
            val pixels = ByteArray(192 * 192) { if ((it % 192 < 96) == brightLeft) 120 else 10 }
            FITSWriter().write(file, FrameData(pixels, 192, 192, PixelFormat.MONO8, 1, 1),
                1f, if (brightLeft) 100f else 101f, imageType = "LIGHT")
            assertTrue(file.setLastModified(1_700_000_000_000L))
        }
        val source = write("light.fits", true)
        fun checkOrientation(bitmap: Bitmap, brightLeft: Boolean) {
            val left = bitmap.getPixel(bitmap.width / 4, bitmap.height / 2) and 255
            val right = bitmap.getPixel(bitmap.width * 3 / 4, bitmap.height / 2) and 255
            assertTrue("left=$left right=$right", if (brightLeft) left > right else right > left)
        }
        suspend fun checkThumbnail(brightLeft: Boolean) {
            val thumbnail = requireNotNull(MediaThumbnailLoader.loadSquareThumbnail(context, source, 192))
            thumbnail.asAndroidBitmap().checkPixels { checkOrientation(it, brightLeft) }
            val summary = requireNotNull(StillFitsMetadata.quickRowSummary(source))
            assertTrue(summary, summary.contains(if (brightLeft) "Gain 100" else "Gain 101"))
        }
        checkThumbnail(true)
        assertTrue(folder.root.resolve("media_thumbs_192").listFiles().orEmpty().any { it.extension == "jpg" })
        for (atomic in listOf(true, false)) {
            val nextLeft = !atomic
            val replacement = write("incoming-$atomic.fits", nextLeft)
            assertEquals(source.length(), replacement.length())
            assertEquals(source.lastModified(), replacement.lastModified())
            InspectionFile(source, sourceCurrent = { true }).use { pin ->
                val image = InspectionImage.prepare(pin, null) { false }
                checkOrientation(image.overview { false }, !nextLeft)
                if (atomic) {
                    Files.move(replacement.toPath(), source.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } else {
                    source.writeBytes(replacement.readBytes())
                    assertTrue(source.setLastModified(replacement.lastModified()))
                }
                assertFalse(pin.matches())
                assertNull(openSavedInspection(source, mapOf("contentRevision" to pin.revision), true) { true })
                assertNull(MediaThumbnailLoader.loadSquareThumbnail(context, source, 192, pin.revision))
                assertEquals("source_changed", runCatching { image.overview { false } }.exceptionOrNull()?.message)
                assertEquals("source_changed", runCatching { image.atlas(emptyMap()) { false } }.exceptionOrNull()?.message)
                image.cachedOverview?.recycle()
            }
            checkThumbnail(nextLeft)
            checkThumbnail(nextLeft) // Warm disk cache.
            InspectionFile(source, sourceCurrent = { true }).use { pin ->
                val image = InspectionImage.prepare(pin, null) { false }
                image.overview { false }.checkPixels { checkOrientation(it, nextLeft) }
                image.atlas(emptyMap()) { false }.checkPixels { checkOrientation(it, nextLeft) }
            }
        }
    }

    // This is mandatory on the app filesystem even if a Windows JVM cannot create symlinks.
    @Test fun redirectedDirectoriesManifestsAndMembersStayOutsideBothGalleries() {
        val captures = folder.newFolder("captures")
        val recordings = folder.newFolder("recordings")
        val external = folder.newFolder("external")
        val image = external.resolve("light.fits")
        FITSWriter().write(image, FrameData(ByteArray(64), 8, 8, PixelFormat.MONO8, 1, 1), 1f, 100f, imageType = "LIGHT")
        val manifest = """{"phase":"Completed","frames":[{"name":"light.fits","frameId":"f","exposureSeconds":1.0}]}"""
        external.resolve("session.json").writeText(manifest)
        val sequences = captures.resolve("Sequences")
        val real = sequences.resolve("real").apply { check(mkdirs()) }
        real.resolve("session.json").writeText(manifest)
        val redirected = sequences.resolve("redirected").apply { check(mkdirs()) }
        val run = recordings.resolve("FITS/run").apply { check(mkdirs()) }
        val good = image.copyTo(run.resolve("complete.fits"))
        val shortcut = recordings.resolve("FITS/alias")
        val links = listOf(
            real.resolve(image.name) to image,
            redirected.resolve("session.json") to external.resolve("session.json"),
            sequences.resolve("alias") to external,
            shortcut to external,
            run.resolve(image.name) to image
        )
        try {
            for ((alias, target) in links) android.system.Os.symlink(target.path, alias.path)
            assertTrue(links.all { (alias, _) -> Files.isSymbolicLink(alias.toPath()) })
            val index = CompletedSequenceIndex(captures)
            val group = index.list().single()
            assertNull(index.resolveCover(group.id))
            assertNull(requireNotNull(index.resolve(group.id)).resolve("f"))
            assertNull(MediaLibrary.describePlayerTarget(shortcut, recordings, captures, null))
            assertTrue(inspectionMembers(shortcut).isEmpty())
            assertEquals(listOf(good), inspectionMembers(run))
            assertEquals(listOf(good), MediaLibrary.listImages(recordings, captures).map { it.file })
        } finally {
            links.forEach { (alias, _) -> Files.deleteIfExists(alias.toPath()) }
        }
    }

    @Test fun oddAndEvenSensorGridsKeepBayerPhaseAndOrientationAtEveryTileEdge() {
        verify(source(426, 390))
        val colour = CameraPreviewSettings(redGain = 1.13f, blueGain = 0.81f)
        verify(source(427, 397, PixelFormat.BAYER_RG8, rotation = 90, settings = colour))
        verify(source(426, 391, PixelFormat.BAYER_BG12, rotation = 270, flipV = true, settings = colour))
        verify(source(429, 394, rotation = 180, flipH = true))
    }

    @Test fun smallAndStarlessFramesRemainInspectableWithAClampedMosaic() {
        val field = source(95, 81, flat = true)
        field.inspect { image ->
            val summary = runBlocking { StarQualityReader.measure(field.file, field.revision, details = true) }
            assertEquals("few_stars", summary.getString("status"))
            assertEquals(0, summary.getInt("validStars"))
            assertTrue(summary.isNull("hfr"))
            val query = mapOf("block" to "512")
            val layout = image.layout(query)
            assertEquals(27, layout.getInt("blockSize"))
            image.atlas(query) { false }.checkPixels { atlas ->
                assertEquals(81, atlas.width)
                assertEquals(81, atlas.height)
                assertEquals(image.overview { false }.getPixel(94, 80), atlas.getPixel(80, 80))
            }
            image.window(query) { false }.checkPixels { window ->
                assertTrue(window.sameAs(image.overview { false }))
            }
        }
        source(2, 9).inspect { image ->
            assertEquals(0, image.layout(emptyMap()).getJSONArray("tiles").length())
            image.window(emptyMap()) { false }.checkPixels { assertTrue(it.sameAs(image.overview { false })) }
        }
    }

    @Test fun lockedFloatAndRgbStacksKeepTheirOwnRangeAndReuseTheDecodedOverview() {
        for (channels in listOf(1, 3)) {
            fun stack(number: Int): InspectionFile {
                val file = folder.root.resolve("float-$channels-$number.fits")
                StackFitsWriter.write(file, LinearImage(420, 390, channels,
                    FloatArray(420 * 390 * channels) { number + it % 251 / 250f }))
                return InspectionFile(file, sourceCurrent = { true })
            }
            stack(0).inspect { first ->
                stack(4).inspect(first.preview) { next ->
                    assertNotEquals(first.preview.sourceRange, next.preview.sourceRange)
                    assertNull(StarQualityReader.fitsRequest(next.preview.source))
                    val decoded = requireNotNull(next.cachedOverview)
                    assertSame(decoded, next.overview { error("Unexpected second decode") })
                    assertNotEquals(decoded.getPixel(0, 0), decoded.getPixel(77, 23))
                    next.atlas(mapOf("block" to "128")) { false }.checkPixels { atlas ->
                        assertPixels("locked float tile", decoded, Rect(0, 0, 128, 128), atlas)
                    }
                    next.releaseOverview()
                    try { assertTrue(decoded.sameAs(next.overview { false })) } finally { decoded.recycle() }
                }
            }
        }
    }

    @Test fun lockedStretchAndLargeNativeWindowsDoNotSampleTheScaledOverview() {
        val settings = CameraPreviewSettings(autoStretch = false, blackPoint = 21, whitePoint = 193)
        source(421, 393, settings = settings).inspect { first ->
            source(1539, 1541).inspect(first.preview) { next ->
                assertEquals(settings, next.preview.settings)
                assertEquals(first.preview.window, next.preview.window)
                assertNull(next.cachedOverview)
                assertEquals(1541, next.preview.originalHeight)
                val query = mapOf("block" to "512", "x" to "1538", "y" to "1540")
                assertEquals(512, next.layout(query).getInt("blockSize"))
                val corner = MediaImageRegion(1027, 1029, 512, 512)
                CameraImagePreview.renderRegion(next.preview, corner).checkPixels { native ->
                    next.window(query) { false }.checkPixels { assertTrue(native.sameAs(it)) }
                    next.atlas(query) { false }.checkPixels { atlas ->
                        assertEquals(1536, atlas.width)
                        assertEquals(1536, atlas.height)
                        assertPixels("full resolution lower right", native, Rect(0, 0, 512, 512), atlas, 1024, 1024)
                    }
                }
                assertNull(next.cachedOverview)
                val overview = next.overview { false }
                assertEquals(1024, overview.height)
                assertSame(overview, next.overview { false })
            }
        }
    }

    @Test fun atlasBoundsAndSeparateHeapAndBitmapBudgetsAreEnforcedBeforeAllocation() {
        val tile = 512L * 512
        val managed = 12 * tile
        val native = 44 * tile
        assertFalse(MediaImageMemory.admitted(managed, native, heapFree = 8 * tile, systemFree = 512 * tile))
        assertFalse(MediaImageMemory.admitted(managed, native, heapFree = 512 * tile, systemFree = 64 * tile))
        assertFalse(MediaImageMemory.admitted(managed, native, 512 * tile, 128 * tile, reserve = 80 * tile))
        assertTrue(MediaImageMemory.admitted(managed, native, 512 * tile, 128 * tile))
        source(411, 399).inspect { image ->
            for (bad in listOf("block" to "4096", "block" to "0", "x" to "-1", "y" to "399")) {
                assertThrows(IllegalArgumentException::class.java) { image.layout(mapOf(bad)) }
            }
            assertFalse(image.overview { false }.isRecycled)
        }
    }

    @Test fun previewQueueWithoutInspectionReturnsTheOriginalBuffersWithoutFullFrameCopies() = runBlocking {
        // Freeze rendering only to isolate the camera callback and latest-frame queue.
        // Two recycled buffers deliver 128 MiB of input without repeated sample allocation.
        val frames = List(2) { FrameData(ByteArray(2048 * 1024), 2048, 1024, PixelFormat.MONO8, it.toLong(), 0) }
        val pipeline = PreviewPipeline(this, renderFrame = { error("rendering paused") }, targetFps = 30)
        var released = 0
        var wrongBuffer = false
        val run = pipeline.start(paused = { true }, recycleBuffer = { data ->
            if (data !== frames[released % 2].data) wrongBuffer = true
            released++
        })
        fun delivered(i: Int) = pipeline.submit(frames[i % 2], expectedGeneration = run)
        fun allocated() = Debug.getRuntimeStat("art.gc.bytes-allocated")?.toLongOrNull()
        try {
            repeat(8, ::delivered)
            assertFalse(pipeline.needsNativeSource)
            val before = allocated()
            repeat(64, ::delivered)
            val after = allocated()
            if (before != null && after != null) {
                // Process-wide counters include other Android work. Even a quarter of the
                // delivered byte count leaves a wide margin for that and normal queue objects.
                val bytes = after - before
                assertTrue("allocated $bytes bytes for 64 submissions", bytes in 0L until 32L * 1024 * 1024)
            }
            assertFalse(pipeline.needsNativeSource)
            assertEquals(71, released)
        } finally {
            pipeline.close()
        }
        assertEquals(72, released)
        assertFalse(wrongBuffer)
    }

    @Test fun cancellationInsideATileAndAChangedSourceCannotPublishPartialOrStaleImages() {
        val field = source(413, 389)
        field.use {
            assertThrows(CancellationException::class.java) {
                InspectionImage.prepare(field, null) { true }
            }
            assertTrue(field.matches())
        }
        val second = source(415, 391)
        second.inspect { image ->
            val query = mapOf("block" to "128")
            var checksPerTile = 0
            image.window(query) { checksPerTile++; false }.recycle()
            assertTrue(checksPerTile > 1)
            var checks = 0
            // One complete tile, then cancel during the next decode.
            assertThrows(CancellationException::class.java) {
                image.atlas(query) { ++checks > checksPerTile + 2 }
            }
            assertTrue(checks > checksPerTile)
            assertThrows(CancellationException::class.java) { image.window(query) { true } }
            assertFalse(image.overview { false }.isRecycled)
            image.atlas(query) { false }.checkPixels { assertEquals(384, it.width) }
            second.file.appendBytes(byteArrayOf(0))
            assertFalse(second.matches())
            assertEquals("source_changed", assertThrows(IllegalArgumentException::class.java) {
                image.window(query) { false }
            }.message)
        }
    }
}
