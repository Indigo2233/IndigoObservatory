package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.components.ObservatoryMetric
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import org.jetbrains.compose.resources.stringResource

@Composable
fun RemoteHostSettingsPanel(
    state: RemoteUiState,
    snapshot: RemoteSnapshot,
    session: com.indigo.mobileobservatory.ui.model.ObservatorySessionUi,
    controller: RemoteWorkspaceController,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val control = session.control
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ObservatorySubpageHeader(
            title = stringResource(Res.string.observatory_settings_host),
            onBack = onBack
        )
        ObservatoryCard(title = stringResource(Res.string.observatory_settings_host_state)) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_settings_host_state),
                if (state.phase == RemoteConnectionPhase.RECONNECTING) {
                    stringResource(Res.string.observatory_settings_reconnecting)
                } else {
                    stringResource(Res.string.observatory_settings_online)
                }
            )
            ObservatoryItemLine(
                stringResource(Res.string.observatory_settings_clients),
                snapshot.host.clients.toString()
            )
            ObservatoryItemLine(
                stringResource(Res.string.observatory_settings_network),
                if (snapshot.host.useHotspot) {
                    stringResource(Res.string.observatory_settings_hotspot) +
                        (snapshot.host.hotspotSsid?.let { " · $it" } ?: "")
                } else {
                    stringResource(Res.string.observatory_settings_lan)
                }
            )
            if (snapshot.host.addresses.isNotEmpty()) {
                ObservatoryItemLine(
                    stringResource(Res.string.observatory_settings_address),
                    snapshot.host.addresses.joinToString(" / ")
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_settings_refresh),
                    onClick = controller::refreshNow,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_settings_reconnect),
                    onClick = controller::reconnect,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        ObservatoryCard(title = stringResource(Res.string.observatory_settings_power)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryMetric(
                    label = stringResource(Res.string.observatory_settings_battery),
                    value = snapshot.power.batteryPercent?.let { "$it%" } ?: "--",
                    modifier = Modifier.weight(1f)
                )
                ObservatoryMetric(
                    label = stringResource(Res.string.observatory_settings_external_power),
                    value = if (snapshot.power.externalPower) {
                        stringResource(Res.string.observatory_equipment_device_connected)
                    } else {
                        stringResource(Res.string.observatory_equipment_device_disconnected)
                    },
                    modifier = Modifier.weight(1f)
                )
                ObservatoryMetric(
                    label = stringResource(Res.string.observatory_settings_thermal),
                    value = when (snapshot.power.thermalStatus) {
                        0, 1 -> stringResource(Res.string.observatory_settings_thermal_normal)
                        2 -> stringResource(Res.string.observatory_settings_thermal_warm)
                        else -> stringResource(Res.string.observatory_settings_thermal_hot)
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        ObservatoryCard(title = stringResource(Res.string.observatory_settings_control)) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_settings_control),
                session.controlSummary
            )
            if (state.role == RemoteWorkspaceRole.CONTROL) {
                when {
                    control.canRelease -> ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_settings_release),
                        onClick = controller::releaseControl,
                        enabled = !state.controlBusy,
                        tone = ObservatoryButtonTone.WARNING,
                        modifier = Modifier.fillMaxWidth()
                    )
                    control.canTakeover -> ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_settings_takeover),
                        onClick = { controller.claimControl(takeover = true) },
                        enabled = !state.controlBusy,
                        tone = ObservatoryButtonTone.WARNING,
                        modifier = Modifier.fillMaxWidth()
                    )
                    control.canClaim -> ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_settings_claim),
                        onClick = { controller.claimControl(takeover = false) },
                        enabled = !state.controlBusy,
                        tone = ObservatoryButtonTone.PRIMARY,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_settings_disconnect),
                onClick = {
                    controller.disconnect()
                    onBack()
                },
                tone = ObservatoryButtonTone.DANGER,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

