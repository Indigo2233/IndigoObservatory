package com.indigo.mobileobservatory.remote.shared

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class InspectionReaderTest {
    @Test fun grantWhileHiddenBindsReadersButOnlyForegroundRequestsReachTheHost() = runBlocking<Unit> {
        val controller = RemoteWorkspaceController(pollIntervalMs = 100)
        val host = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val reads = AtomicInteger()
        val hideDuringRead = AtomicBoolean()
        val revoked = AtomicBoolean()
        val seat = """{"held":true,"isController":true,"epoch":7}"""
        host.createContext("/") { request ->
            val authorized = request.requestHeaders.getFirst(REMOTE_CONTROL_HEADER) == "grant" && !revoked.get()
            val control = when {
                authorized -> seat
                revoked.get() -> """{"epoch":8}"""
                else -> """{"epoch":6}"""
            }
            var status = 200
            val body = when (request.requestURI.path) {
                "/session" -> {
                    request.responseHeaders.add("Set-Cookie", "indigo_remote=session")
                    "{}"
                }
                "/api/v1/state" -> """{"role":"control","control":$control,
                    "protocol":{"version":2,"capabilities":["inspection.stars","inspection.focus","sequence.history"]},
                    "sequence":{"phase":"running","history":{"run":"a","count":1,"revision":1}}}"""
                "/api/v1/control" -> {
                    request.requestBody.readBytes()
                    """{"ok":true,"control":$seat,"credential":"grant"}"""
                }
                "/api/v1/inspection" -> {
                    reads.incrementAndGet()
                    check(authorized && "epoch=7" in request.requestURI.query.split('&'))
                    if (hideDuringRead.getAndSet(false)) {
                        controller.setForeground(false)
                        status = 409
                        """{"message":"inspection busy"}"""
                    } else """{"scans":[{"id":"A"}]}"""
                }
                else -> error("Unexpected path ${request.requestURI.path}")
            }.encodeToByteArray()
            request.sendResponseHeaders(status, body.size.toLong())
            request.responseBody.use { it.write(body) }
        }
        host.start()
        try {
            controller.setForeground(false)
            controller.start("http://127.0.0.1:${host.address.port}/session?token=test")
            withTimeout(5_000) { controller.state.first { it.canClaimControl } }
            assertNull(controller.starTransport())
            controller.claimControl()
            withTimeout(5_000) { controller.state.first { it.activeSequenceHistory() != null } }
            assertFalse(controller.state.value.pointingForeground)
            val stars = assertNotNull(controller.starTransport())
            val field = RemoteFocusFieldSource(assertNotNull(controller.inspectionReader("inspection.focus")), "7")
            field.setRecording(true)
            assertNotNull(controller.inspectionReader("sequence.history", "a"))
            assertNull(controller.inspectionReader("sequence.history", "b"))
            val query = mapOf("action" to "pin", "source" to "live")
            assertFailsWith<IllegalStateException> { stars.record(query) }
            assertFailsWith<IllegalStateException> { field.scans() }
            assertEquals(0, reads.get())
            controller.setForeground(true)
            assertTrue(field.recording)
            assertEquals("A", field.scans().single().id)
            assertTrue(stars.record(query).isNotEmpty())
            hideDuringRead.set(true)
            assertFailsWith<IllegalStateException> { field.scans() }
            assertEquals(3, reads.get(), "A busy reply must not retry behind the picker")
            revoked.set(true)
            withTimeout(5_000) { controller.state.first { !it.isController } }
            controller.setForeground(true)
            assertNull(controller.starTransport())
            assertFailsWith<IllegalStateException> { stars.record(query) }
            assertFailsWith<IllegalStateException> { field.scans() }
            assertEquals(3, reads.get())
        } finally {
            controller.close()
            AndroidRemotePlatformRuntime.clearRemoteSession()
            host.stop(0)
        }
    }

    @Test fun historyUsesTheLiveRevisionOnlyOnDemandAndNeverBorrowsAnotherRun() = runBlocking<Unit> {
        val initial = SequenceArchiveInfo("run-a", 1, 8L)
        var live: SequenceArchiveInfo? = initial
        var reads = 0
        var reply = 8L
        val reader = InspectionReader({ true }, { fail("No image needed") }) { query ->
            assertEquals(mapOf("action" to "history", "run" to "run-a", "end" to "1"), query)
            reads++
            """{"run":"run-a","revision":$reply,"end":1,"frames":[{"frameId":"f1","exposureSeconds":30}]}"""
                .encodeToByteArray()
        }
        val history = RemoteSequenceHistory(initial.copy(revision = 0L), reader) { live }
        val completed = RemoteSequenceHistory(initial, reader)
        assertEquals(8L, history.revision)
        live = initial.copy(revision = 9L)
        assertEquals(9L, history.revision)
        assertEquals(8L, completed.revision)
        assertEquals(0, reads)
        assertFailsWith<IllegalArgumentException> { history.page(1) }
        reply = 9L
        assertEquals("f1", history.page(1).single().frameId)
        live = initial.copy(run = "run-b")
        assertFailsWith<IllegalStateException> { history.page(1) }
        live = null
        assertFailsWith<IllegalStateException> { history.page(1) }
        assertEquals(2, reads)
    }

    @Test fun recordsAreLazyAndStaleFocusRepliesAreDiscarded() = runBlocking<Unit> {
        var current = true
        var reads = 0
        val reader = InspectionReader({ current }, { fail("No image needed") }) { q ->
            reads++
            when (q["action"]) {
                "focusList" -> """{"scans":[{"id":"A","label":"2026","reason":"cancelled"}]}"""
                "focusReport" -> { current = false; """{"scanId":"A"}""" }
                else -> error("Unexpected operation")
            }.encodeToByteArray()
        }
        val field = RemoteFocusFieldSource(reader, "1")
        assertFalse(field.recording)
        val old = RemoteCommands.startAutofocus(1.0, 40, 4, 1)
        assertFalse(old.hasValue("recordField"))
        field.setRecording(true)
        assertEquals(true, RemoteCommands.startAutofocus(1.0, 40, 4, 1, field.recording).bool("recordField"))
        assertEquals(0, reads)
        assertEquals("cancelled", field.scans().single().reason)
        assertFailsWith<IllegalStateException> { field.report("A") }
        assertEquals(2, reads)
        assertFalse(RemoteFocusFieldSource(reader, "2").recording)
    }

    @Test fun atlasDecodesOffTheCallingThreadAndRechecksOwnership() = runBlocking<Unit> {
        val caller = Thread.currentThread()
        var active = true
        var decoded = false
        val reader = InspectionReader({ active }, {
            assertNotSame(caller, Thread.currentThread())
            decoded = true
            active = false
            null
        }) { byteArrayOf(1) }
        assertFailsWith<IllegalStateException> { reader.image(mapOf("action" to "atlas")) }
        assertTrue(decoded)
    }
}
