package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.media.MediaUsageRegistry
import com.indigo.mobileobservatory.sequence.FrameAcquisition
import com.indigo.mobileobservatory.sequence.SessionFrame
import com.indigo.mobileobservatory.stacking.FitsDraftMember
import com.indigo.mobileobservatory.util.FitsHeader
import com.indigo.mobileobservatory.util.FitsHeaderParser
import com.indigo.mobileobservatory.util.subframe
import java.io.File
import java.time.Instant
import java.time.LocalTime
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalQueries
import org.json.JSONObject

private fun String?.tag() = this?.trim()?.take(96)?.takeIf { it.isNotEmpty() }

/** Preserve the observing civil date. Do not fill a missing zone from the current phone. */
internal fun observingNight(millis: Long?, zone: String?): String? {
    if (millis == null || zone.isNullOrBlank()) return null
    return runCatching {
        val clock = Instant.ofEpochMilli(millis).atZone(ZoneId.of(zone))
        val date = clock.toLocalDate()
        (if (clock.toLocalTime().isBefore(LocalTime.NOON)) date.minusDays(1) else date).toString()
    }.getOrNull()
}

/** Non-zero subframe origins are explicit evidence even without the sensor dimensions.
 * CFA phase offsets alone say nothing about the retained area. */
internal fun FitsHeader.hasSubframeOrigin() = subframe.cropped

private val geometryKeys = listOf(
    "NAXIS1", "NAXIS2", "NAXIS3", "XBINNING", "YBINNING", "INSTRUME", "BITPIX", "VALIDBIT",
    "BITDEPTH", "BSCALE", "BZERO", "EDITED", "BUNIT", "INDGRAW", "BAYERPAT", "XBAYROFF", "YBAYROFF",
    "FOCALLEN", "XPIXSZ", "YPIXSZ", "CROTA2", "CD1_1", "CD1_2", "CD2_1", "CD2_2", "CDELT1", "CDELT2"
)

internal fun geometryStamp(original: FrameAcquisition?, header: FitsHeader?, optical: String?): String? {
    val crop = header?.subframe?.takeIf { it.valid } ?: return null
    return reviewId(optical, original?.width, original?.height, original?.pixelFormat,
        original?.roiX, original?.roiY, original?.bin, original?.softwareBin, original?.cropped,
        crop.originX, crop.originY, crop.indigo?.toString(), geometryKeys.map(header::get))
}

internal fun Map<String, String>.fitsObservedAt(): Pair<Long, ZoneOffset>? = runCatching {
    val raw = this["DATE-OBS"] ?: return null
    if ("TIMESYS" in this && !this["TIMESYS"].equals("UTC", ignoreCase = true)) return null
    val parsed = DateTimeFormatter.ISO_DATE_TIME.parse(raw.trim())
    val offset = parsed.query(TemporalQueries.offset()) ?: ZoneOffset.UTC
    LocalDateTime.from(parsed).toInstant(offset).toEpochMilli() to offset
}.getOrNull()

/** Snapshot of one group member. Only the host retains paths and original metadata. */
internal class StarReviewMember private constructor(
    val file: File?,
    val revision: String?,
    number: Int,
    val name: String,
    val time: Long?,
    val id: String,
    val markId: String,
    val cacheId: String,
    val groupName: String,
    val stamp: String?,
    val cropped: Boolean,
    val light: Boolean,
    val focusScan: String?,
    val row: JSONObject
) {
    // Snapshot filesystem metadata once. Sorting a long selection must not stat each
    // file on every comparison or let changes on disk violate comparator ordering.
    var number = number
        private set
    private val sortTime = time ?: file?.lastModified()
    // Thumbnails and inspection pins can read a member while the batch worker
    // updates the index. Guard that small snapshot, never file I/O or decoding.
    @get:Synchronized val available: Boolean get() = row.optBoolean("available")
    val excluded: Boolean get() = row.optBoolean("excluded")
    val status: String get() = row.optString("status")

    fun valid(): Boolean = file != null && available && revision != null && file.starRevision() == revision
    fun forDraft() = FitsDraftMember(id, requireNotNull(file), requireNotNull(revision))

    @Synchronized fun savedSummary(): JSONObject? = inspectionSummary(
        status, row.finite("hfr"), row.optInt("stars", -1), row.optInt("coverage", -1)
    )

    @Synchronized fun markExcluded(value: Boolean) { row.put("excluded", value) }
    @Synchronized fun missing() { row.put("available", false).put("status", "missing") }
    @Synchronized fun measurementFailed() { row.put("status", "failed") }

    @Synchronized fun update(summary: JSONObject) {
        if (summary.optInt("version") != StarQualityReader.VERSION) return
        val status = when (summary.optString("status")) {
            "valid" -> if (summary.finite("hfr") != null) "valid" else "failed"
            "few_stars" -> "few"
            "unmeasurable" -> "unsupported"
            "timeout" -> "timeout"
            else -> "failed"
        }
        row.put("status", status).put("stars", summary.optInt("validStars")).put("coverage", summary.opt("coverage"))
        for (key in listOf("hfr", "eccentricity", "fwhm")) row.put(key, summary.finite(key))
    }

    fun present(incompatible: Boolean): JSONObject = JSONObject().apply {
        put("id", id).put("number", number).put("name", name)
        put("available", available).put("excluded", excluded)
        put("status", if (incompatible && status == "valid") "incomparable" else status)
        put("filter", row.opt("filter")).put("exposureSeconds", row.opt("exposure"))
        if (available && status in setOf("valid", "few"))
            for (key in listOf("stars", "hfr", "eccentricity", "fwhm")) put(key, row.opt(key))
    }

    companion object {
        /** Number imported frames once, after the stable chronological sort. Archive
         * frame numbers instead always refer to their original ledger positions. */
        fun inCaptureOrder(items: List<StarReviewMember>): List<StarReviewMember> =
            items.sortedBy { it.sortTime }.onEachIndexed { index, member -> member.number = index + 1 }

        fun build(
            file: File?, group: String, number: Int, saved: SessionFrame?, notes: StarReviewNotes
        ): StarReviewMember {
            val original = saved?.acquisition
            val rev = file?.starRevision()
            val present = rev != null && saved?.available != false &&
                (original?.revision == null || original.revision == rev)
            val name = saved?.name ?: requireNotNull(file).name
            val fits = (file?.extension ?: name.substringAfterLast('.', "")).lowercase() in setOf("fit", "fits", "fts")
            // The capture ledger does not include tracking offsets, WCS or CFA phase.
            val header = if (present && fits) runCatching {
                MediaUsageRegistry.acquire(requireNotNull(file), waitForExclusive = false).use {
                    FitsHeaderParser.read(file).also { check(file.starRevision() == rev) }
                }
            }.getOrNull() else null
            val savedType = saved?.imageType.tag()?.uppercase()
            val type = header?.get("IMAGETYP").tag()?.uppercase() ?: savedType
            val lightTypes = setOf(null, "LIGHT", "LIGHT FRAME", "UNKNOWN")
            val light = fits && header != null && type in lightTypes && savedType in lightTypes &&
                original?.simulated != true && header["EDITED"] != "T" && header["INDGRAW"] != "F" &&
                header["BUNIT"]?.contains("display", ignoreCase = true) != true &&
                saved?.measurement != "unsupported" &&
                header.intValue("BITPIX") in setOf(8, 16) && header.intValue("NAXIS") == 2
            val filter = (saved?.filter ?: header?.get("FILTER")).tag()
            val camera = (original?.camera ?: header?.get("INSTRUME")).tag()
            val bin = original?.bin ?: header?.intValue("XBINNING")
            val target = (saved?.target ?: header?.get("OBJECT")).tag()
            // Losing a recorded light must not split its target into a spurious
            // second group. It remains unavailable and cannot enter a draft.
            val lightGroup = light || (!present && saved != null && fits && savedType in lightTypes &&
                original?.simulated != true)
            val targetKey = reviewId(group, saved?.targetId, target, header?.get("OBJCTRA"),
                header?.get("OBJCTDEC"), if (lightGroup) "light" else type ?: "other")
            val date = if (saved?.capturedAtMillis == null || original?.zoneId == null)
                header?.cards?.fitsObservedAt() else null
            val timestamp = saved?.capturedAtMillis ?: date?.first
            // Never use the viewing device's zone. For imports without a site zone,
            // name the reference clock explicitly, without asserting local night.
            val night = observingNight(timestamp, original?.zoneId ?: header?.get("TIMEZONE"))
                ?: date?.takeIf { it.first == timestamp }?.second?.let { offset ->
                    val clock = if (offset == ZoneOffset.UTC) "UTC" else "UTC$offset"
                    observingNight(timestamp, offset.id)?.let { "$it $clock" }
                }
            val stamp = geometryStamp(original, header, saved?.opticalSignature)
            val signature = stamp?.let { reviewId(it, camera, filter, saved?.trendGroup, StarQualityReader.VERSION) }
            val exposure = (saved?.exposureSeconds ?: header?.doubleValue("EXPTIME")
                ?: header?.doubleValue("EXPOSURE"))?.takeIf { it.isFinite() && it > 0 }
            val id = reviewId(group, saved?.frameId, file?.absolutePath, rev, name)
            // A history entry and a gallery selection can refer to the same exposure.
            // An unavailable history entry must not carry its choice onto a replacement.
            val mark = if (file != null && present) reviewId(file.canonicalPath, rev, "exclude")
                else reviewId(group, id, "exclude")
            val cache = reviewId(file?.absolutePath, rev, StarQualityReader.VERSION)
            // A usable light may still be unsuitable for measurement. Do not offer
            // a batch retry or a cached metric that the single-frame reader rejects.
            val measurable = light && file != null && StarQualityReader.fitsRequest(file, header) != null
            val known = measurable && saved != null && saved.measurementVersion == StarQualityReader.VERSION &&
                saved.measurement in setOf("valid", "few")
            val status = when {
                !present -> "missing"
                original?.simulated == true || type == "SIMULATION" -> "simulated"
                !measurable -> "unsupported"
                known -> requireNotNull(saved).measurement
                else -> "unmeasured"
            }
            val data = JSONObject().put("id", id).put("group", targetKey).put("night", night)
                .put("filter", filter).put("camera", camera).put("bin", bin).put("exposure", exposure)
                .put("available", present).put("excluded", notes.isExcluded(mark))
                .put("status", status).put("signature", signature)
            if (known && light && present) {
                data.put("hfr", saved?.hfr).put("stars", saved?.starCount).put("coverage", saved?.quality?.coverage)
                    .put("fwhm", saved?.quality?.fwhm).put("eccentricity", saved?.quality?.eccentricity)
            }
            val label = listOfNotNull(target, type?.takeUnless { lightGroup }).joinToString(" · ")
            return StarReviewMember(file, rev, number, name, timestamp, id, mark, cache, label, stamp,
                original?.cropped == true || (original?.roiX ?: 0) > 0 || (original?.roiY ?: 0) > 0 ||
                    header?.hasSubframeOrigin() == true,
                light, original?.focusScan, data).also { member ->
                if (status == "unmeasured") notes.cached(cache)?.let(member::update)
            }
        }
    }
}
