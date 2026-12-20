package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indigo.mobileobservatory.remote.shared.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
fun HostSolveSource(
    current: Boolean, fileName: String?, enabled: Boolean, onChoose: () -> Unit, onCurrent: () -> Unit
) {
    Text(
        stringResource(Res.string.remote_plate_solve_host_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 1.dp) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(Res.string.remote_plate_solve_source),
                style = MaterialTheme.typography.titleSmall
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = current,
                    onClick = onCurrent,
                    enabled = enabled,
                    label = { Text(stringResource(Res.string.remote_plate_solve_current_host)) }
                )
                OutlinedButton(
                    onClick = onChoose,
                    enabled = enabled
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(Res.string.remote_plate_solve_choose_host))
                }
            }
            Text(
                if (current) {
                    stringResource(Res.string.remote_plate_solve_current_host)
                } else {
                    fileName?.takeIf(String::isNotBlank)
                        ?: stringResource(Res.string.remote_plate_solve_choose_host)
                },
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
fun HostSolveAction(
    coordinates: String?, useMountHint: Boolean, onMountHint: (Boolean) -> Unit,
    solving: Boolean, enabled: Boolean, editable: Boolean = true, onSolve: () -> Unit
) {
    if (coordinates != null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(Res.string.mount_hint),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline
                )
                Text(
                    coordinates,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
            }
            Switch(
                checked = useMountHint,
                onCheckedChange = onMountHint,
                enabled = editable && !solving
            )
        }
    }
    Button(
        onClick = onSolve,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().testTag("remote-plate-solve")
    ) {
        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(if (solving) Res.string.solving else Res.string.solve))
    }
    if (solving) LinearProgressIndicator(Modifier.fillMaxWidth())
}

@Composable
fun HostSolvePicker(
    names: List<String>, loading: Boolean, error: String?, onClose: () -> Unit, onPick: (Int) -> Unit
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(Res.string.plate_image_library)) },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                when {
                    loading && names.isEmpty() ->
                        Text(stringResource(Res.string.media_loading))
                    error != null && names.isEmpty() ->
                        Text(error.orEmpty())
                    names.isEmpty() ->
                        Text(stringResource(Res.string.remote_plate_solve_no_images))
                    else -> names.forEachIndexed { index, name ->
                        TextButton(
                            onClick = { onPick(index) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(name, maxLines = 2)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) {
                Text(stringResource(Res.string.observatory_close))
            }
        }
    )
}
