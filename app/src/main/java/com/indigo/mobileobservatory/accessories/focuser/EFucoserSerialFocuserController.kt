package com.indigo.mobileobservatory.accessories.focuser

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.util.Log
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.indigo.mobileobservatory.accessories.SerialAccessoryIdentity
import com.indigo.mobileobservatory.accessories.focuser.FocuserCommandQueue.Kind
import com.indigo.mobileobservatory.camera.toupcam.EAFInfo
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

class EFucoserSerialFocuserController internal constructor(scope: CoroutineScope) : FocuserController {
    constructor() : this(CoroutineScope(Dispatchers.IO + SupervisorJob()))

    companion object {
        private const val TAG = "EFucoserSerial"
        private const val BAUD_RATE = 9600
        private const val COMMAND_TIMEOUT_MS = 3000
        private const val MAX_RESPONSE_BYTES = 8192
        private const val DRAIN_LIMIT_MS = 2000L
        private const val DRAIN_QUIET_READS = 3
        private val MOTION_PATTERN = Regex(
            "^P\\s+(-?\\d+)\\s*;\\s*M\\s+(true|false)$",
            RegexOption.IGNORE_CASE
        )
    }

    private val link = FocuserConnection(scope, this, ::setConnected, ::releaseTransport, ::pollLoop)
    private val commands get() = link.commands
    override val connectionId get() = commands.connectionId
    private var usbConnection: UsbDeviceConnection? = null
    private var serialPort: UsbSerialPort? = null

    val connectedDeviceId get() = link.deviceId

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

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    suspend fun open(context: Context, device: UsbDevice): Boolean = withContext(Dispatchers.IO) {
        _lastError.value = null
        try {
            link.openSerial(device.deviceId, 2200, { setup(context, device) }) { current ->
                drainInput(checkNotNull(serialPort))
                if (!current()) return@openSerial false

                // The empty command is the EFucoser banner request. Sending "##"
                // instead queues two of them and leaves one reply in the buffer,
                // which then desynchronises every following exchange.
                val identity = command("#")
                val version = SerialAccessoryIdentity.focuserVersion(identity)
                    ?: error("Device did not identify as EFucoser: $identity")
                require(
                    version in 1005..1099 ||
                        version in 1103..1199 ||
                        version in 1201..1299
                ) {
                    "Unsupported EFucoser firmware version: $version"
                }

                if (!current()) return@openSerial false
                var maxSteps = 20000
                runCatching { JSONObject(command("I#")) }.getOrNull()?.let { status ->
                    maxSteps = status.optInt("maxSteps", maxSteps).coerceAtLeast(100)
                    if (status.optBoolean("tempSensorPresent", false) || status.has("lastTemp")) {
                        _temperature.value = status.optDouble("lastTemp", Double.NaN)
                            .takeIf { it.isFinite() }
                            ?.toFloat()
                    }
                }
                _eafInfo.value = EAFInfo(
                    name = identity,
                    minPosition = 0,
                    maxPosition = maxSteps,
                    maxStep = maxSteps,
                    stepSize = 1,
                    fineStep = 10,
                    coarseStep = 50
                )
                if (!current()) return@openSerial false
                updateMotionStatus(command("G#"))
                Log.i(TAG, "Connected deviceId=${device.deviceId}: $identity")
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Open failed", e)
            fail(e.message ?: "EFucoser connection failed")
        }
    }

    private fun setup(context: Context, device: UsbDevice): Boolean {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val driver = UsbSerialProber.getDefaultProber()
            .findAllDrivers(usbManager)
            .firstOrNull { it.device.deviceId == device.deviceId }
            ?: return fail("Unsupported USB serial adapter")
        val connection = usbManager.openDevice(device)
            ?: return fail("Unable to open USB serial device")
        val port = driver.ports.firstOrNull()
            ?: run {
                connection.close()
                return fail("USB serial device has no port")
            }

        usbConnection = connection
        serialPort = port
        port.open(connection)
        port.setParameters(
            BAUD_RATE,
            UsbSerialPort.DATABITS_8,
            UsbSerialPort.STOPBITS_1,
            UsbSerialPort.PARITY_NONE
        )
        runCatching { port.setDTR(false) }
        runCatching { port.setRTS(false) }
        return true
    }

    private val motion = SerialFocuserMotion(commands, { _eafInfo.value }, { _currentPosition.value }) { target, valid, onWritten ->
        try {
            command("M $target#", valid, onWritten)?.let { updateMotionStatus(it) } != null
        } catch (_: FocuserStopPreempted) {
            false
        } catch (failure: Exception) {
            _lastError.value = failure.message
            Log.e(TAG, "Move failed: $target", failure)
            false
        }
    }

    override fun moveTo(position: Int, current: () -> Boolean) =
        motion.move(position, relative = false, current = current)

    override fun moveRelative(steps: Int, current: () -> Boolean) =
        motion.move(steps, relative = true, current = current)

    override fun halt(expectedConnection: UUID?) {
        launchCommand("S#", Kind.HALT, expectedConnection)
    }
    override fun releaseRemoteMotion(epoch: Long) = launchCommand("S#", Kind.Released(epoch))

    override fun setZero(grant: (() -> Boolean)?) {
        launchCommand("P 0#", allowed = grant) {
            motion.reset()
            updateMotionStatus(it)
        }
    }

    override fun setDirection(direction: Int, grant: (() -> Boolean)?) {
        launchCommand("R ${if (direction == 0) 0 else 1}#", allowed = grant) {
            _eafInfo.value = _eafInfo.value?.copy(direction = direction)
        }
    }

    override fun setFineStep(step: Int, grant: (() -> Boolean)?) =
        commands.submit(Kind.SETTING, allowed = grant) {
            val fine = step.coerceAtLeast(1)
            _eafInfo.value = _eafInfo.value?.copy(
                fineStep = fine,
                coarseStep = fine.coerceAtMost(Int.MAX_VALUE / 5) * 5
            )
        }

    override fun setCoarseStep(step: Int, grant: (() -> Boolean)?) =
        commands.submit(Kind.SETTING, allowed = grant) {
            _eafInfo.value = _eafInfo.value?.copy(coarseStep = step.coerceAtLeast(1))
        }

    override fun setMaxStep(maxStep: Int, grant: (() -> Boolean)?) {
        val value = maxStep.coerceAtLeast(100)
        launchCommand("D $value#", allowed = grant) {
            _eafInfo.value = _eafInfo.value?.copy(
                maxStep = value,
                maxPosition = value
            )
        }
    }

    override fun setBacklash(steps: Int, direction: Int, grant: (() -> Boolean)?) =
        commands.submit(Kind.SETTING, allowed = grant) {
            _eafInfo.value = _eafInfo.value?.copy(
                backlashSteps = steps.coerceAtLeast(0),
                backlashDirection = direction
            )
        }

    internal fun detach(deviceId: Int) = link.close(device = deviceId)
    override fun close() = link.close()
    override fun destroy() = link.close(destroy = true)

    private fun releaseTransport() {
        motion.reset()
        runCatching { serialPort?.close() }
        runCatching { usbConnection?.close() }
        serialPort = null
        usbConnection = null
    }

    private fun setConnected(connected: Boolean) {
        _isConnected.value = connected
        if (connected) return
        _isMoving.value = false
        _eafInfo.value = null
        _currentPosition.value = 0
        _temperature.value = null
    }

    private suspend fun pollLoop(current: () -> Boolean) {
        var failures = 0
        while (current()) {
            try {
                synchronized(this) {
                    if (!current()) return
                    val response = command("G#")
                    if (!current()) return
                    updateMotionStatus(response)
                    if (!_isMoving.value) motion.idlePositionReceived()
                }
                failures = 0
            } catch (_: FocuserStopPreempted) {
                // Let the writer through without counting a transport fault.
            } catch (e: Exception) {
                if (!current()) return
                _lastError.value = e.message
                Log.e(TAG, "Polling failed", e)
                if (++failures >= 3) return
            }
            delay(if (_isMoving.value) 200 else 1000)
        }
    }

    private fun launchCommand(
        command: String,
        kind: Kind = Kind.SETTING,
        expectedConnection: UUID? = null,
        allowed: (() -> Boolean)? = null,
        onResponse: (String) -> Unit = {}
    ) {
        commands.submit(kind, expectedConnection, allowed) { current ->
            if (kind.stopsMotor) motion.haltRequested()
            try {
                command(command, current)?.let(onResponse)
            } catch (e: FocuserStopPreempted) {
                if (kind.stopsMotor) throw e // A newer STOP still needs the original motion owner.
            } catch (e: Throwable) {
                _lastError.value = e.message
                if (kind.stopsMotor) throw e
                Log.e(TAG, "Command failed: $command", e)
            }
        }
    }

    private fun command(rawCommand: String): String =
        checkNotNull(command(rawCommand, { true }, query = true))

    @Synchronized
    private fun command(
        rawCommand: String,
        current: () -> Boolean,
        onWritten: (() -> Unit)? = null,
        query: Boolean = false
    ): String? {
        if (link.deviceId == null) throw CancellationException("Focuser disconnected")
        val port = serialPort ?: error("EFucoser serial connection is closed")
        val framed = if (rawCommand.endsWith("#")) rawCommand else "$rawCommand#"
        val bytes = framed.toByteArray(Charsets.US_ASCII)
        if (!current()) return null
        if (query && commands.stopPending()) throw FocuserStopPreempted()
        port.write(bytes, COMMAND_TIMEOUT_MS)
        onWritten?.invoke()

        val response = ArrayList<Byte>(128)
        val buffer = ByteArray(256)
        val deadline = System.currentTimeMillis() + COMMAND_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (link.deviceId == null) throw CancellationException("Focuser disconnected")
            // Never hold the transport for an entire reply timeout in front of STOP.
            if (commands.stopPending()) {
                runCatching { port.purgeHwBuffers(false, true) }
                throw FocuserStopPreempted()
            }
            val timeout = (deadline - System.currentTimeMillis()).toInt().coerceIn(50, 100)
            val count = port.read(buffer, timeout)
            if (count <= 0) continue
            for (index in 0 until count) {
                val byte = buffer[index]
                when (byte.toInt() and 0xff) {
                    '#'.code -> {
                        val text = response.toByteArray().toString(Charsets.US_ASCII).trim()
                        if (text.startsWith("ERR:", ignoreCase = true)) {
                            error(text)
                        }
                        return text
                    }
                    // Replies never span lines, so a newline can only precede
                    // leftover boot chatter. Drop whatever came before it.
                    '\r'.code, '\n'.code -> {
                        response.clear()
                        continue
                    }
                }
                response += byte
                if (response.size > MAX_RESPONSE_BYTES) {
                    error("EFucoser response exceeded $MAX_RESPONSE_BYTES bytes")
                }
            }
        }
        error("EFucoser serial response timeout")
    }

    private fun updateMotionStatus(response: String) {
        val match = MOTION_PATTERN.matchEntire(response)
            ?: error("Invalid EFucoser motion response: $response")
        _currentPosition.value = match.groupValues[1].toInt()
        _isMoving.value = match.groupValues[2].toBooleanStrict()
    }

    /** Reads until the line stays quiet, so slow boot chatter cannot leak into a reply. */
    private fun drainInput(port: UsbSerialPort) {
        val buffer = ByteArray(256)
        var quiet = 0
        val deadline = System.currentTimeMillis() + DRAIN_LIMIT_MS
        while (quiet < DRAIN_QUIET_READS && System.currentTimeMillis() < deadline) {
            if (link.deviceId == null) return
            if (runCatching { port.read(buffer, 100) }.getOrDefault(0) <= 0) quiet++ else quiet = 0
        }
    }

    private fun fail(message: String): Boolean {
        _lastError.value = message
        return false
    }
}
