package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.cancel
import com.indigo.mobileobservatory.remote.shared.resources.confirm_mount_slew
import com.indigo.mobileobservatory.remote.shared.resources.confirm_mount_sync
import com.indigo.mobileobservatory.remote.shared.resources.execute_goto
import com.indigo.mobileobservatory.remote.shared.resources.execute_sync
import com.indigo.mobileobservatory.remote.shared.resources.mount_slew_safety_warning
import com.indigo.mobileobservatory.remote.shared.resources.mount_sync_warning
import org.jetbrains.compose.resources.stringResource

@Composable
fun StarMapGotoConfirmation(
    targetName: String,
    coordinates: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.confirm_mount_slew)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(targetName)
                Text(coordinates)
                Text(stringResource(Res.string.mount_slew_safety_warning))
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, shape = MaterialTheme.shapes.small) {
                Text(stringResource(Res.string.execute_goto))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        }
    )
}

@Composable
fun StarMapSyncConfirmation(
    targetName: String,
    coordinates: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.confirm_mount_sync)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(targetName)
                Text(coordinates)
                Text(stringResource(Res.string.mount_sync_warning))
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, shape = MaterialTheme.shapes.small) {
                Text(stringResource(Res.string.execute_sync))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        }
    )
}
