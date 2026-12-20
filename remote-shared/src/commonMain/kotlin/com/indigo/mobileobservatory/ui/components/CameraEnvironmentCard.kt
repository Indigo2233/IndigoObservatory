package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.model.ObservatoryCameraEnvironmentUi
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource

/** Shared camera anti-dew heater and fan controls. Host state stays authoritative. */
@Composable
fun CameraEnvironmentCard(
    environment: ObservatoryCameraEnvironmentUi,
    supported: Boolean,
    enabled: Boolean,
    onHeaterLevelChange: (Int) -> Unit,
    onFanLevelChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (!supported || !environment.available) return
    ObservatoryCard(
        title = stringResource(Res.string.camera_environment_title),
        modifier = modifier
    ) {
        Text(
            stringResource(Res.string.camera_environment_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (environment.heaterAvailable) {
            EnvironmentLevelControl(
                title = stringResource(Res.string.camera_environment_heater),
                current = environment.heaterLevel,
                maximum = environment.heaterMaxLevel,
                enabled = enabled,
                tag = "camera-environment-heater",
                onLevelChange = onHeaterLevelChange
            )
        }
        if (environment.fanAvailable) {
            EnvironmentLevelControl(
                title = stringResource(Res.string.camera_environment_fan),
                current = environment.fanLevel,
                maximum = environment.fanMaxLevel,
                enabled = enabled,
                tag = "camera-environment-fan",
                onLevelChange = onFanLevelChange
            )
        }
    }
}

@Composable
private fun EnvironmentLevelControl(
    title: String,
    current: Int,
    maximum: Int,
    enabled: Boolean,
    tag: String,
    onLevelChange: (Int) -> Unit
) {
    if (maximum <= 1) {
        val checked = current > 0
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag(tag)
                .toggleable(
                    value = checked,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = { onLevelChange(if (it) 1 else 0) }
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = checked, onCheckedChange = null, enabled = enabled)
        }
    } else {
        var value by remember(current, maximum) {
            mutableStateOf(current.coerceIn(0, maximum).toFloat())
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Slider(
                value = value,
                onValueChange = { value = it },
                onValueChangeFinished = {
                    onLevelChange(value.roundToInt().coerceIn(0, maximum))
                },
                valueRange = 0f..maximum.toFloat(),
                steps = (maximum - 1).coerceAtMost(100),
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().testTag(tag)
            )
        }
    }
}
