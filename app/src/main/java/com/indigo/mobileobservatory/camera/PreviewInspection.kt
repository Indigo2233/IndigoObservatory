package com.indigo.mobileobservatory.camera

import com.indigo.mobileobservatory.media.MediaImageMemory
import com.indigo.mobileobservatory.recording.FITSWriter
import com.indigo.mobileobservatory.recording.FitsSubframe
import com.indigo.mobileobservatory.recording.fitsSubframe
import com.indigo.mobileobservatory.stacking.PixelTraits
import com.indigo.mobileobservatory.stacking.SampleAlignment
import java.io.Closeable
import java.io.File
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A session owns this one immutable source until refresh, exit or loss of access. */
internal class PreviewInspectionFrame(
    val file: File,
    val previewGeneration: Long,
    val frameId: Long,
    /** Host delivery time. SDK frame timestamps use different clocks. */
    val capturedAtMs: Long,
    val width: Int,
    val height: Int,
    val subframe: FitsSubframe?,
    val previewOnly: Boolean
) : Closeable {
    val cropped get() = subframe != null
    override fun close() = file.discardInspectionFile()
}

private fun File.discardInspectionFile() {
    if (!delete() && isFile) {
        // On Windows a read-only file must first become writable for deletion.
        setWritable(true, true)
        delete()
    }
}

private object PreviewInspectionFiles {
    private val prepared = mutableSetOf<File>()
    private val owned = Regex("""frame-[0-9]+\.(fits|jpg)(\.(new|bak))?""")

    /** A killed process cannot close its leases. Reclaim just our old scratch files once,
     * before creating any new lease in this app-private directory. */
    @Synchronized fun create(cacheDir: File, previewOnly: Boolean): File {
        val directory = File(cacheDir, "preview-inspection")
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
        if (prepared.add(directory)) {
            directory.listFiles()?.forEach { file ->
                if (file.isFile && owned.matches(file.name)) file.discardInspectionFile()
            }
        }
        return File.createTempFile("frame-", if (previewOnly) ".jpg" else ".fits", directory)
    }
}

/** One raw frame per explicit request. Neither a live SDK buffer nor a reusable Bitmap escapes
 * submit(). The writer works only on privately owned bytes, outside the capture and render locks. */
internal class PreviewInspectionRequest(
    private val scope: CoroutineScope,
    private val cacheDir: File,
    private val camera: Camera,
    private val generation: Long,
    private val isCurrent: () -> Boolean,
    private val writing: AtomicBoolean,
    private val writeJpeg: (File, FrameData, PixelTraits?) -> Unit
) {
    private val captureGeneration = camera.scienceCaptureGeneration
    private val roi = camera.currentRoi
    private val subframe = camera.fitsSubframe(roi)
    private val format = camera.currentPixelFormat
    private val waiting = AtomicBoolean(false)
    private var buffer: ByteArray? = null
    private val finished = CompletableDeferred<Unit>()
    private val result = AtomicReference<PreviewInspectionFrame?>()
    val needsSource: Boolean get() = waiting.get() && !finished.isCompleted

    private fun current(): Boolean = try {
        camera.isOpen.value && camera.isCapturing.value && camera.currentPixelFormat == format &&
            camera.scienceCaptureGeneration == captureGeneration && camera.currentRoi == roi && isCurrent()
    } catch (_: Exception) {
        false
    }

    /** The caller is the inspection IO worker, not a camera/preview callback. Reserve once
     * before arming the tap. No allocation of a full-resolution array on the capture thread. */
    fun prepare(): Boolean {
        if (!current() || writing.get() || finished.isCompleted || roi.width <= 0 || roi.height <= 0) return false
        val pixels = roi.width.toLong() * roi.height
        if (pixels > Int.MAX_VALUE / format.bytesPerPixel) return false
        val length = pixels * format.bytesPerPixel
        try {
            // Leave room for pooled capture buffers, preview and the banded visual-only encoder.
            MediaImageMemory.check(length + (16L shl 20), 16L shl 20)
            buffer = ByteArray(length.toInt())
        } catch (_: Exception) { return false }
        catch (_: OutOfMemoryError) { return false }
        if (!current() || finished.isCompleted) return false
        waiting.set(true)
        return true
    }

    suspend fun await(timeoutMs: Long): Boolean = withTimeoutOrNull(timeoutMs) {
        // An authorization change can arrive while a long exposure produces no callbacks.
        while (!finished.isCompleted && current()) {
            withTimeoutOrNull(100L) { finished.await() }
        }
        finished.isCompleted && current()
    } == true

    fun takeResult(): PreviewInspectionFrame? = result.getAndSet(null)

    fun cancel() { finished.complete(Unit) }

    fun dispose() {
        cancel()
        takeResult()?.close()
    }

    fun offer(run: Long?, frame: FrameData, traits: PixelTraits?, sourceWidth: Int, sourceHeight: Int) {
        if (run != generation || !needsSource || frame.previewOnly ||
            frame.width != sourceWidth || frame.height != sourceHeight || frame.width <= 0 || frame.height <= 0 ||
            captureGeneration != null && frame.captureGeneration != captureGeneration) return
        val pixels = frame.width.toLong() * frame.height
        if (pixels > frame.data.size / frame.bytesPerPixel || !waiting.compareAndSet(true, false)) return
        if (!writing.compareAndSet(false, true)) {
            finished.complete(Unit)
            return
        }
        var handedOff = false
        try {
            if (!current() || finished.isCompleted) return
            val length = pixels.toInt() * frame.bytesPerPixel
            // Some low-resolution streams negotiate a different output format. Only accept
            // a small mismatch here. Larger mismatches require a fresh admission decision.
            val target = buffer?.takeIf { it.size == length }
                ?: if (length <= 64 * 1024) ByteArray(length) else return
            buffer = null
            val capturedAt = System.currentTimeMillis()
            val info = camera.cameraInfo
            val exposureUs = camera.currentExposureUs
            val gain = camera.currentGain
            val gainCapability = camera.gainCapability
            val previewOnly = !camera.recordsLiveViewAsScience || captureGeneration == null ||
                frame.pixelFormat.isRgb || traits == null || traits.alignment == SampleAlignment.AUTO
            val owned = frame.copy(data = frame.data.copyInto(target, endIndex = length))
            if (finished.isCompleted || !current()) return
            val writer = scope.launch(Dispatchers.IO) {
                result.set(save(owned, traits, previewOnly, capturedAt, info,
                    exposureUs, gain, gainCapability))
            }
            handedOff = true
            writer.invokeOnCompletion {
                // A cancelled waiter must never leak a late native write or overlap another
                // allocation while its pixels still belong to the encoder.
                writing.set(false)
                if (!finished.complete(Unit)) takeResult()?.close()
            }
        } catch (_: Exception) {
            // An optional inspection must not interrupt the producer.
        } catch (_: OutOfMemoryError) {
            // Keep the existing preview running even under memory pressure.
        } finally {
            if (!handedOff) {
                writing.set(false)
                finished.complete(Unit)
            }
        }
    }

    private fun save(
        source: FrameData, traits: PixelTraits?, previewOnly: Boolean, capturedAt: Long,
        cameraInfo: CameraInfo?, exposureUs: Float, gain: Float, capability: GainCapability
    ): PreviewInspectionFrame? {
        var pending: File? = null
        try {
            if (finished.isCompleted || !current()) return null
            val snapshot = CameraCfaLayout.canonicalOwned(source, traits)
            val frame = snapshot.frame
            val file = PreviewInspectionFiles.create(cacheDir, previewOnly)
            pending = file
            if (finished.isCompleted || !current()) return null
            if (previewOnly) {
                writeJpeg(file, frame, snapshot.traits)
            } else {
                FITSWriter().write(
                    file, frame, exposureUs / 1_000_000f, gain, capability.kind, capability.label,
                    capability.unit, cameraName = cameraInfo?.name, pixelSizeUm = cameraInfo?.pixelSizeUm,
                    binning = requireNotNull(snapshot.traits).binning, subframe = subframe,
                    exposureStartedAt = Instant.ofEpochMilli(capturedAt).minusMillis((exposureUs / 1_000f).toLong())
                )
            }
            if (file.length() == 0L || !file.setReadOnly() || finished.isCompleted || !current()) return null
            return PreviewInspectionFrame(file, generation, frame.frameId, capturedAt, frame.width,
                frame.height, subframe, previewOnly).also { pending = null }
        } catch (_: Exception) {
            return null
        } catch (_: LinkageError) {
            return null
        } catch (_: OutOfMemoryError) {
            return null
        } finally {
            pending?.discardInspectionFile()
        }
    }
}
