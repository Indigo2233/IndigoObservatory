@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.indigo.mobileobservatory.remote.shared.resources.solved_framing_frame
import com.indigo.mobileobservatory.remote.shared.resources.solved_framing_offline_frame
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.observatory_sky_loading
import com.indigo.mobileobservatory.remote.shared.resources.observatory_sky_unavailable
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import org.jetbrains.compose.resources.stringResource

private var nextStellariumHostId = 1

private data class WasmMapBounds(
    val clipLeft: Double,
    val clipTop: Double,
    val clipWidth: Double,
    val clipHeight: Double,
    val frameLeft: Double,
    val frameTop: Double,
    val frameWidth: Double,
    val frameHeight: Double
)

@JsFun("() => Date.now()")
private external fun jsNow(): Double

@JsFun(
    "(id, callback) => { window.IndigoStellariumHost && " +
        "window.IndigoStellariumHost.subscribe(id, callback); }"
)
private external fun jsSubscribe(id: Int, callback: (String, String) -> Unit)

@JsFun("(id) => { window.IndigoStellariumHost && window.IndigoStellariumHost.unmount(id); }")
private external fun jsUnmount(id: Int)

@JsFun(
    "(id, clipLeft, clipTop, clipWidth, clipHeight, frameLeft, frameTop, " +
        "frameWidth, frameHeight, radius, active, holesJson) => { window.IndigoStellariumHost && " +
        "window.IndigoStellariumHost.mount(id, clipLeft, clipTop, clipWidth, clipHeight, " +
        "frameLeft, frameTop, frameWidth, frameHeight, radius, active, holesJson); }"
)
private external fun jsMount(
    id: Int,
    clipLeft: Double,
    clipTop: Double,
    clipWidth: Double,
    clipHeight: Double,
    frameLeft: Double,
    frameTop: Double,
    frameWidth: Double,
    frameHeight: Double,
    radius: Double,
    active: Boolean,
    holesJson: String
)

@JsFun(
    "(lat, lon, epoch) => window.IndigoStellariumHost && " +
        "window.IndigoStellariumHost.call('setObserver', [lat, lon, epoch])"
)
private external fun jsSetObserver(lat: Double, lon: Double, epoch: Double): Boolean

@JsFun(
    "() => window.IndigoStellariumHost && " +
        "window.IndigoStellariumHost.call('clearObserver', [])"
)
private external fun jsClearObserver(): Boolean

@JsFun(
    "(ra, dec, label) => window.IndigoStellariumHost && " +
        "window.IndigoStellariumHost.call('setMountCoordinates', [ra, dec, label])"
)
private external fun jsSetMount(ra: Double, dec: Double, label: String): Boolean

@JsFun(
    "() => window.IndigoStellariumHost && " +
        "window.IndigoStellariumHost.call('clearMountCoordinates', [])"
)
private external fun jsClearMount(): Boolean

@JsFun(
    "(ra, dec, frame) => window.IndigoStellariumHost && " +
        "window.IndigoStellariumHost.call('centerOnRaDec', [ra, dec, 1, frame])"
)
private external fun jsCenterOnRaDec(ra: Double, dec: Double, frame: String): Boolean

@JsFun(
    "(ra, dec, w, h, angle, label) => { const host = window.IndigoStellariumHost; " +
        "if (!host) return; host.call('setFollowMount', [false]); " +
        "host.call('centerOnRaDec', [ra, dec, 0, 'ICRF']); " +
        "host.call('setFovDegrees', [Math.max(w,h)*1.5, 0]); " +
        "host.call('setCurrentRectFovOverlay', [w,h,false,label,ra,dec,'ICRF',angle]); }"
)
private external fun jsShowExposure(ra: Double, dec: Double, w: Double, h: Double, angle: Double, label: String)

@JsFun(
    "(visible) => window.IndigoStellariumHost && " +
        "window.IndigoStellariumHost.call('setLandscapeVisible', [visible])"
)
private external fun jsSetLandscape(visible: Boolean): Boolean

@JsFun(
    "(visible) => window.IndigoStellariumHost && " +
        "window.IndigoStellariumHost.call('setAtmosphereVisible', [visible])"
)
private external fun jsSetAtmosphere(visible: Boolean): Boolean

@JsFun(
    "(pointsJson, visible) => window.IndigoStellariumHost && " +
        "window.IndigoStellariumHost.call('setHorizonProfile', [pointsJson, visible])"
)
private external fun jsSetHorizonProfile(pointsJson: String, visible: Boolean): Boolean

@JsFun(
    "(enabled) => window.IndigoStellariumHost && " +
        "window.IndigoStellariumHost.call('setOnlineSurveyEnabled', [enabled])"
)
private external fun jsSetOnlineSurvey(enabled: Boolean): Boolean

@JsFun("(epoch) => window.IndigoStellariumHost && window.IndigoStellariumHost.call('setTime', [epoch])")
private external fun jsSetTime(epoch: Double): Boolean

@JsFun("(enabled) => window.IndigoStellariumHost && window.IndigoStellariumHost.call('setFollowMount', [enabled])")
private external fun jsSetFollowMount(enabled: Boolean): Boolean

@JsFun("(enabled) => window.IndigoStellariumHost && window.IndigoStellariumHost.call('setPhoneFollow', [enabled])")
private external fun jsSetPhoneFollow(enabled: Boolean): Boolean

@JsFun(
    "(azimuth, altitude, utc) => window.IndigoStellariumHost && " +
        "window.IndigoStellariumHost.call('setPhoneOrientation', [azimuth, altitude, utc])"
)
private external fun jsSetPhoneOrientation(azimuth: Double, altitude: Double, utc: Double): Boolean

@JsFun(
    "(method, argsJson) => { const host = window.IndigoStellariumHost; " +
        "if (!host) return false; try { host.call(method, JSON.parse(argsJson)); return true; } " +
        "catch (_) { return false; } }"
)
private external fun jsHostCall(method: String, argsJson: String): Boolean

@JsFun(
    "(equatorialGrid, azimuthalGrid, meridian, ecliptic, constellationLines, " +
        "constellationLabels, constellationBounds, starHints) => " +
        "window.IndigoStellariumHost && window.IndigoStellariumHost.call('setSkyAppearance', " +
        "[equatorialGrid, azimuthalGrid, meridian, ecliptic, constellationLines, " +
        "constellationLabels, constellationBounds, starHints])"
)
private external fun jsApplySkyAppearance(
    equatorialGrid: Boolean,
    azimuthalGrid: Boolean,
    meridian: Boolean,
    ecliptic: Boolean,
    constellationLines: Boolean,
    constellationLabels: Boolean,
    constellationBounds: Boolean,
    starHints: Boolean
): Boolean

@Composable
internal actual fun ObservatoryStellariumMapHost(
    selectedTarget: ObservatoryTargetUi?,
    mount: ObservatoryMountUi,
    skyStyle: ObservatorySkyStyle,
    atmosphereVisible: Boolean,
    landscapeVisible: Boolean,
    horizonProfileJson: String?,
    showHorizonProfile: Boolean,
    timeEpochMillis: Long?,
    followMount: Boolean,
    mountFocusRequest: Int,
    savedView: ObservatoryMapViewState?,
    cutouts: List<ObservatoryMapCutout>,
    visible: Boolean,
    focusRequest: Int,
    exposure: com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame?,
    onlineSurveyEnabled: Boolean,
    overlayRequest: StarMapOverlayRequest,
    phoneFollow: Boolean,
    phoneOrientation: StarMapOrientationSample?,
    onBlankTap: () -> Unit,
    onFollowMountChanged: (Boolean) -> Unit,
    onPhoneFollowChanged: (Boolean) -> Unit,
    onViewChanged: (ObservatoryMapViewState) -> Unit,
    onSelection: (ObservatorySkySelection) -> Unit,
    modifier: Modifier
) {
    val hostId = remember { nextStellariumHostId++ }
    val density = LocalDensity.current
    val scale = density.density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val latestSelection = rememberUpdatedState(onSelection)
    val latestBlankTap = rememberUpdatedState(onBlankTap)
    val latestFollowMountChanged = rememberUpdatedState(onFollowMountChanged)
    val latestPhoneFollowChanged = rememberUpdatedState(onPhoneFollowChanged)
    val latestViewChanged = rememberUpdatedState(onViewChanged)
    val latestFollowMount = rememberUpdatedState(followMount)
    val latestPhoneFollow = rememberUpdatedState(phoneFollow)
    val loadingLabel = stringResource(Res.string.observatory_sky_loading)
    val unavailableLabel = stringResource(Res.string.observatory_sky_unavailable)
    var engineReady by remember { mutableStateOf(false) }
    var engineFailed by remember { mutableStateOf(false) }
    var bounds by remember { mutableStateOf<WasmMapBounds?>(null) }
    var lastMountFocusRequest by remember { mutableStateOf(0) }

    DisposableEffect(hostId) {
        jsSubscribe(hostId) { method, value ->
            when (method) {
                "onEngineReady" -> {
                    engineReady = true
                    engineFailed = false
                }
                "onEngineError" -> {
                    engineReady = false
                    engineFailed = true
                }
                "onTargetSelected", "onTargetUpdated" -> {
                    parseObservatorySkySelection(value)?.let { latestSelection.value(it) }
                }
                "onBlankTapped" -> latestBlankTap.value()
                "onFollowMountChanged" -> latestFollowMountChanged.value(value == "true")
                "onPhoneFollowChanged" -> latestPhoneFollowChanged.value(value == "true")
                "onViewChanged" -> parseObservatoryMapView(value)?.let { latestViewChanged.value(it) }
            }
        }
        onDispose {
            jsUnmount(hostId)
        }
    }

    LaunchedEffect(hostId, bounds, visible, cutouts) {
        val current = bounds ?: return@LaunchedEffect
        val holesJson = cutouts.joinToString(separator = ",", prefix = "[", postfix = "]") { cutout ->
            val left = (cutout.left.toDouble() / scale - current.clipLeft)
                .coerceIn(0.0, current.clipWidth)
            val top = (cutout.top.toDouble() / scale - current.clipTop)
                .coerceIn(0.0, current.clipHeight)
            val right = ((cutout.left + cutout.width).toDouble() / scale - current.clipLeft)
                .coerceIn(left, current.clipWidth)
            val bottom = ((cutout.top + cutout.height).toDouble() / scale - current.clipTop)
                .coerceIn(top, current.clipHeight)
            "[$left,$top,${(right - left).coerceAtLeast(0.0)},${(bottom - top).coerceAtLeast(0.0)}]"
        }
        jsMount(
            hostId,
            current.clipLeft,
            current.clipTop,
            current.clipWidth,
            current.clipHeight,
            current.frameLeft,
            current.frameTop,
            current.frameWidth,
            current.frameHeight,
            12.0,
            visible,
            holesJson
        )
    }

    LaunchedEffect(
        hostId,
        engineReady,
        skyStyle,
        atmosphereVisible,
        landscapeVisible
    ) {
        if (!engineReady) return@LaunchedEffect
        jsSetLandscape(landscapeVisible)
        jsSetAtmosphere(atmosphereVisible)
        jsSetOnlineSurvey(onlineSurveyEnabled)
        jsApplySkyAppearance(
            skyStyle.equatorialGrid,
            skyStyle.azimuthalGrid,
            skyStyle.meridian,
            skyStyle.ecliptic,
            skyStyle.constellationLines,
            skyStyle.constellationLabels,
            skyStyle.constellationBounds,
            skyStyle.starHints
        )
    }

    LaunchedEffect(hostId, engineReady, horizonProfileJson, showHorizonProfile) {
        if (!engineReady) return@LaunchedEffect
        jsSetHorizonProfile(horizonProfileJson.orEmpty(), showHorizonProfile)
    }
    LaunchedEffect(
        hostId,
        engineReady,
        mount.siteLatitudeDeg,
        mount.siteLongitudeDeg,
        timeEpochMillis
    ) {
        if (!engineReady) return@LaunchedEffect
        val latitude = mount.siteLatitudeDeg
        val longitude = mount.siteLongitudeDeg
        if (latitude != null && longitude != null) {
            val epoch = timeEpochMillis ?: mount.timeEpochMillis ?: jsNow().toLong()
            jsSetObserver(latitude, longitude, epoch.toDouble())
        } else {
            jsClearObserver()
        }
    }

    LaunchedEffect(hostId, engineReady, timeEpochMillis) {
        if (!engineReady) return@LaunchedEffect
        jsSetTime((timeEpochMillis ?: jsNow().toLong()).toDouble())
    }

    LaunchedEffect(hostId, engineReady, savedView) {
        if (!engineReady) return@LaunchedEffect
        if (latestFollowMount.value || latestPhoneFollow.value) return@LaunchedEffect
        val saved = savedView ?: return@LaunchedEffect
        withFrameNanos { }
        jsHostCall(
            "centerOnRaDec",
            "[${saved.raHours},${saved.decDegrees},0,\"${saved.frame}\"]"
        )
        jsHostCall("setFovDegrees", "[${saved.fovDegrees},0]")
    }

    LaunchedEffect(hostId, engineReady, onlineSurveyEnabled) {
        if (!engineReady) return@LaunchedEffect
        jsSetOnlineSurvey(onlineSurveyEnabled)
    }

    LaunchedEffect(hostId, engineReady, overlayRequest) {
        if (!engineReady) return@LaunchedEffect
        val request = overlayRequest
        val computation = request.computation?.takeIf { request.show && it.hasOverlay }
        if (computation == null) {
            jsHostCall("clearCurrentFovOverlay", "[]")
            jsHostCall("clearTargetFovOverlay", "[]")
            return@LaunchedEffect
        }
        val current = request.currentAnchor
        val currentArgs = current?.let { listOf(it.raHours, it.decDegrees, it.frame) }
        when (computation.mode) {
            com.indigo.mobileobservatory.astro.FovInstrumentMode.EYEPIECE -> {
                if (currentArgs == null) jsHostCall("clearCurrentFovOverlay", "[]")
                else jsHostCall("setCurrentCircleFovOverlay",
                    "[${computation.circleDeg ?: 0.0},false,${jsonString(request.currentLabel)}," +
                        "${currentArgs[0]},${currentArgs[1]},${jsonString(currentArgs[2].toString())}]")
                val target = request.targetAnchor
                jsHostCall("setTargetCircleFovOverlay",
                    "[${computation.circleDeg ?: 0.0},${jsonString(request.targetLabel)}," +
                        "${nullableAnchor(target, 0)},${nullableAnchor(target, 1)},${nullableFrame(target)}]")
            }
            com.indigo.mobileobservatory.astro.FovInstrumentMode.SENSOR -> {
                if (currentArgs == null) jsHostCall("clearCurrentFovOverlay", "[]")
                else jsHostCall("setCurrentRectFovOverlay",
                    "[${computation.rectWidthDeg ?: 0.0},${computation.rectHeightDeg ?: 0.0},false," +
                        "${jsonString(request.currentLabel)},${currentArgs[0]},${currentArgs[1]}," +
                        "${jsonString(currentArgs[2].toString())},${request.positionAngleDeg}]")
                val target = request.targetAnchor
                jsHostCall("setTargetRectFovOverlay",
                    "[${computation.rectWidthDeg ?: 0.0},${computation.rectHeightDeg ?: 0.0}," +
                        "${jsonString(request.targetLabel)},${nullableAnchor(target, 0)}," +
                        "${nullableAnchor(target, 1)},${nullableFrame(target)}]")
                val mosaic = request.mosaic.normalized()
                jsHostCall("setTargetFovRotation", "[${request.positionAngleDeg}]")
                jsHostCall("setTargetFovMosaic",
                    "[${mosaic.rows},${mosaic.columns},${mosaic.overlapPercent}," +
                        "${mosaic.showPanelNumbers},${jsonString(mosaic.traversal.name)}," +
                        "${jsonString(mosaic.startCorner.name)},${request.zoomTarget}]")
            }
        }
    }

    LaunchedEffect(hostId, engineReady, phoneFollow) {
        if (!engineReady) return@LaunchedEffect
        jsSetPhoneFollow(phoneFollow)
    }

    LaunchedEffect(hostId, engineReady, phoneFollow, phoneOrientation) {
        if (!engineReady || !phoneFollow) return@LaunchedEffect
        val sample = phoneOrientation ?: return@LaunchedEffect
        jsSetPhoneOrientation(sample.azimuthDeg, sample.altitudeDeg, sample.utcMillis.toDouble())
    }

    LaunchedEffect(
        hostId,
        engineReady,
        mount.raHours,
        mount.decDegrees,
        followMount,
        mountFocusRequest
    ) {
        if (!engineReady) return@LaunchedEffect
        jsSetFollowMount(followMount)
        val ra = mount.raHours
        val dec = mount.decDegrees
        if (ra != null && dec != null) {
            val centerRequested = mountFocusRequest != lastMountFocusRequest
            lastMountFocusRequest = mountFocusRequest
            jsSetMount(ra, dec, "Mount")
            if (followMount || centerRequested) {
                jsCenterOnRaDec(ra, dec, "JNOW")
            }
        } else {
            lastMountFocusRequest = mountFocusRequest
            jsClearMount()
        }
    }

    val exposureLabel = org.jetbrains.compose.resources.stringResource(
        if (exposure?.offlineImage == true) {
            com.indigo.mobileobservatory.remote.shared.resources.Res.string.solved_framing_offline_frame
        } else {
            com.indigo.mobileobservatory.remote.shared.resources.Res.string.solved_framing_frame
        }
    )
    LaunchedEffect(hostId, engineReady, exposure, mount.siteLatitudeDeg, mount.siteLongitudeDeg) {
        if (!engineReady || exposure == null) return@LaunchedEffect
        // Stellarium updates its observer transform on the next render. A lookAt
        // in the same turn as setObserver can center on the previous site.
        repeat(2) { withFrameNanos { } }
        jsShowExposure(exposure.raHours, exposure.decDegrees, exposure.widthDeg, exposure.heightDeg,
            exposure.positionAngleDeg, exposureLabel)
    }

    LaunchedEffect(
        hostId,
        engineReady,
        selectedTarget?.id,
        selectedTarget?.raHours,
        selectedTarget?.decDegrees,
        selectedTarget?.frame,
        focusRequest
    ) {
        if (!engineReady) return@LaunchedEffect
        if (exposure != null && focusRequest == 0) return@LaunchedEffect
        if (savedView != null && focusRequest == 0) return@LaunchedEffect
        val target = selectedTarget ?: return@LaunchedEffect
        if (target.raHours == 0.0 && target.decDegrees == 0.0) return@LaunchedEffect
        jsCenterOnRaDec(target.raHours, target.decDegrees, target.engineFrame())
    }

    Box(
        modifier = modifier
            .background(Color(0xFF02040A))
            .onGloballyPositioned { coordinates ->
                val clip = coordinates.boundsInWindow()
                val position = coordinates.positionInWindow()
                val width = clip.width / scale
                val height = clip.height / scale
                bounds = if (width > 0f && height > 0f) {
                    WasmMapBounds(
                        clipLeft = (clip.left / scale).toDouble(),
                        clipTop = (clip.top / scale).toDouble(),
                        clipWidth = width.toDouble(),
                        clipHeight = height.toDouble(),
                        frameLeft = ((position.x - clip.left) / scale).toDouble(),
                        frameTop = ((position.y - clip.top) / scale).toDouble(),
                        frameWidth = (coordinates.size.width / scale).toDouble(),
                        frameHeight = (coordinates.size.height / scale).toDouble()
                    )
                } else {
                    null
                }
            }
    ) {
        if (visible && (!engineReady || engineFailed)) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (engineFailed) unavailableLabel else loadingLabel,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

private fun nullableAnchor(anchor: ObservatoryOverlayAnchor?, index: Int): String =
    anchor?.let { if (index == 0) it.raHours.toString() else it.decDegrees.toString() } ?: "null"

private fun nullableFrame(anchor: ObservatoryOverlayAnchor?): String =
    anchor?.let { jsonString(it.jsFrame()) } ?: "null"

private fun jsonString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""
