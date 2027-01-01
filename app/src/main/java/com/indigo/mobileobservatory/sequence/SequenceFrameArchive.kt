package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.camera.CameraCfaLayout
import kotlinx.coroutines.Deferred
import com.indigo.mobileobservatory.quality.finite
import com.indigo.mobileobservatory.quality.reviewId
import com.indigo.mobileobservatory.quality.starRevision
import com.indigo.mobileobservatory.quality.summary
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import org.json.JSONObject

/**
 * A camera dispatcher may be cancelled after committing the FITS but before withContext
 * returns the result. The non-cancellable ledger update still needs that exact frame.
 */
internal class SavedSequenceExposure(private val scanner: SequenceQuickScan? = null) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SavedSequenceExposure>
    @Volatile var saved: SessionFrame? = null
    @Volatile var quick: Deferred<JSONObject?>? = null
        private set

    fun startMeasurement(snapshot: CameraCfaLayout.Snapshot) {
        quick = scanner?.start(snapshot)
    }

    @Volatile var savedRevision: String? = null
        private set

    fun bindMeasurement(output: File) {
        if (quick != null) {
            // Stamp immediately after the atomic publication while the writer still owns
            // the frame. Reject the result if the file changes during preview restart.
            savedRevision = output.starRevision()
            if (savedRevision == null) {
                quick?.cancel()
                quick = null
            }
        }
    }
}

internal data class SequenceFrameArchive(
    val runId: String,
    val directory: File,
    val revision: Long,
    val frames: List<SessionFrame>
) {
    fun page(endExclusive: Int): List<SessionFrame> {
        if (endExclusive !in 1..frames.size) return emptyList()
        return frames.subList((endExclusive - 96).coerceAtLeast(0), endExclusive)
    }

    /** Accept only a committed member of this archive, never a path supplied by a client. */
    fun resolve(frameId: String): File? {
        val frame = frames.singleOrNull { it.frameId == frameId && it.available } ?: return null
        val file = sequenceMember(directory, frame.name) ?: return null
        val revision = frame.acquisition?.revision ?: return null
        return file.takeIf { it.starRevision() == revision }
    }
}

internal fun sequenceMember(directory: File, name: String): File? {
    if (name.isBlank() || name.any { it == '/' || it == '\\' || it == '\u0000' } ||
        !name.endsWith(".fits", ignoreCase = true)) return null
    val file = File(directory, name)
    return file.takeIf { it.isFile && it.canonicalFile.parentFile == directory.canonicalFile &&
        !java.nio.file.Files.isSymbolicLink(it.toPath()) }
}

private val shortTime = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

internal fun SessionFrame.indexed(
    directory: File,
    instruction: String?,
    objectName: String?,
    type: String,
    bin: Int,
    segment: Int,
    targetId: String? = null,
    runId: String = directory.name,
    savedRevision: String? = null
): SessionFrame {
    val file = sequenceMember(directory, name)
    val revision = file?.let { savedRevision ?: it.starRevision() }
    val zone = ZoneId.systemDefault()
    val timestamp = capturedAtMillis ?: file?.lastModified()
    val sample = (acquisition ?: FrameAcquisition(bin = bin)).copy(revision = revision, zoneId = zone.id)
    val measure = type == "LIGHT" && revision != null && !sample.simulated && measurement != "unsupported"
    return copy(
        frameId = UUID.randomUUID().toString(), instructionId = instruction,
        // Distinguish duplicate target/filter labels across a restart and remote pagination.
        // Only this run-scoped token leaves the host. No slot number or optics ID is disclosed.
        trendGroup = if (!filterKnown || opticalSignature.isNullOrBlank()) null else
            reviewId(runId, targetId, opticalSignature, hfrFilterKey, filterKnown,
                sample.bin, sample.softwareBin, sample.width, sample.height, sample.roiX, sample.roiY,
                sample.pixelFormat, sample.cropped, sample.simulated),
        target = objectName, targetId = targetId, focusSegment = segment, imageType = type, available = revision != null,
        capturedAtMillis = timestamp, capturedTime = timestamp?.let { shortTime.format(Instant.ofEpochMilli(it).atZone(zone)) },
        acquisition = sample, measurementVersion = if (measure) com.indigo.mobileobservatory.quality.StarQualityReader.VERSION else 0,
        measurement = when {
            sample.simulated -> "simulated"
            measurement == "unsupported" -> "unsupported"
            measure -> "pending"
            else -> "unmeasured"
        },
        hfr = hfr.takeIf { type == "LIGHT" && sample.simulated },
        starCount = starCount.takeIf { type == "LIGHT" && sample.simulated }
    )
}

/** Whitelist for a private, controller-only history page. No local file path or hardware identifier. */
internal fun SessionFrame.historyJson() = JSONObject()
    .put("frameId", frameId).put("name", name).put("filter", filter ?: JSONObject.NULL)
    .put("exposureSeconds", exposureSeconds).put("hfr", hfr ?: JSONObject.NULL)
    .put("starCount", starCount ?: JSONObject.NULL).put("capturedAtMillis", capturedAtMillis)
    .put("capturedTime", capturedTime).put("measurement", measurement)
    .put("measurementVersion", measurementVersion).put("focusSegment", focusSegment)
    .put("target", target).put("available", available).put("decisionMissed", decisionMissed)
    .put("imageType", imageType).put("filterKnown", filterKnown).put("trendGroup", trendGroup)

internal fun SessionFrame.manifestJson(): JSONObject = historyJson()
    .put("instructionId", instructionId).put("opticalSignature", opticalSignature).put("targetId", targetId)
    .put("acquisition", acquisition?.run {
        JSONObject().put("revision", revision).put("zoneId", zoneId).put("camera", camera)
            .put("bin", bin).put("gain", gain).put("roiX", roiX).put("roiY", roiY)
            .put("width", width).put("height", height).put("pixelFormat", pixelFormat)
            .put("softwareBin", softwareBin).put("simulated", simulated).put("cropped", cropped)
            .put("focusScan", focusScan)
    })
    .put("quality", quality?.run {
        JSONObject().put("reason", reason).put("detected", detected).put("sampled", sampled)
            .put("coverage", coverage).put("hfrMad", hfrMad).put("fwhm", fwhm).put("fwhmMad", fwhmMad)
            .put("fwhmCount", fwhmCount).put("eccentricity", eccentricity)
            .put("eccentricityMad", eccentricityMad).put("eccentricityCount", eccentricityCount)
    })

private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key)
private fun JSONObject.number(key: String): Int? = if (isNull(key)) null else optInt(key)

internal fun JSONObject.sessionFrame(file: File?): SessionFrame {
    val actual = file?.starRevision()
    val meta = optJSONObject("acquisition")
    val recorded = meta?.text("revision")
    val state = text("measurement") ?: if (finite("hfr") == null) "unmeasured" else "legacy"
    return SessionFrame(
        name = getString("name"), filter = text("filter"), exposureSeconds = getDouble("exposureSeconds"),
        hfr = finite("hfr"), starCount = number("starCount")?.takeIf { it >= 0 },
        instructionId = text("instructionId"), frameId = text("frameId")?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString(),
        capturedAtMillis = optLong("capturedAtMillis", -1L).takeIf { it >= 0 },
        capturedTime = text("capturedTime"), measurement = if (state == "pending") "cancelled" else state,
        measurementVersion = optInt("measurementVersion"), focusSegment = optInt("focusSegment"),
        target = text("target"), targetId = text("targetId"), available = actual != null && (recorded == null || recorded == actual),
        decisionMissed = optBoolean("decisionMissed"), opticalSignature = text("opticalSignature"),
        trendGroup = text("trendGroup")?.takeIf {
            optBoolean("filterKnown") && !text("opticalSignature").isNullOrBlank() &&
                runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false)
        },
        filterKnown = optBoolean("filterKnown"), imageType = text("imageType") ?: "UNKNOWN",
        acquisition = FrameAcquisition(
            revision = recorded ?: actual, zoneId = meta?.text("zoneId"), camera = meta?.text("camera"),
            bin = meta?.number("bin"), gain = meta?.finite("gain"), roiX = meta?.number("roiX"),
            roiY = meta?.number("roiY"), width = meta?.number("width"), height = meta?.number("height"),
            pixelFormat = meta?.text("pixelFormat"), softwareBin = meta?.number("softwareBin"),
            simulated = meta?.optBoolean("simulated") ?: false, cropped = meta?.optBoolean("cropped") ?: false,
            focusScan = meta?.text("focusScan")?.takeIf { runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false) }
        ),
        quality = optJSONObject("quality")?.summary()
    )
}
