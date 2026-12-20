@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.indigo.mobileobservatory.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.browser.window
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent

// Keep one same-document back entry while there are open pages. The browser history
// never contains Host file IDs, selections, credentials or the per-workspace stacks.
@JsFun("() => window.history.state?.indigoWorkspace === true")
private external fun hasBackEntry(): Boolean

@JsFun("() => { window.history.pushState({indigoWorkspace:true}, ''); }")
private external fun pushBackEntry()

private object WorkspaceBack {
    private val handlers = mutableListOf<() -> Unit>()
    private var removing = false
    private var pending = false

    private fun sync() {
        if (pending) return
        pending = true
        window.setTimeout({
            pending = false
            if (!removing) {
                if (handlers.isEmpty() && hasBackEntry()) {
                    removing = true
                    window.history.back()
                } else if (handlers.isNotEmpty() && !hasBackEntry()) {
                    runCatching { pushBackEntry() }
                }
            }
            null
        }, 0)
    }

    init {
        window.addEventListener("popstate", { _: Event ->
            if (!removing && !hasBackEntry()) handlers.lastOrNull()?.invoke()
            removing = false
            sync()
        })
        window.addEventListener("keydown", { event: Event ->
            val key = event as KeyboardEvent
            if (key.key == "Escape" && !key.defaultPrevented && !key.repeat && handlers.isNotEmpty()) {
                key.preventDefault()
                handlers.last().invoke()
            }
        })
    }

    fun register(handler: () -> Unit) {
        handlers.add(handler)
        sync()
    }

    fun unregister(handler: () -> Unit) {
        handlers.remove(handler)
        sync()
    }
}

@Composable
actual fun ObservatoryPopupBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val callback by rememberUpdatedState(onBack)
    if (enabled) DisposableEffect(Unit) {
        val handler = { callback() }
        WorkspaceBack.register(handler)
        onDispose { WorkspaceBack.unregister(handler) }
    }
}
