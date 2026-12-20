package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import com.indigo.mobileobservatory.stacking.SerCfaInterpretation

@Composable
internal fun SerCfaSelector(selected: SerCfaInterpretation, enabled: Boolean,
    requiresResetConfirmation: Boolean = false, onSelect: (SerCfaInterpretation) -> Unit) {
    SharedSerCfaSelector(selected.name, enabled, requiresResetConfirmation) { onSelect(SerCfaInterpretation.valueOf(it)) }
}
