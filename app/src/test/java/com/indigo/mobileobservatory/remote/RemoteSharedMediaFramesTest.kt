package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.remote.shared.RemoteConnectionPhase
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceController
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end client checks for Host preview frames:
 * HTTP /api/v1/files/<id>/preview?frame=N, X-Indigo-Frame-Count, structural StateFlow
 * deduplication, cancellation/retry and control-grant switches.
 */
class RemoteSharedMediaFramesTest {
    @Test
    fun framePreviewDeduplicatesInFlightRetriesAfterSettleAndDropsRevokedResults() = runBlocking {
        val root = Files.createTempDirectory("indigo-shared-preview").toFile()
        val sample = File(root, "M42.ser").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val renders = AtomicInteger()
        val mode = AtomicInteger(0)
        val enteredDup = CountDownLatch(1)
        val releaseDup = CountDownLatch(1)
        val enteredRevoke = CountDownLatch(1)
        val releaseRevoke = CountDownLatch(1)
        val authority = RemoteControlAuthority()
        val host = object : RemoteHostPort, RemoteFilePort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject()
                        .put("version", 2)
                        .put("minimumClientVersion", 2)
                        .put("capabilities", JSONArray()
                            .put("files.browse")
                            .put("files.preview")))
                    .put("control", JSONObject()
                        .put("held", context.control.held)
                        .put("isController", context.control.isController)
                        .put("epoch", context.control.epoch))
                    .put("host", JSONObject().put("phase", "RUNNING").put("clients", clients))
                    .put("camera", JSONObject().put("state", "Connected"))
                    .toString()

            override fun frame(kind: String): EncodedRemoteFrame? = null

            override fun execute(
                context: RemoteRequestContext,
                command: RemoteCommandEnvelope
            ): String = RemoteCommandCodec.accepted("accepted", command.commandId)

            override fun clientsChanged(clients: Int) = Unit

            override fun listRemoteFiles(
                context: RemoteRequestContext,
                scope: String?,
                offset: Int,
                limit: Int,
                query: String?
            ): String = """{"ok":true,"total":1,"offset":0,"limit":100,"files":[""" +
                """{"id":"ser-01","name":"M42.ser","relativePath":"SER/M42.ser","scope":"recordings",""" +
                """"kind":"SER","size":4096,"modifiedMs":1}]}"""

            override fun openRemoteFile(context: RemoteRequestContext, id: String): RemoteFileDownload? =
                if (id == "ser-01") {
                    RemoteFileDownload(sample, "application/vnd.ser", "M42.ser")
                } else null
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<html></html>",
            controlAuthority = authority,
            renderPreview = { _, index, authorized ->
                check(authorized())
                renders.incrementAndGet()
                when (mode.get()) {
                    1 -> {
                        enteredDup.countDown()
                        check(releaseDup.await(5, TimeUnit.SECONDS))
                        check(authorized())
                    }
                    2 -> {
                        enteredRevoke.countDown()
                        check(releaseRevoke.await(5, TimeUnit.SECONDS))
                        check(authorized())
                    }
                }
                RemoteFilePreview(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), index.toByte(), 0x01, 0xFF.toByte(), 0xD9.toByte()), 4)
            }
        )
        server.start(1_000, true)
        val controller = RemoteWorkspaceController(pollIntervalMs = 80)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            controller.start("$base/session?token=control-token")
            withTimeout(10_000) {
                controller.state.first { it.phase == RemoteConnectionPhase.CONNECTED && it.snapshot != null }
            }
            controller.claimControl()
            withTimeout(10_000) { controller.state.first { it.isController && it.canControl } }
            controller.loadFiles("recordings")
            val entry = withTimeout(10_000) {
                controller.state.first { it.files.loaded && it.files.files.any { file -> file.id == "ser-01" } }
                    .files.files.first { it.id == "ser-01" }
            }
            assertTrue(controller.state.value.snapshot?.supports("files.preview") == true)

            // Initial frame 0 and a stepped frame both carry the Host frame count.
            controller.openMediaPreview(entry, 0)
            val first = withTimeout(5_000) {
                controller.state.first {
                    it.mediaPreview?.itemId == "ser-01" && it.mediaPreview?.frameIndex == 0 &&
                        it.mediaPreview?.loading == false
                }.mediaPreview
            }
            assertNotNull(first)
            assertEquals(4, first!!.frameCount)
            controller.openMediaPreview(entry, 2)
            val stepped = withTimeout(5_000) {
                controller.state.first {
                    it.mediaPreview?.frameIndex == 2 && it.mediaPreview?.loading == false
                }.mediaPreview
            }
            assertEquals(4, stepped?.frameCount)
            val rendersBeforeDup = renders.get()

            // Identical in-flight request is deduplicated instead of cancelling the job.
            mode.set(1)
            controller.openMediaPreview(entry, 3)
            assertTrue("first frame render did not start", enteredDup.await(4, TimeUnit.SECONDS))
            controller.openMediaPreview(entry, 3)
            delay(150)
            assertEquals(rendersBeforeDup + 1, renders.get())
            assertEquals(3, controller.state.value.mediaPreview?.frameIndex)
            assertEquals(true, controller.state.value.mediaPreview?.loading)
            releaseDup.countDown()
            val settled = withTimeout(5_000) {
                controller.state.first {
                    it.mediaPreview?.frameIndex == 3 && it.mediaPreview?.loading == false
                }.mediaPreview
            }
            assertEquals(4, settled?.frameCount)
            assertEquals(rendersBeforeDup + 1, renders.get())

            // The same index after a settled result is a real retry.
            mode.set(0)
            assertNotNull(controller.state.value.mediaPreview)
            // The JVM unit-test BitmapFactory stub returns null, so a successful fetch
            // settles with the decode error; retry must still launch a new render.
            controller.openMediaPreview(entry, 3)
            withTimeout(5_000) {
                controller.state.first { it.mediaPreview?.loading == false && renders.get() == rendersBeforeDup + 2 }
            }
            assertEquals(rendersBeforeDup + 2, renders.get())

            // Losing control cancels the in-flight preview and discards its late result.
            val rendersBeforeRevoke = renders.get()
            mode.set(2)
            controller.openMediaPreview(entry, 1)
            assertTrue("revoked frame render did not start", enteredRevoke.await(4, TimeUnit.SECONDS))
            assertEquals(rendersBeforeRevoke + 1, renders.get())
            controller.releaseControl()
            withTimeout(5_000) {
                controller.state.first { !it.isController && it.mediaPreview == null }
            }
            withTimeout(5_000) {
                while (authority.observe("probe", RemoteSessionRole.CONTROL, null).held) delay(20)
            }
            releaseRevoke.countDown()
            delay(250)
            assertNull(controller.state.value.mediaPreview)
            assertFalse(controller.state.value.canControl)
            assertFalse(controller.state.value.isController)

            // A fresh explicit claim restores preview with the new credential.
            mode.set(0)
            controller.claimControl()
            withTimeout(10_000) { controller.state.first { it.isController && it.canControl } }
            controller.openMediaPreview(entry, 1)
            val reclaimed = withTimeout(5_000) {
                controller.state.first {
                    it.mediaPreview?.frameIndex == 1 && it.mediaPreview?.loading == false
                }.mediaPreview
            }
            assertEquals(4, reclaimed?.frameCount)
            assertEquals(rendersBeforeRevoke + 2, renders.get())
            assertTrue(controller.state.value.canControl)
        } finally {
            releaseDup.countDown()
            releaseRevoke.countDown()
            controller.close()
            server.stop()
            root.deleteRecursively()
        }
    }
}
