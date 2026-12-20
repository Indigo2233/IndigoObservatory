package com.indigo.mobileobservatory.remote

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import com.indigo.mobileobservatory.remote.shared.RemoteConnectionPhase
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceController
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Real shared client and HTTP server against a lazy Host whose encoder runs
 * only while direct frame demand is active.
 */
class RemoteWorkspaceFrameDemandTest {
    @Test
    fun stateOnlyPollingDoesNotCreateFrameDemandOrEncode() = runBlocking {
        val host = LazyPreviewHost()
        val server = RemoteHttpServer(
            port = 0,
            credentials = RemoteCredentials("control-token", "view-token"),
            host = host,
            pageHtml = "<html>legacy</html>"
        )
        server.start(1_000, true)
        val controller = RemoteWorkspaceController(
            pollIntervalMs = 60,
            decodePreviewImage = { FakeImageBitmap }
        )
        try {
            controller.start("http://127.0.0.1:${server.listeningPort}/session?token=control-token")
            await {
                val state = controller.state.value
                state.phase == RemoteConnectionPhase.CONNECTED && state.snapshot != null
            }
            val polls = host.statePollCount()
            await { host.statePollCount() >= polls + 3 }
            assertTrue("state polling must not request a frame", host.frameRequests().isEmpty())
            assertEquals("state polling must not encode a frame", 0L, host.encodedFrameSequence())
            assertNull(controller.state.value.preview)
        } finally {
            controller.close()
            server.stop()
        }
    }

    @Test
    fun visiblePreviewBootstrapsFirstFrameRenewsDemandAndRecoversAfterExpiry() = runBlocking {
        val host = LazyPreviewHost()
        val server = RemoteHttpServer(
            port = 0,
            credentials = RemoteCredentials("control-token", "view-token"),
            host = host,
            pageHtml = "<html>legacy</html>"
        )
        server.start(1_000, true)
        val decodedSequences = CopyOnWriteArrayList<Long>()
        val controller = RemoteWorkspaceController(
            pollIntervalMs = 60,
            decodePreviewImage = { bytes ->
                decodedSequences += (bytes[2].toLong() and 0xffL)
                FakeImageBitmap
            }
        )
        try {
            controller.setPreviewVisible(true)
            controller.start("http://127.0.0.1:${server.listeningPort}/session?token=control-token")
            await {
                controller.state.value.phase == RemoteConnectionPhase.CONNECTED &&
                    controller.state.value.preview?.sequence == 1L
            }
            assertEquals(listOf(1L), decodedSequences.toList())
            assertTrue("new Host frame was never requested", host.requestCount("main") >= 2)

            val afterFirstFrame = host.requestCount("main")
            await(timeoutMs = 4_000) { host.requestCount("main") > afterFirstFrame }
            delay(120)
            assertEquals(
                "conditional heartbeat must keep the cached image without re-decoding it",
                listOf(1L),
                decodedSequences.toList()
            )
            assertEquals(1L, controller.state.value.preview?.sequence)

            val afterHeartbeat = host.requestCount("main")
            controller.setPreviewVisible(false)
            await { controller.state.value.preview == null }
            assertEquals(RemoteConnectionPhase.CONNECTED, controller.state.value.phase)
            assertTrue(controller.state.value.snapshot != null)
            val hiddenPolls = host.statePollCount()
            await { host.statePollCount() >= hiddenPolls + 2 }
            host.advance(REMOTE_FRAME_DEMAND_TTL_MS + 1L)
            host.emitCapture(2L)
            val expiredPolls = host.statePollCount()
            await { host.statePollCount() >= expiredPolls + 2 }
            assertEquals("expired demand must stop encoding", 1L, host.encodedFrameSequence())
            assertEquals("hidden preview must not request frames", afterHeartbeat, host.requestCount("main"))
            assertEquals("hidden preview must not decode stale frames", listOf(1L), decodedSequences.toList())

            controller.setPreviewVisible(true)
            await {
                controller.state.value.preview?.sequence == 2L
            }
            assertEquals(2L, host.encodedFrameSequence())
            assertTrue(host.requestCount("main") > afterHeartbeat)
            assertEquals(2L, decodedSequences.last())
            assertEquals(1, decodedSequences.count { it == 2L })
        } finally {
            controller.close()
            server.stop()
        }
    }

    @Test
    fun hiddenGuidePreviewClearsGuideBitmapAndRefetchesFreshFrame() = runBlocking {
        val host = LazyPreviewHost()
        val server = RemoteHttpServer(
            port = 0,
            credentials = RemoteCredentials("control-token", "view-token"),
            host = host,
            pageHtml = "<html>legacy</html>"
        )
        server.start(1_000, true)
        val decodes = AtomicInteger()
        val controller = RemoteWorkspaceController(
            pollIntervalMs = 60,
            decodePreviewImage = {
                decodes.incrementAndGet()
                FakeImageBitmap
            }
        )
        try {
            controller.start("http://127.0.0.1:${server.listeningPort}/session?token=control-token")
            await {
                controller.state.value.phase == RemoteConnectionPhase.CONNECTED &&
                    controller.state.value.snapshot != null
            }
            controller.claimControl()
            await { controller.state.value.isController && controller.state.value.canControl }
            controller.setPreviewVisible(true)
            controller.setGuidePreviewVisible(true)
            await {
                controller.state.value.preview?.sequence == 1L &&
                    controller.state.value.guidePreview?.sequence == 1L
            }

            controller.setGuidePreviewVisible(false)
            await { controller.state.value.guidePreview == null }
            val hidden = controller.state.value
            assertEquals(RemoteConnectionPhase.CONNECTED, hidden.phase)
            assertTrue(hidden.canControl)
            assertTrue(hidden.snapshot != null)
            assertEquals(1L, hidden.preview?.sequence)
            assertEquals(1L, hidden.snapshot?.frames?.main)
            assertEquals(1L, hidden.snapshot?.frames?.guide)

            val hiddenPolls = host.statePollCount()
            await { host.statePollCount() >= hiddenPolls + 2 }
            val guideRequestsHidden = host.requestCount("guide")
            host.emitGuideCapture(2L)
            val emittedPolls = host.statePollCount()
            await { host.statePollCount() >= emittedPolls + 2 }
            assertEquals(guideRequestsHidden, host.requestCount("guide"))
            assertNull(controller.state.value.guidePreview)
            assertEquals(1L, controller.state.value.preview?.sequence)

            val decodesBeforeReveal = decodes.get()
            controller.setGuidePreviewVisible(true)
            await { controller.state.value.guidePreview?.sequence == 2L }
            assertTrue(host.requestCount("guide") > guideRequestsHidden)
            assertEquals(2L, host.encodedGuideFrameSequence())
            assertTrue(decodes.get() > decodesBeforeReveal)
        } finally {
            controller.close()
            server.stop()
        }
    }

    @Test
    fun backgroundClearsBothPreviewsAndForegroundRefetchesFreshFrames() = runBlocking {
        val host = LazyPreviewHost()
        val server = RemoteHttpServer(
            port = 0,
            credentials = RemoteCredentials("control-token", "view-token"),
            host = host,
            pageHtml = "<html>legacy</html>"
        )
        server.start(1_000, true)
        val controller = RemoteWorkspaceController(
            pollIntervalMs = 60,
            decodePreviewImage = { FakeImageBitmap }
        )
        try {
            controller.start("http://127.0.0.1:${server.listeningPort}/session?token=control-token")
            await {
                controller.state.value.phase == RemoteConnectionPhase.CONNECTED &&
                    controller.state.value.snapshot != null
            }
            controller.claimControl()
            await { controller.state.value.isController && controller.state.value.canControl }
            controller.setPreviewVisible(true)
            controller.setGuidePreviewVisible(true)
            await {
                controller.state.value.preview?.sequence == 1L &&
                    controller.state.value.guidePreview?.sequence == 1L
            }

            controller.setForeground(false)
            await {
                controller.state.value.preview == null &&
                    controller.state.value.guidePreview == null
            }
            val background = controller.state.value
            assertEquals(RemoteConnectionPhase.CONNECTED, background.phase)
            assertTrue(background.canControl)
            assertTrue(background.snapshot != null)
            assertEquals(1L, background.snapshot?.frames?.main)
            assertEquals(1L, background.snapshot?.frames?.guide)

            val backgroundPolls = host.statePollCount()
            await { host.statePollCount() >= backgroundPolls + 2 }
            val mainRequestsHidden = host.requestCount("main")
            val guideRequestsHidden = host.requestCount("guide")
            host.emitCapture(2L)
            host.emitGuideCapture(2L)
            val emittedPolls = host.statePollCount()
            await { host.statePollCount() >= emittedPolls + 2 }
            assertEquals(mainRequestsHidden, host.requestCount("main"))
            assertEquals(guideRequestsHidden, host.requestCount("guide"))
            assertNull(controller.state.value.preview)
            assertNull(controller.state.value.guidePreview)

            controller.setForeground(true)
            await {
                controller.state.value.preview?.sequence == 2L &&
                    controller.state.value.guidePreview?.sequence == 2L
            }
            assertTrue(host.requestCount("main") > mainRequestsHidden)
            assertTrue(host.requestCount("guide") > guideRequestsHidden)
            assertEquals(2L, host.encodedFrameSequence())
            assertEquals(2L, host.encodedGuideFrameSequence())
        } finally {
            controller.close()
            server.stop()
        }
    }

    private suspend fun await(
        timeoutMs: Long = 6_000,
        condition: () -> Boolean
    ) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(20)
        }
    }

    private class LazyPreviewHost : RemoteHostPort {
        private val lock = Any()
        private var nowMs = 0L
        private val demands = mutableMapOf<String, Long>()
        private val requests = mutableListOf<String>()
        private var polls = 0
        private var latestSequence = 1L
        private var latestBytes = bytesFor(1L)
        private var cachedFrame: EncodedRemoteFrame? = null
        private var latestGuideSequence = 1L
        private var latestGuideBytes = bytesFor(1L)
        private var cachedGuideFrame: EncodedRemoteFrame? = null

        fun statePollCount(): Int = synchronized(lock) { polls }

        fun requestCount(kind: String): Int = synchronized(lock) { requests.count { it == kind } }

        fun frameRequests(): List<String> = synchronized(lock) { requests.toList() }

        fun encodedFrameSequence(): Long = synchronized(lock) { cachedFrame?.sequence ?: 0L }

        fun encodedGuideFrameSequence(): Long = synchronized(lock) { cachedGuideFrame?.sequence ?: 0L }

        fun advance(milliseconds: Long) {
            synchronized(lock) { nowMs += milliseconds }
        }

        fun emitCapture(sequence: Long) {
            synchronized(lock) {
                latestSequence = sequence
                latestBytes = bytesFor(sequence)
            }
        }

        fun emitGuideCapture(sequence: Long) {
            synchronized(lock) {
                latestGuideSequence = sequence
                latestGuideBytes = bytesFor(sequence)
            }
        }

        private fun demandActiveLocked(kind: String): Boolean {
            val last = demands[kind] ?: return false
            return nowMs - last <= REMOTE_FRAME_DEMAND_TTL_MS
        }

        private fun encodeIfDemandedLocked() {
            if (demandActiveLocked("main") && cachedFrame?.sequence != latestSequence) {
                cachedFrame = EncodedRemoteFrame(
                    sequence = latestSequence,
                    capturedAtMs = 1_700_000_000_000L + latestSequence,
                    jpeg = latestBytes
                )
            }
            if (demandActiveLocked("guide") && cachedGuideFrame?.sequence != latestGuideSequence) {
                cachedGuideFrame = EncodedRemoteFrame(
                    sequence = latestGuideSequence,
                    capturedAtMs = 1_700_000_000_000L + latestGuideSequence,
                    jpeg = latestGuideBytes
                )
            }
        }

        override fun statusJson(context: RemoteRequestContext, clients: Int): String =
            synchronized(lock) {
                polls += 1
                encodeIfDemandedLocked()
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject()
                        .put("version", 2)
                        .put("minimumClientVersion", 2)
                        .put("capabilities", JSONArray().put("camera.exposure")))
                    .put("client", JSONObject()
                        .put("id", context.sessionId)
                        .put("kind", context.clientKind.name.lowercase()))
                    .put("control", JSONObject()
                        .put("held", context.control.held)
                        .put("isController", context.control.isController)
                        .put("epoch", context.control.epoch))
                    .put("host", JSONObject()
                        .put("phase", "RUNNING")
                        .put("clients", clients))
                    .put("camera", JSONObject().put("state", "Connected"))
                    .put("frames", JSONObject()
                        .put("main", cachedFrame?.sequence ?: 0L)
                        .put("stack", 0L)
                        .put("guide", cachedGuideFrame?.sequence ?: 0L)
                        .put("preferred", "main"))
                    .toString()
            }

        override fun frame(kind: String): EncodedRemoteFrame? =
            synchronized(lock) {
                when (kind) {
                    "main" -> cachedFrame
                    "guide" -> cachedGuideFrame
                    else -> null
                }
            }

        override fun frameRequested(kind: String) {
            synchronized(lock) {
                requests += kind
                demands[kind] = nowMs
            }
        }

        override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
            RemoteCommandCodec.accepted("accepted", command.commandId)

        override fun clientsChanged(clients: Int) = Unit

        private companion object {
            fun bytesFor(sequence: Long): ByteArray =
                byteArrayOf(0xff.toByte(), 0xd8.toByte(), sequence.toByte(), 0x7f, 0xff.toByte(), 0xd9.toByte())
        }
    }

    private object FakeImageBitmap : ImageBitmap {
        override val width: Int = 1
        override val height: Int = 1
        override val colorSpace: ColorSpace = ColorSpaces.Srgb
        override val hasAlpha: Boolean = false
        override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888

        override fun readPixels(
            buffer: IntArray,
            startX: Int,
            startY: Int,
            width: Int,
            height: Int,
            bufferOffset: Int,
            stride: Int
        ) = Unit

        override fun prepareToDraw() = Unit
    }
}
