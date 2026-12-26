package com.indigo.mobileobservatory.update

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.CRC32
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkDownloaderTest {
    private val payload = "Indigo Observatory update payload".toByteArray()
    private val payloadSha256 = sha256(payload)

    @Test
    fun `writes the file and reports progress when the checksum matches`() {
        val directory = Files.createTempDirectory("update-download").toFile()
        val destination = File(directory, "IndigoObservatory.apk")
        val progress = mutableListOf<Float>()
        val downloader = ApkDownloader(openConnection = { FakeConnection(payload) })

        val result = downloader.download(
            url = "https://example.com/app.apk",
            destination = destination,
            expectedSha256 = payloadSha256,
            onProgress = { progress += it }
        )

        assertEquals(destination, result)
        assertTrue(destination.isFile)
        assertTrue(payload.contentEquals(destination.readBytes()))
        assertEquals(1f, progress.last())
    }

    @Test
    fun `rejects and removes the file when the checksum does not match`() {
        val directory = Files.createTempDirectory("update-download").toFile()
        val destination = File(directory, "IndigoObservatory.apk")
        val downloader = ApkDownloader(openConnection = { FakeConnection(payload) })

        assertThrows(UpdateDownloadException::class.java) {
            downloader.download(
                url = "https://example.com/app.apk",
                destination = destination,
                expectedSha256 = "b".repeat(64)
            )
        }

        assertFalse(destination.exists())
        assertFalse(File(directory, "IndigoObservatory.apk.part").exists())
    }

    @Test
    fun `reconstructs apk incrementally via http range and reuses unchanged entries`() {
        assertTrue("Host Rust observatory_domain_jni must be loaded", ApkDeltaNative.isAvailable())
        val directory = Files.createTempDirectory("update-delta").toFile()
        val oldApk = File(directory, "old.apk")
        val newApk = File(directory, "new.apk")
        val destination = File(directory, "downloaded.apk")

        val staticLib = ByteArray(400_000) { idx -> ((idx * 31) % 251).toByte() }
        val staticAsset = ByteArray(250_000) { idx -> ((idx * 17 + 7) % 251).toByte() }
        val oldDex = ByteArray(80_000) { idx -> (idx % 197).toByte() }
        val newDex = ByteArray(90_000) { idx -> ((idx + 11) % 197).toByte() }

        oldApk.writeBytes(
            buildSyntheticApk(
                listOf(
                    SyntheticEntry("classes.dex", oldDex, byteArrayOf()),
                    SyntheticEntry("lib/arm64-v8a/libtoupcam.so", staticLib, byteArrayOf()),
                    SyntheticEntry("assets/stellarium/sky.bin", staticAsset, byteArrayOf(0, 0))
                ),
                "APK_SIG_BLOCK_OLD_0123456789".toByteArray()
            )
        )
        val newBytes = buildSyntheticApk(
            listOf(
                SyntheticEntry("classes.dex", newDex, byteArrayOf()),
                SyntheticEntry("lib/arm64-v8a/libtoupcam.so", staticLib, byteArrayOf()),
                SyntheticEntry("assets/stellarium/sky.bin", staticAsset, byteArrayOf(0, 0, 0, 0))
            ),
            "APK_SIG_BLOCK_NEW_9876543210".toByteArray()
        )
        newApk.writeBytes(newBytes)

        val builtIndex = ApkDeltaNative.buildIndex(newApk)
        val server = RangeServer(newBytes)
        val progressDetails = mutableListOf<ApkDownloadProgress>()
        val downloader = ApkDownloader(
            openConnection = { server.open() },
            mergeGapBytes = 4096L,
            minReuseBytes = 100_000L
        )

        val result = downloader.download(
            url = "https://example.com/app.apk",
            destination = destination,
            expectedSha256 = builtIndex.apkSha256,
            localApk = oldApk,
            deltaIndex = builtIndex.deltaIndex,
            onProgressDetail = { progressDetails += it }
        )

        assertEquals(destination, result)
        assertTrue(newBytes.contentEquals(destination.readBytes()))
        assertTrue(
            "Expected incremental transfer << full size (${server.totalBytesSent} vs ${newBytes.size})",
            server.totalBytesSent < 120_000L
        )
        assertTrue(progressDetails.any { it.incremental && it.reusedBytes >= 650_000L })
        assertEquals(1f, progressDetails.last().fraction)
        assertFalse(ApkDownloader.partFileFor(destination).exists())
        assertFalse(ApkDownloader.deltaStateFileFor(destination).exists())
    }

    @Test
    fun `resumes incremental range download after mid-transfer io failure`() {
        assertTrue("Host Rust observatory_domain_jni must be loaded", ApkDeltaNative.isAvailable())
        val directory = Files.createTempDirectory("update-delta-resume").toFile()
        val oldApk = File(directory, "old.apk")
        val newApk = File(directory, "new.apk")
        val destination = File(directory, "downloaded.apk")

        val staticLib = ByteArray(350_000) { idx -> ((idx * 13) % 241).toByte() }
        val oldDex = ByteArray(100_000) { idx -> (idx % 181).toByte() }
        val newDex = ByteArray(120_000) { idx -> ((idx + 3) % 181).toByte() }

        oldApk.writeBytes(
            buildSyntheticApk(
                listOf(
                    SyntheticEntry("classes.dex", oldDex, byteArrayOf()),
                    SyntheticEntry("lib/arm64-v8a/libvendor.so", staticLib, byteArrayOf())
                ),
                "SIG_OLD".toByteArray()
            )
        )
        val newBytes = buildSyntheticApk(
            listOf(
                SyntheticEntry("classes.dex", newDex, byteArrayOf()),
                SyntheticEntry("lib/arm64-v8a/libvendor.so", staticLib, byteArrayOf())
            ),
            "SIG_NEW".toByteArray()
        )
        newApk.writeBytes(newBytes)

        val builtIndex = ApkDeltaNative.buildIndex(newApk)
        val server = RangeServer(newBytes, failFirstRangeAfterBytes = 40_000)
        val downloader = ApkDownloader(
            openConnection = { server.open() },
            mergeGapBytes = 4096L,
            minReuseBytes = 100_000L,
            maxRangeRetries = 0
        )

        assertThrows(UpdateDownloadException::class.java) {
            downloader.download(
                url = "https://example.com/app.apk",
                destination = destination,
                expectedSha256 = builtIndex.apkSha256,
                localApk = oldApk,
                deltaIndex = builtIndex.deltaIndex
            )
        }
        assertTrue(ApkDownloader.partFileFor(destination).isFile)
        assertTrue(ApkDownloader.deltaStateFileFor(destination).isFile)

        val bytesBeforeResume = server.totalBytesSent
        downloader.download(
            url = "https://example.com/app.apk",
            destination = destination,
            expectedSha256 = builtIndex.apkSha256,
            localApk = oldApk,
            deltaIndex = builtIndex.deltaIndex
        )

        assertTrue(newBytes.contentEquals(destination.readBytes()))
        assertTrue(
            "Expected resumed request to avoid re-sending the first 40000 bytes",
            server.requestedRanges.any { it.startsWith("bytes=40000-") }
        )
        assertTrue(
            "Expected combined wire bytes to remain small (${server.totalBytesSent}, before=$bytesBeforeResume)",
            server.totalBytesSent < 140_000L
        )
    }

    @Test
    fun `completes full download in one request when server ignores range header`() {
        assertTrue("Host Rust observatory_domain_jni must be loaded", ApkDeltaNative.isAvailable())
        val directory = Files.createTempDirectory("update-delta-200").toFile()
        val oldApk = File(directory, "old.apk")
        val newApk = File(directory, "new.apk")
        val destination = File(directory, "downloaded.apk")

        val staticLib = ByteArray(300_000) { idx -> (idx % 233).toByte() }
        oldApk.writeBytes(
            buildSyntheticApk(
                listOf(SyntheticEntry("lib/a.so", staticLib, byteArrayOf())),
                "SIG1".toByteArray()
            )
        )
        val newBytes = buildSyntheticApk(
            listOf(
                SyntheticEntry("classes.dex", ByteArray(20_000) { 42 }, byteArrayOf()),
                SyntheticEntry("lib/a.so", staticLib, byteArrayOf())
            ),
            "SIG2".toByteArray()
        )
        newApk.writeBytes(newBytes)

        val builtIndex = ApkDeltaNative.buildIndex(newApk)
        var connections = 0
        val downloader = ApkDownloader(
            openConnection = {
                connections++
                FakeConnection(newBytes)
            },
            minReuseBytes = 100_000L
        )

        downloader.download(
            url = "https://example.com/app.apk",
            destination = destination,
            expectedSha256 = builtIndex.apkSha256,
            localApk = oldApk,
            deltaIndex = builtIndex.deltaIndex
        )

        assertEquals(1, connections)
        assertTrue(newBytes.contentEquals(destination.readBytes()))
    }

    @Test
    fun `falls back to full download when incremental range payload is corrupted`() {
        assertTrue("Host Rust observatory_domain_jni must be loaded", ApkDeltaNative.isAvailable())
        val directory = Files.createTempDirectory("update-delta-corrupt").toFile()
        val oldApk = File(directory, "old.apk")
        val newApk = File(directory, "new.apk")
        val destination = File(directory, "downloaded.apk")

        val staticLib = ByteArray(300_000) { idx -> ((idx * 7) % 239).toByte() }
        oldApk.writeBytes(
            buildSyntheticApk(
                listOf(SyntheticEntry("lib/a.so", staticLib, byteArrayOf())),
                "SIG_A".toByteArray()
            )
        )
        val newBytes = buildSyntheticApk(
            listOf(
                SyntheticEntry("classes.dex", ByteArray(30_000) { idx -> (idx % 127).toByte() }, byteArrayOf()),
                SyntheticEntry("lib/a.so", staticLib, byteArrayOf())
            ),
            "SIG_B".toByteArray()
        )
        newApk.writeBytes(newBytes)

        val builtIndex = ApkDeltaNative.buildIndex(newApk)
        val server = RangeServer(newBytes, corruptRangeResponses = true)
        val downloader = ApkDownloader(
            openConnection = { server.open() },
            minReuseBytes = 100_000L
        )

        downloader.download(
            url = "https://example.com/app.apk",
            destination = destination,
            expectedSha256 = builtIndex.apkSha256,
            localApk = oldApk,
            deltaIndex = builtIndex.deltaIndex
        )

        assertTrue(newBytes.contentEquals(destination.readBytes()))
        assertTrue("Expected at least one fallback full GET", server.fullGetCount >= 1)
    }

    @Test
    fun `resumes full download with range header after network drop`() {
        val directory = Files.createTempDirectory("update-full-resume").toFile()
        val destination = File(directory, "IndigoObservatory.apk")
        val body = ByteArray(90_000) { idx -> ((idx * 19) % 251).toByte() }
        val expectedSha = sha256(body)
        val server = RangeServer(body, failFirstFullAfterBytes = 32_000)
        val downloader = ApkDownloader(openConnection = { server.open() })

        assertThrows(IOException::class.java) {
            downloader.download(
                url = "https://example.com/app.apk",
                destination = destination,
                expectedSha256 = expectedSha
            )
        }
        assertEquals(32_000L, ApkDownloader.partFileFor(destination).length())

        downloader.download(
            url = "https://example.com/app.apk",
            destination = destination,
            expectedSha256 = expectedSha
        )

        assertTrue(body.contentEquals(destination.readBytes()))
        assertTrue(server.requestedRanges.contains("bytes=32000-"))
        assertEquals(body.size.toLong(), server.totalBytesSent)
        assertFalse(ApkDownloader.fullStateFileFor(destination).exists())
    }

    private data class SyntheticEntry(
        val name: String,
        val payload: ByteArray,
        val extra: ByteArray
    )

    private fun buildSyntheticApk(entries: List<SyntheticEntry>, signingBlock: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val cd = ByteArrayOutputStream()
        for (entry in entries) {
            val nameBytes = entry.name.toByteArray(Charsets.UTF_8)
            val offset = out.size()
            val crc = CRC32().apply { update(entry.payload) }.value.toInt()
            val compSize = entry.payload.size

            val lfh = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x04034b50)
                .putShort(20)
                .putShort(0)
                .putShort(0)
                .putShort(0)
                .putShort(0)
                .putInt(crc)
                .putInt(compSize)
                .putInt(compSize)
                .putShort(nameBytes.size.toShort())
                .putShort(entry.extra.size.toShort())
                .array()
            out.write(lfh)
            out.write(nameBytes)
            out.write(entry.extra)
            out.write(entry.payload)

            val cdh = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x02014b50)
                .putShort(20)
                .putShort(20)
                .putShort(0)
                .putShort(0)
                .putShort(0)
                .putShort(0)
                .putInt(crc)
                .putInt(compSize)
                .putInt(compSize)
                .putShort(nameBytes.size.toShort())
                .putShort(0)
                .putShort(0)
                .putShort(0)
                .putShort(0)
                .putInt(0)
                .putInt(offset)
                .array()
            cd.write(cdh)
            cd.write(nameBytes)
        }

        out.write(signingBlock)
        val cdOffset = out.size()
        val cdBytes = cd.toByteArray()
        out.write(cdBytes)

        val eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x06054b50)
            .putShort(0)
            .putShort(0)
            .putShort(entries.size.toShort())
            .putShort(entries.size.toShort())
            .putInt(cdBytes.size)
            .putInt(cdOffset)
            .putShort(0)
            .array()
        out.write(eocd)
        return out.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class RangeServer(
        private val fullBody: ByteArray,
        private val failFirstRangeAfterBytes: Int? = null,
        private val failFirstFullAfterBytes: Int? = null,
        private val corruptRangeResponses: Boolean = false
    ) {
        var totalBytesSent: Long = 0L
        var fullGetCount: Int = 0
        val requestedRanges = mutableListOf<String>()
        private var failedRangeOnce = false
        private var failedFullOnce = false

        fun open(): HttpURLConnection = object : HttpURLConnection(URL("https://example.com/app.apk")) {
            private val headers = mutableMapOf<String, String>()
            private var resolvedCode: Int = -1
            private var responseBytes: ByteArray = ByteArray(0)
            private var contentRangeHeader: String? = null
            private var failAfter: Int? = null

            override fun setRequestProperty(key: String?, value: String?) {
                if (key != null && value != null) {
                    headers[key] = value
                }
            }

            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy(): Boolean = false

            private fun ensureResolved() {
                if (resolvedCode != -1) return
                val range = headers["Range"]
                if (range == null) {
                    fullGetCount++
                    resolvedCode = HTTP_OK
                    responseBytes = fullBody
                    if (failFirstFullAfterBytes != null && !failedFullOnce) {
                        failedFullOnce = true
                        failAfter = failFirstFullAfterBytes
                    }
                    return
                }
                requestedRanges += range
                val match = Regex("""^bytes=(\d+)-(\d*)$""").matchEntire(range)
                if (match == null) {
                    resolvedCode = 416
                    return
                }
                val start = match.groupValues[1].toInt()
                val end = match.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: (fullBody.size - 1)
                if (start < 0 || start >= fullBody.size || end < start || end >= fullBody.size) {
                    resolvedCode = 416
                    return
                }
                resolvedCode = HTTP_PARTIAL
                val slice = fullBody.copyOfRange(start, end + 1)
                if (corruptRangeResponses && slice.isNotEmpty()) {
                    slice[0] = (slice[0].toInt() xor 0xFF).toByte()
                }
                responseBytes = slice
                contentRangeHeader = "bytes $start-$end/${fullBody.size}"
                if (failFirstRangeAfterBytes != null && !failedRangeOnce) {
                    failedRangeOnce = true
                    failAfter = failFirstRangeAfterBytes
                }
            }

            override fun getResponseCode(): Int {
                ensureResolved()
                return resolvedCode
            }

            override fun getHeaderField(name: String?): String? {
                ensureResolved()
                return if (name.equals("Content-Range", ignoreCase = true)) contentRangeHeader else null
            }

            override fun getContentLengthLong(): Long {
                ensureResolved()
                return responseBytes.size.toLong()
            }

            override fun getInputStream(): InputStream {
                ensureResolved()
                val limit = failAfter
                return object : InputStream() {
                    private var pos = 0

                    override fun read(): Int {
                        val single = ByteArray(1)
                        val count = read(single, 0, 1)
                        return if (count <= 0) -1 else single[0].toInt() and 0xFF
                    }

                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (limit != null && pos >= limit) {
                            throw IOException("Simulated connection reset at $pos bytes")
                        }
                        if (pos >= responseBytes.size) return -1
                        val maxAllowed = if (limit != null) minOf(len, limit - pos) else len
                        val count = minOf(maxAllowed, responseBytes.size - pos)
                        System.arraycopy(responseBytes, pos, b, off, count)
                        pos += count
                        totalBytesSent += count
                        return count
                    }
                }
            }
        }
    }

    private class FakeConnection(private val body: ByteArray) :
        HttpURLConnection(URL("https://example.com/app.apk")) {
        override fun connect() = Unit

        override fun disconnect() = Unit

        override fun usingProxy(): Boolean = false

        override fun getResponseCode(): Int = HTTP_OK

        override fun getContentLengthLong(): Long = body.size.toLong()

        override fun getInputStream(): InputStream = ByteArrayInputStream(body)
    }
}
