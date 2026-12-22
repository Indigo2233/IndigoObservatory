package com.indigo.mobileobservatory.horizon

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import com.indigo.mobileobservatory.astro.ObserverSite
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Live 6-DOF IMU attitude snapshot produced by [HorizonImuTracker].
 *
 * All relative sweep angles come strictly from [Sensor.TYPE_GAME_ROTATION_VECTOR] (gyro +
 * accelerometer fusion) so metallic balconies, tripod heads, or nearby mounts cannot corrupt
 * the 360-degree sweep. The magnetometer-backed [Sensor.TYPE_ROTATION_VECTOR] is sampled only
 * for an optional initial true-north heading estimate.
 */
data class HorizonImuState(
    val active: Boolean = false,
    val sensorAvailable: Boolean = true,
    val usingGameRotationVector: Boolean = false,
    val rawYawDeg: Double = 0.0,
    val unwrappedYawDeg: Double = 0.0,
    val relativeYawDeg: Double = 0.0,
    val pitchDeg: Double = 0.0,
    val rollDeg: Double = 0.0,
    val compassHeadingDeg: Double? = null,
    val scanOriginHeadingDeg: Double = 0.0,
    val magnetometerAccuracy: Int = SensorManager.SENSOR_STATUS_UNRELIABLE
) {
    /** A registered sensor is not enough. Wait for this session's first valid attitude. */
    val canScan: Boolean get() = active && sensorAvailable && usingGameRotationVector
}

class HorizonImuTracker(context: Context) : SensorEventListener {

    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val _state = MutableStateFlow(HorizonImuState())
    val state: StateFlow<HorizonImuState> = _state.asStateFlow()

    private val displayRotationDeg = AtomicInteger(0)
    private val observerSiteRef = AtomicReference<ObserverSite?>(null)

    private val lock = Any()
    private var handlerThread: HandlerThread? = null
    private var sensorHandler: Handler? = null
    private var primarySensor: Sensor? = null
    private var compassSensor: Sensor? = null
    private var started = false

    private var hasLastRawYaw = false
    private var lastRawYawDeg = 0.0
    private var unwrappedYawDeg = 0.0
    private var scanOriginYawDeg = 0.0
    private var scanOriginHeadingDeg = 0.0
    private var latestCompassHeadingDeg: Double? = null
    private var magnetometerAccuracy = SensorManager.SENSOR_STATUS_UNRELIABLE
    private var lastPrimaryDispatchNs = 0L
    private var lastCompassDispatchNs = 0L

    fun updateDisplayRotation(surfaceRotation: Int) {
        displayRotationDeg.set(surfaceRotationToDegrees(surfaceRotation))
    }

    fun updateObserverSite(site: ObserverSite?) {
        observerSiteRef.set(site)
    }

    fun currentSnapshot(): HorizonImuState = _state.value

    /**
     * Locks the current continuous 6-DOF yaw as `relativeYawDeg = 0` and snapshots the latest
     * true-north heading estimate (if magnetometer is available) as `scanOriginHeadingDeg`.
     */
    fun lockScanOrigin(): Double {
        synchronized(lock) {
            scanOriginYawDeg = unwrappedYawDeg
            scanOriginHeadingDeg = latestCompassHeadingDeg ?: 0.0
            val current = _state.value
            _state.value = current.copy(
                relativeYawDeg = 0.0,
                scanOriginHeadingDeg = scanOriginHeadingDeg
            )
            return scanOriginHeadingDeg
        }
    }

    fun start() {
        synchronized(lock) {
            if (started) return
            val manager = sensorManager
            if (manager == null) {
                _state.value = _state.value.copy(active = false, sensorAvailable = false)
                return
            }

            val gameSensor = manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            val rotSensor = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            if (gameSensor == null) {
                _state.value = _state.value.copy(
                    active = false,
                    sensorAvailable = false,
                    usingGameRotationVector = false
                )
                return
            }

            val thread = HandlerThread("HorizonImuTracker").apply { start() }
            val handler = Handler(thread.looper)
            handlerThread = thread
            sensorHandler = handler
            primarySensor = gameSensor
            compassSensor = rotSensor
            hasLastRawYaw = false
            unwrappedYawDeg = 0.0
            scanOriginYawDeg = 0.0
            scanOriginHeadingDeg = 0.0
            latestCompassHeadingDeg = null
            magnetometerAccuracy = SensorManager.SENSOR_STATUS_UNRELIABLE
            lastPrimaryDispatchNs = 0L
            lastCompassDispatchNs = 0L

            if (!manager.registerListener(this, gameSensor, SensorManager.SENSOR_DELAY_GAME, handler)) {
                primarySensor = null
                compassSensor = null
                handlerThread = null
                sensorHandler = null
                thread.quitSafely()
                _state.value = HorizonImuState(sensorAvailable = false)
                return
            }
            compassSensor?.let { secondary ->
                manager.registerListener(this, secondary, SensorManager.SENSOR_DELAY_UI, handler)
            }
            started = true
            _state.value = HorizonImuState(usingGameRotationVector = true)
        }
    }

    fun stop() {
        val threadToQuit: HandlerThread?
        synchronized(lock) {
            if (!started) return
            started = false
            sensorManager?.unregisterListener(this)
            primarySensor = null
            compassSensor = null
            sensorHandler = null
            threadToQuit = handlerThread
            handlerThread = null
            _state.value = _state.value.copy(active = false)
        }
        threadToQuit?.quitSafely()
    }

    override fun onSensorChanged(event: SensorEvent) {
        val nowNs = event.timestamp
        val values = event.values
        if (values.size < 3) return

        val qx = values[0].toDouble()
        val qy = values[1].toDouble()
        val qz = values[2].toDouble()
        val qw = if (values.size >= 4) {
            values[3].toDouble()
        } else {
            val sq = 1.0 - (qx * qx + qy * qy + qz * qz)
            sqrt(sq.coerceAtLeast(0.0))
        }
        if (!qx.isFinite() || !qy.isFinite() || !qz.isFinite() || !qw.isFinite()) return

        val rotDeg = displayRotationDeg.get()
        val isCompassOnly = synchronized(lock) {
            // quitSafely can still deliver queued events after a rapid pause / resume.
            if (!started || Looper.myLooper() !== sensorHandler?.looper) return
            when (event.sensor) {
                compassSensor -> {
                    if (nowNs - lastCompassDispatchNs < COMPASS_MIN_INTERVAL_NS) return
                    lastCompassDispatchNs = nowNs
                    true
                }
                primarySensor -> {
                    if (nowNs - lastPrimaryDispatchNs < PRIMARY_MIN_INTERVAL_NS) return
                    lastPrimaryDispatchNs = nowNs
                    false
                }
                else -> return
            }
        }

        val attitude = runCatching {
            HorizonDomainBridge.imuAttitude(qx, qy, qz, qw, rotDeg)
        }.getOrNull() ?: return
        if (isCompassOnly) {
            val trueHeading = applyMagneticDeclination(attitude.rawYawDeg, observerSiteRef.get())
            synchronized(lock) {
                if (!started || Looper.myLooper() !== sensorHandler?.looper) return
                latestCompassHeadingDeg = trueHeading
                _state.value = _state.value.copy(compassHeadingDeg = trueHeading)
            }
            return
        }

        synchronized(lock) {
            if (!started || Looper.myLooper() !== sensorHandler?.looper) return
            if (!hasLastRawYaw) {
                hasLastRawYaw = true
                lastRawYawDeg = attitude.rawYawDeg
                unwrappedYawDeg = 0.0
                scanOriginYawDeg = 0.0
            } else {
                val delta = normalizeSignedDeltaDeg(attitude.rawYawDeg - lastRawYawDeg)
                unwrappedYawDeg += delta
                lastRawYawDeg = attitude.rawYawDeg
            }
            val relYaw = unwrappedYawDeg - scanOriginYawDeg
            _state.value = _state.value.copy(
                active = started,
                rawYawDeg = attitude.rawYawDeg,
                unwrappedYawDeg = unwrappedYawDeg,
                relativeYawDeg = relYaw,
                pitchDeg = attitude.pitchDeg,
                rollDeg = attitude.rollDeg,
                compassHeadingDeg = latestCompassHeadingDeg,
                scanOriginHeadingDeg = scanOriginHeadingDeg,
                magnetometerAccuracy = magnetometerAccuracy
            )
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (sensor?.type == Sensor.TYPE_ROTATION_VECTOR) {
            synchronized(lock) {
                if (!started || Looper.myLooper() !== sensorHandler?.looper) return
                magnetometerAccuracy = accuracy
                _state.value = _state.value.copy(magnetometerAccuracy = accuracy)
            }
        }
    }

    private fun applyMagneticDeclination(magneticAzimuthDeg: Double, site: ObserverSite?): Double {
        val declination = if (site != null) {
            runCatching {
                GeomagneticField(
                    site.latitudeDeg.toFloat(),
                    site.longitudeDeg.toFloat(),
                    site.elevationMeters.toFloat(),
                    System.currentTimeMillis()
                ).declination.toDouble()
            }.getOrDefault(0.0)
        } else {
            0.0
        }
        return normalizeAzimuthDeg(magneticAzimuthDeg + declination)
    }

    companion object {
        private const val PRIMARY_MIN_INTERVAL_NS = 16_000_000L // ~60 Hz cap
        private const val COMPASS_MIN_INTERVAL_NS = 200_000_000L // ~5 Hz

        fun surfaceRotationToDegrees(surfaceRotation: Int): Int = when (surfaceRotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }

        private fun normalizeSignedDeltaDeg(delta: Double): Double {
            var value = delta % 360.0
            if (value > 180.0) value -= 360.0
            if (value <= -180.0) value += 360.0
            return value
        }

        private fun normalizeAzimuthDeg(deg: Double): Double {
            val wrapped = deg % 360.0
            return if (wrapped < 0.0) wrapped + 360.0 else wrapped
        }
    }
}
