@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.ObservatoryVirtualObservationActions
import com.indigo.mobileobservatory.ui.model.ObservatoryVirtualObservationUi
import org.jetbrains.compose.resources.stringResource

/** The shared preview menu offers Start only while an authorized virtual session is idle. */
internal fun canStartVirtualObservation(
    capability: Boolean,
    canControl: Boolean,
    virtual: ObservatoryVirtualObservationUi?
): Boolean = capability && canControl && virtual?.active != true && virtual?.busy != true

/** Direct migration of the capture-preview virtual observation controls. */
@Composable
fun CaptureVirtualObservationMenu(
    virtual: ObservatoryVirtualObservationUi,
    canControl: Boolean,
    actions: ObservatoryVirtualObservationActions
) {
    var fine by remember(virtual.active) { mutableStateOf(false) }
    var largeOffset by remember(virtual.active) { mutableStateOf(false) }
    val step = if (fine) 1.0 / 60.0 else 0.1
    Column(
        Modifier
            .widthIn(max = 320.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(
                    if (virtual.busy) Res.string.capture_virtual_busy
                    else Res.string.capture_virtual_badge
                ),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium
            )
            TextButton(
                onClick = actions::stopVirtualObservation,
                enabled = canControl && virtual.active && !virtual.busy,
                modifier = Modifier.testTag("virtual-stop")
            ) {
                Text(stringResource(Res.string.capture_virtual_stop))
            }
        }
        virtual.message?.takeIf(String::isNotBlank)?.let { message ->
            Text(
                message,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (!canControl) {
            Text(
                stringResource(Res.string.capture_virtual_read_only_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp)
            )
            return@Column
        }
        if (!virtual.active) return@Column
        Text(
            stringResource(
                Res.string.capture_virtual_errors,
                formatDecimal(virtual.eastDeg * 60.0, 1),
                formatDecimal(virtual.upDeg * 60.0, 1)
            ),
            style = MaterialTheme.typography.labelSmall
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(
                onClick = {
                    largeOffset = !largeOffset
                    actions.setVirtualPoleError(
                        if (largeOffset) 0.8 else 0.08,
                        if (largeOffset) 0.6 else 0.06
                    )
                },
                enabled = !virtual.busy,
                modifier = Modifier.testTag("virtual-polar-preset")
            ) {
                Text(stringResource(
                    if (largeOffset) Res.string.capture_virtual_preset_small
                    else Res.string.capture_virtual_preset_large
                ))
            }
            listOf(
                Triple(Res.string.capture_virtual_east, step, 0.0),
                Triple(Res.string.capture_virtual_west, -step, 0.0),
                Triple(Res.string.capture_virtual_up, 0.0, step),
                Triple(Res.string.capture_virtual_down, 0.0, -step)
            ).forEachIndexed { index, action ->
                TextButton(
                    onClick = { actions.adjustVirtualPole(action.second, action.third) },
                    enabled = !virtual.busy,
                    modifier = Modifier.testTag("virtual-adjust-$index")
                ) {
                    Text(stringResource(action.first))
                }
            }
            TextButton(
                onClick = { fine = !fine },
                enabled = !virtual.busy
            ) {
                Text(stringResource(
                    if (fine) Res.string.capture_virtual_step_coarse
                    else Res.string.capture_virtual_step_fine
                ))
            }
            TextButton(
                onClick = { actions.setVirtualStarsVisible(!virtual.starsVisible) },
                enabled = !virtual.busy,
                modifier = Modifier.testTag("virtual-stars")
            ) {
                Text(stringResource(
                    if (virtual.starsVisible) Res.string.capture_virtual_hide_stars
                    else Res.string.capture_virtual_show_stars
                ))
            }
            TextButton(
                onClick = actions::queueVirtualFailedSolve,
                enabled = !virtual.busy,
                modifier = Modifier.testTag("virtual-fail-solve")
            ) {
                Text(stringResource(Res.string.capture_virtual_fail_solve))
            }
            TextButton(
                onClick = {
                    actions.setVirtualDecBacklash(
                        if (virtual.decBacklashMs == 1800) 3000 else 1800
                    )
                },
                enabled = !virtual.busy
            ) {
                Text(stringResource(Res.string.capture_virtual_backlash, virtual.decBacklashMs))
            }
        }
    }
}
