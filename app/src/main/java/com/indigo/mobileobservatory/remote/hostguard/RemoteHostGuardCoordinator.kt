package com.indigo.mobileobservatory.remote.hostguard

import android.content.Context
import android.os.Process
import com.indigo.mobileobservatory.util.FileLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

/**
 * Process-wide singleton coordinating Remote Host keep-alive, Shizuku/Root privileges,
 * 0-nit / physical panel-off blackout, and Root PMIC bypass charging.
 */
class RemoteHostGuardCoordinator private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val undoJournal = SharedPreferencesUndoJournal(prefs)
    private val backend = AndroidHostPrivilegeBackend(appContext)
    private val keepAliveEnhancer = HostKeepAliveEnhancer(appContext.packageName, undoJournal)
    private val bypassController = BypassChargingController(undoJournal)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<HostGuardConfig> = _config.asStateFlow()

    private val _status = MutableStateFlow(HostGuardRuntimeStatus())
    val status: StateFlow<HostGuardRuntimeStatus> = _status.asStateFlow()

    private val shizukuBinderListener = Shizuku.OnBinderReceivedListener { refreshPrivilegeStatus() }
    private val shizukuDeadListener = Shizuku.OnBinderDeadListener { refreshPrivilegeStatus() }
    private val shizukuPermListener =
        Shizuku.OnRequestPermissionResultListener { _, _ -> refreshPrivilegeStatus() }

    init {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(shizukuBinderListener)
            Shizuku.addBinderDeadListener(shizukuDeadListener)
            Shizuku.addRequestPermissionResultListener(shizukuPermListener)
        }
        // Replay any leftover undo entries from a previous abnormal termination, then probe tier.
        scope.launch {
            if (undoJournal.pendingEntries().isNotEmpty()) {
                FileLogger.i("HostGuard", "Replaying leftover undo journal entries on startup")
                runCatching { backend.setPhysicalDisplayPower(true) }
                runCatching { keepAliveEnhancer.revertAllPending(backend) }
            }
            refreshPrivilegeStatusInternal()
        }
    }

    fun updateConfig(transform: (HostGuardConfig) -> HostGuardConfig) {
        val next = transform(_config.value).normalized()
        _config.value = next
        saveConfig(next)
    }

    fun refreshPrivilegeStatus(reprobeRoot: Boolean = false) {
        if (reprobeRoot) backend.invalidateRootCache()
        scope.launch { refreshPrivilegeStatusInternal() }
    }

    fun requestShizukuAuthorization(): Boolean {
        val launched = backend.requestShizukuPermission()
        refreshPrivilegeStatus()
        return launched
    }

    fun setBlackoutCurtainActive(active: Boolean) {
        _status.update { it.copy(blackoutCurtainActive = active) }
        val mode = _config.value.blackoutMode
        if (mode == HostBlackoutMode.HARDWARE_PANEL_OFF) {
            scope.launch {
                val applied = backend.setPhysicalDisplayPower(!active)
                _status.update {
                    it.copy(
                        physicalPanelPoweredOff = active && applied,
                        lastNotice = if (active && !applied) {
                            "物理断电灭屏需要 Shizuku 或 Root 授权，已自动降级为纯黑遮罩伪息屏"
                        } else {
                            it.lastNotice
                        }
                    )
                }
            }
        } else if (!active && _status.value.physicalPanelPoweredOff) {
            scope.launch {
                backend.setPhysicalDisplayPower(true)
                _status.update { it.copy(physicalPanelPoweredOff = false) }
            }
        }
    }

    internal suspend fun onHostSessionStarted(
        wifiLowLatencyLocked: Boolean,
        antiFreezeAudioActive: Boolean
    ) {
        val tier = refreshPrivilegeStatusInternal()
        val cfg = _config.value
        val applied = keepAliveEnhancer.applyForSession(
            config = cfg,
            tier = tier,
            appPid = Process.myPid(),
            runner = backend
        )
        _status.update {
            it.copy(
                wifiLowLatencyLocked = wifiLowLatencyLocked,
                antiFreezeAudioActive = antiFreezeAudioActive,
                privilegedKeepAliveApplied = applied.shellWhitelisted,
                oomProtected = applied.oomProtected,
                usbAutosuspendDisabled = applied.usbAutosuspendDisabled
            )
        }
        if (cfg.blackoutMode != HostBlackoutMode.ALLOW_SYSTEM_SLEEP) {
            setBlackoutCurtainActive(true)
        }
    }

    internal suspend fun onHostPowerSample(
        externalPower: Boolean,
        batteryPercent: Int?,
        wifiLowLatencyLocked: Boolean,
        antiFreezeAudioActive: Boolean
    ) {
        val tier = _status.value.privilegeTier.takeIf { it != HostPrivilegeTier.NONE }
            ?: backend.probePrivilegeTier()
        val eval = bypassController.evaluate(
            config = _config.value,
            tier = tier,
            externalPower = externalPower,
            batteryPercent = batteryPercent,
            runner = backend
        )
        _status.update {
            it.copy(
                privilegeTier = tier,
                shizukuRunning = backend.isShizukuRunning(),
                shizukuPermissionGranted = backend.isShizukuPermissionGranted(),
                wifiLowLatencyLocked = wifiLowLatencyLocked,
                antiFreezeAudioActive = antiFreezeAudioActive,
                bypassPhase = eval.phase,
                activeBypassNode = eval.activeNode,
                batteryCurrentMa = eval.batteryCurrentMa,
                typeCPort = eval.typeCPort,
                lastNotice = eval.notice
            )
        }
    }

    internal suspend fun onHostSessionStopped() {
        if (_status.value.physicalPanelPoweredOff) {
            runCatching { backend.setPhysicalDisplayPower(true) }
        }
        runCatching { bypassController.resetAndRestore(backend) }
        runCatching { keepAliveEnhancer.revertAllPending(backend) }
        _status.update {
            it.copy(
                wifiLowLatencyLocked = false,
                antiFreezeAudioActive = false,
                privilegedKeepAliveApplied = false,
                oomProtected = false,
                usbAutosuspendDisabled = false,
                blackoutCurtainActive = false,
                physicalPanelPoweredOff = false,
                bypassPhase = BypassChargingPhase.DISABLED,
                activeBypassNode = null
            )
        }
    }

    private suspend fun refreshPrivilegeStatusInternal(): HostPrivilegeTier {
        val tier = backend.probePrivilegeTier()
        _status.update {
            it.copy(
                privilegeTier = tier,
                shizukuRunning = backend.isShizukuRunning(),
                shizukuPermissionGranted = backend.isShizukuPermissionGranted()
            )
        }
        return tier
    }

    private fun loadConfig(): HostGuardConfig {
        val modeName = prefs.getString(KEY_BLACKOUT_MODE, HostBlackoutMode.OLED_BLACKOUT.name)
        val mode = HostBlackoutMode.entries.firstOrNull { it.name == modeName }
            ?: HostBlackoutMode.OLED_BLACKOUT
        return HostGuardConfig(
            antiFreezeAudio = prefs.getBoolean(KEY_ANTI_FREEZE_AUDIO, true),
            privilegedKeepAlive = prefs.getBoolean(KEY_PRIVILEGED_KEEPALIVE, true),
            disableMiuiPowerKeeper = prefs.getBoolean(KEY_DISABLE_POWERKEEPER, false),
            blackoutMode = mode,
            bypassChargingEnabled = prefs.getBoolean(KEY_BYPASS_ENABLED, false),
            bypassStartPercent = prefs.getInt(KEY_BYPASS_START, 60),
            bypassResumePercent = prefs.getInt(KEY_BYPASS_RESUME, 45)
        ).normalized()
    }

    private fun saveConfig(cfg: HostGuardConfig) {
        prefs.edit()
            .putBoolean(KEY_ANTI_FREEZE_AUDIO, cfg.antiFreezeAudio)
            .putBoolean(KEY_PRIVILEGED_KEEPALIVE, cfg.privilegedKeepAlive)
            .putBoolean(KEY_DISABLE_POWERKEEPER, cfg.disableMiuiPowerKeeper)
            .putString(KEY_BLACKOUT_MODE, cfg.blackoutMode.name)
            .putBoolean(KEY_BYPASS_ENABLED, cfg.bypassChargingEnabled)
            .putInt(KEY_BYPASS_START, cfg.bypassStartPercent)
            .putInt(KEY_BYPASS_RESUME, cfg.bypassResumePercent)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "remote_host_guard"
        private const val KEY_ANTI_FREEZE_AUDIO = "anti_freeze_audio"
        private const val KEY_PRIVILEGED_KEEPALIVE = "privileged_keepalive"
        private const val KEY_DISABLE_POWERKEEPER = "disable_miui_powerkeeper"
        private const val KEY_BLACKOUT_MODE = "blackout_mode"
        private const val KEY_BYPASS_ENABLED = "bypass_enabled"
        private const val KEY_BYPASS_START = "bypass_start_pct"
        private const val KEY_BYPASS_RESUME = "bypass_resume_pct"

        @Volatile
        private var instance: RemoteHostGuardCoordinator? = null

        fun get(context: Context): RemoteHostGuardCoordinator {
            return instance ?: synchronized(this) {
                instance ?: RemoteHostGuardCoordinator(context).also { instance = it }
            }
        }
    }
}
