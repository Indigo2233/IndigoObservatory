package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.DeviceStatusCode
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.deviceStatusColor
import com.indigo.mobileobservatory.ui.components.formatDec
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.components.formatRa
import com.indigo.mobileobservatory.ui.model.MountControlRestriction
import com.indigo.mobileobservatory.ui.model.MountEndpointEdit
import com.indigo.mobileobservatory.ui.model.ObservatoryMountActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMountSetupUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.model.toMountMotionState
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** The equipment route already scrolls. A standalone page supplies its own scrolling modifier. */
@Composable
fun MountControlScreen(
    mount: ObservatoryMountUi,
    actions: ObservatoryMountActions,
    modifier: Modifier = Modifier,
    onOpenStarMap: (() -> Unit)? = null,
    onOpenPolarAlignment: (() -> Unit)? = null,
    onOpenPushTo: (() -> Unit)? = null,
    onOpenTargetLibrary: (() -> Unit)? = null,
    onOpenGuiding: (() -> Unit)? = null
) {
    val currentActions by rememberUpdatedState(actions)
    val setup = mount.setup.takeIf { mount.authorized }
    LaunchedEffect(mount.sessionId, setup?.scanUsbOnOpen) {
        if (setup?.scanUsbOnOpen == true && setup.canScan) currentActions.scanMount()
    }
    DisposableEffect(mount.sessionId, mount.controlEpoch, mount.authorized) {
        onDispose { currentActions.leaveMountSetup() }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(Res.string.mount_control_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(Res.string.mount_connection_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline)
            }
            MountStateChip(mount)
        }
        if (!mount.authorized) {
            Text(stringResource(when (mount.controlRestriction) {
                MountControlRestriction.RECONNECTING -> Res.string.observatory_connection_reconnecting
                MountControlRestriction.OCCUPIED -> Res.string.observatory_control_occupied
                MountControlRestriction.WAITING -> Res.string.observatory_control_waiting
                MountControlRestriction.VIEW -> Res.string.observatory_control_read_only
            }), style = MaterialTheme.typography.titleSmall)
        } else if (mount.readOnly == null) {
            Text(stringResource(Res.string.mount_access_unknown), style = MaterialTheme.typography.bodySmall)
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.wf_mount_read_only), style = MaterialTheme.typography.titleSmall)
                    if (mount.readOnly) Text(stringResource(Res.string.wf_mount_read_only_hint),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = mount.readOnly, onCheckedChange = actions::setMountReadOnly,
                    enabled = mount.canToggleReadOnly,
                    modifier = Modifier.testTag("mount-read-only"))
            }
        }
        val motion = mount.toMountMotionState()
        if (!mount.shellShowsMotionStop && mount.canStopMotion && motion.showsGlobalStop) {
            Popup(popupPositionProvider = MountStopPosition, properties = PopupProperties(focusable = false)) {
                MountMotionStopBanner(motion, actions::stopMountMotion,
                    detail = mount.precisionGotoMessage.takeIf { mount.precisionGotoActive },
                    modifier = Modifier.padding(12.dp))
            }
        }
        key(mount.sessionId, mount.controlEpoch, mount.authorized) {
            MountDeviceCard(mount, setup, actions)
            if (mount.connected) MountManualControlCard(mount, actions)
        }
        if (onOpenStarMap != null || onOpenPolarAlignment != null) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onOpenStarMap != null) FilledTonalButton(onClick = onOpenStarMap, shape = MaterialTheme.shapes.small) { Text(stringResource(Res.string.star_map)) }
                if (onOpenPolarAlignment != null) FilledTonalButton(onClick = onOpenPolarAlignment, shape = MaterialTheme.shapes.small) {
                    Text(stringResource(Res.string.polar_alignment))
                }
            }
        }
        if (onOpenPushTo != null || onOpenTargetLibrary != null) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onOpenPushTo != null) FilledTonalButton(onClick = onOpenPushTo, shape = MaterialTheme.shapes.small) { Text(stringResource(Res.string.push_to_title)) }
                if (onOpenTargetLibrary != null) FilledTonalButton(onClick = onOpenTargetLibrary, shape = MaterialTheme.shapes.small) {
                    Text(stringResource(Res.string.target_library_title))
                }
            }
        }
        if (onOpenGuiding != null) Card(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.guiding_module), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(Res.string.guiding_module_description), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline)
                }
                FilledTonalButton(onClick = onOpenGuiding, shape = MaterialTheme.shapes.small) { Text(stringResource(Res.string.guiding)) }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

// The Android shell already pins this control. Other shells must not scroll it off screen.
private object MountStopPosition : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize
    ): IntOffset = Alignment.BottomStart.align(popupContentSize, windowSize, layoutDirection)
}

@Composable
private fun mountConnectionLabel(mount: ObservatoryMountUi) = stringResource(when {
    mount.error != null -> Res.string.error
    mount.connected -> Res.string.connected
    mount.connecting -> Res.string.connecting
    else -> Res.string.disconnected
})

@Composable
private fun MountStateChip(mount: ObservatoryMountUi) {
    val accent = deviceStatusColor(when {
        mount.error != null -> DeviceStatusCode.ERROR
        mount.connecting -> DeviceStatusCode.CONNECTING
        mount.connected -> if (mount.busy) DeviceStatusCode.ACTIVE else DeviceStatusCode.READY
        else -> DeviceStatusCode.OFF
    })
    Surface(color = accent.copy(alpha = 0.18f), shape = MaterialTheme.shapes.small, modifier = Modifier.heightIn(min = 36.dp)) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(8.dp).background(accent, CircleShape))
            Text(mountConnectionLabel(mount), style = MaterialTheme.typography.labelMedium,
                color = ObservatoryTheme.colors.readout, maxLines = 1)
        }
    }
}

@Composable
private fun MountDeviceCard(
    mount: ObservatoryMountUi,
    setup: ObservatoryMountSetupUi?,
    actions: ObservatoryMountActions
) {
    var expanded by rememberSaveable(mount.connected) { mutableStateOf(!mount.connected) }
    var showSiteTime by remember(mount.connected, mount.readOnly, mount.canUseSiteTime) { mutableStateOf(false) }
    val cancellable = mount.canCancelConnection
    // Drafts belong to this connection and transport, never to a saved UI state or a polling frame.
    var draft by remember(mount.connected, setup?.transport) { mutableStateOf<MountEndpointEdit?>(null) }
    val edit = draft?.pendingChanges(setup)
    LaunchedEffect(draft, edit) { if (draft != edit) draft = edit }
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant
    )) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.section_device), style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface)
                    if (!expanded && setup != null) {
                        val transportLabel = when (setup.transport) {
                            "TCP" -> "${setup.host}:${setup.port}"
                            "USB_SERIAL" -> setup.usbDevices.firstOrNull { it.deviceId == setup.usbDeviceId }?.label
                                ?: stringResource(Res.string.usb_serial)
                            "BLUETOOTH" -> setup.bluetoothAddress.ifBlank { stringResource(Res.string.bluetooth) }
                            "SYNSCAN_WIFI" -> "${setup.synScanHost}:${setup.synScanPort}"
                            else -> setup.transport
                        }
                        Text(transportLabel, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = stringResource(if (expanded) Res.string.collapse else Res.string.expand),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (expanded) {
                if (setup != null && setup.showSetupPanel && !mount.connected) {
                    MountConnectionSettings(
                        setup = setup, actions = actions,
                        enabled = mount.canConfigure,
                        draft = edit,
                        onEdit = { change ->
                            if (setup.stageEndpointEdits) draft = change else actions.editMountEndpoint(change)
                        },
                        onDiscard = { draft = null }
                    )
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
                            when {
                                cancellable -> actions.cancelMountConnection()
                                mount.connected -> actions.disconnectMount()
                                else -> actions.connectMount()
                            }
                        },
                        enabled = cancellable || mount.canDisconnect || (mount.canConfigure && edit == null),
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = MaterialTheme.shapes.small
                    ) {
                        if (mount.busy || mount.connecting) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(stringResource(when {
                            cancellable -> Res.string.cancel_connection
                            mount.connected -> Res.string.disconnect
                            else -> Res.string.connect
                        }))
                    }
                    OutlinedButton(onClick = actions::readMountCoordinates,
                        enabled = mount.canRead && mount.canReadCoordinates,
                        modifier = Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.small) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Text(stringResource(Res.string.refresh_coordinates))
                    }
                }
                val status = mountConnectionLabel(mount)
                Text(when {
                    mount.error != null -> mount.error.ifBlank { status }
                    mount.connecting -> mount.connectionMessage.ifBlank { status }
                    else -> status
                }, color = if (mount.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                if (mount.raHours != null && mount.decDegrees != null) {
                    Text("${formatRa(mount.raHours)}  ${formatDec(mount.decDegrees)}", fontFamily = FontFamily.Monospace)
                }
                if (mount.detectedInfo.isNotBlank()) Text(mount.detectedInfo, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary)
                if (mount.connected) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(Res.string.site), style = MaterialTheme.typography.labelLarge)
                            if (mount.siteLatitudeDeg != null && mount.siteLongitudeDeg != null) {
                                Text("${formatDecimal(mount.siteLatitudeDeg, 4)}°, ${formatDecimal(mount.siteLongitudeDeg, 4)}°",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                            }
                            if (mount.siteUsesLocalConfiguration) Text(stringResource(Res.string.wf_mount_local_site),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton(onClick = { showSiteTime = true }, enabled = !mount.busy && mount.canUseSiteTime, shape = MaterialTheme.shapes.small) {
                            Text(stringResource(Res.string.wf_mount_site_time))
                        }
                    }
                }
            }
        }
    }
    if (showSiteTime && mount.canUseSiteTime) {
        MountSiteTimePanel(mount, actions, onDismiss = { showSiteTime = false })
    }
}

/**
 * In-composition site/time panel. Compose Web 1.9.3 detaches its accessibility
 * listener from the main semantics owner when a Dialog layer closes, so the
 * shared remote flow keeps this panel in the same composition instead.
 */
@Composable
private fun MountSiteTimePanel(mount: ObservatoryMountUi, actions: ObservatoryMountActions, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var syncing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val ready = mount.canRead && !syncing
    val local = mount.siteUsesLocalConfiguration
    val failed = stringResource(Res.string.mount_location_failed)
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("mount-site-time-panel"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 2.dp
    ) {
        ObservatoryPopupBackHandler(enabled = !syncing, onBack = onDismiss)
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(Res.string.wf_mount_site_time),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onDismiss, enabled = !syncing) {
                    Text(stringResource(Res.string.cancel))
                }
            }
            if (mount.canStopMotion) MountMotionStopBanner(mount.toMountMotionState(), actions::stopMountMotion)
            if (mount.readOnly == true) Text(stringResource(Res.string.wf_mount_read_only_hint),
                style = MaterialTheme.typography.bodySmall)
            Text(stringResource(Res.string.sync_site_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onClick = { actions.readMountSite(); onDismiss() },
                enabled = ready && mount.canReadSite, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) {
                Text(stringResource(if (local) Res.string.wf_mount_read_app_site else Res.string.mount_to_app))
            }
            if (mount.canUsePhoneSite) {
                FilledTonalButton(
                    onClick = {
                        syncing = true
                        error = null
                        scope.launch {
                            try {
                                actions.syncPhoneSite()
                                onDismiss()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                error = failure.message ?: failed
                            } finally {
                                syncing = false
                            }
                        }
                    },
                    enabled = ready && mount.canSubmitSite,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small
                ) {
                    if (syncing) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(stringResource(if (local) Res.string.wf_mount_phone_to_app_site else Res.string.phone_to_mount))
                }
            } else if (mount.canSetSite) {
                // No client GPS on the shared remote workspace. Submit explicit coordinates to the connected phone.
                var lat by remember { mutableStateOf(mount.siteLatitudeDeg?.toString().orEmpty()) }
                var lon by remember { mutableStateOf(mount.siteLongitudeDeg?.toString().orEmpty()) }
                val latitude = lat.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
                val longitude = lon.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(lat, { lat = it }, label = { Text(stringResource(Res.string.mount_latitude)) },
                        singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(lon, { lon = it }, label = { Text(stringResource(Res.string.mount_longitude)) },
                        singleLine = true, modifier = Modifier.weight(1f))
                }
                FilledTonalButton(onClick = {
                    if (latitude != null && longitude != null) {
                        actions.setMountSite(latitude, longitude)
                        onDismiss()
                    }
                }, enabled = ready && latitude != null && longitude != null && mount.canSubmitSite,
                    modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) {
                    Text(stringResource(if (local) Res.string.mount_save_app_site else Res.string.mount_write_site))
                }
            }
            FilledTonalButton(onClick = { actions.readMountTime(); onDismiss() },
                enabled = ready && mount.canReadTime, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) {
                Text(stringResource(Res.string.mount_time_to_app))
            }
            FilledTonalButton(onClick = { actions.syncMountTime(); onDismiss() },
                enabled = ready && mount.canChangeMotion && mount.canWriteTime, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) {
                Text(stringResource(Res.string.phone_time_to_mount))
            }
            if (!mount.canReadTime && !mount.canWriteTime) Text(stringResource(Res.string.mount_time_sync_unsupported),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
