package com.indigo.mobileobservatory.ui.components

import android.os.Build
import android.view.View
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView

@Composable
actual fun ObservatoryPopupBackHandler(
    enabled: Boolean,
    onBack: () -> Unit
) {
    val currentOnBack by rememberUpdatedState(onBack)
    BackHandler(enabled = enabled) { currentOnBack() }
    if (Build.VERSION.SDK_INT >= 33 && enabled) {
        val view = LocalView.current
        DisposableEffect(view) {
            val callback = OnBackInvokedCallback { currentOnBack() }
            var dispatcher: OnBackInvokedDispatcher? = null
            fun unregister() {
                dispatcher?.unregisterOnBackInvokedCallback(callback)
                dispatcher = null
            }
            fun register() {
                unregister()
                dispatcher = view.findOnBackInvokedDispatcher()
                dispatcher?.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    callback
                )
            }
            val listener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = register()
                override fun onViewDetachedFromWindow(v: View) = unregister()
            }
            view.addOnAttachStateChangeListener(listener)
            if (view.isAttachedToWindow) register()
            onDispose {
                view.removeOnAttachStateChangeListener(listener)
                unregister()
            }
        }
    }
}
