package com.indigo.mobileobservatory.accessories.power

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

interface PowerBoxController {
    val isConnected: StateFlow<Boolean>
    val capabilities: StateFlow<GeminiPowerCapabilities?>
    val telemetry: StateFlow<GeminiPowerTelemetry?>
    val lastError: StateFlow<String?>

    fun setDcOutput(index: Int, enabled: Boolean)
    fun setUsbOutput(index: Int, enabled: Boolean)
    fun setUsbMasterEnabled(enabled: Boolean)
    fun setDewEnabled(index: Int, enabled: Boolean)
    fun setDewMode(index: Int, mode: DewHeaterMode)
    fun setDewPower(index: Int, value: Int)
    fun close()
    fun destroy()
}

class PowerBoxControllerRouter(
    scope: CoroutineScope,
    private val gemini: GeminiPowerBoxController
) : PowerBoxController {
    private val active = MutableStateFlow<PowerBoxController?>(null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val isConnected = active.flatMapLatest { it?.isConnected ?: flowOf(false) }
        .stateIn(scope, SharingStarted.Eagerly, false)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val capabilities = active.flatMapLatest { it?.capabilities ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val telemetry = active.flatMapLatest { it?.telemetry ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val lastError = active.flatMapLatest { it?.lastError ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    val connectedDeviceId: Int?
        get() = when (active.value) {
            gemini -> gemini.connectedDeviceId
            else -> null
        }

    fun useGemini() = use(gemini)
    fun useVirtual(controller: PowerBoxController) = use(controller)

    override fun setDcOutput(index: Int, enabled: Boolean) {
        active.value?.setDcOutput(index, enabled)
    }

    override fun setUsbOutput(index: Int, enabled: Boolean) {
        active.value?.setUsbOutput(index, enabled)
    }

    override fun setUsbMasterEnabled(enabled: Boolean) {
        active.value?.setUsbMasterEnabled(enabled)
    }

    override fun setDewEnabled(index: Int, enabled: Boolean) {
        active.value?.setDewEnabled(index, enabled)
    }

    override fun setDewMode(index: Int, mode: DewHeaterMode) {
        active.value?.setDewMode(index, mode)
    }

    override fun setDewPower(index: Int, value: Int) {
        active.value?.setDewPower(index, value)
    }

    override fun close() {
        active.value?.close()
        active.value = null
    }

    override fun destroy() {
        active.value = null
        gemini.destroy()
    }

    private fun use(controller: PowerBoxController) {
        if (active.value !== controller) {
            active.value?.close()
            active.value = controller
        }
    }
}
