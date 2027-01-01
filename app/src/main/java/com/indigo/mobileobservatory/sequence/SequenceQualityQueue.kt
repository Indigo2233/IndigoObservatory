package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.quality.StarQualityReader
import com.indigo.mobileobservatory.quality.starRevision
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/** Bounded, run-local and independent of the optical path. Never queues pixel arrays. */
internal class SequenceQualityQueue(
    scope: CoroutineScope,
    private val directory: File,
    publish: suspend (SessionFrame) -> Unit
) {
    private val queue = Channel<SessionFrame>(capacity = 2)
    private val stopped = CompletableDeferred<Unit>()
    private val worker = scope.launch(StarQualityReader.fastLane) {
        for (row in queue) {
            val file = File(directory, row.name)
            val result = StarQualityReader.measureFrame(file, row)
            if (file.starRevision() == row.acquisition?.revision) publish(result)
            else publish(row.copy(available = false, measurement = "failed"))
        }
    }

    fun offer(frame: SessionFrame) = queue.trySend(frame).isSuccess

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
