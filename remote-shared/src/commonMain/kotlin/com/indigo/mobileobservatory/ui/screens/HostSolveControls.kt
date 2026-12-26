package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import org.jetbrains.compose.resources.stringResource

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
