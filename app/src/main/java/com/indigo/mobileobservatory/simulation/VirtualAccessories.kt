package com.indigo.mobileobservatory.simulation

import android.content.Context
import android.hardware.usb.UsbDevice
import com.indigo.mobileobservatory.accessories.cover.CalibratorState
import com.indigo.mobileobservatory.accessories.cover.CoverCalibratorController
import com.indigo.mobileobservatory.accessories.cover.CoverState
import com.indigo.mobileobservatory.accessories.filterwheel.FilterWheelController
import com.indigo.mobileobservatory.accessories.focuser.FocuserController
import com.indigo.mobileobservatory.accessories.power.DewHeaterCapability
import com.indigo.mobileobservatory.accessories.power.DewHeaterMode
import com.indigo.mobileobservatory.accessories.power.DewHeaterState
import com.indigo.mobileobservatory.accessories.power.GeminiPowerCapabilities
import com.indigo.mobileobservatory.accessories.power.GeminiPowerTelemetry
import com.indigo.mobileobservatory.accessories.power.GeminiStatusFormat
import com.indigo.mobileobservatory.accessories.power.PowerBoxController
import com.indigo.mobileobservatory.accessories.power.PowerOutputCapability
import com.indigo.mobileobservatory.accessories.power.PowerOutputKind
import com.indigo.mobileobservatory.accessories.rotator.RotatorController
import com.indigo.mobileobservatory.camera.toupcam.EAFInfo
import com.indigo.mobileobservatory.camera.toupcam.FilterWheelInfo
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * In-process virtual focuser coupled to [VirtualObservatory] optical defocus and mechanical backlash.
 */
class VirtualFocuserController(
    private val observatory: VirtualObservatory,
    dispatcher: CoroutineDispatcher = Dispatchers.Default
) : FocuserController {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _isConnected = MutableStateFlow(true)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _eafInfo = MutableStateFlow<EAFInfo?>(
        EAFInfo(
            name = "Virtual EAF / 模拟电调",
            minPosition = 0,
            maxPosition = 60_000,
            maxStep = 60_000,
            stepSize = 1,
            fineStep = 10,
            coarseStep = 100,
            direction = 0,
            backlashSteps = observatory.focuserBacklashSteps.coerceAtLeast(0),
            backlashDirection = observatory.focuserBacklashDirection
        )
    )
    override val eafInfo: StateFlow<EAFInfo?> = _eafInfo.asStateFlow()

    private val _currentPosition = MutableStateFlow(observatory.focuserPosition())
    override val currentPosition: StateFlow<Int> = _currentPosition.asStateFlow()

    private val _isMoving = MutableStateFlow(false)
    override val isMoving: StateFlow<Boolean> = _isMoving.asStateFlow()

    private val _temperature = MutableStateFlow<Float?>(18.5f)
    override val temperature: StateFlow<Float?> = _temperature.asStateFlow()

    private val connection = UUID.randomUUID()
    override val connectionId get() = connection.takeIf { _isConnected.value }
    private var moveJob: Job? = null
    private var pendingTarget = 0
    private var pendingValid: (() -> Boolean)? = null

    internal fun syncFromObservatory() {
        _currentPosition.value = observatory.focuserPosition()
    }

    @Synchronized
    override fun moveTo(position: Int, current: () -> Boolean) {
        if (!_isConnected.value || !current()) return
        val info = _eafInfo.value ?: return
        val target = position.coerceIn(info.minPosition, info.maxPosition)
        val previous = moveJob
        moveJob = null
        pendingValid = null
        previous?.cancel()
        val start = _currentPosition.value
        if (target == start) {
            _isMoving.value = false
            return
        }
        _isMoving.value = true
        val totalSteps = abs(target - start)
        val durationMs = (totalSteps / 4.0).roundToInt().coerceIn(50, 450)
        val ticks = (durationMs / 25).coerceIn(2, 18)
        val tickMs = (durationMs / ticks).coerceAtLeast(15).toLong()
        val next = scope.launch(start = CoroutineStart.LAZY) {
            val owner = coroutineContext[Job]
            try {
                for (tick in 1..ticks) {
                    if (!isActive) return@launch
                    delay(tickMs)
                    val pos = if (tick == ticks) target
                    else start + ((target - start).toLong() * tick / ticks).toInt()
                    synchronized(this@VirtualFocuserController) {
                        if (moveJob !== owner || !isActive || !current()) return@launch
                        observatory.moveFocuserStepTo(pos)
                        _currentPosition.value = pos
                    }
                }
            } finally {
                synchronized(this@VirtualFocuserController) {
                    if (moveJob === owner) {
                        moveJob = null
                        pendingValid = null
                        _isMoving.value = false
                    }
                }
            }
        }
        moveJob = next
        pendingTarget = target
        pendingValid = current
        next.start()
    }

    @Synchronized
    override fun moveRelative(steps: Int, current: () -> Boolean) {
        val base = if (pendingValid?.invoke() == true) pendingTarget else _currentPosition.value
        val target = (base.toLong() + steps).coerceIn(0L, Int.MAX_VALUE.toLong())
        moveTo(target.toInt(), current)
    }

    @Synchronized
    override fun halt(expectedConnection: UUID?) {
        if (expectedConnection != null && connectionId != expectedConnection) return
        moveJob?.cancel()
        moveJob = null
        pendingValid = null
        _isMoving.value = false
    }

    @Synchronized
    override fun setZero(grant: (() -> Boolean)?) {
        if (!_isConnected.value || grant?.invoke() == false) return
        halt()
        observatory.zeroFocuserEncoder()
        _currentPosition.value = 0
    }

    @Synchronized
    override fun setDirection(direction: Int, grant: (() -> Boolean)?) {
        if (!_isConnected.value || grant?.invoke() == false) return
        _eafInfo.value = _eafInfo.value?.copy(direction = direction)
    }

    @Synchronized
    override fun setFineStep(step: Int, grant: (() -> Boolean)?) {
        if (!_isConnected.value || grant?.invoke() == false) return
        _eafInfo.value = _eafInfo.value?.copy(fineStep = step.coerceAtLeast(1))
    }

    @Synchronized
    override fun setCoarseStep(step: Int, grant: (() -> Boolean)?) {
        if (!_isConnected.value || grant?.invoke() == false) return
        _eafInfo.value = _eafInfo.value?.copy(coarseStep = step.coerceAtLeast(1))
    }

    @Synchronized
    override fun setMaxStep(maxStep: Int, grant: (() -> Boolean)?) {
        if (!_isConnected.value || grant?.invoke() == false) return
        val clamped = maxStep.coerceAtLeast(100)
        _eafInfo.value = _eafInfo.value?.copy(maxPosition = clamped, maxStep = clamped)
    }

    @Synchronized
    override fun setBacklash(steps: Int, direction: Int, grant: (() -> Boolean)?) {
        if (!_isConnected.value || grant?.invoke() == false) return
        val clamped = steps.coerceAtLeast(0)
        observatory.focuserBacklashSteps = clamped
        observatory.focuserBacklashDirection = direction
        _eafInfo.value = _eafInfo.value?.copy(
            backlashSteps = clamped,
            backlashDirection = direction
        )
    }

    @Synchronized
    override fun close() {
        halt()
        _isConnected.value = false
    }

    override fun destroy() {
        close()
        scope.cancel()
    }
}

/**
 * In-process virtual power box with 4 DC outputs, USB master + 4 USB outputs, 2 dew heaters,
 * and live voltage/current/power telemetry coupled to enabled channels.
 */
class VirtualPowerBoxController : PowerBoxController {
    private val defaultCapabilities = GeminiPowerCapabilities(
        identity = "VirtualPowerBox / 模拟电源盒",
        firmware = 100,
        dcOutputs = List(4) { i -> PowerOutputCapability(PowerOutputKind.DC, i, i + 1) },
        usbMasterOutput = PowerOutputCapability(PowerOutputKind.USB, 0, 10),
        usbOutputs = List(4) { i -> PowerOutputCapability(PowerOutputKind.USB, i, 11 + i) },
        dewHeaters = List(2) { i ->
            DewHeaterCapability(
                index = i,
                commandAddress = 20 + i,
                supportedModes = setOf(
                    DewHeaterMode.AUTOMATIC,
                    DewHeaterMode.MANUAL_PWM,
                    DewHeaterMode.BINARY_SWITCH
                ),
                supportsEnabledSwitch = true,
                manualOutputMaximum = 100
            )
        },
        hasAmbientSensor = true,
        hasDeviceTemperatureSensor = true,
        canControlOutputs = true
    )

    private val _isConnected = MutableStateFlow(true)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _capabilities = MutableStateFlow<GeminiPowerCapabilities?>(defaultCapabilities)
    override val capabilities: StateFlow<GeminiPowerCapabilities?> = _capabilities.asStateFlow()

    private val _telemetry = MutableStateFlow<GeminiPowerTelemetry?>(
        buildTelemetry(
            dcOutputs = listOf(true, true, false, false),
            usbMasterEnabled = true,
            usbOutputs = listOf(true, true, false, false),
            dewHeaters = listOf(
                DewHeaterState(enabled = true, mode = DewHeaterMode.MANUAL_PWM, outputValue = 30.0),
                DewHeaterState(enabled = false, mode = DewHeaterMode.AUTOMATIC, outputValue = 0.0)
            )
        )
    )
    override val telemetry: StateFlow<GeminiPowerTelemetry?> = _telemetry.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    override val lastError: StateFlow<String?> = _lastError.asStateFlow()

    @Synchronized
    override fun setDcOutput(index: Int, enabled: Boolean) {
        if (!_isConnected.value) return
        val current = _telemetry.value ?: return
        if (index !in current.dcOutputs.indices) return
        val updated = current.dcOutputs.toMutableList().apply { this[index] = enabled }
        _telemetry.value = buildTelemetry(
            dcOutputs = updated,
            usbMasterEnabled = current.usbMasterEnabled ?: true,
            usbOutputs = current.usbOutputs,
            dewHeaters = current.dewHeaters
        )
    }

    @Synchronized
    override fun setUsbOutput(index: Int, enabled: Boolean) {
        if (!_isConnected.value) return
        val current = _telemetry.value ?: return
        if (index !in current.usbOutputs.indices) return
        val updated = current.usbOutputs.toMutableList().apply { this[index] = enabled }
        val master = if (enabled) true else (current.usbMasterEnabled ?: true)
        _telemetry.value = buildTelemetry(
            dcOutputs = current.dcOutputs,
            usbMasterEnabled = master,
            usbOutputs = updated,
            dewHeaters = current.dewHeaters
        )
    }

    @Synchronized
    override fun setUsbMasterEnabled(enabled: Boolean) {
        if (!_isConnected.value) return
        val current = _telemetry.value ?: return
        val updatedUsb = if (enabled) current.usbOutputs else List(current.usbOutputs.size) { false }
        _telemetry.value = buildTelemetry(
            dcOutputs = current.dcOutputs,
            usbMasterEnabled = enabled,
            usbOutputs = updatedUsb,
            dewHeaters = current.dewHeaters
        )
    }

    @Synchronized
    override fun setDewEnabled(index: Int, enabled: Boolean) {
        if (!_isConnected.value) return
        val current = _telemetry.value ?: return
        val heater = current.dewHeaters.getOrNull(index) ?: return
        val updated = current.dewHeaters.toMutableList().apply {
            this[index] = heater.copy(enabled = enabled)
        }
        _telemetry.value = buildTelemetry(
            dcOutputs = current.dcOutputs,
            usbMasterEnabled = current.usbMasterEnabled ?: true,
            usbOutputs = current.usbOutputs,
            dewHeaters = updated
        )
    }

    @Synchronized
    override fun setDewMode(index: Int, mode: DewHeaterMode) {
        if (!_isConnected.value) return
        val current = _telemetry.value ?: return
        val heater = current.dewHeaters.getOrNull(index) ?: return
        val updated = current.dewHeaters.toMutableList().apply {
            this[index] = heater.copy(mode = mode)
        }
        _telemetry.value = buildTelemetry(
            dcOutputs = current.dcOutputs,
            usbMasterEnabled = current.usbMasterEnabled ?: true,
            usbOutputs = current.usbOutputs,
            dewHeaters = updated
        )
    }

    @Synchronized
    override fun setDewPower(index: Int, value: Int) {
        if (!_isConnected.value) return
        val current = _telemetry.value ?: return
        val heater = current.dewHeaters.getOrNull(index) ?: return
        val clamped = value.coerceIn(0, 100)
        val updated = current.dewHeaters.toMutableList().apply {
            this[index] = heater.copy(
                enabled = clamped > 0,
                outputValue = clamped.toDouble()
            )
        }
        _telemetry.value = buildTelemetry(
            dcOutputs = current.dcOutputs,
            usbMasterEnabled = current.usbMasterEnabled ?: true,
            usbOutputs = current.usbOutputs,
            dewHeaters = updated
        )
    }

    @Synchronized
    override fun close() {
        _isConnected.value = false
        _capabilities.value = null
        _telemetry.value = null
    }

    override fun destroy() {
        close()
    }

    private fun buildTelemetry(
        dcOutputs: List<Boolean>,
        usbMasterEnabled: Boolean,
        usbOutputs: List<Boolean>,
        dewHeaters: List<DewHeaterState>
    ): GeminiPowerTelemetry {
        val dcCurrentA = dcOutputs.count { it } * 0.85
        val usbCurrentA = if (usbMasterEnabled) usbOutputs.count { it } * 0.25 else 0.0
        val dewCurrentA = dewHeaters.sumOf { heater ->
            if (!heater.enabled) 0.0
            else when (heater.mode) {
                DewHeaterMode.BINARY_SWITCH -> 0.80
                DewHeaterMode.AUTOMATIC -> 0.45
                DewHeaterMode.MANUAL_PWM, null -> (heater.outputValue.coerceIn(0.0, 100.0) / 100.0) * 1.10
            }
        }
        val totalCurrentA = (0.15 + dcCurrentA + usbCurrentA + dewCurrentA)
        val voltageV = (12.4 - totalCurrentA * 0.04).coerceIn(11.6, 12.6)
        val powerW = voltageV * totalCurrentA
        return GeminiPowerTelemetry(
            statusFormat = GeminiStatusFormat.EXTENDED,
            dcOutputs = dcOutputs,
            usbMasterEnabled = usbMasterEnabled,
            usbOutputs = usbOutputs,
            usbControlCount = usbOutputs.size,
            dewHeaters = dewHeaters,
            ambientSensorAttached = true,
            deviceTemperatureSensorAttached = true,
            deviceTemperatureC = 24.5 + totalCurrentA * 1.2,
            ambientTemperatureC = 18.2,
            humidityPercent = 58.0,
            dewPointC = 9.8,
            inputVoltageV = (voltageV * 100.0).roundToInt() / 100.0,
            outputCurrentA = (totalCurrentA * 100.0).roundToInt() / 100.0,
            outputPowerW = (powerW * 100.0).roundToInt() / 100.0
        )
    }
}

/**
 * In-process virtual 6-slot filter wheel coupled to [VirtualObservatory] filter focus offsets.
 */
class VirtualFilterWheelController(
    private val observatory: VirtualObservatory
) : FilterWheelController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _isConnected = MutableStateFlow(true)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _wheelInfo = MutableStateFlow<FilterWheelInfo?>(
        FilterWheelInfo(name = "Virtual EFW / 模拟滤镜轮", slotCount = 6)
    )
    override val wheelInfo: StateFlow<FilterWheelInfo?> = _wheelInfo.asStateFlow()

    private val _currentPosition = MutableStateFlow(observatory.filterSlot())
    override val currentPosition: StateFlow<Int> = _currentPosition.asStateFlow()

    private val _slotNames = MutableStateFlow(listOf("L", "R", "G", "B", "Ha", "OIII"))
    override val slotNames: StateFlow<List<String>> = _slotNames.asStateFlow()

    private val _isMoving = MutableStateFlow(false)
    override val isMoving: StateFlow<Boolean> = _isMoving.asStateFlow()

    private val _bidirectional = MutableStateFlow(true)
    override val bidirectional: StateFlow<Boolean> = _bidirectional.asStateFlow()

    private var moveJob: Job? = null

    override fun open(context: Context, usbDevice: UsbDevice): Boolean = true

    @Synchronized
    override fun setPosition(position: Int) {
        if (!_isConnected.value) return
        val count = _wheelInfo.value?.slotCount ?: _slotNames.value.size
        if (position !in 0 until count) return
        moveJob?.cancel()
        if (_currentPosition.value == position) {
            _isMoving.value = false
            return
        }
        _isMoving.value = true
        moveJob = scope.launch {
            try {
                delay(280L)
                if (!isActive) return@launch
                observatory.setFilterSlot(position)
                _currentPosition.value = position
            } finally {
                _isMoving.value = false
            }
        }
    }

    override fun resetWheel() {
        setPosition(0)
    }

    override fun setSlotName(index: Int, name: String) {
        val current = _slotNames.value.toMutableList()
        if (index in current.indices) {
            current[index] = name
            _slotNames.value = current
        }
    }

    override fun setSlotNames(names: List<String>) {
        if (names.isEmpty()) return
        _slotNames.value = names
        _wheelInfo.value = _wheelInfo.value?.copy(slotCount = names.size)
    }

    override fun setBidirectional(enabled: Boolean) {
        _bidirectional.value = enabled
    }

    override fun setSlotCount(count: Int) {
        val clamped = count.coerceIn(1, 16)
        val current = _slotNames.value
        val resized = List(clamped) { index -> current.getOrElse(index) { "Filter ${index + 1}" } }
        _slotNames.value = resized
        _wheelInfo.value = _wheelInfo.value?.copy(slotCount = clamped)
        if (_currentPosition.value >= clamped) {
            observatory.setFilterSlot(0)
            _currentPosition.value = 0
        }
    }

    @Synchronized
    override fun close() {
        moveJob?.cancel()
        moveJob = null
        _isMoving.value = false
        _isConnected.value = false
    }

    override fun destroy() {
        close()
        scope.cancel()
    }
}

/**
 * In-process virtual rotator coupled to [VirtualObservatory.rotatorAngleDeg] for image rotation and WCS solve.
 */
class VirtualRotatorController(
    private val observatory: VirtualObservatory
) : RotatorController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _isConnected = MutableStateFlow(true)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _angle = MutableStateFlow(normalizeAngle(observatory.rotatorAngleDeg))
    override val angle: StateFlow<Double> = _angle.asStateFlow()

    private val _stepsPerDegree = MutableStateFlow(100)
    override val stepsPerDegree: StateFlow<Int> = _stepsPerDegree.asStateFlow()

    private val _positionSteps = MutableStateFlow((_angle.value * _stepsPerDegree.value).roundToInt())
    override val positionSteps: StateFlow<Int> = _positionSteps.asStateFlow()

    private val _isMoving = MutableStateFlow(false)
    override val isMoving: StateFlow<Boolean> = _isMoving.asStateFlow()

    private val _stepsPerDegreeFromBoard = MutableStateFlow(true)
    override val stepsPerDegreeFromBoard: StateFlow<Boolean> = _stepsPerDegreeFromBoard.asStateFlow()

    private val _supportsStepConfiguration = MutableStateFlow(true)
    override val supportsStepConfiguration: StateFlow<Boolean> = _supportsStepConfiguration.asStateFlow()

    private val _reversed = MutableStateFlow(false)
    override val reversed: StateFlow<Boolean> = _reversed.asStateFlow()

    private val _hold = MutableStateFlow(true)
    override val hold: StateFlow<Boolean> = _hold.asStateFlow()

    private val _supportsHold = MutableStateFlow(true)
    override val supportsHold: StateFlow<Boolean> = _supportsHold.asStateFlow()

    private val _deviceInfo = MutableStateFlow<String?>("Virtual Rotator / 模拟旋转器")
    override val deviceInfo: StateFlow<String?> = _deviceInfo.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    override val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private var zeroOffsetDeg = 0.0
    private var moveJob: Job? = null

    @Synchronized
    override fun moveTo(angleDegrees: Double) {
        if (!_isConnected.value || !angleDegrees.isFinite()) return
        val target = normalizeAngle(angleDegrees)
        val start = _angle.value
        val delta = Math.IEEEremainder(target - start, 360.0)
        moveJob?.cancel()
        if (abs(delta) < 0.05) {
            updateAngle(target)
            _isMoving.value = false
            return
        }
        _isMoving.value = true
        val durationMs = (abs(delta) * 4.0).roundToInt().coerceIn(80, 700)
        val ticks = (durationMs / 25).coerceIn(3, 28)
        val tickMs = (durationMs / ticks).coerceAtLeast(15).toLong()
        moveJob = scope.launch {
            try {
                for (tick in 1..ticks) {
                    if (!isActive) return@launch
                    delay(tickMs)
                    val next = if (tick == ticks) target
                    else normalizeAngle(start + delta * tick / ticks)
                    updateAngle(next)
                }
            } finally {
                _isMoving.value = false
            }
        }
    }

    override fun moveRelative(deltaDegrees: Double) {
        if (!deltaDegrees.isFinite()) return
        val signed = if (_reversed.value) -deltaDegrees else deltaDegrees
        moveTo(_angle.value + signed)
    }

    @Synchronized
    override fun halt() {
        moveJob?.cancel()
        moveJob = null
        _isMoving.value = false
    }

    override fun home() = moveTo(0.0)

    @Synchronized
    override fun setZero() {
        if (!_isConnected.value) return
        halt()
        zeroOffsetDeg = normalizeAngle(observatory.rotatorAngleDeg)
        _angle.value = 0.0
        _positionSteps.value = 0
    }

    override fun setReversed(reversed: Boolean) {
        _reversed.value = reversed
    }

    override fun setHold(enabled: Boolean) {
        _hold.value = enabled
    }

    override fun setStepsPerDegree(value: Int) {
        val clamped = value.coerceIn(1, 10_000)
        _stepsPerDegree.value = clamped
        _positionSteps.value = (_angle.value * clamped).roundToInt()
    }

    @Synchronized
    override fun close() {
        halt()
        _isConnected.value = false
    }

    override fun destroy() {
        close()
        scope.cancel()
    }

    private fun updateAngle(degrees: Double) {
        val normalizedReported = normalizeAngle(degrees)
        observatory.rotatorAngleDeg = normalizeAngle(normalizedReported + zeroOffsetDeg)
        _angle.value = normalizedReported
        _positionSteps.value = (normalizedReported * _stepsPerDegree.value).roundToInt()
    }

    private fun normalizeAngle(degrees: Double): Double = ((degrees % 360.0) + 360.0) % 360.0
}

/**
 * In-process virtual flat panel and dust cover coupled to [VirtualObservatory.coverOpen] and [VirtualObservatory.flatBrightness].
 */
class VirtualCoverCalibratorController(
    private val observatory: VirtualObservatory
) : CoverCalibratorController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _isConnected = MutableStateFlow(true)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _coverState = MutableStateFlow(if (observatory.coverOpen) CoverState.OPEN else CoverState.CLOSED)
    override val coverState: StateFlow<CoverState> = _coverState.asStateFlow()

    private val _brightness = MutableStateFlow(observatory.flatBrightness.coerceIn(0, 255))
    override val brightness: StateFlow<Int> = _brightness.asStateFlow()

    private val _calibratorState = MutableStateFlow(
        if (_brightness.value > 0) CalibratorState.READY else CalibratorState.OFF
    )
    override val calibratorState: StateFlow<CalibratorState> = _calibratorState.asStateFlow()

    private val _maxBrightness = MutableStateFlow(255)
    override val maxBrightness: StateFlow<Int> = _maxBrightness.asStateFlow()

    private val _deviceInfo = MutableStateFlow<String?>("Virtual Cover & Flat / 模拟镜盖与平场板")
    override val deviceInfo: StateFlow<String?> = _deviceInfo.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    override val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private var moveJob: Job? = null

    @Synchronized
    override fun openCover() {
        if (!_isConnected.value) return
        if (_coverState.value == CoverState.OPEN) return
        moveJob?.cancel()
        _coverState.value = CoverState.MOVING
        moveJob = scope.launch {
            delay(350L)
            if (!isActive) return@launch
            observatory.coverOpen = true
            _coverState.value = CoverState.OPEN
        }
    }

    @Synchronized
    override fun closeCover() {
        if (!_isConnected.value) return
        if (_coverState.value == CoverState.CLOSED) return
        moveJob?.cancel()
        _coverState.value = CoverState.MOVING
        moveJob = scope.launch {
            delay(350L)
            if (!isActive) return@launch
            observatory.coverOpen = false
            _coverState.value = CoverState.CLOSED
        }
    }

    @Synchronized
    override fun halt() {
        moveJob?.cancel()
        moveJob = null
        if (_coverState.value == CoverState.MOVING) {
            _coverState.value = if (observatory.coverOpen) CoverState.OPEN else CoverState.CLOSED
        }
    }

    @Synchronized
    override fun setBrightness(value: Int) {
        if (!_isConnected.value) return
        val clamped = value.coerceIn(0, _maxBrightness.value)
        observatory.flatBrightness = clamped
        _brightness.value = clamped
        _calibratorState.value = if (clamped > 0) CalibratorState.READY else CalibratorState.OFF
    }

    override fun calibratorOff() {
        setBrightness(0)
    }

    @Synchronized
    override fun close() {
        halt()
        _isConnected.value = false
    }

    override fun destroy() {
        close()
        scope.cancel()
    }
}
