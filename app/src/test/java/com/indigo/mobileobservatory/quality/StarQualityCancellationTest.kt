package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.sequence.writeStarFixture
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class StarQualityCancellationTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun truncatedAfterDisplayCheckIsNotReportedAsUnsupported() = runBlocking {
        val original = files.newFile("replaced.fits").also { writeStarFixture(it) }
        val revision = requireNotNull(original.starRevision())
        // header() checks the extension after the preflight read. Truncate at this boundary.
        val source = object : File(original.path) {
            override fun getName(): String {
                original.writeText("invalid")
                return super.getName()
            }
        }
        val result = runCatching { StarQualityReader.measure(source, revision, false) }
        assertEquals("source_changed", result.exceptionOrNull()?.message)
        assertEquals("unsupported_format", StarQualityReader.measure(
            original, requireNotNull(original.starRevision()), false
        ).getString("reason"))
    }

    @Test fun cancellingAnActualFitsScanReleasesItsNativeBudgetAndTheSingleWorker() = runBlocking {
        val file = files.newFile("large.fits")
        val header = listOf("SIMPLE  =                    T", "BITPIX  =                   16",
            "NAXIS   =                    2", "NAXIS1  =                 8192", "NAXIS2  =                 8192",
            "BZERO   =                32768", "BAYERPAT= 'RGGB'", "END")
            .joinToString("") { it.padEnd(80) }.padEnd(2880)
        RandomAccessFile(file, "rw").use {
            it.writeBytes(header)
            it.setLength(2880 + (8192L * 8192 * 2 + 2879) / 2880 * 2880)
        }
        val request = requireNotNull(StarQualityReader.fitsRequest(file))
            .put("details", true).put("precise", true).put("model", "moffat4").put("timeoutMs", 15_000)
        val entered = CountDownLatch(1)
        val result = AtomicReference<JSONObject>()
        val small = files.newFile("next.fits").also { writeStarFixture(it) }
        // Load JNI outside the cancellation race.
        assertEquals("valid", StarQualityReader.measure(small, requireNotNull(small.starRevision()), false).getString("status"))
        val job = launch(StarQualityReader.fastLane) {
            StarQualityReader.cancellable(request) {
                entered.countDown()
                (callObservatoryDomain("starQuality.measureFits", request) as JSONObject).also(result::set)
            }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        job.cancel()
        withTimeout(5_000) {
            job.join()
            assertEquals("cancelled", result.get().getString("status"))
            assertEquals(false, callObservatoryDomain("starQuality.cancel",
                JSONObject().put("cancelToken", request.getLong("cancelToken"))))
            assertEquals("valid", StarQualityReader.measure(small, requireNotNull(small.starRevision()), false).getString("status"))
        }
    }

    @Test fun aCancelRacingNativeRegistrationRetriesOnlyTheCurrentToken() = runBlocking {
        val entered = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val seen = ConcurrentLinkedQueue<Long>()
        val request = JSONObject()
        val job = launch(Dispatchers.IO) {
            StarQualityReader.cancellable(request, cancel = { token ->
                seen.add(token)
                // The first call reached Rust before Budget registered the token.
                (seen.size == 2).also { if (it) cancelled.countDown() }
            }) {
                entered.countDown()
                cancelled.await(5, TimeUnit.SECONDS)
                JSONObject()
            }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        val token = request.getLong("cancelToken")
        assertEquals(listOf(token, token), seen.toList())
        val next = JSONObject()
        StarQualityReader.cancellable(next, cancel = { seen.add(it) }) { JSONObject() }
        assertNotEquals(token, next.getLong("cancelToken"))
        assertEquals(2, seen.size)
    }
}
