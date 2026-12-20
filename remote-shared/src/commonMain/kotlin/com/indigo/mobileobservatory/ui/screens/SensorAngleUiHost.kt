package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.indigo.mobileobservatory.astro.SensorAngleComputation
import com.indigo.mobileobservatory.astro.SensorAngleConfiguration
import com.indigo.mobileobservatory.astro.SensorAngleRequest
import com.indigo.mobileobservatory.astro.StarMapHostFovClient
import com.indigo.mobileobservatory.astro.computeStarMapSensorAngle
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import kotlinx.coroutines.launch

data class SensorAngleUiInput(
    val skyPositionAngleText: String,
    val configuration: SensorAngleConfiguration,
    val mechanicalAngleDeg: Double?,
    val solvedSkyPositionAngleDeg: Double?
)

data class SensorAngleUiResult(
    val computation: SensorAngleComputation? = null,
    val pending: Boolean = false,
    val unavailable: Boolean = false
)

/** Authority and connection fields whose change invalidates all sensor-angle results. */
internal data class SensorAngleAuthorityKey(
    val host: String?,
    val phase: String,
    val role: String,
    val controlRole: String,
    val canControl: Boolean,
    val isController: Boolean,
    val heldByOther: Boolean,
    val mountSession: Long?,
    val controlEpoch: Long
)

internal fun sensorAngleAuthorityKey(state: ObservatorySessionUi): SensorAngleAuthorityKey =
    SensorAngleAuthorityKey(
        host = state.baseUrl,
        phase = state.phase.name,
        role = state.role.name,
        controlRole = state.control.role.name,
        canControl = state.canControl,
        isController = state.control.isController,
        heldByOther = state.control.heldByOther,
        mountSession = state.mount.sessionId,
        controlEpoch = state.mount.controlEpoch
    )

/** Builds angle inputs without dropping rotator connection transitions from structural equality. */
fun sensorAngleUiInput(
    hasSelectedTarget: Boolean,
    skyPositionAngleText: String,
    configuration: SensorAngleConfiguration,
    rotatorConnected: Boolean,
    rotatorAngleDegrees: Double,
    solvedSkyPositionAngleDeg: Double?
): SensorAngleUiInput? =
    if (!hasSelectedTarget) null else SensorAngleUiInput(
        skyPositionAngleText = skyPositionAngleText,
        configuration = configuration,
        mechanicalAngleDeg = if (rotatorConnected) rotatorAngleDegrees else null,
        solvedSkyPositionAngleDeg = solvedSkyPositionAngleDeg
    )

private data class SensorAngleEvaluation(
    val request: SensorAngleRequest.Evaluate,
    val computation: SensorAngleComputation?
)

fun formatSensorAngleText(value: Double): String {
    if (!value.isFinite()) return ""
    return formatDecimal(value, 1).removeSuffix(".0")
}

/**
 * Executes rotator angle mapping and error evaluation through the Host Rust
 * channel. The remembered key clears previous results immediately when the
 * connection, control authority or session changes.
 */
@Composable
fun rememberSensorAngleUiResult(
    hostClient: StarMapHostFovClient?,
    sessionKey: Any?,
    input: SensorAngleUiInput?
): SensorAngleUiResult {
    val request: SensorAngleRequest.Evaluate? = remember(input) {
        val source = input ?: return@remember null
        val sky = source.skyPositionAngleText.toDoubleOrNull()?.takeIf(Double::isFinite)
            ?: return@remember null
        val offset = source.configuration.offsetDeg.takeIf(Double::isFinite)
            ?: return@remember null
        val mechanical = source.mechanicalAngleDeg?.takeIf(Double::isFinite)
        val solved = source.solvedSkyPositionAngleDeg?.takeIf(Double::isFinite)
        SensorAngleRequest.Evaluate(
            skyPositionAngleDeg = sky,
            offsetDeg = offset,
            reversed = source.configuration.reversed,
            mechanicalAngleDeg = mechanical,
            solvedSkyPositionAngleDeg = solved
        )
    }
    var evaluation: SensorAngleEvaluation? by remember(hostClient, sessionKey) {
        mutableStateOf<SensorAngleEvaluation?>(null)
    }
    LaunchedEffect(hostClient, sessionKey, request) {
        evaluation = null
        if (request == null) return@LaunchedEffect
        val result = hostClient.computeStarMapSensorAngle(request)
        evaluation = SensorAngleEvaluation(request, result)
    }
    val settled: SensorAngleEvaluation? = evaluation
    if (request == null) return SensorAngleUiResult()
    if (settled == null || settled.request != request) return SensorAngleUiResult(pending = true)
    val computed: SensorAngleComputation = settled.computation
        ?: return SensorAngleUiResult(unavailable = true)
    return SensorAngleUiResult(computation = computed)
}

/**
 * Adjusts the editable sky angle by a step through Rust and ignores responses
 * for superseded text, clicks or sessions.
 */
@Composable
fun rememberSensorAngleAdjuster(
    hostClient: StarMapHostFovClient?,
    sessionKey: Any?,
    currentText: String,
    onTextChange: (String) -> Unit
): (Double) -> Unit {
    val scope = rememberCoroutineScope()
    val sessionGuard = remember(hostClient, sessionKey) { Any() }
    val sequence = remember(hostClient, sessionKey) { intArrayOf(0) }
    val latestClient = rememberUpdatedState(hostClient)
    val latestGuard = rememberUpdatedState(sessionGuard)
    val latestText = rememberUpdatedState(currentText)
    val latestOnTextChange = rememberUpdatedState(onTextChange)
    val adjuster: (Double) -> Unit = remember(scope, sessionGuard) {
        { delta: Double ->
            val sourceText = latestText.value
            val sky = sourceText.toDoubleOrNull()?.takeIf(Double::isFinite)
            val safeDelta = delta.takeIf(Double::isFinite)
            if (sky != null && safeDelta != null) {
                val capturedClient = latestClient.value
                val capturedGuard = sessionGuard
                val revision = sequence[0] + 1
                sequence[0] = revision
                scope.launch {
                    val result = capturedClient.computeStarMapSensorAngle(
                        SensorAngleRequest.Adjust(sky, safeDelta)
                    )
                    val normalized = result?.normalizedSkyPositionAngleDeg
                    if (normalized != null &&
                        revision == sequence[0] &&
                        latestGuard.value === capturedGuard &&
                        latestText.value == sourceText
                    ) {
                        latestOnTextChange.value(formatSensorAngleText(normalized))
                    }
                }
            }
        }
    }
    return adjuster
}
