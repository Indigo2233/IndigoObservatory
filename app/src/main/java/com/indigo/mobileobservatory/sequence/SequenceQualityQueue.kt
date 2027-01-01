package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.camera.CameraCfaLayout
import com.indigo.mobileobservatory.domain.callObservatoryDomainFocusSample
import com.indigo.mobileobservatory.media.MediaImageMemory
import com.indigo.mobileobservatory.quality.StarQualityReader
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/** At most one owned still can outlive its writer. Never retain an SDK or preview buffer.
 * The Rust band reader shares the FITS analyzer, without competing with the next disk write.
 * Admission failure falls back to the bounded file reader. No camera command awaits this job.
 */
internal class SequenceQuickScan(private val scope: CoroutineScope) {
    @Volatile private var active: Deferred<JSONObject?>? = null

    @Synchronized
    fun start(snapshot: CameraCfaLayout.Snapshot): Deferred<JSONObject?>? {
        if (active?.isCompleted == false || !snapshot.verifiedSamples ||
            snapshot.traits?.byteOrder != ByteOrder.LITTLE_ENDIAN) return null
        val frame = snapshot.frame
        // The coroutine itself would keep all samples alive while the lane is busy.
        val reserve = frame.data.size.toLong() + (1L shl 20)
        if (!MediaImageMemory.hasHeapRoom(reserve)) return null
        return scope.async(StarQualityReader.fastLane) {
            try {
                // Leave room for the next private still if the writer wins the race.
                MediaImageMemory.check(reserve, StarQualityReader.FAST_NATIVE_BYTES)
                val request = JSONObject().put("width", frame.width).put("height", frame.height)
                    .put("pixelFormat", frame.pixelFormat.name).put("encoding", "raw_le")
                    .put("sequenceSummary", true).put("timeoutMs", StarQualityReader.SUMMARY_TIMEOUT_MS)
                StarQualityReader.cancellable(request) { callObservatoryDomainFocusSample(frame.data, request) }
                    .takeIf { it.has("validStars") || it.optString("status") in setOf("timeout", "cancelled") }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        }.also { active = it }
    }

    fun stop() { active?.cancel() }
}

/** Bounded, run-local and independent of the optical path. Never queues pixel arrays. */
internal class SequenceQualityQueue(
    scope: CoroutineScope,
    private val directory: File,
    publish: suspend (SessionFrame) -> Unit
) {
    private data class Scan(val row: SessionFrame, val quick: Deferred<JSONObject?>?)
    private val queue = Channel<Scan>(capacity = 2)
    private val stopped = CompletableDeferred<Unit>()
    private val worker = scope.launch(StarQualityReader.fastLane) {
        for ((row, quick) in queue) {
            val summary = try {
                quick?.await()
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive()
                null
            }
            val file = File(directory, row.name)
            // measureFrame verifies the source under its reader lease after the scan.
            publish(StarQualityReader.measureFrame(file, row, summary))
        }
    }

    fun offer(frame: SessionFrame, quick: Deferred<JSONObject?>? = null) =
        queue.trySend(Scan(frame, quick)).isSuccess

    fun stop() {
        stopped.complete(Unit)
        queue.close()
        worker.cancel()
    }

    suspend fun finish(drain: Boolean) {
        queue.close()
        try {
            // Natural completion has no next exposure. STOP and disconnect never wait for the solver.
            if (drain) withTimeoutOrNull(1_600) {
                select<Unit> {
                    worker.onJoin { }
                    stopped.onAwait { }
                }
            }
        } finally {
            worker.cancel()
        }
    }
}

/** Unchanged rows are serialized once. Checkpoints are still full, atomically replaced JSON files. */
internal class SequenceManifestRows {
    private val encoded = ArrayList<Pair<SessionFrame, ByteArray>>()

    fun write(file: File, prefix: String, frames: List<SessionFrame>) {
        file.writeSequenceAtomic { temporary ->
            temporary.outputStream().buffered().use { out ->
                out.write(prefix.toByteArray())
                frames.forEachIndexed { index, frame ->
                    if (index > 0) out.write(','.code)
                    if (encoded.getOrNull(index)?.first !== frame) {
                        val row = frame to frame.manifestJson().toString().toByteArray()
                        if (index == encoded.size) encoded.add(row) else encoded[index] = row
                    }
                    out.write(encoded[index].second)
                }
                out.write(']'.code)
                out.write('}'.code)
            }
        }
    }
}
