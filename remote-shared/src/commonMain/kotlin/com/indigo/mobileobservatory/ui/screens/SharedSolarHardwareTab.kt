package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.solar.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.ObservatorySolarScanUi
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

class SolarHardwareActions(
    val onSetTracking: () -> Unit,
    val onRateChange: (MountSlewRate) -> Unit,
    val onCancel: () -> Unit,
    val onFinishTrial: () -> Unit,
    val onStartManual: () -> Unit,
    val onFinishManual: () -> Unit,
    val onSlitMode: (SolarSlitMode) -> Unit,
    val onTrial: (MountDirection) -> Unit,
    val onPrepareManual: () -> Unit,
    val onTest: (MountDirection) -> Unit,
    val onCenter: () -> Unit,
    val onRepeat: (Int, Boolean) -> Unit,
    val onReconstruct: (() -> Unit)? = null,
    val onToggleDemo: (() -> Unit)? = null,
    val onHistory: (() -> Unit)? = null,
    val onLeavePreparation: (() -> Unit)? = null
)

/** Shared live-scan workflow. Camera rendering, motion ownership and task dispatch belong to the host adapter. */
@Composable
fun SharedSolarHardwareTab(
    state: ObservatorySolarScanUi,
    actions: SolarHardwareActions,
    cameraConnected: Boolean,
    paused: Boolean,
    hasPreview: Boolean,
    recording: Boolean,
    finalizing: Boolean,
    mountAvailable: Boolean,
    trackingRate: String?,
    rate: MountSlewRate,
    mountBusy: Boolean,
    motionActive: Boolean,
    stopping: Boolean,
    canSync: Boolean,
    foreground: Boolean,
    preview: @Composable (reset: Int) -> Unit,
    positionMount: @Composable (manual: Boolean, raOnly: Boolean, modifier: Modifier) -> Unit,
    modifier: Modifier = Modifier,
    demonstration: Boolean = false,
    demoMoving: Boolean = false,
    allowedCounts: IntRange = 2..200,
    canSetTracking: Boolean = true,
    canSetSlewRate: Boolean = true
) {
    val details = state.details
    val trials = details.trials
    val phase = SolarScanPhase.entries.firstOrNull { it.name == state.phase } ?: SolarScanPhase.IDLE
    val slitMode = SolarSlitMode.entries.firstOrNull { it.name == state.slitMode } ?: SolarSlitMode.OFF
    val preparing = state.manualTrialPreparing
    val manualRecording = state.manualTrialRecording
    val active = state.hardwareActive
    val solarTracking = trackingRate == "SOLAR"
    var timedExpanded by rememberSaveable(demonstration) { mutableStateOf(false) }
    var padHidden by rememberSaveable(demonstration) { mutableStateOf(false) }
    var previewReset by rememberSaveable { mutableIntStateOf(0) }
    val cameraBlocker = when {
        demonstration -> null
        !cameraConnected -> Res.string.solar_trial_camera_required
        paused || !hasPreview -> Res.string.solar_trial_preview_required
        recording || finalizing -> Res.string.solar_trial_recording_busy
        else -> null
    }
    val manualBlocker = cameraBlocker ?: Res.string.solar_trial_task_busy.takeIf { state.busy }
    val mountSetupBlocker = when {
        !mountAvailable -> Res.string.solar_trial_mount_required
        !solarTracking -> Res.string.solar_hardware_tracking_required
        rate !in solarSweepRates -> Res.string.solar_trial_rate_required
        else -> null
    }
    val timedBlocker = manualBlocker ?: mountSetupBlocker ?: when {
        demonstration -> Res.string.solar_trial_wait_for_stop.takeIf { demoMoving }
        mountBusy || motionActive -> Res.string.mount_busy
        else -> null
    }
    val canSetRate = if (demonstration) !demoMoving else mountAvailable && !state.busy && !mountBusy && !motionActive
    val mountSetup: @Composable () -> Unit = {
        SolarTrialMountSetup(mountAvailable, trackingRate, canSetRate, rate,
            onSolarTracking = actions.onSetTracking, onRateChange = actions.onRateChange,
            canSetTracking = canSetTracking, canSetSlewRate = canSetSlewRate)
    }
    val manualControlsVisible = preparing || manualRecording
    val padRelevant = manualControlsVisible || timedExpanded && !active
    LaunchedEffect(padRelevant) { if (!padRelevant) padHidden = false }
    val manualRecordBlocker = manualBlocker ?: when {
        demonstration -> Res.string.solar_trial_wait_for_stop.takeIf { demoMoving }
        stopping -> Res.string.solar_scan_phase_stopping
        mountBusy || motionActive -> Res.string.solar_trial_wait_for_stop
        else -> null
    }
    val failed = !demonstration && phase == SolarScanPhase.FAILED && !state.hardwareActive
    val paired = details.paired
    var countText by rememberSaveable { mutableStateOf("2") }
    val count = countText.toIntOrNull()?.takeIf { it in allowedCounts }
    val appTimedRepeat = details.appTimedRepeat
    val slitModeBlocksRepeat = details.slitModeBlocksRepeat
    val returnExceedsTime = details.returnExceedsTime
    val canRepeat = timedBlocker == null && paired && count != null && !slitModeBlocksRepeat && !returnExceedsTime &&
        details.hasRequiredDispersion
    var confirm by rememberSaveable { mutableStateOf(false) }
    var confirmCenter by rememberSaveable { mutableStateOf(false) }
    val setupScroll = rememberScrollState()
    val activeScroll = rememberScrollState()
    val landscapeSetupScroll = rememberScrollState()
    val landscapeActiveScroll = rememberScrollState()
    val inTrial = active || preparing
    LaunchedEffect(inTrial) {
        if (!inTrial) {
            activeScroll.scrollTo(0)
            landscapeActiveScroll.scrollTo(0)
        }
    }
    val livePreview: @Composable (Modifier, Boolean) -> Unit = { modifier, sideBySide ->
        Box(modifier.clipToBounds().background(Color.Black).testTag("solar-live-preview")) {
            preview(previewReset)
            if (!hasPreview) Text(
                stringResource(cameraBlocker ?: Res.string.solar_trial_preview_required),
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).padding(12.dp)
            )
            Row(Modifier.align(if (sideBySide) Alignment.TopStart else Alignment.TopEnd).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (padRelevant && mountSetupBlocker == null) {
                    SolarPreviewButton(
                        if (padHidden) Res.string.solar_show_direction_pad else Res.string.solar_hide_direction_pad,
                        Icons.Default.Gamepad,
                        onClick = { padHidden = !padHidden }
                    )
                }
                SolarPreviewButton(Res.string.fit_to_view, Icons.Default.FitScreen, enabled = hasPreview) { previewReset++ }
            }
            if (foreground && padRelevant && !padHidden && mountSetupBlocker == null) positionMount(
                manualControlsVisible, manualRecording,
                Modifier.align(Alignment.BottomEnd).padding(6.dp)
            )
        }
    }
    val scanControls: @Composable () -> Unit = {
        if (demonstration) {
            Text(stringResource(Res.string.solar_demo_notice), color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodySmall)
        }
        if (demonstration && active && !manualRecording) {
            ObservatoryPrimaryButton(onClick = actions.onFinishTrial) { Text(stringResource(Res.string.solar_hardware_finish)) }
        } else if (state.hardwareActive && !manualRecording && !demonstration) {
            if (state.mountTesting) {
                Text(state.message ?: stringResource(if (phase == SolarScanPhase.PREFLIGHT)
                    Res.string.solar_mount_test else solarPhaseLabel(phase)))
            } else {
                TaskStatusCard(state, hardware = true)
                state.message?.takeIf { phase == SolarScanPhase.MOVING_TO_START }?.let { Text(it) }
            }
            if (details.appTimedSweep) Text(stringResource(Res.string.solar_trial_app_timing_notice))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ObservatoryPrimaryButton(onClick = actions.onCancel) { Text(stringResource(Res.string.solar_scan_stop)) }
                if (state.trialMoving) {
                    ObservatoryPrimaryButton(onClick = actions.onFinishTrial) { Text(stringResource(Res.string.solar_hardware_finish)) }
                }
            }
        }
        if (manualControlsVisible) {
            SolarManualTrialControls(
                recording = manualRecording,
                canUseArrows = mountSetupBlocker == null,
                startBlocker = manualRecordBlocker?.let { stringResource(it) },
                onStart = actions.onStartManual,
                onFinish = actions.onFinishManual
            ) {
                if (mountSetupBlocker != null && mountAvailable) {
                    Text(stringResource(mountSetupBlocker), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (preparing) {
            actions.onLeavePreparation?.let { leave ->
                TextButton(onClick = leave) { Text(stringResource(Res.string.observatory_solar_leave_manual)) }
            }
            mountSetup()
        } else {
            if (!failed && !demonstration) state.message?.let { Text(it) }
            if (!active && actions.onToggleDemo != null) {
                TextButton(
                    onClick = actions.onToggleDemo,
                    enabled = !state.busy,
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(stringResource(if (demonstration) Res.string.solar_demo_exit else Res.string.solar_demo_open))
                }
            }
            if (!manualRecording && !demonstration) SolarSlitControls(slitMode, details.slitHistory, state.busy, state.hardwareActive,
                details.slitTracking, actions.onSlitMode)
            if (!active) {
                Text(stringResource(Res.string.solar_hardware_instructions), style = MaterialTheme.typography.bodySmall)
                SolarTrialActions(
                    manualBlocker = manualBlocker?.let { stringResource(it) },
                    timedBlocker = timedBlocker?.let { stringResource(it) }, failure = state.message.takeIf { failed },
                    timedExpanded = timedExpanded, onToggleTimed = { timedExpanded = !timedExpanded },
                    onTrial = actions.onTrial,
                    onPrepareManual = actions.onPrepareManual,
                    timedSetup = {
                        mountSetup()
                        if (!demonstration) {
                            TextButton(onClick = { confirmCenter = true },
                                enabled = timedBlocker == null && canSync) {
                                Text(stringResource(Res.string.solar_center_action))
                            }
                        }
                    }
                )
                if (!demonstration && actions.onReconstruct != null) {
                    TextButton(onClick = actions.onReconstruct, enabled = !state.busy) {
                        Text(stringResource(Res.string.solar_trial_reconstruct_recording))
                    }
                }
                if (timedExpanded && !demonstration) {
                    Text(stringResource(Res.string.solar_mount_test), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(Res.string.solar_mount_test_hint), style = MaterialTheme.typography.bodySmall)
                    if (recording || finalizing) {
                        Text(stringResource(Res.string.solar_trial_recording_busy), style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val testEnabled = mountSetupBlocker == null && !state.busy && !mountBusy && !motionActive &&
                            !recording && !finalizing
                        TextButton(enabled = testEnabled, onClick = {
                            actions.onTest(MountDirection.WEST)
                        }) {
                            Text(stringResource(Res.string.solar_mount_test_west))
                        }
                        TextButton(enabled = testEnabled, onClick = {
                            actions.onTest(MountDirection.EAST)
                        }) {
                            Text(stringResource(Res.string.solar_mount_test_east))
                        }
                    }
                    trials.forEach { trial ->
                        Text(stringResource(
                            Res.string.solar_hardware_trial_summary,
                            stringResource(if (trial.direction == MountDirection.WEST) Res.string.solar_hardware_west
                                else Res.string.solar_hardware_east),
                            formatDecimal(trial.motionMs / 1_000.0, 2),
                            trial.leftMargin,
                            trial.rightMargin
                        ))
                    }
                    if (!paired) Text(
                        if (details.pairOffsetWestArcsec == null || details.pairOffsetNorthArcsec == null)
                            stringResource(Res.string.solar_hardware_pair_required)
                        else stringResource(
                            Res.string.solar_trial_pair_offset,
                            formatDecimal(details.pairOffsetWestArcsec / 60.0, 1),
                            formatDecimal(details.pairOffsetNorthArcsec / 60.0, 1)
                        )
                    )
                    if (paired && timedBlocker != null) Text(stringResource(timedBlocker), color = MaterialTheme.colorScheme.error)
                    val weakFrames = state.weakFrames
                    if (weakFrames > 0) Text(stringResource(Res.string.solar_trial_short_signal_note, weakFrames),
                        style = MaterialTheme.typography.bodySmall)
                    if (paired) {
                        OutlinedTextField(
                            value = countText,
                            onValueChange = { input ->
                                if (input.length <= allowedCounts.last.toString().length &&
                                    input.all(Char::isDigit)
                                ) countText = input
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !state.busy,
                            singleLine = true,
                            isError = countText.isNotEmpty() && count == null,
                            label = { Text(stringResource(Res.string.solar_hardware_count)) },
                            supportingText = {
                                Text(stringResource(
                                    Res.string.solar_hardware_count_range,
                                    allowedCounts.first,
                                    allowedCounts.last
                                ))
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (option in listOf(2, 4, 6)) {
                                FilterChip(selected = count == option, onClick = { countText = option.toString() },
                                    enabled = !state.busy, label = { Text(option.toString()) }, shape = MaterialTheme.shapes.small)
                            }
                        }
                    }
                    if (!details.hasRequiredDispersion) {
                        Text(stringResource(Res.string.solar_reconstruct_doppler_hint), color = MaterialTheme.colorScheme.error)
                    }
                    if (slitModeBlocksRepeat) {
                        Text(stringResource(Res.string.solar_trial_app_timing_slit_mode), color = MaterialTheme.colorScheme.error)
                    }
                    if (returnExceedsTime) {
                        Text(stringResource(Res.string.solar_trial_pair_time), color = MaterialTheme.colorScheme.error)
                    }
                    ObservatoryPrimaryButton(onClick = { confirm = true }, enabled = canRepeat) {
                        Text(stringResource(Res.string.solar_hardware_auto))
                    }
                }
                if (!demonstration && actions.onHistory != null && phase == SolarScanPhase.COMPLETED && state.hasRuns) {
                    TextButton(onClick = actions.onHistory) { Text(stringResource(Res.string.solar_history)) }
                }
            }
        }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        if (maxWidth >= 440.dp && maxHeight < 320.dp) {
            Row(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                livePreview(Modifier.weight(1f).fillMaxHeight(), true)
                Column(Modifier.weight(1f).fillMaxHeight()
                    .verticalScroll(if (inTrial) landscapeActiveScroll else landscapeSetupScroll),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    scanControls()
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(if (inTrial) activeScroll else setupScroll).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                livePreview(Modifier.fillMaxWidth().height(212.dp), false)
                scanControls()
            }
        }
    }
    if (confirmCenter) {
        AlertDialog(
            onDismissRequest = { confirmCenter = false },
            title = { Text(stringResource(Res.string.solar_center_action)) },
            text = { Text(stringResource(Res.string.solar_center_confirm)) },
            confirmButton = {
                TextButton(enabled = timedBlocker == null && canSync, onClick = {
                    confirmCenter = false
                    actions.onCenter()
                }) { Text(stringResource(Res.string.solar_center_action)) }
            },
            dismissButton = { TextButton(onClick = { confirmCenter = false }) { Text(stringResource(Res.string.cancel)) } }
        )
    }
    if (confirm && count != null) {
        var deleteSer by rememberSaveable { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(Res.string.solar_hardware_auto)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(Res.string.solar_hardware_confirm, count))
                    if (appTimedRepeat) Text(stringResource(Res.string.solar_trial_app_timing_notice))
                    if (slitMode == SolarSlitMode.AUTO) Text(stringResource(Res.string.solar_slit_auto_hint))
                    Row(
                        Modifier.fillMaxWidth().toggleable(
                            value = deleteSer,
                            role = Role.Checkbox,
                            onValueChange = { deleteSer = it }
                        ).padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Checkbox(checked = deleteSer, onCheckedChange = null)
                        Text(stringResource(Res.string.solar_hardware_delete_ser))
                    }
                    if (deleteSer) Text(stringResource(Res.string.solar_hardware_delete_ser_hint),
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(enabled = canRepeat, onClick = {
                    confirm = false
                    actions.onRepeat(count, deleteSer)
                }) { Text(stringResource(Res.string.solar_hardware_start)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(stringResource(Res.string.cancel)) }
            }
        )
    }
}

private val solarSweepRates = listOf(MountSlewRate.RATE_16X, MountSlewRate.RATE_24X)

@Composable
private fun SolarTrialMountSetup(
    available: Boolean,
    trackingRate: String?,
    enabled: Boolean,
    rate: MountSlewRate,
    onSolarTracking: () -> Unit,
    onRateChange: (MountSlewRate) -> Unit,
    canSetTracking: Boolean,
    canSetSlewRate: Boolean
) {
    if (!available) return
    val rateLabel = when (trackingRate) {
        "OFF" -> Res.string.solar_hardware_tracking_off
        "SIDEREAL" -> Res.string.tracking_sidereal
        "LUNAR" -> Res.string.tracking_lunar
        "SOLAR" -> Res.string.tracking_solar
        else -> Res.string.solar_hardware_tracking_unconfirmed
    }
    Text(stringResource(Res.string.solar_hardware_tracking_status, stringResource(rateLabel)))
    if (trackingRate != "SOLAR") {
        ObservatoryPrimaryButton(enabled = enabled && canSetTracking, onClick = onSolarTracking) {
            Text(stringResource(Res.string.solar_hardware_set_tracking))
        }
    }
    Text(stringResource(Res.string.solar_trial_manual_rate), style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in solarSweepRates) {
            FilterChip(selected = rate == option, enabled = enabled && canSetSlewRate,
                onClick = { onRateChange(option) },
                label = { Text(stringResource(if (option == MountSlewRate.RATE_16X) Res.string.solar_hardware_find_rate
                    else Res.string.solar_hardware_fast_rate)) }, shape = MaterialTheme.shapes.small)
        }
    }
}

@Composable
fun SolarManualTrialControls(
    recording: Boolean,
    canUseArrows: Boolean,
    startBlocker: String?,
    onStart: () -> Unit,
    onFinish: () -> Unit,
    movement: @Composable (raOnly: Boolean) -> Unit
) {
    val instruction = when {
        recording && canUseArrows -> Res.string.solar_trial_ra_hint
        recording -> Res.string.solar_trial_handset_only
        canUseArrows -> Res.string.solar_trial_prepare_arrows
        else -> Res.string.solar_trial_prepare_handset
    }
    if (recording) {
        ObservatoryPrimaryButton(onClick = onFinish) { Text(stringResource(Res.string.solar_trial_finish_recording)) }
    } else {
        ObservatoryPrimaryButton(enabled = startBlocker == null, onClick = onStart) {
            Text(stringResource(Res.string.solar_trial_record_ser))
        }
        if (startBlocker != null) Text(startBlocker, color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
    }
    Text(stringResource(instruction), style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    movement(recording)
}

@Composable
fun SolarTrialActions(
    manualBlocker: String?, timedBlocker: String?, failure: String?,
    timedExpanded: Boolean, onToggleTimed: () -> Unit,
    onTrial: (MountDirection) -> Unit, onPrepareManual: () -> Unit,
    timedSetup: @Composable () -> Unit = {}
) {
    if (failure != null) {
        Text(failure, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error)
    }
    ObservatoryPrimaryButton(onClick = onPrepareManual, enabled = manualBlocker == null) {
        Text(stringResource(Res.string.solar_trial_prepare))
    }
    if (manualBlocker != null) Text(manualBlocker, color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall)
    val expandedLabel = stringResource(if (timedExpanded) Res.string.solar_trial_options_expanded
        else Res.string.solar_trial_options_collapsed)
    TextButton(onClick = onToggleTimed, modifier = Modifier
        .testTag("solar-timed-trial-options").semantics { stateDescription = expandedLabel }) {
        Text(stringResource(Res.string.solar_trial_timed_options))
        Icon(if (timedExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription = null)
    }
    if (timedExpanded) {
        Text(stringResource(Res.string.solar_trial_timed_hint), style = MaterialTheme.typography.bodySmall)
        timedSetup()
        if (timedBlocker != null && timedBlocker != manualBlocker) {
            Text(timedBlocker, color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(enabled = timedBlocker == null, onClick = { onTrial(MountDirection.WEST) }) {
                Text(stringResource(Res.string.solar_hardware_west))
            }
            TextButton(enabled = timedBlocker == null, onClick = { onTrial(MountDirection.EAST) }) {
                Text(stringResource(Res.string.solar_hardware_east))
            }
        }
    }
}

@Composable
private fun SolarPreviewButton(label: StringResource, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, enabled = enabled) {
        Icon(icon, contentDescription = stringResource(label))
    }
}

internal fun solarPhaseLabel(phase: SolarScanPhase): StringResource = when (phase) {
    SolarScanPhase.IDLE -> Res.string.solar_scan_phase_idle
    SolarScanPhase.PREFLIGHT -> Res.string.solar_scan_phase_preflight
    SolarScanPhase.ANALYZING -> Res.string.solar_scan_phase_analyzing
    SolarScanPhase.MOVING_TO_START -> Res.string.solar_scan_phase_moving
    SolarScanPhase.RECORDING -> Res.string.solar_scan_phase_recording
    SolarScanPhase.SETTLING -> Res.string.solar_scan_phase_settling
    SolarScanPhase.RECONSTRUCTING -> Res.string.solar_scan_phase_reconstructing
    SolarScanPhase.COMMITTING -> Res.string.solar_scan_phase_committing
    SolarScanPhase.COMPLETED -> Res.string.solar_scan_phase_completed
    SolarScanPhase.STOPPING -> Res.string.solar_scan_phase_stopping
    SolarScanPhase.CANCELLED -> Res.string.solar_scan_phase_cancelled
    SolarScanPhase.FAILED -> Res.string.solar_scan_phase_failed
}

@Composable
private fun TaskStatusCard(state: ObservatorySolarScanUi, hardware: Boolean = false) {
    val phase = SolarScanPhase.entries.firstOrNull { it.name == state.phase } ?: SolarScanPhase.IDLE
    if (phase == SolarScanPhase.IDLE) return
    Card {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (state.busy) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(solarPhaseLabel(phase)),
                    style = MaterialTheme.typography.titleSmall
                )
                if (state.totalLegs > 0 && state.currentLeg > 0) {
                    Text(
                        stringResource(
                            Res.string.solar_scan_leg_progress,
                            state.currentLeg.coerceAtLeast(1),
                            state.totalLegs,
                            state.completedLegs
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                state.currentDirection?.let { direction ->
                    Text(
                        stringResource(
                            when {
                                hardware && direction == "B_TO_A" -> Res.string.solar_hardware_east
                                hardware -> Res.string.solar_hardware_west
                                direction == "B_TO_A" -> Res.string.solar_scan_direction_b_to_a
                                else -> Res.string.solar_scan_direction_a_to_b
                            }
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
