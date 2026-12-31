package com.indigo.mobileobservatory.stacking

import com.indigo.mobileobservatory.media.MediaUsageRegistry
import com.indigo.mobileobservatory.quality.starRevision
import com.indigo.mobileobservatory.util.FitsHeaderParser
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.Collections
import kotlinx.coroutines.CancellationException

/** Host-resolved identities. File paths are never supplied by or returned to a remote client. */
internal data class FitsDraftMember(val frameId: String, val file: File, val revision: String)
internal data class FitsDraftFailure(val frameId: String?, val reason: String)
internal data class FitsDraftResult(
    val status: String,
    val token: String? = null,
    val failures: List<FitsDraftFailure> = emptyList()
)

/** The same failure has a stable per-member reason for the review page and an existing
 * offline-workspace message if a previously accepted selection is invalidated at start. */
internal class FitsDraftRejected(val result: FitsDraftResult) : IllegalStateException(
    when (result.failures.firstOrNull()?.reason) {
        "recording_active" -> "recording_active"
        "invalid_fits" -> "stack_fits_invalid"
        "not_light" -> "calibration_fits_light"
        "calibration_mismatch" -> "calibration_settings_mismatch"
        "layout_mismatch" -> "stack_fits_layout"
        else -> "source_changed"
    }
)

internal fun rejectFitsDraft(status: String, reason: String, frameId: String? = null): Nothing =
    throw FitsDraftRejected(FitsDraftResult(status, failures = listOf(FitsDraftFailure(frameId, reason))))

/** Order is part of the selection. Never enumerate a parent directory or silently deduplicate. */
internal class FitsDraftManifest(selection: List<FitsDraftMember>) {
    val members: List<FitsDraftMember> = Collections.unmodifiableList(selection.toList())
    val files: List<File> = Collections.unmodifiableList(members.map { it.file })

    fun acquire(
        calibration: CalibrationSelection, isBusy: (File) -> Boolean, checkCancelled: () -> Unit
    ): FitsDraftLease {
        if (members.isEmpty()) rejectFitsDraft("failed", "empty")
        if (members.size > OfflineDeepSkyStacker.MAX_FRAMES) rejectFitsDraft("failed", "unsupported")
        val lease = FitsDraftLease(this, isBusy)
        try {
            lease.preflight(calibration, checkCancelled)
            return lease
        } catch (failure: Throwable) {
            lease.close()
            throw failure
        }
    }

    /** Re-open and revalidate the approved identities for each subsequent decode session,
     * including changes to ROI, demosaic settings, target or the calibration selection. */
    fun openSource(
        identity: String, algorithm: DemosaicAlgorithm, region: PixelRoi?, softwareBin: Int,
        target: StackTarget, calibration: CalibrationSelection, isBusy: (File) -> Boolean,
        checkCancelled: () -> Unit
    ): FitsSequenceStackSource {
        val lease = acquire(calibration, isBusy, checkCancelled)
        return try {
            FitsSequenceStackSource(files.first(), files, identity, algorithm, region, softwareBin, target,
                calibration, lease, checkCancelled)
        } catch (failure: Throwable) {
            lease.close()
            throw failure
        }
    }
}

/** MediaUsageRegistry keys are exact paths. A directory and its selected members both need
 * leases while preflighting, publishing a draft or actually reading the selected files. */
internal class FitsDraftLease(
    private val manifest: FitsDraftManifest, private val isBusy: (File) -> Boolean
) : AutoCloseable {
    private val leases = mutableListOf<AutoCloseable>()

    private fun issue(member: FitsDraftMember): String? = when {
        member.frameId.isBlank() || member.revision.isBlank() || member.file.starRevision() != member.revision ->
            "source_changed"
        isBusy(member.file) || member.file.parentFile?.let(isBusy) == true -> "recording_active"
        else -> null
    }

    fun verify(index: Int) {
        val member = manifest.members[index]
        issue(member)?.let { rejectFitsDraft("failed", it, member.frameId) }
    }

    fun verifyAll(checkCancelled: () -> Unit) {
        manifest.members.indices.forEach {
            checkCancelled()
            verify(it)
        }
    }

    fun preflight(calibration: CalibrationSelection, checkCancelled: () -> Unit) {
        val ids = mutableSetOf<String>()
        val physical = mutableSetOf<Any>()
        val failures = mutableListOf<FitsDraftFailure>()
        var first: FitsSensorReader.Layout? = null
        for (member in manifest.members) {
            checkCancelled()
            val file = member.file
            val problem = try {
                val invalid = issue(member)
                when {
                    !ids.add(member.frameId) -> "duplicate"
                    invalid != null -> invalid
                    !file.isFitsImage() -> "unsupported"
                    else -> {
                        leases += MediaUsageRegistry.acquire(listOfNotNull(file, file.parentFile),
                            waitForExclusive = false)
                        val key = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java,
                            LinkOption.NOFOLLOW_LINKS).fileKey() ?: file.canonicalPath
                        if (!physical.add(key)) "duplicate" else {
                            val layout = inspect(file, calibration)
                            if (first == null) first = layout
                            if (layout != first) "layout_mismatch" else issue(member)
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                when (error.message?.substringBefore(':')) {
                    "calibration_geometry_mismatch", "calibration_settings_mismatch" -> "calibration_mismatch"
                    "calibration_fits_raw", "calibration_fits_light", "stack_fits_display_only" -> "not_light"
                    else -> issue(member) ?: if (error is IllegalStateException) "recording_active" else "invalid_fits"
                }
            }
            if (problem != null) failures += FitsDraftFailure(member.frameId, problem)
        }
        if (failures.isNotEmpty()) throw FitsDraftRejected(FitsDraftResult("failed", failures = failures))
        verifyAll(checkCancelled)
    }

    private fun inspect(file: File, selection: CalibrationSelection) = RandomAccessFile(file, "r").use { input ->
        val header = FitsHeaderParser.read(input)
        val layout = FitsSensorReader.Layout(header)
        require(layout.width >= 12 && layout.height >= 12 && layout.dataBytes <= input.length() - header.dataOffset)
        require("BLANK" !in header && header["BUNIT"]?.contains("display", ignoreCase = true) != true) {
            "stack_fits_display_only"
        }
        // Validate the light role even with no masters. Ordinary decodes defer this until
        // calibration is enabled, which would allow a dark in the middle of a draft.
        FitsCalibrationInput.validateLight(header, layout, selection)
        layout
    }

    override fun close() {
        leases.asReversed().forEach { it.close() }
        leases.clear()
    }
}
