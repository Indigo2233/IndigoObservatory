package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.polar.PolarAlignmentCalculator
import com.indigo.mobileobservatory.polar.PolarSolvePoint
import com.indigo.mobileobservatory.polar.PolarErrorDetermination
import com.indigo.mobileobservatory.polar.PolarAlignmentResult
import java.time.Instant
import org.json.JSONObject

/** Main-thread Host session. The client references captures, never supplies solved coordinates or times. */
internal class RemotePolarSamples {
    private var owner: Long? = null
    private val samples = linkedMapOf<Long, PolarSolvePoint>()

    internal data class Adjustment(
        val reference: Long, val solution: PolarErrorDetermination,
        var current: PolarAlignmentResult = solution.initial
    ) {
        fun reading() = JSONObject()
            .put("reference", reference)
            .put("axisAzimuthDeg", current.axisAzimuthDeg)
            .put("axisAltitudeDeg", current.axisAltitudeDeg)
            .put("azimuthErrorDeg", current.azimuthErrorDeg)
            .put("altitudeErrorDeg", current.altitudeErrorDeg)
            .put("totalErrorDeg", current.totalErrorDeg)
            .put("spreadLarge", solution.declinationSpreadLarge)
            .put("errorLarge", solution.initialErrorLarge || solution.initialErrorHuge)
    }
    private var adjustment: Adjustment? = null

    fun resume(epoch: Long, reference: Int): Adjustment = requireNotNull(
        adjustment?.takeIf { owner == epoch && it.reference == reference.toLong() }
    ) { "Polar reference expired. Measure again." }

    fun retain(epoch: Long, id: Long, solution: PolarErrorDetermination): Adjustment {
        if (owner != epoch) clear()
        owner = epoch
        return Adjustment(id, solution).also { adjustment = it }
    }

    fun clear() {
        adjustment = null
        owner = null
        samples.clear()
    }

    fun release(epoch: Long) {
        if (owner == epoch) clear()
    }

    fun record(epoch: Long, id: Long, ra: Double?, dec: Double?, capturedAt: Long) {
        if (ra == null || dec == null || !ra.isFinite() || !dec.isFinite() || capturedAt <= 0) return
        if (owner != epoch) clear()
        owner = epoch
        adjustment = null
        samples[id] = PolarSolvePoint(ra, dec, Instant.ofEpochMilli(capturedAt))
        while (samples.size > 12) samples.remove(samples.keys.first())
    }

    fun calculate(epoch: Long, request: RemoteCommand.CalculatePolarAxis): JSONObject {
        require(epoch == owner) { "Control changed. Take new polar samples." }
        val points = listOf(request.first, request.second, request.third).map {
            requireNotNull(samples[it.toLong()]) { "Polar sample expired. Capture again." }
        }
        require(points.zipWithNext().all { (a, b) -> a.solvedAt < b.solvedAt }) {
            "Expected three distinct captures in time order"
        }
        val solution = PolarAlignmentCalculator.determine(
            points, ObserverSite(request.latitudeDeg, request.longitudeDeg),
            declinationSpreadArcsec = PolarAlignmentCalculator.declinationSpreadArcsec(points.map { it.decDeg })
        )
        return retain(epoch, request.third.toLong(), solution).reading()
    }
}
