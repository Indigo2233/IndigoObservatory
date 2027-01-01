package com.indigo.mobileobservatory.quality

import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.media.MediaImageFitsCodec
import com.indigo.mobileobservatory.sequence.SequenceQuickScan
import com.indigo.mobileobservatory.sequence.FrameAcquisition
import com.indigo.mobileobservatory.sequence.SequenceQualityQueue
import com.indigo.mobileobservatory.sequence.SessionFrame
import java.io.File
import java.nio.file.Files
import java.util.concurrent.locks.LockSupport
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Same deterministic 216-star, unsigned 16-bit mono field as the desktop JNI benchmark.
 * Keep only one scanline of pixels live. Each test reuses the file across all submissions. */
internal fun writeSequencePerformanceFits(file: File, width: Int, height: Int, bayer: Boolean = false) {
    require((width == 4000 && height == 3000) || (width == 6000 && height == 4000))
    val cards = mutableListOf("SIMPLE" to "T", "BITPIX" to "16", "NAXIS" to "2",
        "NAXIS1" to width.toString(), "NAXIS2" to height.toString(), "BZERO" to "32768",
        "BSCALE" to "1", "VALIDBIT" to "16", "EXPTIME" to "5.0", "IMAGETYP" to "'LIGHT'")
    if (bayer) cards.add("BAYERPAT" to "'RGGB'")
    val header = cards.joinToString("") { (key, value) -> (key.padEnd(8) + "= " + value.padStart(20)).padEnd(80) }
        .plus("END").padEnd(2880).toByteArray(Charsets.US_ASCII)
    class Peak(val x: Double, val y: Double, val sigma: Double, val amplitude: Int)
    val peaks = Array(216) { n ->
        val zone = n / 24
        val k = n % 24
        Peak(
            (zone % 3 + (k % 6 + 0.5) / 6.0) * width / 3.0 + sin(n.toDouble()) * 3.7,
            (zone / 3 + (k / 6 + 0.5) / 4.0) * height / 3.0 + cos(n.toDouble()) * 4.3,
            1.85 + (17 * n % 31) * 0.035, 10500 + 7919 * n % 24000
        )
    }
    file.outputStream().buffered(128 * 1024).use { output ->
        output.write(header)
        val row = IntArray(width)
        val bytes = ByteArray(width * 2)
        var seed = 17483
        for (y in 0 until height) {
            for (x in row.indices) {
                seed = 1664525 * seed + 1013904223
                row[x] = 512 + (seed ushr 28) + x / 40
            }
            for (p in peaks) {
                if (y !in p.y.toInt() - 20..p.y.toInt() + 20) continue
                for (x in p.x.toInt() - 20..p.x.toInt() + 20) {
                    val d = (x - p.x) * (x - p.x) + (y - p.y) * (y - p.y)
                    row[x] += (p.amplitude * exp(-d / (2 * p.sigma * p.sigma))).roundToInt()
                }
            }
            for (x in row.indices) {
                if (bayer && (x and 1) == (y and 1)) {
                    row[x] = row[x] * (if (y and 1 == 0) 3 else 2) / 4
                }
                bytes[2 * x] = ((row[x] ushr 8) xor 128).toByte()
                bytes[2 * x + 1] = row[x].toByte()
            }
            output.write(bytes)
        }
        output.write(ByteArray((2880 - width * height * 2 % 2880) % 2880))
    }
}

/**
 * Opt in with -e sequenceQualityPerf true. Use smoke for a short harness check.
 * Real ART, FITS parsing, queue and JNI. Files are already saved and likely in the OS cache.
 * No camera, preview, write, checkpoint lock, trigger policy or device control is exercised.
 */
@RunWith(AndroidJUnit4::class)
class SequenceQualityPerformanceInstrumentedTest {
    private companion object {
        const val NS = 1_000_000L
        const val DECISION_MS = 70L // SequenceRuntime.hfrFrameBeforeLight
        fun now() = SystemClock.elapsedRealtimeNanos()
    }

    @Test fun ownedStillAndArchivedFitsUseIdenticalMetrics() = runBlocking {
        val directory = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        for (bayer in listOf(false, true)) {
            val file = File.createTempFile("quality-parity-", ".fits", directory)
            try {
                writeSequencePerformanceFits(file, 4000, 3000, bayer)
                val snapshot = MediaImageFitsCodec.readCameraImage(file, 4000).snapshot
                val scanner = SequenceQuickScan(this)
                check(scanner.start(snapshot.copy(traits = null)) == null)
                val result = checkNotNull(scanner.start(snapshot)?.await())
                val revision = checkNotNull(file.starRevision())
                val archived = StarQualityReader.measure(file, revision, false)
                check(result.getString("status") == "valid") { result }
                check(result.summary() == archived.summary()) { "$result vs $archived" }
                check(result.getInt("validStars") == archived.getInt("validStars"))
                val row = SessionFrame(name = file.name, filter = null, exposureSeconds = 5.0,
                    hfr = null, acquisition = FrameAcquisition(revision = revision))
                check(StarQualityReader.measureFrame(file, row, result).measurement == "valid")
                file.appendBytes(byteArrayOf(1))
                check(!StarQualityReader.measureFrame(file, row, result).available)
            } finally {
                file.delete()
            }
        }
    }

    private class Attempt(val input: SessionFrame) {
        val ready = CompletableDeferred<Unit>()
        var submitted = 0L
        var offered = 0L
        var published = 0L
        var accepted = false
        var decision = false
        var waited = 0L
        var output: SessionFrame? = null

        fun publish(row: SessionFrame, time: Long) {
            check(input.name == row.name && input.acquisition == row.acquisition)
            output = row
            published = time
            check(ready.complete(Unit)) { "Duplicate publication" }
        }

        // These fixtures have known good stars. Never credit a timeout or skip as a quality answer.
        val valid get() = output?.let {
            it.measurement == "valid" && it.available && (it.hfr ?: 0.0) > 0.0 &&
                it.starCount == 72 && it.quality?.detected == 216 && it.quality?.coverage == 9
        } == true

        suspend fun submit(queue: SequenceQualityQueue, waitMs: Long) {
            submitted = now()
            accepted = queue.offer(input)
            offered = now()
            if (accepted && waitMs > 0) {
                val received = withTimeoutOrNull(waitMs) { ready.await() } != null
                waited = now() - offered
                decision = received && published - offered <= waitMs * NS
            }
        }
    }

    /** Process-wide counters include the instrumentation. Sample more often while a frame is active. */
    private class Memory {
        val counters = listOf("gc-count", "gc-time", "blocking-gc-count", "blocking-gc-time", "bytes-allocated")
        fun stats() = counters.map { Debug.getRuntimeStat("art.gc.$it")?.toLongOrNull() }
        fun heap() = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
        val baseline = stats()
        val javaBefore = heap()
        val nativeBefore = Debug.getNativeHeapAllocatedSize()
        var javaPeak = javaBefore
        var nativePeak = nativeBefore
        @Volatile var until = 0L
        @Volatile var done = false
        val sampler = Thread {
            while (!done) {
                javaPeak = maxOf(javaPeak, heap())
                nativePeak = maxOf(nativePeak, Debug.getNativeHeapAllocatedSize())
                LockSupport.parkNanos(if (now() < until) 3 * NS else 200 * NS)
            }
        }.apply { start() }

        fun sample() {
            until = now() + 120 * NS
            LockSupport.unpark(sampler)
        }

        fun stop(): JSONObject {
            done = true
            LockSupport.unpark(sampler)
            sampler.join()
            val after = stats()
            val memory = JSONObject().put("javaStartBytes", javaBefore).put("javaPeakBytes", javaPeak)
                .put("javaEndBytes", heap()).put("nativeStartBytes", nativeBefore)
                .put("nativePeakBytes", nativePeak).put("nativeEndBytes", Debug.getNativeHeapAllocatedSize())
            counters.forEachIndexed { i, key ->
                val start = baseline[i]
                val end = after[i]
                memory.put("art.gc.$key", if (start != null && end != null) end - start else JSONObject.NULL)
            }
            return memory
        }
    }

    private suspend fun delayUntil(time: Long) {
        while (true) {
            val remaining = time - now()
            if (remaining <= 0L) return
            delay((remaining + NS - 1) / NS)
        }
    }

    /** Fixed monotonic targets prevent the worker's latency from stretching the input cadence.
     * The regular streams are staggered by 2.5s. The short runs submit without waiting. */
    private suspend fun replay(
        directory: File, fields: List<SessionFrame>, count: Int, cadenceMs: Long,
        waitMs: Long, memory: Memory
    ): List<List<Attempt>> = coroutineScope {
        val streams = fields.map { field ->
            List(count) { Attempt(field.copy(frameId = it.toString())) }
        }
        val queues = streams.map { attempts ->
            SequenceQualityQueue(this, directory) { frame ->
                val time = now()
                attempts[frame.frameId.toInt()].publish(frame, time)
            }
        }
        val start = now()
        val period = cadenceMs * NS
        try {
            repeat(count) { i ->
                streams.forEachIndexed { j, attempts ->
                    val due = start + period * i + period * j / fields.size
                    if (period > 0) delayUntil(due)
                    memory.sample()
                    attempts[i].submit(queues[j], waitMs)
                }
                if (cadenceMs == 5000L && (i + 1) % 10 == 0) {
                    announce("Offline FITS cadence ${i + 1}/$count per field")
                }
            }
            // Include the last slot even though this fixture has no next frame.
            delayUntil(start + count * period + period * (fields.size - 1) / fields.size)
        } finally {
            queues.forEach { it.finish(drain = true) }
        }
        streams
    }

    /** Nearest rank. Keep missing measurements missing instead of recording zero latency. */
    private fun timing(values: List<Long>): JSONObject? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        fun rank(p: Double) = sorted[ceil(sorted.size * p).toInt() - 1] / 1e6
        return JSONObject().put("count", values.size).put("p50", rank(0.5))
            .put("p95", rank(0.95)).put("max", sorted.last() / 1e6)
    }

    private fun summary(rows: List<Attempt>, cadence: Long, waitMs: Long, elapsed: Long): JSONObject {
        val valid = rows.filter { it.valid }
        val accepted = rows.filter { it.accepted }
        val decisions = valid.count { it.decision }
        val beforeNext = rows.indices.count { i ->
            val row = rows[i]
            val deadline = row.submitted + cadence * NS
            row.valid && row.published <= deadline &&
                (i == rows.lastIndex || row.published < rows[i + 1].submitted)
        }
        val first = rows.first()
        return JSONObject().put("field", first.input.name).put("cadenceMs", cadence)
            .put("attempted", rows.size).put("rejected", rows.size - accepted.size)
            .put("unpublished", accepted.count { it.output == null })
            .put("timeouts", rows.count { it.output?.measurement == "timeout" })
            .put("valid", valid.size).put("missRate", 1.0 - valid.size.toDouble() / rows.size)
            .put("beforeNextSubmit", beforeNext.takeIf { cadence > 0 })
            .put("onTimeRate", if (cadence > 0) beforeNext.toDouble() / rows.size else null)
            .put("decisionBudgetMs", waitMs).put("readyAtDecision", decisions.takeIf { waitMs > 0 })
            .put("decisionRate", if (waitMs > 0) decisions.toDouble() / rows.size else null)
            .put("firstMs", if (first.output != null) (first.published - first.submitted) / 1e6 else null)
            .put("elapsedMs", elapsed / 1e6).put("validPerSecond", valid.size * 1e9 / elapsed)
            .put("intervalMs", timing(rows.zipWithNext { a, b -> b.submitted - a.submitted }))
            .put("offerMs", timing(rows.map { it.offered - it.submitted }))
            .put("validPublishMs", timing(valid.map { it.published - it.submitted }))
            .put("decisionWaitMs", if (waitMs > 0) timing(accepted.map { it.waited }) else null)
    }

    private fun trace(rows: List<Attempt>) = JSONArray().apply {
        val start = rows.first().submitted
        rows.forEach { row ->
            val result = row.output
            put(JSONObject().put("index", row.input.frameId).put("atNs", row.submitted - start)
                .put("offerNs", row.offered - row.submitted).put("accepted", row.accepted)
                .put("decision", row.decision).put("waitNs", row.waited)
                .put("publishNs", result?.let { row.published - row.submitted })
                .put("status", result?.measurement ?: if (row.accepted) "unpublished" else "rejected")
                .put("reason", result?.quality?.reason).put("valid", row.valid)
                .put("stars", result?.starCount).put("detected", result?.quality?.detected)
                .put("coverage", result?.quality?.coverage).put("hfr", result?.hfr))
        }
    }

    private fun announce(text: String) {
        Log.i("SeqQualityPerf", text)
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
            putString(Instrumentation.REPORT_KEY_STREAMRESULT, "\nSeqQualityPerf $text\n")
        })
    }

    @Test fun savedFitsCadenceAndBurst() {
        val mode = InstrumentationRegistry.getArguments().getString("sequenceQualityPerf")
        assumeTrue("Explicit ART replay only", mode == "true" || mode == "smoke")
        val full = mode == "true"
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(app.cacheDir.toPath(), "sequence-quality-").toFile()
        val output = File(app.filesDir, if (full) "sequence-quality-performance.json" else "sequence-quality-smoke.json")
        val phases = JSONArray()
        val report = JSONObject().put("mode", mode).put("model", Build.MODEL).put("api", Build.VERSION.SDK_INT)
            .put("abi", Build.SUPPORTED_ABIS.first()).put("arch", System.getProperty("os.arch")).put("phases", phases)
            .put("scope", "Saved synthetic FITS replay, warm page cache, real queue and JNI. " +
                "Immediate decision waits emulate the 70 ms window. No exposure, preview, file write, " +
                "manifest merge, trigger or hardware. Last frame uses a synthetic next deadline. " +
                "ART GC and sampled heaps include this process and harness, shared across staggered streams.")
        val failures = mutableListOf<String>()
        try {
            val fields = listOf(4000 to 3000, 6000 to 4000).map { (width, height) ->
                val file = File(directory, "field-$width.fits")
                writeSequencePerformanceFits(file, width, height)
                SessionFrame(name = file.name, filter = "L", exposureSeconds = 5.0, hfr = null,
                    measurement = "pending", measurementVersion = StarQualityReader.VERSION,
                    acquisition = FrameAcquisition(revision = checkNotNull(file.starRevision()),
                        width = width, height = height, bin = 1, pixelFormat = "MONO16"))
            }
            suspend fun phase(name: String, inputs: List<SessionFrame>, count: Int, cadence: Long, wait: Long) {
                val memory = Memory()
                val start = now()
                val run = runCatching { replay(directory, inputs, count, cadence, wait, memory) }
                val elapsed = now() - start
                val counters = memory.stop()
                val records = JSONArray()
                val streams = run.getOrThrow()
                streams.forEach { rows ->
                    val metrics = summary(rows, cadence, wait, elapsed)
                    records.put(JSONObject().put("summary", metrics).put("rows", trace(rows)))
                    announce("$name $metrics")
                    // Shared CI runners do not model phone latency. Still fail the short
                    // replay if a stream starves or any accepted result is lost.
                    if (!full &&
                        (metrics.getInt("valid") == 0 || metrics.getInt("unpublished") != 0)
                    ) failures.add(metrics.toString())
                    if (name == "cadence" && full) {
                        if (metrics.getInt("beforeNextSubmit") < 99 ||
                            (metrics.optJSONObject("decisionWaitMs")?.getDouble("p95") ?: Double.MAX_VALUE) > 100.0
                        ) failures.add(metrics.toString())
                    }
                }
                phases.put(JSONObject().put("phase", name).put("streams", records).put("process", counters))
                output.writeText(report.toString())
                announce("$name process $counters")
                if (name == "warmup") check(streams.all { stream -> stream.any { it.valid } }) {
                    "No valid warmup for one or more fields. Inspect ${output.name}"
                }
            }
            runBlocking {
                phase("warmup", fields, 5, 0, 3000)
                phase("cadence", fields, if (full) 100 else 4, if (full) 5000 else 500, DECISION_MS)
                fields.forEach { phase("burst", listOf(it), if (full) 100 else 12, 20, 0) }
            }
            announce("Saved offline replay ${output.absolutePath}")
            check(failures.isEmpty()) { "Saved FITS replay missed targets $failures" }
        } finally {
            directory.deleteRecursively()
        }
    }
}
