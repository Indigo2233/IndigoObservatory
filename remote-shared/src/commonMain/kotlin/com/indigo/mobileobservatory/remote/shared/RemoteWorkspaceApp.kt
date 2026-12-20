package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.LocalPreviewFocusMeter
import com.indigo.mobileobservatory.ui.components.CameraCoolingChart
import com.indigo.mobileobservatory.ui.components.HistogramChart
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryWorkspaceFrame
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryFullscreenImageViewer
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.ObservatoryStatusBar
import com.indigo.mobileobservatory.ui.components.ObservatoryStatusChip
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import com.indigo.mobileobservatory.ui.components.observatoryDeviceStatuses
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspace
import com.indigo.mobileobservatory.ui.navigation.ObservatoryDestination
import com.indigo.mobileobservatory.ui.screens.SolarTab
import com.indigo.mobileobservatory.stacking.StackMode
import com.indigo.mobileobservatory.ui.screens.ObservatoryCaptureScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentSettingsHost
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
import com.indigo.mobileobservatory.ui.screens.starMapConnectedOptics
import com.indigo.mobileobservatory.ui.screens.ObservatoryTargetLibraryDialog
import com.indigo.mobileobservatory.ui.screens.ObservatoryToolsScreen
import com.indigo.mobileobservatory.ui.theme.MobileObservatoryTheme
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

typealias RemoteEditorSlot = @Composable (RemoteWorkspaceController, ObservatoryMediaItem, () -> Unit) -> Unit
val LocalRemoteEditorSlot = staticCompositionLocalOf<RemoteEditorSlot?> { null }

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
    val postStackAvailable = LocalRemotePostStackSlot.current != null
    val editor = LocalRemoteEditorSlot.current
    val session = remember(state, postStackAvailable, editor != null) {
        val model = state.toObservatorySessionUi(includePreviews = false)
        model.copy(media = model.media.copy(
            canPostStack = postStackAvailable && state.canControl,
            canEdit = editor != null && state.canControl,
            postStackKinds = setOf("SER", "PSER")
        ))
    }
    val authority = state.snapshot?.control?.epoch
    // The state holder is scoped to a single grant, outside Android saved instance state.
    key(controller, state.connectedAtMs, authority, state.isController) {
        val focusMeter = controller.focusMeter.takeIf {
            state.canControl && state.snapshot?.supports("camera.preview.focus") == true
        }
        val equipmentSettingsHost = rememberRemoteEquipmentSettingsHost(controller)
        CompositionLocalProvider(LocalSaveableStateRegistry provides null, LocalPreviewFocusMeter provides focusMeter) {
            val savedPages = rememberSaveableStateHolder()
            val navigation = remember {
                RemoteWorkspaceNavigation(
                    discardPage = { savedPages.removeState("page-$it") },
                    leavePage = controller::releaseHeldMotion
                )
            }
            val actions = remember(navigation) { remoteObservatoryActions(controller, navigation) }
            val stack = navigation.stack
            val page = stack.pages.lastOrNull()
            val screenKey = if (stack.current == null) "workspace-${stack.workspace.name}" else "page-${page?.id}"
            ObservatoryPopupBackHandler(
                enabled = navigation.fullscreen != null || stack.canGoBack,
                onBack = navigation::closePage
            )
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                ObservatoryWorkspaceFrame(
                    workspace = stack.workspace,
                    onSelect = navigation::select,
                    showNavigation = state.snapshot != null
                ) { portrait, wideLayout, _ ->
                    ObservatoryStatusBar(
                        devices = observatoryDeviceStatuses(session),
                        redNightMode = redNightMode,
                        onToggleRedNight = onToggleRedNight,
                        onOpenSettings = { if (state.snapshot != null) navigation.toggleSettings() },
                        onDeviceClick = { status ->
                            when (status.key) {
                                "guide" -> navigation.openGuide()
                                "camera", "cooler" -> navigation.openCapture()
                                else -> navigation.openDevice(remoteEquipmentDeviceKey(status.key))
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

                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        savedPages.SaveableStateProvider(screenKey) {
                            val destination = stack.current
                            when {
                                state.snapshot == null -> RemoteDisconnectedContent(
                                    state = state,
                                    controller = controller,
                                    showConnectionControls = showConnectionControls,
                                    onClose = onClose
                                )
                                destination == ObservatoryDestination.SETTINGS -> ScrollablePage {
                                    RemoteHostSettingsPanel(
                                        state = state,
                                        snapshot = state.snapshot!!,
                                        session = session,
                                        controller = controller,
                                        onBack = navigation::closePage
                                    )
                                }
                                destination == ObservatoryDestination.TARGETS ->
                                    ObservatoryTargetLibraryDialog(
                                        targets = session.targets.catalog,
                                        selectedId = session.targets.selected?.id,
                                        showSequenceActions = session.canControl && session.capabilities.sequence,
                                        onSelect = { target ->
                                            if (session.canControl) actions.mount.selectTarget(target)
                                            navigation.closePage()
                                        },
                                        onAddToSequence = actions.tasks::addToSequence,
                                        onDismiss = navigation::closePage
                                    )
                                destination == ObservatoryDestination.PLAYER && page?.category == "edit" &&
                                    editor != null -> editor(controller, checkNotNull(navigation.item), navigation::closePage)
                                destination == ObservatoryDestination.PLAYER -> ScrollablePage {
                                    DisposableEffect(page?.id) { onDispose { controller.clearMediaPreview() } }
                                    val preview by controller.state.collectRemote { it.mediaPreview }
                                    ObservatoryMediaDetailScreen(
                                        state = session.copy(mediaPreview = preview?.toMediaPreviewUi()),
                                        item = checkNotNull(navigation.item),
                                        actions = actions,
                                        onOpenFullscreen = { navigation.fullscreen = it }
                                    )
                                }
                                destination == ObservatoryDestination.PREPARATION ||
                                    destination == ObservatoryDestination.POINTING_SETUP -> ScrollablePage {
                                    val preparation = destination == ObservatoryDestination.PREPARATION
                                    ObservatorySubpageHeader(
                                        title = stringResource(if (preparation) Res.string.observatory_sky_prepare
                                            else Res.string.observatory_sky_calibration),
                                        onBack = navigation::closePage
                                    )
                                    if (preparation) ObservatoryPreparationScreen(session, actions)
                                    else ObservatoryPointingCalibrationScreen(session, actions)
                                }
                                destination == ObservatoryDestination.SOLVED_FRAMING -> Column(Modifier.fillMaxSize()) {
                                    ObservatorySubpageHeader(title = stringResource(Res.string.solved_framing_frame),
                                        onBack = navigation::closePage)
                                    ObservatoryStarMapScreen(
                                        state = session,
                                        actions = actions,
                                        modifier = Modifier.weight(1f),
                                        exposure = navigation.exposure,
                                        optics = session.starMapConnectedOptics(
                                            stringResource(Res.string.connected_camera_sensor)
                                        )
                                    )
                                }
                                destination == ObservatoryDestination.POLAR_ALIGNMENT ->
                                    ObservatoryPolarSolveScreen(
                                        state = session, actions = actions, onSelectPreview = controller::selectStackPreview,
                                        preview = { controller.state.collectRemote { it.preview?.takeIf { frame -> frame.kind == "main" }?.bitmap }.value }
                                    )
                                destination == ObservatoryDestination.GUIDE ->
                                    ObservatoryGuideScreen(
                                        state = session, actions = actions, portrait = portrait,
                                        preview = { controller.state.collectRemote { it.guidePreview?.bitmap }.value },
                                        visuals = {
                                            controller.state.collectRemote {
                                                if (it.canControl) it.snapshot?.guide?.visuals else null
                                            }.value
                                        }
                                    )
                                destination == ObservatoryDestination.SOLAR_SCAN ->
                                    ObservatorySolarScanScreen(
                                        selectedTab = SolarTab.entries.firstOrNull { it.name == page?.category } ?: SolarTab.HARDWARE,
                                        onTabSelected = { tab -> page?.let { navigation.selectSolarTab(it.id, tab) } },
                                        state = session, actions = actions,
                                        hasPreview = controller.state.collectRemote { it.preview?.kind == "main" }.value,
                                        onSelectPreview = controller::selectStackPreview,
                                        preview = { controller.state.collectRemote { it.preview?.takeIf { frame -> frame.kind == "main" }?.bitmap }.value }
                                    )
                                destination == ObservatoryDestination.STACK &&
                                    page?.argument == StackMode.PLANETARY.name -> {
                                    val source = navigation.item
                                    key(source?.id) {
                                        RemotePostStackEntry(
                                            controller = controller, state = session, onBack = navigation::closePage,
                                            sourceFileId = source?.id, sourceName = source?.name, sourceItem = source,
                                            origin = when {
                                                source == null -> RemotePostStackOrigin.TOOL
                                                stack.pages.dropLast(1).lastOrNull()?.destination == ObservatoryDestination.PLAYER ->
                                                    RemotePostStackOrigin.MEDIA_DETAIL
                                                else -> RemotePostStackOrigin.MEDIA
                                            }
                                        )
                                    }
                                }
                                destination != null -> ScrollablePage {
                                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                        ObservatorySubpageHeader(
                                            title = remoteToolTitle(destination),
                                            onBack = navigation::closePage
                                        )
                                        RemoteToolPageContent(
                                            page = destination,
                                            state = session,
                                            actions = actions,
                                            plateFile = page?.argument?.let { it to page.category.orEmpty() },
                                            onOpenFrame = navigation::showFraming,
                                            onFullscreen = { navigation.fullscreen = it },
                                            controller = controller
                                        )
                                    }
                                }
                                else -> WorkspaceRoot(
                                    workspace = stack.workspace,
                                    state = session,
                                    actions = actions,
                                    portrait = portrait,
                                    wideLayout = wideLayout,
                                    controller = controller,
                                    equipmentSettingsHost = equipmentSettingsHost,
                                    initialEquipmentDevice = navigation.equipmentKey,
                                    onEquipmentDeviceHandled = { navigation.equipmentKey = null },
                                    onOpenFullscreen = { navigation.fullscreen = it },
                                    onOpenSolarReconstruction = navigation::openSolarReconstruction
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
                navigation.fullscreen?.let { image ->
                    ObservatoryFullscreenImageViewer(
                        image = image,
                        onDismiss = { navigation.fullscreen = null },
                        rotateDescription = stringResource(Res.string.observatory_rotate),
                        closeDescription = stringResource(Res.string.observatory_close),
                        modifier = Modifier.fillMaxSize().zIndex(2f)
                    )
                }
            }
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
    equipmentSettingsHost: ObservatoryEquipmentSettingsHost,
    initialEquipmentDevice: String?,
    onEquipmentDeviceHandled: () -> Unit,
    onOpenFullscreen: (ImageBitmap) -> Unit,
    onOpenSolarReconstruction: () -> Unit
) {
    if (workspace == ObservatoryWorkspace.STAR_MAP) {
        ObservatoryStarMapScreen(
            state = state,
            actions = actions,
            modifier = Modifier.fillMaxSize().testTag("star-map-workspace"),
            optics = state.starMapConnectedOptics(
                stringResource(Res.string.connected_camera_sensor)
            )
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
                onOpenSolarReconstruction = onOpenSolarReconstruction,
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
                        deviceSettingsHost = equipmentSettingsHost,
                        initialDeviceKey = initialEquipmentDevice,
                        onInitialDeviceKeyConsumed = onEquipmentDeviceHandled,
                        modifier = Modifier.fillMaxWidth()
                    )
                    ObservatoryWorkspace.TOOLS -> {
                        val unavailable = buildSet {
                            // The Tools route carries no Host file, so only the local slot is required.
                            if (LocalRemotePostStackSlot.current == null) add("post_stack")
                            if (!state.capabilities.liveStack) add("live_stack")
                            if (!state.capabilities.sequence) add("sequence")
                            if (!state.capabilities.solarScan) add("solar_scan")
                            if (!state.capabilities.plateSolve) add("plate_solve")
                            if (!state.capabilities.polarSolve) add("polar")
                            if (!state.capabilities.guide) add("guide")
                        }
                        ObservatoryToolsScreen(
                            onOpenPlateSolve = actions.navigation::openPlateSolve,
                            onOpenPolarAlignment = actions.navigation::openPolarSolve,
                            onOpenGuide = actions.navigation::openGuide,
                            onOpenPlayer = actions.navigation::openMedia,
                            showSequenceEntry = state.capabilities.sequence,
                            onOpenSequence = actions.navigation::openSequence,
                            onOpenStacking = actions.navigation::openPostStack,
                            onOpenLiveStacking = actions.navigation::openLiveStack,
                            onOpenSolarScan = actions.navigation::openSolarScan,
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
    page: ObservatoryDestination,
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    plateFile: Pair<String, String>?,
    onOpenFrame: (com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame) -> Unit,
    onFullscreen: (ImageBitmap) -> Unit,
    controller: RemoteWorkspaceController
) {
    when (page) {
        ObservatoryDestination.SEQUENCE -> ObservatorySequenceScreen(state = state, actions = actions)
        ObservatoryDestination.STACK -> ObservatoryStackScreen(
            state = state,
            actions = actions,
            onSelectPreview = controller::selectStackPreview,
            onFullscreen = onFullscreen,
            accumulatedPreview = {
                controller.state.collectRemote { it.preview?.takeIf { frame -> frame.kind == "stack" }?.bitmap }.value
            },
            preview = { controller.state.collectRemote { it.preview?.bitmap }.value }
        )
        ObservatoryDestination.PLATE_SOLVE -> ObservatoryPlateSolveScreen(
            state = state,
            actions = actions,
            initialFileId = plateFile?.first,
            initialFileName = plateFile?.second,
            onOpenFrame = onOpenFrame
        )
        else -> error("Unsupported tool: $page")
    }
}

@Composable
private fun remoteToolTitle(page: ObservatoryDestination): String = stringResource(
    when (page) {
        ObservatoryDestination.SEQUENCE -> Res.string.observatory_tool_sequence
        ObservatoryDestination.GUIDE -> Res.string.observatory_tool_guiding
        ObservatoryDestination.STACK -> Res.string.observatory_tool_live_stack
        ObservatoryDestination.PLATE_SOLVE -> Res.string.observatory_tool_plate_solve
        ObservatoryDestination.POLAR_ALIGNMENT -> Res.string.observatory_tool_polar_alignment
        ObservatoryDestination.SOLAR_SCAN -> Res.string.observatory_tool_solar_scan
        else -> error("Unsupported tool: $page")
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
