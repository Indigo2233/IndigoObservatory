package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable

/**
 * One explicit request per observing context. A change of grant, device, target or motion
 * invalidates the request permanently. Never save a movement confirmation across recreation.
 */
@Composable
fun <T : Any> rememberMainCenterRequest(
    source: Any?,
    targetIdentity: Any?,
    foreground: Boolean,
    cameraConnected: Boolean,
    mountConnected: Boolean,
    canGoto: Boolean,
    canSync: Boolean,
    busy: Boolean
): MainCenterRequest<T> {
    val request = remember(source, targetIdentity, foreground, cameraConnected, mountConnected, canGoto, canSync, busy) {
        MainCenterRequest<T>(foreground && cameraConnected && mountConnected && canGoto && !busy && targetIdentity != null)
    }
    DisposableEffect(request) { onDispose { request.dismiss() } }
    return request
}

class MainCenterRequest<T : Any> internal constructor(val ready: Boolean) {
    var target by mutableStateOf<T?>(null)
        private set

    fun open(value: T?) {
        if (ready && target == null) target = value
    }

    fun dismiss() {
        target = null
    }

    fun consume(snapshot: T, start: () -> Unit) {
        if (ready && target === snapshot) {
            dismiss()
            start()
        }
    }
}

/** Only visibility belongs to the page. Hiding/reopening never stops an operation. */
class CenterDetails internal constructor(
    val available: Boolean,
    val visible: Boolean,
    val open: () -> Unit,
    val close: () -> Unit
)

@Composable
fun rememberCenterDetails(
    authority: Any?,
    phase: String?,
    active: Boolean,
    auxiliaryId: String?,
    includeMain: Boolean
): CenterDetails {
    var requested by rememberSaveable(authority) { mutableStateOf(false) }
    var wasActive by rememberSaveable(authority) { mutableStateOf(false) }
    val available = (includeMain || auxiliaryId != null) &&
        (active || (!phase.isNullOrBlank() && !phase.equals("IDLE", ignoreCase = true)))
    // Only the beginning of a new main operation opens automatically. Do not undo a user's
    // dismissal as the same operation changes phase or a new sample arrives.
    LaunchedEffect(active, auxiliaryId, available) {
        if (!available) requested = false
        else if (active && !wasActive && auxiliaryId == null) requested = true
        wasActive = active
    }
    return CenterDetails(available, requested && available, { requested = true }, { requested = false })
}
