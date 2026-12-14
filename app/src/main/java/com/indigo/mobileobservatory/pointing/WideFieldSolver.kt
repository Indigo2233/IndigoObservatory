package com.indigo.mobileobservatory.pointing

import com.indigo.mobileobservatory.astro.CoordinateTransform
import com.indigo.mobileobservatory.astro.EquatorialCoordinates
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.astro.TopocentricCoordinates
import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.observatoryObject
import java.time.Instant
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlin.math.atan
import kotlin.math.tan
import org.json.JSONArray
import org.json.JSONObject

enum class WideFieldSolveFailure {
    CAPTURE_FAILED, INSUFFICIENT_STARS, INVALID_LENS_METADATA, NO_CANDIDATE,
    HIGH_RESIDUAL, AMBIGUOUS_CANDIDATE, DEVICE_MOTION, RESOURCE_LIMIT
}

internal data class WideFieldSolveRequest(
    val extraction: StarExtractionResult,
    val frameWidth: Int,
    val frameHeight: Int,
    val initialFovWidthDeg: Double,
    val initialFovHeightDeg: Double,
    val observationTime: Instant,
    val site: ObserverSite?,
    val catalog: PhoneBrightStarCatalog,
    val imuDirection: Direction3? = null,
    val imuCameraUp: Direction3? = null,
    val attitudePrior: AttitudeSolvePrior? = null,
    val captureMetrics: WideFieldCaptureMetrics? = null,
    val continueBlindSearch: (() -> Boolean)? = null
) {
    fun resolvedAttitudePrior(): AttitudeSolvePrior? = attitudePrior
        ?: imuDirection?.takeIf { site != null }?.let { direction ->
            CameraAttitudePrior.fromOpticalAxis(direction, imuCameraUp, observationTime, requireNotNull(site))
        }
}

data class WideFieldSolveQuality(
    val matchedStars: Int = 0,
    val rmsResidualDeg: Double? = null,
    val confidence: Double = 0.0,
    val usedImuPrior: Boolean = false,
    val blindFallbackUsed: Boolean = false,
    val elapsedMs: Long = 0L,
    val diagnostics: WideFieldSolveDiagnostics? = null
) {
    internal fun supportsQuickPointing() = matchedStars >= 6 && rmsResidualDeg?.let { it in 0.0..0.20 } == true
}

data class WideFieldSolveResult(
    val success: Boolean,
    val message: String,
    val raDeg: Double? = null,
    val decDeg: Double? = null,
    val rotationDeg: Double? = null,
    val fovWidthDeg: Double? = null,
    val fovHeightDeg: Double? = null,
    val arcsecPerPixel: Double? = null,
    val quality: WideFieldSolveQuality = WideFieldSolveQuality(),
    val failure: WideFieldSolveFailure? = null
)

/**
 * Unified phone wide-field solver. IMU is an optional local-search hint; a failed local search
 * always proceeds to the geometric lost-in-space matcher.
 */
internal object WideFieldSolver {
    private const val MINIMUM_STARS = 5

    /** A first-use photograph has no measured mounting relation. Only offer the opposite image
     * parity after a unique blind match, with no handset boresight or roll hint for that pass. */
    fun solveTrial(request: WideFieldSolveRequest, mirrored: Boolean,
                   extraBudgetMs: Long = 1_500L): Pair<WideFieldSolveResult, Boolean?> {
        val first = solvePhotograph(request)
        if (first.success) return first to mirrored
        if (first.failure !in setOf(WideFieldSolveFailure.NO_CANDIDATE, WideFieldSolveFailure.HIGH_RESIDUAL) ||
            request.extraction.stars.size < 6 || extraBudgetMs <= 0) return first to null
        val started = System.nanoTime()
        fun inBudget() = (request.continueBlindSearch?.invoke() != false) &&
            (System.nanoTime() - started) / 1_000_000L < extraBudgetMs
        val reflected = request.extraction.copy(stars = request.extraction.stars.map {
            it.copy(x = request.frameWidth - 1f - it.x)
        })
        val other = solvePhotograph(request.copy(extraction = reflected, continueBlindSearch = ::inBudget,
            captureMetrics = request.captureMetrics?.copy(mirrored = !mirrored)))
        return if (inBudget() && other.success) other to !mirrored else first to null
    }

    /** A single visual crosshair does not measure how the IMU is oriented to the sky. */
    fun solvePhotograph(request: WideFieldSolveRequest) = match(
        request.copy(imuDirection = null, imuCameraUp = null, attitudePrior = null), quick = true)

    fun solve(request: WideFieldSolveRequest) = match(request, quick = false)

    private fun match(request: WideFieldSolveRequest, quick: Boolean): WideFieldSolveResult {
        val started = System.nanoTime()
        val trace = WideFieldSolveTrace()
        fun finish(result: WideFieldSolveResult): WideFieldSolveResult {
            val measured = result.copy(quality = result.quality.copy(diagnostics = trace.snapshot()))
            runCatching { request.catalog.solveProbe?.record(request, measured) }
            return measured
        }
        if (request.frameWidth <= 0 || request.frameHeight <= 0 ||
            request.initialFovWidthDeg !in 5.0..140.0 || request.initialFovHeightDeg !in 5.0..140.0
        ) return finish(failure("Invalid camera field metadata", WideFieldSolveFailure.INVALID_LENS_METADATA, started))
        if (request.extraction.stars.size < MINIMUM_STARS) {
            return finish(failure("Need at least $MINIMUM_STARS detected stars", WideFieldSolveFailure.INSUFFICIENT_STARS, started))
        }

        val site = request.site
        if (site != null) request.imuDirection?.let { prior ->
            val localStarted = System.nanoTime()
            val local = ImuAssistedWideFieldSolver.solve(
                extraction = request.extraction,
                frameWidth = request.frameWidth,
                frameHeight = request.frameHeight,
                fovWidthDeg = request.initialFovWidthDeg,
                fovHeightDeg = request.initialFovHeightDeg,
                imuDirection = prior,
                instant = request.observationTime,
                site = site,
                catalog = request.catalog
            )
            trace.localNanos = System.nanoTime() - localStarted
            if (local.success && local.center != null && local.imageUpDirection != null) {
                val equatorial = CoordinateTransform.topocentricToJ2000(local.center, request.observationTime, site, null)
                return finish(success(
                    message = local.message,
                    equatorial = equatorial,
                    rotationDeg = CameraAttitudePrior.fieldRotationDeg(equatorial, local.imageUpDirection,
                        request.observationTime, site),
                    request = request,
                    quality = WideFieldSolveQuality(
                        matchedStars = local.matchedStars,
                        rmsResidualDeg = local.residualDeg,
                        confidence = confidence(local.matchedStars, local.residualDeg),
                        usedImuPrior = true,
                        elapsedMs = elapsedMs(started)
                    )
                ))
            }
        }

        val prior = request.resolvedAttitudePrior()
        val blindStarted = System.nanoTime()
        val outcome = BlindWideFieldMatcher.solve(request, prior, trace)
        trace.blindNanos = System.nanoTime() - blindStarted
        val blind = when (outcome) {
            is BlindMatchResult.Success -> outcome.candidate
            is BlindMatchResult.Failure -> return finish(failure(
                "No unambiguous all-sky bright-star candidate (${outcome.reason})", outcome.reason, started,
                usedImu = prior != null, blind = true
            ))
        }
        val quality = WideFieldSolveQuality(matchedStars = blind.matches, rmsResidualDeg = blind.residualDeg,
            confidence = confidence(blind.matches, blind.residualDeg), usedImuPrior = prior != null,
            blindFallbackUsed = prior != null, elapsedMs = elapsedMs(started))
        if (quick && !quality.supportsQuickPointing()) {
            return finish(WideFieldSolveResult(false, "Star matches insufficient for pointing", quality = quality,
                failure = if (blind.matches < 6) WideFieldSolveFailure.INSUFFICIENT_STARS else WideFieldSolveFailure.HIGH_RESIDUAL))
        }
        return finish(success(
            message = "Matched ${blind.matches} stars by all-sky geometric index",
            equatorial = blind.center,
            rotationDeg = blind.rotationDeg,
            request = request,
            fovScale = blind.fovScale,
            quality = quality
        ))
    }

    private fun success(message: String, equatorial: EquatorialCoordinates, rotationDeg: Double,
        request: WideFieldSolveRequest, quality: WideFieldSolveQuality, fovScale: Double = 1.0): WideFieldSolveResult {
        val fovWidth = fittedFov(request.initialFovWidthDeg, fovScale)
        val fovHeight = fittedFov(request.initialFovHeightDeg, fovScale)
        val scale = ((fovWidth / request.frameWidth) + (fovHeight / request.frameHeight)) * 1800.0
        return WideFieldSolveResult(true, message, equatorial.raDeg, equatorial.decDeg,
            normalize360(rotationDeg), fovWidth, fovHeight, scale, quality)
    }

    private fun fittedFov(initialDeg: Double, scale: Double) = Math.toDegrees(
        2.0 * atan(tan(Math.toRadians(initialDeg / 2.0)) * scale)
    )

    private fun failure(message: String, reason: WideFieldSolveFailure, started: Long,
        usedImu: Boolean = false, blind: Boolean = false) = WideFieldSolveResult(
        success = false, message = message, failure = reason,
        quality = WideFieldSolveQuality(usedImuPrior = usedImu, blindFallbackUsed = blind, elapsedMs = elapsedMs(started))
    )

    private fun confidence(matches: Int, residual: Double?): Double {
        val residualScore = 1.0 - ((residual ?: 1.0) / 0.5).coerceIn(0.0, 1.0)
        return ((matches - 3) / 8.0).coerceIn(0.0, 1.0) * residualScore
    }
    private fun elapsedMs(started: Long) = (System.nanoTime() - started) / 1_000_000
    private fun normalize360(value: Double) = ((value % 360.0) + 360.0) % 360.0
}

/**
 * Lost-in-space matcher using bright anchor triangles and all extracted stars for verification.
 *
 * Anchors go through magnitude 4.5 so typical phone fields keep a few extra vertices. Triangles
 * are stored in overlapping WF-A/B/C buckets by maximum side length. An optional attitude prior
 * from the handset site + rotation vector + image-up restricts the search centre and roll; a miss
 * still falls through to an unconstrained all-sky pass.
 */
internal object BlindWideFieldMatcher {
    private const val ANCHOR_MAGNITUDE = 4.5
    private const val DETECTED_LIMIT = 18
    private const val TRIANGLE_TOLERANCE_RAD = Math.PI / 180.0 * 0.35
    private const val VERIFY_TOLERANCE_RAD = Math.PI / 180.0 * 0.45
    private const val MAXIMUM_RESIDUAL_DEG = 0.30
    private const val MINIMUM_MATCHES = 5
    private const val MAXIMUM_VERIFICATIONS_PER_SCALE = 2_800
    private const val CLUSTER_SEPARATION_RAD = Math.PI / 180.0 * 5.0
    private const val AMBIGUITY_SEPARATION_RAD = Math.PI / 180.0 * 8.0
    private const val AMBIGUITY_SCORE_RATIO = 1.22
    // Run metadata scale first so normal captures retain the established fast path.
    private val SCALE_SAMPLES = listOf(1.0) + (15..26).map { it / 20.0 }.filter { it != 1.0 }

    fun solve(request: WideFieldSolveRequest, prior: AttitudeSolvePrior? = null,
        trace: WideFieldSolveTrace = WideFieldSolveTrace()): BlindMatchResult {
        val imageStars = MatchStarSelector.spread(request.extraction.stars, DETECTED_LIMIT)
        if (imageStars.size < MINIMUM_MATCHES) return BlindMatchResult.Failure(WideFieldSolveFailure.NO_CANDIDATE)
        trace.fingerprint = request.catalog.geometryFingerprint
        if (request.continueBlindSearch?.invoke() == false) {
            return BlindMatchResult.Failure(WideFieldSolveFailure.NO_CANDIDATE)
        }
        RustWideFieldCatalogCache.prepare(request.catalog)
        val cancellation = request.continueBlindSearch?.let(RustWideFieldCancellation::start)
        val result = try {
            requireNotNull(
                callObservatoryDomain(
                    "wideField.solveBlind",
                    JSONObject()
                        .put("fingerprint", request.catalog.geometryFingerprint)
                        .put("stars", JSONArray().also { array ->
                            imageStars.forEach { star ->
                                array.put(
                                    JSONObject()
                                        .put("x", star.x)
                                        .put("y", star.y)
                                        .put("snr", star.snr)
                                )
                            }
                        })
                        .put("frameWidth", request.frameWidth)
                        .put("frameHeight", request.frameHeight)
                        .put("fovWidthDeg", request.initialFovWidthDeg)
                        .put("fovHeightDeg", request.initialFovHeightDeg)
                        .put("prior", prior?.toJson() ?: JSONObject.NULL)
                        .put("cancelToken", cancellation?.token ?: JSONObject.NULL)
                ).observatoryObject()
            )
        } finally {
            cancellation?.close()
        }
        recordRustTrace(request, trace, result)
        if (request.continueBlindSearch?.invoke() == false) {
            return BlindMatchResult.Failure(WideFieldSolveFailure.NO_CANDIDATE)
        }
        return if (result.getString("outcome") == "success") {
            val candidate = result.getJSONObject("candidate")
            BlindMatchResult.Success(
                BlindCandidate(
                    EquatorialCoordinates(
                        candidate.getDouble("centerRaDeg"),
                        candidate.getDouble("centerDecDeg")
                    ),
                    candidate.getDouble("rotationDeg"),
                    candidate.getInt("matches"),
                    candidate.getDouble("residualDeg"),
                    candidate.getDouble("score"),
                    candidate.getDouble("fovScale")
                )
            )
        } else {
            BlindMatchResult.Failure(
                WideFieldSolveFailure.valueOf(result.getString("reason"))
            )
        }
    }

    private fun AttitudeSolvePrior.toJson(): JSONObject = JSONObject()
        .put("centerRaDeg", centerRaDeg)
        .put("centerDecDeg", centerDecDeg)
        .put("rotationDeg", rotationDeg ?: JSONObject.NULL)
        .put("centerUncertaintyDeg", centerUncertaintyDeg)
        .put("rotationUncertaintyDeg", rotationUncertaintyDeg)

    private fun recordRustTrace(
        request: WideFieldSolveRequest,
        trace: WideFieldSolveTrace,
        result: JSONObject
    ) {
        val indexes = synchronized(diagnosticIndexes) {
            diagnosticIndexes.getOrPut(request.catalog) {
                LazyWideFieldIndexes(request.catalog.stars, request.catalog.indexResource)
            }
        }
        trace.indexes = indexes
        trace.candidates = result.optLong("candidateTriangles")
        trace.verifications = result.optLong("verifiedOrientations")
        trace.passes = result.optInt("searchPasses")
        val buckets = result.optJSONArray("searchedBuckets")
        if (buckets != null) {
            repeat(buckets.length()) { index ->
                val bucket = FovBucket.valueOf(buckets.getString(index))
                trace.buckets += bucket.name
                val started = System.nanoTime()
                indexes.get(bucket) { trace.loads += it }
                trace.indexNanos += System.nanoTime() - started
            }
        }
    }

    internal data class BlindCandidate(
        val center: EquatorialCoordinates,
        val rotationDeg: Double,
        val matches: Int,
        val residualDeg: Double,
        val score: Double,
        val fovScale: Double
    )

    private val diagnosticIndexes = WeakHashMap<PhoneBrightStarCatalog, LazyWideFieldIndexes>()
}

internal sealed interface BlindMatchResult {
    data class Success(val candidate: BlindWideFieldMatcher.BlindCandidate) : BlindMatchResult
    data class Failure(val reason: WideFieldSolveFailure) : BlindMatchResult
}

internal enum class FovBucket(val maxSideDeg: Double, val neighbourCount: Int) {
    WF_A(50.0, 12),
    WF_B(32.0, 10),
    WF_C(22.0, 8);

    companion object {
        fun ofDiagonal(diagonalDeg: Double): FovBucket = when {
            diagonalDeg >= 70.0 -> WF_A
            diagonalDeg >= 45.0 -> WF_B
            else -> WF_C
        }
    }
}

private object RustWideFieldCatalogCache {
    @Volatile
    private var preparedFingerprint: String? = null

    @Synchronized
    fun prepare(catalog: PhoneBrightStarCatalog) {
        val fingerprint = catalog.geometryFingerprint
        if (preparedFingerprint == fingerprint) return
        val stars = JSONArray().also { array ->
            catalog.stars.forEach { star ->
                array.put(
                    JSONObject()
                        .put("raDeg", star.raDeg)
                        .put("decDeg", star.decDeg)
                        .put("magnitude", star.magnitude)
                )
            }
        }
        val prepared = callObservatoryDomain(
            "wideField.prepareCatalog",
            JSONObject()
                .put("fingerprint", fingerprint)
                .put("stars", stars)
        ) as? Boolean
        check(prepared == true) { "Rust wide-field catalog preparation failed" }
        preparedFingerprint = fingerprint
    }
}

private class RustWideFieldCancellation private constructor(
    val token: Long,
    private val done: AtomicBoolean,
    private val failure: AtomicReference<Throwable?>,
    private val watcher: Thread
) : AutoCloseable {
    override fun close() {
        done.set(true)
        watcher.join()
        callObservatoryDomain(
            "wideField.clearCancel",
            JSONObject().put("cancelToken", token)
        )
        failure.get()?.let { throw it }
    }

    companion object {
        private val nextToken = AtomicLong(1L)

        fun start(continueSearch: () -> Boolean): RustWideFieldCancellation {
            val token = nextToken.getAndIncrement()
            callObservatoryDomain(
                "wideField.clearCancel",
                JSONObject().put("cancelToken", token)
            )
            val done = AtomicBoolean(false)
            val failure = AtomicReference<Throwable?>()
            val watcher = thread(
                start = true,
                isDaemon = true,
                name = "wide-field-cancel-watch"
            ) {
                try {
                    while (!done.get()) {
                        val shouldContinue = try {
                            continueSearch()
                        } catch (cancelled: CancellationException) {
                            failure.compareAndSet(null, cancelled)
                            false
                        }
                        if (!shouldContinue) {
                            callObservatoryDomain(
                                "wideField.cancel",
                                JSONObject().put("cancelToken", token)
                            )
                            return@thread
                        }
                        Thread.sleep(20L)
                    }
                } catch (failureValue: Throwable) {
                    failure.set(failureValue)
                    callObservatoryDomain(
                        "wideField.cancel",
                        JSONObject().put("cancelToken", token)
                    )
                }
            }
            return RustWideFieldCancellation(token, done, failure, watcher)
        }
    }
}
