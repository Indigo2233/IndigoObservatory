package com.indigo.mobileobservatory.camera.toupcam

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.SystemClock
import com.indigo.mobileobservatory.accessories.focuser.FocuserConnectJobs
import com.indigo.mobileobservatory.accessories.focuser.FocuserConnection
import com.indigo.mobileobservatory.accessories.focuser.FocuserCommandQueue.Kind
import com.indigo.mobileobservatory.util.FileLogger
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive

data class EAFInfo(
    val name: String,
    val minPosition: Int,
    val maxPosition: Int,
    val maxStep: Int,
    val stepSize: Int,
    val fineStep: Int = 1,
    val coarseStep: Int = 5,
    val direction: Int = 0,
    val backlashSteps: Int = 0,
    val backlashDirection: Int = 0
)

class EAFController internal constructor(
    private val sdkAaf: ToupTekAaf,
    private val scope: CoroutineScope,
    private val sdk: SdkHandle = SdkHandle {},
    private val elapsedRealtime: () -> Long
) {
    constructor() : this(
        ToupTekAaf(), CoroutineScope(Dispatchers.IO + SupervisorJob()), processSdk, SystemClock::elapsedRealtime
    )

    // The vendor JNI exposes a single process-wide g_heaf. FocuserConnection guards
    // generations within one adapter. This monitor also covers cross-adapter handoff.
    internal class SdkHandle(val close: () -> Unit) {
        var owner: EAFController? = null
    }

    companion object {
        private val processSdk = SdkHandle { ToupcamJni.eafClose() }
        private const val TAG = ToupTekAaf.TAG
        private const val MOVE_SETTLE_MS = 2_000L
        private const val MOVE_LOG_INTERVAL_MS = 5_000L
    }

    private val link = FocuserConnection(scope, sdk, ::setConnected, ::releaseTransport, ::pollLoop)
    private val commands get() = link.commands
    val connectionId get() = commands.connectionId
    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _eafInfo = MutableStateFlow<EAFInfo?>(null)
    val eafInfo: StateFlow<EAFInfo?> = _eafInfo.asStateFlow()

    private val _currentPosition = MutableStateFlow(0)
    val currentPosition: StateFlow<Int> = _currentPosition.asStateFlow()

    private val _isMoving = MutableStateFlow(false)
    val isMoving: StateFlow<Boolean> = _isMoving.asStateFlow()

    private val _temperature = MutableStateFlow<Float?>(null)
    val temperature: StateFlow<Float?> = _temperature.asStateFlow()

    private val _commandFailed = MutableStateFlow(false)
    val commandFailed: StateFlow<Boolean> = _commandFailed.asStateFlow()

    private data class Move(
        val target: Int,
        var finalTarget: Int,
        val initialPosition: Int,
        val startedAt: Long,
        val current: () -> Boolean
    ) {
        var lastProgressAt = startedAt
        var nextLogAt = startedAt
    }

    private var usbConnection: UsbDeviceConnection? = null
    private var usbDeviceId: Int? = null
    private var gsAafHid: GsAafHidTransport? = null
    private var aaf = sdkAaf
    private var move: Move? = null
    private var maxStepLimit: Int? = null
    private var movingReadFailed = false
    private var awaitingHaltReadback = false
    private var missingReadbacks = 0
    private var positionReadFailed = false

    // Older camera sessions still initiate an open directly from a permission
    // broadcast. They must not acquire the SDK monitor on the receiver thread.
    private val broadcastOpens = FocuserConnectJobs(scope, Dispatchers.IO) { link.close(device = it) }

    internal fun openAsync(context: Context, device: UsbDevice) {
        broadcastOpens.start(device.deviceId, { open(context, device) { isActive } }) {}
    }

    fun open(context: Context, usbDevice: UsbDevice, wanted: () -> Boolean = { true }): Boolean =
        link.open(usbDevice.deviceId, wanted) { current -> openLocked(context, usbDevice, current) }

    private fun openLocked(context: Context, usbDevice: UsbDevice, current: () -> Boolean): Boolean {
        val identity = ToupTekDevices.focuserUsbIdentity(usbDevice)
        val started = elapsedRealtime()
        try {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
            val sdkVersion = runCatching { ToupcamJni.sdkVersion() }.getOrNull()
            val modelFlags = runCatching { ToupcamJni.getModelFlag(usbDevice.vendorId, usbDevice.productId) }.getOrNull()
            FileLogger.i(TAG, "Open requested $identity usbPermission=${usbManager.hasPermission(usbDevice)} " +
                "androidApi=${Build.VERSION.SDK_INT} sdk=$sdkVersion modelFlags=${modelFlags?.let { "0x${it.toString(16)}" }}")
            val connection = usbManager.openDevice(usbDevice) ?: run {
                FileLogger.w(TAG, "USB open failed $identity elapsedMs=${elapsedRealtime() - started}")
                return false
            }
            val vid = usbDevice.vendorId
            val pid = usbDevice.productId
            usbConnection = connection
            usbDeviceId = usbDevice.deviceId
            if (ToupTekDevices.isGsAaf(vid, pid)) {
                FileLogger.i(TAG, "GS-AAF USB open route=hid usbVersion=${usbDevice.version} $identity")
                val hid = GsAafHidTransport.claim(usbDevice, connection)
                if (hid != null) {
                    gsAafHid = hid
                    aaf = ToupTekAaf(hid.protocol::command)
                    if (current() && initializeLocked("GS-AAF", identity, current)) return true
                }
                FileLogger.w(TAG, "GS-AAF HID connection failed $identity elapsedMs=${elapsedRealtime() - started}")
                return false
            }
            val fd = connection.fileDescriptor
            if (fd < 0 || !openSdkLocked(current) { ToupcamJni.eafOpen(fd, vid, pid) }) {
                FileLogger.w(TAG, "SDK open failed $identity fdValid=${fd >= 0} elapsedMs=${elapsedRealtime() - started}")
                return false
            }
            FileLogger.i(TAG, "SDK handle opened $identity elapsedMs=${elapsedRealtime() - started}")

            val modelName = ToupcamJni.getModelName(vid, pid) ?: "ToupTek EAF"
            return initializeLocked(modelName, identity, current).also { connected ->
                if (connected) {
                    runCatching { ToupcamJni.eafVersions() }
                        .onSuccess { FileLogger.i(TAG, "Device versions ${it ?: "unavailable"} $identity") }
                        .onFailure { FileLogger.w(TAG, "Device versions unavailable $identity error=${it.javaClass.simpleName}") }
                }
            }
        } catch (e: Throwable) {
            FileLogger.e(TAG, "EAF open failed $identity elapsedMs=${elapsedRealtime() - started}", e)
            return false
        }
    }

    private fun openSdkLocked(current: () -> Boolean, open: () -> Boolean): Boolean {
        if (!current()) return false
        sdk.owner?.let { previous ->
            // Never steal a live controller. If shutdown retired it but its release
            // job has not run yet, close the retired handle before opening ours.
            if (previous.connectionId != null) return false
            previous.releaseTransport()
        }
        if (!current() || !open()) return false
        sdk.owner = this
        return true
    }

    internal fun initialize(modelName: String, usbIdentity: String): Boolean =
        link.open(null) { openSdkLocked(it) { true } && initializeLocked(modelName, usbIdentity, it) }

    private fun initializeLocked(modelName: String, usbIdentity: String, current: () -> Boolean): Boolean {
        if (!current()) return false
        val position = aaf.readPosition()
        if (position == null) {
            FileLogger.w(TAG, "Initial position unavailable $usbIdentity")
            return false
        }
        maxStepLimit = aaf.readMaxStepLimit()?.takeIf { it > 0 }
        val configuredMax = aaf.read(ToupcamJni.AAF_GETMAXSTEP)
        val moving = readMoving()
        if (gsAafHid != null && (configuredMax == null || moving == null)) {
            FileLogger.w(TAG, "Initial GS-AAF status unavailable $usbIdentity position=$position " +
                "configuredMaxStep=$configuredMax deviceMoving=$moving")
            return false
        }
        val maxStep = (configuredMax ?: 0).coerceIn(0, maxStepLimit ?: Int.MAX_VALUE)
        if (!current()) return false
        val stepSize = aaf.read(ToupcamJni.AAF_GETSTEPSIZE)?.takeIf { it > 0 } ?: 1
        val fineStep = aaf.read(ToupcamJni.AAF_GETFINE)?.takeIf { it > 0 } ?: stepSize
        val coarseStep = aaf.read(ToupcamJni.AAF_GETCOARSE)?.takeIf { it > 0 } ?: coarseStepFor(fineStep)
        val direction = aaf.read(ToupcamJni.AAF_GETDIRECTION)?.takeIf { it in 0..1 } ?: 0

        _currentPosition.value = position
        _temperature.value = aaf.read(ToupcamJni.AAF_GETTEMP)?.let { it / 10f }
        _isMoving.value = moving == true
        _eafInfo.value = EAFInfo(modelName, 0, maxStep, maxStep, stepSize, fineStep, coarseStep, direction)
        FileLogger.i(TAG, "Connected $usbIdentity model=$modelName position=$position deviceMoving=$moving " +
            "configuredMaxStep=$configuredMax maxStepLimit=$maxStepLimit movementRange=0..$maxStep " +
            "stepSize=$stepSize fine=$fineStep coarse=$coarseStep direction=$direction")
        return true
    }

    internal fun detach(deviceId: Int) {
        broadcastOpens.cancel(deviceId)
        link.close(device = deviceId)
    }

    fun close() {
        broadcastOpens.cancel()
        link.close()
    }

    fun destroy() {
        broadcastOpens.cancel()
        link.close(destroy = true)
    }

    private fun releaseTransport() {
        if (sdk.owner === this) {
            sdk.owner = null
            runCatching { sdk.close() }.onFailure { FileLogger.e(TAG, "SDK close failed", it) }
        }
        gsAafHid?.let { hid ->
            runCatching { hid.release() }.onFailure { FileLogger.e(TAG, "GS-AAF HID release failed", it) }
        }
        gsAafHid = null
        aaf = sdkAaf
        usbConnection?.let { connection ->
            runCatching { connection.close() }.onFailure { FileLogger.e(TAG, "USB close failed", it) }
            FileLogger.i(TAG, "Disconnected deviceId=$usbDeviceId " +
                "position=${_currentPosition.value} moving=${_isMoving.value} target=${move?.target}")
        }
        usbConnection = null
        usbDeviceId = null
        move = null
        maxStepLimit = null
        movingReadFailed = false
        positionReadFailed = false
        missingReadbacks = 0
        awaitingHaltReadback = false
    }

    private fun setConnected(connected: Boolean) {
        _isConnected.value = connected
        if (connected) return
        _eafInfo.value = null
        _currentPosition.value = 0
        _isMoving.value = false
        _temperature.value = null
        _commandFailed.value = false
    }

    fun moveTo(position: Int, current: () -> Boolean = { true }) {
        _commandFailed.value = false
        commands.submit(Kind.MOVE, allowed = current) { moveToLocked(position, it) }
    }

    private fun moveToLocked(position: Int, valid: () -> Boolean) {
        if (!_isConnected.value) {
            FileLogger.w(TAG, "Move skipped reason=disconnected requested=$position")
            return
        }
        val info = _eafInfo.value ?: return
        if (info.maxPosition <= info.minPosition) {
            FileLogger.w(TAG, "Move skipped reason=unavailable_travel requested=$position maxStep=${info.maxStep}")
            return
        }
        if (positionReadFailed) {
            _commandFailed.value = true
            FileLogger.w(TAG, "Move skipped because current position is unavailable requested=$position")
            return
        }
        _commandFailed.value = false
        val clamped = position.coerceIn(info.minPosition, info.maxPosition)
        val current = _currentPosition.value
        FileLogger.i(TAG, "Move requested current=$current requested=$position target=$clamped " +
            "range=${info.minPosition}..${info.maxPosition} moving=${_isMoving.value} " +
            "backlashSteps=${info.backlashSteps} backlashDirection=${info.backlashDirection}")
        if (clamped == current && !_isMoving.value) {
            FileLogger.i(TAG, "Move skipped reason=already_at_target target=$clamped requested=$position")
            return
        }

        val target = when {
            clamped < current && info.backlashDirection == 0 ->
                (clamped - info.backlashSteps).coerceAtLeast(info.minPosition)
            clamped > current && info.backlashDirection == 1 ->
                (clamped.toLong() + info.backlashSteps).coerceAtMost(info.maxPosition.toLong()).toInt()
            else -> clamped
        }
        startMove(target, clamped, valid)
    }

    private fun startMove(target: Int, finalTarget: Int, current: () -> Boolean) {
        if (target != finalTarget) FileLogger.i(TAG, "Backlash move target=$target finalTarget=$finalTarget")
        val hid = gsAafHid
        if (!current()) return
        val sent = if (hid == null) aaf.write(ToupcamJni.AAF_SETPOSITION, target)
            else hid.protocol.moveTo(target, current) >= 0
        if (sent) {
            commands.motionSent(current)
            awaitingHaltReadback = false
            move = Move(target, finalTarget, _currentPosition.value, elapsedRealtime(), current)
            _isMoving.value = true
        } else if (current()) {
            _commandFailed.value = true
            FileLogger.w(TAG, "Move rejected target=$target finalTarget=$finalTarget position=${_currentPosition.value}")
        }
    }

    fun moveRelative(steps: Int, current: () -> Boolean = { true }) {
        _commandFailed.value = false
        commands.submit(Kind.MOVE, allowed = current) { valid ->
            val target = _currentPosition.value.toLong() + steps
            moveToLocked(target.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt(), valid)
        }
    }

    fun halt(expectedConnection: UUID? = null) = enqueueStop(Kind.HALT, expectedConnection)
    internal fun releaseRemoteMotion(epoch: Long) = enqueueStop(Kind.Released(epoch), null)

    private fun enqueueStop(kind: Kind, expectedConnection: UUID?) {
        if (expectedConnection != null && expectedConnection != connectionId) return
        if (kind == Kind.HALT) _commandFailed.value = false
        commands.submit(kind, expectedConnection) {
            FileLogger.i(TAG, "Halt requested position=${_currentPosition.value} target=${move?.target}")
            move?.let { it.finalTarget = it.target }
            val sent = aaf.write(ToupcamJni.AAF_HALT, 0)
            _commandFailed.value = !sent
            check(sent) { "Focuser halt rejected" }
            if (it()) {
                move = null
                // HALT acknowledges the write only. Publish idle after fresh encoder and motion reads.
                awaitingHaltReadback = _isMoving.value
            }
        }
    }

    // The GS-AAF checks idle over HID before changing a register. Recheck the grant
    // after that blocking read as well as before each write in a multi-step setting.
    private fun writeSetting(action: Int, value: Int, current: () -> Boolean): Boolean {
        if (!current()) return false
        val hid = gsAafHid ?: return aaf.write(action, value)
        return hid.protocol.command(action, value, null, current) >= 0
    }

    fun setZero(grant: (() -> Boolean)? = null) =
        commands.submit(Kind.SETTING, allowed = grant) { current ->
            if (!_isConnected.value) return@submit
            if (writeSetting(ToupcamJni.AAF_SETZERO, 0, current)) {
                if (gsAafHid == null) _currentPosition.value = 0
                else aaf.readPosition()?.let { _currentPosition.value = it }
            }
        }

    fun setDirection(dir: Int, grant: (() -> Boolean)? = null) =
        commands.submit(Kind.SETTING, allowed = grant) { current ->
            val info = _eafInfo.value ?: return@submit
            if (writeSetting(ToupcamJni.AAF_SETDIRECTION, dir, current)) {
                _eafInfo.value = info.copy(direction = dir)
            }
        }

    fun setFineStep(step: Int, grant: (() -> Boolean)? = null) =
        commands.submit(Kind.SETTING, allowed = grant) { current ->
            val info = _eafInfo.value ?: return@submit
            val clamped = step.coerceAtLeast(1)
            if (writeSetting(ToupcamJni.AAF_SETFINE, clamped, current)) {
                val coarse = coarseStepFor(clamped)
                val coarseApplied = writeSetting(ToupcamJni.AAF_SETCOARSE, coarse, current)
                _eafInfo.value = info.copy(fineStep = clamped, coarseStep = if (coarseApplied) coarse else info.coarseStep)
            }
        }

    fun setCoarseStep(step: Int, grant: (() -> Boolean)? = null) =
        commands.submit(Kind.SETTING, allowed = grant) { current ->
            val info = _eafInfo.value ?: return@submit
            val coarseStep = step.coerceAtLeast(1)
            if (writeSetting(ToupcamJni.AAF_SETCOARSE, coarseStep, current)) {
                _eafInfo.value = info.copy(coarseStep = coarseStep)
            }
        }

    fun setMaxStep(maxStep: Int, grant: (() -> Boolean)? = null) =
        commands.submit(Kind.SETTING, allowed = grant) { current ->
            val info = _eafInfo.value ?: return@submit
            val clamped = maxStep.coerceIn(1, maxStepLimit ?: Int.MAX_VALUE)
            if (writeSetting(ToupcamJni.AAF_SETMAXSTEP, clamped, current)) {
                val readback = aaf.read(ToupcamJni.AAF_GETMAXSTEP)
                val effective = (readback ?: info.maxStep).coerceIn(0, maxStepLimit ?: Int.MAX_VALUE)
                _eafInfo.value = info.copy(maxStep = effective, maxPosition = effective)
                FileLogger.i(TAG, "Max step requested=$clamped readback=$readback effective=$effective")
            }
        }

    fun setBacklash(steps: Int, direction: Int, grant: (() -> Boolean)? = null) =
        commands.submit(Kind.SETTING, allowed = grant) {
            val info = _eafInfo.value ?: return@submit
            _eafInfo.value = info.copy(backlashSteps = steps.coerceAtLeast(0), backlashDirection = direction)
        }

    private fun coarseStepFor(fine: Int): Int = fine.coerceAtMost(Int.MAX_VALUE / 5) * 5

    private fun readMoving(): Boolean? = aaf.isMoving(logFailure = !movingReadFailed).also {
        if (movingReadFailed && it != null) FileLogger.i(TAG, "ISMOVING recovered deviceMoving=$it")
        movingReadFailed = it == null
    }

    private suspend fun pollLoop(current: () -> Boolean) {
        while (current()) {
            val interval = synchronized(sdk) {
                if (!current()) return
                try {
                    if (!commands.stopPending()) poll(current)
                    // Lose the connection rather than report that an unobservable motor stopped.
                    // A pending STOP always gets a chance to write before retirement.
                    if (missingReadbacks >= 5 && !commands.stopPending()) {
                        haltBeforeRetiring(current)
                        FileLogger.w(TAG, "Lost focuser readback, retiring connection")
                        return
                    }
                } catch (error: Exception) {
                    if (current()) {
                        haltBeforeRetiring(current)
                        FileLogger.e(TAG, "Status polling failed", error)
                    }
                    return
                }
                if (_isMoving.value) 200L else 1_000L
            }
            delay(interval)
        }
    }

    // Read failure does not imply that the write endpoint is gone. The SDK
    // lock and generation still belong to this session until the poller exits.
    private fun haltBeforeRetiring(current: () -> Boolean) {
        val pending = move ?: return
        pending.finalTarget = pending.target
        if (!current()) return
        _commandFailed.value = true
        runCatching { check(aaf.write(ToupcamJni.AAF_HALT, 0)) }
            .onFailure { FileLogger.e(TAG, "Halt on lost readback failed", it) }
    }

    private fun poll(current: () -> Boolean) {
        val moving = readMoving()
        if (!current() || commands.stopPending()) return
        val position = aaf.readPosition(logFailure = !positionReadFailed)
        if (!current()) return
        if (positionReadFailed && position != null) FileLogger.i(TAG, "GETPOSITION recovered position=$position")
        positionReadFailed = position == null
        // Legacy ISMOVING=E_NOTIMPL can only fall back to a fresh encoder read.
        // Even an explicit "stopped" cannot confirm where an unobservable move ended.
        val reliable = position != null && (moving != null || aaf.movingUnsupported)
        if (position == null || (!reliable && _isMoving.value)) missingReadbacks++ else missingReadbacks = 0
        if (commands.stopPending()) return
        val changed = position != null && position != _currentPosition.value
        if (position != null) _currentPosition.value = position
        val pending = move
        if (pending != null) {
            val now = elapsedRealtime()
            val elapsed = now - pending.startedAt
            if (changed || moving == true) pending.lastProgressAt = now
            if (reliable && moving != true && position == pending.target) {
                move = null
                if (pending.target == pending.finalTarget) {
                    FileLogger.i(TAG, "Move reached target=${pending.target} position=$position elapsedMs=$elapsed")
                } else {
                    FileLogger.i(TAG, "Backlash target reached position=$position nextTarget=${pending.finalTarget} elapsedMs=$elapsed")
                    startMove(pending.finalTarget, pending.finalTarget, pending.current)
                }
            } else if (reliable && now - pending.lastProgressAt >= MOVE_SETTLE_MS) {
                move = null
                _commandFailed.value = true
                FileLogger.w(TAG, "Move did not reach target=${pending.target} finalTarget=${pending.finalTarget} " +
                    "startPosition=${pending.initialPosition} readPosition=$position cachedPosition=${_currentPosition.value} " +
                    "deviceMoving=$moving elapsedMs=$elapsed idleMs=${now - pending.lastProgressAt}")
            } else if (now >= pending.nextLogAt) {
                pending.nextLogAt = now + MOVE_LOG_INTERVAL_MS
                FileLogger.i(TAG, "Move readback target=${pending.target} finalTarget=${pending.finalTarget} " +
                    "startPosition=${pending.initialPosition} readPosition=$position cachedPosition=${_currentPosition.value} " +
                    "deviceMoving=$moving elapsedMs=$elapsed")
            }
        } else if (moving != null && moving != _isMoving.value) {
            FileLogger.i(TAG, "Motion status deviceMoving=$moving readPosition=$position")
        }
        if (awaitingHaltReadback && reliable && moving != true) awaitingHaltReadback = false
        _isMoving.value = moving == true || move != null || awaitingHaltReadback ||
            (!reliable && _isMoving.value)
        if (!_isMoving.value && reliable) commands.observedIdle()
        if (commands.stopPending()) return
        aaf.read(ToupcamJni.AAF_GETTEMP, logFailure = false)?.let { _temperature.value = it / 10f }
    }
}
