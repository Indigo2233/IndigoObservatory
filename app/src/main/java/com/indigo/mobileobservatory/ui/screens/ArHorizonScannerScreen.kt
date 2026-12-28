package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton
import androidx.compose.foundation.layout.PaddingValues

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.camera.PhoneCameraCapability
import com.indigo.mobileobservatory.camera.PhoneLensRole
import com.indigo.mobileobservatory.horizon.HorizonCameraSession
import com.indigo.mobileobservatory.horizon.HorizonDomainBridge
import com.indigo.mobileobservatory.horizon.HorizonImuState
import com.indigo.mobileobservatory.horizon.HorizonImuTracker
import com.indigo.mobileobservatory.horizon.HorizonPoint
import com.indigo.mobileobservatory.horizon.HorizonProfile
import com.indigo.mobileobservatory.horizon.HorizonProfileRepository
import com.indigo.mobileobservatory.horizon.HorizonRidgeFrame
import com.indigo.mobileobservatory.horizon.HorizonScanFinalizeResult
import com.indigo.mobileobservatory.horizon.HorizonScanSample
import com.indigo.mobileobservatory.horizon.HorizonSource
import com.indigo.mobileobservatory.horizon.HorizonSummary
import com.indigo.mobileobservatory.horizon.LoopClosureMatch
import com.indigo.mobileobservatory.permissions.CameraPermissionPolicy
import com.indigo.mobileobservatory.pointing.PhoneSiteProvider
import com.indigo.mobileobservatory.ui.components.RegisterSettingsExitGuard
import com.indigo.mobileobservatory.ui.components.ObservatoryTopAppBar
import com.indigo.mobileobservatory.ui.components.ReportObservatoryImmersion
import com.indigo.mobileobservatory.ui.components.SettingsExitState
import com.indigo.mobileobservatory.ui.theme.horizonScanColors
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class ArScannerPhase {
    READY,
    SCANNING,
    FINALIZING,
    REVIEW
}

/**
 * Main-thread transitions. A camera worker captures [frames] once before running Rust and
 * checks its identity before publishing. An in-flight frame can only write to its own sweep.
 */
internal class HorizonScanSession {
    class Frames(val sweep: HorizonScanAccumulator? = null)

    @Volatile
    var frames: Frames? = null
        private set
    var phase by mutableStateOf(ArScannerPhase.READY)
        private set

    fun resume() {
        if (phase == ArScannerPhase.READY && frames == null) frames = Frames()
    }

    fun start(imu: HorizonImuState, cameraReady: Boolean, lockOrigin: () -> Double): HorizonScanAccumulator? {
        if (phase != ArScannerPhase.READY || frames == null || !cameraReady || !imu.canScan) return null
        val sweep = HorizonScanAccumulator(lockOrigin())
        frames = Frames(sweep)
        phase = ArScannerPhase.SCANNING
        return sweep
    }

    /** Interrupt only a live sweep. A completed snapshot no longer depends on the IMU. */
    fun pause(): Boolean {
        frames = null
        if (phase != ArScannerPhase.SCANNING) return false
        phase = ArScannerPhase.READY
        return true
    }

    fun beginFinalize(): HorizonScanAccumulator? {
        val sweep = frames?.sweep ?: return null
        if (sweep.snapshotSectors().sampleCount == 0) return null
        frames = null
        phase = ArScannerPhase.FINALIZING
        return sweep
    }

    fun review() {
        phase = ArScannerPhase.REVIEW
    }

    fun reset() {
        frames = null
        phase = ArScannerPhase.READY
    }
}

private const val RING_SECTOR_COUNT = 72 // 5 deg per sector
private const val GHOST_ZONE_MIN_DEG = 330.0
private const val GHOST_ZONE_MAX_DEG = 395.0
private const val MAX_AUTO_SCAN_SAMPLES = 12_000
private const val AUTO_SAMPLE_MIN_INTERVAL_MS = 110L
private const val AUTO_SAMPLE_MIN_YAW_STEP_DEG = 0.8

internal data class SectorSnapshot(
    val states: IntArray,
    val coveredCount: Int,
    val sampleCount: Int
)

/**
 * Thread-safe accumulator collecting Rust Viterbi samples and user finger-trace samples
 * across the 360-degree sweep without dropping manual overrides.
 */
internal class HorizonScanAccumulator(val originHeadingDeg: Double) {
    private val lock = Any()
    private val autoSamples = ArrayList<HorizonScanSample>(2048)
    private val manualSamples = ArrayList<HorizonScanSample>(512)
    private val sectors = IntArray(RING_SECTOR_COUNT)

    private var startSignature: DoubleArray? = null
    private var startRidgeSignature: DoubleArray? = null
    private var lastAutoMs: Long = 0L
    private var lastAutoYawDeg: Double = Double.NaN
    private var consecutiveMatches: Int = 0
    private var bestLoopMatch: LoopClosureMatch? = null
    private var autoWriteCursor: Int = 0

    fun ensureStartSignatures(sig: DoubleArray, ridgeSig: DoubleArray) = synchronized(lock) {
        if (startSignature == null && sig.size >= 16 && ridgeSig.size == sig.size) {
            startSignature = sig.copyOf()
            startRidgeSignature = ridgeSig.copyOf()
        }
    }

    fun startSignaturesOrNull(): Pair<DoubleArray, DoubleArray>? = synchronized(lock) {
        val s = startSignature
        val r = startRidgeSignature
        if (s != null && r != null) s to r else null
    }

    fun recordAutoFrame(
        frameSamples: List<HorizonScanSample>,
        nowMs: Long,
        relYawDeg: Double
    ): SectorSnapshot? = synchronized(lock) {
        if (frameSamples.isEmpty()) return null
        val movedEnough = lastAutoYawDeg.isNaN() || abs(relYawDeg - lastAutoYawDeg) >= AUTO_SAMPLE_MIN_YAW_STEP_DEG
        val elapsedEnough = (nowMs - lastAutoMs) >= AUTO_SAMPLE_MIN_INTERVAL_MS
        if (!movedEnough && !elapsedEnough) return null

        lastAutoMs = nowMs
        lastAutoYawDeg = relYawDeg

        for (sample in frameSamples) {
            if (autoSamples.size < MAX_AUTO_SCAN_SAMPLES) {
                autoSamples.add(sample)
            } else {
                val replaceIndex = autoWriteCursor % MAX_AUTO_SCAN_SAMPLES
                autoSamples[replaceIndex] = sample
                autoWriteCursor = (autoWriteCursor + 1) % MAX_AUTO_SCAN_SAMPLES
            }
            val idx = sectorIndexFor(sample.relativeAzimuthDeg)
            if (sectors[idx] == 0) {
                sectors[idx] = 1
            }
        }
        snapshotLocked()
    }

    fun recordManualSamples(samples: List<HorizonScanSample>): SectorSnapshot = synchronized(lock) {
        for (sample in samples) {
            manualSamples.add(sample)
            val idx = sectorIndexFor(sample.relativeAzimuthDeg)
            sectors[idx] = 2
        }
        snapshotLocked()
    }

    fun recordLoopMatch(match: LoopClosureMatch): Boolean = synchronized(lock) {
        val currentBest = bestLoopMatch
        if (currentBest == null || match.correlation > currentBest.correlation) {
            bestLoopMatch = match
        }
        if (match.matched) {
            consecutiveMatches += 1
            consecutiveMatches >= 2 || match.correlation >= 0.72
        } else {
            consecutiveMatches = 0
            false
        }
    }

    fun bestMatchedLoopDeg(): Double? = synchronized(lock) {
        bestLoopMatch?.takeIf { it.matched }?.measuredLoopDeg
    }

    fun snapshotSamples(): List<HorizonScanSample> = synchronized(lock) {
        ArrayList<HorizonScanSample>(autoSamples.size + manualSamples.size).apply {
            addAll(autoSamples)
            addAll(manualSamples)
        }
    }

    fun snapshotSectors(): SectorSnapshot = synchronized(lock) { snapshotLocked() }

    private fun snapshotLocked(): SectorSnapshot {
        var covered = 0
        for (v in sectors) {
            if (v > 0) covered++
        }
        return SectorSnapshot(
            states = sectors.copyOf(),
            coveredCount = covered,
            sampleCount = autoSamples.size + manualSamples.size
        )
    }

    private fun sectorIndexFor(relativeAzimuthDeg: Double): Int {
        val wrapped = ((relativeAzimuthDeg % 360.0) + 360.0) % 360.0
        return ((wrapped / (360.0 / RING_SECTOR_COUNT)).toInt()).coerceIn(0, RING_SECTOR_COUNT - 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ArHorizonScannerScreen(
    onBack: () -> Unit,
    onSaved: (HorizonProfile) -> Unit = {},
    observerSite: ObserverSite? = null,
    repository: HorizonProfileRepository? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val configuration = LocalConfiguration.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val palette = horizonScanColors()

    val repo = remember(context, repository) { repository ?: HorizonProfileRepository.shared(context) }
    val resolvedSite = remember(context, observerSite) {
        observerSite ?: PhoneSiteProvider.savedSite(context)?.site
    }

    var hasCameraPermission by remember {
        mutableStateOf(isCameraPermissionGranted(context))
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result.filterValues { it }.keys
        hasCameraPermission = CameraPermissionPolicy.isGranted(granted) || isCameraPermissionGranted(context)
    }

    val scan = remember { HorizonScanSession() }
    val phase = scan.phase
    val exit = remember { SettingsExitState() }
    var scanInterrupted by remember { mutableStateOf(false) }

    var fingerTraceMode by remember { mutableStateOf(false) }
    val fingerDraggingRef = remember { AtomicBoolean(false) }
    var activeTraceStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }

    var availableLenses by remember { mutableStateOf<List<PhoneCameraCapability>>(emptyList()) }
    var activeLens by remember { mutableStateOf<PhoneCameraCapability?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var cameraReady by remember { mutableStateOf(false) }

    var latestRidge by remember { mutableStateOf<HorizonRidgeFrame?>(null) }
    var latestRidgeTimestampMs by remember { mutableStateOf(0L) }
    var currentFov by remember { mutableStateOf(60.0 to 76.0) }

    var startGhostBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var sectorSnapshot by remember { mutableStateOf(SectorSnapshot(IntArray(RING_SECTOR_COUNT), 0, 0)) }
    var liveLoopMatch by remember { mutableStateOf<LoopClosureMatch?>(null) }

    var finalizeResult by remember { mutableStateOf<HorizonScanFinalizeResult?>(null) }
    var reviewedPoints by remember { mutableStateOf<List<HorizonPoint>>(emptyList()) }
    var reviewedSummary by remember { mutableStateOf<HorizonSummary?>(null) }
    var northCalibrated by remember { mutableStateOf(false) }
    var northAppliedDeltaDeg by remember { mutableStateOf<Double?>(null) }
    var anchorObservedAzimuthDeg by remember { mutableDoubleStateOf(0.0) }
    var profileName by remember {
        mutableStateOf(defaultScanProfileName(context))
    }
    var savingProfile by remember { mutableStateOf(false) }
    var screenResumeCounter by remember { mutableIntStateOf(0) }

    val snackbarHostState = remember { SnackbarHostState() }
    val imuTracker = remember(context) { HorizonImuTracker(context) }
    val imuState by imuTracker.state.collectAsState()

    LaunchedEffect(resolvedSite) {
        imuTracker.updateObserverSite(resolvedSite)
    }

    fun clearViewfinder() {
        latestRidge = null
        latestRidgeTimestampMs = 0L
        cameraReady = false
        startGhostBitmap = null
        liveLoopMatch = null
        fingerDraggingRef.set(false)
        activeTraceStroke = emptyList()
        sectorSnapshot = SectorSnapshot(IntArray(RING_SECTOR_COUNT), 0, 0)
    }

    fun resetToReady() {
        val viewfinderStillRunning = cameraReady
        scan.reset()
        clearViewfinder()
        if (viewfinderStillRunning) {
            scan.resume()
            cameraReady = true
        }
        scanInterrupted = false
        finalizeResult = null
        reviewedPoints = emptyList()
        reviewedSummary = null
        northCalibrated = false
        northAppliedDeltaDeg = null
    }

    fun triggerFinalize(explicitLoopDeg: Double?) {
        val accumulator = scan.beginFinalize() ?: return
        val collected = accumulator.snapshotSamples()
        val northOffset = accumulator.originHeadingDeg
        scope.launch {
            val finalized = withContext(Dispatchers.Default) {
                runCatching {
                    HorizonDomainBridge.finalizeScan(
                        samples = collected,
                        measuredLoopDeg = explicitLoopDeg,
                        northOffsetDeg = northOffset,
                        binStepDeg = 2.0,
                        smoothWindowBins = 3
                    )
                }
            }
            if (scan.phase != ArScannerPhase.FINALIZING) return@launch
            finalized.onSuccess { res ->
                finalizeResult = res
                reviewedPoints = res.points
                reviewedSummary = res.summary
                northCalibrated = false
                northAppliedDeltaDeg = null
                anchorObservedAzimuthDeg = ((northOffset % 360.0) + 360.0) % 360.0
                if (profileName.isBlank()) {
                    profileName = defaultScanProfileName(context)
                }
                scan.review()
            }.onFailure { err ->
                // The IMU was stopped during finalization. Its origin no longer exists.
                resetToReady()
                snackbarHostState.showSnackbar(err.message ?: "Scan finalize failed")
            }
        }
    }

    val cameraSession = remember(context) {
        var session: HorizonCameraSession? = null
        session = HorizonCameraSession(
            context = context,
            onFrame = { frame ->
                val frames = scan.frames ?: return@HorizonCameraSession
                val accumulator = frames.sweep
                val imu = imuTracker.currentSnapshot()
                if (!imu.canScan) return@HorizonCameraSession
                val ridge = runCatching {
                    HorizonDomainBridge.extractHorizonRidge(
                        luma = frame.luma,
                        blueChroma = frame.blueChroma,
                        width = frame.width,
                        height = frame.height,
                        pitchDeg = imu.pitchDeg,
                        rollDeg = imu.rollDeg,
                        relativeAzimuthDeg = imu.relativeYawDeg,
                        hfovDeg = frame.hfovDeg,
                        vfovDeg = frame.vfovDeg
                    )
                }.getOrNull() ?: return@HorizonCameraSession

                var updatedSectors: SectorSnapshot? = null
                var updatedMatch: LoopClosureMatch? = null
                var autoCloseLoopDeg: Double? = null

                if (frames !== scan.frames) return@HorizonCameraSession
                if (accumulator != null) {
                    accumulator.ensureStartSignatures(ridge.signature, ridge.ridgeSignature)
                    if (!fingerDraggingRef.get()) {
                        updatedSectors = accumulator.recordAutoFrame(
                            frameSamples = ridge.samples,
                            nowMs = frame.timestampMs,
                            relYawDeg = imu.relativeYawDeg
                        )
                    }
                    val absYaw = abs(imu.relativeYawDeg)
                    if (absYaw in GHOST_ZONE_MIN_DEG..GHOST_ZONE_MAX_DEG) {
                        val startPair = accumulator.startSignaturesOrNull()
                        if (startPair != null && ridge.signature.size == startPair.first.size &&
                            ridge.ridgeSignature.size == startPair.second.size
                        ) {
                            val match = runCatching {
                                // Swap start/current for CCW sweeps so Rust shift_deg retains the right sign.
                                if (imu.relativeYawDeg >= 0.0) {
                                    HorizonDomainBridge.matchLoopClosure(
                                        startSignature = startPair.first,
                                        startRidgeSignature = startPair.second,
                                        currentSignature = ridge.signature,
                                        currentRidgeSignature = ridge.ridgeSignature,
                                        accumulatedYawDeg = absYaw,
                                        hfovDeg = frame.hfovDeg
                                    )
                                } else {
                                    HorizonDomainBridge.matchLoopClosure(
                                        startSignature = ridge.signature,
                                        startRidgeSignature = ridge.ridgeSignature,
                                        currentSignature = startPair.first,
                                        currentRidgeSignature = startPair.second,
                                        accumulatedYawDeg = absYaw,
                                        hfovDeg = frame.hfovDeg
                                    )
                                }
                            }.getOrNull()
                            if (match != null) {
                                updatedMatch = match
                                if (accumulator.recordLoopMatch(match)) {
                                    autoCloseLoopDeg = match.measuredLoopDeg
                                }
                            }
                        }
                    }
                }

                mainHandler.post {
                    if (frames !== scan.frames) return@post
                    latestRidge = ridge
                    latestRidgeTimestampMs = frame.timestampMs
                    currentFov = frame.hfovDeg to frame.vfovDeg
                    if (updatedSectors != null) {
                        sectorSnapshot = updatedSectors
                    }
                    if (updatedMatch != null) {
                        liveLoopMatch = updatedMatch
                    } else if (accumulator != null &&
                        abs(imu.relativeYawDeg) !in GHOST_ZONE_MIN_DEG..GHOST_ZONE_MAX_DEG
                    ) {
                        liveLoopMatch = null
                    }
                    if (autoCloseLoopDeg != null && accumulator != null) {
                        triggerFinalize(autoCloseLoopDeg)
                    }
                }
            },
            onError = { err ->
                val frames = scan.frames
                mainHandler.post {
                    if (frames != null && frames === scan.frames) {
                        cameraReady = false
                        cameraError = err
                    }
                }
            },
            onActiveLensChanged = { lens ->
                val frames = scan.frames
                mainHandler.post {
                    if (frames == null || frames !== scan.frames) return@post
                    activeLens = lens
                    cameraReady = true
                    cameraError = null
                    session?.currentFovDegrees()?.let { currentFov = it }
                }
            }
        )
        session
    }

    val cameraActive = hasCameraPermission &&
        (phase == ArScannerPhase.READY || phase == ArScannerPhase.SCANNING)
    ReportObservatoryImmersion(cameraActive)

    // Keep display rotation synced across orientation changes.
    LaunchedEffect(configuration.orientation, screenResumeCounter) {
        val rot = context.currentSurfaceRotation()
        imuTracker.updateDisplayRotation(rot)
        cameraSession.updateDisplayRotation(rot)
    }

    // Re-check camera permission and pause/resume hardware with lifecycle.
    DisposableEffect(lifecycleOwner, cameraActive) {
        fun stopViewfinder() {
            if (scan.pause()) {
                scanInterrupted = true
                exit.keepEditing()
            }
            clearViewfinder()
            cameraSession.stop()
            imuTracker.stop()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    hasCameraPermission = isCameraPermissionGranted(context)
                    screenResumeCounter++
                    val rot = context.currentSurfaceRotation()
                    imuTracker.updateDisplayRotation(rot)
                    cameraSession.updateDisplayRotation(rot)
                    if (cameraActive && hasCameraPermission) {
                        scan.resume()
                        cameraError = null
                        availableLenses = cameraSession.enumerateLenses()
                        activeLens = cameraSession.currentLens()
                        imuTracker.start()
                        cameraSession.start()
                    }
                }
                Lifecycle.Event.ON_PAUSE -> stopViewfinder()
                else -> Unit
            }
        }
        // addObserver delivers ON_RESUME if already resumed. Never start a hidden page.
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (cameraActive) stopViewfinder()
        }
    }

    // Keep screen awake during active scanning viewfinder.
    val foreground = rememberPageForeground()
    DisposableEffect(context, cameraActive, foreground) {
        val window = context.findActivityWindow()
        if (cameraActive && foreground) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            if (cameraActive && foreground) window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    fun startNewScan() {
        val imu = imuTracker.currentSnapshot()
        val accumulator = scan.start(imu, cameraReady, imuTracker::lockScanOrigin) ?: return
        scanInterrupted = false
        val preLockRelYaw = imu.relativeYawDeg
        startGhostBitmap = cameraSession.captureViewportBitmap(maxWidth = 360)?.asImageBitmap()
        liveLoopMatch = null
        activeTraceStroke = emptyList()
        val recentRidge = latestRidge
        if (recentRidge != null && (SystemClock.elapsedRealtime() - latestRidgeTimestampMs) <= 600L) {
            accumulator.ensureStartSignatures(recentRidge.signature, recentRidge.ridgeSignature)
            val seeded = accumulator.recordAutoFrame(
                frameSamples = recentRidge.samples.map { it.copy(relativeAzimuthDeg = it.relativeAzimuthDeg - preLockRelYaw) },
                nowMs = SystemClock.elapsedRealtime(),
                relYawDeg = 0.0
            )
            sectorSnapshot = seeded ?: accumulator.snapshotSectors()
        } else {
            sectorSnapshot = accumulator.snapshotSectors()
        }
    }

    RegisterSettingsExitGuard(exit)
    SideEffect {
        exit.register("horizon-scanner-back", onBack)
        exit.dirty = phase != ArScannerPhase.READY
        exit.saving = savingProfile
        exit.clearDraft = { if (scan.phase != ArScannerPhase.READY) resetToReady() }
    }

    fun handleBackPress() = exit.request("horizon-scanner-back")
    BackHandler(enabled = foreground) { handleBackPress() }

    val pendingExit = exit.pendingExit
    if (pendingExit != null && !exit.awaitingSave) {
        AlertDialog(
            onDismissRequest = exit::keepEditing,
            title = { Text(stringResource(R.string.horizon_discard_title)) },
            text = { Text(stringResource(R.string.horizon_discard_body)) },
            confirmButton = {
                TextButton(
                    onClick = { exit.perform(pendingExit) }
                ) {
                    Text(
                        text = stringResource(R.string.horizon_discard),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = exit::keepEditing) {
                    Text(stringResource(R.string.horizon_keep_scanning))
                }
            }
        )
    }

    if (!hasCameraPermission && phase == ArScannerPhase.READY) {
        CameraPermissionGate(
            onBack = onBack,
            onRequestPermission = {
                permissionLauncher.launch(CameraPermissionPolicy.requiredPermissions().toTypedArray())
            }
        )
        return
    }

    if (phase == ArScannerPhase.FINALIZING) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.backdrop),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(color = palette.accent)
                Text(
                    text = stringResource(R.string.horizon_review_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.onOverlay
                )
            }
        }
        return
    }

    if (phase == ArScannerPhase.REVIEW && finalizeResult != null) {
        ScannerReviewSheet(
            finalizeResult = finalizeResult!!,
            points = reviewedPoints,
            summary = reviewedSummary ?: finalizeResult!!.summary,
            observerSite = resolvedSite,
            northCalibrated = northCalibrated,
            northAppliedDeltaDeg = northAppliedDeltaDeg,
            anchorObservedAzimuthDeg = anchorObservedAzimuthDeg,
            profileName = profileName,
            saving = savingProfile,
            snackbarHostState = snackbarHostState,
            onBack = { handleBackPress() },
            onProfileNameChange = { profileName = it },
            onAnchorObservedAzimuthChange = { anchorObservedAzimuthDeg = it },
            onEditSegment = { az0, alt0, az1, alt1 ->
                val updated = applyPanoramaEditSegment(reviewedPoints, az0, alt0, az1, alt1)
                reviewedPoints = updated
                scope.launch {
                    reviewedSummary = withContext(Dispatchers.Default) {
                        runCatching { HorizonDomainBridge.summarizeProfile(updated) }.getOrNull()
                    } ?: reviewedSummary
                }
            },
            onApplyNorthCalibration = { observedAz, trueAz ->
                scope.launch {
                    val cal = withContext(Dispatchers.Default) {
                        runCatching {
                            HorizonDomainBridge.calibrateNorth(reviewedPoints, observedAz, trueAz)
                        }
                    }
                    cal.onSuccess { res ->
                        reviewedPoints = res.points
                        northCalibrated = true
                        northAppliedDeltaDeg = res.deltaDeg
                        anchorObservedAzimuthDeg = ((trueAz % 360.0) + 360.0) % 360.0
                        reviewedSummary = withContext(Dispatchers.Default) {
                            runCatching { HorizonDomainBridge.summarizeProfile(res.points) }.getOrNull()
                        } ?: reviewedSummary
                    }.onFailure { err ->
                        snackbarHostState.showSnackbar(err.message ?: "North calibration failed")
                    }
                }
            },
            onRescan = { resetToReady() },
            onSaveAndActivate = {
                val trimmed = profileName.trim().ifEmpty { defaultScanProfileName(context) }
                savingProfile = true
                scope.launch {
                    val savedResult = withContext(Dispatchers.IO) {
                        runCatching {
                            val profile = HorizonProfile(
                                id = "",
                                name = trimmed,
                                points = reviewedPoints,
                                source = HorizonSource.AR_SCAN,
                                latitudeDeg = resolvedSite?.latitudeDeg,
                                longitudeDeg = resolvedSite?.longitudeDeg,
                                northCalibrated = northCalibrated
                            )
                            repo.saveProfile(profile, activate = true)
                        }
                    }
                    savingProfile = false
                    savedResult.onSuccess { saved ->
                        val requested = exit.pendingExit
                        onSaved(saved)
                        if (requested != null && requested != "horizon-scanner-back") exit.perform(requested)
                    }.onFailure { err ->
                        exit.keepEditing()
                        snackbarHostState.showSnackbar(err.message ?: "Failed to save profile")
                    }
                }
            }
        )
        return
    }

    // Live AR Camera2 Viewfinder + Skyline Overlay + Ghost Loop Closure + Finger Trace
    val canScan = imuState.canScan && cameraReady
    val absSweepDeg = abs(imuState.relativeYawDeg)
    val inGhostZone = phase == ArScannerPhase.SCANNING && absSweepDeg in GHOST_ZONE_MIN_DEG..GHOST_ZONE_MAX_DEG
    val coveragePct = ((sectorSnapshot.coveredCount * 100.0) / RING_SECTOR_COUNT).roundToInt().coerceIn(0, 100)
    val displayedAzimuthDeg = when {
        phase == ArScannerPhase.SCANNING -> normalizeAzimuthDeg(imuState.scanOriginHeadingDeg + imuState.relativeYawDeg)
        imuState.compassHeadingDeg != null -> imuState.compassHeadingDeg!!
        else -> imuState.rawYawDeg
    }
    val displayedAltitudeDeg = latestRidge?.centerAltitudeDeg ?: imuState.pitchDeg
    val attachedTextureView = remember(cameraSession) { arrayOfNulls<TextureView>(1) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("ar-horizon-scanner-root")
    ) {
        // 1. Live Camera2 TextureView
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).also { view ->
                    attachedTextureView[0] = view
                    cameraSession.attachTextureView(view, ctx.currentSurfaceRotation())
                }
            },
            update = { view ->
                if (attachedTextureView[0] !== view) {
                    attachedTextureView[0] = view
                    cameraSession.attachTextureView(view, context.currentSurfaceRotation())
                } else {
                    cameraSession.updateDisplayRotation(context.currentSurfaceRotation())
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // 2. Start-Keyframe Ghost Overlay (35% alpha) when approaching 360 deg loop closure
        if (inGhostZone && startGhostBitmap != null) {
            Image(
                bitmap = startGhostBitmap!!,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                alpha = 0.35f,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("ar-horizon-ghost-overlay")
            )
        }

        // 3. Real-time Rust Viterbi Skyline, Artificial Horizon Crosshair & Finger Trace Canvas
        HorizonScannerOverlayCanvas(
            ridgeFrame = latestRidge,
            imuState = imuState,
            hfovDeg = currentFov.first,
            vfovDeg = currentFov.second,
            fingerTraceMode = fingerTraceMode,
            activeTraceStroke = activeTraceStroke,
            canDirectDrag = canScan && (phase == ArScannerPhase.SCANNING || fingerTraceMode),
            onTouchStart = { offset, canvasSize ->
                if (scan.phase == ArScannerPhase.READY && fingerTraceMode) {
                    startNewScan()
                }
                scan.frames?.sweep?.let { accumulator ->
                    fingerDraggingRef.set(true)
                    activeTraceStroke = listOf(offset)
                    val sample = projectTouchOffsetToSample(
                        offset = offset,
                        canvasSize = canvasSize,
                        imu = imuTracker.currentSnapshot(),
                        hfovDeg = currentFov.first,
                        vfovDeg = currentFov.second
                    )
                    sectorSnapshot = accumulator.recordManualSamples(listOf(sample))
                }
            },
            onTouchDrag = { prevOffset, curOffset, canvasSize ->
                scan.frames?.sweep?.let { accumulator ->
                    activeTraceStroke = (activeTraceStroke + curOffset).takeLast(96)
                    val samples = interpolateTouchSamples(
                        start = prevOffset,
                        end = curOffset,
                        canvasSize = canvasSize,
                        imu = imuTracker.currentSnapshot(),
                        hfovDeg = currentFov.first,
                        vfovDeg = currentFov.second
                    )
                    sectorSnapshot = accumulator.recordManualSamples(samples)
                }
            },
            onTouchEnd = {
                fingerDraggingRef.set(false)
                activeTraceStroke = emptyList()
            },
            modifier = Modifier.fillMaxSize()
        )

        // 4. Top HUD: Back, Title, Live Az/Alt/Roll telemetry, Lens switch & Warnings
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = palette.overlaySurface
                ) {
                    IconButton(onClick = { handleBackPress() }) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = stringResource(R.string.horizon_back),
                            tint = palette.onOverlay
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.overlaySurface,
                    modifier = Modifier.weight(1f)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.horizon_scanner_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.onOverlay,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "Az %03d°  Alt %+.0f°  Roll %+.0f°",
                                displayedAzimuthDeg.roundToInt() % 360,
                                displayedAltitudeDeg,
                                imuState.rollDeg
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.accent,
                            maxLines = 1
                        )
                    }
                }

                // Lens switch (Ultra-Wide / Main) when multiple rear lenses are available
                if (availableLenses.size > 1) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.overlaySurface)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        availableLenses.take(2).forEach { lens ->
                            val selected = activeLens?.cameraId == lens.cameraId
                            val label = when (lens.lensRole) {
                                PhoneLensRole.ULTRA_WIDE -> stringResource(R.string.horizon_lens_ultrawide)
                                else -> stringResource(R.string.horizon_lens_main)
                            }
                            Surface(
                                onClick = {
                                    if (!selected || !cameraReady) {
                                        cameraReady = false
                                        latestRidge = null
                                        cameraSession.selectLens(lens)
                                    }
                                },
                                shape = RoundedCornerShape(11.dp),
                                color = if (selected) palette.selectedContainer else Color.Transparent
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) palette.selectedContent else palette.onOverlay,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (!imuState.sensorAvailable) {
                ScannerBanner(
                    text = stringResource(R.string.horizon_imu_unavailable),
                    containerColor = palette.errorContainer,
                    contentColor = palette.errorContent
                )
            }

            if (cameraError != null) {
                ScannerBanner(
                    text = cameraError!!,
                    containerColor = palette.errorContainer,
                    contentColor = palette.errorContent
                )
            }

            if (latestRidge?.lowLight == true) {
                ScannerBanner(
                    text = stringResource(R.string.horizon_low_light_banner),
                    containerColor = palette.cautionContainer,
                    contentColor = palette.cautionContent,
                    onClick = if (canScan) ({ fingerTraceMode = true }) else null
                )
            }

            if (fingerTraceMode) {
                ScannerBanner(
                    text = stringResource(R.string.horizon_finger_trace_hint),
                    containerColor = palette.infoContainer,
                    contentColor = palette.infoContent
                )
            }

            if (inGhostZone) {
                val match = liveLoopMatch
                val corrPct = ((match?.correlation ?: 0.0).coerceIn(0.0, 1.0) * 100.0).roundToInt()
                val matchText = when {
                    match?.matched == true -> stringResource(R.string.horizon_loop_matched, corrPct)
                    match != null -> stringResource(R.string.horizon_loop_searching, corrPct)
                    else -> stringResource(R.string.horizon_ghost_align_hint)
                }
                ScannerBanner(
                    text = if (match != null) {
                        "$matchText · ${stringResource(R.string.horizon_ghost_align_hint)}"
                    } else {
                        matchText
                    },
                    containerColor = if (match?.matched == true) palette.successContainer else palette.infoContainer,
                    contentColor = if (match?.matched == true) palette.successContent else palette.infoContent
                )
            }
        }

        // 5. Bottom Control Dock: Parallax Tip, 360 deg Coverage Ring, Finger Trace & Scan Controls
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (phase == ArScannerPhase.READY) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.overlayStrongSurface
                ) {
                    Text(
                        text = stringResource(
                            if (scanInterrupted) R.string.horizon_scan_interrupted else R.string.horizon_parallax_tip
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.onOverlay,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = palette.overlaySurface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (phase == ArScannerPhase.SCANNING) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            SweepCoverageRing(
                                sectorStates = sectorSnapshot.states,
                                relativeYawDeg = imuState.relativeYawDeg,
                                coveragePct = coveragePct,
                                modifier = Modifier.size(66.dp)
                            )
                            Text(
                                text = stringResource(
                                    R.string.horizon_sweep_progress,
                                    absSweepDeg.roundToInt(),
                                    coveragePct
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.accent
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = fingerTraceMode,
                                enabled = canScan,
                                onClick = { fingerTraceMode = !fingerTraceMode },
                                label = {
                                    Text(
                                        text = stringResource(R.string.horizon_finger_trace),
                                        maxLines = 1
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = palette.overlayStrongSurface,
                                    labelColor = palette.onOverlay,
                                    iconColor = palette.accent,
                                    selectedContainerColor = palette.selectedContainer,
                                    selectedLabelColor = palette.selectedContent,
                                    selectedLeadingIconColor = palette.selectedContent
                                ),
                                modifier = Modifier.testTag("ar-horizon-finger-trace"),
                                shape = MaterialTheme.shapes.small
                            )

                            if (phase == ArScannerPhase.SCANNING && sectorSnapshot.sampleCount > 0 && !inGhostZone) {
                                ObservatorySecondaryButton(
                                    onClick = {
                                        triggerFinalize(scan.frames?.sweep?.bestMatchedLoopDeg())
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = stringResource(R.string.horizon_finish_scan),
                                        color = palette.onOverlay,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (phase == ArScannerPhase.READY) {
                            ObservatoryPrimaryButton(
                                onClick = { startNewScan() },
                                enabled = canScan,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ar-horizon-start-scan")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CameraAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.horizon_start_scan))
                            }
                        } else if (inGhostZone) {
                            Button(
                                enabled = sectorSnapshot.sampleCount > 0,
                                onClick = {
                                    val manualLoopDeg = liveLoopMatch?.measuredLoopDeg
                                        ?.takeIf { it in 320.0..400.0 }
                                        ?: absSweepDeg.coerceIn(320.0, 400.0)
                                    triggerFinalize(manualLoopDeg)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (liveLoopMatch?.matched == true) {
                                        palette.ready
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ar-horizon-close-loop"),
                                shape = MaterialTheme.shapes.small,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.horizon_close_loop))
                            }
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 128.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CameraPermissionGate(
    onBack: () -> Unit,
    onRequestPermission: () -> Unit
) {
    Scaffold(
        topBar = {
            ObservatoryTopAppBar(
                title = stringResource(R.string.horizon_scanner_title),
                onBack = onBack
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Default.CameraAlt,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.horizon_camera_permission_title),
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = stringResource(R.string.horizon_camera_permission_reason),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    ObservatoryPrimaryButton(
                        onClick = onRequestPermission,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ar-horizon-grant-camera")
                    ) {
                        Text(stringResource(R.string.horizon_grant_camera))
                    }
                }
            }
        }
    }
}

@Composable
private fun ScannerBanner(
    text: String,
    containerColor: Color,
    contentColor: Color,
    onClick: (() -> Unit)? = null
) {
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
    if (onClick != null) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(12.dp),
            color = containerColor
        ) {
            content()
        }
    } else {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = containerColor
        ) {
            content()
        }
    }
}

@Composable
private fun HorizonScannerOverlayCanvas(
    ridgeFrame: HorizonRidgeFrame?,
    imuState: HorizonImuState,
    hfovDeg: Double,
    vfovDeg: Double,
    fingerTraceMode: Boolean,
    activeTraceStroke: List<Offset>,
    canDirectDrag: Boolean,
    onTouchStart: (Offset, Size) -> Unit,
    onTouchDrag: (Offset, Offset, Size) -> Unit,
    onTouchEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentCanDirectDrag by rememberUpdatedState(canDirectDrag)
    val currentOnTouchStart by rememberUpdatedState(onTouchStart)
    val currentOnTouchDrag by rememberUpdatedState(onTouchDrag)
    val currentOnTouchEnd by rememberUpdatedState(onTouchEnd)
    val palette = horizonScanColors()

    Canvas(
        modifier = modifier
            .then(
                if (fingerTraceMode) {
                    Modifier.border(2.dp, palette.warning)
                } else {
                    Modifier
                }
            )
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (currentCanDirectDrag) {
                        val sz = Size(size.width.toFloat(), size.height.toFloat())
                        currentOnTouchStart(offset, sz)
                        currentOnTouchEnd()
                    }
                }
            }
            .pointerInput(Unit) {
                var lastPos: Offset? = null
                detectDragGestures(
                    onDragStart = { offset ->
                        if (currentCanDirectDrag) {
                            lastPos = offset
                            currentOnTouchStart(offset, Size(size.width.toFloat(), size.height.toFloat()))
                        }
                    },
                    onDragEnd = {
                        lastPos = null
                        currentOnTouchEnd()
                    },
                    onDragCancel = {
                        lastPos = null
                        currentOnTouchEnd()
                    }
                ) { change, _ ->
                    if (currentCanDirectDrag) {
                        change.consume()
                        val pos = change.position
                        val prev = lastPos ?: pos
                        currentOnTouchDrag(prev, pos, Size(size.width.toFloat(), size.height.toFloat()))
                        lastPos = pos
                    }
                }
            }
    ) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas

        // 1. Live Rust Viterbi skyline fill + ridge stroke
        val ridge = ridgeFrame?.ridgeNormalized.orEmpty()
        if (ridge.size >= 2) {
            val fillPath = Path()
            val strokePath = Path()
            ridge.forEachIndexed { idx, pt ->
                val x = pt.x.coerceIn(0f, 1f) * w
                val y = pt.y.coerceIn(0f, 1f) * h
                if (idx == 0) {
                    fillPath.moveTo(0f, h)
                    fillPath.lineTo(0f, y)
                    fillPath.lineTo(x, y)
                    strokePath.moveTo(x, y)
                } else {
                    fillPath.lineTo(x, y)
                    strokePath.lineTo(x, y)
                }
            }
            val lastY = ridge.last().y.coerceIn(0f, 1f) * h
            fillPath.lineTo(w, lastY)
            fillPath.lineTo(w, h)
            fillPath.close()

            drawPath(fillPath, color = palette.accent.copy(alpha = 0.34f))
            drawPath(
                strokePath,
                color = palette.accent.copy(alpha = 0.30f),
                style = Stroke(width = 9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawPath(
                strokePath,
                color = palette.accent,
                style = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        // 2. Artificial 0-deg horizon level line matching camera FOV + pitch + roll
        val halfHTan = tan(hfovDeg.coerceIn(10.0, 160.0) * PI / 360.0)
        val halfVTan = tan(vfovDeg.coerceIn(10.0, 160.0) * PI / 360.0)
        val rollRad = imuState.rollDeg * PI / 180.0
        val cosR = cos(rollRad)
        val sinR = sin(rollRad)
        if (abs(cosR) > 0.15 && halfVTan > 1e-4) {
            val tanP = tan(imuState.pitchDeg.coerceIn(-80.0, 80.0) * PI / 180.0)
            val yNorm0 = 0.5 - ((-halfHTan * sinR - tanP) / cosR) / (2.0 * halfVTan)
            val yNorm1 = 0.5 - ((+halfHTan * sinR - tanP) / cosR) / (2.0 * halfVTan)
            val y0 = (yNorm0 * h).toFloat()
            val y1 = (yNorm1 * h).toFloat()
            if (y0 in -h..(2f * h) || y1 in -h..(2f * h)) {
                drawLine(
                    color = palette.onOverlay.copy(alpha = 0.55f),
                    start = Offset(0f, y0),
                    end = Offset(w, y1),
                    strokeWidth = 2f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
                )
            }
        }

        // 3. Center reticle crosshair
        val cx = w * 0.5f
        val cy = h * 0.5f
        val reticleRadius = 18.dp.toPx()
        val reticleGap = 7.dp.toPx()
        val reticleColor = palette.onOverlay.copy(alpha = 0.72f)
        drawCircle(
            color = reticleColor.copy(alpha = 0.45f),
            radius = reticleRadius,
            center = Offset(cx, cy),
            style = Stroke(width = 1.5f)
        )
        drawLine(reticleColor, Offset(cx - reticleRadius - 8f, cy), Offset(cx - reticleGap, cy), 1.8f)
        drawLine(reticleColor, Offset(cx + reticleGap, cy), Offset(cx + reticleRadius + 8f, cy), 1.8f)
        drawLine(reticleColor, Offset(cx, cy - reticleRadius - 8f), Offset(cx, cy - reticleGap), 1.8f)
        drawLine(reticleColor, Offset(cx, cy + reticleGap), Offset(cx, cy + reticleRadius + 8f), 1.8f)

        // 4. Active Finger Trace stroke feedback
        if (activeTraceStroke.size >= 2) {
            val tracePath = Path()
            activeTraceStroke.forEachIndexed { idx, pt ->
                if (idx == 0) tracePath.moveTo(pt.x, pt.y) else tracePath.lineTo(pt.x, pt.y)
            }
            drawPath(
                tracePath,
                color = palette.warning.copy(alpha = 0.35f),
                style = Stroke(width = 14f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawPath(
                tracePath,
                color = palette.warning,
                style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        } else if (activeTraceStroke.size == 1) {
            drawCircle(
                color = palette.warning,
                radius = 7f,
                center = activeTraceStroke.first()
            )
        }
    }
}

@Composable
private fun SweepCoverageRing(
    sectorStates: IntArray,
    relativeYawDeg: Double,
    coveragePct: Int,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val palette = horizonScanColors()
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 6.dp.toPx()
            val inset = strokePx * 0.5f + 2.dp.toPx()
            val diameter = (size.minDimension - inset * 2f).coerceAtLeast(8f)
            val arcTopLeft = Offset((size.width - diameter) * 0.5f, (size.height - diameter) * 0.5f)
            val arcSize = Size(diameter, diameter)
            val radius = diameter * 0.5f
            val center = Offset(size.width * 0.5f, size.height * 0.5f)

            drawCircle(
                color = palette.onOverlay.copy(alpha = 0.16f),
                radius = radius,
                center = center,
                style = Stroke(width = strokePx)
            )

            val count = sectorStates.size.coerceAtLeast(1)
            val stepDeg = 360f / count.toFloat()
            for (i in 0 until count) {
                val state = sectorStates[i]
                if (state > 0) {
                    val sectorColor = if (state == 2) palette.warning else palette.accent
                    drawArc(
                        color = sectorColor,
                        startAngle = -90f + i * stepDeg,
                        sweepAngle = stepDeg + 0.8f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Butt)
                    )
                }
            }

            // Origin tick at 0 deg (top)
            drawLine(
                color = palette.onOverlay,
                start = Offset(center.x, center.y - radius - strokePx * 0.65f),
                end = Offset(center.x, center.y - radius + strokePx * 0.65f),
                strokeWidth = 2.4f
            )

            // Current heading indicator dot on ring
            val angleRad = (-90.0 + relativeYawDeg) * PI / 180.0
            val hx = center.x + (cos(angleRad) * radius).toFloat()
            val hy = center.y + (sin(angleRad) * radius).toFloat()
            drawCircle(color = palette.backdrop, radius = 5.5f, center = Offset(hx, hy))
            drawCircle(color = palette.onOverlay, radius = 3.8f, center = Offset(hx, hy))
        }
        Text(
            text = "$coveragePct%",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = palette.onOverlay
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ScannerReviewSheet(
    finalizeResult: HorizonScanFinalizeResult,
    points: List<HorizonPoint>,
    summary: HorizonSummary,
    observerSite: ObserverSite?,
    northCalibrated: Boolean,
    northAppliedDeltaDeg: Double?,
    anchorObservedAzimuthDeg: Double,
    profileName: String,
    saving: Boolean,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onProfileNameChange: (String) -> Unit,
    onAnchorObservedAzimuthChange: (Double) -> Unit,
    onEditSegment: (azStart: Double, altStart: Double, azEnd: Double, altEnd: Double) -> Unit,
    onApplyNorthCalibration: (anchorCurrentAzimuthDeg: Double, anchorTrueAzimuthDeg: Double) -> Unit,
    onRescan: () -> Unit,
    onSaveAndActivate: () -> Unit
) {
    Scaffold(
        topBar = {
            ObservatoryTopAppBar(
                title = stringResource(R.string.horizon_review_title),
                onBack = onBack
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReviewMetricPill(
                    text = stringResource(
                        R.string.horizon_review_coverage,
                        (finalizeResult.coverageFraction * 100.0).roundToInt().coerceIn(0, 100)
                    )
                )
                ReviewMetricPill(
                    text = stringResource(R.string.horizon_review_drift, finalizeResult.loopDriftDeg)
                )
                ReviewMetricPill(
                    text = "${stringResource(R.string.horizon_metric_clear_sky)} ${(summary.skyClearFraction * 100.0).roundToInt()}%"
                )
                ReviewMetricPill(
                    text = "${stringResource(R.string.horizon_metric_mean_alt)} ${summary.meanAltitudeDeg.roundToInt()}°"
                )
                ReviewMetricPill(
                    text = "${stringResource(R.string.horizon_metric_max_alt)} ${summary.maxAltitudeDeg.roundToInt()}°"
                )
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizonPanoramaChart(
                        points = points,
                        editable = true,
                        anchorAzimuthDeg = anchorObservedAzimuthDeg,
                        onEditSegment = onEditSegment,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(190.dp)
                    )
                    Text(
                        text = stringResource(R.string.horizon_edit_ridge_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Explore,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = stringResource(R.string.horizon_true_north_title),
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (northCalibrated) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                        ) {
                            Text(
                                text = stringResource(
                                    if (northCalibrated) R.string.horizon_north_calibrated else R.string.horizon_north_compass
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (northAppliedDeltaDeg != null) {
                        Text(
                            text = stringResource(R.string.horizon_north_applied, northAppliedDeltaDeg),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    TrueNorthCalibrationSection(
                        observerSite = observerSite,
                        includeCompassMode = true,
                        anchorObservedAzimuthDeg = anchorObservedAzimuthDeg,
                        onAnchorObservedAzimuthChange = onAnchorObservedAzimuthChange,
                        onApplyCalibration = onApplyNorthCalibration
                    )
                }
            }

            OutlinedTextField(
                value = profileName,
                onValueChange = onProfileNameChange,
                label = { Text(stringResource(R.string.horizon_profile_name_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ar-horizon-profile-name")
            )

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ObservatorySecondaryButton(
                    onClick = onRescan,
                    enabled = !saving,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.horizon_rescan))
                }
                ObservatoryPrimaryButton(
                    onClick = onSaveAndActivate,
                    enabled = !saving && points.isNotEmpty(),
                    modifier = Modifier
                        .weight(1.4f)
                        .testTag("ar-horizon-save-activate")
                ) {
                    if (saving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.horizon_save_activate))
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ReviewMetricPill(text: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

private fun isCameraPermissionGranted(context: Context): Boolean =
    CameraPermissionPolicy.requiredPermissions().all { permission ->
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

private fun defaultScanProfileName(context: Context): String {
    val dateLabel = runCatching { LocalDate.now().toString() }.getOrDefault("Site")
    return context.getString(R.string.horizon_default_scan_name, dateLabel)
}

private fun Context.currentSurfaceRotation(): Int {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val rot = runCatching { display?.rotation }.getOrNull()
        if (rot != null) return rot
    }
    @Suppress("DEPRECATION")
    val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    @Suppress("DEPRECATION")
    return wm?.defaultDisplay?.rotation ?: Surface.ROTATION_0
}

private tailrec fun Context.findActivityWindow(): Window? = when (this) {
    is Activity -> window
    is ContextWrapper -> baseContext.findActivityWindow()
    else -> null
}

private fun normalizeAzimuthDeg(deg: Double): Double {
    val wrapped = deg % 360.0
    return if (wrapped < 0.0) wrapped + 360.0 else wrapped
}

/**
 * Maps a finger touch point on the live camera viewport into a manual [HorizonScanSample]
 * by delegating camera-ray geometry to Rust (`horizon.projectTouchSamples`).
 */
private fun projectTouchOffsetToSample(
    offset: Offset,
    canvasSize: Size,
    imu: HorizonImuState,
    hfovDeg: Double,
    vfovDeg: Double
): HorizonScanSample {
    val xNorm = (offset.x / canvasSize.width.coerceAtLeast(1f)).toDouble().coerceIn(0.0, 1.0)
    val yNorm = (offset.y / canvasSize.height.coerceAtLeast(1f)).toDouble().coerceIn(0.0, 1.0)
    return HorizonDomainBridge.projectTouchSamples(
        normalizedPoints = listOf(xNorm to yNorm),
        pitchDeg = imu.pitchDeg,
        rollDeg = imu.rollDeg,
        relativeAzimuthDeg = imu.relativeYawDeg,
        hfovDeg = hfovDeg,
        vfovDeg = vfovDeg
    ).first()
}

private fun interpolateTouchSamples(
    start: Offset,
    end: Offset,
    canvasSize: Size,
    imu: HorizonImuState,
    hfovDeg: Double,
    vfovDeg: Double
): List<HorizonScanSample> {
    val width = canvasSize.width.coerceAtLeast(1f)
    val height = canvasSize.height.coerceAtLeast(1f)
    val distPx = hypot((end.x - start.x).toDouble(), (end.y - start.y).toDouble())
    val steps = (distPx / 12.0).roundToInt().coerceIn(1, 24)
    val normalized = List(steps) { i ->
        val t = (i + 1).toFloat() / steps.toFloat()
        val xNorm = ((start.x + (end.x - start.x) * t) / width).toDouble().coerceIn(0.0, 1.0)
        val yNorm = ((start.y + (end.y - start.y) * t) / height).toDouble().coerceIn(0.0, 1.0)
        xNorm to yNorm
    }
    return HorizonDomainBridge.projectTouchSamples(
        normalizedPoints = normalized,
        pitchDeg = imu.pitchDeg,
        rollDeg = imu.rollDeg,
        relativeAzimuthDeg = imu.relativeYawDeg,
        hfovDeg = hfovDeg,
        vfovDeg = vfovDeg
    )
}
