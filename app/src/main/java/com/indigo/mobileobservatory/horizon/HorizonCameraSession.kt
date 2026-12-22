package com.indigo.mobileobservatory.horizon

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.core.content.ContextCompat
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.camera.PhoneCameraCapability
import com.indigo.mobileobservatory.camera.PhoneLensRole
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.roundToInt
import kotlin.math.tan

internal data class HorizonStreamSize(val width: Int, val height: Int) {
    val longSide get() = maxOf(width, height)
    val shortSide get() = minOf(width, height)
}

internal data class HorizonStreamPair(val analysis: HorizonStreamSize, val preview: HorizonStreamSize)

/** Camera2 output negotiation. Only same-aspect streams can share one normalized viewport crop. */
internal fun selectHorizonStreams(
    analysisSizes: List<HorizonStreamSize>,
    previewSizes: List<HorizonStreamSize>
): HorizonStreamPair? = analysisSizes.asSequence()
    .filter { it.width >= 160 && it.height >= 120 }
    .flatMap { analysis ->
        previewSizes.asSequence()
            .filter { preview ->
                preview.width > 0 && preview.height > 0 &&
                    preview.width.toLong() * analysis.height == preview.height.toLong() * analysis.width
            }
            .map { preview -> HorizonStreamPair(analysis, preview) }
    }
    .minWithOrNull(
        compareBy<HorizonStreamPair> { it.preview.longSide !in 640..1920 }
            .thenBy { it.analysis.shortSide !in 180..480 || it.analysis.longSide !in 240..640 }
            .thenBy { abs(it.analysis.longSide - 320) }
            .thenBy { abs(it.preview.longSide - 1280) }
    )

internal data class HorizonTextureAttachmentDecision(
    val viewChanged: Boolean,
    val lensChanged: Boolean,
    val requestOpen: Boolean
)

/**
 * A recomposition may call attach many times with the same TextureView. Only a new view
 * instance needs a fresh Camera2 binding; an already-active camera must keep its session.
 */
internal class HorizonTextureAttachmentState {
    private var boundView: Any? = null
    private var boundLensKey: String? = null

    fun attach(
        view: Any,
        lensKey: String?,
        started: Boolean,
        surfaceAvailable: Boolean
    ): HorizonTextureAttachmentDecision {
        val viewChanged = boundView !== view
        val lensChanged = boundView != null && boundLensKey != lensKey
        boundView = view
        boundLensKey = lensKey
        if (!viewChanged) {
            return HorizonTextureAttachmentDecision(
                viewChanged = false,
                lensChanged = lensChanged,
                requestOpen = false
            )
        }
        return HorizonTextureAttachmentDecision(
            viewChanged = true,
            lensChanged = lensChanged,
            requestOpen = started && surfaceAvailable
        )
    }
}

/**
 * Display-oriented, viewport-cropped low-resolution frame passed to Rust Viterbi ridge detection.
 */
data class HorizonAnalysisFrame(
    val luma: ByteArray,
    val blueChroma: ByteArray?,
    val width: Int,
    val height: Int,
    val hfovDeg: Double,
    val vfovDeg: Double,
    val timestampMs: Long
)

/**
 * Camera2 live preview + throttled YUV_420_888 analysis session for the AR Horizon Scanner.
 *
 * Supports switching between rear Ultra-Wide and Main lenses via [PhoneCameraCapability] and
 * ensures the extracted `(luma, blueChroma)` grid and `(hfovDeg, vfovDeg)` match the exact
 * center-cropped viewport displayed on the [TextureView].
 */
class HorizonCameraSession(
    context: Context,
    private val onFrame: (HorizonAnalysisFrame) -> Unit,
    private val onError: (String) -> Unit = {},
    private val onActiveLensChanged: (PhoneCameraCapability) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    private val lock = Any()
    private val processingFrame = AtomicBoolean(false)
    private val displayRotation = AtomicInteger(Surface.ROTATION_0)
    private val textureAttachment = HorizonTextureAttachmentState()

    private var availableLenses: List<PhoneCameraCapability> = emptyList()
    private var selectedLens: PhoneCameraCapability? = null

    private var textureView: TextureView? = null
    private var viewWidth = 0
    private var viewHeight = 0

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSurface: Surface? = null

    private var activePreviewSize: Size = Size(1280, 960)
    private var activeAnalysisSize: Size = Size(320, 240)
    private var activeClockwiseRotationDeg = 90
    private var cropLeft = 0.0
    private var cropTop = 0.0
    private var cropRight = 1.0
    private var cropBottom = 1.0
    private var visibleHfovDeg = 60.0
    private var visibleVfovDeg = 76.0

    private var started = false
    private var openGeneration = 0
    private var lastFrameDispatchMs = 0L

    private val surfaceListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
            synchronized(lock) {
                viewWidth = width
                viewHeight = height
            }
            if (started) {
                openSelectedLensAsync()
            }
        }

        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
            synchronized(lock) {
                viewWidth = width
                viewHeight = height
            }
            updateGeometryAndTransform()
        }

        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
            closeCameraOnly()
            return true
        }

        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
    }

    fun enumerateLenses(): List<PhoneCameraCapability> {
        val all = runCatching { PhoneCameraCapability.enumerateBackCameras(appContext) }
            .getOrDefault(emptyList())
        val preferred = all.filter {
            it.lensRole == PhoneLensRole.ULTRA_WIDE || it.lensRole == PhoneLensRole.MAIN
        }.ifEmpty { all }
        val sorted = preferred.sortedBy {
            when (it.lensRole) {
                PhoneLensRole.ULTRA_WIDE -> 0
                PhoneLensRole.MAIN -> 1
                else -> 2
            }
        }
        synchronized(lock) {
            availableLenses = sorted
            if (selectedLens == null || sorted.none { it.cameraId == selectedLens?.cameraId }) {
                selectedLens = sorted.firstOrNull { it.lensRole == PhoneLensRole.ULTRA_WIDE }
                    ?: sorted.firstOrNull { it.lensRole == PhoneLensRole.MAIN }
                    ?: sorted.firstOrNull()
            }
        }
        return sorted
    }

    fun currentLens(): PhoneCameraCapability? = synchronized(lock) { selectedLens }


    fun currentFovDegrees(): Pair<Double, Double> = synchronized(lock) {
        visibleHfovDeg to visibleVfovDeg
    }

    fun attachTextureView(view: TextureView, surfaceRotation: Int) {
        val surfaceAvailable = view.isAvailable
        val decision = synchronized(lock) {
            if (surfaceAvailable) {
                viewWidth = view.width
                viewHeight = view.height
            }
            val decision = textureAttachment.attach(
                view = view,
                lensKey = selectedLens?.cameraId,
                started = started,
                surfaceAvailable = surfaceAvailable
            )
            if (decision.viewChanged) {
                textureView?.surfaceTextureListener = null
                textureView = view
                view.surfaceTextureListener = surfaceListener
            }
            decision
        }
        updateDisplayRotation(surfaceRotation)
        if (decision.requestOpen) {
            openSelectedLensAsync()
        }
    }

    fun updateDisplayRotation(surfaceRotation: Int) {
        if (displayRotation.getAndSet(surfaceRotation) != surfaceRotation) {
            updateGeometryAndTransform()
        }
    }

    fun selectLens(lens: PhoneCameraCapability) {
        val shouldReopen = synchronized(lock) {
            if (selectedLens?.cameraId == lens.cameraId && cameraDevice != null) {
                return
            }
            selectedLens = lens
            started && textureView?.isAvailable == true
        }
        if (shouldReopen) {
            openSelectedLensAsync()
        }
    }

    fun start() {
        synchronized(lock) {
            if (started) return
            started = true
            if (availableLenses.isEmpty()) {
                enumerateLenses()
            }
            val thread = HandlerThread("HorizonCameraSession").apply { start() }
            cameraThread = thread
            cameraHandler = Handler(thread.looper)
        }
        if (textureView?.isAvailable == true) {
            openSelectedLensAsync()
        }
    }

    fun stop() {
        val threadToQuit: HandlerThread?
        synchronized(lock) {
            started = false
            openGeneration++
            threadToQuit = cameraThread
            cameraThread = null
            cameraHandler = null
        }
        closeCameraOnly()
        threadToQuit?.quitSafely()
    }

    /** Captures the live viewport bitmap (must be called on the UI thread). */
    fun captureViewportBitmap(maxWidth: Int = 320): Bitmap? {
        val view = synchronized(lock) { textureView } ?: return null
        if (!view.isAvailable || view.width <= 0 || view.height <= 0) return null
        val targetW = maxWidth.coerceIn(120, view.width)
        val targetH = (targetW.toFloat() * view.height / view.width)
            .roundToInt()
            .coerceIn(120, view.height)
        return runCatching { view.getBitmap(targetW, targetH) }.getOrNull()
    }

    private fun openSelectedLensAsync() {
        val handler = synchronized(lock) { cameraHandler } ?: return
        val generation = synchronized(lock) { ++openGeneration }
        handler.post {
            openSelectedLensLockedOnHandler(generation, allowFallbackToMain = true)
        }
    }

    @SuppressLint("MissingPermission")
    private fun openSelectedLensLockedOnHandler(generation: Int, allowFallbackToMain: Boolean) {
        if (!isGenerationActive(generation)) return
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            onError("Camera permission not granted")
            return
        }

        closeCameraResourcesOnHandler()

        val lens = synchronized(lock) {
            selectedLens ?: availableLenses.firstOrNull()
        } ?: run {
            onError("No rear camera available")
            return
        }

        val handler = synchronized(lock) { cameraHandler } ?: return
        val streams = chooseStreams(lens)
        if (!isGenerationActive(generation)) return
        if (streams == null) {
            if (allowFallbackToMain && trySwitchToFallbackMainLens(lens)) {
                openSelectedLensLockedOnHandler(generation, allowFallbackToMain = false)
            } else {
                onError(appContext.getString(R.string.horizon_camera_no_matching_streams))
            }
            return
        }
        val analysisSize = Size(streams.analysis.width, streams.analysis.height)
        val previewSize = Size(streams.preview.width, streams.preview.height)
        synchronized(lock) {
            activeAnalysisSize = analysisSize
            activePreviewSize = previewSize
        }
        updateGeometryAndTransform()

        val reader = ImageReader.newInstance(
            analysisSize.width,
            analysisSize.height,
            ImageFormat.YUV_420_888,
            3
        )
        reader.setOnImageAvailableListener({ r ->
            val image = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                if (isGenerationActive(generation)) handleAnalysisImage(image, generation)
            } finally {
                image.close()
            }
        }, handler)

        synchronized(lock) {
            imageReader = reader
        }

        try {
            cameraManager.openCamera(
                lens.openableCameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        if (!isGenerationActive(generation)) {
                            device.close()
                            return
                        }
                        synchronized(lock) {
                            cameraDevice = device
                        }
                        createPreviewAndAnalysisSession(device, lens, reader, generation, allowFallbackToMain)
                    }

                    override fun onDisconnected(device: CameraDevice) {
                        device.close()
                        synchronized(lock) {
                            if (cameraDevice === device) cameraDevice = null
                        }
                    }

                    override fun onError(device: CameraDevice, error: Int) {
                        device.close()
                        if (!isGenerationActive(generation)) return
                        synchronized(lock) {
                            if (cameraDevice === device) cameraDevice = null
                        }
                        Log.w(TAG, "Camera open error=$error for ${lens.displayLabel}")
                        if (allowFallbackToMain && trySwitchToFallbackMainLens(lens)) {
                            openSelectedLensLockedOnHandler(generation, allowFallbackToMain = false)
                        } else {
                            onError("Camera open failed ($error)")
                        }
                    }
                },
                handler
            )
        } catch (e: CameraAccessException) {
            Log.w(TAG, "CameraAccessException opening ${lens.displayLabel}", e)
            onError(e.message ?: "Camera access error")
        } catch (e: SecurityException) {
            onError("Camera permission required")
        } catch (e: IllegalArgumentException) {
            if (allowFallbackToMain && trySwitchToFallbackMainLens(lens)) {
                openSelectedLensLockedOnHandler(generation, allowFallbackToMain = false)
            } else {
                onError(e.message ?: "Invalid camera configuration")
            }
        }
    }

    private fun createPreviewAndAnalysisSession(
        device: CameraDevice,
        lens: PhoneCameraCapability,
        reader: ImageReader,
        generation: Int,
        allowFallbackToMain: Boolean
    ) {
        val view = synchronized(lock) { textureView }
        val surfaceTexture = view?.surfaceTexture
        val handler = synchronized(lock) { cameraHandler }
        if (surfaceTexture == null || handler == null || !isGenerationActive(generation)) {
            return
        }

        val previewSize = synchronized(lock) { activePreviewSize }
        surfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
        val preview = Surface(surfaceTexture)
        synchronized(lock) {
            previewSurface?.release()
            previewSurface = preview
        }

        val sessionCallback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (!isGenerationActive(generation)) {
                    session.close()
                    return
                }
                synchronized(lock) {
                    captureSession = session
                }
                try {
                    val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(preview)
                        addTarget(reader.surface)
                        set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                        set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    }
                    session.setRepeatingRequest(builder.build(), null, handler)
                    onActiveLensChanged(lens)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to start repeating preview request", e)
                    onError(e.message ?: "Preview request failed")
                }
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                if (!isGenerationActive(generation)) return
                Log.w(TAG, "CaptureSession configure failed for ${lens.displayLabel}")
                if (allowFallbackToMain && trySwitchToFallbackMainLens(lens)) {
                    openSelectedLensLockedOnHandler(generation, allowFallbackToMain = false)
                } else {
                    onError("Camera session configuration failed")
                }
            }
        }

        try {
            val targets = listOf(preview, reader.surface)
            if (lens.isPhysicalSubCamera && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val outputs = targets.map { surface ->
                    OutputConfiguration(surface).apply {
                        setPhysicalCameraId(lens.cameraId)
                    }
                }
                device.createCaptureSession(
                    SessionConfiguration(
                        SessionConfiguration.SESSION_REGULAR,
                        outputs,
                        HandlerExecutor(handler),
                        sessionCallback
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                device.createCaptureSession(targets, sessionCallback, handler)
            }
        } catch (e: Exception) {
            Log.w(TAG, "createCaptureSession failed for ${lens.displayLabel}", e)
            if (allowFallbackToMain && trySwitchToFallbackMainLens(lens)) {
                openSelectedLensLockedOnHandler(generation, allowFallbackToMain = false)
            } else {
                onError(e.message ?: "Camera session failed")
            }
        }
    }

    private fun trySwitchToFallbackMainLens(failedLens: PhoneCameraCapability): Boolean {
        synchronized(lock) {
            val fallback = availableLenses.firstOrNull {
                !it.isPhysicalSubCamera && it.cameraId != failedLens.cameraId && it.lensRole == PhoneLensRole.MAIN
            } ?: availableLenses.firstOrNull {
                !it.isPhysicalSubCamera && it.cameraId != failedLens.cameraId
            } ?: return false
            selectedLens = fallback
            return true
        }
    }

    private fun handleAnalysisImage(image: Image, generation: Int) {
        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs - lastFrameDispatchMs < MIN_ANALYSIS_INTERVAL_MS) return
        if (!processingFrame.compareAndSet(false, true)) return
        lastFrameDispatchMs = nowMs

        try {
            val frame = extractCroppedDisplayFrame(image, nowMs)
            if (frame != null && isGenerationActive(generation)) {
                onFrame(frame)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Horizon frame analysis error", t)
        } finally {
            processingFrame.set(false)
        }
    }

    private fun extractCroppedDisplayFrame(image: Image, timestampMs: Long): HorizonAnalysisFrame? {
        val srcW = image.width
        val srcH = image.height
        if (srcW < 8 || srcH < 8 || image.planes.isEmpty()) return null

        val rotDeg: Int
        val cLeft: Double
        val cTop: Double
        val cRight: Double
        val cBottom: Double
        val hfov: Double
        val vfov: Double
        val vW: Int
        val vH: Int
        synchronized(lock) {
            rotDeg = activeClockwiseRotationDeg
            cLeft = cropLeft
            cTop = cropTop
            cRight = cropRight
            cBottom = cropBottom
            hfov = visibleHfovDeg
            vfov = visibleVfovDeg
            vW = viewWidth
            vH = viewHeight
        }

        val viewAspect = if (vW > 0 && vH > 0) vW.toDouble() / vH.toDouble() else {
            val swapped = rotDeg == 90 || rotDeg == 270
            if (swapped) srcH.toDouble() / srcW.toDouble() else srcW.toDouble() / srcH.toDouble()
        }

        val outW: Int
        val outH: Int
        if (viewAspect >= 1.0) {
            outW = TARGET_MAX_W
            outH = (TARGET_MAX_W / viewAspect).roundToInt().coerceIn(32, TARGET_MAX_H)
        } else {
            outH = TARGET_MAX_H
            outW = (TARGET_MAX_H * viewAspect).roundToInt().coerceIn(32, TARGET_MAX_W)
        }

        val yPlane = image.planes[0]
        val yBuf = yPlane.buffer
        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val yLimit = yBuf.limit()

        val uPlane = image.planes.getOrNull(1)
        val uBuf = uPlane?.buffer
        val uRowStride = uPlane?.rowStride ?: 0
        val uPixelStride = uPlane?.pixelStride ?: 1
        val uLimit = uBuf?.limit() ?: 0
        val chromaW = (srcW / 2).coerceAtLeast(1)
        val chromaH = (srcH / 2).coerceAtLeast(1)

        val pixelCount = outW * outH
        val luma = ByteArray(pixelCount)
        val blueChroma = if (uBuf != null && uLimit > 0) ByteArray(pixelCount) else null

        val cropSpanX = (cRight - cLeft).coerceAtLeast(1e-4)
        val cropSpanY = (cBottom - cTop).coerceAtLeast(1e-4)

        var dstIdx = 0
        for (dy in 0 until outH) {
            val vDisp = cTop + ((dy + 0.5) / outH) * cropSpanY
            for (dx in 0 until outW) {
                val uDisp = cLeft + ((dx + 0.5) / outW) * cropSpanX
                val uSrc: Double
                val vSrc: Double
                when (rotDeg) {
                    90 -> {
                        uSrc = vDisp
                        vSrc = 1.0 - uDisp
                    }
                    180 -> {
                        uSrc = 1.0 - uDisp
                        vSrc = 1.0 - vDisp
                    }
                    270 -> {
                        uSrc = 1.0 - vDisp
                        vSrc = uDisp
                    }
                    else -> {
                        uSrc = uDisp
                        vSrc = vDisp
                    }
                }
                val sx = (uSrc * srcW).toInt().coerceIn(0, srcW - 1)
                val sy = (vSrc * srcH).toInt().coerceIn(0, srcH - 1)
                val yIndex = sy * yRowStride + sx * yPixelStride
                luma[dstIdx] = if (yIndex in 0 until yLimit) yBuf.get(yIndex) else 0

                if (blueChroma != null && uBuf != null) {
                    val ux = (sx / 2).coerceIn(0, chromaW - 1)
                    val uy = (sy / 2).coerceIn(0, chromaH - 1)
                    val uIndex = uy * uRowStride + ux * uPixelStride
                    blueChroma[dstIdx] = if (uIndex in 0 until uLimit) uBuf.get(uIndex) else 128.toByte()
                }
                dstIdx++
            }
        }

        return HorizonAnalysisFrame(
            luma = luma,
            blueChroma = blueChroma,
            width = outW,
            height = outH,
            hfovDeg = hfov,
            vfovDeg = vfov,
            timestampMs = timestampMs
        )
    }

    private fun updateGeometryAndTransform() {
        val view: TextureView?
        val lens: PhoneCameraCapability?
        val previewSize: Size
        val analysisSize: Size
        val vW: Int
        val vH: Int
        synchronized(lock) {
            view = textureView
            lens = selectedLens
            previewSize = activePreviewSize
            analysisSize = activeAnalysisSize
            vW = viewWidth
            vH = viewHeight
        }
        if (vW <= 0 || vH <= 0) return

        val surfaceRot = displayRotation.get()
        val dispRotDeg = HorizonImuTracker.surfaceRotationToDegrees(surfaceRot)
        val sensorOrientation = lens?.sensorOrientation ?: 90
        val clockwiseRotDeg = (sensorOrientation - dispRotDeg + 360) % 360
        val swapped = clockwiseRotDeg == 90 || clockwiseRotDeg == 270

        val bufDispW = (if (swapped) previewSize.height else previewSize.width).toDouble().coerceAtLeast(1.0)
        val bufDispH = (if (swapped) previewSize.width else previewSize.height).toDouble().coerceAtLeast(1.0)
        val bufAspect = bufDispW / bufDispH
        val viewAspect = vW.toDouble() / vH.toDouble()

        val visFracX: Double
        val visFracY: Double
        val cLeft: Double
        val cTop: Double
        val cRight: Double
        val cBottom: Double
        if (bufAspect > viewAspect) {
            visFracX = (viewAspect / bufAspect).coerceIn(0.1, 1.0)
            visFracY = 1.0
            cLeft = (1.0 - visFracX) * 0.5
            cRight = 1.0 - cLeft
            cTop = 0.0
            cBottom = 1.0
        } else {
            visFracX = 1.0
            visFracY = (bufAspect / viewAspect).coerceIn(0.1, 1.0)
            cLeft = 0.0
            cRight = 1.0
            cTop = (1.0 - visFracY) * 0.5
            cBottom = 1.0 - cTop
        }

        val (rawSensorFovW, rawSensorFovH) = lens?.estimatedFovDegrees(
            analysisSize.width,
            analysisSize.height
        ) ?: when (lens?.lensRole) {
            PhoneLensRole.ULTRA_WIDE -> 94.0 to 74.0
            PhoneLensRole.MAIN -> 66.0 to 52.0
            else -> 62.0 to 48.0
        }
        val uncroppedDispHfov = if (swapped) rawSensorFovH else rawSensorFovW
        val uncroppedDispVfov = if (swapped) rawSensorFovW else rawSensorFovH
        val visHfov = croppedFovDeg(uncroppedDispHfov, visFracX).coerceIn(12.0, 155.0)
        val visVfov = croppedFovDeg(uncroppedDispVfov, visFracY).coerceIn(12.0, 155.0)

        synchronized(lock) {
            activeClockwiseRotationDeg = clockwiseRotDeg
            cropLeft = cLeft
            cropTop = cTop
            cropRight = cRight
            cropBottom = cBottom
            visibleHfovDeg = visHfov
            visibleVfovDeg = visVfov
        }

        val targetView = view ?: return
        val matrix = buildPreviewTransformMatrix(
            viewWidth = vW,
            viewHeight = vH,
            previewSize = previewSize,
            sensorOrientation = sensorOrientation,
            surfaceRotation = surfaceRot
        )
        targetView.post {
            targetView.setTransform(matrix)
        }
    }

    private fun buildPreviewTransformMatrix(
        viewWidth: Int,
        viewHeight: Int,
        previewSize: Size,
        sensorOrientation: Int,
        surfaceRotation: Int
    ): Matrix {
        val matrix = Matrix()
        val viewRect = RectF(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
        val centerX = viewRect.centerX()
        val centerY = viewRect.centerY()
        val naturalSwapped = sensorOrientation % 180 != 0
        val natW = (if (naturalSwapped) previewSize.height else previewSize.width).toFloat()
        val natH = (if (naturalSwapped) previewSize.width else previewSize.height).toFloat()

        if (surfaceRotation == Surface.ROTATION_90 || surfaceRotation == Surface.ROTATION_270) {
            val bufferRect = RectF(0f, 0f, natW, natH)
            bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
            matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
            val scale = maxOf(
                viewHeight.toFloat() / natW,
                viewWidth.toFloat() / natH
            )
            matrix.postScale(scale, scale, centerX, centerY)
            val rotateDeg = if (surfaceRotation == Surface.ROTATION_90) -90f else 90f
            matrix.postRotate(rotateDeg, centerX, centerY)
        } else {
            val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()
            val bufAspect = natW / natH
            val scaleX: Float
            val scaleY: Float
            if (bufAspect > viewAspect) {
                scaleX = bufAspect / viewAspect
                scaleY = 1f
            } else {
                scaleX = 1f
                scaleY = viewAspect / bufAspect
            }
            matrix.setScale(scaleX, scaleY, centerX, centerY)
            if (surfaceRotation == Surface.ROTATION_180) {
                matrix.postRotate(180f, centerX, centerY)
            }
        }
        return matrix
    }

    private fun chooseStreams(lens: PhoneCameraCapability): HorizonStreamPair? {
        val previewSizes = runCatching {
            val chars = cameraManager.getCameraCharacteristics(lens.cameraId)
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            map?.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
        }.getOrDefault(emptyList())
        return selectHorizonStreams(
            analysisSizes = lens.yuvOutputSizes.map { HorizonStreamSize(it.width, it.height) },
            previewSizes = previewSizes.map { HorizonStreamSize(it.width, it.height) }
        )
    }

    private fun closeCameraOnly() {
        val handler = synchronized(lock) { cameraHandler }
        if (handler != null && handler.looper.thread !== Thread.currentThread()) {
            handler.post { closeCameraResourcesOnHandler() }
        } else {
            closeCameraResourcesOnHandler()
        }
    }

    private fun closeCameraResourcesOnHandler() {
        val session: CameraCaptureSession?
        val device: CameraDevice?
        val reader: ImageReader?
        val preview: Surface?
        synchronized(lock) {
            session = captureSession
            captureSession = null
            device = cameraDevice
            cameraDevice = null
            reader = imageReader
            imageReader = null
            preview = previewSurface
            previewSurface = null
        }
        runCatching { session?.stopRepeating() }
        runCatching { session?.close() }
        runCatching { device?.close() }
        runCatching { reader?.close() }
        runCatching { preview?.release() }
    }

    private fun isGenerationActive(generation: Int): Boolean = synchronized(lock) {
        started && openGeneration == generation
    }

    private class HandlerExecutor(private val handler: Handler) : Executor {
        override fun execute(command: Runnable) {
            handler.post(command)
        }
    }

    companion object {
        private const val TAG = "HorizonCameraSession"
        private const val MIN_ANALYSIS_INTERVAL_MS = 90L // ~11 Hz analysis rate
        private const val TARGET_MAX_W = 160
        private const val TARGET_MAX_H = 120

        private fun croppedFovDeg(fullFovDeg: Double, visibleFraction: Double): Double {
            val clamped = fullFovDeg.coerceIn(5.0, 165.0)
            val halfTan = tan(Math.toRadians(clamped * 0.5)) * visibleFraction.coerceIn(0.05, 1.0)
            return Math.toDegrees(2.0 * atan(halfTan))
        }
    }
}
