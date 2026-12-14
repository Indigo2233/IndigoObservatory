package com.indigo.mobileobservatory.pointing

import com.indigo.mobileobservatory.astro.CoordinateTransform
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.astro.TopocentricCoordinates
import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.observatoryBoolean
import com.indigo.mobileobservatory.domain.observatoryDouble
import com.indigo.mobileobservatory.domain.observatoryInt
import com.indigo.mobileobservatory.domain.observatoryObject
import java.time.Instant
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.tan
import org.json.JSONArray
import org.json.JSONObject

internal data class ImuAssistedSolveResult(
    val success: Boolean,
    val message: String,
    val center: TopocentricCoordinates? = null,
    val matchedStars: Int = 0,
    val residualDeg: Double? = null,
    /** 2D rotation in the IMU-prior tangent basis; not a J2000 position angle. */
    val rotationDeg: Double? = null,
    val imageUpDirection: Direction3? = null
)

/**
 * Local wide-field solver for the normal phone camera path.
 *
 * It starts from the rotation-vector prior and matches triangles from detected image stars to
 * bright catalog stars projected around that prior. The solver deliberately refuses candidates
 * outside [maximumPriorErrorDeg]; full-sky lost-in-space solving belongs to the later tetra3
 * index path.
 */
internal object ImuAssistedWideFieldSolver {
    private const val DETECTED_LIMIT = 12
    private const val CATALOG_LIMIT = 48
    private const val MAXIMUM_PRIOR_ERROR_DEG = 18.0

    fun solve(
        extraction: StarExtractionResult,
        frameWidth: Int,
        frameHeight: Int,
        fovWidthDeg: Double,
        fovHeightDeg: Double,
        imuDirection: Direction3,
        instant: Instant,
        site: ObserverSite,
        catalog: PhoneBrightStarCatalog
    ): ImuAssistedSolveResult {
        val imageStars = extraction.stars.sortedByDescending { it.snr }.take(DETECTED_LIMIT)
        if (imageStars.size < 4) return ImuAssistedSolveResult(false, "Need at least 4 detected stars")
        val prior = imuDirection.toAltAz().let { TopocentricCoordinates(it.first, it.second) }
        val radius = diagonalFovDeg(fovWidthDeg, fovHeightDeg) / 2.0 + MAXIMUM_PRIOR_ERROR_DEG
        val basis = TangentBasis.of(imuDirection)
        val catalogStars = catalog.around(prior, radius, instant, site, maximumMagnitude = 5.5)
            .map { star ->
                val h = CoordinateTransform.j2000ToTopocentric(
                    com.indigo.mobileobservatory.astro.EquatorialCoordinates(star.raDeg, star.decDeg),
                    instant, site, refraction = null
                )
                CatalogPoint(star, basis.project(Direction3.fromAltAz(h.altitudeDeg, h.azimuthDeg)))
            }
            .filter { hypot(it.point.x, it.point.y) <= tan(Math.toRadians(radius)) }
            .sortedBy { it.star.magnitude }
            .take(CATALOG_LIMIT)
        if (catalogStars.size < 4) return ImuAssistedSolveResult(false, "Too few catalog stars near IMU prior")

        val imagePoints = imageStars.map { star ->
            Point2(
                (1.0 - (star.x + 0.5) / frameWidth * 2.0) * tan(Math.toRadians(fovWidthDeg / 2.0)),
                (1.0 - (star.y + 0.5) / frameHeight * 2.0) * tan(Math.toRadians(fovHeightDeg / 2.0))
            )
        }
        val requestJson = JSONObject()
            .put("imagePoints", JSONArray().also { points ->
                imagePoints.forEach { points.put(it.toJson()) }
            })
            .put("catalogPoints", JSONArray().also { points ->
                catalogStars.forEach { points.put(it.point.toJson()) }
            })
            .put("priorDirection", imuDirection.toJson())
        val result = requireNotNull(
            callObservatoryDomain(
                "wideField.solveImu",
                requestJson
            ).observatoryObject()
        )
        if (result.opt("success").observatoryBoolean() != true) {
            val matched = result.opt("matchedStars").observatoryInt() ?: 0
            val residual = result.opt("residualDeg").observatoryDouble()
            return if (residual == null) {
                ImuAssistedSolveResult(false, "No catalog triangle matched IMU prior")
            } else {
                ImuAssistedSolveResult(
                    success = false,
                    message = "Candidate rejected: $matched matches, %.2f° residual".format(residual),
                    matchedStars = matched,
                    residualDeg = residual
                )
            }
        }
        val imageUp = result.getJSONObject("imageUpDirection").toDirection3()
        val matched = result.getInt("matchedStars")
        return ImuAssistedSolveResult(
            success = true,
            message = "Matched $matched stars from IMU prior",
            center = TopocentricCoordinates(
                result.getDouble("centerAltitudeDeg"),
                result.getDouble("centerAzimuthDeg")
            ),
            matchedStars = matched,
            residualDeg = result.getDouble("residualDeg"),
            rotationDeg = result.getDouble("rotationDeg"),
            imageUpDirection = imageUp
        )
    }

    private fun diagonalFovDeg(width: Double, height: Double): Double =
        Math.toDegrees(2.0 * atan2(hypot(tan(Math.toRadians(width / 2.0)), tan(Math.toRadians(height / 2.0))), 1.0))

    private data class CatalogPoint(val star: PhoneCatalogStar, val point: Point2)
    private data class Point2(val x: Double, val y: Double) {
        fun toJson(): JSONObject = JSONObject().put("x", x).put("y", y)
    }
    private data class TangentBasis(val center: Direction3, val xAxis: Direction3, val yAxis: Direction3) {
        fun project(direction: Direction3): Point2 {
            val denominator = dot(direction, center)
            return Point2(dot(direction, xAxis) / denominator, dot(direction, yAxis) / denominator)
        }
        fun unproject(x: Double, y: Double): Direction3 = Direction3(
            center.east + xAxis.east * x + yAxis.east * y,
            center.north + xAxis.north * x + yAxis.north * y,
            center.up + xAxis.up * x + yAxis.up * y
        ).unit()
        companion object {
            fun of(center: Direction3): TangentBasis {
                val reference = if (abs(center.up) < 0.9) Direction3(0.0, 0.0, 1.0) else Direction3(0.0, 1.0, 0.0)
                val xAxis = cross(reference, center).unit()
                return TangentBasis(center.unit(), xAxis, cross(center, xAxis).unit())
            }
            private fun cross(a: Direction3, b: Direction3) = Direction3(
                a.north * b.up - a.up * b.north,
                a.up * b.east - a.east * b.up,
                a.east * b.north - a.north * b.east
            )
        }
    }

    private fun dot(a: Direction3, b: Direction3): Double = a.east * b.east + a.north * b.north + a.up * b.up
    private fun cross(a: Direction3, b: Direction3) = Direction3(
        a.north * b.up - a.up * b.north, a.up * b.east - a.east * b.up, a.east * b.north - a.north * b.east
    )

    private fun Direction3.toJson(): JSONObject = JSONObject()
        .put("east", east)
        .put("north", north)
        .put("up", up)

    private fun JSONObject.toDirection3(): Direction3 = Direction3(
        east = getDouble("east"),
        north = getDouble("north"),
        up = getDouble("up")
    )
}
