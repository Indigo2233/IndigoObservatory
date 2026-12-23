package com.indigo.mobileobservatory.remote

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class RemoteIrisHostSettingsState(
    val controlEnabled: Boolean = false,
    val workspaceViewEnabled: Boolean = false,
    val liveEnabled: Boolean = false,
)

/** Host-selected remote answer scopes. Every scope starts disabled. */
class RemoteIrisHostSettings private constructor(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<RemoteIrisHostSettingsState> = _state.asStateFlow()

    @Synchronized
    fun setControlEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_CONTROL, enabled).apply()
        _state.value = _state.value.copy(controlEnabled = enabled)
    }

    @Synchronized
    fun setWorkspaceViewEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_VIEW, enabled).apply()
        _state.value = _state.value.copy(workspaceViewEnabled = enabled)
    }

    @Synchronized
    fun setLiveEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_LIVE, enabled).apply()
        _state.value = _state.value.copy(liveEnabled = enabled)
    }

    private fun read() = RemoteIrisHostSettingsState(
        controlEnabled = preferences.getBoolean(KEY_CONTROL, false),
        workspaceViewEnabled = preferences.getBoolean(KEY_VIEW, false),
        liveEnabled = preferences.getBoolean(KEY_LIVE, false),
    )

    companion object {
        private const val PREFS = "remote_iris_v1"
        private const val KEY_CONTROL = "control_enabled"
        private const val KEY_VIEW = "workspace_view_enabled"
        private const val KEY_LIVE = "live_enabled"

        @Volatile
        private var instance: RemoteIrisHostSettings? = null

        fun get(context: Context): RemoteIrisHostSettings =
            instance ?: synchronized(this) {
                instance ?: RemoteIrisHostSettings(context).also { instance = it }
            }
    }
}
