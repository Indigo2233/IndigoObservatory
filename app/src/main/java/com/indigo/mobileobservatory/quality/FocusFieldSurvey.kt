package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.camera.Camera
import com.indigo.mobileobservatory.camera.qhyccd.QhyCamera
import com.indigo.mobileobservatory.camera.zwo.ZwoAsiCamera
import com.indigo.mobileobservatory.camera.CameraCfaLayout
import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.callObservatoryDomainFocusSample
import com.indigo.mobileobservatory.media.MediaImageMemory
import java.nio.ByteOrder
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

/** Read-only observer of an existing, explicit autofocus sweep. It has no hardware references
 * and cannot request motion, add an exposure, change the fit or change focus recovery. */
internal class FocusFieldSurvey(
    private val signature: String?,
    val filter: String?,
    private val framesPerPosition: Int,
    private val simulated: Boolean = false,
    private val fieldCoverage: JSONObject? = null,
    private val budget: FieldSampleBudget = FieldSampleBudget(),
    private val opticalKey: String? = null,
    private val filterKey: String? = null
) {
    val id = UUID.randomUUID().toString()
    private val samples = JSONArray()
    private var setupChanged = false
    private var descending = false
    private var requested: Int? = null
    var sampling = false
    var completed = false
    var interruption: String? = null

    fun link(): FocusScanLink? {
        if (signature == null || opticalKey == null || !completed || setupChanged ||
            simulated || interruption != null) return null
        return FocusScanLink(id, opticalKey, filterKey)
    }

    fun moved(previous: Int, position: Int) {
        // This is a commanded step direction. Firmware reversal and backlash compensation
        // are part of the setup identity, not evidence of a physical inward movement.
        descending = previous > position
        requested = position
    }

    suspend fun sample(
        snapshot: CameraCfaLayout.Snapshot, actual: Int, stable: Boolean, sameSetup: Boolean
    ) {
        if (!sampling) return
        currentCoroutineContext().ensureActive()
        val verified = stable && requested == actual && descending
        if (!sameSetup) setupChanged = true
        val frame = snapshot.frame
        val traits = snapshot.traits
        if (samples.length() == 0) fieldCoverage?.put("outputWidth", frame.width)?.put("outputHeight", frame.height)
        val reason = when {
            setupChanged -> "setup_changed"
            stable && requested == actual && !descending -> "non_monotonic"
            !verified -> "invalid_position"
            frame.pixelFormat.isRgb -> "unsupported_format"
            !snapshot.verifiedSamples -> "missing_metadata"
            budget.exhausted -> "time_budget"
            else -> null
        }
        val result = if (reason != null) unavailable(reason) else {
            val start = System.nanoTime()
            val payload = try {
                MediaImageMemory.check(512L * 1024, StarQualityReader.FAST_NATIVE_BYTES)
                val request = JSONObject().put("width", frame.width).put("height", frame.height)
                    .put("encoding", if (traits?.byteOrder == ByteOrder.BIG_ENDIAN) "raw_be" else "raw_le")
                    .put("pixelFormat", frame.pixelFormat.name).put("timeoutMs", budget.timeoutMs)
                StarQualityReader.cancellable(request) { callObservatoryDomainFocusSample(frame.data, request) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) {
                unavailable(if (failure.message == "memory_budget") "memory_budget" else "failed")
            }
            budget.record(System.nanoTime() - start,
                payload.optString("reason") == "timeout" || payload.optString("status") == "timeout")
            payload
        }
        currentCoroutineContext().ensureActive()
        samples.put(result.put("phase", "sweep").put("position", actual)
            .put("positionVerified", verified && sameSetup))
    }

    private fun unavailable(reason: String) = JSONObject().put("status", "unavailable").put("reason", reason)

    /** Fitting and persistence run only after releasing camera ownership. No raw arrays survive
     * the exposure callback. Rejected/partial scans cannot establish a repeatability baseline. */
    fun report(previous: JSONArray): JSONObject {
        val verified = completed && interruption == null && !setupChanged && !simulated
        val request = JSONObject().put("scanId", id).put("signature", signature)
            .put("fieldCoverage", fieldCoverage).put("direction", "inward").put("framesPerPosition", framesPerPosition)
            .put("validated", verified).put("samples", samples).put("previous", previous)
        val result = callObservatoryDomain("starQuality.focusField", request) as JSONObject
        return result.put("filter", filter?.take(80)).put("simulated", simulated)
            .put("interruption", when {
                simulated -> "simulated"
                setupChanged -> "setup_changed"
                else -> interruption
            })
    }

    companion object {
        /** Rust compares the delivered sensor coverage, including origin and binning. */
        fun coverage(camera: Camera, softwareBin: Int): JSONObject? {
            val sensor = camera.cameraInfo ?: return null
            val roi = camera.currentRoi
            val crop = camera.cropInfo
            return JSONObject().put("sensorWidth", sensor.sensorWidth).put("sensorHeight", sensor.sensorHeight)
                .put("x", roi.x).put("y", roi.y).put("width", roi.width).put("height", roi.height)
                .put("scale", camera.roiSensorScale).put("softwareBin", softwareBin)
                .put("cropX", crop.offsetX).put("cropY", crop.offsetY)
                .put("outputWidth", roi.width).put("outputHeight", roi.height)
                .apply {
                    when (camera) {
                        is QhyCamera -> {
                            val area = camera.readoutArea
                            put("activeX", area.x).put("activeY", area.y)
                        }
                        is ZwoAsiCamera -> put("asiAligned", true)
                        else -> Unit
                    }
                }
        }
    }
}

/** Associate at exposure time only. The slot is part of the key, including for equal labels. */
internal class FocusScanLink(val id: String, private val optics: String, private val filter: String?) {
    fun matches(signature: String?, filterKey: String?) = optics == signature && filter == filterKey
}

/** Wall-time cap for this scan's optional observer. Do not count moves, settle time,
 * the original autofocus meter or exposures. No retries and no retained frames. */
internal class FieldSampleBudget {
    private var remainingNs = 1_500_000_000L
    private var timeouts = 0
    val exhausted get() = timeouts >= 2 || remainingNs < 1_000_000L
    val timeoutMs get() = (remainingNs / 1_000_000L).coerceIn(1L, 120L)
    fun record(elapsedNs: Long, timedOut: Boolean) {
        remainingNs -= elapsedNs.coerceAtLeast(0L)
        if (timedOut) timeouts++
    }
}
