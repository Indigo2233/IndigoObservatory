package com.indigo.mobileobservatory.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.indigo.mobileobservatory.remote.shared.observeRemoteForeground

@Composable
internal actual fun CapturePadLifecycle(onPause: () -> Unit) {
    val pause by rememberUpdatedState(onPause)
    DisposableEffect(Unit) {
        val observer = observeRemoteForeground({ if (!it) pause() }, { pause() })
        onDispose { observer.dispose(); pause() }
    }
}
