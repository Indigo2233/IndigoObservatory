package com.indigo.mobileobservatory.remote.shared

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job

class AndroidRemoteMediaPickerUploadTest {
    @Test
    fun uploadPathUsesDeclaredSizeOnlyForPreflight() {
        val relative = "src/androidMain/kotlin/com/indigo/mobileobservatory/remote/shared/AndroidRemoteMediaPicker.kt"
        val source = listOf(File(relative), File("remote-shared/$relative"))
            .firstOrNull { it.isFile }
            ?.readText()
            ?: error("AndroidRemoteMediaPicker source not found from ${File(".").absolutePath}")
        assertTrue(source.contains("OpenableColumns.SIZE"))
        assertTrue(source.contains("arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)"))
        assertFalse(source.contains("openAssetFileDescriptor"))
        assertTrue(source.contains("declaredSizeBytes = reportedSize"))
        assertTrue(source.contains("declared > maxBytes"))
        assertTrue(source.contains("externalCacheDir"))
        assertTrue(source.contains("usableSpace"))
        assertTrue(source.contains("val uploadLength = spooled.length"))
        assertFalse(source.contains("uploadLength = metadata.declaredSizeBytes"))
    }

    @Test
    fun declaredSizeOverEightGiBReturns413WithoutReadingOrConnecting() {
        withTempCache { cacheDir ->
            var readInput = false
            var requestedConnection = false
            var queriedSpace = false
            val response = uploadSpooledSource(
                cacheDir = cacheDir,
                openInput = {
                    readInput = true
                    ByteArrayInputStream(byteArrayOf(1))
                },
                metadata = RemoteUploadMetadata(
                    name = "huge.fit",
                    mime = "image/fits",
                    declaredSizeBytes = REMOTE_MEDIA_UPLOAD_LIMIT_BYTES + 1L,
                ),
                session = AndroidRemoteUploadSession("http://127.0.0.1:1", null),
                instance = "android-test",
                credential = "control-token",
                usableSpace = {
                    queriedSpace = true
                    Long.MAX_VALUE
                },
                connectionFactory = {
                    requestedConnection = true
                    null
                },
            )

            assertEquals(413, response.code)
            assertFalse(readInput)
            assertFalse(requestedConnection)
            assertFalse(queriedSpace)
            assertFalse(File(cacheDir, "remote-uploads").exists())
        }
    }

    @Test
    fun declaredSizeOverCacheUsableSpaceFailsBeforeReadingOrConnecting() {
        withTempCache { root ->
            val external = File(root, "external").apply { mkdirs() }
            val internal = File(root, "internal").apply { mkdirs() }
            var readInput = false
            var requestedConnection = false
            val response = uploadSpooledSource(
                cacheDir = external,
                alternateCacheDir = internal,
                openInput = {
                    readInput = true
                    ByteArrayInputStream(byteArrayOf(1))
                },
                metadata = RemoteUploadMetadata(
                    name = "too-large-for-cache.fit",
                    mime = "image/fits",
                    declaredSizeBytes = 64L,
                ),
                session = AndroidRemoteUploadSession("http://127.0.0.1:1", null),
                instance = "android-test",
                credential = "control-token",
                usableSpace = { 32L },
                connectionFactory = {
                    requestedConnection = true
                    null
                },
            )

            assertEquals(0, response.code)
            assertFalse(readInput)
            assertFalse(requestedConnection)
            assertFalse(File(external, "remote-uploads").exists())
            assertFalse(File(internal, "remote-uploads").exists())
        }
    }

    @Test
    fun externalCacheDirectoryIsPreferredAndFallbackUsesInternalWhenNeeded() {
        withTempCache { root ->
            val external = File(root, "external").apply { mkdirs() }
            val internal = File(root, "internal").apply { mkdirs() }
            val queried = mutableListOf<File>()
            val preferred = spoolUploadToCache(
                cacheDir = external,
                alternateCacheDir = internal,
                openInput = { ByteArrayInputStream("external-preferred".encodeToByteArray()) },
                declaredSizeBytes = 8L,
                usableSpace = { dir ->
                    queried += dir
                    1024L
                },
            )
            try {
                assertEquals(external.canonicalPath, preferred.file.parentFile.parentFile.canonicalPath)
                assertEquals(external.canonicalPath, queried.first().canonicalPath)
                assertEquals(1, queried.size)
            } finally {
                preferred.file.delete()
            }
            assertNoTemporaryFiles(external)

            val fallbackQueried = mutableListOf<File>()
            val fallback = spoolUploadToCache(
                cacheDir = external,
                alternateCacheDir = internal,
                openInput = { ByteArrayInputStream("internal-fallback".encodeToByteArray()) },
                declaredSizeBytes = 16L,
                usableSpace = { dir ->
                    fallbackQueried += dir
                    if (dir.canonicalPath == external.canonicalPath) 8L else 1024L
                },
            )
            try {
                assertEquals(internal.canonicalPath, fallback.file.parentFile.parentFile.canonicalPath)
                assertEquals(
                    listOf(external.canonicalPath, internal.canonicalPath),
                    fallbackQueried.map { it.canonicalPath },
                )
            } finally {
                fallback.file.delete()
            }
            assertNoTemporaryFiles(internal)
        }
    }

    @Test
    fun normalStreamSpoolsAllBytesAndDeletesTemporaryFile() {
        withTempCache { cacheDir ->
            LoopbackUploadServer().use { server ->
                val payload = "normal-provider-content".encodeToByteArray()
                val response = uploadSpooledSource(
                    cacheDir = cacheDir,
                    openInput = { ByteArrayInputStream(payload) },
                    metadata = RemoteUploadMetadata(
                        name = "C:\\captures\\M42:猎户?.fit",
                        mime = "image/fits",
                    ),
                    session = AndroidRemoteUploadSession(
                        baseUrl = "http://127.0.0.1:${server.port}",
                        cookieHeader = "indigo_remote=session-token",
                    ),
                    instance = "android-test",
                    credential = "control-token",
                    connectionFactory = { url ->
                        url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
                    },
                )

                assertEquals(200, response.code)
                val request = assertNotNull(server.request)
                assertEquals(payload.size, request.contentLength)
                assertTrue(payload.contentEquals(request.body))
                assertEquals("android-test", request.header("X-Indigo-Instance"))
                assertEquals("control-token", request.header("X-Indigo-Control"))
                assertEquals("indigo_remote=session-token", request.header("Cookie"))
                val requestLine = request.headerLines.first()
                assertTrue(requestLine.startsWith("POST /api/v1/files/import?"))
                assertTrue(
                    requestLine.contains("name=M42_%E7%8C%8E%E6%88%B7_.fit", ignoreCase = true)
                )
                assertTrue(requestLine.contains("mime=image"))
                assertNoTemporaryFiles(cacheDir)
            }
        }
    }

    @Test
    fun providerLowReportedSizeStillUploadsCompleteActualContent() {
        withTempCache { cacheDir ->
            LoopbackUploadServer().use { server ->
                val payload = "provider-declares-4-bytes-but-sends-this".encodeToByteArray()
                val source = LowReportedSizeStream(payload, reportedAvailable = 4)
                assertEquals(4, source.available())
                val response = uploadSpooledSource(
                    cacheDir = cacheDir,
                    openInput = { source },
                    metadata = RemoteUploadMetadata(
                        name = "low-size.fits",
                        mime = "image/fits",
                        declaredSizeBytes = 4L,
                    ),
                    session = AndroidRemoteUploadSession(
                        baseUrl = "http://127.0.0.1:${server.port}",
                        cookieHeader = null,
                    ),
                    instance = "android-test",
                    credential = "control-token",
                    connectionFactory = { url ->
                        url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
                    },
                )

                assertEquals(200, response.code)
                val request = assertNotNull(server.request)
                assertEquals(payload.size, request.contentLength)
                assertTrue(payload.contentEquals(request.body))
                assertNoTemporaryFiles(cacheDir)
            }
        }
    }

    @Test
    fun actualEofOverLimitReturns413BeforeAnyNetworkConnectionAndCleansPartial() {
        withTempCache { cacheDir ->
            var readInput = false
            var connectionRequested = false
            val payload = ByteArray(12) { it.toByte() }
            val response = uploadSpooledSource(
                cacheDir = cacheDir,
                openInput = {
                    readInput = true
                    ByteArrayInputStream(payload)
                },
                metadata = RemoteUploadMetadata("too-large.fits", "image/fits"),
                session = AndroidRemoteUploadSession("http://127.0.0.1:1", null),
                instance = "android-test",
                credential = "control-token",
                maxBytes = 8,
                connectionFactory = {
                    connectionRequested = true
                    null
                },
            )

            assertEquals(413, response.code)
            assertTrue(readInput)
            assertFalse(connectionRequested)
            assertNoTemporaryFiles(cacheDir)
        }
    }

    @Test
    fun emptyStreamReturns400AndIoErrorsMapToZeroWithCleanup() {
        withTempCache { cacheDir ->
            val session = AndroidRemoteUploadSession("http://127.0.0.1:1", null)
            val empty = uploadSpooledSource(
                cacheDir = cacheDir,
                openInput = { ByteArrayInputStream(ByteArray(0)) },
                metadata = RemoteUploadMetadata("empty.fit", "image/fits"),
                session = session,
                instance = "android-test",
                credential = "control-token",
                connectionFactory = { null },
            )
            assertEquals(400, empty.code)
            assertNoTemporaryFiles(cacheDir)

            val denied = uploadSpooledSource(
                cacheDir = cacheDir,
                openInput = { throw SecurityException("permission revoked") },
                metadata = RemoteUploadMetadata("denied.fit", "image/fits"),
                session = session,
                instance = "android-test",
                credential = "control-token",
                connectionFactory = { null },
            )
            assertEquals(0, denied.code)
            assertNoTemporaryFiles(cacheDir)

            val failedRead = uploadSpooledSource(
                cacheDir = cacheDir,
                openInput = {
                    object : InputStream() {
                        private var first = true

                        override fun read(): Int {
                            if (first) {
                                first = false
                                return 7
                            }
                            throw IOException("provider read failed")
                        }

                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                            if (first) {
                                first = false
                                if (length <= 0) return 0
                                buffer[offset] = 7
                                return 1
                            }
                            throw IOException("provider read failed")
                        }
                    }
                },
                metadata = RemoteUploadMetadata("broken.fit", "image/fits"),
                session = session,
                instance = "android-test",
                credential = "control-token",
                connectionFactory = { null },
            )
            assertEquals(0, failedRead.code)
            assertNoTemporaryFiles(cacheDir)
        }
    }

    @Test
    fun cancellationDuringSpoolDeletesPartialAndPropagatesCancellation() {
        withTempCache { cacheDir ->
            val job = Job()
            val payload = ByteArray(64) { it.toByte() }
            var readCalls = 0
            val source = object : ByteArrayInputStream(payload) {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    readCalls += 1
                    val read = super.read(buffer, offset, length)
                    if (read > 0) {
                        job.cancel(CancellationException("upload cancelled"))
                    }
                    return read
                }
            }

            assertFailsWith<CancellationException> {
                uploadSpooledSource(
                    cacheDir = cacheDir,
                    openInput = { source },
                    metadata = RemoteUploadMetadata("cancelled.fit", "image/fits"),
                    session = AndroidRemoteUploadSession("http://127.0.0.1:1", null),
                    instance = "android-test",
                    credential = "control-token",
                    uploadContext = job,
                    connectionFactory = { error("cancelled upload must not connect") },
                )
            }

            assertTrue(readCalls > 0)
            assertNoTemporaryFiles(cacheDir)
        }
    }

    @Test
    fun cancellationAfterSpoolDeletesTemporaryFileAndPropagatesCancellation() {
        withTempCache { cacheDir ->
            val job = Job()
            var connectionFactoryCalls = 0
            assertFailsWith<CancellationException> {
                uploadSpooledSource(
                    cacheDir = cacheDir,
                    openInput = { ByteArrayInputStream("cancel-after-spool".encodeToByteArray()) },
                    metadata = RemoteUploadMetadata("cancelled-after-spool.fit", "image/fits"),
                    session = AndroidRemoteUploadSession("http://127.0.0.1:1", null),
                    instance = "android-test",
                    credential = "control-token",
                    uploadContext = job,
                    connectionFactory = { url ->
                        connectionFactoryCalls += 1
                        job.cancel(CancellationException("cancel after spool"))
                        url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
                    },
                )
            }
            assertEquals(1, connectionFactoryCalls)
            assertNoTemporaryFiles(cacheDir)
        }
    }

    @Test
    fun spoolBoundaryAllowsExactLimitAndRejectsOneByteOverWithCleanup() {
        withTempCache { cacheDir ->
            val exact = ByteArray(8) { (it + 1).toByte() }
            val spooled = spoolUploadToCache(
                cacheDir = cacheDir,
                openInput = { ByteArrayInputStream(exact) },
                maxBytes = 8,
                bufferSize = 3,
            )
            try {
                assertEquals(8L, spooled.length)
                assertEquals(8L, spooled.file.length())
                assertTrue(exact.contentEquals(spooled.file.readBytes()))
            } finally {
                spooled.file.delete()
            }
            assertNoTemporaryFiles(cacheDir)

            assertFailsWith<UploadTooLargeException> {
                spoolUploadToCache(
                    cacheDir = cacheDir,
                    openInput = { ByteArrayInputStream(exact + byteArrayOf(9)) },
                    maxBytes = 8,
                    bufferSize = 3,
                )
            }
            assertNoTemporaryFiles(cacheDir)
        }
    }

    private fun withTempCache(block: (File) -> Unit) {
        val directory = Files.createTempDirectory("indigo-upload-test-").toFile()
        try {
            block(directory)
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun assertNoTemporaryFiles(cacheDir: File) {
        val uploads = File(cacheDir, "remote-uploads")
        if (uploads.exists()) {
            val files = uploads.listFiles().orEmpty()
            assertTrue(
                files.isEmpty(),
                "temporary upload files were not deleted: ${files.map { it.name }}",
            )
        }
    }

    private class LowReportedSizeStream(
        payload: ByteArray,
        private val reportedAvailable: Int,
    ) : InputStream() {
        private val delegate = ByteArrayInputStream(payload)

        override fun read(): Int = delegate.read()

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val capped = minOf(length, 4)
            return delegate.read(buffer, offset, capped)
        }

        override fun available(): Int = reportedAvailable
    }

    private data class CapturedUpload(
        val headerLines: List<String>,
        val contentLength: Int,
        val body: ByteArray,
    ) {
        fun header(name: String): String? {
            val prefix = "$name:"
            return headerLines.drop(1)
                .firstOrNull { it.startsWith(prefix, ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
        }
    }

    private class LoopbackUploadServer(
        private val responseBody: String = """{"ok":true}""",
    ) : Closeable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort
        @Volatile var request: CapturedUpload? = null
        @Volatile private var failure: Throwable? = null
        private val worker = Thread({ serveOnce() }, "android-upload-test-server").apply {
            isDaemon = true
            start()
        }

        private fun serveOnce() {
            try {
                server.accept().use { socket ->
                    socket.soTimeout = 10_000
                    val input = socket.getInputStream().buffered()
                    val headerText = readHeaders(input)
                    val headerLines = headerText.split("\r\n").filter { it.isNotEmpty() }
                    val output = socket.getOutputStream()
                    val expectsContinue = headerLines.drop(1).any {
                        it.substringBefore(':').equals("Expect", ignoreCase = true) &&
                            it.substringAfter(':').trim().equals("100-continue", ignoreCase = true)
                    }
                    if (expectsContinue) {
                        output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                        output.flush()
                    }
                    val contentLength = headerLines.drop(1)
                        .firstOrNull { it.substringBefore(':').trim().equals("Content-Length", ignoreCase = true) }
                        ?.substringAfter(':')
                        ?.trim()
                        ?.toIntOrNull()
                        ?: throw IOException("missing Content-Length: $headerText")
                    val body = ByteArray(contentLength)
                    var offset = 0
                    while (offset < contentLength) {
                        val read = input.read(body, offset, contentLength - offset)
                        if (read < 0) break
                        offset += read
                    }
                    request = CapturedUpload(
                        headerLines = headerLines,
                        contentLength = contentLength,
                        body = if (offset == contentLength) body else body.copyOf(offset),
                    )
                    val responseBytes = responseBody.toByteArray(Charsets.UTF_8)
                    output.write(
                        (
                            "HTTP/1.1 200 OK\r\n" +
                                "Content-Type: application/json\r\n" +
                                "Content-Length: ${responseBytes.size}\r\n" +
                                "Connection: close\r\n\r\n"
                            ).toByteArray(Charsets.ISO_8859_1)
                    )
                    output.write(responseBytes)
                    output.flush()
                }
            } catch (failure: Throwable) {
                if (!server.isClosed) this.failure = failure
            }
        }

        private fun readHeaders(input: InputStream): String {
            val output = ByteArrayOutputStream()
            val end = byteArrayOf(13, 10, 13, 10)
            var matched = 0
            while (output.size() < 64 * 1024) {
                val byte = input.read()
                if (byte < 0) break
                output.write(byte)
                if (byte.toByte() == end[matched]) {
                    matched += 1
                    if (matched == end.size) break
                } else {
                    matched = if (byte.toByte() == 13.toByte()) 1 else 0
                }
            }
            return output.toByteArray().toString(Charsets.ISO_8859_1)
        }

        override fun close() {
            runCatching { server.close() }
            worker.join(3_000)
            failure?.let { throw it }
        }
    }
}
