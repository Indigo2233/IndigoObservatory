package com.indigo.mobileobservatory.accessories

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.indigo.mobileobservatory.accessories.cover.CoverCalibratorControllerRouter
import com.indigo.mobileobservatory.accessories.cover.DlcSerialCoverCalibratorAdapter
import com.indigo.mobileobservatory.accessories.cover.GeminiFlatpanelSerialAdapter
import com.indigo.mobileobservatory.accessories.filterwheel.FilterWheelControllerRouter
import com.indigo.mobileobservatory.accessories.filterwheel.OasisHidFilterWheelController
import com.indigo.mobileobservatory.accessories.filterwheel.ToupTekFilterWheelAdapter
import com.indigo.mobileobservatory.accessories.focuser.EFucoserSerialFocuserController
import com.indigo.mobileobservatory.accessories.focuser.FocuserConnectJobs
import com.indigo.mobileobservatory.accessories.focuser.FocuserControllerRouter
import com.indigo.mobileobservatory.accessories.focuser.GeminiEafSerialFocuserController
import com.indigo.mobileobservatory.accessories.focuser.OasisHidFocuserController
import com.indigo.mobileobservatory.accessories.focuser.ToupTekFocuserAdapter
import com.indigo.mobileobservatory.accessories.focuser.ZwoEafFocuserController
import com.indigo.mobileobservatory.accessories.oasis.OasisUsbIds
import com.indigo.mobileobservatory.accessories.zwo.ZwoEafUsbIds
import com.indigo.mobileobservatory.accessories.power.GeminiPowerBoxController
import com.indigo.mobileobservatory.accessories.power.PowerBoxController
import com.indigo.mobileobservatory.accessories.power.PowerBoxControllerRouter
import com.indigo.mobileobservatory.accessories.rotator.EcaaSerialRotatorAdapter
import com.indigo.mobileobservatory.accessories.rotator.RotatorAdapterKind
import com.indigo.mobileobservatory.accessories.rotator.RotatorControllerRouter
import com.indigo.mobileobservatory.accessories.rotator.WandererSerialRotatorAdapter
import com.indigo.mobileobservatory.camera.AccessoryDeviceEntry
import com.indigo.mobileobservatory.camera.AccessoryType
import com.indigo.mobileobservatory.camera.toupcam.EAFController
import com.indigo.mobileobservatory.camera.toupcam.ToupTekDevices
import com.indigo.mobileobservatory.camera.toupcam.ToupcamJni
import com.indigo.mobileobservatory.camera.uvc.isUvc
import com.indigo.mobileobservatory.util.FileLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

class AccessoryDeviceManager(context: Context) {
    companion object {
        private const val TAG = "AccessoryMgr"
        private const val ACTION_FILTER_WHEEL_PERMISSION =
            "com.indigo.mobileobservatory.ACCESSORY_FILTER_WHEEL_PERMISSION"
        private const val ACTION_FOCUSER_PERMISSION =
            "com.indigo.mobileobservatory.ACCESSORY_FOCUSER_PERMISSION"
        private const val ACTION_EFUCOSER_PERMISSION =
            "com.indigo.mobileobservatory.ACCESSORY_EFUCOSER_PERMISSION"
        private const val ACTION_COVER_PERMISSION =
            "com.indigo.mobileobservatory.ACCESSORY_COVER_PERMISSION"
        private const val ACTION_ROTATOR_PERMISSION =
            "com.indigo.mobileobservatory.ACCESSORY_ROTATOR_PERMISSION"
        private const val ACTION_POWER_BOX_PERMISSION =
            "com.indigo.mobileobservatory.ACCESSORY_POWER_BOX_PERMISSION"
        private const val ACTION_SERIAL_AUTO_PERMISSION =
            "com.indigo.mobileobservatory.ACCESSORY_SERIAL_AUTO_PERMISSION"
        const val VIRTUAL_FOCUSER_DEVICE_ID = -1001
        const val VIRTUAL_FILTER_WHEEL_DEVICE_ID = -1002
        const val VIRTUAL_ROTATOR_DEVICE_ID = -1003
        const val VIRTUAL_COVER_DEVICE_ID = -1004
        const val VIRTUAL_POWER_BOX_DEVICE_ID = -1005
    }

    private val appContext = context.applicationContext
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var registered = false
    private val probeMutex = Mutex()
    private var probeJob: Job? = null
    private var probeGeneration = 0
    @Volatile
    private var excludedUsbDeviceIds: Set<Int> = emptySet()

    private val toupTekFilterWheel = com.indigo.mobileobservatory.camera.toupcam.FilterWheelController()
    private val oasisFilterWheel = OasisHidFilterWheelController()
    val filterWheelController = FilterWheelControllerRouter(
        scope = scope,
        toupTek = ToupTekFilterWheelAdapter(toupTekFilterWheel),
        oasis = oasisFilterWheel
    )
    private val toupTekFocuser = EAFController()
    private val efucoserFocuser = EFucoserSerialFocuserController()
    private val geminiEafFocuser = GeminiEafSerialFocuserController()
    private val oasisFocuser = OasisHidFocuserController()
    private val zwoEafFocuser = ZwoEafFocuserController()
    val focuserController = FocuserControllerRouter(
        scope = scope,
        toupTek = ToupTekFocuserAdapter(toupTekFocuser),
        efucoser = efucoserFocuser,
        geminiEaf = geminiEafFocuser,
        oasis = oasisFocuser,
        zwoEaf = zwoEafFocuser
    )
    private val dlcCover = DlcSerialCoverCalibratorAdapter()
    private val geminiFlat = GeminiFlatpanelSerialAdapter()
    val coverController = CoverCalibratorControllerRouter(
        scope = scope,
        dlc = dlcCover,
        gemini = geminiFlat
    )
    private val ecaaRotator = EcaaSerialRotatorAdapter()
    private val wandererRotator = WandererSerialRotatorAdapter()
    val rotatorController = RotatorControllerRouter(
        scope = scope,
        ecaa = ecaaRotator,
        wanderer = wandererRotator
    )
    private val geminiPowerBox = GeminiPowerBoxController()
    val powerBoxController = PowerBoxControllerRouter(
        scope = scope,
        gemini = geminiPowerBox
    )
    private val _activeFilterWheelDeviceId = MutableStateFlow<Int?>(null)
    val activeFilterWheelDeviceId: StateFlow<Int?> = _activeFilterWheelDeviceId.asStateFlow()
    private val _activeFocuserDeviceId = MutableStateFlow<Int?>(null)
    val activeFocuserDeviceId: StateFlow<Int?> = _activeFocuserDeviceId.asStateFlow()
    private val _activeCoverDeviceId = MutableStateFlow<Int?>(null)
    val activeCoverDeviceId: StateFlow<Int?> = _activeCoverDeviceId.asStateFlow()
    private val _activeRotatorDeviceId = MutableStateFlow<Int?>(null)
    val activeRotatorDeviceId: StateFlow<Int?> = _activeRotatorDeviceId.asStateFlow()
    private val _activePowerBoxDeviceId = MutableStateFlow<Int?>(null)
    val activePowerBoxDeviceId: StateFlow<Int?> = _activePowerBoxDeviceId.asStateFlow()
    private var pendingFilterWheelDeviceId: Int? = null
    private var pendingFocuserDeviceId: Int? = null
    private var pendingEfucoserDeviceId: Int? = null
    private var pendingCoverDeviceId: Int? = null
    private var pendingRotatorDeviceId: Int? = null
    private var pendingPowerBoxDeviceId: Int? = null
    @Volatile private var pendingSerialAutoDeviceId: Int? = null
    // Probe results have their own generation. Unplugging one adapter must not cancel
    // a different role's open or let a late result activate a replacement device.
    private val serialProbes = FocuserConnectJobs(scope) { setDeviceProbing(it, false) }
    private val focuserAttempts = FocuserConnectJobs(scope, detach = ::detachFocuser)

    private fun detachFocuser(deviceId: Int) {
        toupTekFocuser.detach(deviceId)
        efucoserFocuser.detach(deviceId)
        geminiEafFocuser.detach(deviceId)
        oasisFocuser.disconnect(device = deviceId)
        zwoEafFocuser.detach(deviceId)
    }

    private var coverConnectJob: Job? = null
    private var rotatorConnectJob: Job? = null
    private var powerBoxConnectJob: Job? = null

    private val _devices = MutableStateFlow<List<AccessoryDeviceEntry>>(emptyList())
    val devices: StateFlow<List<AccessoryDeviceEntry>> = _devices.asStateFlow()

    private val _scanError = MutableStateFlow<String?>(null)
    val scanError: StateFlow<String?> = _scanError.asStateFlow()

    @Suppress("DEPRECATION")
    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> scan()
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE) ?: return
                    if (_activeFocuserDeviceId.value == device.deviceId ||
                        pendingFocuserDeviceId == device.deviceId || focuserAttempts.deviceId == device.deviceId) {
                        FileLogger.i(TAG, "Focuser USB detached ${ToupTekDevices.focuserUsbIdentity(device)} " +
                            "active=${_activeFocuserDeviceId.value} pending=$pendingFocuserDeviceId")
                    }
                    // A rescan may already have removed this entry. The open
                    // attempt still owns the USB ID regardless of serial role.
                    if (pendingFocuserDeviceId == device.deviceId) pendingFocuserDeviceId = null
                    if (pendingEfucoserDeviceId == device.deviceId) pendingEfucoserDeviceId = null
                    if (pendingSerialAutoDeviceId == device.deviceId) pendingSerialAutoDeviceId = null
                    serialProbes.cancel(device.deviceId)
                    focuserAttempts.cancel(device.deviceId)
                    if (_activeFocuserDeviceId.value == device.deviceId) {
                        detachFocuser(device.deviceId)
                        focuserController.clearDetached()
                        _activeFocuserDeviceId.value = null
                    }
                    val detached = _devices.value.firstOrNull {
                        it.usbDevice.deviceId == device.deviceId
                    } ?: return
                    when (detached.type) {
                        AccessoryType.FILTER_WHEEL -> {
                            if (pendingFilterWheelDeviceId == device.deviceId) pendingFilterWheelDeviceId = null
                            if (_activeFilterWheelDeviceId.value == device.deviceId) disconnectFilterWheel()
                        }
                        AccessoryType.FOCUSER,
                        AccessoryType.EFUCOSER_FOCUSER -> Unit
                        AccessoryType.SERIAL_DEVICE -> {
                            if (_activeCoverDeviceId.value == device.deviceId) disconnectCover()
                            if (_activeRotatorDeviceId.value == device.deviceId) disconnectRotator()
                            if (_activePowerBoxDeviceId.value == device.deviceId) disconnectPowerBox()
                        }
                    }
                    _devices.value = _devices.value.filterNot {
                        it.usbDevice.deviceId == device.deviceId
                    }
                }
                ACTION_FILTER_WHEEL_PERMISSION -> {
                    val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted && device != null &&
                        pendingFilterWheelDeviceId == device.deviceId) {
                        connectFilterWheelGranted(device)
                    } else {
                        _scanError.value = "Filter wheel USB permission denied"
                    }
                    pendingFilterWheelDeviceId = null
                }
                ACTION_FOCUSER_PERMISSION -> {
                    val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    FileLogger.i(TAG, "Focuser USB permission response granted=$granted pending=$pendingFocuserDeviceId " +
                        "device=${device?.let(ToupTekDevices::focuserUsbIdentity)}")
                    if (device == null || pendingFocuserDeviceId != device.deviceId) return
                    if (granted) {
                        connectFocuserGranted(device)
                    } else {
                        _scanError.value = "Focuser USB permission denied"
                    }
                    pendingFocuserDeviceId = null
                }
                ACTION_EFUCOSER_PERMISSION -> {
                    val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (device == null || pendingEfucoserDeviceId != device.deviceId) return
                    if (granted) {
                        connectSerialFocuserByRole(device)
                    } else {
                        _scanError.value = "EFucoser USB permission denied"
                    }
                    pendingEfucoserDeviceId = null
                }
                ACTION_COVER_PERMISSION -> {
                    val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted && device != null && pendingCoverDeviceId == device.deviceId) {
                        connectSerialCoverByRole(device)
                    } else {
                        _scanError.value = "Cover / flat panel USB permission denied"
                    }
                    pendingCoverDeviceId = null
                }
                ACTION_ROTATOR_PERMISSION -> {
                    val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted && device != null && pendingRotatorDeviceId == device.deviceId) {
                        connectRotatorGranted(device)
                    } else {
                        _scanError.value = "electric CAA USB permission denied"
                    }
                    pendingRotatorDeviceId = null
                }
                ACTION_POWER_BOX_PERMISSION -> {
                    val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted && device != null && pendingPowerBoxDeviceId == device.deviceId) {
                        connectPowerBoxGranted(device)
                    } else {
                        _scanError.value = "Gemini power box USB permission denied"
                    }
                    pendingPowerBoxDeviceId = null
                }
                ACTION_SERIAL_AUTO_PERMISSION -> {
                    val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    val pendingId = pendingSerialAutoDeviceId ?: return
                    if (device != null && pendingId != device.deviceId) return
                    pendingSerialAutoDeviceId = null
                    if (granted && device != null) {
                        runSerialAutoConnect(device)
                    } else {
                        setDeviceProbing(pendingId, false)
                        _scanError.value = "USB serial permission denied"
                    }
                }
            }
        }
    }

    fun register() {
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_FILTER_WHEEL_PERMISSION)
            addAction(ACTION_FOCUSER_PERMISSION)
            addAction(ACTION_EFUCOSER_PERMISSION)
            addAction(ACTION_COVER_PERMISSION)
            addAction(ACTION_ROTATOR_PERMISSION)
            addAction(ACTION_POWER_BOX_PERMISSION)
            addAction(ACTION_SERIAL_AUTO_PERMISSION)
        }
        ContextCompat.registerReceiver(
            appContext,
            usbReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        registered = true
        scan()
    }

    fun setExcludedUsbDeviceIds(deviceIds: Set<Int>) {
        if (excludedUsbDeviceIds == deviceIds) return
        excludedUsbDeviceIds = deviceIds
        scan()
    }

    fun scan() {
        val discovered = mutableListOf<AccessoryDeviceEntry>()
        _scanError.value = null
        val excluded = excludedUsbDeviceIds
        try {
            usbManager.deviceList.values.forEach { device ->
                if (device.deviceId in excluded) return@forEach
                if (ZwoEafUsbIds.isEaf(device.vendorId, device.productId)) {
                    discovered += AccessoryDeviceEntry("ZWO EAF", AccessoryType.FOCUSER, device)
                    return@forEach
                }
                if (device.vendorId == OasisUsbIds.vendorId) {
                    val entry = when {
                        OasisUsbIds.isFilterWheel(device.productId) ->
                            AccessoryDeviceEntry("Oasis Filter Wheel", AccessoryType.FILTER_WHEEL, device)
                        OasisUsbIds.isFocuser(device.productId) ->
                            AccessoryDeviceEntry("Oasis Focuser", AccessoryType.FOCUSER, device)
                        else -> null
                    }
                    if (entry != null) discovered += entry
                    return@forEach
                }
                if (ToupTekDevices.isVendor(device.vendorId)) {
                    val isGsAaf = ToupTekDevices.isGsAaf(device.vendorId, device.productId)
                    val type = when {
                        runCatching {
                            ToupcamJni.isFilterWheel(device.vendorId, device.productId)
                        }.getOrDefault(false) -> AccessoryType.FILTER_WHEEL
                        runCatching {
                            ToupcamJni.isAutoFocuser(device.vendorId, device.productId)
                        }.onFailure { error ->
                            FileLogger.e(TAG, "ToupTek focuser classification failed ${ToupTekDevices.focuserUsbIdentity(device)}", error)
                        }.getOrDefault(false) -> AccessoryType.FOCUSER
                        else -> null
                    }
                    if (type == null) {
                        if (isGsAaf) {
                            FileLogger.w(TAG, "GS-AAF missing from accessory list ${ToupTekDevices.focuserUsbIdentity(device)}")
                        }
                        return@forEach
                    }
                    val fallbackName = when (type) {
                        AccessoryType.FILTER_WHEEL -> "ToupTek Filter Wheel"
                        AccessoryType.FOCUSER -> "ToupTek Focuser"
                        AccessoryType.EFUCOSER_FOCUSER -> "EFucoser"
                        AccessoryType.SERIAL_DEVICE -> "USB Serial Device"
                    }
                    val sdkModel = runCatching {
                        ToupcamJni.getModelName(device.vendorId, device.productId)
                    }.getOrNull()
                    val name = if (isGsAaf) "GS-AAF" else sdkModel ?: fallbackName
                    if (type == AccessoryType.FOCUSER && _devices.value.none { it.usbDevice.deviceId == device.deviceId }) {
                        FileLogger.i(TAG, "Focuser discovered ${ToupTekDevices.focuserUsbIdentity(device)} sdkModel=$sdkModel")
                    }
                    discovered += AccessoryDeviceEntry(name, type, device)
                }
            }
            UsbSerialProber.getDefaultProber().findAllDrivers(usbManager).forEach { driver ->
                val device = driver.device
                if (device.deviceId in excluded || device.isUvc() ||
                    ToupTekDevices.isVendor(device.vendorId) ||
                    ZwoEafUsbIds.isEaf(device.vendorId, device.productId) ||
                    device.vendorId == OasisUsbIds.vendorId ||
                    discovered.any { it.usbDevice.deviceId == device.deviceId }) {
                    return@forEach
                }
                val product = device.productName?.takeIf { it.isNotBlank() }
                    ?: "USB Serial ${device.vendorId.toString(16)}:${device.productId.toString(16)}"
                val knownRoles = knownConnectedRoles(device.deviceId)
                discovered += AccessoryDeviceEntry(
                    name = product,
                    type = AccessoryType.SERIAL_DEVICE,
                    usbDevice = device,
                    serialRoles = knownRoles,
                    probing = knownRoles == null && usbManager.hasPermission(device)
                )
            }
        } catch (e: Throwable) {
            FileLogger.e(TAG, "Accessory scan failed", e)
            _scanError.value = e.message ?: "Accessory scan failed"
        }
        _devices.value = discovered
        startProtocolProbe(discovered)
    }

    fun connect(device: AccessoryDeviceEntry) {
        if (device.type == AccessoryType.FOCUSER ||
            device.type == AccessoryType.EFUCOSER_FOCUSER) {
            focuserAttempts.cancel()
        }
        when (device.type) {
            AccessoryType.FILTER_WHEEL -> {
                pendingFilterWheelDeviceId = device.usbDevice.deviceId
                requestPermission(
                    device.usbDevice,
                    ACTION_FILTER_WHEEL_PERMISSION,
                    20
                ) {
                    pendingFilterWheelDeviceId = null
                    connectFilterWheelGranted(device.usbDevice)
                }
            }
            AccessoryType.FOCUSER -> {
                pendingFocuserDeviceId = device.usbDevice.deviceId
                FileLogger.i(TAG, "Focuser connect requested ${ToupTekDevices.focuserUsbIdentity(device.usbDevice)} " +
                    "hasPermission=${usbManager.hasPermission(device.usbDevice)}")
                requestPermission(
                    device.usbDevice,
                    ACTION_FOCUSER_PERMISSION,
                    21
                ) {
                    pendingFocuserDeviceId = null
                    connectFocuserGranted(device.usbDevice)
                }
            }
            AccessoryType.EFUCOSER_FOCUSER -> {
                pendingEfucoserDeviceId = device.usbDevice.deviceId
                requestPermission(
                    device.usbDevice,
                    ACTION_EFUCOSER_PERMISSION,
                    22
                ) {
                    pendingEfucoserDeviceId = null
                    connectEfucoser(device.usbDevice)
                }
            }
            AccessoryType.SERIAL_DEVICE -> connectEfucoser(device)
        }
    }

    fun connectEfucoser(device: AccessoryDeviceEntry) {
        if (!claimable(device.usbDevice.deviceId, "电调焦")) return
        pendingEfucoserDeviceId = device.usbDevice.deviceId
        requestPermission(device.usbDevice, ACTION_EFUCOSER_PERMISSION, 22) {
            pendingEfucoserDeviceId = null
            connectSerialFocuserByRole(device.usbDevice, device.serialRoles)
        }
    }

    fun connectCover(device: AccessoryDeviceEntry) {
        if (!claimable(device.usbDevice.deviceId, "镜头盖")) return
        pendingCoverDeviceId = device.usbDevice.deviceId
        requestPermission(device.usbDevice, ACTION_COVER_PERMISSION, 23) {
            pendingCoverDeviceId = null
            connectSerialCoverByRole(device.usbDevice, device.serialRoles)
        }
    }

    fun connectRotator(device: AccessoryDeviceEntry) {
        if (!claimable(device.usbDevice.deviceId, "CAA")) return
        pendingRotatorDeviceId = device.usbDevice.deviceId
        requestPermission(device.usbDevice, ACTION_ROTATOR_PERMISSION, 24) {
            pendingRotatorDeviceId = null
            connectRotatorGranted(device.usbDevice)
        }
    }

    fun connectPowerBox(device: AccessoryDeviceEntry) {
        if (!claimable(device.usbDevice.deviceId, "Gemini power box")) return
        pendingPowerBoxDeviceId = device.usbDevice.deviceId
        requestPermission(device.usbDevice, ACTION_POWER_BOX_PERMISSION, 26) {
            pendingPowerBoxDeviceId = null
            connectPowerBoxGranted(device.usbDevice)
        }
    }

    /**
     * Request USB permission if needed, probe CAA / focuser / cover identity,
     * then connect the uniquely matched role.
     */
    fun connectSerialAuto(device: AccessoryDeviceEntry) {
        if (device.type != AccessoryType.SERIAL_DEVICE &&
            device.type != AccessoryType.EFUCOSER_FOCUSER
        ) {
            connect(device)
            return
        }
        if (!claimable(device.usbDevice.deviceId, "串口器材")) return
        setDeviceProbing(pendingSerialAutoDeviceId, false)
        setDeviceProbing(device.usbDevice.deviceId, true)
        pendingSerialAutoDeviceId = device.usbDevice.deviceId
        requestPermission(device.usbDevice, ACTION_SERIAL_AUTO_PERMISSION, 25) {
            pendingSerialAutoDeviceId = null
            runSerialAutoConnect(device.usbDevice)
        }
    }

    private fun connectFilterWheelGranted(device: UsbDevice) {
        // Keep identity tied to the physical USB device, never to the global connected flag.
        disconnectFilterWheel()
        _scanError.value = null
        try {
            if (device.vendorId == OasisUsbIds.vendorId && OasisUsbIds.isFilterWheel(device.productId)) {
                if (oasisFilterWheel.open(appContext, device)) {
                    filterWheelController.useOasis()
                    _activeFilterWheelDeviceId.value = device.deviceId
                } else {
                    _scanError.value = "Failed to connect Oasis filter wheel"
                }
            } else {
                if (toupTekFilterWheel.open(appContext, device)) {
                    filterWheelController.useToupTek()
                    _activeFilterWheelDeviceId.value = device.deviceId
                } else {
                    _scanError.value = "Failed to connect ToupTek filter wheel"
                }
            }
        } catch (error: Throwable) {
            disconnectFilterWheel()
            _scanError.value = error.message ?: "Failed to connect filter wheel"
            FileLogger.e(TAG, "Filter wheel connection failed", error)
        }
    }

    private fun connectFocuserGranted(device: UsbDevice) {
        val zwo = ZwoEafUsbIds.isEaf(device.vendorId, device.productId)
        val oasis = device.vendorId == OasisUsbIds.vendorId && OasisUsbIds.isFocuser(device.productId)
        val gsAaf = ToupTekDevices.isGsAaf(device.vendorId, device.productId)
        _scanError.value = null
        focuserAttempts.start(device.deviceId, {
            try {
                val wanted = { isActive }
                when {
                    zwo -> zwoEafFocuser.open(appContext, device, wanted)
                    oasis -> oasisFocuser.open(appContext, device, wanted) != null
                    else -> toupTekFocuser.open(appContext, device, wanted)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                FileLogger.e(TAG, "Focuser connection crashed", error)
                false
            }
        }) { connected ->
            val ready = when {
                zwo -> zwoEafFocuser.connectionId
                oasis -> oasisFocuser.connectionId
                else -> toupTekFocuser.connectionId
            }
            if (connected && ready != null) {
                when {
                    zwo -> focuserController.useZwoEaf()
                    oasis -> focuserController.useOasis()
                    else -> focuserController.useToupTek()
                }
                _activeFocuserDeviceId.value = device.deviceId
                FileLogger.i(TAG, "Focuser controller activated deviceId=${device.deviceId}")
            } else {
                if (!focuserController.isConnected.value || _activeFocuserDeviceId.value == device.deviceId) {
                    _activeFocuserDeviceId.value = null
                }
                _scanError.value = when {
                    zwo -> "Failed to connect ZWO EAF"
                    oasis -> "Failed to connect Oasis focuser"
                    gsAaf -> "Failed to connect GS-AAF. Export the diagnostic log for details."
                    else -> "Failed to connect focuser"
                }
            }
        }
    }

    fun disconnectFilterWheel() {
        pendingFilterWheelDeviceId = null
        try {
            filterWheelController.close()
        } finally {
            _activeFilterWheelDeviceId.value = null
        }
    }

    fun disconnectFocuser() {
        pendingFocuserDeviceId = null
        pendingEfucoserDeviceId = null
        focuserAttempts.cancel()
        focuserController.close()
        efucoserFocuser.close()
        geminiEafFocuser.close()
        oasisFocuser.close()
        zwoEafFocuser.close()
        _activeFocuserDeviceId.value = null
    }

    fun disconnectCover() {
        coverConnectJob?.cancel()
        coverConnectJob = null
        coverController.close()
        dlcCover.close()
        geminiFlat.close()
        _activeCoverDeviceId.value = null
    }

    fun disconnectRotator() {
        rotatorConnectJob?.cancel()
        rotatorConnectJob = null
        rotatorController.close()
        _activeRotatorDeviceId.value = null
    }

    fun disconnectPowerBox() {
        powerBoxConnectJob?.cancel()
        powerBoxConnectJob = null
        powerBoxController.close()
        _activePowerBoxDeviceId.value = null
    }

    fun hasConnectedPhysicalAccessory(): Boolean =
        (_activeFocuserDeviceId.value != null && _activeFocuserDeviceId.value != VIRTUAL_FOCUSER_DEVICE_ID) ||
            (_activeFilterWheelDeviceId.value != null && _activeFilterWheelDeviceId.value != VIRTUAL_FILTER_WHEEL_DEVICE_ID) ||
            (_activeRotatorDeviceId.value != null && _activeRotatorDeviceId.value != VIRTUAL_ROTATOR_DEVICE_ID) ||
            (_activeCoverDeviceId.value != null && _activeCoverDeviceId.value != VIRTUAL_COVER_DEVICE_ID) ||
            (_activePowerBoxDeviceId.value != null && _activePowerBoxDeviceId.value != VIRTUAL_POWER_BOX_DEVICE_ID)

    fun connectVirtualAccessories(
        focuser: com.indigo.mobileobservatory.accessories.focuser.FocuserController,
        filterWheel: com.indigo.mobileobservatory.accessories.filterwheel.FilterWheelController,
        rotator: com.indigo.mobileobservatory.accessories.rotator.RotatorController,
        cover: com.indigo.mobileobservatory.accessories.cover.CoverCalibratorController,
        powerBox: PowerBoxController
    ) {
        focuserController.useVirtual(focuser)
        _activeFocuserDeviceId.value = VIRTUAL_FOCUSER_DEVICE_ID
        filterWheelController.useVirtual(filterWheel)
        _activeFilterWheelDeviceId.value = VIRTUAL_FILTER_WHEEL_DEVICE_ID
        rotatorController.useVirtual(rotator)
        _activeRotatorDeviceId.value = VIRTUAL_ROTATOR_DEVICE_ID
        coverController.useVirtual(cover)
        _activeCoverDeviceId.value = VIRTUAL_COVER_DEVICE_ID
        powerBoxController.useVirtual(powerBox)
        _activePowerBoxDeviceId.value = VIRTUAL_POWER_BOX_DEVICE_ID
    }

    fun disconnectVirtualAccessories() {
        if (_activeFocuserDeviceId.value == VIRTUAL_FOCUSER_DEVICE_ID) disconnectFocuser()
        if (_activeFilterWheelDeviceId.value == VIRTUAL_FILTER_WHEEL_DEVICE_ID) disconnectFilterWheel()
        if (_activeRotatorDeviceId.value == VIRTUAL_ROTATOR_DEVICE_ID) disconnectRotator()
        if (_activeCoverDeviceId.value == VIRTUAL_COVER_DEVICE_ID) disconnectCover()
        if (_activePowerBoxDeviceId.value == VIRTUAL_POWER_BOX_DEVICE_ID) disconnectPowerBox()
    }

    fun unregister() {
        if (registered) {
            runCatching { appContext.unregisterReceiver(usbReceiver) }
            registered = false
        }
        probeJob?.cancel()
        probeGeneration++
        pendingSerialAutoDeviceId = null
        serialProbes.cancel()
        focuserAttempts.cancel()
        _activeFilterWheelDeviceId.value = null
        filterWheelController.destroy()
        focuserController.destroy()
        coverController.destroy()
        rotatorController.destroy()
        powerBoxController.destroy()
        scope.cancel()
        _devices.value = emptyList()
    }

    private fun knownConnectedRoles(deviceId: Int): Set<SerialAccessoryRole>? {
        val roles = linkedSetOf<SerialAccessoryRole>()
        if (geminiEafFocuser.connectedDeviceId == deviceId) {
            roles += SerialAccessoryRole.GEMINI_EAF
        } else if (_activeFocuserDeviceId.value == deviceId ||
            efucoserFocuser.connectedDeviceId == deviceId) {
            roles += SerialAccessoryRole.FOCUSER
        }
        if (geminiFlat.connectedDeviceId == deviceId) {
            roles += SerialAccessoryRole.GEMINI_FLAT
        } else if (_activeCoverDeviceId.value == deviceId ||
            dlcCover.connectedDeviceId == deviceId) {
            roles += SerialAccessoryRole.COVER
        }
        if (_activeRotatorDeviceId.value == deviceId ||
            rotatorController.connectedDeviceId == deviceId) {
            roles += if (rotatorController.activeKind == RotatorAdapterKind.WANDERER) {
                SerialAccessoryRole.WANDERER_ROTATOR
            } else {
                SerialAccessoryRole.ROTATOR
            }
        }
        if (powerBoxController.connectedDeviceId == deviceId ||
            _activePowerBoxDeviceId.value == deviceId) {
            roles += SerialAccessoryRole.GEMINI_POWER
        }
        return roles.takeIf { it.isNotEmpty() }
    }

    private fun startProtocolProbe(discovered: List<AccessoryDeviceEntry>) {
        val targets = discovered.filter {
            it.type == AccessoryType.SERIAL_DEVICE &&
                it.probing &&
                it.serialRoles == null &&
                usbManager.hasPermission(it.usbDevice) &&
                it.usbDevice.deviceId !in excludedUsbDeviceIds &&
                !isOccupied(it.usbDevice.deviceId)
        }
        probeJob?.cancel()
        val generation = ++probeGeneration
        if (targets.isEmpty()) return
        probeJob = scope.launch {
            val autoConnect = mutableListOf<Pair<UsbDevice, SerialAccessoryRole>>()
            probeMutex.withLock {
                for (entry in targets) {
                    if (generation != probeGeneration) return@withLock
                    if (entry.usbDevice.deviceId in excludedUsbDeviceIds) continue
                    if (isOccupied(entry.usbDevice.deviceId)) continue
                    // Skip devices the user is already trying to connect.
                    if (pendingEfucoserDeviceId == entry.usbDevice.deviceId ||
                        pendingCoverDeviceId == entry.usbDevice.deviceId ||
                        pendingRotatorDeviceId == entry.usbDevice.deviceId ||
                        pendingSerialAutoDeviceId == entry.usbDevice.deviceId ||
                        focuserAttempts.deviceId == entry.usbDevice.deviceId
                    ) {
                        updateDeviceRoles(entry.usbDevice.deviceId, emptySet())
                        continue
                    }
                    val roles = try {
                        SerialAccessoryProbe.probe(appContext, entry.usbDevice)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Throwable) {
                        Log.d(TAG, "Probe error: ${e.message}")
                        emptySet()
                    }
                    ensureActive()
                    if (generation != probeGeneration) return@withLock
                    if (_devices.value.none { it.usbDevice.deviceId == entry.usbDevice.deviceId }) continue
                    updateDeviceRoles(entry.usbDevice.deviceId, roles)
                    if (roles.size == 1) {
                        autoConnect += entry.usbDevice to roles.first()
                    }
                }
            }
            // Serialize the final presence check and connection registration with USB detach.
            // Never clear a newer scan's job if this one was superseded.
            withContext(Dispatchers.Main.immediate) {
                if (generation != probeGeneration) return@withContext
                probeJob = null
                for ((device, role) in autoConnect) {
                    if (generation != probeGeneration) break
                    if (device.deviceId in excludedUsbDeviceIds || isOccupied(device.deviceId)) continue
                    if (_devices.value.none { it.usbDevice.deviceId == device.deviceId }) continue
                    Log.i(TAG, "Auto-connecting probed role $role on ${device.deviceName}")
                    connectProbedRole(device, role)
                }
            }
        }
    }

    private fun runSerialAutoConnect(device: UsbDevice) {
        val id = device.deviceId
        serialProbes.start(id, open = {
            awaitProbeIdle()
            probeMutex.withLock {
                if (id in excludedUsbDeviceIds || isOccupied(id, includeAutoProbe = false)) {
                    return@withLock null
                }
                try {
                    SerialAccessoryProbe.probe(appContext, device)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Throwable) {
                    Log.d(TAG, "Auto probe error: ${e.message}")
                    emptySet()
                }
            }
        }) { roles ->
            if (roles == null || id in excludedUsbDeviceIds || isOccupied(id)) {
                setDeviceProbing(id, false)
            } else {
                updateDeviceRoles(id, roles)
                when {
                    roles.size == 1 -> connectProbedRole(device, roles.first())
                    roles.isEmpty() -> {
                        _scanError.value =
                            "未识别到电调 / Gemini 电调 / Gemini 平场 / 镜头盖 / CAA，请手动选择角色连接"
                    }
                }
            }
        }
    }

    private fun connectProbedRole(device: UsbDevice, role: SerialAccessoryRole) {
        when (role) {
            SerialAccessoryRole.FOCUSER -> {
                if (!claimable(device.deviceId, "电调焦")) return
                connectEfucoser(device)
            }
            SerialAccessoryRole.GEMINI_EAF -> {
                if (!claimable(device.deviceId, "Gemini 电调")) return
                connectGeminiEaf(device)
            }
            SerialAccessoryRole.COVER -> {
                if (!claimable(device.deviceId, "镜头盖")) return
                connectDlcCover(device)
            }
            SerialAccessoryRole.GEMINI_FLAT -> {
                if (!claimable(device.deviceId, "Gemini 平场")) return
                connectGeminiFlat(device)
            }
            SerialAccessoryRole.GEMINI_POWER -> {
                if (!claimable(device.deviceId, "Gemini power box")) return
                connectPowerBoxGranted(device)
            }
            SerialAccessoryRole.ROTATOR -> {
                if (!claimable(device.deviceId, "CAA")) return
                connectRotatorGranted(device)
            }
            SerialAccessoryRole.WANDERER_ROTATOR -> {
                if (!claimable(device.deviceId, "Wanderer CAA")) return
                connectRotatorGranted(device)
            }
        }
    }

    private fun setDeviceProbing(deviceId: Int?, probing: Boolean) {
        if (deviceId == null) return
        _devices.update { devices ->
            devices.map { entry ->
                if (entry.usbDevice.deviceId != deviceId) entry
                else entry.copy(probing = probing)
            }
        }
    }

    private fun updateDeviceRoles(deviceId: Int, roles: Set<SerialAccessoryRole>) {
        _devices.update { devices ->
            devices.map { entry ->
                if (entry.usbDevice.deviceId != deviceId) entry
                else entry.copy(serialRoles = roles, probing = false)
            }
        }
    }

    private fun isOccupied(deviceId: Int, includeAutoProbe: Boolean = true): Boolean {
        return (_activeFocuserDeviceId.value == deviceId) ||
            (_activeCoverDeviceId.value == deviceId) ||
            (_activeRotatorDeviceId.value == deviceId) ||
            (_activePowerBoxDeviceId.value == deviceId) ||
            (focuserAttempts.deviceId == deviceId) ||
            (pendingEfucoserDeviceId == deviceId) ||
            (pendingCoverDeviceId == deviceId) ||
            (pendingRotatorDeviceId == deviceId) ||
            (pendingPowerBoxDeviceId == deviceId) ||
            (pendingSerialAutoDeviceId == deviceId) ||
            (includeAutoProbe && serialProbes.deviceId == deviceId) ||
            (efucoserFocuser.connectedDeviceId == deviceId) ||
            (geminiEafFocuser.connectedDeviceId == deviceId) ||
            (dlcCover.connectedDeviceId == deviceId) ||
            (geminiFlat.connectedDeviceId == deviceId) ||
            (rotatorController.connectedDeviceId == deviceId) ||
            (powerBoxController.connectedDeviceId == deviceId)
    }

    /** Cancel scan-time probing and wait until the USB serial port is released. */
    private suspend fun awaitProbeIdle() {
        withContext(Dispatchers.Main.immediate) {
            probeGeneration++
            probeJob?.cancel()
            probeJob = null
        }
        probeMutex.withLock { }
        delay(250)
    }

    private fun connectSerialFocuserByRole(
        device: UsbDevice,
        roles: Set<SerialAccessoryRole>? = _devices.value
            .firstOrNull { it.usbDevice.deviceId == device.deviceId }
            ?.serialRoles
    ) {
        when {
            roles == setOf(SerialAccessoryRole.GEMINI_EAF) -> connectGeminiEaf(device)
            roles == setOf(SerialAccessoryRole.FOCUSER) -> connectEfucoser(device)
            else -> connectSerialFocuser(device, null)
        }
    }

    private fun connectEfucoser(device: UsbDevice) = connectSerialFocuser(device, SerialAccessoryRole.FOCUSER)

    private fun connectGeminiEaf(device: UsbDevice) = connectSerialFocuser(device, SerialAccessoryRole.GEMINI_EAF)

    private fun connectSerialFocuser(device: UsbDevice, role: SerialAccessoryRole?) {
        focuserAttempts.start(device.deviceId, {
            awaitProbeIdle()
            // EFucoser first for unknown roles. A failed open releases the
            // port before the next driver probes the same serial adapter.
            when {
                role != SerialAccessoryRole.GEMINI_EAF && efucoserFocuser.open(appContext, device) ->
                    SerialAccessoryRole.FOCUSER
                role != SerialAccessoryRole.FOCUSER && isActive && geminiEafFocuser.open(appContext, device) ->
                    SerialAccessoryRole.GEMINI_EAF
                else -> null
            }
        }) { connected ->
            when {
                connected == SerialAccessoryRole.FOCUSER && efucoserFocuser.connectionId != null -> {
                    focuserController.useEfucoser()
                    _activeFocuserDeviceId.value = device.deviceId
                }
                connected == SerialAccessoryRole.GEMINI_EAF && geminiEafFocuser.connectionId != null -> {
                    focuserController.useGeminiEaf()
                    _activeFocuserDeviceId.value = device.deviceId
                }
                else -> {
                    if (_activeFocuserDeviceId.value == device.deviceId) _activeFocuserDeviceId.value = null
                    _scanError.value = when (role) {
                        SerialAccessoryRole.FOCUSER -> efucoserFocuser.lastError.value ?: "EFucoser identification failed"
                        SerialAccessoryRole.GEMINI_EAF -> geminiEafFocuser.lastError.value ?: "Gemini EAF identification failed"
                        else -> listOfNotNull(efucoserFocuser.lastError.value, geminiEafFocuser.lastError.value)
                            .joinToString(" / ").ifEmpty { "Serial focuser identification failed" }
                    }
                }
            }
        }
    }

    private fun connectSerialCoverByRole(
        device: UsbDevice,
        roles: Set<SerialAccessoryRole>? = _devices.value
            .firstOrNull { it.usbDevice.deviceId == device.deviceId }
            ?.serialRoles
    ) {
        when {
            roles == setOf(SerialAccessoryRole.GEMINI_FLAT) -> connectGeminiFlat(device)
            roles == setOf(SerialAccessoryRole.COVER) -> connectDlcCover(device)
            else -> connectSerialCoverAuto(device)
        }
    }

    private fun connectDlcCover(device: UsbDevice) {
        coverConnectJob?.cancel()
        coverConnectJob = scope.launch {
            try {
                awaitProbeIdle()
                geminiFlat.close()
                if (dlcCover.open(appContext, device)) {
                    coverController.useDlc()
                    _activeCoverDeviceId.value = device.deviceId
                } else {
                    _scanError.value = dlcCover.lastError.value
                        ?: "DLCoverCalibrator identification failed"
                }
            } finally {
                coverConnectJob = null
            }
        }
    }

    private fun connectGeminiFlat(device: UsbDevice) {
        coverConnectJob?.cancel()
        coverConnectJob = scope.launch {
            try {
                awaitProbeIdle()
                dlcCover.close()
                if (geminiFlat.open(appContext, device)) {
                    coverController.useGemini()
                    _activeCoverDeviceId.value = device.deviceId
                } else {
                    _scanError.value = geminiFlat.lastError.value
                        ?: "Gemini flat panel identification failed"
                }
            } finally {
                coverConnectJob = null
            }
        }
    }

    /** Try Gemini flat panel first, then fall back to DLCoverCalibrator. */
    private fun connectSerialCoverAuto(device: UsbDevice) {
        coverConnectJob?.cancel()
        coverConnectJob = scope.launch {
            try {
                awaitProbeIdle()
                dlcCover.close()
                geminiFlat.close()
                when {
                    geminiFlat.open(appContext, device) -> {
                        coverController.useGemini()
                        _activeCoverDeviceId.value = device.deviceId
                    }
                    dlcCover.open(appContext, device) -> {
                        coverController.useDlc()
                        _activeCoverDeviceId.value = device.deviceId
                    }
                    else -> {
                        _scanError.value = geminiFlat.lastError.value
                            ?: dlcCover.lastError.value
                            ?: "Serial cover / flat panel identification failed"
                    }
                }
            } finally {
                coverConnectJob = null
            }
        }
    }

    private fun connectRotatorGranted(device: UsbDevice) {
        rotatorConnectJob?.cancel()
        rotatorConnectJob = scope.launch {
            try {
                awaitProbeIdle()
                val roles = _devices.value
                    .firstOrNull { it.usbDevice.deviceId == device.deviceId }
                    ?.serialRoles
                val connected = when {
                    roles == setOf(SerialAccessoryRole.WANDERER_ROTATOR) -> {
                        connectWandererRotator(device)
                    }
                    device.vendorId == 0x1a86 -> {
                        connectWandererRotator(device) || connectEcaaRotator(device)
                    }
                    else -> connectEcaaRotator(device)
                }
                if (!connected) {
                    _scanError.value = wandererRotator.lastError.value
                        ?: ecaaRotator.lastError.value
                        ?: "CAA identification failed"
                }
            } finally {
                rotatorConnectJob = null
            }
        }
    }

    private fun connectPowerBoxGranted(device: UsbDevice) {
        powerBoxConnectJob?.cancel()
        powerBoxConnectJob = scope.launch {
            try {
                awaitProbeIdle()
                powerBoxController.close()
                if (geminiPowerBox.open(appContext, device)) {
                    powerBoxController.useGemini()
                    _activePowerBoxDeviceId.value = device.deviceId
                    updateDeviceRoles(device.deviceId, setOf(SerialAccessoryRole.GEMINI_POWER))
                } else {
                    _scanError.value = geminiPowerBox.lastError.value
                        ?: "Gemini power box identification failed"
                }
            } finally {
                powerBoxConnectJob = null
            }
        }
    }

    private suspend fun connectWandererRotator(device: UsbDevice): Boolean {
        ecaaRotator.close()
        if (!wandererRotator.open(appContext, device)) return false
        rotatorController.useWanderer()
        _activeRotatorDeviceId.value = device.deviceId
        return true
    }

    private suspend fun connectEcaaRotator(device: UsbDevice): Boolean {
        wandererRotator.close()
        if (!ecaaRotator.open(appContext, device)) return false
        rotatorController.useEcaa()
        _activeRotatorDeviceId.value = device.deviceId
        return true
    }

    private fun claimable(deviceId: Int, role: String): Boolean {
        if (deviceId in excludedUsbDeviceIds) {
            _scanError.value = "该 USB 串口已作为赤道仪连接，请先断开赤道仪"
            return false
        }
        val occupied = isOccupied(deviceId)
        if (occupied) {
            _scanError.value = "该 USB 串口已被其他器材占用，断开后再连接$role"
        }
        return !occupied
    }

    private fun requestPermission(
        device: UsbDevice,
        action: String,
        requestCode: Int,
        onGranted: () -> Unit
    ) {
        if (usbManager.hasPermission(device)) {
            onGranted()
            return
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val intent = PendingIntent.getBroadcast(
            appContext,
            requestCode,
            Intent(action).setPackage(appContext.packageName),
            flags
        )
        usbManager.requestPermission(device, intent)
    }
}
