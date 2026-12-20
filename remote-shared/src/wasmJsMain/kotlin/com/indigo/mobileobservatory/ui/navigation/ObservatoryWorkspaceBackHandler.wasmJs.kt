package com.indigo.mobileobservatory.ui.navigation

import androidx.compose.runtime.Composable
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler

@Composable
actual fun ObservatoryWorkspaceBackHandler(
    navigation: ObservatoryNavigation,
    popupVisible: Boolean,
    onBack: () -> Unit
) {
    ObservatoryPopupBackHandler(enabled = popupVisible || navigation.canGoBack, onBack = onBack)
}
