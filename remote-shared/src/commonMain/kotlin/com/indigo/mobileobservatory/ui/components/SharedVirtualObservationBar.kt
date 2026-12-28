@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.model.ObservatoryVirtualObservationActions
import com.indigo.mobileobservatory.ui.model.ObservatoryVirtualObservationUi
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/**
 * One virtual-observation overlay/bar for Android local, Android remote and Web.
 * Host/Rust state stays authoritative. Actions are disabled for viewers.
 */
@Composable
fun SharedVirtualObservationBar(
    state: ObservatoryVirtualObservationUi,
    canControl: Boolean,
    actions: ObservatoryVirtualObservationActions,
    captureOverlay: Boolean = false,
    expansion: MutableState<Boolean>? = null,
    refreshState: (() -> ObservatoryVirtualObservationUi?)? = null,
    modifier: Modifier = Modifier
) {
    val expandedState = expansion ?: remember(state.active, state.busy, captureOverlay) { mutableStateOf(false) }
    var expanded by expandedState

    var refreshed by remember { mutableStateOf(state) }
    LaunchedEffect(state) { refreshed = state }
    LaunchedEffect(expanded, refreshState, state.active) {
        if (!expanded || refreshState == null) return@LaunchedEffect
        while (true) {
            refreshed = refreshState() ?: break
            delay(500)
        }
    }
    val current = if (refreshState != null && expanded) refreshed else state
    val active = current.active
    val enabled = canControl && active && !current.busy
    var fine by remember(active) { mutableStateOf(false) }
    var largePoleOffset by remember(active) { mutableStateOf(false) }
    var eastDeg by remember(active) { mutableStateOf(current.eastDeg) }
    var upDeg by remember(active) { mutableStateOf(current.upDeg) }
    var starsVisible by remember(active) { mutableStateOf(current.starsVisible) }
    var failedQueued by remember(active) { mutableStateOf(current.failedSolvesRemaining > 0) }
    var backlashMs by remember(active) { mutableStateOf(current.decBacklashMs) }
    LaunchedEffect(current.eastDeg, current.upDeg) {
        eastDeg = current.eastDeg
        upDeg = current.upDeg
    }
    LaunchedEffect(current.starsVisible) { starsVisible = current.starsVisible }
    LaunchedEffect(current.failedSolvesRemaining) {
        if (current.failedSolvesRemaining > 0) failedQueued = true
    }
    LaunchedEffect(current.decBacklashMs) { backlashMs = current.decBacklashMs }
    val step = if (fine) 1.0 / 60.0 else 0.1

    ObservatoryPopupBackHandler(enabled = captureOverlay && expanded) { expanded = false }
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = if (captureOverlay) MaterialTheme.shapes.medium else RectangleShape,
        modifier = modifier.testTag("virtual-banner")
    ) {
        Column(
            if (captureOverlay) Modifier.widthIn(max = 340.dp)
            else Modifier.fillMaxWidth().padding(horizontal = 8.dp)
        ) {
            if (captureOverlay) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.weight(1f, fill = false).testTag("virtual-controls"),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text(
                            stringResource(Res.string.capture_virtual_compact_badge),
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            if (expanded) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown,
                            stringResource(Res.string.virtual_controls),
                            Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = actions::stopVirtualObservation,
                        enabled = canControl && !current.busy,
                        modifier = Modifier.testTag("virtual-stop")
                    ) {
                        Icon(
                            Icons.Default.Close,
                            stringResource(Res.string.capture_virtual_stop),
                            Modifier.size(18.dp)
                        )
                    }
                }
            } else {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val compact = maxWidth < 320.dp * LocalDensity.current.fontScale
                    val controls = stringResource(Res.string.virtual_controls)
                    val exit = stringResource(Res.string.capture_virtual_stop)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(
                                if (current.busy) Res.string.capture_virtual_busy
                                else Res.string.capture_virtual_badge
                            ),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = if (compact) 1 else 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (compact) {
                            IconButton(
                                onClick = { expanded = !expanded },
                                enabled = active,
                                modifier = Modifier.testTag("virtual-controls")
                            ) {
                                Icon(Icons.Default.Tune, controls)
                            }
                            IconButton(
                                onClick = actions::stopVirtualObservation,
                                enabled = canControl && !current.busy,
                                modifier = Modifier.testTag("virtual-stop")
                            ) {
                                Icon(Icons.Default.Close, exit)
                            }
                        } else {
                            TextButton(
                                onClick = { expanded = !expanded },
                                enabled = active,
                                modifier = Modifier.testTag("virtual-controls")
                            ) { Text(controls) }
                            TextButton(
                                onClick = actions::stopVirtualObservation,
                                enabled = canControl && !current.busy,
                                modifier = Modifier.testTag("virtual-stop")
                            ) { Text(exit) }
                        }
                    }
                }
            }

            current.message?.takeIf(String::isNotBlank)?.let { message ->
                Text(
                    message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (!canControl && active) {
                Text(
                    stringResource(Res.string.capture_virtual_read_only_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            if (expanded && active) {
                Column(
                    if (captureOverlay) Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)
                    else Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        stringResource(
                            Res.string.capture_virtual_errors,
                            formatDecimal(eastDeg * 60.0, 1),
                            formatDecimal(upDeg * 60.0, 1)
                        ),
                        style = MaterialTheme.typography.labelSmall
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = {
                                largePoleOffset = !largePoleOffset
                                val newEast = if (largePoleOffset) 0.8 else 0.08
                                val newUp = if (largePoleOffset) 0.6 else 0.06
                                eastDeg = newEast
                                upDeg = newUp
                                actions.setVirtualPoleError(newEast, newUp)
                            },
                            enabled = enabled,
                            modifier = Modifier.testTag("virtual-polar-preset")
                        ) {
                            Text(stringResource(
                                if (largePoleOffset) Res.string.capture_virtual_preset_small
                                else Res.string.capture_virtual_preset_large
                            ))
                        }
                        listOf(
                            Triple(Res.string.capture_virtual_east, step, 0.0),
                            Triple(Res.string.capture_virtual_west, -step, 0.0),
                            Triple(Res.string.capture_virtual_up, 0.0, step),
                            Triple(Res.string.capture_virtual_down, 0.0, -step)
                        ).forEachIndexed { index, action ->
                            OutlinedButton(
                                onClick = {
                                    eastDeg += action.second
                                    upDeg += action.third
                                    actions.adjustVirtualPole(action.second, action.third)
                                },
                                enabled = enabled,
                                modifier = Modifier.testTag("virtual-adjust-$index"),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(stringResource(action.first))
                            }
                        }
                        TextButton(
                            onClick = { fine = !fine },
                            enabled = enabled
                        ) {
                            Text(stringResource(
                                if (fine) Res.string.capture_virtual_step_coarse
                                else Res.string.capture_virtual_step_fine
                            ))
                        }
                        TextButton(
                            onClick = {
                                starsVisible = !starsVisible
                                actions.setVirtualStarsVisible(starsVisible)
                            },
                            enabled = enabled,
                            modifier = Modifier.testTag("virtual-stars")
                        ) {
                            Text(stringResource(
                                if (starsVisible) Res.string.capture_virtual_hide_stars
                                else Res.string.capture_virtual_show_stars
                            ))
                        }
                        TextButton(
                            onClick = {
                                failedQueued = true
                                actions.queueVirtualFailedSolve()
                            },
                            enabled = enabled,
                            modifier = Modifier.testTag("virtual-fail-solve")
                        ) {
                            Text(stringResource(
                                if (failedQueued) Res.string.capture_virtual_fail_queued
                                else Res.string.capture_virtual_fail_solve
                            ))
                        }
                        TextButton(
                            onClick = {
                                backlashMs = if (backlashMs == 1800) 3000 else 1800
                                actions.setVirtualDecBacklash(backlashMs)
                            },
                            enabled = enabled
                        ) {
                            Text(stringResource(Res.string.capture_virtual_backlash, backlashMs))
                        }
                    }
                }
            }
        }
    }
}
