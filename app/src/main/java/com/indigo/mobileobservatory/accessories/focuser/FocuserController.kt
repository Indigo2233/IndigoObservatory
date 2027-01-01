package com.indigo.mobileobservatory.accessories.focuser

import com.indigo.mobileobservatory.camera.toupcam.EAFController
import com.indigo.mobileobservatory.camera.toupcam.EAFInfo
import com.indigo.mobileobservatory.util.FileLogger
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

interface FocuserController {
    /** A fresh identity for each successful open, independent of USB permission requests. */
    val connectionId: UUID?
    val isConnected: StateFlow<Boolean>
    val eafInfo: StateFlow<EAFInfo?>
    val currentPosition: StateFlow<Int>
    val isMoving: StateFlow<Boolean>
    val temperature: StateFlow<Float?>

    fun moveTo(position: Int, current: () -> Boolean = { true })
    fun moveRelative(steps: Int, current: () -> Boolean = { true })
    fun halt(expectedConnection: UUID? = null)
    /** Enqueue only. Virtual motors recheck the grant at each tick. */
    fun releaseRemoteMotion(epoch: Long) = Unit

    // Remote settings carry the original control grant until the last transport write.
    fun setZero(grant: (() -> Boolean)? = null)
    fun setDirection(direction: Int, grant: (() -> Boolean)? = null)
    fun setFineStep(step: Int, grant: (() -> Boolean)? = null)
    fun setCoarseStep(step: Int, grant: (() -> Boolean)? = null)
    fun setMaxStep(maxStep: Int, grant: (() -> Boolean)? = null)
    fun setBacklash(steps: Int, direction: Int, grant: (() -> Boolean)? = null)
    fun close()
    fun destroy()
}

class ToupTekFocuserAdapter(
    private val controller: EAFController
) : FocuserController {
    override val connectionId get() = controller.connectionId
    override val isConnected = controller.isConnected
    override val eafInfo = controller.eafInfo
    override val currentPosition = controller.currentPosition
    override val isMoving = controller.isMoving
    override val temperature = controller.temperature
    val commandFailed = controller.commandFailed

    override fun moveTo(position: Int, current: () -> Boolean) = controller.moveTo(position, current)
    override fun moveRelative(steps: Int, current: () -> Boolean) = controller.moveRelative(steps, current)
    override fun halt(expectedConnection: UUID?) = controller.halt(expectedConnection)
    override fun releaseRemoteMotion(epoch: Long) = controller.releaseRemoteMotion(epoch)
    override fun setZero(grant: (() -> Boolean)?) = controller.setZero(grant)
    override fun setDirection(direction: Int, grant: (() -> Boolean)?) = controller.setDirection(direction, grant)
    override fun setFineStep(step: Int, grant: (() -> Boolean)?) = controller.setFineStep(step, grant)
    override fun setCoarseStep(step: Int, grant: (() -> Boolean)?) = controller.setCoarseStep(step, grant)
    override fun setMaxStep(maxStep: Int, grant: (() -> Boolean)?) = controller.setMaxStep(maxStep, grant)
    override fun setBacklash(steps: Int, direction: Int, grant: (() -> Boolean)?) =
        controller.setBacklash(steps, direction, grant)
    override fun close() = controller.close()
    override fun destroy() = controller.destroy()
}

class FocuserControllerRouter(
    scope: CoroutineScope,
    private val toupTek: ToupTekFocuserAdapter,
    private val efucoser: EFucoserSerialFocuserController,
    private val geminiEaf: GeminiEafSerialFocuserController,
    private val oasis: OasisHidFocuserController,
    private val zwoEaf: ZwoEafFocuserController
) : FocuserController {
    private val active = MutableStateFlow<FocuserController?>(null)
    override val connectionId get() = active.value?.connectionId

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val isConnected = active
        .flatMapLatest { it?.isConnected ?: flowOf(false) }
        .stateIn(scope, SharingStarted.Eagerly, false)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val eafInfo = active
        .flatMapLatest { it?.eafInfo ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val currentPosition = active
        .flatMapLatest { it?.currentPosition ?: flowOf(0) }
        .stateIn(scope, SharingStarted.Eagerly, 0)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val isMoving = active
        .flatMapLatest { it?.isMoving ?: flowOf(false) }
        .stateIn(scope, SharingStarted.Eagerly, false)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val temperature = active
        .flatMapLatest { it?.temperature ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val commandFailed = active
        .flatMapLatest { (it as? ToupTekFocuserAdapter)?.commandFailed ?: flowOf(false) }
        .stateIn(scope, SharingStarted.Eagerly, false)

    fun useToupTek() {
        if (active.value !== toupTek) {
            active.value?.close()
            active.value = toupTek
        }
    }

    fun useEfucoser() {
        if (active.value !== efucoser) {
            active.value?.close()
            active.value = efucoser
        }
    }

    fun useGeminiEaf() {
        if (active.value !== geminiEaf) {
            active.value?.close()
            active.value = geminiEaf
        }
    }

    fun useOasis() {
        if (active.value !== oasis) {
            active.value?.close()
            active.value = oasis
        }
    }

    fun useZwoEaf() {
        if (active.value !== zwoEaf) {
            active.value?.close()
            active.value = zwoEaf
        }
    }

    fun useVirtual(controller: FocuserController) {
        if (active.value !== controller) {
            active.value?.close()
            active.value = controller
        }
    }

    override fun moveTo(position: Int, current: () -> Boolean) {
        val controller = active.value
        if (controller == null) FileLogger.w("Focuser", "Absolute move dropped because no controller is active target=$position")
        else controller.moveTo(position, current)
    }

    override fun moveRelative(steps: Int, current: () -> Boolean) {
        val controller = active.value
        if (controller == null) FileLogger.w("Focuser", "Relative move dropped because no controller is active steps=$steps")
        else controller.moveRelative(steps, current)
    }
    override fun halt(expectedConnection: UUID?) = active.value?.halt(expectedConnection) ?: Unit
    override fun releaseRemoteMotion(epoch: Long) = active.value?.releaseRemoteMotion(epoch) ?: Unit
    override fun setZero(grant: (() -> Boolean)?) = active.value?.setZero(grant) ?: Unit
    override fun setDirection(direction: Int, grant: (() -> Boolean)?) = active.value?.setDirection(direction, grant) ?: Unit
    override fun setFineStep(step: Int, grant: (() -> Boolean)?) = active.value?.setFineStep(step, grant) ?: Unit
    override fun setCoarseStep(step: Int, grant: (() -> Boolean)?) = active.value?.setCoarseStep(step, grant) ?: Unit
    override fun setMaxStep(maxStep: Int, grant: (() -> Boolean)?) = active.value?.setMaxStep(maxStep, grant) ?: Unit
    override fun setBacklash(steps: Int, direction: Int, grant: (() -> Boolean)?) =
        active.value?.setBacklash(steps, direction, grant) ?: Unit

    // A physical detach already closed the matching USB ID. Closing this
    // adapter again could retire a new device whose handshake just finished.
    internal fun clearDetached() { active.value = null }

    override fun close() {
        active.value?.close()
        active.value = null
    }

    override fun destroy() {
        active.value = null
        toupTek.destroy()
        efucoser.destroy()
        geminiEaf.destroy()
        oasis.destroy()
        zwoEaf.destroy()
    }
}
