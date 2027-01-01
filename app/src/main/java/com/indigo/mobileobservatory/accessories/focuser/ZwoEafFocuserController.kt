package com.indigo.mobileobservatory.accessories.focuser

import android.content.Context
import android.hardware.usb.UsbDevice
import com.indigo.mobileobservatory.accessories.focuser.FocuserCommandQueue.Kind
import com.indigo.mobileobservatory.accessories.zwo.ZwoEafHidTransport
import com.indigo.mobileobservatory.accessories.zwo.ZwoEafIdentity
import com.indigo.mobileobservatory.accessories.zwo.ZwoEafPort
import com.indigo.mobileobservatory.accessories.zwo.ZwoEafProtocol
import com.indigo.mobileobservatory.accessories.zwo.ZwoEafStatus
import com.indigo.mobileobservatory.accessories.zwo.ZwoEafUsbIds
import com.indigo.mobileobservatory.camera.toupcam.EAFInfo
import com.indigo.mobileobservatory.util.FileLogger
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ZwoEafFocuserController internal constructor(
    private val transport: ZwoEafPort,
    scope: CoroutineScope
) : FocuserController {
    constructor() : this(ZwoEafHidTransport(), CoroutineScope(Dispatchers.IO + SupervisorJob()))

    companion object {
        private const val tag = "ZWO-EAF"
    }

    private val operationLock = Any()
    private val link = FocuserConnection(scope, operationLock, ::setConnected, ::releaseTransport, ::pollLoop)
    private val commands get() = link.commands
    override val connectionId get() = commands.connectionId
    private var identity: ZwoEafIdentity? = null
    private var lastStatus: ZwoEafStatus? = null
    private var fineStep = ZwoEafProtocol.defaultFineStep
    private var coarseStep = ZwoEafProtocol.defaultCoarseStep
    private var backlashDirection = 0

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()
    private val _eafInfo = MutableStateFlow<EAFInfo?>(null)
    override val eafInfo: StateFlow<EAFInfo?> = _eafInfo.asStateFlow()
    private val _currentPosition = MutableStateFlow(0)
    override val currentPosition: StateFlow<Int> = _currentPosition.asStateFlow()
    private val _isMoving = MutableStateFlow(false)
    override val isMoving: StateFlow<Boolean> = _isMoving.asStateFlow()
    private val _temperature = MutableStateFlow<Float?>(null)
    override val temperature: StateFlow<Float?> = _temperature.asStateFlow()

    fun open(context: Context, device: UsbDevice, wanted: () -> Boolean = { true }): Boolean {
        if (!ZwoEafUsbIds.isEaf(device.vendorId, device.productId)) return false
        return connect(device.deviceId, wanted) { transport.open(context, device) }
    }

    internal fun connect(deviceId: Int, wanted: () -> Boolean, attach: () -> Boolean): Boolean =
        link.open(deviceId, wanted) { current ->
            if (!attach()) return@open false
            val identityReport = transport.query(ZwoEafProtocol.selectorIdentity, current) ?: return@open false
            val serialReport = transport.query(ZwoEafProtocol.selectorSerial, current) ?: return@open false
            val detected = ZwoEafProtocol.parseIdentity(identityReport, serialReport)
            if (detected == null || !ZwoEafProtocol.supportsVerifiedProtocol(detected)) {
                FileLogger.w(tag, "Unknown device or unsupported firmware")
                return@open false
            }
            val status = readStatusLocked(current) ?: return@open false
            identity = detected
            updateStatus(status)
            updateInfo(status)
            FileLogger.i(tag, "Connected model=${detected.model} firmware=${detected.firmware} " +
                "position=${status.position} maxStep=${status.maxStep}")
            true
        }

    override fun moveTo(position: Int, current: () -> Boolean) {
        execute("moveTo target=$position", Kind.MOVE, allowed = current) { status, valid ->
            val target = position.coerceIn(0, status.maxStep)
            if (status.moving || status.handControllerActive || status.errorCode != 0) {
                FileLogger.w(
                    tag,
                    "Move rejected moving=${status.moving} hand=${status.handControllerActive} " +
                        "error=${status.errorCode}"
                )
                return@execute false
            }
            val success = transport.command(
                ZwoEafProtocol.moveCommand(status, target),
                "move target=$target", valid
            )
            if (success) _isMoving.value = true
            success
        }
    }

    override fun moveRelative(steps: Int, current: () -> Boolean) {
        if (steps == 0) return
        execute("moveRelative steps=$steps", Kind.MOVE, allowed = current) { status, valid ->
            val target = (status.position.toLong() + steps.toLong())
                .coerceIn(0L, status.maxStep.toLong())
                .toInt()
            val success = transport.command(
                ZwoEafProtocol.moveCommand(status, target),
                "relative steps=$steps target=$target", valid
            )
            if (success) _isMoving.value = true
            success
        }
    }

    override fun halt(expectedConnection: UUID?) = enqueueStop(Kind.HALT, expectedConnection)
    override fun releaseRemoteMotion(epoch: Long) = enqueueStop(Kind.Released(epoch), null)

    private fun enqueueStop(kind: Kind, expectedConnection: UUID?) {
        commands.submit(kind, expectedConnection) { valid ->
            // The packet echoes the device settings. Every connection starts
            // with a verified report. Never wait for a fresh status before STOP.
            val status = checkNotNull(lastStatus)
            // A hand-controller bit from the last poll may be stale. A local STOP
            // never starts motion. Retain hand-controller guards on moves and settings.
            if (kind is Kind.Released && status.handControllerActive) return@submit
            val stop = ZwoEafProtocol.stopCommand(status)
            // Only STOP is idempotent. Retry a failed write once, while this
            // command still owns the transport and the same connection.
            repeat(2) {
                if (!valid()) return@submit
                val sent = runCatching { transport.command(stop, "halt", valid) }
                    .onFailure { FileLogger.e(tag, "Halt failed", it) }.getOrDefault(false)
                if (sent) return@submit
            }
            error("Halt write not confirmed")
        }
    }

    override fun setZero(grant: (() -> Boolean)?) {
        execute("setZero", allowed = grant) { status, valid ->
            val success = transport.command(
                ZwoEafProtocol.resetPositionCommand(status, 0),
                "reset position=0", valid
            )
            if (success) _currentPosition.value = 0
            success
        }
    }

    override fun setDirection(direction: Int, grant: (() -> Boolean)?) {
        updateSettings("reverse=$direction", grant) { status ->
            ZwoEafProtocol.settingsCommand(status, reverse = direction != 0)
        }
    }

    override fun setFineStep(step: Int, grant: (() -> Boolean)?) =
        commands.submit(Kind.SETTING, allowed = grant) {
            fineStep = step.coerceAtLeast(1)
            _eafInfo.value = _eafInfo.value?.copy(fineStep = fineStep)
        }

    override fun setCoarseStep(step: Int, grant: (() -> Boolean)?) =
        commands.submit(Kind.SETTING, allowed = grant) {
            coarseStep = step.coerceAtLeast(1)
            _eafInfo.value = _eafInfo.value?.copy(coarseStep = coarseStep)
        }

    override fun setMaxStep(maxStep: Int, grant: (() -> Boolean)?) {
        updateSettings("maxStep=$maxStep", grant) { status ->
            val value = maxStep.coerceIn(status.position.coerceAtLeast(1), ZwoEafProtocol.maxTravel)
            ZwoEafProtocol.settingsCommand(status, maxStep = value)
        }
    }

    override fun setBacklash(steps: Int, direction: Int, grant: (() -> Boolean)?) {
        updateSettings("backlash=$steps direction=$direction", grant, direction) { status ->
            ZwoEafProtocol.settingsCommand(status, backlash = steps.coerceIn(0, 0xFF))
        }
    }

    internal fun detach(deviceId: Int) = link.close(device = deviceId)
    override fun close() = link.close()
    override fun destroy() = link.close(destroy = true)

    private fun releaseTransport() {
        transport.close()
        identity = null
        lastStatus = null
    }

    private fun setConnected(connected: Boolean) {
        _isConnected.value = connected
        if (connected) return
        _eafInfo.value = null
        _currentPosition.value = 0
        _isMoving.value = false
        _temperature.value = null
    }

    private fun execute(
        description: String,
        kind: Kind = Kind.SETTING,
        allowed: (() -> Boolean)? = null,
        action: (ZwoEafStatus, () -> Boolean) -> Boolean
    ) {
        commands.submit(kind, allowed = allowed) { current ->
            val status = readStatusLocked { current() && !commands.stopPending() }
            if (!current()) return@submit
            val success = when {
                status == null -> false
                status.moving -> {
                    FileLogger.w(tag, "$description rejected while device is moving")
                    false
                }
                else -> runCatching { action(status, current) }
                    .onFailure { FileLogger.e(tag, "$description failed", it) }
                    .getOrDefault(false)
            }
            if (success && kind == Kind.MOVE) commands.motionSent(current)
            if (!success && current()) FileLogger.w(tag, "$description command failed or was rejected")
        }
    }

    private fun updateSettings(
        description: String,
        grant: (() -> Boolean)?,
        direction: Int? = null,
        command: (ZwoEafStatus) -> ByteArray
    ) {
        execute(description, allowed = grant) { status, valid ->
            if (status.handControllerActive || status.errorCode != 0) return@execute false
            if (!transport.command(command(status), description, valid)) return@execute false
            if (direction != null) backlashDirection = direction.coerceIn(0, 1)
            val actual = readStatusLocked { valid() && !commands.stopPending() } ?: return@execute false
            updateStatus(actual)
            updateInfo(actual)
            true
        }
    }

    private fun readStatusLocked(current: () -> Boolean): ZwoEafStatus? {
        val report = transport.query(ZwoEafProtocol.selectorStatus, current) ?: return null
        val status = ZwoEafProtocol.parseStatus(report)
        if (status == null) FileLogger.w(tag, "Invalid status report")
        else lastStatus = status
        return status
    }

    private suspend fun pollLoop(current: () -> Boolean) {
        var failures = 0
        val canRead = { current() && !commands.stopPending() }
        while (current()) {
            synchronized(operationLock) {
                if (!current()) return
                val status = if (canRead()) readStatusLocked(canRead) else null
                if (!current()) return
                if (status != null) {
                    failures = 0
                    if (!status.moving || status.handControllerActive) commands.observedIdle()
                    updateStatus(status)
                    if (_eafInfo.value?.maxStep != status.maxStep ||
                        _eafInfo.value?.direction != (if (status.reverse) 1 else 0) ||
                        _eafInfo.value?.backlashSteps != status.backlash
                    ) updateInfo(status)
                } else if (canRead() && ++failures >= 5) {
                    FileLogger.w(tag, "Status polling failed five times; disconnecting")
                    return
                }
            }
            delay(if (_isMoving.value) 200 else 1_000)
        }
    }

    private fun updateStatus(status: ZwoEafStatus) {
        _currentPosition.value = status.position
        _isMoving.value = status.moving
        _temperature.value = status.temperatureC
        if (status.errorCode != 0) {
            FileLogger.w(tag, "Hardware error=${status.errorCode} position=${status.position}")
        }
    }

    private fun updateInfo(status: ZwoEafStatus) {
        _eafInfo.value = EAFInfo(
            name = "ZWO ${identity?.model ?: "EAF"}",
            minPosition = 0,
            maxPosition = status.maxStep,
            maxStep = status.maxStep,
            stepSize = 1,
            fineStep = fineStep,
            coarseStep = coarseStep,
            direction = if (status.reverse) 1 else 0,
            backlashSteps = status.backlash,
            backlashDirection = backlashDirection
        )
    }
}
