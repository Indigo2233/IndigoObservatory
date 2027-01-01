package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem

/**
 * Shared media preview and playback decisions for Android and Web.
 * Host-rendered preview frames cover images, FITS/FTS, SER, PSER and MP4.
 */
const val MEDIA_FITS_SEQUENCE_SCOPE: String = "fits-sequence"
const val MEDIA_SEQUENCE_GROUP_SCOPE: String = "sequence-group"

const val MEDIA_LEGACY_PREVIEW_MAX_BYTES: Long = 32L * 1024L * 1024L
const val MEDIA_FRAME_MIN_INTERVAL_MS: Long = 33L
const val MEDIA_MP4_FRAME_INTERVAL_MS: Long = 100L
const val MEDIA_FRAME_REQUEST_TIMEOUT_MS: Long = 8_000L
private val MEDIA_PLATE_SOLVE_KINDS = setOf("FIT", "FITS", "JPG", "JPEG", "PNG")

enum class MediaViewKind {
    STILL_IMAGE,
    FITS,
    SER,
    MP4,
    OTHER
}

enum class MediaPreviewAvailability {
    READY,
    TOO_LARGE,
    FRAME_PREVIEW_UNSUPPORTED,
    UNSUPPORTED_KIND
}

enum class MediaProblem {
    NONE,
    TIMEOUT,
    PERMISSION,
    TOO_LARGE,
    GENERAL
}

fun mediaViewKind(kind: String): MediaViewKind = when (kind.trim().uppercase()) {
    "JPG", "JPEG", "PNG", "WEBP" -> MediaViewKind.STILL_IMAGE
    "FIT", "FITS", "FTS" -> MediaViewKind.FITS
    "SER", "PSER" -> MediaViewKind.SER
    "MP4" -> MediaViewKind.MP4
    else -> MediaViewKind.OTHER
}

/**
 * Formats accepted by the native Android editor and its local media library.
 * FTS is readable through Host preview frames, while the local FITS codec still
 * accepts only FIT/FITS.
 */
fun mediaKindSupportsClientEdit(kind: String): Boolean = when (kind.trim().uppercase()) {
    "JPG", "JPEG", "PNG", "FIT", "FITS" -> true
    else -> false
}

/** Plate solving accepts only still image files; sequence folders, video and SER are excluded. */
fun mediaKindSupportsPlateSolve(kind: String): Boolean =
    kind.trim().uppercase() in MEDIA_PLATE_SOLVE_KINDS

/** Still images and single FITS frames share the native fit, 1:1 and pan inspection gestures. */
fun mediaKindSupportsImageZoom(kind: String): Boolean =
    mediaViewKind(kind) in setOf(MediaViewKind.STILL_IMAGE, MediaViewKind.FITS)

/** A FITS sequence folder is exposed as a virtual media item with this scope. */
fun mediaItemIsDirectory(item: ObservatoryMediaItem): Boolean =
    item.scope.equals(MEDIA_FITS_SEQUENCE_SCOPE, ignoreCase = true)

/** Completed deep-sky sessions are virtual histories, never writable FITS recordings. */
fun mediaItemIsSequenceGroup(item: ObservatoryMediaItem): Boolean =
    item.scope.equals(MEDIA_SEQUENCE_GROUP_SCOPE, ignoreCase = true) ||
        item.kind.equals("SEQUENCE", ignoreCase = true)

fun mediaItemIsFile(item: ObservatoryMediaItem): Boolean =
    !mediaItemIsDirectory(item) && !mediaItemIsSequenceGroup(item)

/** A FITS recording can be reviewed on its own. Mixed batches must contain only stills. */
internal fun mediaReviewable(item: ObservatoryMediaItem, allowRecording: Boolean): Boolean =
    !mediaItemIsSequenceGroup(item) && !item.scope.equals("trash", true) &&
        (item.kind.equals("FIT", true) || item.kind.equals("FITS", true)) &&
        (allowRecording || mediaItemIsFile(item))

internal const val MEDIA_REVIEW_LIMIT = 256

internal fun mediaReviewableBatch(items: List<ObservatoryMediaItem>): Boolean =
    items.size in 1..MEDIA_REVIEW_LIMIT && items.all { mediaReviewable(it, allowRecording = false) }

fun mediaItemSupportsPlateSolve(item: ObservatoryMediaItem): Boolean =
    mediaItemIsFile(item) && mediaKindSupportsPlateSolve(item.kind)

/**
 * Host frame previews render any supported kind without transferring the original file.
 * Without that capability only small still images use the legacy byte preview.
 */
fun previewAvailability(
    kind: String,
    sizeBytes: Long,
    canPreviewFrames: Boolean
): MediaPreviewAvailability {
    val viewKind = mediaViewKind(kind)
    if (viewKind == MediaViewKind.OTHER) return MediaPreviewAvailability.UNSUPPORTED_KIND
    if (canPreviewFrames) return MediaPreviewAvailability.READY
    if (viewKind == MediaViewKind.STILL_IMAGE) {
        return if (sizeBytes <= MEDIA_LEGACY_PREVIEW_MAX_BYTES) MediaPreviewAvailability.READY
        else MediaPreviewAvailability.TOO_LARGE
    }
    return MediaPreviewAvailability.FRAME_PREVIEW_UNSUPPORTED
}

/** Request pacing between sequential Host preview frames. */
fun playableFrameIntervalMs(kind: String): Long = when (mediaViewKind(kind)) {
    MediaViewKind.MP4 -> MEDIA_MP4_FRAME_INTERVAL_MS
    MediaViewKind.SER -> MEDIA_FRAME_MIN_INTERVAL_MS
    else -> 0L
}

fun frameRequestTimeoutMs(kind: String): Long = MEDIA_FRAME_REQUEST_TIMEOUT_MS

fun canPlayMediaFrames(kind: String, frameCount: Int, canPreviewFrames: Boolean): Boolean =
    canPreviewFrames && frameCount > 1 && mediaViewKind(kind) != MediaViewKind.OTHER

/** Playing from the last frame restarts at the first frame, matching the native player. */
fun playbackStartFrame(currentIndex: Int, frameCount: Int): Int {
    if (frameCount <= 1) return 0
    val current = currentIndex.coerceIn(0, frameCount - 1)
    return if (current >= frameCount - 1) 0 else current
}

/** Returns null at the last frame so one playback pass stops there. */
fun nextPlaybackFrame(currentIndex: Int, frameCount: Int): Int? {
    if (frameCount <= 1) return null
    val current = currentIndex.coerceIn(0, frameCount - 1)
    return if (current >= frameCount - 1) null else current + 1
}

fun stepMediaFrame(currentIndex: Int, frameCount: Int, delta: Int): Int {
    if (frameCount <= 1) return 0
    return (currentIndex + delta).coerceIn(0, frameCount - 1)
}

fun classifyMediaError(message: String?): MediaProblem {
    val text = message?.trim().orEmpty()
    if (text.isEmpty()) return MediaProblem.NONE
    val lower = text.lowercase()
    return when {
        listOf("timeout", "timed out", "time out", "超时").any { it in lower } ->
            MediaProblem.TIMEOUT
        listOf(
            "403", "401", "forbidden", "unauthorized", "control required", "read-only", "read only",
            "权限", "只读", "未授权", "控制权", "会话失效"
        ).any { it in lower } -> MediaProblem.PERMISSION
        listOf(
            "too large", "exceeds", "no space", "413", "过大", "超过", "空间不足"
        ).any { it in lower } -> MediaProblem.TOO_LARGE
        else -> MediaProblem.GENERAL
    }
}
