package com.indigo.mobileobservatory.simulation

import com.indigo.mobileobservatory.camera.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.*

/** Exposure-timed preview backed by the shared sky. Synthetic pixels carry no science provenance. */
class VirtualCamera(val observatory: VirtualObservatory, private val sky: ByteArray, name: String) :
    Camera,
    CoolingCapable,
    CameraEnvironmentControlCapable,
    CameraUsbBandwidthCapable,
    CameraOffsetCapable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val open = MutableStateFlow(true)
    private val capturing = MutableStateFlow(false)
    override val isOpen = open.asStateFlow()
    override val isCapturing = capturing.asStateFlow()
    override val cameraInfo = CameraInfo(name, "VIRTUAL-$name", VirtualObservatory.WIDTH, VirtualObservatory.HEIGHT, 8,
        "SIMULATION", VirtualObservatory.PIXEL_UM)
    override val recordsLiveViewAsScience = false
    override val supportsHostRoi = false
    @Volatile override var currentExposureUs = 500_000f; private set
    @Volatile override var currentGain = 100f; private set
    override val currentPixelFormat = PixelFormat.MONO8
    override val supportedPixelFormats = listOf(PixelFormat.MONO8)
    override val currentRoi = Roi(0, 0, VirtualObservatory.WIDTH, VirtualObservatory.HEIGHT)
    override val cropInfo = CropInfo(0, 0, VirtualObservatory.WIDTH, VirtualObservatory.HEIGHT)
    override val exposureRange get() = FloatRange(10_000f, 60_000_000f, currentExposureUs)
    override val gainRange get() = FloatRange(0f, 300f, currentGain)
    override val hwExposureMaxUs = 60_000_000f
    override var longExposureEnabled = false

    // Offset capability
    override val offsetSupported = true
    @Volatile override var currentOffset = 10f; private set
    override val offsetRange get() = FloatRange(0f, 100f, currentOffset)
    override fun setOffset(value: Float) {
        require(value.isFinite())
        currentOffset = value.coerceIn(0f, 100f)
    }

    // USB bandwidth capability
    override val usbBandwidthRange: IntRange = 40..100
    @Volatile private var usbBandwidth = 80
    override val currentUsbBandwidth: Int get() = usbBandwidth
    override fun setUsbBandwidth(value: Int): Boolean {
        if (value !in usbBandwidthRange) return false
        usbBandwidth = value
        return true
    }

    // Dew heater and fan capability
    override val heaterSupported = true
    override val heaterMaxLevel = 100
    private val _heaterLevel = MutableStateFlow(0)
    override val heaterLevel: StateFlow<Int> = _heaterLevel.asStateFlow()
    override val fanSupported = true
    override val fanMaxLevel = 100
    private val _fanLevel = MutableStateFlow(50)
    override val fanLevel: StateFlow<Int> = _fanLevel.asStateFlow()
    override fun setHeaterLevel(level: Int) {
        _heaterLevel.value = level.coerceIn(0, heaterMaxLevel)
    }
    override fun setFanLevel(level: Int) {
        _fanLevel.value = level.coerceIn(0, fanMaxLevel)
    }

    // Cooling capability
    private val ambientTempTenths = 200
    private val _coolingInfo = MutableStateFlow<CoolingInfo?>(
        CoolingInfo(hasTec = true, canSetTarget = true, targetMinTenths = -300, targetMaxTenths = 300, tecVoltageMaxTenths = 120)
    )
    override val coolingInfo: StateFlow<CoolingInfo?> = _coolingInfo.asStateFlow()
    private val _coolerOn = MutableStateFlow(false)
    override val coolerOn: StateFlow<Boolean> = _coolerOn.asStateFlow()
    private val _targetTempTenths = MutableStateFlow(-100)
    override val targetTempTenths: StateFlow<Int> = _targetTempTenths.asStateFlow()
    private val _sensorTempTenths = MutableStateFlow(ambientTempTenths)
    override val sensorTempTenths: StateFlow<Int> = _sensorTempTenths.asStateFlow()
    private val _tecVoltageTenths = MutableStateFlow(0)
    override val tecVoltageTenths: StateFlow<Int> = _tecVoltageTenths.asStateFlow()
    private val _coolingPowerPct = MutableStateFlow(0f)
    override val coolingPowerPct: StateFlow<Float> = _coolingPowerPct.asStateFlow()
    private val _tempHistory = MutableStateFlow<List<TempHistoryPoint>>(
        listOf(TempHistoryPoint(System.currentTimeMillis(), ambientTempTenths, 0f))
    )
    override val tempHistory: StateFlow<List<TempHistoryPoint>> = _tempHistory.asStateFlow()
    private val _rampStatus = MutableStateFlow("")
    override val rampStatus: StateFlow<String> = _rampStatus.asStateFlow()
    private var coolingJob: Job? = null

    private val epoch = AtomicLong()
    private val sequence = AtomicLong()
    val framesEmitted get() = sequence.get()
    @Volatile private var planetOrigin: VirtualSkySnapshot? = null
    var showTrackingPlanet: Boolean
        get() = planetOrigin != null
        @Synchronized set(enabled) {
            if (enabled != showTrackingPlanet) planetOrigin = if (enabled) observatory.snapshot() else null
        }
    private var job: Job? = null
    @Volatile private var captureError: String? = null
    override val lastCaptureError get() = captureError
    private val buffers = ArrayBlockingQueue<ByteArray>(3).apply { repeat(3) { offer(ByteArray(sky.size)) } }
    private val leased = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<ByteArray, Boolean>())
    private val blurLock = Any()
    private var blurTemp: FloatArray? = null

    override fun setCoolerOn(on: Boolean) {
        _coolerOn.value = on
        if (on) {
            launchTempRamp(_targetTempTenths.value, durationMs = 1_500L, turnOffAtEnd = false, statusLabel = "Cooling")
        } else {
            launchTempRamp(ambientTempTenths, durationMs = 1_500L, turnOffAtEnd = true, statusLabel = "")
        }
    }

    override fun setTargetTemperature(tenthsDegC: Int) {
        val clamped = tenthsDegC.coerceIn(-300, 300)
        _targetTempTenths.value = clamped
        if (_coolerOn.value) {
            launchTempRamp(clamped, durationMs = 1_500L, turnOffAtEnd = false, statusLabel = "Cooling")
        }
    }

    override fun startCoolDown(targetTenths: Int, durationMinutes: Int) {
        val clamped = targetTenths.coerceIn(-300, 300)
        _targetTempTenths.value = clamped
        _coolerOn.value = true
        val durationMs = if (durationMinutes <= 0) 1_200L else durationMinutes.toLong() * 60_000L
        launchTempRamp(clamped, durationMs = durationMs, turnOffAtEnd = false, statusLabel = "Cooling to ${clamped / 10.0}°C")
    }

    override fun startWarmUp(durationMinutes: Int) {
        val durationMs = if (durationMinutes <= 0) 1_200L else durationMinutes.toLong() * 60_000L
        launchTempRamp(ambientTempTenths, durationMs = durationMs, turnOffAtEnd = true, statusLabel = "Warming up")
    }

    override fun stopRamp() {
        coolingJob?.cancel()
        coolingJob = null
        _rampStatus.value = ""
    }

    private fun launchTempRamp(targetTenths: Int, durationMs: Long, turnOffAtEnd: Boolean, statusLabel: String) {
        coolingJob?.cancel()
        _rampStatus.value = statusLabel
        val startTemp = _sensorTempTenths.value
        val steps = (durationMs / 250L).toInt().coerceIn(4, 240)
        val stepDelayMs = (durationMs / steps).coerceAtLeast(50L)
        coolingJob = scope.launch {
            for (step in 1..steps) {
                if (!isActive) return@launch
                delay(stepDelayMs)
                val current = if (step == steps) targetTenths
                else startTemp + ((targetTenths - startTemp) * step) / steps
                val coolingDelta = (ambientTempTenths - current).coerceAtLeast(0)
                val power = if (turnOffAtEnd && step == steps) 0f
                else (coolingDelta / 350f * 100f).coerceIn(0f, 100f)
                _sensorTempTenths.value = current
                _coolingPowerPct.value = power
                _tecVoltageTenths.value = (power * 1.2f).roundToInt()
                appendTempHistory(current, power)
            }
            if (turnOffAtEnd) {
                _coolerOn.value = false
                _coolingPowerPct.value = 0f
                _tecVoltageTenths.value = 0
            }
            _rampStatus.value = ""
        }
    }

    private fun appendTempHistory(tempTenths: Int, powerPct: Float) {
        val point = TempHistoryPoint(System.currentTimeMillis(), tempTenths, powerPct)
        val updated = (_tempHistory.value + point).takeLast(120)
        _tempHistory.value = updated
    }

    @Synchronized override fun startCapture(callback: FrameCallback) {
        check(open.value)
        stopCapture()
        val run = epoch.incrementAndGet()
        captureError = null
        capturing.value = true
        job = scope.launch {
            try {
                while (isActive) {
                    val exposure = currentExposureUs
                    delay((exposure / 2000).toLong())
                    val snapshot = observatory.snapshot()
                    delay((exposure / 2000).toLong())
                    val data = synchronized(buffers) { buffers.poll()?.also { leased.add(it) } } ?: continue
                    render(snapshot, data)
                    synchronized(this@VirtualCamera) {
                        if (open.value && epoch.get() == run) try {
                            callback.onFrame(FrameData(data, currentRoi.width, currentRoi.height, PixelFormat.MONO8,
                                sequence.incrementAndGet(), System.currentTimeMillis()))
                        } catch (failure: Exception) {
                            recycleBuffer(data); captureError = failure.message; stopCapture()
                        }
                        else recycleBuffer(data)
                    }
                }
            } finally { if (epoch.get() == run) capturing.value = false }
        }
    }
    fun render(snapshot: VirtualSkySnapshot, data: ByteArray = ByteArray(sky.size)): ByteArray {
        val w = currentRoi.width; val h = currentRoi.height
        val brightness = sqrt(currentExposureUs / 500_000.0) * 2.0.pow((currentGain - 100) / 100.0)
        if (!snapshot.coverOpen) {
            val flat = snapshot.flatBrightness.coerceIn(0, 255)
            if (flat <= 0) {
                data.fill(16)
                return data
            }
            val cx = w * 0.5
            val cy = h * 0.5
            val invMaxR2 = 1.0 / (cx * cx + cy * cy)
            val level = (flat / 255.0) * 200.0 * brightness
            for (y in 0 until h) {
                val dy = y - cy
                val dy2 = dy * dy
                val row = y * w
                for (x in 0 until w) {
                    val dx = x - cx
                    val vignetting = 1.0 - 0.12 * ((dx * dx + dy2) * invMaxR2)
                    data[row + x] = (24.0 + level * vignetting).roundToInt().coerceIn(0, 255).toByte()
                }
            }
            return data
        }
        if (!snapshot.starsVisible) { data.fill(20); return data }
        planetOrigin?.let { origin ->
            // Magnified planet field, anchored in the sky. A timed axis movement moves the disk
            // oppositely in the image. Start off-center so a centering correction is visible.
            val rawDx = -(snapshot.x - origin.x) * 1.75
            val rawDy = h * .29 - (snapshot.y - origin.y) * 1.75
            val rad = Math.toRadians(snapshot.rotatorAngleDeg)
            val cosR = cos(rad); val sinR = sin(rad)
            val cx = w * .5 + rawDx * cosR + rawDy * sinR
            val cy = h * .5 - rawDx * sinR + rawDy * cosR
            val radius = 24
            data.fill(15)
            for (y in maxOf(0, floor(cy - radius).toInt())..minOf(h - 1, ceil(cy + radius).toInt())) {
                for (x in maxOf(0, floor(cx - radius).toInt())..minOf(w - 1, ceil(cx + radius).toInt())) {
                    val dx = x - cx
                    val dy = y - cy
                    val r2 = (dx * dx + dy * dy) / (radius * radius)
                    if (r2 < 1) {
                        val bandCoord = dx * sinR + dy * cosR
                        val radiance = 100 + 75 * sqrt(1 - r2) + 12 * cos(bandCoord * .42)
                        data[y * w + x] = (15 + radiance * brightness).roundToInt().coerceIn(0, 255).toByte()
                    }
                }
            }
            if (snapshot.defocusSteps > 0.5) {
                applyDefocusBlur(data, w, h, snapshot.defocusSteps / 30.0)
            }
            return data
        }
        val rotDeg = snapshot.rotatorAngleDeg
        if (abs(rotDeg) < 0.01) {
            val dx = snapshot.x.mod(w.toDouble()); val dy = snapshot.y.mod(h.toDouble())
            val ix = floor(dx).toInt(); val iy = floor(dy).toInt()
            val fx = dx - ix; val fy = dy - iy
            for (y in 0 until h) {
                val sy = (y + iy) % h; val ny = (sy + 1) % h
                for (x in 0 until w) {
                    val sx = (x + ix) % w; val nx = (sx + 1) % w
                    val a = (sky[sy*w+sx].toInt() and 255) * (1-fx) + (sky[sy*w+nx].toInt() and 255) * fx
                    val b = (sky[ny*w+sx].toInt() and 255) * (1-fx) + (sky[ny*w+nx].toInt() and 255) * fx
                    data[y*w+x] = (((a*(1-fy)+b*fy-20)*brightness)+20).roundToInt().coerceIn(0,255).toByte()
                }
            }
        } else {
            val rad = Math.toRadians(rotDeg)
            val cosR = cos(rad); val sinR = sin(rad)
            val cx = w * 0.5; val cy = h * 0.5
            val baseX = snapshot.x; val baseY = snapshot.y
            for (y in 0 until h) {
                val ry = y - cy
                val row = y * w
                for (x in 0 until w) {
                    val rx = x - cx
                    val srcX = (cx + rx * cosR - ry * sinR + baseX).mod(w.toDouble())
                    val srcY = (cy + rx * sinR + ry * cosR + baseY).mod(h.toDouble())
                    val ix = floor(srcX).toInt(); val iy = floor(srcY).toInt()
                    val fx = srcX - ix; val fy = srcY - iy
                    val nx = (ix + 1) % w; val ny = (iy + 1) % h
                    val a = (sky[iy*w+ix].toInt() and 255) * (1-fx) + (sky[iy*w+nx].toInt() and 255) * fx
                    val b = (sky[ny*w+ix].toInt() and 255) * (1-fx) + (sky[ny*w+nx].toInt() and 255) * fx
                    data[row + x] = (((a*(1-fy)+b*fy-20)*brightness)+20).roundToInt().coerceIn(0,255).toByte()
                }
            }
        }
        val defocusSteps = snapshot.defocusSteps
        if (defocusSteps > 0.5) {
            applyDefocusBlur(data, w, h, defocusSteps / 30.0)
        }
        return data
    }

    private fun applyDefocusBlur(data: ByteArray, w: Int, h: Int, sigma: Double) {
        if (sigma < 0.05) return
        val radius = ceil(2.5 * sigma).toInt().coerceIn(1, 24)
        val kernel = FloatArray(radius * 2 + 1)
        val invTwoSigma2 = 1.0 / (2.0 * sigma * sigma)
        var sum = 0.0
        for (k in -radius..radius) {
            val weight = exp(-(k * k) * invTwoSigma2)
            kernel[k + radius] = weight.toFloat()
            sum += weight
        }
        val invSum = (1.0 / sum).toFloat()
        for (i in kernel.indices) kernel[i] *= invSum

        synchronized(blurLock) {
            val temp = blurTemp?.takeIf { it.size == w * h } ?: FloatArray(w * h).also { blurTemp = it }
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    var acc = 0f
                    for (k in -radius..radius) {
                        val sx = (x + k).coerceIn(0, w - 1)
                        acc += (data[row + sx].toInt() and 255) * kernel[k + radius]
                    }
                    temp[row + x] = acc
                }
            }
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    var acc = 0f
                    for (k in -radius..radius) {
                        val sy = (y + k).coerceIn(0, h - 1)
                        acc += temp[sy * w + x] * kernel[k + radius]
                    }
                    data[row + x] = acc.roundToInt().coerceIn(0, 255).toByte()
                }
            }
        }
    }
    @Synchronized override fun stopCapture() { epoch.incrementAndGet(); job?.cancel(); job = null; capturing.value = false }
    @Synchronized override fun close() { stopCapture(); stopRamp(); open.value = false; scope.cancel() }
    override fun setExposureTime(us: Float) { require(us.isFinite()); currentExposureUs = us.coerceIn(exposureRange.min, exposureRange.max) }
    override fun setGain(value: Float) { require(value.isFinite()); currentGain = value.coerceIn(0f,300f) }
    override fun setPixelFormat(format: PixelFormat) { require(format == PixelFormat.MONO8) }
    override fun setRoi(roi: Roi) { require(roi == currentRoi) }
    override fun resetRoi() {}
    override fun recycleBuffer(buf: ByteArray) { synchronized(buffers) { if (leased.remove(buf) && open.value) buffers.offer(buf) } }
}
