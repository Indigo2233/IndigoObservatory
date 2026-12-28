package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import com.indigo.mobileobservatory.remote.shared.resources.*

@Composable
fun SharedSerCfaSelector(selected: String, enabled: Boolean,
    requiresResetConfirmation: Boolean = false, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(enabled) { if (!enabled) expanded = false }
    val auto = stringResource(Res.string.stack_auto)
    val mono = stringResource(Res.string.stack_cfa_mono)
    fun display(mode: String) = when (mode) {
        "AUTO" -> auto; "MONO" -> mono; else -> mode
    }
    Box {
        ObservatorySecondaryButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth().testTag("stack-cfa-selector")) {
            Text(stringResource(Res.string.stack_cfa_summary, display(selected)), Modifier.weight(1f))
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            listOf("AUTO", "MONO", "RGGB", "BGGR", "GRBG", "GBRG").forEach { mode ->
                DropdownMenuItem(text = { Text(display(mode)) }, enabled = enabled,
                    modifier = Modifier.testTag("stack-cfa-${mode}"), onClick = {
                        expanded = false
                        if (mode != selected) {
                            if (requiresResetConfirmation) pending = mode else onSelect(mode)
                        }
                    })
            }
        }
    }
    pending?.let { name ->
        AlertDialog(onDismissRequest = { pending = null },
            title = { Text(stringResource(Res.string.stack_cfa_change)) },
            text = { Text(stringResource(Res.string.stack_debayer_reanalyze)) },
            confirmButton = { TextButton(enabled = enabled, onClick = {
                pending = null; onSelect(name)
            }) { Text(stringResource(Res.string.stack_cfa_change)) } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(Res.string.cancel)) } })
    }
}
