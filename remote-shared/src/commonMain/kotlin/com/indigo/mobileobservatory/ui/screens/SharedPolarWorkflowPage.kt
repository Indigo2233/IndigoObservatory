package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.components.ObservatoryMetric
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatoryNumberField
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** One business page for local polar alignment and Host-backed remote alignment. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SharedPolarWorkflowPage(
    state: PolarWorkflowPageUi,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    preview: @Composable (Modifier) -> Unit,
    samplePreview: (@Composable (PolarSampleUi) -> Unit)? = null,
    controlsScrollState: ScrollState? = null
) {
    val scrollState = controlsScrollState ?: rememberScrollState()
    val title = stringResource(
        if (state.title == PolarPageTitle.THREE_POINT) Res.string.three_point_polar_alignment
        else Res.string.observatory_tool_polar_alignment
    )
    Column(modifier.fillMaxSize()) {
        ObservatorySubpageHeader(
            title = title,
            onBack = onBack,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        PolarWorkflowLayout(
            modifier = Modifier.weight(1f),
            failureVisible = state.failureVisible,
            resultVisible = state.resultVisible,
            settingsVisible = state.settingsVisible,
            preview = { pane -> preview(pane) },
            controls = { pane ->
                Column(
                    modifier = pane.verticalScroll(scrollState).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!state.canControl) {
                        ObservatoryNotice(
                            title = stringResource(Res.string.observatory_read_only),
                            body = state.readOnlyReason ?: stringResource(Res.string.observatory_read_only),
                            tone = NoticeTone.WARNING
                        )
                    }
                    state.statusBanner?.let { banner ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = banner.onStop,
                                enabled = banner.stopEnabled,
                                modifier = Modifier.testTag("polar-stop"),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(stringResource(Res.string.polar_workflow_stop))
                            }
                            Text(banner.statusText, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    state.retry?.let { retry ->
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.testTag("polar-retry-actions")
                        ) {
                            Button(
                                onClick = retry.onRetrySolve,
                                enabled = retry.actionsEnabled,
                                modifier = Modifier.testTag("polar-retry-current"),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(stringResource(Res.string.polar_retry_solve))
                            }
                            if (retry.showRecapture) {
                                OutlinedButton(
                                    onClick = retry.onRecapture,
                                    enabled = retry.actionsEnabled,
                                    modifier = Modifier.testTag("polar-recapture-current"),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Text(stringResource(Res.string.polar_recapture_sample))
                                }
                            }
                            TextButton(
                                onClick = retry.onSelect,
                                enabled = retry.canSelect,
                                modifier = Modifier.testTag("polar-select-current")
                            ) {
                                Text(stringResource(Res.string.polar_choose_image))
                            }
                        }
                    }
                    if (state.inlineOptics != null) {
                        Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 1.dp) {
                            Column(
                                Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SharedSolveOpticsFields(state.inlineOptics)
                                SharedPolarExposureControls(state.exposure)
                            }
                        }
                    } else {
                        SharedPolarExposureControls(state.exposure)
                    }
                    state.progress?.let { progress ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                stringResource(Res.string.polar_progress, progress.completedSamples),
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            val onMonochrome = progress.onMonochromeChange
                            val monochrome = progress.monochromePreview
                            if (monochrome != null && onMonochrome != null) {
                                PolarParameterSwitch(
                                    stringResource(Res.string.polar_monochrome_preview),
                                    monochrome,
                                    Modifier.widthIn(max = 180.dp)
                                ) { onMonochrome(it) }
                            }
                        }
                    }
                    state.refresh?.let { refresh ->
                        PolarRefreshSelector(refresh.automatic, refresh.onMode)
                    }
                    state.error?.let { error ->
                        Text(error.message, color = MaterialTheme.colorScheme.error)
                        if (error.openSettings) {
                            OutlinedButton(onClick = error.onOpenSettings, shape = MaterialTheme.shapes.small) {
                                Text(stringResource(Res.string.open_app_settings))
                            }
                        }
                    }
                    state.quickWorkflow?.let { quick ->
                        SharedPolarQuickWorkflow(quick)
                    }
                    if (state.primaryAction != null || state.nextPoint != null || state.stopAction != null) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.primaryAction?.let { action ->
                                SharedPolarPrimaryActionButton(action, Modifier.testTag("polar-run"))
                            }
                            state.nextPoint?.let { next ->
                                Button(
                                    onClick = next.onClick,
                                    enabled = next.enabled,
                                    modifier = Modifier.testTag("polar-next-point"),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Text(stringResource(Res.string.polar_next_point))
                                }
                            }
                            state.stopAction?.let { stop ->
                                if (stop.visible) {
                                    OutlinedButton(
                                        onClick = stop.onClick,
                                        enabled = stop.enabled,
                                        modifier = Modifier.testTag("polar-stop"),
                                        shape = MaterialTheme.shapes.small
                                    ) {
                                        Text(stringResource(sharedPolarStopLabel(stop.label)))
                                    }
                                }
                            }
                        }
                    }
                    state.parameters?.let { parameters ->
                        TextButton(
                            onClick = parameters.onToggle,
                            enabled = parameters.toggleEnabled,
                            modifier = Modifier.fillMaxWidth().testTag("polar-parameters-toggle")
                        ) {
                            Text(stringResource(Res.string.polar_parameters), Modifier.weight(1f))
                            Icon(
                                if (parameters.visible) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null
                            )
                        }
                        if (parameters.visible) {
                            SharedPolarParameters(parameters)
                        }
                    }
                    state.samples?.let { samples ->
                        SharedPolarSamples(samples, samplePreview)
                    }
                    state.resetAction?.let { reset ->
                        if (reset.visible) {
                            TextButton(
                                onClick = reset.onClick,
                                enabled = reset.enabled,
                                modifier = Modifier.testTag("polar-reset-samples")
                            ) {
                                Text(stringResource(sharedPolarResetLabel(reset.label)))
                            }
                        }
                    }
                    state.axisResult?.let { SharedPolarErrorResultCard(it) }
                    state.solveSummary?.let { SharedPolarSolveSummaryCard(it) }
                }
            }
        )
    }
}

@Composable
fun SharedPolarLivePreview(image: ImageBitmap?, label: String, error: String?) {
    Box(Modifier.fillMaxSize()) {
        if (image != null) {
            Image(image, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun SharedSolveOpticsFields(optics: SolveOpticsUi) {
    SolveOpticsFields(
        focalLengthText = optics.focalLengthText,
        onFocalLengthChange = optics.onFocalLengthChange,
        selectedSensorId = optics.selectedSensorId,
        onSensorSelected = optics.onSensorSelected,
        pixelSizeText = optics.pixelSizeText,
        onPixelSizeChange = optics.onPixelSizeChange,
        sensors = optics.sensors,
        computedFovHeightDeg = optics.computedFovHeightDeg,
        enabled = optics.enabled,
        automaticSensor = optics.automaticSensor
    )
}

@Composable
private fun SharedPolarExposureControls(exposure: PolarExposureUi) {
    PolarExposureControls(
        seconds = exposure.seconds,
        onSecondsChange = exposure.onSecondsChange,
        minimumUs = exposure.minimumUs,
        maximumUs = exposure.maximumUs,
        connected = exposure.connected,
        busy = exposure.busy,
        captureEnabled = exposure.captureEnabled,
        onCapture = exposure.onCapture
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SharedPolarQuickWorkflow(ui: PolarQuickWorkflowUi) {
    if (ui.showAutoMove) {
        PolarParameterSwitch(
            stringResource(Res.string.polar_auto_move),
            ui.autoMove,
            Modifier.fillMaxWidth(),
            enabled = !ui.busy
        ) { ui.onAutoMoveChange(it) }
    }
    if (ui.showManualInstructions) {
        Text(stringResource(Res.string.polar_manual_instructions), style = MaterialTheme.typography.bodySmall)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ObservatoryNumberField(
            stringResource(Res.string.polar_site_latitude),
            ui.latitudeText,
            ui.onLatitudeChange,
            Modifier.weight(1f),
            enabled = ui.siteEditable
        )
        ObservatoryNumberField(
            stringResource(Res.string.polar_site_longitude),
            ui.longitudeText,
            ui.onLongitudeChange,
            Modifier.weight(1f),
            enabled = ui.siteEditable
        )
    }
    if (ui.moveControlsVisible) {
        if (ui.initialMove) {
            PolarParameterSwitch(
                stringResource(Res.string.polar_moves_east),
                ui.eastDirection,
                Modifier.fillMaxWidth(),
                enabled = ui.siteEditable
            ) { ui.onEastDirectionChange(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ObservatoryNumberField(
                    stringResource(Res.string.polar_move_distance),
                    ui.targetDistanceText,
                    ui.onTargetDistanceChange,
                    Modifier.weight(1f),
                    enabled = ui.siteEditable
                )
                ObservatoryNumberField(
                    stringResource(Res.string.polar_move_rate),
                    ui.moveRateText,
                    ui.onMoveRateChange,
                    Modifier.weight(1f),
                    enabled = ui.siteEditable
                )
            }
            if (!ui.motorAvailable && !ui.busy) {
                Text(stringResource(Res.string.polar_workflow_mount))
            }
        } else {
            Text(stringResource(Res.string.polar_workflow_adjust))
        }
        if (ui.refreshVisible) {
            PolarRefreshSelector(ui.automaticRefresh, ui.onRefreshMode)
            if (ui.toleranceVisible) {
                ObservatoryNumberField(
                    stringResource(Res.string.polar_adjust_tolerance),
                    ui.toleranceText,
                    ui.onToleranceChange,
                    Modifier.fillMaxWidth()
                )
            }
            ui.workflowAction?.let { action ->
                SharedPolarPrimaryActionButton(action, Modifier.testTag("polar-workflow-start"))
            }
        }
        if (ui.alignedVisible) {
            Text(stringResource(Res.string.polar_workflow_aligned))
        }
    }
}

@Composable
private fun SharedPolarPrimaryActionButton(action: PolarPrimaryActionUi, modifier: Modifier = Modifier) {
    var confirm by remember(action.confirmationDistance) { mutableStateOf(false) }
    Button(
        onClick = {
            if (action.requiresConfirmation) confirm = true else action.onClick()
        },
        enabled = action.enabled,
        modifier = modifier,
        shape = MaterialTheme.shapes.small
    ) {
        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(sharedPolarActionLabel(action.label)))
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            text = { Text(stringResource(Res.string.polar_confirm_motion, action.confirmationDistance)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirm = false
                        action.onClick()
                    },
                    enabled = action.enabled,
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(stringResource(Res.string.polar_start_auto))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) {
                    Text(stringResource(Res.string.polar_not_now))
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SharedPolarParameters(parameters: PolarParametersUi) {
    val site = parameters.site
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.polar_site_environment), style = MaterialTheme.typography.titleSmall)
        SolveParameterPair(
            first = { modifier ->
                SharedPolarField(
                    stringResource(Res.string.latitude_deg), site.latitudeText, site.enabled,
                    modifier.testTag("polar-latitude")
                ) { site.onLatitudeChange(it) }
            },
            second = { modifier ->
                SharedPolarField(
                    stringResource(Res.string.longitude_deg), site.longitudeText, site.enabled,
                    modifier.testTag("polar-longitude")
                ) { site.onLongitudeChange(it) }
            }
        )
        SolveParameterPair(
            first = { modifier ->
                SharedPolarField(
                    stringResource(Res.string.elevation_m), site.elevationText, site.enabled,
                    modifier.testTag("polar-elevation")
                ) { site.onElevationChange(it) }
            },
            second = { modifier ->
                SharedPolarField(
                    stringResource(Res.string.temperature_c), site.temperatureText, site.enabled,
                    modifier.testTag("polar-temperature")
                ) { site.onTemperatureChange(it) }
            }
        )
        SolveParameterPair(
            first = { modifier ->
                SharedPolarField(
                    stringResource(Res.string.pressure_hpa), site.pressureText, site.enabled,
                    modifier.testTag("polar-pressure")
                ) { site.onPressureChange(it) }
            },
            second = { modifier ->
                PolarParameterSwitch(
                    stringResource(Res.string.refraction),
                    site.refractionAdjustment,
                    modifier,
                    site.enabled
                ) { site.onRefractionChange(it) }
            }
        )
        site.phoneSiteText?.let {
            Text(stringResource(Res.string.phone_gps_value, it), fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline)
        }
        site.mountSiteText?.let {
            Text(stringResource(Res.string.mount_site_value, it), fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline)
        }
        site.siteMismatchText?.let {
            Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = site.onPhoneGps) { Text(stringResource(Res.string.phone_gps)) }
            TextButton(onClick = site.onReadMountSite, enabled = !site.mountBusy) {
                Text(stringResource(if (site.mountBusy) Res.string.mount_busy else Res.string.read_mount))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = site.onUseMountSite, enabled = site.mountSiteAvailable) {
                Text(stringResource(Res.string.mount_to_app))
            }
            TextButton(
                onClick = site.onSendPhoneSite,
                enabled = site.phoneSiteAvailable && !site.mountBusy
            ) {
                Text(stringResource(Res.string.phone_to_mount))
            }
        }
        HorizontalDivider()
        Text(stringResource(Res.string.polar_optics_settings), style = MaterialTheme.typography.titleSmall)
        SolveOpticsFields(
            focalLengthText = parameters.optics.focalLengthText,
            onFocalLengthChange = parameters.optics.onFocalLengthChange,
            selectedSensorId = parameters.optics.selectedSensorId,
            onSensorSelected = parameters.optics.onSensorSelected,
            pixelSizeText = parameters.optics.pixelSizeText,
            onPixelSizeChange = parameters.optics.onPixelSizeChange,
            sensors = parameters.optics.sensors,
            computedFovHeightDeg = parameters.optics.computedFovHeightDeg,
            enabled = parameters.optics.enabled,
            compact = true,
            automaticSensor = parameters.optics.automaticSensor
        )
        HorizontalDivider()
        Text(stringResource(Res.string.polar_axis_settings), style = MaterialTheme.typography.titleSmall)
        SolveParameterPair(
            first = { modifier ->
                PolarParameterSwitch(
                    stringResource(Res.string.manual), parameters.axis.manualMode,
                    modifier, parameters.axis.enabled
                ) { parameters.axis.onManualModeChange(it) }
            },
            second = { modifier ->
                PolarParameterSwitch(
                    stringResource(Res.string.east), parameters.axis.eastDirection,
                    modifier, parameters.axis.enabled
                ) { parameters.axis.onEastDirectionChange(it) }
            }
        )
        SolveParameterPair(
            first = { modifier ->
                SharedPolarField(
                    stringResource(Res.string.distance_deg), parameters.axis.targetDistanceText,
                    parameters.axis.enabled, modifier
                ) { parameters.axis.onTargetDistanceChange(it) }
            },
            second = { modifier ->
                SharedPolarField(
                    stringResource(Res.string.polar_move_rate_deg_sec), parameters.axis.moveRateText,
                    parameters.axis.enabled, modifier
                ) { parameters.axis.onMoveRateChange(it) }
            }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = parameters.axis.onMoveMount, enabled = parameters.axis.canMoveMount) {
                Text(stringResource(Res.string.move_ra))
            }
            OutlinedButton(onClick = parameters.axis.onStopMount, enabled = parameters.axis.mountBusy, shape = MaterialTheme.shapes.small) {
                Text(stringResource(Res.string.stop))
            }
        }
        if (parameters.axis.mountMoveStatus.isNotBlank()) {
            Text(parameters.axis.mountMoveStatus, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline)
        }
        HorizontalDivider()
        Text(stringResource(Res.string.polar_solve_settings), style = MaterialTheme.typography.titleSmall)
        SolveParameterPair(
            first = { modifier ->
                SharedPolarField(
                    stringResource(Res.string.polar_search_radius_deg), parameters.solve.searchRadiusText,
                    parameters.solve.enabled, modifier.testTag("polar-search-radius")
                ) { parameters.solve.onSearchRadiusChange(it) }
            },
            second = { modifier ->
                SharedPolarField(
                    stringResource(
                        if (parameters.solve.toleranceLabel == PolarToleranceLabel.ADJUSTMENT)
                            Res.string.polar_adjust_tolerance else Res.string.tolerance_arcmin
                    ),
                    parameters.solve.toleranceText,
                    parameters.solve.enabled,
                    modifier.testTag("polar-tolerance")
                ) { parameters.solve.onToleranceChange(it) }
            }
        )
        SolveParameterPair(
            first = { modifier ->
                PolarParameterSwitch(
                    stringResource(Res.string.polar_blind_retry), parameters.solve.blindFallback,
                    modifier, parameters.solve.enabled
                ) { parameters.solve.onBlindFallbackChange(it) }
            },
            second = { modifier ->
                PolarParameterSwitch(
                    stringResource(Res.string.polar_coordinate_hint), parameters.solve.useMountHint,
                    modifier.testTag("polar-mount-hint"), parameters.solve.enabled
                ) { parameters.solve.onUseMountHintChange(it) }
            }
        )
        if (parameters.solve.useMountHint && parameters.solve.mountCoordinatesText != null) {
            Text(
                parameters.solve.mountCoordinatesText,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun SharedPolarField(
    label: String,
    value: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onValueChange: (String) -> Unit
) {
    ObservatoryNumberField(
        label = label,
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SharedPolarSamples(
    samples: PolarSamplesUi,
    samplePreview: (@Composable (PolarSampleUi) -> Unit)?
) {
    var expanded by rememberSaveable(samples.initiallyExpanded, samples.showToggle) {
        mutableStateOf(if (samples.showToggle) samples.initiallyExpanded else true)
    }
    if (samples.showToggle) {
        TextButton(
            onClick = { expanded = !expanded },
            enabled = samples.toggleEnabled,
            modifier = Modifier.testTag("polar-sample-details")
        ) {
            Text(stringResource(Res.string.polar_sample_details))
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
        }
    }
    if (expanded || !samples.showToggle) {
        samples.detailResult?.let { SharedPolarErrorResultCard(it) }
        samples.cards.forEach { sample ->
            SharedPolarSampleCard(sample, samplePreview)
        }
        if (samples.showCalculate) {
            Button(
                onClick = samples.onCalculate,
                enabled = samples.calculateEnabled,
                modifier = Modifier.testTag("polar-calculate"),
                shape = MaterialTheme.shapes.small
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(Res.string.calculate))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SharedPolarSampleCard(
    sample: PolarSampleUi,
    samplePreview: (@Composable (PolarSampleUi) -> Unit)?
) {
    val clipboard = LocalClipboardManager.current
    var showLog by rememberSaveable(sample.index, sample.diagnostics) { mutableStateOf(false) }
    PolarMeasurementFrame(sample.index) {
        if (sample.phase == PolarSamplePhaseUi.CAPTURING || sample.phase == PolarSamplePhaseUi.SOLVING) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                stringResource(
                    if (sample.phase == PolarSamplePhaseUi.CAPTURING) Res.string.polar_wait_frame
                    else Res.string.solving
                )
            )
        }
        if (sample.available && samplePreview != null) {
            samplePreview(sample)
        } else if (sample.phase == PolarSamplePhaseUi.FAILED && !sample.available) {
            Text(stringResource(Res.string.polar_no_image_captured))
        }
        sample.solvedText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (sample.phase == PolarSamplePhaseUi.CANCELLED) {
            Text(stringResource(Res.string.polar_sample_cancelled))
        }
        if (sample.phase == PolarSamplePhaseUi.FAILED) {
            Text(sample.failureText.orEmpty(), color = MaterialTheme.colorScheme.error)
            sample.advice?.let {
                Text(stringResource(sharedPolarAdviceLabel(it)), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (sample.actionsVisible) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = sample.onViewImage,
                    enabled = sample.available,
                    modifier = Modifier.testTag("polar-view-${sample.index}"),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(stringResource(Res.string.polar_view_sample))
                }
                Button(
                    onClick = sample.onSolve,
                    enabled = sample.available && sample.actionsEnabled && !sample.solving,
                    modifier = Modifier.testTag("polar-retry-${sample.index}"),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(stringResource(Res.string.solve))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (sample.showRecapture) {
                    OutlinedButton(
                        onClick = sample.onRecapture,
                        enabled = sample.actionsEnabled,
                        modifier = Modifier.testTag("polar-recapture-${sample.index}"),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(stringResource(Res.string.polar_recapture_sample))
                    }
                }
                TextButton(
                    onClick = sample.onSelect,
                    enabled = sample.selectEnabled,
                    modifier = Modifier.testTag("polar-select-${sample.index}")
                ) {
                    Text(stringResource(Res.string.select))
                }
            }
            if (sample.showBlindRetry) {
                TextButton(
                    onClick = sample.onBlindRetry,
                    enabled = sample.available && sample.actionsEnabled
                ) {
                    Text(stringResource(Res.string.polar_retry_blind))
                }
            }
        }
        val diagnostics = sample.diagnostics
        if (!diagnostics.isNullOrBlank()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { showLog = !showLog },
                    modifier = Modifier.testTag("polar-log-${sample.index}")
                ) {
                    Text(stringResource(if (showLog) Res.string.hide_log else Res.string.show_log))
                }
                TextButton(onClick = { clipboard.setText(AnnotatedString(diagnostics)) }) {
                    Text(stringResource(Res.string.polar_copy_diagnostics))
                }
            }
            if (showLog) {
                SelectionContainer {
                    Text(diagnostics.take(64_000), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

@Composable
private fun SharedPolarErrorResultCard(result: PolarErrorResultUi) {
    ObservatoryCard(title = stringResource(Res.string.result)) {
        PolarResultRow(stringResource(Res.string.axis_azimuth), result.axisAzimuthText)
        PolarResultRow(stringResource(Res.string.axis_altitude), result.axisAltitudeText)
        PolarResultRow(stringResource(Res.string.altitude), result.altitudeErrorText)
        PolarResultRow(stringResource(Res.string.azimuth), result.azimuthErrorText)
        PolarResultRow(stringResource(Res.string.total), result.totalErrorText)
        result.initialErrorText?.let {
            PolarResultRow(stringResource(Res.string.polar_initial_error), it)
        }
        result.warnings.forEach { warning ->
            val text = when (warning.kind) {
                PolarWarningKind.DECLINATION_SPREAD ->
                    stringResource(Res.string.polar_warn_dec_spread, warning.value.orEmpty())
                PolarWarningKind.INITIAL_LARGE -> stringResource(Res.string.polar_warn_error_large)
                PolarWarningKind.INITIAL_HUGE -> stringResource(Res.string.polar_warn_error_huge)
                PolarWarningKind.NEAR_EAST_WEST ->
                    stringResource(Res.string.polar_warn_east_west, warning.value.orEmpty())
            }
            Text(text, fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
        }
        if (result.qualityWarning) {
            Text(stringResource(Res.string.polar_quality_warning),
                color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun SharedPolarSolveSummaryCard(summary: PolarSolveSummaryUi) {
    ObservatoryCard(
        title = stringResource(Res.string.observatory_polar_result),
        subtitle = summary.status
    ) {
        ObservatoryItemLine(
            stringResource(Res.string.observatory_polar_status),
            summary.status + (summary.message?.takeIf(String::isNotBlank)?.let { " · $it" } ?: ""),
            valueColor = if (summary.status.equals("READY", true)) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface
        )
        if (summary.matchedStars <= 0 && summary.status.equals("IDLE", true)) {
            Text(
                stringResource(Res.string.observatory_solve_no_result),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryMetric(
                    label = stringResource(Res.string.observatory_solve_stars),
                    value = summary.matchedStars.toString(),
                    modifier = Modifier.weight(1f)
                )
                ObservatoryMetric(
                    label = stringResource(Res.string.observatory_solve_elapsed),
                    value = "${summary.elapsedMs} ms",
                    modifier = Modifier.weight(1f)
                )
                ObservatoryMetric(
                    label = stringResource(Res.string.observatory_solve_confidence),
                    value = summary.confidenceText ?: "--",
                    modifier = Modifier.weight(1f)
                )
            }
        }
        summary.centerText?.let {
            ObservatoryItemLine(stringResource(Res.string.observatory_solve_center), it)
        }
        summary.fieldText?.let {
            ObservatoryItemLine(stringResource(Res.string.observatory_solve_field), it)
        }
        summary.scaleText?.let {
            ObservatoryItemLine(stringResource(Res.string.observatory_solve_scale), it)
        }
        summary.residualText?.let {
            ObservatoryItemLine(stringResource(Res.string.observatory_solve_residual), it)
        }
        summary.rotationText?.let {
            ObservatoryItemLine(stringResource(Res.string.observatory_solve_rotation), it)
        }
        summary.measuredFocalText?.let {
            ObservatoryItemLine(stringResource(Res.string.observatory_solve_measured_focal), it)
        }
    }
}

private fun sharedPolarActionLabel(label: PolarActionLabel): StringResource = when (label) {
    PolarActionLabel.START_AUTO -> Res.string.polar_start_auto
    PolarActionLabel.START_ADJUSTMENT -> Res.string.polar_start_adjustment
    PolarActionLabel.REFRESH_ONCE -> Res.string.polar_refresh_once
    PolarActionLabel.START_UPDATES -> Res.string.polar_refresh_start
    PolarActionLabel.CONTINUE -> Res.string.polar_continue
    PolarActionLabel.RESTART -> Res.string.polar_restart
    PolarActionLabel.RUN_TPPA -> Res.string.run_tppa
    PolarActionLabel.RUNNING -> Res.string.running
}

private fun sharedPolarStopLabel(label: PolarStopLabel): StringResource = when (label) {
    PolarStopLabel.STOP -> Res.string.stop
    PolarStopLabel.ABANDON_SOLVE_RETRY -> Res.string.polar_abandon_solve_retry
    PolarStopLabel.STOP_ALIGNMENT -> Res.string.polar_workflow_stop
}

private fun sharedPolarResetLabel(label: PolarResetLabel): StringResource = when (label) {
    PolarResetLabel.START_AGAIN_HERE -> Res.string.polar_restart
    PolarResetLabel.CLEAR_SAMPLES -> Res.string.polar_axis_reset
}

private fun sharedPolarAdviceLabel(advice: PolarSampleAdviceUi): StringResource = when (advice) {
    PolarSampleAdviceUi.CAPTURE -> Res.string.polar_capture_advice
    PolarSampleAdviceUi.OPTICS -> Res.string.polar_optics_advice
    PolarSampleAdviceUi.STARS -> Res.string.polar_stars_advice
    PolarSampleAdviceUi.DATABASE -> Res.string.polar_database_advice
    PolarSampleAdviceUi.TIMEOUT -> Res.string.polar_timeout_advice
    PolarSampleAdviceUi.SOLVE -> Res.string.polar_solve_advice
}
