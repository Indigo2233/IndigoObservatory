package com.indigo.mobileobservatory.ui.components

import androidx.compose.runtime.Composable

@Composable
expect fun ObservatoryPopupBackHandler(
    enabled: Boolean = true,
    onBack: () -> Unit
)
