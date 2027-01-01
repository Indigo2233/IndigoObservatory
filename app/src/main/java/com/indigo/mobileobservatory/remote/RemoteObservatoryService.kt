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
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import com.indigo.mobileobservatory.MainActivity
import com.indigo.mobileobservatory.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    private var monitorJob: Job? = null
    private var controller: RemoteObservatoryController? = null
    private var serviceSession = 0L
    private var started = false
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
        if (intent?.action != START) {
            if (!started) stopSelf()
            return START_NOT_STICKY
        }
        val session = RemoteObservatoryRegistry.get()
        if (session == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        startHostForeground(notification(session.state.value))
        val generation = session.serviceSession
        if (started && controller === session && serviceSession == generation) return START_NOT_STICKY
        monitorJob?.cancel()
        if (!started) {
            acquirePowerLock()
            startSamsungCompatibilityAudio()
        }
        started = true
        controller = session
        serviceSession = generation
        monitorJob = scope.launch {
            session.onServiceStarted(useHotspot = session.state.value.useHotspot, generation = generation)
            while (isActive && session.serviceSession == generation) {
                val power = readPowerState()
                withContext(Dispatchers.Main.immediate) {
                    if (session.serviceSession != generation || session.state.value.phase != RemoteHostPhase.RUNNING) {
                        return@withContext
                    }
                    renewPowerLockIfNeeded()
                    session.onPowerState(power)
                    val manager = getSystemService(NotificationManager::class.java)
                    if (manager.areNotificationsEnabled()) {
                        manager.notify(NOTIFICATION_ID, notification(session.state.value))
                    }
                }
                delay(POWER_SAMPLE_MS)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        started = false
        monitorJob?.cancel()
        monitorJob = null
        scope.cancel()
        releasePowerLock()
        stopCompatibilityAudio()
        // A fast restart can reuse the ViewModel before the old Service dies.
        controller?.takeIf { it.serviceSession == serviceSession }?.onServiceStopped()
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

    private fun startHostForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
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
     * One UI can freeze a connected-device FGS during screen-off even after the
     * user grants battery-optimization exemption. An active silent media stream
     * is the system's conventional signal that the user authorized continuation.
     */
    private fun startSamsungCompatibilityAudio() {
        if (!Build.MANUFACTURER.equals("samsung", ignoreCase = true) ||
            compatibilityAudioThread != null
        ) return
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
        private const val POWER_SAMPLE_MS = 5_000L
        private const val POWER_LOCK_MS = 10 * 60_000L
        private const val POWER_LOCK_RENEW_BEFORE_MS = 2 * 60_000L

        fun start(context: Context) {
            val intent = Intent(context, RemoteObservatoryService::class.java)
                .setAction(START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RemoteObservatoryService::class.java))
        }
    }
}
