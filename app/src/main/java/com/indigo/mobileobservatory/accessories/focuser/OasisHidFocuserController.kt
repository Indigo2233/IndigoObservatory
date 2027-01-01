package com.indigo.mobileobservatory.accessories.focuser

import android.content.Context
import android.hardware.usb.UsbDevice
import com.indigo.mobileobservatory.accessories.focuser.FocuserCommandQueue.Kind
import com.indigo.mobileobservatory.accessories.oasis.OasisFocuserConfig
import com.indigo.mobileobservatory.accessories.oasis.OasisFocuserGeneration
import com.indigo.mobileobservatory.accessories.oasis.OasisFocuserProtocol
import com.indigo.mobileobservatory.accessories.oasis.OasisHidPort
import com.indigo.mobileobservatory.accessories.oasis.OasisHidProtocol
import com.indigo.mobileobservatory.accessories.oasis.OasisHidTransport
import com.indigo.mobileobservatory.accessories.oasis.OasisUsbIds
import com.indigo.mobileobservatory.camera.toupcam.EAFInfo
import com.indigo.mobileobservatory.util.FileLogger
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class OasisHidFocuserController internal constructor(
    private val transport: OasisHidPort,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
) : FocuserController {
    constructor() : this(OasisHidTransport())

    companion object {
        private const val tag = "OasisFocuser"
        private const val defaultMaxPosition = 1_000_000
    }

    private val commands = FocuserCommandQueue(scope, transport)
    // The lifecycle lock never covers USB I/O. Retiring a connection immediately
    // revokes its commands, even when a status query is blocked in the driver.
    private val lifecycle = Any()
    @Volatile private var generationId = 0L
    private var destroyed = false
    private var openingDevice: Int? = null
    override val connectionId get() = commands.connectionId
    private var pollingJob: Job? = null
    private var generation = OasisFocuserGeneration.FIRST
    private val defaults = OasisFocuserConfig(
        maxStep = defaultMaxPosition,
        backlash = 0,
        speed = 0,
        reverseDirection = 0,
        backlashDirection = 0,
        beepOnMove = 0,
        beepOnStartup = 0,
        bluetoothOn = 0
    )
    private var config = defaults
    private var refreshConfig = false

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

    internal fun open(context: Context, device: UsbDevice, wanted: () -> Boolean): UUID? {
        if (device.vendorId != OasisUsbIds.vendorId || !OasisUsbIds.isFocuser(device.productId)) {
            FileLogger.w(tag, "Unsupported USB device VID=0x${device.vendorId.toString(16)} PID=0x${device.productId.toString(16)}")
            return null
        }
        return connect(device.deviceId, wanted) { transport.open(context, device) }
    }

    internal fun connect(deviceId: Int, wanted: () -> Boolean, attach: () -> Boolean): UUID? {
        val ticket = synchronized(lifecycle) {
            if (destroyed || !wanted()) return null
            retire().also { openingDevice = deviceId }
        }
        // AccessoryDeviceManager opens on IO. Never let an older open or queued
        // close release the USB handle of a subsequent connection.
        return synchronized(transport) {
            if (generationId != ticket) return null
            var installed = false
            val current = { generationId == ticket && wanted() }
            try {
                if (!current() || !attach()) return null
                generation = detectGeneration(current) ?: return null
                config = readConfig(current) ?: defaults
                refreshConfig = false
                val status = readStatus(current) ?: return null
                synchronized(lifecycle) {
                    if (!current()) return null
                    updateInfo()
                    updateStatus(status.position, status.moving, status.temperatureC)
                    commands.connected()
                    _isConnected.value = true
                    startPolling(ticket)
                    installed = true
                    connectionId
                }
            } finally {
                if (!installed) {
                    synchronized(lifecycle) { if (generationId == ticket) openingDevice = null }
                    transport.close()
                }
            }
        }
    }

    override fun moveTo(position: Int, current: () -> Boolean) {
        execute(Kind.MOVE, allowed = current) { valid ->
            val target = position.coerceIn(0, config.maxStep.coerceAtLeast(0))
            transport.command(OasisFocuserProtocol.commandMoveTo, OasisHidProtocol.int32(target), valid,
                onUnconfirmedWrite = { commands.motionSent(valid) })
        }
    }

    override fun moveRelative(steps: Int, current: () -> Boolean) {
        if (steps == 0) return
        FileLogger.d(tag, "Relative move steps=$steps position=${_currentPosition.value}")
        execute(Kind.MOVE, allowed = current) { valid ->
            transport.command(
                OasisFocuserProtocol.commandMoveRelative,
                OasisFocuserProtocol.relativeMovePayload(steps), valid,
                onUnconfirmedWrite = { commands.motionSent(valid) }
            )
        }
    }

    override fun halt(expectedConnection: UUID?) = enqueueStop(Kind.HALT, expectedConnection)
    override fun releaseRemoteMotion(epoch: Long) = enqueueStop(Kind.Released(epoch), null)

    private fun enqueueStop(kind: Kind, expectedConnection: UUID?) {
        execute(kind, expectedConnection) { valid ->
            transport.command(OasisFocuserProtocol.commandStop, current = valid)
        }
    }

    override fun setZero(grant: (() -> Boolean)?) {
        execute(allowed = grant) { valid ->
            // An ACK is not a position readback. The next poll publishes the encoder value.
            transport.command(OasisFocuserProtocol.commandSetZero, current = { valid() && !commands.stopPending() })
        }
    }

    override fun setDirection(direction: Int, grant: (() -> Boolean)?) {
        updateConfig(OasisFocuserProtocol.maskReverseDirection, grant) {
            it.copy(reverseDirection = direction.coerceIn(0, 1))
        }
    }

    override fun setFineStep(step: Int, grant: (() -> Boolean)?) =
        commands.submit(Kind.SETTING, allowed = grant) {
            val fineStep = step.coerceAtLeast(1)
            _eafInfo.update { info -> info?.copy(
                fineStep = fineStep,
                coarseStep = fineStep.coerceAtMost(Int.MAX_VALUE / 5) * 5
            ) }
        }

    override fun setCoarseStep(step: Int, grant: (() -> Boolean)?) =
        commands.submit(Kind.SETTING, allowed = grant) {
            val coarseStep = step.coerceAtLeast(1)
            _eafInfo.update { it?.copy(coarseStep = coarseStep) }
        }

    override fun setMaxStep(maxStep: Int, grant: (() -> Boolean)?) {
        updateConfig(OasisFocuserProtocol.maskMaxStep, grant) {
            it.copy(maxStep = maxStep.coerceAtLeast(1))
        }
    }

    override fun setBacklash(steps: Int, direction: Int, grant: (() -> Boolean)?) {
        updateConfig(OasisFocuserProtocol.maskBacklash or OasisFocuserProtocol.maskBacklashDirection, grant) {
            it.copy(
                backlash = steps.coerceAtLeast(0),
                backlashDirection = direction.coerceIn(0, 1)
            )
        }
    }

    private fun retire(): Long {
        generationId++
        openingDevice = null
        commands.disconnected()
        pollingJob?.cancel()
        pollingJob = null
        _isConnected.value = false
        _eafInfo.value = null
        _isMoving.value = false
        _temperature.value = null
        return generationId
    }

    override fun close() = disconnect()
    override fun destroy() = disconnect(destroy = true)

    internal fun disconnect(expected: UUID? = null, destroy: Boolean = false, device: Int? = null) {
        val ticket = synchronized(lifecycle) {
            if (device != null && device != openingDevice) return
            if (destroyed || expected != null && expected != connectionId) return
            destroyed = destroy
            retire()
        }
        scope.launch {
            try {
                synchronized(transport) { if (generationId == ticket) transport.close() }
            } finally {
                if (destroy) scope.cancel()
            }
        }
    }

    private fun detectGeneration(current: () -> Boolean): OasisFocuserGeneration? {
        val rose = transport.query(OasisFocuserProtocol.commandGetStatusRose, current = current)
        if (rose?.payload?.size == OasisFocuserProtocol.expectedStatusLength(OasisFocuserGeneration.ROSE)) {
            FileLogger.i(tag, "Detected Rose status length=${rose.payload.size}")
            return OasisFocuserGeneration.ROSE
        }
        FileLogger.w(tag, "Rose status response length=${rose?.payload?.size}")
        val first = transport.query(OasisFocuserProtocol.commandGetStatusFirst, current = current)
        if (first?.payload?.size == OasisFocuserProtocol.expectedStatusLength(OasisFocuserGeneration.FIRST)) {
            FileLogger.i(tag, "Detected first-generation status length=${first.payload.size}")
            return OasisFocuserGeneration.FIRST
        }
        FileLogger.w(tag, "First-generation status response length=${first?.payload?.size}")
        return null
    }

    private fun readConfig(current: () -> Boolean): OasisFocuserConfig? {
        val response = transport.query(OasisFocuserProtocol.configCommand(generation), current = current) ?: return null
        return OasisFocuserProtocol.parseConfig(response.payload)
    }

    private fun readStatus(current: () -> Boolean) = transport.query(OasisFocuserProtocol.statusCommand(generation), current = current)
        ?.let { OasisFocuserProtocol.parseStatus(it.payload) }

    private fun startPolling(ticket: Long) {
        pollingJob?.cancel()
        val connection = requireNotNull(connectionId)
        pollingJob = scope.launch {
            var failures = 0
            val current = { isActive && generationId == ticket }
            val canRead = { current() && !commands.stopPending() }
            while (current()) {
                synchronized(transport) {
                    if (!current()) return@launch
                    val status = readStatus(canRead)
                    // Classify the interruption while the writer is still outside.
                    if (!canRead()) return@synchronized
                    if (status != null) {
                        failures = 0
                        synchronized(lifecycle) {
                            if (!current()) return@launch
                            if (!status.moving) commands.observedIdle()
                            updateStatus(status.position, status.moving, status.temperatureC)
                        }
                        if (refreshConfig) refreshConfiguration(canRead)
                    } else if (++failures >= 3) {
                        FileLogger.w(tag, "Status polling failed repeatedly")
                        disconnect(connection)
                        return@launch
                    }
                }
                delay(if (_isMoving.value) 200 else 500)
            }
        }
    }

    private fun updateStatus(position: Int, moving: Boolean, temperatureC: Float?) {
        _currentPosition.value = position.coerceAtLeast(0)
        _isMoving.value = moving
        _temperature.value = temperatureC
    }

    private fun updateConfig(
        mask: Int,
        grant: (() -> Boolean)?,
        transform: (OasisFocuserConfig) -> OasisFocuserConfig
    ) {
        execute(allowed = grant) { valid ->
            val updated = transform(config)
            val canConfigure = { valid() && !commands.stopPending() }
            val sent = transport.command(
                OasisFocuserProtocol.setConfigCommand(generation),
                OasisFocuserProtocol.configPayload(generation, mask, updated),
                canConfigure
            )
            // STOP can land after the device accepted the write. Reconcile the
            // next poll with the device rather than replaying a stale setting.
            val verified = sent && canConfigure() && refreshConfiguration(canConfigure)
            if (commands.stopPending()) refreshConfig = true
            verified
        }
    }

    private fun refreshConfiguration(current: () -> Boolean): Boolean {
        val actual = readConfig(current)
        synchronized(lifecycle) {
            if (!current()) return false
            refreshConfig = false
            config = actual ?: return false
            updateInfo()
            return true
        }
    }

    private fun updateInfo() {
        val existing = _eafInfo.value
        _eafInfo.value = EAFInfo(
            name = if (generation == OasisFocuserGeneration.ROSE) "Oasis Focuser Rose" else "Oasis Focuser",
            minPosition = 0,
            maxPosition = config.maxStep.coerceAtLeast(1),
            maxStep = config.maxStep.coerceAtLeast(1),
            stepSize = 1,
            fineStep = existing?.fineStep ?: OasisFocuserProtocol.defaultFineStep,
            coarseStep = existing?.coarseStep ?: OasisFocuserProtocol.defaultCoarseStep,
            direction = config.reverseDirection,
            backlashSteps = config.backlash,
            backlashDirection = config.backlashDirection
        )
    }

    private fun execute(
        kind: Kind = Kind.SETTING,
        expectedConnection: UUID? = null,
        allowed: (() -> Boolean)? = null,
        action: (() -> Boolean) -> Boolean
    ) {
        commands.submit(kind, expectedConnection, allowed) { current ->
            if (action(current)) {
                if (kind == Kind.MOVE) {
                    commands.motionSent(current)
                    synchronized(lifecycle) { if (current()) _isMoving.value = true }
                }
            } else if (current() && (kind.stopsMotor || !commands.stopPending())) {
                check(!kind.stopsMotor) { "Oasis halt rejected" }
                FileLogger.w(tag, "Oasis focuser command failed")
            }
        }
    }
}
