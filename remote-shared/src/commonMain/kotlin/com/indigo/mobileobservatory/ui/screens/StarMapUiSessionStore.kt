package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi

internal fun observatoryUiSessionKey(state: ObservatorySessionUi): String =
    listOfNotNull(
        state.baseUrl?.takeIf(String::isNotBlank) ?: "local",
        state.mount.sessionId?.let { "session:$it" },
        state.control.role.name
    ).joinToString("|")
/** View coordinates captured from Stellarium in the coordinate frame it reports. */
data class ObservatoryMapViewState(
    val raHours: Double,
    val decDegrees: Double,
    val fovDegrees: Double,
    val frame: String = "JNOW"
)

data class StarMapRestoredState(
    val selectedTarget: ObservatoryTargetUi? = null,
    val selectedByUi: Boolean = false,
    val interaction: StarMapInteractionState = StarMapInteractionState(),
    val searchQuery: String = "",
    val skyStyle: ObservatorySkyStyle = ObservatorySkyStyle(),
    val atmosphereVisible: Boolean = false,
    val landscapeVisible: Boolean = false,
    val overlaysLocked: Boolean = false,
    val view: ObservatoryMapViewState? = null
)

/**
 * Keeps UI-only context for a star map page while it is outside composition.
 * Nothing here is stored in host snapshots or sequence files.
 */
object StarMapUiSessionStore {
    private val states = mutableMapOf<String, StarMapRestoredState>()

    fun load(key: String): StarMapRestoredState = states[key] ?: StarMapRestoredState()

    fun save(key: String, state: StarMapRestoredState) {
        val previous = states[key]
        states[key] = state.copy(
            view = previous?.view ?: state.view
        )
    }

    fun updateView(key: String, view: ObservatoryMapViewState) {
        val previous = load(key)
        states[key] = previous.copy(view = view)
    }

    fun selectTarget(
        key: String,
        target: ObservatoryTargetUi,
        interaction: StarMapInteractionState
    ) {
        val previous = load(key)
        states[key] = previous.copy(
            selectedTarget = target,
            selectedByUi = true,
            interaction = interaction
        )
    }

    fun clear(key: String) {
        states.remove(key)
    }
}
