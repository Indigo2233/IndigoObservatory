package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.remote.RemoteHostPhase
import com.indigo.mobileobservatory.remote.hostguard.BypassChargingPhase
import com.indigo.mobileobservatory.remote.hostguard.HostBlackoutMode
import com.indigo.mobileobservatory.remote.hostguard.HostPrivilegeTier
import com.indigo.mobileobservatory.remote.hostguard.RemoteHostGuardCoordinator

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RemoteHostGuardSettingsCard(hostPhase: RemoteHostPhase) {
    val context = LocalContext.current
    val coordinator = remember(context) { RemoteHostGuardCoordinator.get(context) }
    val config by coordinator.config.collectAsState()
    val status by coordinator.status.collectAsState()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("remote-host-guard-card"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.remote_host_guard_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = stringResource(R.string.remote_host_guard_untested_notice),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary
            )

            // Current privilege tier + Type-C role + battery current summary
            val tierText = when (status.privilegeTier) {
                HostPrivilegeTier.ROOT -> stringResource(R.string.remote_host_guard_tier_root)
                HostPrivilegeTier.SHIZUKU_SHELL -> stringResource(R.string.remote_host_guard_tier_shizuku)
                HostPrivilegeTier.NONE -> stringResource(R.string.remote_host_guard_tier_none)
            }
            Text(
                text = tierText,
                style = MaterialTheme.typography.labelLarge
            )

            val dataRole = status.typeCPort.dataRole
            val powerRole = status.typeCPort.powerRole
            if (dataRole != null || powerRole != null) {
                Text(
                    text = stringResource(
                        R.string.remote_host_guard_typec_role,
                        dataRole ?: "?",
                        powerRole ?: "?"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            status.batteryCurrentMa?.let { ma ->
                Text(
                    text = stringResource(R.string.remote_host_guard_battery_current, ma),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (status.shizukuRunning && !status.shizukuPermissionGranted) {
                    Button(
                        onClick = { coordinator.requestShizukuAuthorization() },
                        modifier = Modifier.weight(1f).testTag("remote-host-guard-request-shizuku")
                    ) {
                        Text(stringResource(R.string.remote_host_guard_authorize_shizuku))
                    }
                }
                OutlinedButton(
                    onClick = { coordinator.refreshPrivilegeStatus(reprobeRoot = true) },
                    modifier = Modifier.weight(1f).testTag("remote-host-guard-reprobe")
                ) {
                    Text(stringResource(R.string.remote_host_guard_reprobe))
                }
            }

            // 1. Universal anti-freeze + low-latency WifiLock
            GuardToggleRow(
                title = stringResource(R.string.remote_host_guard_antifreeze_title),
                subtitle = stringResource(R.string.remote_host_guard_antifreeze_hint),
                checked = config.antiFreezeAudio,
                testTag = "remote-host-guard-antifreeze",
                onCheckedChange = { enabled ->
                    coordinator.updateConfig { it.copy(antiFreezeAudio = enabled) }
                }
            )

            // 2. Shizuku / Root system whitelist + Phantom Process Killer disable + Root OOM/USB lock
            GuardToggleRow(
                title = stringResource(R.string.remote_host_guard_privileged_title),
                subtitle = stringResource(R.string.remote_host_guard_privileged_hint),
                checked = config.privilegedKeepAlive,
                testTag = "remote-host-guard-privileged",
                onCheckedChange = { enabled ->
                    coordinator.updateConfig { it.copy(privilegedKeepAlive = enabled) }
                }
            )

            // 3. Optional Xiaomi PowerKeeper freeze
            GuardToggleRow(
                title = stringResource(R.string.remote_host_guard_powerkeeper_title),
                subtitle = stringResource(R.string.remote_host_guard_powerkeeper_hint),
                checked = config.disableMiuiPowerKeeper,
                testTag = "remote-host-guard-powerkeeper",
                onCheckedChange = { enabled ->
                    coordinator.updateConfig { it.copy(disableMiuiPowerKeeper = enabled) }
                }
            )

            // 4. Display blackout mode
            Text(
                text = stringResource(R.string.remote_host_guard_blackout_label),
                style = MaterialTheme.typography.labelLarge
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = config.blackoutMode == HostBlackoutMode.ALLOW_SYSTEM_SLEEP,
                    onClick = {
                        coordinator.updateConfig { it.copy(blackoutMode = HostBlackoutMode.ALLOW_SYSTEM_SLEEP) }
                    },
                    label = { Text(stringResource(R.string.remote_host_guard_blackout_system)) }
                )
                FilterChip(
                    selected = config.blackoutMode == HostBlackoutMode.OLED_BLACKOUT,
                    onClick = {
                        coordinator.updateConfig { it.copy(blackoutMode = HostBlackoutMode.OLED_BLACKOUT) }
                    },
                    label = { Text(stringResource(R.string.remote_host_guard_blackout_oled)) }
                )
                FilterChip(
                    selected = config.blackoutMode == HostBlackoutMode.HARDWARE_PANEL_OFF,
                    onClick = {
                        coordinator.updateConfig { it.copy(blackoutMode = HostBlackoutMode.HARDWARE_PANEL_OFF) }
                    },
                    label = { Text(stringResource(R.string.remote_host_guard_blackout_hardware)) }
                )
            }

            if (hostPhase == RemoteHostPhase.RUNNING &&
                config.blackoutMode != HostBlackoutMode.ALLOW_SYSTEM_SLEEP
            ) {
                OutlinedButton(
                    onClick = { coordinator.setBlackoutCurtainActive(true) },
                    modifier = Modifier.fillMaxWidth().testTag("remote-host-guard-enter-blackout")
                ) {
                    Text(stringResource(R.string.remote_host_guard_blackout_now))
                }
            }

            // 5. Root PMIC Bypass Charging
            GuardToggleRow(
                title = stringResource(R.string.remote_host_guard_bypass_title),
                subtitle = stringResource(R.string.remote_host_guard_bypass_hint),
                checked = config.bypassChargingEnabled,
                testTag = "remote-host-guard-bypass",
                onCheckedChange = { enabled ->
                    coordinator.updateConfig { it.copy(bypassChargingEnabled = enabled) }
                }
            )

            if (config.bypassChargingEnabled) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = config.bypassStartPercent == 60,
                        onClick = {
                            coordinator.updateConfig {
                                it.copy(bypassStartPercent = 60, bypassResumePercent = 45)
                            }
                        },
                        label = { Text(stringResource(R.string.remote_host_guard_bypass_preset_60)) }
                    )
                    FilterChip(
                        selected = config.bypassStartPercent == 80,
                        onClick = {
                            coordinator.updateConfig {
                                it.copy(bypassStartPercent = 80, bypassResumePercent = 65)
                            }
                        },
                        label = { Text(stringResource(R.string.remote_host_guard_bypass_preset_80)) }
                    )
                }
                val bypassPhaseColor = when (status.bypassPhase) {
                    BypassChargingPhase.ACTIVE_VERIFIED -> MaterialTheme.colorScheme.primary
                    BypassChargingPhase.NEED_ROOT,
                    BypassChargingPhase.FALLBACK_DRAIN_DETECTED,
                    BypassChargingPhase.UNSUPPORTED_KERNEL -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                status.lastNotice?.takeIf(String::isNotBlank)?.let { notice ->
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = bypassPhaseColor
                    )
                }
            }
        }
    }
}

@Composable
private fun GuardToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
