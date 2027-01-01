package com.indigo.mobileobservatory.quality

import android.graphics.Bitmap
import android.os.SystemClock
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** A single, revocable, page-owned frame. Neither previews nor polling can change the source.
 * On Android the result bitmap goes straight to Compose. No PNG round trip for local inspection. */
internal class StarInspectionService(
    private val scope: CoroutineScope,
    val sources: InspectionSources
) {
    private val mutex = Mutex()
    val reviews = StarReviewService(sources, scope)
    private val openings = InspectionOpenings("pin") { owner, key -> discard(owner, key) }
    private class Frame(
        val owner: Long, val file: InspectionFile, val image: InspectionImage, val measurable: Boolean,
        val cropped: Boolean, val stamp: String?, val focusScan: String?, val review: StarReviewService.Selection?,
        val key: String = UUID.randomUUID().toString()
    ) {
        var touched = SystemClock.elapsedRealtime()
        var expiry: Job? = null
        var scales = JSONObject()
        var lastMeasurement: Pair<String?, JSONObject>? = null
        fun close() {
            expiry?.cancel()
            file.close()
            // The Compose renderer may still own a bitmap. Never recycle a displayed surface here.
        }

        fun info() = JSONObject().put("key", key)
            .put("width", image.preview.originalWidth).put("height", image.preview.originalHeight)
            .put("label", file.label).put("cropped", cropped).put("previewOnly", file.previewOnly)
            .put("summary", file.summary?.takeIf { measurable }).put("stamp", stamp).put("focusScan", focusScan)
            .put("canMeasure", measurable).put("member", file.member).put("count", file.count)
            .put("rotation", image.rotation).put("flipH", image.flipH).put("flipV", image.flipV)
    }

    private class Task(val owner: Long, val key: String?, val job: Job, val request: String? = null)
    @Volatile private var task: Task? = null
    private val cancelledMeasures = MeasurementCancellations()

    @Volatile private var frame: Frame? = null

    fun cancelOpen(owner: Long, request: String) {
        if (request.startsWith("review-")) reviews.cancelOpen(owner, request)
        else openings.cancel(owner, request)
    }

    /** Drop decoded pixels and directory leases without substituting a newer exposure.
     * Only local activities can suspend. Remote revocation always destroys the whole session. */
    fun suspendLocal(stillHidden: () -> Boolean) {
        val pinned = frame?.takeIf { it.owner == LOCAL } ?: return
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                if (frame === pinned && stillHidden()) {
                    pinned.image.releaseOverview()
                    pinned.file.pause()
                }
            }
        }
    }

    fun discard(owner: Long? = null, key: String? = null) {
        if (key == null) {
            openings.revoke(owner)
            reviews.discard(owner)
        }
        task?.takeIf { (owner == null || owner == it.owner) && (key == null || key == it.key) }?.job?.cancel()
        val previous = frame ?: return
        if (owner != null && owner != previous.owner || key != null && key != previous.key) return
        scope.launch(Dispatchers.IO + NonCancellable) {
            mutex.withLock {
                if (frame === previous) {
                    frame = null
                    previous.close()
                }
            }
        }
    }

    private suspend fun <R> use(
        parameters: Map<String, String>, owner: Long, allowed: () -> Boolean, work: suspend (Frame, () -> Boolean) -> R
    ): R = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(allowed())
            val job = currentCoroutineContext().job
            val current = { job.isActive && allowed() }
            task = Task(owner, parameters["key"], job, parameters["request"])
            try {
                if (parameters["action"] == "measure") {
                    cancelledMeasures.check(owner, parameters["key"], parameters["request"])
                }
                val active = frame?.takeIf { it.owner == owner && parameters["key"] == it.key }
                    ?: throw NoSuchElementException()
                if (!current()) throw CancellationException()
                check(active.file.matches()) { "source_changed" }
                active.file.reacquire()
                openings.claim(owner, active.key)
                val result = work(active) { !current() }
                if (!current()) throw CancellationException()
                check(active.file.matches()) { "source_changed" }
                active.touched = SystemClock.elapsedRealtime()
                result
            } finally {
                task = null
            }
        }
    }

    private suspend fun pin(parameters: Map<String, String>, owner: Long, allowed: () -> Boolean): JSONObject =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                openings.open(owner, parameters["request"]) {
                    check(allowed())
                    val job = currentCoroutineContext().job
                    val current = { job.isActive && allowed() }
                    task = Task(owner, null, job)
                    var pending: InspectionFile? = null
                    var unpublished: Bitmap? = null
                    try {
                        val previous = frame
                        val requestedLock = previous?.takeIf {
                            it.owner == owner && parameters["lock"] == it.key
                        }
                        frame = null
                        previous?.close()
                        // Only a pin from the active group can update that group's review.
                        // Never accept a group or member ID supplied to a later measure call.
                        val review = if (parameters["source"] == "review")
                            StarReviewService.Selection(parameters.getValue("review"), parameters.getValue("id")) else null
                        val source = if (review != null) reviews.openFile(owner, review)
                            else sources.open(parameters, current)
                        if (source == null) return@open JSONObject().put("error", if (parameters["source"] == "live") "no_stream" else "unavailable")
                        pending = source
                        if (!current()) throw CancellationException()
                        check(source.matches()) { "source_changed" }
                        val header = if (source.previewOnly) null else StarQualityReader.header(source.file)
                        val measurable = StarQualityReader.fitsRequest(source.file, header) != null
                        val stamp = source.stamp ?: header?.let { geometryStamp(null, it, null) }
                        // Check geometry before applying the previous stretch as well as
                        // before reusing any measurement scales. Two unknowns never match.
                        val cropped = source.cropped || header?.hasSubframeOrigin() == true
                        val locked = requestedLock?.takeIf {
                            stamp != null && it.stamp == stamp && it.cropped == cropped &&
                                it.image.rotation == source.rotation && it.image.flipH == source.flipH && it.image.flipV == source.flipV
                        }?.image?.preview
                        val focusScan = source.focusScan ?: if (parameters["source"] in setOf("saved", "review"))
                            sources.vm.focusFieldHistory.linkedScan(source.file, source.revision) else null
                        val image = InspectionImage.prepare(source, locked, header) { !current() }
                        unpublished = image.cachedOverview
                        if (!current()) throw CancellationException()
                        check(source.matches()) { "source_changed" }
                        val active = Frame(owner, source, image, measurable, cropped, stamp, focusScan, review)
                        if (locked != null &&
                            locked.originalWidth == image.preview.originalWidth &&
                            locked.originalHeight == image.preview.originalHeight) active.scales = requestedLock.scales
                        val data = active.info()
                        frame = active
                        unpublished = null
                        pending = null
                        if (owner != LOCAL) active.expiry = scope.launch(Dispatchers.IO) {
                            // A closed browser has no chance to send its release request.
                            while (isActive) {
                                delay(120_000)
                                val expired = mutex.withLock {
                                    frame !== active || SystemClock.elapsedRealtime() - active.touched >= 120_000L
                                }
                                if (expired) {
                                    discard(owner, active.key)
                                    break
                                }
                            }
                        }
                        data
                    } finally {
                        task = null
                        unpublished?.recycle()
                        pending?.close()
                    }
                }
            }
        }

    suspend fun record(q: Map<String, String>, owner: Long, allowed: () -> Boolean): JSONObject =
        when (q["action"]) {
            "focusList", "focusReport" -> {
                check(allowed())
                sources.vm.focusFieldHistory.response(q).also { check(allowed()) }
            }
            "pin" -> pin(q, owner, allowed)
            "layout" -> use(q, owner, allowed) { active, _ -> active.image.layout(q) }
            "measure" -> use(q, owner, allowed) { active, cancelled ->
                require(active.measurable)
                val model = q["model"]?.also { require(it == "gaussian" || it == "moffat4") }
                active.lastMeasurement?.takeIf { it.first == model }?.let { return@use it.second }
                val lock = active.scales
                val hints = JSONObject().put("scales", lock.opt("fast"))
                    .put("psfScales", model?.let { lock.opt(it) })
                val result = StarQualityReader.measure(active.file.file, active.file.revision, details = true,
                    precise = model != null, model = model ?: "moffat4", scales = hints, remote = owner != LOCAL,
                    rotation = active.image.rotation, flipH = active.image.flipH, flipV = active.image.flipV)
                if (result.optString("status") in setOf("valid", "few_stars")) {
                    val review = active.review
                    if (review != null && active.file.summary == null &&
                        reviews.recordInspection(owner, review, active.file, result) { !cancelled() }) {
                        result.put("reviewUpdated", true)
                    }
                    lock.rememberRanges("fast", result)
                    val fit = result.optJSONObject("psf")
                    if (model == null || fit != null && fit.optString("status") !in setOf("timeout", "cancelled")) {
                        if (model != null && fit != null) lock.rememberRanges(model, fit)
                        active.lastMeasurement = model to result
                    }
                }
                result
            }
            "cancelOpen" -> {
                check(allowed())
                cancelOpen(owner, q.getValue("request"))
                JSONObject().put("ok", true)
            }
            "cancelMeasurement" -> {
                check(allowed())
                cancelledMeasures.cancel(owner, q["key"], q["request"])
                task?.takeIf { it.owner == owner && it.key != null && it.key == q["key"] &&
                    it.request != null && it.request == q["request"] }?.job?.cancel()
                JSONObject().put("ok", true)
            }
            "release" -> {
                check(allowed())
                discard(owner, requireNotNull(q["key"]))
                JSONObject().put("ok", true)
            }
            else -> throw IllegalArgumentException("unknown action")
        }

    suspend fun <R> image(
        q: Map<String, String>, owner: Long, allowed: () -> Boolean, consume: (Bitmap) -> R
    ): R = if (q["action"] == "reviewThumb") reviews.thumbnail(owner, q, allowed, consume)
        else use(q, owner, allowed) { active, cancelled ->
        val image = when (q["action"]) {
            "overview" -> active.image.overview(cancelled)
            "atlas" -> active.image.atlas(q, cancelled)
            "window" -> active.image.window(q, cancelled)
            else -> error("unknown region")
        }
        if (cancelled()) {
            if (image !== active.image.cachedOverview) image.recycle()
            throw CancellationException("Inspection ended")
        }
        consume(image)
    }

    companion object {
        const val LOCAL = -1L
        val imageActions = setOf("overview", "atlas", "window", "reviewThumb")
    }
}

/** Keep the first colour range for each method on the same framing. Rust maps the
 * measured cells and interpolated grid to these ranges. */
private fun JSONObject.rememberRanges(method: String, report: JSONObject) {
    val distribution = report.optJSONObject("distribution") ?: return
    val ranges = optJSONObject(method) ?: JSONObject().also { put(method, it) }
    for (metric in listOf("hfr", "fwhm", "eccentricity")) {
        if (ranges.has(metric)) continue
        val map = distribution.optJSONObject(metric) ?: continue
        val min = map.finite("min") ?: continue
        val max = map.finite("max") ?: continue
        if (max <= min) continue
        ranges.put(metric, JSONObject().put("min", min).put("max", max))
    }
}

/** A cancel request can win the race with the worker's task registration.
 * Keys include the grant and pin so an old cancellation cannot affect the next frame. */
internal class MeasurementCancellations {
    private val cancelled = linkedSetOf<Triple<Long, String, String>>()

    @Synchronized fun cancel(owner: Long, key: String?, request: String?) {
        if (key.isNullOrBlank() || request.isNullOrBlank()) return
        cancelled.add(Triple(owner, key, request))
        if (cancelled.size > 64) cancelled.remove(cancelled.first())
    }

    @Synchronized fun check(owner: Long, key: String?, request: String?) {
        if (key != null && request != null && Triple(owner, key, request) in cancelled) {
            throw CancellationException("Measurement cancelled")
        }
    }
}
