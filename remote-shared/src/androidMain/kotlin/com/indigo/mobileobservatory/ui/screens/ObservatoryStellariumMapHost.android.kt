package com.indigo.mobileobservatory.ui.screens

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.webkit.WebViewAssetLoader
import com.indigo.mobileobservatory.remote.shared.AndroidRemotePlatformRuntime
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.observatory_sky_loading
import com.indigo.mobileobservatory.remote.shared.resources.observatory_sky_unavailable
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import org.jetbrains.compose.resources.stringResource

private const val STELLARIUM_ASSET_URL =
    "https://appassets.androidplatform.net/assets/stellarium/index.html?landscape=0"
private const val STELLARIUM_BRIDGE_NAME = "AndroidStarMap"

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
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
    val creationContext = LocalContext.current
    val assetsContext = AndroidRemotePlatformRuntime.contextOrNull() ?: creationContext
    val loadingLabel = stringResource(Res.string.observatory_sky_loading)
    val unavailableLabel = stringResource(Res.string.observatory_sky_unavailable)
    val ready = remember { mutableStateOf(false) }
    val failed = remember { mutableStateOf(false) }
    val latestSelection = rememberUpdatedState(onSelection)
    val latestVisible = rememberUpdatedState(visible)
    val latestBlankTap = rememberUpdatedState(onBlankTap)
    val latestFollowMountChanged = rememberUpdatedState(onFollowMountChanged)
    val latestPhoneFollowChanged = rememberUpdatedState(onPhoneFollowChanged)
    val latestViewChanged = rememberUpdatedState(onViewChanged)
    val latestFollowMount = rememberUpdatedState(followMount)
    val latestPhoneFollow = rememberUpdatedState(phoneFollow)
    var lastMountFocusRequest by remember { mutableStateOf(0) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    val bridge = remember {
        AndroidStellariumBridge(
            onReady = {
                failed.value = false
                ready.value = true
            },
            onError = {
                ready.value = false
                failed.value = true
            },
            onSelection = { payload ->
                parseObservatorySkySelection(payload)?.let { latestSelection.value(it) }
            },
            onBlankTap = { latestBlankTap.value() },
            onFollowMountChanged = { latestFollowMountChanged.value(it) },
            onPhoneFollowChanged = { latestPhoneFollowChanged.value(it) },
            onViewChanged = { payload ->
                parseObservatoryMapView(payload)?.let { latestViewChanged.value(it) }
            }
        )
    }
    val hipsCache = remember(assetsContext) { AndroidStarMapRuntime.tileCache(assetsContext) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, webView) {
        val view = webView
        if (view == null) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> if (latestVisible.value) view.onResume()
                    Lifecycle.Event.ON_PAUSE -> view.onPause()
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                view.onPause()
            }
        }
    }

    LaunchedEffect(webView, visible) {
        val view = webView ?: return@LaunchedEffect
        view.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        view.importantForAccessibility = if (visible) {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        if (visible) view.onResume() else view.onPause()
    }

    LaunchedEffect(webView, ready.value, skyStyle, atmosphereVisible, landscapeVisible) {
        if (!ready.value) return@LaunchedEffect
        val view = webView ?: return@LaunchedEffect
        view.evaluateJavascript(
            "window.MercStarMap && window.MercStarMap.setLandscapeVisible(" +
                "${landscapeVisible.toString().lowercase()});" +
                "window.MercStarMap && window.MercStarMap.setAtmosphereVisible(" +
                "${atmosphereVisible.toString().lowercase()});" +
                "window.MercStarMap && window.MercStarMap.setOnlineSurveyEnabled(${onlineSurveyEnabled});" +
                "window.MercStarMap && window.MercStarMap.setSkyAppearance(" +
                "${skyStyle.equatorialGrid},${skyStyle.azimuthalGrid},${skyStyle.meridian}," +
                "${skyStyle.ecliptic},${skyStyle.constellationLines},${skyStyle.constellationLabels}," +
                "${skyStyle.constellationBounds},${skyStyle.starHints});",
            null
        )
    }

    LaunchedEffect(webView, ready.value, horizonProfileJson, showHorizonProfile) {
        if (!ready.value) return@LaunchedEffect
        val view = webView ?: return@LaunchedEffect
        val payload = if (horizonProfileJson.isNullOrBlank()) {
            "null"
        } else {
            org.json.JSONObject.quote(horizonProfileJson)
        }
        view.evaluateJavascript(
            "window.MercStarMap && window.MercStarMap.setHorizonProfile(" +
                "$payload,${showHorizonProfile.toString().lowercase()});",
            null
        )
    }
    LaunchedEffect(
        webView,
        ready.value,
        mount.siteLatitudeDeg,
        mount.siteLongitudeDeg,
        timeEpochMillis
    ) {
        if (!ready.value) return@LaunchedEffect
        val view = webView ?: return@LaunchedEffect
        val latitude = mount.siteLatitudeDeg
        val longitude = mount.siteLongitudeDeg
        if (latitude != null && longitude != null) {
            val epoch = timeEpochMillis ?: mount.timeEpochMillis ?: System.currentTimeMillis()
            view.evaluateJavascript(
                "window.MercStarMap && window.MercStarMap.setObserver($latitude,$longitude,$epoch);",
                null
            )
        } else {
            view.evaluateJavascript("window.MercStarMap && window.MercStarMap.clearObserver();", null)
        }
    }

    LaunchedEffect(
        webView,
        ready.value,
        mount.raHours,
        mount.decDegrees,
        followMount,
        mountFocusRequest
    ) {
        if (!ready.value) return@LaunchedEffect
        val view = webView ?: return@LaunchedEffect
        val ra = mount.raHours
        val dec = mount.decDegrees
        if (ra != null && dec != null) {
            val centerRequested = mountFocusRequest != lastMountFocusRequest
            lastMountFocusRequest = mountFocusRequest
            view.evaluateJavascript(
                "window.MercStarMap && window.MercStarMap.setMountCoordinates($ra,$dec,\"Mount\");",
                null
            )
            if (followMount || centerRequested) {
                view.evaluateJavascript(
                    "window.MercStarMap && window.MercStarMap.centerOnRaDec($ra,$dec,1,\"JNOW\");",
                    null
                )
            }
        } else {
            lastMountFocusRequest = mountFocusRequest
            view.evaluateJavascript(
                "window.MercStarMap && window.MercStarMap.clearMountCoordinates();",
                null
            )
        }
    }

    val exposureLabel = org.jetbrains.compose.resources.stringResource(
        if (exposure?.offlineImage == true) {
            com.indigo.mobileobservatory.remote.shared.resources.Res.string.solved_framing_offline_frame
        } else {
            com.indigo.mobileobservatory.remote.shared.resources.Res.string.solved_framing_frame
        }
    )
    LaunchedEffect(webView, ready.value, exposure) {
        val frame = exposure ?: return@LaunchedEffect
        if (!ready.value) return@LaunchedEffect
        val label = org.json.JSONObject.quote(exposureLabel)
        val span = maxOf(frame.widthDeg, frame.heightDeg) * 1.5
        val anchor = "${frame.raHours},${frame.decDegrees}"
        webView?.evaluateJavascript(
            "if(window.MercStarMap){MercStarMap.setFollowMount(false);" +
                "MercStarMap.centerOnRaDec($anchor,0,'ICRF');MercStarMap.setFovDegrees($span,0);" +
                "MercStarMap.setCurrentRectFovOverlay(${frame.widthDeg},${frame.heightDeg}," +
                "false,$label,$anchor,'ICRF',${frame.positionAngleDeg});}", null
        )
    }

    LaunchedEffect(webView, ready.value, onlineSurveyEnabled) {
        if (!ready.value) return@LaunchedEffect
        webView?.evaluateJavascript(
            "window.MercStarMap && window.MercStarMap.setOnlineSurveyEnabled($onlineSurveyEnabled);",
            null
        )
    }

    LaunchedEffect(webView, ready.value, timeEpochMillis) {
        if (!ready.value) return@LaunchedEffect
        val epoch = timeEpochMillis ?: System.currentTimeMillis()
        webView?.evaluateJavascript(
            "window.MercStarMap && window.MercStarMap.setTime($epoch);",
            null
        )
    }

    LaunchedEffect(webView, ready.value, overlayRequest) {
        if (!ready.value) return@LaunchedEffect
        StarMapOverlayBridge.scripts(overlayRequest).forEach { script ->
            webView?.evaluateJavascript(script, null)
        }
    }

    LaunchedEffect(webView, ready.value, phoneFollow) {
        if (!ready.value) return@LaunchedEffect
        webView?.evaluateJavascript(
            "window.MercStarMap && window.MercStarMap.setPhoneFollow($phoneFollow);",
            null
        )
    }

    LaunchedEffect(webView, ready.value, phoneOrientation) {
        if (!ready.value || !phoneFollow) return@LaunchedEffect
        val sample = phoneOrientation ?: return@LaunchedEffect
        webView?.evaluateJavascript(
            "window.MercStarMap && window.MercStarMap.setPhoneOrientation(" +
                "${sample.azimuthDeg},${sample.altitudeDeg},${sample.utcMillis});",
            null
        )
    }

    LaunchedEffect(
        webView,
        ready.value,
        savedView
    ) {
        val view = webView ?: return@LaunchedEffect
        val saved = savedView ?: return@LaunchedEffect
        if (!ready.value) return@LaunchedEffect
        if (latestFollowMount.value || latestPhoneFollow.value) return@LaunchedEffect
        view.evaluateJavascript(
            "window.MercStarMap && (function(){" +
                "MercStarMap.centerOnRaDec(${saved.raHours},${saved.decDegrees},0,\"${saved.frame}\");" +
                "MercStarMap.setFovDegrees(${saved.fovDegrees},0);" +
                "})();",
            null
        )
    }

    LaunchedEffect(
        webView,
        ready.value,
        selectedTarget?.id,
        selectedTarget?.raHours,
        selectedTarget?.decDegrees,
        selectedTarget?.frame,
        focusRequest
    ) {
        if (!ready.value) return@LaunchedEffect
        if (savedView != null && focusRequest == 0) return@LaunchedEffect
        val view = webView ?: return@LaunchedEffect
        if (exposure != null && focusRequest == 0) return@LaunchedEffect
        val target = selectedTarget ?: return@LaunchedEffect
        if (target.raHours == 0.0 && target.decDegrees == 0.0) return@LaunchedEffect
        view.evaluateJavascript(
            "window.MercStarMap && window.MercStarMap.centerOnRaDec(" +
                "${target.raHours},${target.decDegrees},1,\"${target.engineFrame()}\");",
            null
        )
    }

    Box(modifier = modifier.background(Color(0xFF02040A))) {
        AndroidView<View>(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                val mapView = try {
                    WebView(viewContext)
                } catch (_: RuntimeException) {
                    null
                } catch (_: LinkageError) {
                    null
                }
                if (mapView == null) {
                    failed.value = true
                    return@AndroidView View(viewContext)
                }
                val assetLoader = WebViewAssetLoader.Builder()
                    .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(assetsContext))
                    .addPathHandler("/hips/", hipsCache.pathHandler())
                    .build()
                mapView.apply {
                    setBackgroundColor(android.graphics.Color.BLACK)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    addJavascriptInterface(bridge, STELLARIUM_BRIDGE_NAME)
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView,
                            request: WebResourceRequest
                        ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

                        override fun onReceivedError(
                            view: WebView,
                            request: WebResourceRequest,
                            error: WebResourceError
                        ) {
                            if (request.isForMainFrame) {
                                ready.value = false
                                failed.value = true
                            }
                        }

                        override fun onReceivedHttpError(
                            view: WebView,
                            request: WebResourceRequest,
                            errorResponse: WebResourceResponse
                        ) {
                            if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                                ready.value = false
                                failed.value = true
                            }
                        }

                        override fun onRenderProcessGone(
                            view: WebView,
                            detail: RenderProcessGoneDetail
                        ): Boolean {
                            if (webView === view) webView = null
                            ready.value = false
                            failed.value = true
                            runCatching { view.destroy() }
                            return true
                        }
                    }
                    var pageLoaded = false
                    doOnLayout { laidOutView ->
                        if (pageLoaded || !laidOutView.isAttachedToWindow) return@doOnLayout
                        pageLoaded = true
                        laidOutView.post {
                            if (laidOutView.isAttachedToWindow && webView === laidOutView) {
                                (laidOutView as WebView).loadUrl(STELLARIUM_ASSET_URL)
                            }
                        }
                    }
                }
                webView = mapView
                mapView
            },
            onRelease = { released ->
                if (webView === released) webView = null
                (released as? WebView)?.let(::destroyStellariumWebView)
            }
        )
        if (visible && (!ready.value || failed.value)) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color(0xFF02040A)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (failed.value) unavailableLabel else loadingLabel,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

private class AndroidStellariumBridge(
    private val onReady: () -> Unit,
    private val onError: (String) -> Unit,
    private val onSelection: (String) -> Unit,
    private val onBlankTap: () -> Unit,
    private val onFollowMountChanged: (Boolean) -> Unit,
    private val onPhoneFollowChanged: (Boolean) -> Unit,
    private val onViewChanged: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastTargetKey: String? = null

    @JavascriptInterface
    fun onEngineReady(@Suppress("UNUSED_PARAMETER") value: String) {
        mainHandler.post(onReady)
    }

    @JavascriptInterface
    fun onEngineError(message: String) {
        mainHandler.post { onError(message) }
    }

    @JavascriptInterface
    fun onTargetSelected(payload: String) = readTarget(payload)

    @JavascriptInterface
    fun onTargetUpdated(payload: String) = readTarget(payload)

    @JavascriptInterface
    fun onBlankTapped(@Suppress("UNUSED_PARAMETER") value: String) {
        mainHandler.post(onBlankTap)
    }

    @JavascriptInterface
    fun onViewChanged(payload: String) {
        mainHandler.post { onViewChanged(payload) }
    }

    @JavascriptInterface
    fun onFollowMountChanged(value: String) {
        mainHandler.post { onFollowMountChanged(value.equals("true", ignoreCase = true)) }
    }

    @JavascriptInterface
    fun onPhoneFollowChanged(value: String) {
        mainHandler.post { onPhoneFollowChanged(value.equals("true", ignoreCase = true)) }
    }

    private fun readTarget(payload: String) {
        val selection = parseObservatorySkySelection(payload) ?: return
        val key = "${selection.name}|${selection.raHours}|${selection.decDegrees}|${selection.frame}"
        if (key == lastTargetKey) return
        lastTargetKey = key
        mainHandler.post { onSelection(payload) }
    }
}

private fun destroyStellariumWebView(view: WebView) {
    runCatching { view.removeJavascriptInterface(STELLARIUM_BRIDGE_NAME) }
    runCatching { view.stopLoading() }
    runCatching { view.destroy() }
}
