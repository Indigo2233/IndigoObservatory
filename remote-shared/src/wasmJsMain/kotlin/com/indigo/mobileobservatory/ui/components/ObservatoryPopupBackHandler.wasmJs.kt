package com.indigo.mobileobservatory.ui.components

import androidx.compose.runtime.Composable

@Composable
actual fun ObservatoryPopupBackHandler(
    enabled: Boolean,
    onBack: () -> Unit
) {
    // Browser popup dismissal is handled by the DOM and Compose focus system.
}
