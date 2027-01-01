package com.indigo.mobileobservatory.quality

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.recording.FITSWriter
import com.indigo.mobileobservatory.stacking.DemosaicAlgorithm
import com.indigo.mobileobservatory.stacking.FitsSequenceStackSource
import com.indigo.mobileobservatory.stacking.StackTarget
import com.indigo.mobileobservatory.stacking.StackMode
import com.indigo.mobileobservatory.stacking.StackTaskPhase
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** Exercise the Android transport targets, JNI, persisted review and real offline coordinator
 * together. No camera, motor command, calibration master or stack execution is needed. */
@RunWith(AndroidJUnit4::class)
class ReviewToStackInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    @get:Rule val folder = TemporaryFolder(app.cacheDir)

    private fun lights(): List<File> {
        val field = ByteArray(384 * 384) { n ->
            val dx = n % 64 - 32.0
            val dy = n / 384 % 64 - 32.0
            (13 + 180 * exp(-(dx * dx + dy * dy) / 12.5)).roundToInt().toByte()
        }
        val epoch = Instant.parse("2026-01-14T23:45:00Z")
        return (1..60).map { index ->
            val file = folder.newFile("light-$index.fits")
            field[0] = index.toByte() // Pixel identity survives renaming and ordering changes.
            FITSWriter().write(file, FrameData(field, 384, 384, PixelFormat.MONO8, index.toLong(), 1),
                30f, 80f, cameraName = "Main", filterName = if (index % 2 == 0) "L" else "R",
                exposureStartedAt = epoch.plusSeconds(index * 30L), imageType = "LIGHT")
            file
        }
    }

    private fun identitySuffix(files: List<File>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (file in files) {
            for (part in listOf(file.canonicalPath, requireNotNull(file.starRevision()))) {
                digest.update(part.toString().toByteArray())
                digest.update(0.toByte())
            }
        }
        return "|fits:" + digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    @Test fun largeBayerAtlasAndMeasurementCannotOutliveAnInPlaceReplacement() = runBlocking {
        val store = ViewModelStore()
        lateinit var vm: CameraViewModel
        instrumentation.runOnMainSync {
            vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[CameraViewModel::class.java]
        }
        val service = StarInspectionService(this, InspectionSources(vm))
        val owner = StarInspectionService.LOCAL
        try {
            val file = folder.newFile("raw-light.fits")
            writeSequencePerformanceFits(file, 6000, 4000, bayer = true)
            val pin = mapOf("action" to "pin", "source" to "saved", "id" to file.absolutePath)
            val info = service.record(pin, owner) { true }
            assertTrue(info.getBoolean("canMeasure"))
            val key = info.getString("key")
            val measure = mapOf("action" to "measure", "key" to key)
            service.image(mapOf("action" to "atlas", "key" to key), owner, { true }) { atlas ->
                try {
                    assertEquals(768, atlas.width)
                    assertEquals(768, atlas.height)
                    assertNotEquals(atlas.getPixel(8, 8), atlas.getPixel(759, 759))
                } finally { atlas.recycle() }
            }
            val result = service.record(measure, owner) { true }
            assertEquals("valid", result.getString("status"))
            assertEquals(9, result.getInt("coverage"))
            assertTrue(result.getInt("validStars") > 0 && result.getDouble("hfr") > 0.0)
            val replacement = file.copyTo(folder.root.resolve("replacement.fits"))
            check(replacement.setLastModified(file.lastModified()))
            check(replacement.renameTo(file))
            // A live pin whose bytes changed is a 409 conflict. Re-pinning retires the old key (404).
            val stale = runCatching { service.record(measure, owner) { true } }.exceptionOrNull()
            assertTrue("Expected a source conflict, got $stale", stale is IllegalStateException)
            assertEquals("source_changed", stale?.message)
            val next = service.record(pin, owner) { true }
            assertNotEquals(key, next.getString("key"))
            assertTrue(runCatching { service.record(measure, owner) { true } }.exceptionOrNull() is NoSuchElementException)
        } finally {
            service.discard()
            instrumentation.runOnMainSync { store.clear() }
        }
    }

    @Test fun directoryReviewRecoversFromDeletionAndAnInPlaceRewriteWithoutAdoptingEither() = runBlocking {
        val store = ViewModelStore()
        lateinit var vm: CameraViewModel
        instrumentation.runOnMainSync {
            vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[CameraViewModel::class.java]
        }
        val service = StarInspectionService(this, InspectionSources(vm))
        val owner = StarInspectionService.LOCAL
        try {
            val images = lights()
            val items = JSONArray().put(JSONObject().put("id", folder.root.absolutePath))
            val key = service.reviews.handle(JSONObject().put("action", "open").put("items", items), owner) { true }
                .getString("key")
            val query = JSONObject().put("filters", JSONObject()).put("sort", "capture")
                .put("descending", false).put("keptOnly", true)
            suspend fun call(action: String, args: JSONObject = JSONObject()) = service.reviews.handle(
                args.put("action", action).put("query", query).put("key", key), owner) { true }
            suspend fun page() = call("page", JSONObject().put("offset", 0))
            val before = page()
            val gone = before.getJSONArray("frames").getJSONObject(11).getString("id")
            assertTrue(images[11].delete())
            val reply = call("submit", JSONObject().put("replace", false).put("revision", before.getLong("revision")))
            assertEquals("stale", reply.getString("status"))
            assertEquals(gone, reply.getJSONObject("issue").getString("id"))
            val rewritten = images[15]
            val time = rewritten.lastModified()
            java.io.RandomAccessFile(rewritten, "rw").use {
                it.seek(it.length() - 1)
                val old = it.read()
                it.seek(it.length() - 1)
                it.write(old xor 1)
            }
            assertTrue(rewritten.setLastModified(time))
            query.put("keptOnly", false)
            val frames = page().getJSONArray("frames")
            val changed = frames.getJSONObject(15)
            assertEquals(60, frames.length())
            assertFalse(changed.getBoolean("available"))
            assertFalse(frames.getJSONObject(11).getBoolean("available"))
            val ids = listOf(gone, changed.getString("id"))
            suspend fun mark(excluded: Boolean) {
                ids.forEach { id -> call("mark", JSONObject().put("id", id).put("excluded", excluded)) }
            }
            try {
                mark(true)
                query.put("keptOnly", true)
                val preview = page()
                assertEquals(58, preview.getInt("total"))
                withTimeout(15_000) { vm.stacking.calibration.state.first { it.initialized && !it.busy } }
                val accepted = call("submit", JSONObject().put("replace", false)
                    .put("revision", preview.getLong("revision")))
                assertEquals("ready", accepted.getString("status"))
                val remaining = images.filterIndexed { i, _ -> i != 11 && i != 15 }
                assertTrue(vm.stacking.task.value.source!!.identity.endsWith(identitySuffix(remaining)))
            } finally { mark(false) }
        } finally {
            service.discard()
            instrumentation.runOnMainSync { store.clear() }
        }
    }

    @Test fun reviewCachesTheRightFrameAndHandsOffExactlyTheConfirmedFiles() = runBlocking {
        val store = ViewModelStore()
        lateinit var vm: CameraViewModel
        instrumentation.runOnMainSync {
            vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[CameraViewModel::class.java]
        }
        val service = StarInspectionService(this, InspectionSources(vm))
        val owner = StarInspectionService.LOCAL
        try {
            val images = lights()
            val digest = MessageDigest.getInstance("SHA-256")
            val before = images.map { digest.digest(it.readBytes()) }
            val items = JSONArray(images.map { JSONObject().put("id", it.absolutePath) })
            val query = JSONObject().put("filters", JSONObject()).put("sort", "capture")
                .put("descending", false).put("keptOnly", false)
            suspend fun open() = service.reviews.handle(JSONObject().put("action", "open")
                .put("items", items), owner) { true }.getString("key")
            var key = open()
            suspend fun call(action: String, args: JSONObject = JSONObject()) = service.reviews.handle(
                args.put("action", action).put("query", query).put("key", key), owner) { true }
            suspend fun page() = call("page", JSONObject().put("offset", 0))
            val initial = page()
            assertEquals(60, initial.getInt("unmeasured"))
            assertEquals(2, initial.getJSONObject("options").getJSONArray("filter").length())
            val chosen = initial.getJSONArray("frames").getJSONObject(35)
            assertEquals("light-36.fits", chosen.getString("name"))
            val id = chosen.getString("id")
            suspend fun pin() = service.record(mapOf("action" to "pin", "source" to "review",
                "review" to key, "id" to id), owner) { true }
            val firstPin = pin()
            assertFalse(firstPin.has("summary"))
            val single = service.record(mapOf("action" to "measure", "model" to "gaussian",
                "key" to firstPin.getString("key")), owner) { true }
            assertTrue(single.has("psf"))
            assertTrue(single.getBoolean("reviewUpdated"))
            val refreshed = page()
            assertEquals(59, refreshed.getInt("unmeasured"))
            val measuredRow = refreshed.getJSONArray("frames").getJSONObject(35)
            assertEquals(id, measuredRow.getString("id"))
            assertEquals(single.getDouble("fwhm"), measuredRow.getDouble("fwhm"), 0.0001)
            val batch = call("begin", JSONObject().put("batchTicket", refreshed.getString("batchTicket")))
            assertEquals(59, batch.getInt("total"))
            repeat(59) { pos ->
                val done = call("next", JSONObject().put("batch", batch.getString("batch")).put("index", pos))
                assertEquals(pos + 1, done.getInt("done"))
            }
            assertEquals(0, page().getInt("unmeasured"))
            val measured = pin()
            val summary = measured.getJSONObject("summary")
            assertEquals("valid", summary.getString("status"))
            assertEquals(9, summary.getInt("coverage"))
            val q = mapOf("key" to measured.getString("key"), "block" to "128")
            service.image(q + ("action" to "atlas"), owner, { true }) { image ->
                assertEquals(384, image.width)
                assertEquals(384, image.height)
                image.recycle()
            }
            val detailed = service.record(q + ("action" to "measure"), owner) { true }
            assertEquals(summary.getDouble("hfr"), detailed.getDouble("hfr"), 0.001)
            assertTrue(detailed.has("distribution"))
            assertFalse(detailed.has("reviewUpdated"))
            service.record(q + ("action" to "release"), owner) { true }
            suspend fun mark(excluded: Boolean) {
                assertTrue(call("mark", JSONObject().put("id", id).put("excluded", excluded)).getBoolean("ok"))
            }
            mark(true)
            try {
                call("close")
                key = open()
                assertEquals(9, pin().getJSONObject("summary").getInt("coverage"))
                assertEquals(59, page().getInt("kept"))
                assertTrue(page().getJSONArray("frames").getJSONObject(35).getBoolean("excluded"))
                query.put("keptOnly", true)
                val selection = page()
                assertTrue(selection.getBoolean("canSubmit"))
                withTimeout(15_000) { vm.stacking.calibration.state.first { it.initialized && !it.busy } }
                val reply = call("submit", JSONObject().put("replace", false)
                    .put("revision", selection.getLong("revision")))
                assertEquals("ready", reply.getString("status"))
                val task = vm.stacking.task.value
                assertEquals(StackTaskPhase.READY, task.phase)
                val source = requireNotNull(task.source)
                assertEquals(59L, source.frames.toLong())
                // Decode the actual coordinator selection, including its last frame. Do not
                // reconstruct it from the expected paths or trust the identity string alone.
                FitsSequenceStackSource(source.file, source.fitsFiles, source.identity,
                    DemosaicAlgorithm.BILINEAR, null, 1, StackTarget.DEEP_SKY) {}.use { reader ->
                    val markers = (0L until reader.frameCount).map { index ->
                        (reader.readFrame(index).pixels.first() * 255f).roundToInt()
                    }
                    assertEquals((1..60).filterNot { it == 36 }, markers)
                }
                // Same source used by the VIEW endpoint and public Live, without opening a LAN listener.
                val broadcast = vm.remoteObservatory.stackBroadcastSource
                assertSame(vm.stacking.livePreview, broadcast)
                assertNull(broadcast.value)
                vm.stacking.open(StackMode.PLANETARY)
                assertNotNull(vm.stacking.preview.value)
                assertNull(broadcast.value)
                vm.stacking.open(StackMode.LIVE)
                assertNull(vm.stacking.preview.value)
                assertNull(broadcast.value)
                vm.stacking.leave()
                assertTrue(source.identity.endsWith(identitySuffix(images.filterIndexed { i, _ -> i != 35 })))
            } finally {
                query.put("keptOnly", false)
                mark(false)
            }
            assertEquals(60, page().getInt("kept"))
            assertEquals(59L, vm.stacking.task.value.source!!.frames.toLong())
            images.forEachIndexed { i, file -> assertArrayEquals(before[i], digest.digest(file.readBytes())) }
        } finally {
            service.discard()
            instrumentation.runOnMainSync { store.clear() }
        }
    }
}
