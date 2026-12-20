package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.ObservatoryToggleRow
import com.indigo.mobileobservatory.ui.components.formatDec
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.components.formatRa
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryPlateSolveUi
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

enum class ObservatorySolveBlocker {
    DISCONNECTED, READ_ONLY, UNSUPPORTED, NO_CAMERA, BUSY, RECORDING
}

enum class ObservatoryPushToSolveState {
    IDLE, SOLVING, READY, FAILED, CANCELLED
}

enum class ObservatoryPushToFailure {
    UNCONFIRMED, TIMEOUT, SUPERSEDED, LOST_CONTROL
}

data class ObservatoryPushToScope(
    val sessionKey: Long?,
    val controlEpoch: Long,
    val pageId: Int?,
    val targetKey: String
)

data class ObservatoryPushToNotice(
    val message: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null
)

data class ObservatoryPushToResultUi(
    val state: ObservatoryPushToSolveState = ObservatoryPushToSolveState.IDLE,
    val timeText: String? = null,
    val raDeg: Double? = null,
    val decDeg: Double? = null,
    val fieldWidthDeg: Double? = null,
    val fieldHeightDeg: Double? = null,
    val rotationDeg: Double? = null,
    val matchedStars: Int? = null,
    val residualDeg: Double? = null,
    val elapsedMs: Long? = null,
    val separationText: String? = null,
    val inExposure: Boolean = false,
    val message: String? = null,
    val errorDetail: String? = null,
    val fresh: Boolean = true,
    val staleReason: String? = null
) {
    val hasResult: Boolean
        get() = state == ObservatoryPushToSolveState.READY ||
            state == ObservatoryPushToSolveState.FAILED ||
            state == ObservatoryPushToSolveState.CANCELLED ||
            raDeg != null || decDeg != null || separationText != null || message != null
}

fun ObservatoryPlateSolveUi.toPushToResultUi(): ObservatoryPushToResultUi {
    val solveState = when {
        status.equals("READY", true) -> ObservatoryPushToSolveState.READY
        status.equals("FAILED", true) -> ObservatoryPushToSolveState.FAILED
        status.equals("CANCELLED", true) -> ObservatoryPushToSolveState.CANCELLED
        status.equals("SOLVING", true) || status.equals("CAPTURING", true) ->
            ObservatoryPushToSolveState.SOLVING
        else -> ObservatoryPushToSolveState.IDLE
    }
    return ObservatoryPushToResultUi(
        state = solveState,
        raDeg = raDeg,
        decDeg = decDeg,
        fieldWidthDeg = fovWidthDeg,
        fieldHeightDeg = fovHeightDeg,
        rotationDeg = rotationDeg,
        matchedStars = matchedStars.takeIf { solveState == ObservatoryPushToSolveState.READY },
        residualDeg = rmsResidualDeg,
        elapsedMs = elapsedMs.takeIf { it > 0L },
        message = message,
        fresh = solveState == ObservatoryPushToSolveState.READY
    )
}

/** Formats position components before Compose resource substitution. */
internal fun observatoryPushToPositionArguments(
    raDeg: Double?,
    decDeg: Double?
): Pair<String, String>? {
    if (raDeg == null || decDeg == null) return null
    return formatDecimal(raDeg / 15.0, 3) to formatDecimal(decDeg, 2)
}

/** Shared plate-solve gate for push-to and pointing measurement. */
fun ObservatorySessionUi.solveBlocker(ownRequestInProgress: Boolean = false): ObservatorySolveBlocker? = when {
    !connected -> ObservatorySolveBlocker.DISCONNECTED
    !canControl -> ObservatorySolveBlocker.READ_ONLY
    !capabilities.plateSolve -> ObservatorySolveBlocker.UNSUPPORTED
    !camera.connected -> ObservatorySolveBlocker.NO_CAMERA
    plateSolve.status.equals("SOLVING", true) || plateSolve.status.equals("CAPTURING", true) ->
        if (ownRequestInProgress) null else ObservatorySolveBlocker.BUSY
    camera.recording.active || camera.recording.finalizing -> ObservatorySolveBlocker.RECORDING
    else -> null
}

fun ObservatorySessionUi.plateSolveInProgress(): Boolean =
    plateSolve.status.equals("SOLVING", true) || plateSolve.status.equals("CAPTURING", true)

@Composable
fun ObservatorySolveBlocker.message(): String = stringResource(when (this) {
    ObservatorySolveBlocker.DISCONNECTED -> Res.string.observatory_pointing_blocked_disconnected
    ObservatorySolveBlocker.READ_ONLY -> Res.string.observatory_pointing_blocked_read_only
    ObservatorySolveBlocker.UNSUPPORTED -> Res.string.observatory_pointing_blocked_capability
    ObservatorySolveBlocker.NO_CAMERA -> Res.string.observatory_pointing_blocked_camera
    ObservatorySolveBlocker.BUSY -> Res.string.observatory_pointing_blocked_busy
    ObservatorySolveBlocker.RECORDING -> Res.string.observatory_pointing_blocked_recording
})

/**
 * Tracks one push-to solve request by its Host sequence number. Results from a prior
 * calibration or an earlier target are never accepted by a newly opened task.
 */
@Stable
class ObservatoryPushToRequestTracker(val scope: ObservatoryPushToScope? = null) {
    var generation by mutableLongStateOf(0L)
        private set
    var pending by mutableStateOf(false)
        private set
    var expectedSequence by mutableStateOf<Long?>(null)
        private set
    var settledSequence by mutableStateOf<Long?>(null)
        private set
    var failureMessage by mutableStateOf<String?>(null)
        private set
    var failure by mutableStateOf<ObservatoryPushToFailure?>(null)
        private set

    fun begin(): Long {
        generation += 1L
        pending = true
        expectedSequence = null
        settledSequence = null
        failure = null
        failureMessage = null
        return generation
    }

    fun dispatched(generation: Long, sequence: Long) {
        if (generation != this.generation || !pending || sequence <= 0L) return
        expectedSequence = sequence
    }

    fun observe(sequence: Long, status: String) {
        if (!pending) return
        val expected = expectedSequence ?: return
        if (sequence < expected) return
        if (sequence > expected) {
            fail(generation, ObservatoryPushToFailure.SUPERSEDED)
            return
        }
        if (!isTerminalSolveStatus(status)) return
        pending = false
        settledSequence = sequence
    }

    fun timeout(generation: Long) {
        if (generation != this.generation || !pending) return
        fail(generation, ObservatoryPushToFailure.TIMEOUT)
    }

    fun invalidate(reason: ObservatoryPushToFailure = ObservatoryPushToFailure.LOST_CONTROL) {
        if (pending) fail(generation, reason)
    }

    fun fail(
        generation: Long,
        reason: ObservatoryPushToFailure,
        message: String? = null
    ) {
        if (generation != this.generation) return
        pending = false
        expectedSequence = null
        settledSequence = null
        failure = reason
        failureMessage = message?.takeIf(String::isNotBlank)
    }

    fun matches(sequence: Long, status: String): Boolean =
        settledSequence != null && settledSequence == sequence &&
            isTerminalSolveStatus(status)

    fun acceptsScope(candidate: ObservatoryPushToScope?): Boolean =
        scope == null || candidate == scope
}

private fun isTerminalSolveStatus(status: String): Boolean =
    status.equals("READY", true) || status.equals("FAILED", true) ||
        status.equals("CANCELLED", true)

@Composable
fun ObservatoryPushToFailure?.message(fallback: String? = null): String? = when (this) {
    ObservatoryPushToFailure.UNCONFIRMED -> stringResource(Res.string.observatory_push_to_unconfirmed)
    ObservatoryPushToFailure.TIMEOUT -> stringResource(Res.string.observatory_push_to_timeout)
    ObservatoryPushToFailure.SUPERSEDED -> stringResource(Res.string.observatory_push_to_superseded)
    ObservatoryPushToFailure.LOST_CONTROL -> stringResource(Res.string.observatory_push_to_lost_control)
    null -> fallback
}

/**
 * Shared request lifecycle: matching Host sequence, finite confirmation/result windows,
 * supersession and control loss. A timeout never sends a cancel command to the Host.
 */
@Composable
fun ObservatoryTrackPushToRequest(
    tracker: ObservatoryPushToRequestTracker,
    plate: ObservatoryPlateSolveUi,
    canControl: Boolean
) {
    LaunchedEffect(tracker, plate.sequence, plate.status, tracker.pending, tracker.expectedSequence) {
        if (tracker.pending && tracker.expectedSequence != null) {
            tracker.observe(plate.sequence, plate.status)
        }
    }
    LaunchedEffect(tracker, tracker.pending, tracker.expectedSequence, tracker.generation) {
        if (!tracker.pending) return@LaunchedEffect
        val generation = tracker.generation
        val expected = tracker.expectedSequence
        delay(if (expected == null) 8_000L else 120_000L)
        if (tracker.generation == generation && tracker.pending) {
            if (expected == null) {
                tracker.fail(generation, ObservatoryPushToFailure.UNCONFIRMED)
            } else {
                tracker.timeout(generation)
            }
        }
    }
    LaunchedEffect(tracker, canControl) {
        if (!canControl) tracker.invalidate(ObservatoryPushToFailure.LOST_CONTROL)
    }
}

/** Sends the real capture-and-solve action only while the shared gate allows it. */
fun ObservatoryActions.requestCurrentFrameSolve(
    state: ObservatorySessionUi,
    focalLengthMm: Double? = null,
    pixelSizeUm: Double? = null,
    blindFallback: Boolean = false,
    searchRadiusDeg: Double? = null,
    onStarted: (Long) -> Unit = {},
    onUnconfirmed: (String?) -> Unit = {}
) {
    if (state.solveBlocker() != null) {
        onUnconfirmed(null)
        return
    }
    tasks.captureAndSolveCurrentFrameForPushTo(
        focalLengthMm = focalLengthMm ?: state.plateSolve.hints.focalLengthMm,
        pixelSizeUm = pixelSizeUm ?: state.plateSolve.hints.pixelSizeUm,
        blindFallback = blindFallback,
        searchRadiusDeg = searchRadiusDeg,
        useMountHint = state.mount.connected && state.mount.canReadCoordinates,
        onStarted = onStarted,
        onUnconfirmed = onUnconfirmed
    )
}

/** Shared push-to task scaffold used by native phone/auxiliary pages and both main-camera pages. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ObservatoryPushToTaskScaffold(
    title: String,
    onBack: () -> Unit,
    onChooseTarget: (() -> Unit)?,
    chooseTargetLabel: String,
    onSettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
    notice: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit
) {
    val background = MaterialTheme.colorScheme.background
    val foreground = MaterialTheme.colorScheme.onBackground
    val chooseTargetAction = onChooseTarget
    val settingsAction = onSettings
    Scaffold(
        modifier = modifier,
        containerColor = background,
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = background,
                        titleContentColor = foreground,
                        navigationIconContentColor = foreground,
                        actionIconContentColor = foreground
                    ),
                    title = {
                        Text(
                            title,
                            maxLines = 1,
                            fontWeight = FontWeight.Bold,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("push-task-target")
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Default.ArrowBack, stringResource(Res.string.observatory_back))
                        }
                    },
                    actions = {
                        if (chooseTargetAction != null) TextButton(onClick = chooseTargetAction) {
                            Text(chooseTargetLabel, color = foreground)
                        }
                        if (settingsAction != null) IconButton(
                            onClick = settingsAction,
                            modifier = Modifier.testTag("push-settings")
                        ) {
                            Icon(Icons.Default.Settings, stringResource(Res.string.observatory_settings))
                        }
                    }
                )
                notice?.invoke()
            }
        },
        content = content
    )
}

@Composable
fun ObservatoryPushToTargetCard(
    target: ObservatoryTargetUi?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    ObservatoryCard(
        modifier = modifier,
        title = stringResource(Res.string.observatory_sky_selected)
    ) {
        Text(
            target?.name ?: stringResource(Res.string.observatory_sky_no_target),
            style = MaterialTheme.typography.titleMedium
        )
        if (target != null) {
            if (target.hasPosition) {
                Text(
                    "${formatRa(target.raHours)} · ${formatDec(target.decDegrees)} · ${target.frame}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    stringResource(Res.string.observatory_push_to_no_position),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
        if (onClick != null) {
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_push_to_change_target),
                onClick = onClick,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
internal fun ObservatorySolveOptionsCard(
    focalText: String,
    onFocalChange: (String) -> Unit,
    pixelText: String,
    onPixelChange: (String) -> Unit,
    radiusText: String,
    onRadiusChange: (String) -> Unit,
    blindFallback: Boolean,
    onBlindChange: (Boolean) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    ObservatoryCard(
        modifier = modifier,
        title = stringResource(Res.string.observatory_push_to_advanced)
    ) {
        SolveParameterPair(
            first = { fieldModifier ->
                OutlinedTextField(
                    value = focalText,
                    onValueChange = onFocalChange,
                    label = { Text(stringResource(Res.string.observatory_solve_focal_length_mm)) },
                    singleLine = true,
                    enabled = enabled,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = fieldModifier.testTag("push-to-focal")
                )
            },
            second = { fieldModifier ->
                OutlinedTextField(
                    value = pixelText,
                    onValueChange = onPixelChange,
                    label = { Text(stringResource(Res.string.observatory_solve_sensor_pixel_size_um)) },
                    singleLine = true,
                    enabled = enabled,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = fieldModifier.testTag("push-to-pixel")
                )
            }
        )
        OutlinedTextField(
            value = radiusText,
            onValueChange = onRadiusChange,
            label = { Text(stringResource(Res.string.observatory_push_to_search_radius)) },
            singleLine = true,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth().testTag("push-to-radius")
        )
        ObservatoryToggleRow(
            label = stringResource(Res.string.observatory_push_to_blind_fallback),
            checked = blindFallback,
            onCheckedChange = onBlindChange,
            enabled = enabled
        )
    }
}

/** Shared expanded layout for the main-camera push guide. */
@Composable
fun ObservatoryPushToExpandedGuide(
    modifier: Modifier = Modifier,
    chart: @Composable (Modifier) -> Unit,
    actions: @Composable () -> Unit
) {
    BoxWithConstraints(modifier.testTag("push-expanded-guide")) {
        val wide = maxWidth >= 520.dp && maxWidth > maxHeight
        val chartHeight = (maxHeight * if (wide) 0.70f else 0.65f).coerceAtLeast(128.dp)
        if (wide) Row(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(2f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                chart(Modifier.fillMaxWidth().height(chartHeight))
            }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                actions()
            }
        } else Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            chart(Modifier.fillMaxWidth().height(chartHeight))
            actions()
        }
    }
}

@Composable
fun ObservatoryPushToResultCard(
    result: ObservatoryPushToResultUi,
    modifier: Modifier = Modifier
) {
    if (!result.hasResult) return
    ObservatoryCard(
        modifier = modifier,
        title = stringResource(Res.string.observatory_solve_result)
    ) {
        result.timeText?.takeIf(String::isNotBlank)?.let {
            Text(
                stringResource(Res.string.observatory_push_to_last_exposure, it),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        result.separationText?.takeIf(String::isNotBlank)?.let {
            Text(
                stringResource(Res.string.observatory_push_to_separation, it),
                style = MaterialTheme.typography.bodyMedium
            )
        }
        if (result.inExposure) {
            Text(
                stringResource(Res.string.observatory_push_to_field_hit),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        observatoryPushToPositionArguments(result.raDeg, result.decDeg)?.let { (raText, decText) ->
            Text(
                stringResource(
                    Res.string.observatory_push_to_position,
                    raText,
                    decText
                ),
                style = MaterialTheme.typography.bodyMedium
            )
        }
        if (result.fieldWidthDeg != null && result.fieldHeightDeg != null) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_field),
                "${formatDecimal(result.fieldWidthDeg, 3)}° × ${formatDecimal(result.fieldHeightDeg, 3)}°"
            )
        }
        result.rotationDeg?.let {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_rotation),
                "${formatDecimal(it, 2)}°"
            )
        }
        result.matchedStars?.takeIf { it > 0 }?.let {
            ObservatoryItemLine(stringResource(Res.string.observatory_solve_stars), it.toString())
        }
        result.residualDeg?.let {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_residual),
                "${formatDecimal(it * 3600.0, 2)}″"
            )
        }
        result.elapsedMs?.takeIf { it > 0L }?.let {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_elapsed),
                "${formatDecimal(it / 1000.0, 1)} s"
            )
        }
        if (!result.fresh) {
            result.staleReason?.takeIf(String::isNotBlank)?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        result.message?.takeIf(String::isNotBlank)?.let {
            Text(
                it,
                color = if (result.state == ObservatoryPushToSolveState.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                style = MaterialTheme.typography.bodySmall
            )
        }
        result.errorDetail?.takeIf(String::isNotBlank)?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun ObservatoryPushToStatusPanel(
    result: ObservatoryPushToResultUi,
    blockers: List<ObservatoryPushToNotice>,
    notices: List<ObservatoryPushToNotice>,
    solving: Boolean,
    canSolve: Boolean,
    onSolve: () -> Unit,
    onCancelSolve: (() -> Unit)?,
    solveLabel: String?,
    emptyHint: String?,
    solveTestTag: String,
    mountControls: (@Composable () -> Unit)?
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val blockerHasAction = blockers.any { it.onAction != null }
        blockers.forEach { blocker ->
            Text(
                blocker.message,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
            val action = blocker.onAction
            val label = blocker.actionLabel
            if (action != null && label != null) {
                TextButton(onClick = action) { Text(label) }
            }
        }
        notices.forEach { notice ->
            Text(
                notice.message,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            val action = notice.onAction
            val label = notice.actionLabel
            if (action != null && label != null) {
                TextButton(onClick = action) { Text(label) }
            }
        }
        if (solving) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                stringResource(Res.string.observatory_push_to_solving),
                style = MaterialTheme.typography.bodySmall
            )
            if (onCancelSolve != null) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.cancel),
                    onClick = onCancelSolve,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Text(
                    stringResource(Res.string.observatory_push_to_cancel_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else if (!blockerHasAction) {
            ObservatoryActionButton(
                text = solveLabel ?: stringResource(
                    if (result.hasResult) Res.string.observatory_push_to_retake
                    else Res.string.observatory_push_to_capture
                ),
                onClick = onSolve,
                enabled = canSolve && blockers.isEmpty(),
                tone = ObservatoryButtonTone.PRIMARY,
                modifier = Modifier.fillMaxWidth().testTag(solveTestTag)
            )
        }
        if (!solving && result.state == ObservatoryPushToSolveState.IDLE && blockers.isEmpty() &&
            emptyHint != null
        ) {
            Text(
                emptyHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        mountControls?.invoke()
    }
}

/**
 * The shared main-camera push-to page. Native supplies phone/optics/site callbacks and
 * chart, while remote supplies Host solve/target callbacks. Buttons, blockers, settings
 * state, cancel/retake behavior and results are identical.
 */
@Composable
fun ObservatoryMainCameraPushToScreen(
    title: String,
    result: ObservatoryPushToResultUi,
    blockers: List<ObservatoryPushToNotice>,
    onBack: () -> Unit,
    onSolve: () -> Unit,
    modifier: Modifier = Modifier,
    solving: Boolean = false,
    canSolve: Boolean = true,
    onChangeTarget: (() -> Unit)? = null,
    changeTargetLabel: String? = null,
    onCancelSolve: (() -> Unit)? = null,
    onOpenSite: (() -> Unit)? = null,
    siteLabel: String? = null,
    onOpenOptics: (() -> Unit)? = null,
    opticsLabel: String? = null,
    solveLabel: String? = null,
    notices: List<ObservatoryPushToNotice> = emptyList(),
    emptyHint: String? = null,
    chartLabel: String? = null,
    showSettings: Boolean = true,
    settingsContent: (@Composable () -> Unit)? = null,
    chart: (@Composable (Modifier, (() -> Unit)?) -> Unit)? = null,
    chartVisible: Boolean = true,
    mountControls: (@Composable () -> Unit)? = null,
    notice: (@Composable () -> Unit)? = null,
    solveTestTag: String = "push-to-solve",
    onSettingsOpenChange: (Boolean) -> Unit = {}
) {
    var settings by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(settings) { onSettingsOpenChange(settings) }
    fun closePanels(): Boolean {
        if (expanded) {
            expanded = false
            return true
        }
        if (settings) {
            settings = false
            onSettingsOpenChange(false)
            return true
        }
        return false
    }
    fun handleBack() {
        if (!closePanels()) onBack()
    }
    ObservatoryPopupBackHandler(enabled = settings || expanded) { closePanels() }
    val scaffoldTitle = title.ifBlank { stringResource(Res.string.observatory_find_with_scope) }
    val chooseTargetAction: (() -> Unit)? = onChangeTarget?.let { action ->
        {
            closePanels()
            action()
        }
    }
    val chartContent = chart
    val settingsAction: (() -> Unit)? = if (showSettings) {
        {
            expanded = false
            settings = !settings
            onSettingsOpenChange(settings)
        }
    } else null
    val statusContent: @Composable () -> Unit = {
        ObservatoryPushToStatusPanel(
            result = result,
            blockers = blockers,
            notices = notices,
            solving = solving,
            canSolve = canSolve,
            onSolve = onSolve,
            onCancelSolve = onCancelSolve,
            solveLabel = solveLabel,
            emptyHint = emptyHint,
            solveTestTag = solveTestTag,
            mountControls = mountControls
        )
        ObservatoryPushToResultCard(result)
    }
    ObservatoryPushToTaskScaffold(
        title = scaffoldTitle,
        onBack = ::handleBack,
        onChooseTarget = chooseTargetAction,
        chooseTargetLabel = changeTargetLabel ?: stringResource(Res.string.observatory_push_to_change_target),
        onSettings = settingsAction,
        modifier = modifier,
        notice = notice
    ) { padding ->
        if (expanded && !settings && chartContent != null && chartVisible) {
            ObservatoryPushToExpandedGuide(
                modifier = Modifier.padding(padding).fillMaxSize(),
                chart = { chartModifier -> chartContent(chartModifier, null) },
                actions = statusContent
            )
        } else {
            Column(
                modifier = Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (settings) {
                    settingsContent?.invoke()
                    onOpenOptics?.let { action ->
                        TextButton(onClick = action) {
                            Text(opticsLabel ?: stringResource(Res.string.observatory_push_to_main_optics))
                        }
                    }
                    onOpenSite?.let { action ->
                        TextButton(onClick = action) {
                            Text(siteLabel ?: stringResource(Res.string.wf_observer_site))
                        }
                    }
                    result.errorDetail?.takeIf(String::isNotBlank)?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    if (chartContent != null && chartVisible) {
                        if (!chartLabel.isNullOrBlank()) {
                            Text(
                                chartLabel,
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        chartContent(Modifier.fillMaxWidth().height(220.dp)) { expanded = true }
                    }
                    statusContent()
                }
            }
        }
    }
}

@Composable
fun ObservatoryUnsupportedPushToScreen(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    ObservatoryPushToTaskScaffold(
        title = title,
        onBack = onBack,
        onChooseTarget = null,
        chooseTargetLabel = "",
        onSettings = null,
        modifier = modifier
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                stringResource(Res.string.observatory_pointing_unsupported_source),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
