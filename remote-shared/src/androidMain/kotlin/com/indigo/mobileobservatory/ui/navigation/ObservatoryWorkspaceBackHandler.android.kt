package com.indigo.mobileobservatory.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState

@Composable
actual fun ObservatoryWorkspaceBackHandler(
    navigation: ObservatoryNavigation,
    popupVisible: Boolean,
    onBack: () -> Unit
) {
    val currentOnBack by rememberUpdatedState(onBack)
    BackHandler(enabled = popupVisible || navigation.canGoBack) { currentOnBack() }
}
