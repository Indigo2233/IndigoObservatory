package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.astro.FovComputation
import com.indigo.mobileobservatory.astro.SensorAngleComputation
import com.indigo.mobileobservatory.astro.SensorAngleRequest
import com.indigo.mobileobservatory.astro.StarMapFovRequest
import com.indigo.mobileobservatory.astro.toHostRpcJson
import kotlinx.coroutines.CancellationException

/**
 * Host-authoritative star-map FOV on the existing control session. Stale
 * results are discarded after disconnect, control loss or credential rotation.
 */
suspend fun RemoteWorkspaceController.computeStarMapFov(
    request: StarMapFovRequest
): FovComputation? {
    val authorization = authorizeEquipmentCommand() ?: return null
    val connection = authorization.connection as? RemoteApi ?: return null
    return try {
        val computed = connection.computeStarMapFov(
            request.toHostRpcJson(),
            authorization.credential
        )
        if (isEquipmentCommandAuthorized(authorization)) computed else null
    } catch (failure: CancellationException) {
        throw failure
    } catch (_: RemoteApiException) {
        null
    } catch (_: Throwable) {
        null
    }
}

/**
 * Rotator angle mapping and calibration use the Host Rust domain through the
 * existing FOV channel. Old hosts deny the operation and callers disable the UI.
 */
suspend fun RemoteWorkspaceController.computeSensorAngle(
    request: SensorAngleRequest
): SensorAngleComputation? {
    val authorization = authorizeEquipmentCommand() ?: return null
    val connection = authorization.connection as? RemoteApi ?: return null
    return try {
        val computed = connection.computeSensorAngle(
            request.toHostRpcJson(),
            authorization.credential
        )
        if (isEquipmentCommandAuthorized(authorization)) computed else null
    } catch (failure: CancellationException) {
        throw failure
    } catch (_: RemoteApiException) {
        null
    } catch (_: Throwable) {
        null
    }
}
