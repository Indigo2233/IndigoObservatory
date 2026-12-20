package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.CameraCoolingChart
import com.indigo.mobileobservatory.ui.components.HistogramChart
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryBottomBar
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryFullscreenImageViewer
import com.indigo.mobileobservatory.ui.components.ObservatoryNavRail
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.ObservatoryStatusBar
import com.indigo.mobileobservatory.ui.components.ObservatoryStatusChip
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import com.indigo.mobileobservatory.ui.components.observatoryDeviceStatuses
import com.indigo.mobileobservatory.ui.components.observatoryNavigationEntries
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryNavigationActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionPhase
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspace
import com.indigo.mobileobservatory.ui.screens.ObservatoryCaptureScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryGuideScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaDetailScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryPlateSolveScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryPointingCalibrationScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryPolarSolveScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryPreparationScreen
import com.indigo.mobileobservatory.ui.screens.ObservatorySequenceScreen
import com.indigo.mobileobservatory.ui.screens.ObservatorySolarScanScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryStackScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryStarMapScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryToolsScreen
import com.indigo.mobileobservatory.ui.theme.MobileObservatoryTheme
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

private enum class RemoteToolPage {
    SEQUENCE,
    GUIDE,
    STACK,
    PLATE_SOLVE,
    POLAR_SOLVE,
    SOLAR_SCAN
}

private enum class RemoteOverlayPage {
    PREPARATION,
    POINTING_CALIBRATION
}

@Composable
fun RemoteWorkspaceApp(
    link: String? = null,
    showConnectionControls: Boolean = false,
    onClose: (() -> Unit)? = null
) {
    val controller = remember { RemoteWorkspaceController() }
    LaunchedEffect(controller, link) {
        controller.start(link)
    }
    DisposableEffect(controller) {
        onDispose { controller.close() }
    }
    SharedRemoteWorkspace(
        controller = controller,
        showConnectionControls = showConnectionControls,
        onClose = onClose
    )
}

@Composable
fun SharedRemoteWorkspace(
    controller: RemoteWorkspaceController,
    showConnectionControls: Boolean = false,
    onClose: (() -> Unit)? = null,
    redNightMode: Boolean = false
) {
    DisposableEffect(controller) {
        val observation = observeRemoteForeground(controller::setForeground, controller::releaseHeldMotion)
        onDispose { observation.dispose() }
    }
    var effectiveRedNight by remember(redNightMode) { mutableStateOf(redNightMode) }
    MobileObservatoryTheme(redNightMode = effectiveRedNight) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground
        ) {
            RemoteWorkspaceContent(
                controller = controller,
                showConnectionControls = showConnectionControls,
                onClose = onClose,
                redNightMode = effectiveRedNight,
                onToggleRedNight = { effectiveRedNight = it }
            )
        }
    }
}

@Composable
private fun RemoteWorkspaceContent(
    controller: RemoteWorkspaceController,
    showConnectionControls: Boolean,
    onClose: (() -> Unit)?,
    redNightMode: Boolean,
    onToggleRedNight: (Boolean) -> Unit
) {
    val state by controller.state.collectWorkspaceInput()
    val session = remember(state) { state.toObservatorySessionUi(includePreviews = false) }
    val authority = state.snapshot?.control?.epoch
    var workspaceName by rememberSaveable { mutableStateOf(ObservatoryWorkspace.CAPTURE.name) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var toolName by rememberSaveable { mutableStateOf<String?>(null) }
    var overlayName by rememberSaveable { mutableStateOf<String?>(null) }
    var toolOrigin by rememberSaveable { mutableStateOf<String?>(null) }
    var exposure by remember(state.connectedAtMs, authority, state.isController) {
        mutableStateOf<com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame?>(null)
    }
    var plateFile by remember(state.connectedAtMs, authority, state.isController) {
        mutableStateOf<Pair<String, String>?>(null)
    }
    var equipmentDeviceKey by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedMediaItem by remember(state.connectedAtMs, authority, state.isController) { mutableStateOf<com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem?>(null) }
    var fullscreenPreview by remember(state.connectedAtMs, authority, state.isController) { mutableStateOf<ImageBitmap?>(null) }
    val workspace = ObservatoryWorkspace.entries.firstOrNull { it.name == workspaceName }
        ?: ObservatoryWorkspace.CAPTURE
    val tool = toolName?.let { name -> RemoteToolPage.entries.firstOrNull { it.name == name } }
    val overlay = overlayName?.let { name -> RemoteOverlayPage.entries.firstOrNull { it.name == name } }
    val entries = observatoryNavigationEntries()

    fun clearTransientPages() {
        showSettings = false
        toolName = null
        overlayName = null
        selectedMediaItem = null
        fullscreenPreview = null
        toolOrigin = null
        plateFile = null
        exposure = null
        equipmentDeviceKey = null
    }

    fun selectWorkspace(next: ObservatoryWorkspace) {
        clearTransientPages()
        workspaceName = next.name
    }

    fun openTool(page: RemoteToolPage) {
        // Keep the actual caller (including a media detail selection) until Back.
        if (toolName == null) toolOrigin = workspaceName
        showSettings = false
        fullscreenPreview = null
        plateFile = null
        exposure = null
        workspaceName = ObservatoryWorkspace.TOOLS.name
        toolName = page.name
    }

    val navigation = remember(controller, state.connectedAtMs, authority, state.isController, workspace) {
        object : ObservatoryNavigationActions {
            override fun openStarMap() = selectWorkspace(ObservatoryWorkspace.STAR_MAP)
            override fun openCapture() = selectWorkspace(ObservatoryWorkspace.CAPTURE)
            override fun openMedia() = selectWorkspace(ObservatoryWorkspace.MEDIA)
            override fun openEquipment() = selectWorkspace(ObservatoryWorkspace.EQUIPMENT)
            override fun openTools() = selectWorkspace(ObservatoryWorkspace.TOOLS)
            override fun openTargetLibrary() = selectWorkspace(ObservatoryWorkspace.STAR_MAP)
            override fun openPreparation() {
                selectWorkspace(ObservatoryWorkspace.STAR_MAP)
                overlayName = RemoteOverlayPage.PREPARATION.name
            }
            override fun openPointingCalibration() {
                selectWorkspace(ObservatoryWorkspace.STAR_MAP)
                overlayName = RemoteOverlayPage.POINTING_CALIBRATION.name
            }
            override fun openPlateSolve() = openTool(RemoteToolPage.PLATE_SOLVE)
            override fun openPlateSolveFile(fileId: String, name: String) {
                openTool(RemoteToolPage.PLATE_SOLVE)
                plateFile = fileId to name
            }
            override fun openPolarSolve() = openTool(RemoteToolPage.POLAR_SOLVE)
            override fun openGuide() = openTool(RemoteToolPage.GUIDE)
            override fun openSequence() = openTool(RemoteToolPage.SEQUENCE)
            override fun openLiveStack() = openTool(RemoteToolPage.STACK)
            override fun openPostStack() = openTool(RemoteToolPage.STACK)
            override fun openSolarScan() = openTool(RemoteToolPage.SOLAR_SCAN)
            override fun openMediaItem(item: com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem) {
                selectWorkspace(ObservatoryWorkspace.MEDIA)
                selectedMediaItem = item
            }
            override fun closePage() {
                when {
                    fullscreenPreview != null -> fullscreenPreview = null
                    showSettings -> showSettings = false
                    exposure != null -> exposure = null
                    toolName != null -> {
                        workspaceName = toolOrigin ?: ObservatoryWorkspace.TOOLS.name
                        toolName = null
                        toolOrigin = null
                        plateFile = null
                    }
                    selectedMediaItem != null -> selectedMediaItem = null
                    overlayName != null -> overlayName = null
                    workspace != ObservatoryWorkspace.CAPTURE -> selectWorkspace(ObservatoryWorkspace.CAPTURE)
                }
            }
        }
    }

    val actions = remember(controller, navigation) {
        remoteObservatoryActions(controller, navigation)
    }
    ObservatoryPopupBackHandler(
        enabled = fullscreenPreview != null || selectedMediaItem != null ||
            showSettings || toolName != null || overlayName != null
    ) {
        navigation.closePage()
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val rail = maxWidth >= 600.dp || (maxWidth >= 520.dp && maxWidth > maxHeight)
        val railLabels = maxWidth >= 600.dp
        val wideLayout = maxWidth >= 600.dp
        val portrait = !rail && maxHeight >= maxWidth
        val devices = observatoryDeviceStatuses(session)
        Column(Modifier.fillMaxSize()) {
            ObservatoryStatusBar(
                devices = devices,
                redNightMode = redNightMode,
                onToggleRedNight = onToggleRedNight,
                onOpenSettings = {
                    if (state.snapshot != null) {
                        showSettings = !showSettings
                    }
                },
                onDeviceClick = { status ->
                    when (status.key) {
                        "camera", "guide", "cooler" -> selectWorkspace(ObservatoryWorkspace.CAPTURE)
                        "mount" -> {
                            selectWorkspace(ObservatoryWorkspace.EQUIPMENT)
                            equipmentDeviceKey = "mount"
                        }
                        else -> selectWorkspace(ObservatoryWorkspace.EQUIPMENT)
                    }
                }
            )
            if (state.snapshot != null) {
                ConnectionStrip(
                    state = state,
                    session = session,
                    controller = controller,
                    onClose = onClose
                )
            }
            if (state.phase == RemoteConnectionPhase.RECONNECTING) {
                Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            controller.state.collectRemote { it.message }.value ?: stringResource(Res.string.observatory_connection_reconnecting),
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        ObservatoryActionButton(
                            text = stringResource(Res.string.observatory_retry),
                            onClick = actions.control::reconnect,
                            modifier = Modifier.width(84.dp)
                        )
                    }
                }
            }

            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (rail && state.snapshot != null) {
                    ObservatoryNavRail(
                        entries = entries,
                        selectedKey = workspace.name,
                        onSelect = { key ->
                            ObservatoryWorkspace.entries.firstOrNull { it.name == key }?.let(::selectWorkspace)
                        },
                        showLabels = railLabels
                    )
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            state.snapshot == null -> RemoteDisconnectedContent(
                                state = state,
                                controller = controller,
                                showConnectionControls = showConnectionControls,
                                onClose = onClose
                            )
                            showSettings -> ScrollablePage {
                                RemoteHostSettingsPanel(
                                    state = state,
                                    snapshot = state.snapshot!!,
                                    session = session,
                                    controller = controller,
                                    onBack = { showSettings = false }
                                )
                            }
                            selectedMediaItem != null && workspace == ObservatoryWorkspace.MEDIA -> ScrollablePage {
                                val preview by controller.state.collectRemote { it.mediaPreview }
                                ObservatoryMediaDetailScreen(
                                    state = session.copy(mediaPreview = preview?.toMediaPreviewUi()),
                                    item = selectedMediaItem!!,
                                    actions = actions,
                                    onOpenFullscreen = { fullscreenPreview = it }
                                )
                            }
                            overlay != null && tool == null -> ScrollablePage {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    ObservatorySubpageHeader(
                                        title = when (overlay) {
                                            RemoteOverlayPage.PREPARATION ->
                                                stringResource(Res.string.observatory_sky_prepare)
                                            RemoteOverlayPage.POINTING_CALIBRATION ->
                                                stringResource(Res.string.observatory_sky_calibration)
                                        },
                                        onBack = { overlayName = null }
                                    )
                                    when (overlay) {
                                        RemoteOverlayPage.PREPARATION -> ObservatoryPreparationScreen(
                                            state = session,
                                            actions = actions
                                        )
                                        RemoteOverlayPage.POINTING_CALIBRATION ->
                                            ObservatoryPointingCalibrationScreen(
                                                state = session,
                                                actions = actions
                                            )
                                    }
                                }
                            }
                            workspace == ObservatoryWorkspace.TOOLS && tool == RemoteToolPage.POLAR_SOLVE ->
                                ObservatoryPolarSolveScreen(
                                    state = session, actions = actions, onSelectPreview = controller::selectStackPreview,
                                    preview = { controller.state.collectRemote { it.preview?.takeIf { frame -> frame.kind == "main" }?.bitmap }.value }
                                )
                            workspace == ObservatoryWorkspace.TOOLS && tool == RemoteToolPage.GUIDE ->
                                ObservatoryGuideScreen(
                                    state = session, actions = actions, portrait = portrait,
                                    preview = { controller.state.collectRemote { it.guidePreview?.bitmap }.value },
                                    visuals = {
                                        controller.state.collectRemote {
                                            if (it.canControl) it.snapshot?.guide?.visuals else null
                                        }.value
                                    }
                                )
                            workspace == ObservatoryWorkspace.TOOLS && tool == RemoteToolPage.SOLAR_SCAN ->
                                ObservatorySolarScanScreen(
                                    state = session, actions = actions,
                                    hasPreview = controller.state.collectRemote { it.preview?.kind == "main" }.value,
                                    onSelectPreview = controller::selectStackPreview,
                                    preview = { controller.state.collectRemote { it.preview?.takeIf { frame -> frame.kind == "main" }?.bitmap }.value }
                                )
                            workspace == ObservatoryWorkspace.TOOLS && tool != null -> ScrollablePage {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    ObservatorySubpageHeader(
                                        title = remoteToolTitle(tool),
                                        onBack = navigation::closePage
                                    )
                                    RemoteToolPageContent(
                                        page = tool,
                                        state = session,
                                        actions = actions,
                                        portrait = portrait,
                                        plateFile = plateFile,
                                        onOpenFrame = { exposure = it },
                                        onFullscreen = { fullscreenPreview = it },
                                        controller = controller
                                    )
                                }
                            }
                            else -> WorkspaceRoot(
                                workspace = workspace,
                                state = session,
                                actions = actions,
                                portrait = portrait,
                                wideLayout = wideLayout,
                                controller = controller,
                                initialEquipmentDevice = equipmentDeviceKey,
                                onEquipmentDeviceHandled = { equipmentDeviceKey = null },
                                onOpenFullscreen = { fullscreenPreview = it },
                                onSelectTool = { openTool(it) }
                            )
                        }
                        // Keep the file, edited optics and scroll position alive underneath the map.
                        if (!showSettings && tool == RemoteToolPage.PLATE_SOLVE && state.isController) {
                            exposure?.let { frame ->
                                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                                    ObservatorySubpageHeader(title = stringResource(Res.string.solved_framing_frame),
                                        onBack = { exposure = null })
                                    ObservatoryStarMapScreen(session, actions, Modifier.weight(1f), exposure = frame)
                                }
                            }
                        }
                    }
                    if (!rail && state.snapshot != null) {
                        ObservatoryBottomBar(
                            entries = entries,
                            selectedKey = workspace.name,
                            onSelect = { key ->
                                ObservatoryWorkspace.entries.firstOrNull { it.name == key }?.let(::selectWorkspace)
                            }
                        )
                    }
                }
            }
        }
        RemoteFeedbackOverlay(
            controller,
            Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .padding(top = 56.dp, start = 12.dp, end = 12.dp).zIndex(3f)
        )
        fullscreenPreview?.let { image ->
            ObservatoryFullscreenImageViewer(
                image = image,
                onDismiss = { fullscreenPreview = null },
                rotateDescription = stringResource(Res.string.observatory_rotate),
                closeDescription = stringResource(Res.string.observatory_close),
                modifier = Modifier.fillMaxSize().zIndex(2f)
            )
        }
    }
}

@Composable
private fun ScrollablePage(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        content()
        Box(Modifier.padding(bottom = 12.dp))
    }
}

@Composable
private fun WorkspaceRoot(
    workspace: ObservatoryWorkspace,
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    portrait: Boolean,
    wideLayout: Boolean,
    controller: RemoteWorkspaceController,
    initialEquipmentDevice: String?,
    onEquipmentDeviceHandled: () -> Unit,
    onOpenFullscreen: (ImageBitmap) -> Unit,
    onSelectTool: (RemoteToolPage) -> Unit
) {
    if (workspace == ObservatoryWorkspace.STAR_MAP) {
        ObservatoryStarMapScreen(
            state = state,
            actions = actions,
            modifier = Modifier.fillMaxSize().testTag("star-map-workspace")
        )
        return
    }
    key(workspace) {
        if (workspace == ObservatoryWorkspace.CAPTURE) {
            ObservatoryCaptureScreen(
                state = state,
                actions = actions,
                portrait = portrait,
                previewImageSlot = { controller.state.collectRemote { it.preview?.bitmap }.value },
                charts = { image, device ->
                    val requested = when {
                        image && device -> RemoteCameraPanel.BOTH
                        image -> RemoteCameraPanel.IMAGE
                        device -> RemoteCameraPanel.DEVICE
                        else -> null
                    }
                    if (requested != null) CameraChartRequest(controller, requested)
                },
                histogramSlot = { canvas, overlay ->
                    val histogram by controller.state.collectRemote { it.snapshot?.frames?.histogram }
                    histogram?.let {
                        val bins = remember(it.bins) { it.bins.toIntArray() }
                        HistogramChart(bins, it.maxCount, it.blackPoint, it.whitePoint, canvas, overlay)
                    }
                },
                coolingChartSlot = {
                    val history by controller.state.collectRemote { it.snapshot?.frames?.coolingHistory.orEmpty() }
                    CameraCoolingChart(history)
                },
                onOpenFullscreen = onOpenFullscreen,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            ScrollablePage {
                when (workspace) {
                    ObservatoryWorkspace.STAR_MAP -> Unit
                    ObservatoryWorkspace.CAPTURE -> Unit
                    ObservatoryWorkspace.MEDIA -> ObservatoryMediaScreen(
                        state = state,
                        actions = actions,
                        modifier = Modifier.fillMaxWidth()
                    )
                    ObservatoryWorkspace.EQUIPMENT -> ObservatoryEquipmentScreen(
                        state = state,
                        actions = actions,
                        initialDeviceKey = initialEquipmentDevice,
                        onInitialDeviceKeyConsumed = onEquipmentDeviceHandled,
                        modifier = Modifier.fillMaxWidth()
                    )
                    ObservatoryWorkspace.TOOLS -> {
                        val unavailable = buildSet {
                            if (!state.capabilities.liveStack) add("live_stack")
                            if (!state.capabilities.sequence) add("sequence")
                            if (!state.capabilities.solarScan) add("solar_scan")
                            if (!state.capabilities.plateSolve) add("plate_solve")
                            if (!state.capabilities.polarSolve) add("polar")
                            if (!state.capabilities.guide) add("guide")
                        }
                        ObservatoryToolsScreen(
                            onOpenPlateSolve = { onSelectTool(RemoteToolPage.PLATE_SOLVE) },
                            onOpenPolarAlignment = { onSelectTool(RemoteToolPage.POLAR_SOLVE) },
                            onOpenGuide = { onSelectTool(RemoteToolPage.GUIDE) },
                            onOpenPlayer = actions.navigation::openMedia,
                            showSequenceEntry = state.capabilities.sequence,
                            onOpenSequence = { onSelectTool(RemoteToolPage.SEQUENCE) },
                            onOpenStacking = { onSelectTool(RemoteToolPage.STACK) },
                            onOpenLiveStacking = { onSelectTool(RemoteToolPage.STACK) },
                            onOpenSolarScan = { onSelectTool(RemoteToolPage.SOLAR_SCAN) },
                            unavailableKeys = unavailable,
                            wideLayout = wideLayout,
                            showTitle = true,
                            scrollable = false,
                            plateSolveStatus = state.plateSolve.status.takeUnless { it.equals("IDLE", true) },
                            polarStatus = state.polarSolve.status.takeUnless { it.equals("IDLE", true) },
                            guideStatus = state.guide.status.takeIf { it.isNotBlank() },
                            sequenceStatus = state.sequence.title.takeIf { it.isNotBlank() },
                            playerStatus = state.media.total.takeIf { it > 0 }?.let {
                                stringResource(Res.string.observatory_media_items_count, it)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteToolPageContent(
    page: RemoteToolPage,
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    portrait: Boolean,
    plateFile: Pair<String, String>?,
    onOpenFrame: (com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame) -> Unit,
    onFullscreen: (ImageBitmap) -> Unit,
    controller: RemoteWorkspaceController
) {
    when (page) {
        RemoteToolPage.SEQUENCE -> ObservatorySequenceScreen(state = state, actions = actions)
        RemoteToolPage.GUIDE -> Unit // The guide workbench owns its viewport and back action.
        RemoteToolPage.STACK -> ObservatoryStackScreen(
            state = state,
            actions = actions,
            onSelectPreview = controller::selectStackPreview,
            onFullscreen = onFullscreen,
            accumulatedPreview = {
                controller.state.collectRemote { it.preview?.takeIf { frame -> frame.kind == "stack" }?.bitmap }.value
            },
            preview = { controller.state.collectRemote { it.preview?.bitmap }.value }
        )
        RemoteToolPage.PLATE_SOLVE -> ObservatoryPlateSolveScreen(
            state = state,
            actions = actions,
            initialFileId = plateFile?.first,
            initialFileName = plateFile?.second,
            onOpenFrame = onOpenFrame
        )
        RemoteToolPage.POLAR_SOLVE -> Unit // Full-height workbench above
        RemoteToolPage.SOLAR_SCAN -> Unit // Hardware preview and controls own their scroll state.
    }
}

@Composable
private fun remoteToolTitle(page: RemoteToolPage): String = stringResource(
    when (page) {
        RemoteToolPage.SEQUENCE -> Res.string.observatory_tool_sequence
        RemoteToolPage.GUIDE -> Res.string.observatory_tool_guiding
        RemoteToolPage.STACK -> Res.string.observatory_tool_live_stack
        RemoteToolPage.PLATE_SOLVE -> Res.string.observatory_tool_plate_solve
        RemoteToolPage.POLAR_SOLVE -> Res.string.observatory_tool_polar_alignment
        RemoteToolPage.SOLAR_SCAN -> Res.string.observatory_tool_solar_scan
    }
)

@Composable
private fun ConnectionStrip(
    state: RemoteUiState,
    session: ObservatorySessionUi,
    controller: RemoteWorkspaceController,
    onClose: (() -> Unit)?
) {
    val control = session.control
    val tone = when {
        !session.connected -> ObservatoryButtonTone.WARNING
        session.role == com.indigo.mobileobservatory.ui.model.ObservatoryRole.VIEW ->
            ObservatoryButtonTone.NEUTRAL
        session.control.isController -> ObservatoryButtonTone.GOOD
        else -> ObservatoryButtonTone.WARNING
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column {
            // Keep emergency stop outside the horizontally scrollable connection controls.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("靛空台", style = MaterialTheme.typography.titleSmall)
                    ObservatoryStatusChip(session.controlSummary, tone = tone)
                    if (state.role == RemoteWorkspaceRole.CONTROL) {
                        when {
                            control.canRelease -> ObservatoryActionButton(
                                text = stringResource(Res.string.observatory_settings_release),
                                onClick = { controller.releaseControl() },
                                enabled = !state.controlBusy,
                                tone = ObservatoryButtonTone.WARNING,
                                modifier = Modifier.width(112.dp)
                            )
                            control.canTakeover -> ObservatoryActionButton(
                                text = stringResource(Res.string.observatory_settings_takeover),
                                onClick = { controller.claimControl(takeover = true) },
                                enabled = !state.controlBusy,
                                tone = ObservatoryButtonTone.WARNING,
                                modifier = Modifier.width(112.dp)
                            )
                            control.canClaim -> ObservatoryActionButton(
                                text = stringResource(Res.string.observatory_settings_claim),
                                onClick = { controller.claimControl(takeover = false) },
                                enabled = !state.controlBusy,
                                tone = ObservatoryButtonTone.PRIMARY,
                                modifier = Modifier.width(112.dp)
                            )
                        }
                    }
                    if (onClose != null) {
                        ObservatoryActionButton(
                            text = stringResource(Res.string.observatory_back),
                            onClick = onClose,
                            modifier = Modifier.width(80.dp)
                        )
                    }
                }
                if (session.canControl) {
                    ObservatoryActionButton(
                        text = "STOP",
                        onClick = { controller.sendCommand(RemoteCommands.mountStop()) },
                        tone = ObservatoryButtonTone.DANGER,
                        modifier = Modifier.width(76.dp).testTag("global-stop")
                    )
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(ObservatoryTheme.colors.hairline)
                    .padding(top = 1.dp)
            )
        }
    }
}

@Composable
private fun RemoteFeedbackOverlay(controller: RemoteWorkspaceController, modifier: Modifier) {
    val feedback by controller.state.collectRemote { it.feedback }
    val current = feedback ?: return
    LaunchedEffect(current) {
        delay(4_000)
        if (controller.state.value.feedback == current) controller.clearFeedback()
    }
    Box(modifier) { FeedbackStrip(current.ok, current.message, controller::clearFeedback) }
}

@Composable
private fun FeedbackStrip(ok: Boolean, message: String, onDismiss: () -> Unit) {
    val tone = if (ok) ObservatoryButtonTone.GOOD else ObservatoryButtonTone.DANGER
    val color = com.indigo.mobileobservatory.ui.components.observatoryToneColor(tone)
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 3.dp,
        shadowElevation = 3.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                message,
                color = color,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_close),
                onClick = onDismiss,
                modifier = Modifier.width(76.dp)
            )
        }
    }
}

@Composable
private fun RemoteDisconnectedContent(
    state: RemoteUiState,
    controller: RemoteWorkspaceController,
    showConnectionControls: Boolean,
    onClose: (() -> Unit)?
) {
    Box(
        modifier = Modifier.fillMaxSize().padding(18.dp),
        contentAlignment = Alignment.Center
    ) {
        ObservatoryCard(
            title = when (state.phase) {
                RemoteConnectionPhase.CONNECTING -> stringResource(Res.string.observatory_connection_connecting)
                RemoteConnectionPhase.ERROR -> stringResource(Res.string.observatory_connection_error)
                RemoteConnectionPhase.STOPPED -> stringResource(Res.string.observatory_connection_stopped)
                RemoteConnectionPhase.RECONNECTING -> stringResource(Res.string.observatory_connection_reconnecting)
                RemoteConnectionPhase.CONNECTED -> stringResource(Res.string.observatory_connection_waiting)
            }
        ) {
            Text(
                controller.state.collectRemote { it.message }.value ?: stringResource(
                    when (state.phase) {
                        RemoteConnectionPhase.CONNECTING ->
                            Res.string.observatory_connection_connecting_hint
                        RemoteConnectionPhase.ERROR ->
                            Res.string.observatory_connection_error_hint
                        RemoteConnectionPhase.STOPPED ->
                            Res.string.observatory_connection_stopped_hint
                        else -> Res.string.observatory_connection_waiting_hint
                    }
                ),
                color = if (state.phase == RemoteConnectionPhase.ERROR) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth()
            )
            if (state.phase == RemoteConnectionPhase.ERROR ||
                state.phase == RemoteConnectionPhase.RECONNECTING
            ) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_reconnect),
                    onClick = controller::reconnect,
                    tone = ObservatoryButtonTone.PRIMARY,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (showConnectionControls && onClose != null) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_disconnect_return),
                    onClick = {
                        controller.disconnect()
                        onClose()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            state.baseUrl?.let { baseUrl ->
                Text(
                    "${stringResource(Res.string.observatory_connection_host)}：$baseUrl",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}


@Composable
private fun CameraChartRequest(controller: RemoteWorkspaceController, panel: RemoteCameraPanel) {
    DisposableEffect(controller, panel) {
        controller.requestCameraPanel(panel)
        onDispose { controller.requestCameraPanel(null) }
    }
}
