package com.indigo.mobileobservatory.remote

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import com.indigo.mobileobservatory.MainActivity
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.remote.hostguard.RemoteHostGuardCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal object RemoteObservatoryRegistry {
    @Volatile private var active: RemoteObservatoryController? = null

    fun attach(controller: RemoteObservatoryController) {
        active = controller
    }

    fun detach(controller: RemoteObservatoryController) {
        if (active === controller) active = null
    }

    fun get(): RemoteObservatoryController? = active
}

/** A visible, user-startable host session. Hardware ownership remains in CameraViewModel. */
class RemoteObservatoryService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var powerLock: PowerManager.WakeLock? = null
    private var powerLockExpiresAtMs = 0L
    private var wifiLock: WifiManager.WifiLock? = null
    private var monitorJob: Job? = null
    private var controller: RemoteObservatoryController? = null
    private var started = false
    private var lastUseHotspot = false
    private var compatibilityAudio: AudioTrack? = null
    private var compatibilityAudioThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            controller?.let { it.onServiceStopRequested() }
            stopSelf()
            return START_NOT_STICKY
        }
        // Allow sticky system recreation (intent == null) when the in-process session is still alive.
        if (intent != null && intent.action != START) {
            if (!started) stopSelf()
            return START_NOT_STICKY
        }
        val session = RemoteObservatoryRegistry.get()
        if (session == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent != null) {
            lastUseHotspot = intent.getBooleanExtra(EXTRA_HOTSPOT, false)
        }
        val hostGuard = RemoteHostGuardCoordinator.get(applicationContext)
        val useAntiFreezeAudio = shouldUseAntiFreezeAudio(hostGuard.config.value.antiFreezeAudio)

        startHostForeground(notification(session.state.value), useAntiFreezeAudio)
        if (started && controller === session) return START_STICKY
        started = true
        controller = session
        acquirePowerLock()
        acquireWifiLowLatencyLock()
        if (useAntiFreezeAudio) {
            startAntiFreezeCompatibilityAudio()
        }
        monitorJob = scope.launch {
            hostGuard.onHostSessionStarted(
                wifiLowLatencyLocked = wifiLock?.isHeld == true,
                antiFreezeAudioActive = compatibilityAudioThread != null
            )
            session.onServiceStarted(useHotspot = lastUseHotspot)
            while (isActive) {
                renewPowerLockIfNeeded()
                ensureWifiLowLatencyLockHeld()
                val wantAudio = shouldUseAntiFreezeAudio(hostGuard.config.value.antiFreezeAudio)
                if (wantAudio && compatibilityAudioThread == null) {
                    startAntiFreezeCompatibilityAudio()
                } else if (!wantAudio && compatibilityAudioThread != null) {
                    stopCompatibilityAudio()
                }
                val power = readPowerState()
                hostGuard.onHostPowerSample(
                    externalPower = power.externalPower,
                    batteryPercent = power.batteryPercent,
                    wifiLowLatencyLocked = wifiLock?.isHeld == true,
                    antiFreezeAudioActive = compatibilityAudioThread != null
                )
                withContext(Dispatchers.Main.immediate) {
                    session.onPowerState(power)
                    val manager = getSystemService(NotificationManager::class.java)
                    if (manager.areNotificationsEnabled()) {
                        manager.notify(NOTIFICATION_ID, notification(session.state.value))
                    }
                }
                delay(POWER_SAMPLE_MS)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        started = false
        monitorJob?.cancel()
        monitorJob = null
        scope.cancel()
        releasePowerLock()
        releaseWifiLowLatencyLock()
        stopCompatibilityAudio()
        runCatching {
            val hostGuard = RemoteHostGuardCoordinator.get(applicationContext)
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(2_500L) {
                    hostGuard.onHostSessionStopped()
                }
            }
        }
        controller?.onServiceStopped()
        controller = null
        super.onDestroy()
    }

    private fun acquirePowerLock() {
        val manager = getSystemService(PowerManager::class.java)
        powerLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "IndigoObservatory:remote")
            .also {
                it.setReferenceCounted(false)
                it.acquire(POWER_LOCK_MS)
            }
        powerLockExpiresAtMs = SystemClock.elapsedRealtime() + POWER_LOCK_MS
    }

    private fun renewPowerLockIfNeeded() {
        val remaining = powerLockExpiresAtMs - SystemClock.elapsedRealtime()
        if (powerLock?.isHeld != true || remaining <= POWER_LOCK_RENEW_BEFORE_MS) {
            releasePowerLock()
            acquirePowerLock()
        }
    }

    private fun releasePowerLock() {
        powerLock?.takeIf(PowerManager.WakeLock::isHeld)?.release()
        powerLock = null
        powerLockExpiresAtMs = 0L
    }

    /**
     * Prevents the Wi-Fi radio from entering IEEE 802.11 DTIM power-save sleep during
     * overnight remote hosting (critical when the display blanks or dims).
     */
    private fun acquireWifiLowLatencyLock() {
        runCatching {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wifi.createWifiLock(mode, "IndigoObservatory:remote-wifi").also { lock ->
                lock.setReferenceCounted(false)
                lock.acquire()
            }
        }
    }

    private fun ensureWifiLowLatencyLockHeld() {
        if (wifiLock?.isHeld != true) {
            releaseWifiLowLatencyLock()
            acquireWifiLowLatencyLock()
        }
    }

    private fun releaseWifiLowLatencyLock() {
        runCatching {
            wifiLock?.takeIf(WifiManager.WifiLock::isHeld)?.release()
        }
        wifiLock = null
    }

    private fun readPowerState(): RemotePowerSnapshot {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val power = getSystemService(PowerManager::class.java)
        val activity = getSystemService(ActivityManager::class.java)
        val backgroundRestricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            activity?.isBackgroundRestricted == true
        } else {
            false
        }
        val storageRoot = selectRemoteStorageRoot(
            recordingsDir = getExternalFilesDir("recordings"),
            capturesDir = getExternalFilesDir("captures"),
            internalFilesDir = filesDir
        )
        val storageLow = runCatching {
            val stats = StatFs(storageRoot.absolutePath)
            isRemoteStorageLow(stats.availableBytes, stats.totalBytes)
        }.getOrDefault(false)
        return RemotePowerSnapshot(
            batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else null,
            externalPower = plugged,
            batteryOptimized = !power.isIgnoringBatteryOptimizations(packageName),
            thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) power.currentThermalStatus else 0,
            backgroundRestricted = backgroundRestricted,
            storageLow = storageLow
        )
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL,
            getString(R.string.remote_notification_channel),
            NotificationManager.IMPORTANCE_LOW
        ))
    }

    private fun shouldUseAntiFreezeAudio(userEnabled: Boolean): Boolean =
        userEnabled || Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    private fun startHostForeground(notification: Notification, includeMediaPlayback: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (includeMediaPlayback) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            }
            startForeground(
                NOTIFICATION_ID,
                notification,
                types
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    /**
     * Aggressive OEM freezers (Samsung Freecess, Xiaomi Millet/PowerKeeper, ColorOS Hans,
     * OriginOS PEM) can freeze a connected-device FGS during screen-off even with battery
     * exemption. An active silent 8kHz PCM stream prevents cgroup freeze classification.
     */
    private fun startAntiFreezeCompatibilityAudio() {
        if (compatibilityAudioThread != null) return
        runCatching {
            val sampleRate = 8_000
            val minimum = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            check(minimum > 0)
            val bufferBytes = maxOf(minimum, 8_192)
            val output = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build())
                .setAudioFormat(AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(bufferBytes)
                .build()
            output.setVolume(0f)
            output.play()
            compatibilityAudio = output
            val silence = ByteArray(bufferBytes)
            compatibilityAudioThread = Thread({
                try {
                    while (!Thread.currentThread().isInterrupted) {
                        if (output.write(silence, 0, silence.size, AudioTrack.WRITE_BLOCKING) < 0) break
                    }
                } catch (_: IllegalStateException) {
                    // The service teardown owns the track.
                }
            }, "remote-compatibility-audio").apply {
                isDaemon = true
                start()
            }
        }.onFailure {
            stopCompatibilityAudio()
        }
    }

    private fun stopCompatibilityAudio() {
        compatibilityAudioThread?.interrupt()
        compatibilityAudioThread = null
        compatibilityAudio?.let { track ->
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.release() }
        }
        compatibilityAudio = null
    }

    private fun notification(state: RemoteObservatoryState): Notification {
        val open = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val stop = Intent(this, RemoteObservatoryService::class.java).setAction(STOP)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val status = when {
            state.thermalStatus >= 3 -> getString(R.string.remote_notification_thermal, state.clientCount)
            state.clientCount == 0 -> getString(R.string.remote_notification_waiting)
            else -> getString(R.string.remote_notification_clients, state.clientCount)
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(getString(R.string.remote_notification_title))
            .setContentText(status)
            .setContentIntent(PendingIntent.getActivity(this, 0, open, flags))
            .addAction(Notification.Action.Builder(
                null,
                getString(R.string.remote_stop),
                PendingIntent.getService(this, 1, stop, flags)
            ).build())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "remote_observatory"
        private const val NOTIFICATION_ID = 3402
        private const val START = "com.indigo.mobileobservatory.remote.START"
        private const val STOP = "com.indigo.mobileobservatory.remote.STOP"
        private const val EXTRA_HOTSPOT = "remote_hotspot"
        private const val POWER_SAMPLE_MS = 5_000L
        private const val POWER_LOCK_MS = 10 * 60_000L
        private const val POWER_LOCK_RENEW_BEFORE_MS = 2 * 60_000L

        fun start(context: Context, useHotspot: Boolean) {
            val intent = Intent(context, RemoteObservatoryService::class.java)
                .setAction(START)
                .putExtra(EXTRA_HOTSPOT, useHotspot)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, RemoteObservatoryService::class.java).setAction(STOP))
        }
    }
}
