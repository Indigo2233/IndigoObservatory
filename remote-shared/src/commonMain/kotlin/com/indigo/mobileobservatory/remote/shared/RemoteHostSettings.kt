package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.components.ObservatoryMetric
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import com.indigo.mobileobservatory.ui.components.controlSummaryText
import org.jetbrains.compose.resources.stringResource

/** Shared Host status model for the local host settings and every remote client. */
data class RemoteHostSummaryUi(
    val phaseText: String,
    val clients: Int,
    val networkText: String,
    val addresses: List<String> = emptyList(),
    val batteryPercent: Int? = null,
    val externalPower: Boolean = false,
    val thermalStatus: Int = 0,
    val backgroundRestricted: Boolean? = null,
    val storageLow: Boolean? = null
) {
    val showsBackgroundRestrictedWarning: Boolean get() = backgroundRestricted == true
    val showsStorageLowWarning: Boolean get() = storageLow == true
}

@Composable
fun SharedRemoteHostStatusCard(
    summary: RemoteHostSummaryUi,
    modifier: Modifier = Modifier,
    actions: (@Composable () -> Unit)? = null
) {
    ObservatoryCard(
        modifier = modifier,
        title = stringResource(Res.string.observatory_settings_host_state)
    ) {
        ObservatoryItemLine(
            stringResource(Res.string.observatory_settings_host_state),
            summary.phaseText
        )
        ObservatoryItemLine(
            stringResource(Res.string.observatory_settings_clients),
            summary.clients.toString()
        )
        ObservatoryItemLine(
            stringResource(Res.string.observatory_settings_network),
            summary.networkText
        )
        if (summary.addresses.isNotEmpty()) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_settings_address),
                summary.addresses.joinToString(" / ")
            )
        }
        if (actions != null) actions()
    }
}

@Composable
fun SharedRemoteHostPowerCard(
    summary: RemoteHostSummaryUi,
    modifier: Modifier = Modifier
) {
    ObservatoryCard(
        modifier = modifier,
        title = stringResource(Res.string.observatory_settings_power)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryMetric(
                label = stringResource(Res.string.observatory_settings_battery),
                value = summary.batteryPercent?.let { "$it%" } ?: "--",
                modifier = Modifier.weight(1f)
            )
            ObservatoryMetric(
                label = stringResource(Res.string.observatory_settings_external_power),
                value = if (summary.externalPower) {
                    stringResource(Res.string.observatory_equipment_device_connected)
                } else {
                    stringResource(Res.string.observatory_equipment_device_disconnected)
                },
                modifier = Modifier.weight(1f)
            )
            ObservatoryMetric(
                label = stringResource(Res.string.observatory_settings_thermal),
                value = when (summary.thermalStatus) {
                    0, 1 -> stringResource(Res.string.observatory_settings_thermal_normal)
                    2 -> stringResource(Res.string.observatory_settings_thermal_warm)
                    else -> stringResource(Res.string.observatory_settings_thermal_hot)
                },
                modifier = Modifier.weight(1f)
            )
        }
        if (summary.showsBackgroundRestrictedWarning) {
            ObservatoryNotice(
                title = stringResource(Res.string.remote_power_background_restricted_title),
                body = stringResource(Res.string.remote_power_background_restricted_body),
                tone = NoticeTone.WARNING,
                modifier = Modifier.testTag("remote-power-background-restricted")
            )
        }
        if (summary.showsStorageLowWarning) {
            ObservatoryNotice(
                title = stringResource(Res.string.remote_power_storage_low_title),
                body = stringResource(Res.string.remote_power_storage_low_body),
                tone = NoticeTone.ERROR,
                modifier = Modifier.testTag("remote-power-storage-low")
            )
        }
    }
}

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
    val summary = RemoteHostSummaryUi(
        phaseText = if (state.phase == RemoteConnectionPhase.RECONNECTING) {
            stringResource(Res.string.observatory_settings_reconnecting)
        } else {
            stringResource(Res.string.observatory_settings_online)
        },
        clients = snapshot.host.clients,
        networkText = if (snapshot.host.useHotspot) {
            stringResource(Res.string.observatory_settings_hotspot) +
                (snapshot.host.hotspotSsid?.let { " · $it" } ?: "")
        } else {
            stringResource(Res.string.observatory_settings_lan)
        },
        addresses = snapshot.host.addresses,
        batteryPercent = snapshot.power.batteryPercent,
        externalPower = snapshot.power.externalPower,
        thermalStatus = snapshot.power.thermalStatus,
        backgroundRestricted = snapshot.power.backgroundRestricted,
        storageLow = snapshot.power.storageLow
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ObservatorySubpageHeader(
            title = stringResource(Res.string.observatory_settings_host),
            onBack = onBack
        )
        SharedRemoteHostStatusCard(summary, actions = {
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
        })
        SharedRemoteHostPowerCard(summary)
        ObservatoryCard(title = stringResource(Res.string.observatory_settings_control)) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_settings_control),
                session.controlSummaryText()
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

