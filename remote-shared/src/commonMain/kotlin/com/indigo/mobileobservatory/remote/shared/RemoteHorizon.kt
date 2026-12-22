package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.horizon.HorizonPoint
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tool_horizon_profile
import com.indigo.mobileobservatory.remote.shared.resources.remote_horizon_host
import com.indigo.mobileobservatory.remote.shared.resources.remote_horizon_unavailable
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import com.indigo.mobileobservatory.ui.screens.HorizonPanoramaChart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import org.jetbrains.compose.resources.stringResource

internal data class RemoteHorizon(val samples: List<HorizonPoint>, val pointsJson: String)

internal fun parseRemoteHorizon(body: String, revision: String): RemoteHorizon? {
    val data = remoteJson.parseToJsonElement(body) as? JsonObject ?: return null
    if (data.str("revision") != revision) return null
    val points = data.arr("points")?.takeIf { it.size == 180 } ?: return null
    val samples = points.map { item ->
        val point = item as? JsonObject ?: return null
        val az = point.dbl("azimuthDeg")?.takeIf { it >= 0.0 && it < 360.0 } ?: return null
        val alt = point.dbl("altitudeDeg")?.takeIf { it in -15.0..89.0 } ?: return null
        HorizonPoint(az, alt)
    }
    return RemoteHorizon(samples, points.toString())
}

internal val RemoteUiState.activeHorizonRevision: String?
    get() = snapshot?.horizonRevision?.takeIf { canControl }

// The caller is scoped to one connection and grant. Keying the state itself
// clears the old silhouette immediately when the Host changes profiles.
@Composable
internal fun rememberRemoteHorizon(controller: RemoteWorkspaceController): RemoteHorizon? {
    val revision by controller.state.collectRemote { it.activeHorizonRevision }
    val expected = revision ?: return null
    return key(controller, expected) {
        produceState<RemoteHorizon?>(null) {
            val grant = controller.authorizeEquipmentCommand() ?: return@produceState
            val api = grant.connection as? RemoteApi ?: return@produceState
            fun current() = controller.isEquipmentCommandAuthorized(grant) &&
                controller.state.value.activeHorizonRevision == expected
            repeat(3) { attempt ->
                if (attempt > 0) delay(attempt * 1000L)
                if (!current()) return@produceState
                try {
                    val response = api.readHorizon(grant.credential)
                    if (current()) value = parseRemoteHorizon(response, expected)
                    return@produceState
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // A transient connection loss must not resurrect the previous overlay.
                }
            }
        }.value
    }
}

@Composable
internal fun RemoteHorizonPage(controller: RemoteWorkspaceController, onBack: () -> Unit) {
    val profile = rememberRemoteHorizon(controller)
    Column(Modifier.fillMaxSize()) {
        ObservatorySubpageHeader(
            title = stringResource(Res.string.observatory_tool_horizon_profile),
            onBack = onBack
        )
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            if (profile != null) {
                HorizonPanoramaChart(
                    points = profile.samples,
                    modifier = Modifier.fillMaxWidth().height(180.dp).testTag("remote-horizon-chart")
                )
            }
            Text(
                stringResource(if (profile == null) Res.string.remote_horizon_unavailable else Res.string.remote_horizon_host),
                modifier = Modifier.padding(vertical = 12.dp)
            )
        }
    }
}
