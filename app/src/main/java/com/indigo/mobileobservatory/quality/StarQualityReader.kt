package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.media.MediaUsageRegistry
import com.indigo.mobileobservatory.media.MediaImageMemory
import com.indigo.mobileobservatory.media.mediaRevision
import com.indigo.mobileobservatory.media.mediaDisplayRevision
import com.indigo.mobileobservatory.sequence.FrameQuality
import com.indigo.mobileobservatory.sequence.SessionFrame
import com.indigo.mobileobservatory.util.FitsHeader
import com.indigo.mobileobservatory.util.FitsHeaderParser
import com.indigo.mobileobservatory.util.ambiguousIntegerDepth
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun File.starRevision(): String? = mediaRevision()

internal object StarQualityReader {
    const val VERSION = 1
    const val SUMMARY_TIMEOUT_MS = 1_500
    private val nextToken = AtomicLong()
    // Batch jobs cannot queue ahead of the next sequence exposure.
    private val inspection = Dispatchers.IO.limitedParallelism(1)
    // One current controller and one local viewer. Do not queue the local view
    // behind a remote PSF fit. The sequence lane stays independent of both.
    private val remoteInspection = Dispatchers.IO.limitedParallelism(1)
    // A 65,536-pixel FITS row can need 7.7 MiB for the band alone, before candidate buffers.
    const val FAST_NATIVE_BYTES = 12L shl 20
    val fastLane = Dispatchers.IO.limitedParallelism(1)

    suspend fun measure(file: File, revision: String, details: Boolean, precise: Boolean = false,
                        model: String = "moffat4", background: Boolean = false, scales: JSONObject? = null,
                        rotation: Int = 0, flipH: Boolean = false, flipV: Boolean = false,
                        remote: Boolean = false): JSONObject =
        withContext(when {
            remote -> remoteInspection
            details || precise || background -> inspection
            else -> fastLane
        }) {
            MediaUsageRegistry.acquire(file, waitForExclusive = false).use {
                ensureActive()
                require(file.mediaDisplayRevision() == revision) { "source_changed" }
                val input = fitsRequest(file) ?: run {
                    // The header may now belong to a different file than the display hint.
                    require(file.starRevision() == revision) { "source_changed" }
                    return@withContext unavailable("unsupported_format")
                }
                if (precise) input.put("model", model)
                input.put("rotation", rotation).put("flipH", flipH).put("flipV", flipV)
                scales?.optJSONObject("scales")?.let { input.put("scales", it) }
                scales?.optJSONObject("psfScales")?.let { input.put("psfScales", it) }
                // Reserve separately for JNI result, row band and candidate patches.
                MediaImageMemory.check(if (precise) 5L shl 20 else 1L shl 20,
                    if (precise) 24L shl 20 else FAST_NATIVE_BYTES)
                val output = execute(input, details, precise)
                ensureActive()
                require(file.starRevision() == revision) { "source_changed" }
                output
            }
        }

    private fun unavailable(reason: String) = JSONObject()
        .put("version", VERSION).put("status", "unmeasurable").put("reason", reason)

    /** Parse only the primary linear plane. Display recipes, PNGs and edited FITS are visual-only. */
    internal fun header(file: File): FitsHeader? {
        if (file.extension.lowercase() !in setOf("fit", "fits", "fts")) return null
        return try {
            FitsHeaderParser.read(file)
        } catch (_: IllegalArgumentException) {
            // An incomplete primary header has no usable plane. Keep I/O failures distinct.
            null
        }
    }

    internal fun fitsRequest(file: File, h: FitsHeader? = header(file)): JSONObject? {
        if (h == null) return null
        if (h["SIMPLE"] != "T" || h.intValue("NAXIS") != 2 || h["EDITED"] == "T" ||
            ("INDGRAW" in h && h["INDGRAW"] != "T") || h["IMAGETYP"]?.trim().equals("SIMULATION", ignoreCase = true) ||
            h["BUNIT"]?.contains("display", ignoreCase = true) == true || "BLANK" in h) return null
        val bits = h.intValue("BITPIX")?.takeIf { it == 8 || it == 16 } ?: return null
        if (h.ambiguousIntegerDepth) return null
        val valid = if ("VALIDBIT" in h) h.intValue("VALIDBIT") ?: return null else bits
        val width = h.intValue("NAXIS1") ?: return null
        val height = h.intValue("NAXIS2") ?: return null
        if (valid !in 8..bits || width !in 4..65_536 || height !in 4..65_536 ||
            h.dataOffset <= 0 || h.dataOffset % FitsHeaderParser.BLOCK_SIZE != 0L ||
            width.toLong() * height > (file.length() - h.dataOffset) / (bits / 8)) return null
        val pattern = (h["BAYERPAT"] ?: "MONO").trim().uppercase()
        if (pattern !in setOf("MONO", "RGGB", "BGGR", "GRBG", "GBRG")) return null
        fun number(key: String, default: Double): Double? =
            if (key in h) h.doubleValue(key)?.takeIf(Double::isFinite) else default
        // Match Frame::parse before advertising measurement actions. A signed
        // container with fewer valid bits must have an unambiguous zero point.
        val scale = number("BSCALE", 1.0) ?: return null
        val zero = number("BZERO", 0.0) ?: return null
        if (scale <= 0.0 || !(scale * 1e12 + kotlin.math.abs(zero)).isFinite() ||
            valid < bits && zero != 0.0 && zero != 32768.0 * scale) return null
        fun phase(key: String): Int? = if (key in h) h.intValue(key)?.and(1) else 0
        return JSONObject().put("path", file.absolutePath).put("dataOffset", h.dataOffset)
            .put("width", width).put("height", height).put("bitpix", bits).put("validBits", valid)
            .put("bscale", scale).put("bzero", zero)
            .put("cfa", pattern).put("xPhase", phase("XBAYROFF") ?: return null)
            .put("yPhase", phase("YBAYROFF") ?: return null)
    }

    private suspend fun execute(request: JSONObject, details: Boolean, precise: Boolean): JSONObject {
        request.put("details", details).put("precise", precise)
            .put("timeoutMs", if (precise) 15_000 else if (details) 5_000 else SUMMARY_TIMEOUT_MS)
        return cancellable(request) { callObservatoryDomain("starQuality.measureFits", request) as JSONObject }
    }

    private fun cancelNative(token: Long): Boolean =
        callObservatoryDomain("starQuality.cancel", JSONObject().put("cancelToken", token)) == true

    internal suspend fun cancellable(
        request: JSONObject, cancel: (Long) -> Boolean = ::cancelNative, block: () -> JSONObject
    ): JSONObject {
        currentCoroutineContext().ensureActive()
        val token = nextToken.incrementAndGet()
        request.put("cancelToken", token)
        return suspendCancellableCoroutine { continuation ->
            val finished = AtomicBoolean()
            continuation.invokeOnCancellation {
                // Cancellation can beat native Budget registration, including during JNI array
                // access. Retry only a missed token, off the caller, never after this call ends.
                CoroutineScope(Dispatchers.IO).launch {
                    var backoff = 1L
                    while (!finished.get() && runCatching { cancel(token) }.getOrNull() == false) {
                        delay(backoff)
                        backoff = (backoff * 2).coerceAtMost(200L)
                    }
                }
            }
            try {
                if (!continuation.isActive) return@suspendCancellableCoroutine
                continuation.resume(block())
            } catch (failure: Exception) {
                continuation.resumeWithException(failure)
            } finally {
                finished.set(true)
            }
        }
    }

    suspend fun measureFrame(file: File, frame: SessionFrame, summary: JSONObject? = null): SessionFrame = try {
        val revision = requireNotNull(frame.acquisition?.revision)
        val result = if (summary == null) measure(file, revision, details = false) else {
            MediaUsageRegistry.acquire(file, waitForExclusive = false).use {
                currentCoroutineContext().ensureActive()
                require(file.starRevision() == revision) { "source_changed" }
                summary
            }
        }
        require(result.getInt("version") == VERSION)
        val status = when (result.getString("status")) {
            "valid" -> "valid"
            "few_stars" -> "few"
            "timeout" -> "timeout"
            "cancelled" -> "cancelled"
            "unmeasurable" -> "unsupported"
            else -> "failed"
        }
        val hfr = result.finite("hfr")?.takeIf { status == "valid" && it > 0 }
        require(status != "valid" || hfr != null)
        frame.copy(
            measurement = status, hfr = hfr, starCount = result.optInt("validStars"),
            quality = result.summary()
        )
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        frame.copy(measurement = "failed", available = file.starRevision() == frame.acquisition?.revision)
    }
}

internal fun JSONObject.finite(key: String) = optDouble(key).takeIf(Double::isFinite)

internal fun JSONObject.summary() = FrameQuality(
    reason = optString("reason").takeUnless { isNull("reason") || it.isBlank() },
    detected = optInt("detected"), sampled = optInt("sampled"), coverage = optInt("coverage"),
    hfrMad = finite("hfrMad"), fwhm = finite("fwhm"), fwhmMad = finite("fwhmMad"),
    fwhmCount = optInt("fwhmCount"), eccentricity = finite("eccentricity"),
    eccentricityMad = finite("eccentricityMad"), eccentricityCount = optInt("eccentricityCount")
)
