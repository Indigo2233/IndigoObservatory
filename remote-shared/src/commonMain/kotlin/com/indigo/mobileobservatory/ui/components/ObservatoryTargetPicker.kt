package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.observatory_cancel
import com.indigo.mobileobservatory.remote.shared.resources.observatory_target_picker_empty
import com.indigo.mobileobservatory.remote.shared.resources.observatory_target_picker_search
import com.indigo.mobileobservatory.remote.shared.resources.observatory_target_picker_title
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatoryTargetPickerDialog(
    targets: List<ObservatoryTargetUi>,
    selectedId: String? = null,
    onSelect: (ObservatoryTargetUi) -> Unit,
    onDismiss: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val normalized = query.trim().lowercase()
    val filtered = remember(targets, normalized) {
        if (normalized.isEmpty()) targets
        else targets.filter { target ->
            target.name.lowercase().contains(normalized) ||
                target.id.lowercase().contains(normalized) ||
                target.type.lowercase().contains(normalized) ||
                target.aliases.any { it.lowercase().contains(normalized) }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.observatory_target_picker_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ObservatoryTextField(
                    label = stringResource(Res.string.observatory_target_picker_search),
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().testTag("target-picker-search")
                )
                if (filtered.isEmpty()) {
                    ObservatoryEmptyState(title = stringResource(Res.string.observatory_target_picker_empty))
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(filtered, key = { it.id + "|" + it.name }) { target ->
                            val selected = target.id == selectedId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(target) }
                                    .padding(horizontal = 8.dp, vertical = 10.dp)
                                    .testTag("target-option-${target.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = target.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "${target.id} · ${target.type}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (target.raHours != 0.0 || target.decDegrees != 0.0) {
                                    Text(
                                        text = "${formatRa(target.raHours)} ${formatDec(target.decDegrees)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.observatory_cancel)) }
        }
    )
}

internal fun formatRa(hours: Double): String {
    val normalized = ((hours % 24.0) + 24.0) % 24.0
    val h = normalized.toInt()
    val minutes = ((normalized - h) * 60.0)
    val m = minutes.toInt()
    val s = ((minutes - m) * 60.0)
    return "${h.toString().padStart(2, '0')}h ${m.toString().padStart(2, '0')}m ${formatDecimal(s, 0)}s"
}

internal fun formatDec(degrees: Double): String {
    val sign = if (degrees < 0.0) "−" else "+"
    val absolute = kotlin.math.abs(degrees)
    val d = absolute.toInt()
    val minutes = (absolute - d) * 60.0
    val m = minutes.toInt()
    return "$sign${d.toString().padStart(2, '0')}° ${m.toString().padStart(2, '0')}′"
}

internal fun formatDecimal(value: Double, decimals: Int): String {
    if (!value.isFinite()) return "--"
    var factor = 1.0
    repeat(decimals.coerceIn(0, 5)) { factor *= 10.0 }
    val rounded = kotlin.math.round(value * factor) / factor
    val text = rounded.toString()
    if (decimals <= 0) return text.substringBefore('.')
    val dot = text.indexOf('.')
    if (dot < 0) return "$text." + "0".repeat(decimals)
    val present = text.length - dot - 1
    return if (present >= decimals) text.substring(0, dot + 1 + decimals)
    else text + "0".repeat(decimals - present)
}

