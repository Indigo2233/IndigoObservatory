package com.indigo.mobileobservatory.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.camera.Roi
import kotlin.math.min

/** Preview focus analysis target. This is preview assistance, not focuser autofocus. */
enum class PreviewFocusTarget { STAR, PLANET }

enum class PreviewFocusIssue { NO_SIGNAL, SATURATED, INVALID_FRAME }

/** Star HFD in delivered preview pixels, or relative planetary edge sharpness. */
data class PreviewFocusReading(
    val detail: Float?,
    val brightnessPercent: Float?,
    val issue: PreviewFocusIssue? = null
)

data class PreviewFocusSelection(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val region: Roi,
    val target: PreviewFocusTarget
)

data class PreviewFocusTrace(
    val selection: PreviewFocusSelection? = null,
    val samples: List<PreviewFocusReading> = emptyList()
) {
    companion object {
        const val MAX_SAMPLES = 60
    }
}

/** The meter belongs to the current controller grant. No preview pixels leave the Host for analysis. */
fun interface PreviewFocusMeter {
    suspend fun measure(bitmap: ImageBitmap, selection: PreviewFocusSelection): PreviewFocusReading?
}

val LocalPreviewFocusMeter = androidx.compose.runtime.staticCompositionLocalOf<PreviewFocusMeter?> { null }

class PreviewFocusAssistSession(private val meter: PreviewFocusMeter? = null) {
    val available: Boolean get() = meter != null

    var trace by mutableStateOf(PreviewFocusTrace())
        private set

    val selection: PreviewFocusSelection? get() = trace.selection

    private var lastMeasuredNanos: Long? = null
    private var lastSequence: Long = Long.MIN_VALUE

    fun apply(sourceWidth: Int, sourceHeight: Int, region: Roi, target: PreviewFocusTarget): Boolean {
        if (meter == null) return false
        if (!validSelection(sourceWidth, sourceHeight, region)) return false
        val selected = PreviewFocusSelection(sourceWidth, sourceHeight, region, target)
        lastMeasuredNanos = null
        lastSequence = Long.MIN_VALUE
        trace = PreviewFocusTrace(selected)
        return true
    }

    suspend fun measure(bitmap: ImageBitmap?, sequence: Long, nowNanos: Long): PreviewFocusReading? {
        val meter = meter ?: return null
        val active = trace.selection ?: return null
        val bitmap = bitmap ?: return null
        if (bitmap.width != active.sourceWidth || bitmap.height != active.sourceHeight) {
            clear()
            return null
        }
        if (sequence == lastSequence) return null
        val previous = lastMeasuredNanos
        if (previous != null && nowNanos - previous < SAMPLE_INTERVAL_NANOS) return null
        lastSequence = sequence
        lastMeasuredNanos = nowNanos
        val reading = meter.measure(bitmap, active) ?: return null
        if (trace.selection !== active || lastSequence != sequence) return null
        val current = trace
        trace = current.copy(samples = current.samples.takeLast(PreviewFocusTrace.MAX_SAMPLES - 1) + reading)
        return reading
    }

    fun clear() {
        if (trace.selection == null && trace.samples.isEmpty()) return
        trace = PreviewFocusTrace()
        lastMeasuredNanos = null
        lastSequence = Long.MIN_VALUE
    }

    fun resetHistory() {
        val current = trace
        if (current.samples.isEmpty()) return
        trace = current.copy(samples = current.samples.takeLast(1))
    }

    fun release() {
        trace = PreviewFocusTrace()
    }

    companion object {
        const val MIN_EDGE = 12
        const val MAX_EDGE = 256
        const val SAMPLE_INTERVAL_NANOS = 250_000_000L

        fun validSelection(sourceWidth: Int, sourceHeight: Int, region: Roi): Boolean =
            region.width in MIN_EDGE..MAX_EDGE &&
                region.height in MIN_EDGE..MAX_EDGE &&
                region.x >= 0 && region.y >= 0 &&
                region.x.toLong() + region.width <= sourceWidth &&
                region.y.toLong() + region.height <= sourceHeight
    }
}

/** Center selection matching the native preview focus box sizes. */
fun centeredFocusRegion(width: Int, height: Int, sizeIndex: Int): Roi? {
    if (width <= 0 || height <= 0) return null
    val side = min(min(width, height), FOCUS_REGION_SIDES[sizeIndex.coerceIn(0, FOCUS_REGION_SIDES.lastIndex)])
    if (side < PreviewFocusAssistSession.MIN_EDGE) return null
    val w = min(side, PreviewFocusAssistSession.MAX_EDGE)
    val h = w
    if (w > width || h > height) return null
    return Roi((width - w) / 2, (height - h) / 2, w, h)
}

private val FOCUS_REGION_SIDES = listOf(80, 128, 192)
