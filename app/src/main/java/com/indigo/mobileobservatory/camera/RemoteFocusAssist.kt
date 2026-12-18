package com.indigo.mobileobservatory.camera

import com.indigo.mobileobservatory.stacking.PixelTraits
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Client-side focus analysis for Host preview frames. The Host preview is
 * display-stretched JPEG, so results describe the delivered preview. Values
 * are capped below full scale to avoid reporting JPEG clipping as sensor
 * saturation.
 */
internal class RemoteFocusAssist {
    private class Session(val selection: FocusSelection) {
        val meter = FocusMeter()
        var lastMeasuredNanos: Long? = null
    }

    private val lock = Any()
    private var session: Session? = null
    private val trace = MutableStateFlow(FocusTrace())
    val state = trace.asStateFlow()
    val selection: FocusSelection? get() = synchronized(lock) { session?.selection }

    fun currentSelection(): FocusSelection? = synchronized(lock) { session?.selection }

    fun isSampleDue(nowNanos: Long): Boolean = synchronized(lock) {
        val active = session ?: return false
        isSampleDueLocked(active, nowNanos)
    }

    fun apply(sourceWidth: Int, sourceHeight: Int, region: Roi, target: FocusTarget) {
        if (region.width !in FocusMeter.MIN_EDGE..FocusMeter.MAX_EDGE ||
            region.height !in FocusMeter.MIN_EDGE..FocusMeter.MAX_EDGE ||
            region.x < 0 || region.y < 0 ||
            region.x.toLong() + region.width > sourceWidth ||
            region.y.toLong() + region.height > sourceHeight
        ) return
        synchronized(lock) {
            session?.meter?.release()
            session = Session(FocusSelection(sourceWidth, sourceHeight, region, target))
            trace.value = FocusTrace(session?.selection)
        }
    }

    fun clear() {
        synchronized(lock) { clearLocked() }
    }

    fun resetHistory() {
        synchronized(lock) {
            val current = trace.value
            trace.value = current.copy(samples = current.samples.takeLast(1))
        }
    }

    fun measure(
        regionPixels: IntArray,
        selection: FocusSelection,
        frameWidth: Int,
        frameHeight: Int,
        sequence: Long,
        nowNanos: Long
    ): FocusReading? {
        val active: Session
        synchronized(lock) {
            active = session ?: return null
            if (active.selection.sourceWidth != frameWidth || active.selection.sourceHeight != frameHeight) {
                clearLocked()
                return null
            }
            if (active.selection != selection || !isSampleDueLocked(active, nowNanos)) return null
        }
        val region = selection.region
        if (regionPixels.size < region.width * region.height) return null
        val frame = previewFrame(regionPixels, region.width, region.height, sequence, nowNanos)
        synchronized(lock) {
            if (session !== active) return null
            if (!isSampleDueLocked(active, nowNanos)) return null
            val reading = runCatching {
                active.meter.measure(
                    frame,
                    PixelTraits(validBits = 16),
                    Roi(0, 0, region.width, region.height),
                    selection.target
                )
            }.getOrElse { FocusReading(null, null, FocusIssue.INVALID_FRAME) }
            active.lastMeasuredNanos = nowNanos
            val current = trace.value
            trace.value = current.copy(
                samples = current.samples.takeLast(FocusTrace.MAX_SAMPLES - 1) + reading
            )
            return reading
        }
    }

    private fun clearLocked() {
        session?.meter?.release()
        session = null
        trace.value = FocusTrace()
    }

    private fun isSampleDueLocked(active: Session, nowNanos: Long): Boolean =
        active.lastMeasuredNanos?.let { nowNanos - it < SAMPLE_INTERVAL_NANOS } != true

    private fun previewFrame(
        argb: IntArray,
        width: Int,
        height: Int,
        sequence: Long,
        nowNanos: Long
    ): FrameData {
        val pixels = ByteArray(width * height * 2)
        var out = 0
        for (index in 0 until width * height) {
            val color = argb[index]
            val red = (color shr 16) and 0xff
            val green = (color shr 8) and 0xff
            val blue = color and 0xff
            val luma = (77 * red + 150 * green + 29 * blue) ushr 8
            // Cap at 65000/65535 so display-stretched white does not count as sensor clipping.
            val value = (luma * 65_000) / 255
            pixels[out++] = (value and 0xff).toByte()
            pixels[out++] = ((value shr 8) and 0xff).toByte()
        }
        return FrameData(
            data = pixels,
            width = width,
            height = height,
            pixelFormat = PixelFormat.MONO16,
            frameId = sequence,
            timestamp = nowNanos / 1_000_000L
        )
    }

    private companion object {
        const val SAMPLE_INTERVAL_NANOS = 250_000_000L
    }
}
