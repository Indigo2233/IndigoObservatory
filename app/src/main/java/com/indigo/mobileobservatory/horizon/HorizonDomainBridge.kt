package com.indigo.mobileobservatory.horizon

import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.callObservatoryDomainHorizonRidge
import com.indigo.mobileobservatory.domain.observatoryDouble
import com.indigo.mobileobservatory.domain.observatoryLong
import com.indigo.mobileobservatory.domain.observatoryObject
import com.indigo.mobileobservatory.domain.observatoryString
import org.json.JSONArray
import org.json.JSONObject

/**
 * Rust-backed domain bridge for AR horizon profile scanning, `.hrz` parsing/export,
 * circular interpolation, IMU attitude math, loop-closure calibration, and
 * site-obstruction target visibility/ranking.
 */
object HorizonDomainBridge {

    fun parseHrz(text: String): ParsedHrzResult {
        val value = requireObject(
            callObservatoryDomain("horizon.parseHrz", JSONObject().put("text", text)),
            "horizon.parseHrz"
        )
        return ParsedHrzResult(
            points = parsePoints(value.getJSONArray("points")),
            nameHint = value.opt("nameHint").observatoryString(),
            warnings = parseStrings(value.optJSONArray("warnings")),
            northCalibrated = value.opt("northCalibrated") as? Boolean
        )
    }

    fun formatHrz(profile: HorizonProfile): String {
        val input = JSONObject()
            .put("name", profile.name)
            .put("points", pointsToJson(profile.points))
            .put("source", profile.source.wireValue)
            .put("northCalibrated", profile.northCalibrated)
        profile.latitudeDeg?.takeIf(Double::isFinite)?.let { input.put("latitudeDeg", it) }
        profile.longitudeDeg?.takeIf(Double::isFinite)?.let { input.put("longitudeDeg", it) }
        val value = requireObject(callObservatoryDomain("horizon.formatHrz", input), "horizon.formatHrz")
        return value.getString("text")
    }

    fun sampleProfile(points: List<HorizonPoint>, azimuthsDeg: List<Double>): List<HorizonPoint> {
        if (azimuthsDeg.isEmpty()) return emptyList()
        val azArray = JSONArray().also { array -> azimuthsDeg.forEach { array.put(it) } }
        val input = JSONObject()
            .put("points", pointsToJson(points))
            .put("azimuthsDeg", azArray)
        val value = requireObject(
            callObservatoryDomain("horizon.sampleProfile", input),
            "horizon.sampleProfile"
        )
        return parsePoints(value.getJSONArray("samples"))
    }

    fun sampleUniform(points: List<HorizonPoint>, stepDeg: Double = 2.0): List<HorizonPoint> {
        val input = JSONObject()
            .put("points", pointsToJson(points))
            .put("stepDeg", stepDeg)
        val value = requireObject(
            callObservatoryDomain("horizon.sampleProfile", input),
            "horizon.sampleProfile"
        )
        return parsePoints(value.getJSONArray("samples"))
    }

    fun horizonAltitudeAt(points: List<HorizonPoint>, azimuthDeg: Double): Double =
        sampleProfile(points, listOf(azimuthDeg)).first().altitudeDeg

    fun summarizeProfile(points: List<HorizonPoint>): HorizonSummary {
        val value = requireObject(
            callObservatoryDomain(
                "horizon.summarizeProfile",
                JSONObject().put("points", pointsToJson(points))
            ),
            "horizon.summarizeProfile"
        )
        return parseSummary(value)
    }

    fun imuAttitude(
        qx: Double,
        qy: Double,
        qz: Double,
        qw: Double,
        displayRotationDeg: Int
    ): HorizonImuAttitude {
        val input = JSONObject()
            .put("qx", qx)
            .put("qy", qy)
            .put("qz", qz)
            .put("qw", qw)
            .put("displayRotationDeg", displayRotationDeg)
        val value = requireObject(
            callObservatoryDomain("horizon.imuAttitude", input),
            "horizon.imuAttitude"
        )
        return HorizonImuAttitude(
            rawYawDeg = value.getDouble("rawYawDeg"),
            pitchDeg = value.getDouble("pitchDeg"),
            rollDeg = value.getDouble("rollDeg")
        )
    }

    fun extractHorizonRidge(
        luma: ByteArray,
        blueChroma: ByteArray?,
        width: Int,
        height: Int,
        pitchDeg: Double,
        rollDeg: Double,
        relativeAzimuthDeg: Double,
        hfovDeg: Double,
        vfovDeg: Double
    ): HorizonRidgeFrame {
        val value = callObservatoryDomainHorizonRidge(
            luma = luma,
            blueChroma = blueChroma,
            width = width,
            height = height,
            pitchDeg = pitchDeg,
            rollDeg = rollDeg,
            relativeAzimuthDeg = relativeAzimuthDeg,
            hfovDeg = hfovDeg,
            vfovDeg = vfovDeg
        )
        val ridgeArray = value.getJSONArray("ridgeNormalized")
        val ridge = List(ridgeArray.length()) { index ->
            val point = ridgeArray.getJSONObject(index)
            NormalizedRidgePoint(
                x = point.getDouble("x").toFloat(),
                y = point.getDouble("y").toFloat()
            )
        }
        val samplesArray = value.getJSONArray("samples")
        val samples = List(samplesArray.length()) { index ->
            val sample = samplesArray.getJSONObject(index)
            HorizonScanSample(
                relativeAzimuthDeg = sample.getDouble("relativeAzimuthDeg"),
                altitudeDeg = sample.getDouble("altitudeDeg"),
                confidence = sample.getDouble("confidence"),
                manual = sample.optBoolean("manual", false)
            )
        }
        return HorizonRidgeFrame(
            ridgeNormalized = ridge,
            samples = samples,
            centerAltitudeDeg = value.getDouble("centerAltitudeDeg"),
            contrastQuality = value.getDouble("contrastQuality"),
            lowLight = value.getBoolean("lowLight"),
            signature = parseDoubleArray(value.getJSONArray("signature")),
            ridgeSignature = parseDoubleArray(value.getJSONArray("ridgeSignature"))
        )
    }

    fun matchLoopClosure(
        startSignature: DoubleArray,
        startRidgeSignature: DoubleArray,
        currentSignature: DoubleArray,
        currentRidgeSignature: DoubleArray,
        accumulatedYawDeg: Double,
        hfovDeg: Double
    ): LoopClosureMatch {
        val input = JSONObject()
            .put("startSignature", doublesToJson(startSignature))
            .put("startRidgeSignature", doublesToJson(startRidgeSignature))
            .put("currentSignature", doublesToJson(currentSignature))
            .put("currentRidgeSignature", doublesToJson(currentRidgeSignature))
            .put("accumulatedYawDeg", accumulatedYawDeg)
            .put("hfovDeg", hfovDeg)
        val value = requireObject(
            callObservatoryDomain("horizon.matchLoopClosure", input),
            "horizon.matchLoopClosure"
        )
        return LoopClosureMatch(
            matched = value.getBoolean("matched"),
            correlation = value.getDouble("correlation"),
            shiftDeg = value.getDouble("shiftDeg"),
            measuredLoopDeg = value.getDouble("measuredLoopDeg"),
            scaleFactor = value.getDouble("scaleFactor")
        )
    }

    fun finalizeScan(
        samples: List<HorizonScanSample>,
        measuredLoopDeg: Double?,
        northOffsetDeg: Double,
        binStepDeg: Double = 2.0,
        smoothWindowBins: Int = 3
    ): HorizonScanFinalizeResult {
        val sampleArray = JSONArray().also { array ->
            samples.forEach { sample ->
                array.put(
                    JSONObject()
                        .put("relativeAzimuthDeg", sample.relativeAzimuthDeg)
                        .put("altitudeDeg", sample.altitudeDeg)
                        .put("confidence", sample.confidence)
                        .put("manual", sample.manual)
                )
            }
        }
        val input = JSONObject()
            .put("samples", sampleArray)
            .put("northOffsetDeg", northOffsetDeg)
            .put("binStepDeg", binStepDeg)
            .put("smoothWindowBins", smoothWindowBins)
        measuredLoopDeg?.takeIf(Double::isFinite)?.let { input.put("measuredLoopDeg", it) }
        val value = requireObject(
            callObservatoryDomain("horizon.finalizeScan", input),
            "horizon.finalizeScan"
        )
        return HorizonScanFinalizeResult(
            points = parsePoints(value.getJSONArray("points")),
            coverageFraction = value.getDouble("coverageFraction"),
            scaleFactor = value.getDouble("scaleFactor"),
            loopDriftDeg = value.getDouble("loopDriftDeg"),
            summary = parseSummary(value.getJSONObject("summary"))
        )
    }

    fun calibrateNorth(
        points: List<HorizonPoint>,
        anchorCurrentAzimuthDeg: Double,
        anchorTrueAzimuthDeg: Double
    ): HorizonNorthCalibrationResult {
        val input = JSONObject()
            .put("points", pointsToJson(points))
            .put("anchorCurrentAzimuthDeg", anchorCurrentAzimuthDeg)
            .put("anchorTrueAzimuthDeg", anchorTrueAzimuthDeg)
        val value = requireObject(
            callObservatoryDomain("horizon.calibrateNorth", input),
            "horizon.calibrateNorth"
        )
        return HorizonNorthCalibrationResult(
            deltaDeg = value.getDouble("deltaDeg"),
            points = parsePoints(value.getJSONArray("points"))
        )
    }

    fun targetVisibility(
        raDeg: Double,
        decDeg: Double,
        site: ObserverSite,
        startEpochMillis: Long,
        points: List<HorizonPoint>,
        durationMinutes: Long = 720L,
        stepMinutes: Long = 5L,
        minAltitudeDeg: Double = 15.0,
        marginDeg: Double = 0.0
    ): TargetHorizonVisibility {
        val input = JSONObject()
            .put("raDeg", raDeg)
            .put("decDeg", decDeg)
            .put("site", siteToJson(site))
            .put("startEpochMillis", startEpochMillis)
            .put("durationMinutes", durationMinutes)
            .put("stepMinutes", stepMinutes)
            .put("minAltitudeDeg", minAltitudeDeg)
            .put("marginDeg", marginDeg)
            .put("points", pointsToJson(points))
        val value = requireObject(
            callObservatoryDomain("horizon.targetVisibility", input),
            "horizon.targetVisibility"
        )
        val windowsArray = value.optJSONArray("windows") ?: JSONArray()
        val windows = List(windowsArray.length()) { index ->
            val window = windowsArray.getJSONObject(index)
            TargetClearWindow(
                startEpochMillis = window.getLong("startEpochMillis"),
                endEpochMillis = window.getLong("endEpochMillis"),
                durationMinutes = window.getLong("durationMinutes"),
                startAzimuthDeg = window.getDouble("startAzimuthDeg"),
                endAzimuthDeg = window.getDouble("endAzimuthDeg"),
                peakAltitudeDeg = window.getDouble("peakAltitudeDeg")
            )
        }
        return TargetHorizonVisibility(
            currentAltitudeDeg = value.getDouble("currentAltitudeDeg"),
            currentAzimuthDeg = value.getDouble("currentAzimuthDeg"),
            currentHorizonDeg = value.getDouble("currentHorizonDeg"),
            currentClearanceDeg = value.getDouble("currentClearanceDeg"),
            isVisibleNow = value.getBoolean("isVisibleNow"),
            isObstructedNow = value.getBoolean("isObstructedNow"),
            peakAltitudeDeg = value.getDouble("peakAltitudeDeg"),
            peakEpochMillis = value.getLong("peakEpochMillis"),
            peakClearanceDeg = value.getDouble("peakClearanceDeg"),
            totalVisibleMinutes = value.getLong("totalVisibleMinutes"),
            windows = windows
        )
    }

    fun rankTargets(
        site: ObserverSite,
        epochMillis: Long,
        points: List<HorizonPoint>,
        targets: List<Triple<String, Double, Double>>,
        magnitudes: Map<String, Double?> = emptyMap(),
        windowMinutes: Long = 480L,
        stepMinutes: Long = 15L,
        minAltitudeDeg: Double = 15.0,
        marginDeg: Double = 0.0,
        limit: Int = 12,
        includeAll: Boolean = false
    ): List<HorizonRankedTarget> {
        if (targets.isEmpty()) return emptyList()
        val targetsArray = JSONArray().also { array ->
            targets.forEach { (id, raDeg, decDeg) ->
                val entry = JSONObject()
                    .put("id", id)
                    .put("raDeg", raDeg)
                    .put("decDeg", decDeg)
                magnitudes[id]?.takeIf(Double::isFinite)?.let { entry.put("magnitude", it) }
                array.put(entry)
            }
        }
        val input = JSONObject()
            .put("site", siteToJson(site))
            .put("epochMillis", epochMillis)
            .put("windowMinutes", windowMinutes)
            .put("stepMinutes", stepMinutes)
            .put("minAltitudeDeg", minAltitudeDeg)
            .put("marginDeg", marginDeg)
            .put("limit", limit)
            .put("includeAll", includeAll)
            .put("points", pointsToJson(points))
            .put("targets", targetsArray)
        val value = requireObject(
            callObservatoryDomain("horizon.rankTargets", input),
            "horizon.rankTargets"
        )
        val resultsArray = value.optJSONArray("results") ?: JSONArray()
        return List(resultsArray.length()) { index ->
            val row = resultsArray.getJSONObject(index)
            HorizonRankedTarget(
                id = row.getString("id"),
                altitudeDeg = row.getDouble("altitudeDeg"),
                azimuthDeg = row.getDouble("azimuthDeg"),
                horizonAltitudeDeg = row.getDouble("horizonAltitudeDeg"),
                clearanceDeg = row.getDouble("clearanceDeg"),
                isVisibleNow = row.getBoolean("isVisibleNow"),
                isObstructedNow = row.getBoolean("isObstructedNow"),
                nextWindowStartMillis = row.opt("nextWindowStartMillis").observatoryLong(),
                nextWindowEndMillis = row.opt("nextWindowEndMillis").observatoryLong(),
                totalVisibleMinutes = row.getLong("totalVisibleMinutes")
            )
        }
    }

    fun toStarMapJson(points: List<HorizonPoint>): String = pointsToJson(points).toString()

    fun projectTouchSamples(
        normalizedPoints: List<Pair<Double, Double>>,
        pitchDeg: Double,
        rollDeg: Double,
        relativeAzimuthDeg: Double,
        hfovDeg: Double,
        vfovDeg: Double
    ): List<HorizonScanSample> {
        if (normalizedPoints.isEmpty()) return emptyList()
        val pointsArray = JSONArray().also { array ->
            normalizedPoints.forEach { (xNorm, yNorm) ->
                array.put(JSONObject().put("xNorm", xNorm).put("yNorm", yNorm))
            }
        }
        val input = JSONObject()
            .put("points", pointsArray)
            .put("pitchDeg", pitchDeg)
            .put("rollDeg", rollDeg)
            .put("relativeAzimuthDeg", relativeAzimuthDeg)
            .put("hfovDeg", hfovDeg)
            .put("vfovDeg", vfovDeg)
        val value = requireObject(
            callObservatoryDomain("horizon.projectTouchSamples", input),
            "horizon.projectTouchSamples"
        )
        val array = value.optJSONArray("samples") ?: JSONArray()
        return List(array.length()) { index ->
            val obj = array.getJSONObject(index)
            HorizonScanSample(
                relativeAzimuthDeg = obj.getDouble("relativeAzimuthDeg"),
                altitudeDeg = obj.getDouble("altitudeDeg"),
                confidence = obj.getDouble("confidence"),
                manual = obj.optBoolean("manual", true)
            )
        }
    }

    fun applyEditSegment(
        points: List<HorizonPoint>,
        azStartDeg: Double,
        altStartDeg: Double,
        azEndDeg: Double,
        altEndDeg: Double
    ): List<HorizonPoint> {
        if (points.isEmpty()) return points
        val input = JSONObject()
            .put("points", pointsToJson(points))
            .put("azStartDeg", azStartDeg)
            .put("altStartDeg", altStartDeg)
            .put("azEndDeg", azEndDeg)
            .put("altEndDeg", altEndDeg)
        val value = requireObject(
            callObservatoryDomain("horizon.applyEditSegment", input),
            "horizon.applyEditSegment"
        )
        return parsePoints(value.getJSONArray("points"))
    }

    private fun requireObject(value: Any?, operation: String): JSONObject =
        value.observatoryObject()
            ?: throw IllegalStateException("Observatory domain $operation returned no object")

    private fun pointsToJson(points: List<HorizonPoint>): JSONArray = JSONArray().also { array ->
        points.forEach { point ->
            require(point.azimuthDeg.isFinite() && point.altitudeDeg.isFinite()) {
                "Horizon point must contain finite coordinates"
            }
            array.put(
                JSONObject()
                    .put("azimuthDeg", point.azimuthDeg)
                    .put("altitudeDeg", point.altitudeDeg)
            )
        }
    }

    private fun parsePoints(array: JSONArray): List<HorizonPoint> = List(array.length()) { index ->
        val obj = array.getJSONObject(index)
        HorizonPoint(
            azimuthDeg = requireNotNull(obj.opt("azimuthDeg").observatoryDouble()),
            altitudeDeg = requireNotNull(obj.opt("altitudeDeg").observatoryDouble())
        )
    }

    private fun parseSummary(value: JSONObject): HorizonSummary {
        val quadrants = value.getJSONObject("quadrants")
        return HorizonSummary(
            minAltitudeDeg = value.getDouble("minAltitudeDeg"),
            maxAltitudeDeg = value.getDouble("maxAltitudeDeg"),
            meanAltitudeDeg = value.getDouble("meanAltitudeDeg"),
            skyClearFraction = value.getDouble("skyClearFraction"),
            maxObstructionAzimuthDeg = value.getDouble("maxObstructionAzimuthDeg"),
            quadrants = HorizonQuadrantMeans(
                northDeg = quadrants.getDouble("northDeg"),
                eastDeg = quadrants.getDouble("eastDeg"),
                southDeg = quadrants.getDouble("southDeg"),
                westDeg = quadrants.getDouble("westDeg")
            )
        )
    }

    private fun parseStrings(array: JSONArray?): List<String> =
        if (array == null) emptyList() else List(array.length()) { array.getString(it) }

    private fun parseDoubleArray(array: JSONArray): DoubleArray =
        DoubleArray(array.length()) { array.getDouble(it) }

    private fun doublesToJson(values: DoubleArray): JSONArray = JSONArray().also { array ->
        values.forEach { array.put(it) }
    }

    private fun siteToJson(site: ObserverSite): JSONObject = JSONObject()
        .put("latitudeDeg", site.latitudeDeg)
        .put("longitudeDeg", site.longitudeDeg)
        .put("elevationMeters", site.elevationMeters)
}
