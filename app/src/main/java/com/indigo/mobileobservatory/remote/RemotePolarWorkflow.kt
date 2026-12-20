package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.polar.PolarAlignmentCalculator
import com.indigo.mobileobservatory.polar.PolarSolvePoint
import com.indigo.mobileobservatory.polar.runPolarAlignmentWorkflow
import com.indigo.mobileobservatory.polar.runPolarCorrectionPhase
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Host-only. The browser never supplies a solved position, time, estimate or a motor command
 * during correction. Reuse the phone's measurement order, estimator and two-frame tolerance. */
internal suspend fun RemotePolarSamples.runWorkflow(
    epoch: Long, id: Long, command: RemoteCommand.PolarWorkflow,
    guard: () -> Unit, move: suspend (RemoteCommand.PolarMeasurement) -> Unit,
    capture: suspend (Int) -> PolarSolvePoint,
    publish: (String, RemotePolarSamples.Adjustment?) -> Unit
) {
    suspend fun checkedCapture(index: Int): PolarSolvePoint {
        currentCoroutineContext().ensureActive()
        guard()
        val point = capture(index)
        currentCoroutineContext().ensureActive()
        guard()
        return point
    }

    suspend fun adjust(reference: RemotePolarSamples.Adjustment) {
        var first = true
        runPolarCorrectionPhase(
            reference.solution, command.toleranceArcMin,
            capture = {
                first = false
                checkedCapture(3)
            },
            onEstimate = { result, _ ->
                reference.current = result
                publish("ADJUSTING", reference)
            },
            onUnstable = {
                if (!command.continuous) error("Unstable polar estimate")
                publish("UNSTABLE", reference)
            },
            onWithinTolerance = { publish("ALIGNED", reference) },
            seed = reference.current,
            shouldCapture = { first || command.continuous }
        )
    }

    val settings = command.measure
    if (settings == null) {
        adjust(resume(epoch, command.reference))
        return
    }
    guard()
    clear()
    var adjustment: RemotePolarSamples.Adjustment? = null
    runPolarAlignmentWorkflow(
        moveToPoint = { index ->
            if (index != 0) {
                guard()
                publish("MOVING", null)
                move(settings)
            }
        },
        capturePoint = { checkedCapture(it) },
        determine = { points ->
            PolarAlignmentCalculator.determine(
                points, ObserverSite(settings.latitudeDeg, settings.longitudeDeg),
                declinationSpreadArcsec = PolarAlignmentCalculator.declinationSpreadArcsec(points.map { it.decDeg })
            )
        },
        onDetermined = { solved ->
            adjustment = retain(epoch, id, solved)
            publish("MEASURED", adjustment)
        },
        adjust = { if (command.continuous) adjust(checkNotNull(adjustment)) }
    )
}
