package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.components.WorkspacePopupHost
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilterChip
import com.indigo.mobileobservatory.ui.screens.HostAuxiliaryPushTo
import com.indigo.mobileobservatory.ui.screens.HostCenterProgress
import com.indigo.mobileobservatory.ui.screens.rememberCenterDetails
import com.indigo.mobileobservatory.ui.screens.AuxiliaryGuideActions
import com.indigo.mobileobservatory.ui.screens.rememberHostCentering
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.indigo.mobileobservatory.quality.LocalFocusField
import com.indigo.mobileobservatory.quality.LocalInspectionForeground
import com.indigo.mobileobservatory.quality.LocalStarWorkspace
import com.indigo.mobileobservatory.quality.StarWorkspace
import com.indigo.mobileobservatory.quality.StarWorkspaceLayer
import com.indigo.mobileobservatory.ui.components.CameraCoolingChart
import com.indigo.mobileobservatory.ui.components.HistogramChart
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryWorkspaceFrame
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryFullscreenImageViewer
import com.indigo.mobileobservatory.ui.components.ObservatoryFullHeightPage
import com.indigo.mobileobservatory.ui.components.ObservatoryScrollablePage
import com.indigo.mobileobservatory.ui.components.ObservatoryStatusBar
import com.indigo.mobileobservatory.ui.components.ObservatoryStatusChip
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import com.indigo.mobileobservatory.ui.components.observatoryDeviceStatuses
import com.indigo.mobileobservatory.ui.components.controlSummaryText
import com.indigo.mobileobservatory.ui.components.SequenceProgressStrip
import com.indigo.mobileobservatory.ui.components.SolarScanProgressStrip
import com.indigo.mobileobservatory.ui.components.sequenceFrameProgress
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspace
import com.indigo.mobileobservatory.ui.navigation.ObservatoryDestination
import com.indigo.mobileobservatory.ui.navigation.ObservatoryPageBindings
import com.indigo.mobileobservatory.ui.navigation.ObservatoryResolvedRoute
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspaceBackHandler
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspaceRouteHost
import com.indigo.mobileobservatory.ui.screens.SolarTab
import com.indigo.mobileobservatory.stacking.StackMode
import com.indigo.mobileobservatory.ui.screens.ObservatoryCaptureScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentSettingsHost
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryGuideScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaDetailScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryMainCameraPushToScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryPlateSolveScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryPointingCalibrationPage
import com.indigo.mobileobservatory.ui.screens.ObservatoryPolarSolveScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryPreparationScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryPushToNotice
import com.indigo.mobileobservatory.ui.screens.ObservatoryPushToFailure
import com.indigo.mobileobservatory.ui.screens.ObservatoryPushToRequestTracker
import com.indigo.mobileobservatory.ui.screens.ObservatoryPushToResultUi
import com.indigo.mobileobservatory.ui.screens.ObservatoryPushToScope
import com.indigo.mobileobservatory.ui.screens.ObservatoryPushToSolveState
import com.indigo.mobileobservatory.ui.screens.ObservatoryPushToTargetCard
import com.indigo.mobileobservatory.ui.screens.ObservatorySequenceScreen
import com.indigo.mobileobservatory.ui.screens.ObservatorySolarScanScreen
import com.indigo.mobileobservatory.ui.screens.ObservatorySolveOptionsCard
import com.indigo.mobileobservatory.ui.screens.ObservatoryTrackPushToRequest
import com.indigo.mobileobservatory.ui.screens.ObservatoryStackScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryStarMapScreen
import com.indigo.mobileobservatory.ui.screens.starMapConnectedOptics
import com.indigo.mobileobservatory.ui.screens.ObservatoryTargetLibraryPage
import com.indigo.mobileobservatory.ui.screens.ObservatoryToolsScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryUnsupportedPushToScreen
import com.indigo.mobileobservatory.ui.screens.message
import com.indigo.mobileobservatory.ui.screens.requestCurrentFrameSolve
import com.indigo.mobileobservatory.ui.screens.solveBlocker
import com.indigo.mobileobservatory.ui.screens.toPushToResultUi
import com.indigo.mobileobservatory.ui.theme.MobileObservatoryTheme
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
private fun RemoteSequenceStrip(
    session: ObservatorySessionUi, actions: ObservatoryActions, onOpen: () -> Unit
) {
    val sequence = session.sequence
    if (!session.canControl || !session.capabilities.sequence) return
    val paused = sequence.phase.equals("paused", true)
    if (!paused && !sequence.phase.equals("running", true)) return
    SequenceProgressStrip(
        title = sequence.title.ifBlank { stringResource(Res.string.observatory_tool_sequence) },
        detail = sequenceFrameProgress(sequence.framesDone, sequence.plannedFrames),
        paused = paused,
        canResume = !sequence.requiresSkip && !sequence.applying,
        onOpen = onOpen,
        onPause = { if (!sequence.applying) actions.tasks.pauseSequence() },
        onResume = actions.tasks::resumeSequence,
        onStop = actions.tasks::stopSequence
    )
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
        val fieldRevision = rememberUpdatedState(state.snapshot?.autofocus?.fieldRevision ?: 0L)
        val fieldEnabled = state.canControl &&
            state.snapshot?.supports("inspection.focus") == true
        val field = remember(controller, fieldEnabled) {
            if (!fieldEnabled) null else controller.inspectionReader("inspection.focus")?.let {
                RemoteFocusFieldSource(it, "focus-$authority") { fieldRevision.value }
            }
        }
        CompositionLocalProvider(LocalSaveableStateRegistry provides null, LocalPreviewFocusMeter provides focusMeter,
            LocalInspectionForeground provides state.pointingForeground,
            LocalFocusField provides field) {
            val savedPages = rememberSaveableStateHolder()
            val navigation = remember {
                RemoteWorkspaceNavigation(
                    discardPage = { savedPages.removeState("page-$it") },
                    leavePage = controller::releaseHeldMotion
                )
            }
            val actions = remember(navigation, field) {
                remoteObservatoryActions(controller, navigation) { field?.recording == true }
            }
            val stack = navigation.stack
            val screenKey = stack.stateKey()
            val starsEnabled = state.canControl &&
                state.snapshot?.supports("inspection.stars") == true
            val canReview = starsEnabled && state.snapshot?.supports("inspection.review") == true
            val canCancelOpen = starsEnabled && state.snapshot?.supports("inspection.cancelOpen") == true
            val inspection = remember(controller, screenKey, starsEnabled, canReview, canCancelOpen) {
                if (!starsEnabled) null else controller.starTransport()?.let { transport ->
                    StarWorkspace(transport) { navigation.select(ObservatoryWorkspace.MEDIA) }
                }
            }
            // A hidden tab suspends reads. Only a change of page/grant destroys the session.
            SideEffect { inspection?.setViewingActive(state.pointingForeground) }
            var irisExpanded by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(state.iris.available) {
                if (!state.iris.available) irisExpanded = false
            }
            ObservatoryWorkspaceBackHandler(
                navigation = stack,
                popupVisible = navigation.fullscreen != null,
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
                        assistantButton = if (state.snapshot != null && state.iris.available) {
                            {
                                ObservatoryIrisLauncherButton(
                                    onClick = { irisExpanded = !irisExpanded },
                                    modifier = Modifier.testTag("remote-iris-open")
                                )
                            }
                        } else null,
                        onDeviceClick = { status ->
                            when (status.key) {
                                "guide" -> navigation.openGuide()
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
                        val onCaptureRoot = stack.workspace == ObservatoryWorkspace.CAPTURE && stack.current == null
                        if (stack.current != ObservatoryDestination.SEQUENCE && !onCaptureRoot) {
                            RemoteSequenceStrip(session, actions, navigation::openSequence)
                        }
                        val solar = session.solarScan
                        if (session.canControl && session.capabilities.solarScan && solar.busy &&
                            stack.current != ObservatoryDestination.SOLAR_SCAN
                        ) {
                            SolarScanProgressStrip(
                                currentLeg = solar.currentLeg,
                                totalLegs = solar.totalLegs,
                                onOpen = navigation::openSolarScan,
                                onStop = actions.tasks::solarCancel
                            )
                        }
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
                            if (state.snapshot == null) {
                                RemoteDisconnectedContent(
                                    state = state,
                                    controller = controller,
                                    showConnectionControls = showConnectionControls,
                                    onClose = onClose
                                )
                            } else {
                                val bindings = object : ObservatoryPageBindings {
                                    @Composable
                                    override fun workspace(route: ObservatoryResolvedRoute) {
                                        WorkspaceRoot(
                                            workspace = route.workspace,
                                            state = session,
                                            actions = actions,
                                            portrait = portrait,
                                            wideLayout = wideLayout,
                                            controller = controller,
                                            equipmentSettingsHost = equipmentSettingsHost,
                                            initialEquipmentDevice = navigation.equipmentKey,
                                            onEquipmentDeviceHandled = { navigation.equipmentKey = null },
                                            onOpenFullscreen = { navigation.fullscreen = it },
                                            onOpenHorizonProfile = if (state.activeHorizonRevision != null) {
                                                navigation::openHorizonProfile
                                            } else null,
                                            onOpenSolarReconstruction = navigation::openSolarReconstruction
                                        )
                                    }

                                    @Composable
                                    override fun settings(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        ObservatoryScrollablePage {
                                            RemoteHostSettingsPanel(
                                                state = state,
                                                snapshot = state.snapshot!!,
                                                session = session,
                                                controller = controller,
                                                onBack = onBack
                                            )
                                        }
                                    }

                                    @Composable
                                    override fun targets(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        ObservatoryTargetLibraryPage(
                                            targets = session.targets.catalog,
                                            selectedId = session.targets.selected?.id,
                                            showSequenceActions = session.canAddTargetToSequence,
                                            onSelect = { target ->
                                                if (session.canControl) actions.mount.selectTarget(target)
                                                navigation.closePage()
                                                if (session.canControl) navigation.selectPushTarget(target)
                                            },
                                            onAddToSequence = actions.tasks::addToSequence,
                                            onDismiss = onBack
                                        )
                                    }

                                    @Composable
                                    override fun player(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        val page = route.page
                                        if (page?.category == "edit" && editor != null) {
                                            val original = checkNotNull(navigation.item)
                                            CompositionLocalProvider(
                                                com.indigo.mobileobservatory.quality.LocalInspectionOriginal provides original
                                            ) { editor(controller, original, onBack) }
                                        } else {
                                            ObservatoryFullHeightPage {
                                                val detailScope = rememberCoroutineScope()
                                                val detailItem = checkNotNull(navigation.item)
                                                DisposableEffect(page?.id) { onDispose { controller.clearMediaPreview() } }
                                                val preview by controller.state.collectRemote { it.mediaPreview }
                                                ObservatoryMediaDetailScreen(
                                                    state = session.copy(mediaPreview = preview?.toMediaPreviewUi()),
                                                    item = detailItem,
                                                    actions = actions,
                                                    onOpenFullscreen = { navigation.fullscreen = it },
                                                    onDeleteRequested = {
                                                        if (session.canControl &&
                                                            session.capabilities.filesWrite &&
                                                            session.capabilities.filesTrash
                                                        ) {
                                                            controller.deleteFile(detailItem.id) {
                                                                detailScope.launch {
                                                                    if (navigation.item?.id == detailItem.id) {
                                                                        navigation.fullscreen = null
                                                                        navigation.closePage()
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    },
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            }
                                        }
                                    }

                                    @Composable
                                    override fun preparation(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        ObservatoryScrollablePage {
                                            ObservatorySubpageHeader(
                                                title = stringResource(Res.string.observatory_sky_prepare),
                                                onBack = onBack
                                            )
                                            ObservatoryPreparationScreen(session, actions)
                                        }
                                    }

                                    @Composable
                                    override fun pointingCalibration(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        ObservatoryPointingCalibrationPage(
                                            title = stringResource(Res.string.observatory_sky_calibration),
                                            state = session,
                                            actions = actions,
                                            onBack = onBack
                                        )
                                    }

                                    @Composable
                                    override fun pushTo(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        val explicit = route.page?.destination == ObservatoryDestination.PUSH_TO_AUXILIARY
                                        val source = session.mount.auxiliary.takeIf { session.capabilities.plateSolve }
                                        var useGuide by rememberSaveable(route.page?.id) {
                                            mutableStateOf(explicit || (source != null && !session.camera.connected))
                                        }
                                        val options: @Composable () -> Unit = {
                                            if (source != null) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    FilterChip(!useGuide, { useGuide = false },
                                                        label = { Text(stringResource(Res.string.aux_center_main)) })
                                                    FilterChip(useGuide, { useGuide = true },
                                                        label = { Text(stringResource(Res.string.aux_center_guide)) })
                                                }
                                            } else if (session.canControl && state.snapshot?.supports(AUXILIARY_POINTING) == false) {
                                                Text(stringResource(Res.string.aux_legacy_host))
                                            }
                                        }
                                        if (source != null && useGuide) {
                                            val target = navigation.pushTarget ?: session.targets.selected
                                            val mount = session.mount
                                            val details = rememberCenterDetails(
                                                Triple(mount.sessionId, mount.controlEpoch, session.canControl),
                                                mount.precisionGotoPhase, mount.precisionGotoActive,
                                                mount.auxiliaryProgress?.id, includeMain = false
                                            )
                                            val entry = rememberHostCentering(session, actions, target, null,
                                                allowMain = false, onStart = details.open)
                                            if (details.visible) HostCenterProgress(session, actions, details.close)
                                            HostAuxiliaryPushTo(
                                                scope = ObservatoryPushToScope(state.connectedAtMs, authority ?: 0L,
                                                    route.page?.id, target.toString()),
                                                projection = source, target = target, plate = session.plateSolve,
                                                trackingEnabled = mount.trackingEnabled, canControl = session.canControl,
                                                onBack = onBack, onChangeTarget = navigation::openTargetLibrary,
                                                onGuide = navigation::openGuide, settingsContent = options,
                                                exposureUs = session.guide.exposureUs,
                                                dispatch = { tracking, complete ->
                                                    val current = controller.state.value
                                                    val live = current.snapshot?.let { mapMount(it, current) }
                                                    if (target != null && live?.auxiliary == source) {
                                                        controller.sendForResult(RemoteCommands.pushAuxiliary(source.revision,
                                                            target.raHours, target.decDegrees, target.frame,
                                                            target.solarBody, tracking), onFailure = { complete(null) }
                                                        ) { complete(it?.long("sequence")) }
                                                    } else complete(null)
                                                }
                                            ) { solving ->
                                                if (entry != null) {
                                                    AuxiliaryGuideActions(entry, null, mount.precisionGotoActive,
                                                        enabled = !solving && (mount.canChangeMotion ||
                                                            entry.auxiliary?.issue?.isMountIssue == true),
                                                        onDetails = details.open.takeIf { details.available })
                                                }
                                            }
                                        } else if (explicit && useGuide) {
                                            ObservatoryUnsupportedPushToScreen(
                                                title = stringResource(Res.string.push_to_title),
                                                onBack = onBack
                                            )
                                        } else {
                                            RemoteMainCameraPushToScreen(
                                                sourceOptions = options,
                                                controller = controller,
                                                navigation = navigation,
                                                session = session,
                                                actions = actions,
                                                route = route,
                                                onBack = onBack,
                                            )
                                        }
                                    }

                                    @Composable
                                    override fun plateSolve(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        val isCurrentFrame = route.page?.argument == null &&
                                            route.page?.category == "current-frame"
                                        val initialName = route.page?.category
                                            ?.takeUnless { isCurrentFrame }
                                            ?.removePrefix("remote-file:")
                                            ?.ifBlank { route.page?.argument }
                                        ObservatoryPlateSolveScreen(
                                            state = session,
                                            actions = actions,
                                            modifier = Modifier.fillMaxSize(),
                                            initialFileId = if (isCurrentFrame) null else route.page?.argument,
                                            initialFileName = initialName,
                                            initialCurrentFrame = isCurrentFrame,
                                            autoSolve = isCurrentFrame,
                                            onOpenFrame = navigation::showFraming,
                                        )
                                    }

                                    @Composable
                                    override fun solvedFraming(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        val frame = navigation.exposure
                                        val framingTitle = when {
                                            frame?.auxiliary == true -> listOfNotNull(
                                                stringResource(Res.string.guide_camera), frame.sourceLabel
                                            ).joinToString(" · ")
                                            frame?.offlineImage == true -> stringResource(Res.string.solved_framing_offline_frame)
                                            else -> stringResource(Res.string.solved_framing_frame)
                                        }
                                        Column(Modifier.fillMaxSize()) {
                                            ObservatorySubpageHeader(
                                                title = framingTitle,
                                                onBack = onBack
                                            )
                                            ObservatoryStarMapScreen(
                                                state = session,
                                                actions = actions,
                                                modifier = Modifier.weight(1f),
                                                exposure = navigation.exposure,
                                                horizonProfileJson = rememberRemoteHorizon(controller)?.pointsJson,
                                                optics = session.starMapConnectedOptics(
                                                    stringResource(Res.string.connected_camera_sensor)
                                                )
                                            )
                                        }
                                    }

                                    @Composable
                                    override fun polarAlignment(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        MainPreviewDemand(controller)
                                        ObservatoryPolarSolveScreen(
                                            state = session,
                                            actions = actions,
                                            onSelectPreview = controller::selectStackPreview,
                                            preview = {
                                                controller.state.collectRemote {
                                                    it.preview?.takeIf { frame -> frame.kind == "main" }?.bitmap
                                                }.value
                                            }
                                        )
                                    }

                                    @Composable
                                    override fun guide(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        GuidePreviewDemand(controller)
                                        ObservatoryGuideScreen(
                                            state = session,
                                            actions = actions,
                                            portrait = portrait,
                                            preview = {
                                                controller.state.collectRemote { it.guidePreview?.bitmap }.value
                                            },
                                            visuals = {
                                                controller.state.collectRemote {
                                                    if (it.canControl) it.snapshot?.guide?.visuals else null
                                                }.value
                                            }
                                        )
                                    }

                                    @Composable
                                    override fun solarScan(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        MainPreviewDemand(controller)
                                        ObservatorySolarScanScreen(
                                            selectedTab = SolarTab.entries.firstOrNull {
                                                it.name == route.page?.category
                                            } ?: SolarTab.HARDWARE,
                                            onTabSelected = { tab ->
                                                route.page?.let { navigation.selectSolarTab(it.id, tab) }
                                            },
                                            state = session,
                                            actions = actions,
                                            hasPreview = controller.state.collectRemote {
                                                it.preview?.kind == "main"
                                            }.value,
                                            onSelectPreview = controller::selectStackPreview,
                                            preview = {
                                                controller.state.collectRemote {
                                                    it.preview?.takeIf { frame ->
                                                        frame.kind == "main"
                                                    }?.bitmap
                                                }.value
                                            }
                                        )
                                    }

                                    @Composable
                                    override fun sequence(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        ObservatoryFullHeightPage {
                                            val history = state.snapshot?.sequence?.archive?.let { info ->
                                                key(info.run) {
                                                    val live = controller.state.collectRemote(RemoteUiState::activeSequenceHistory)
                                                    remember(controller, info, live) {
                                                        controller.inspectionReader("sequence.history", info.run)
                                                            ?.let { reader -> RemoteSequenceHistory(info, reader) { live.value } }
                                                    }
                                                }
                                            }
                                            ObservatorySequenceScreen(
                                                history = history,
                                                state = session,
                                                actions = actions,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                    }

                                    @Composable
                                    override fun stack(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        if (route.page?.argument == StackMode.PLANETARY.name) {
                                            val source = navigation.item
                                            key(source?.id) {
                                                RemotePostStackEntry(
                                                    controller = controller,
                                                    state = session,
                                                    onBack = onBack,
                                                    sourceFileId = source?.id,
                                                    sourceName = source?.name,
                                                    sourceItem = source,
                                                    origin = when {
                                                        source == null -> RemotePostStackOrigin.TOOL
                                                        route.navigation.pages.dropLast(1).lastOrNull()?.destination ==
                                                            ObservatoryDestination.PLAYER ->
                                                            RemotePostStackOrigin.MEDIA_DETAIL
                                                        else -> RemotePostStackOrigin.MEDIA
                                                    }
                                                )
                                            }
                                        } else {
                                            MainPreviewDemand(controller)
                                            ObservatoryStackScreen(
                                                state = session,
                                                actions = actions,
                                                modifier = Modifier.fillMaxSize(),
                                                onSelectPreview = controller::selectStackPreview,
                                                onFullscreen = { navigation.fullscreen = it },
                                                accumulatedPreview = {
                                                    controller.state.collectRemote {
                                                        it.preview?.takeIf { frame -> frame.kind == "stack" }?.bitmap
                                                    }.value
                                                },
                                                preview = {
                                                    controller.state.collectRemote { it.preview?.bitmap }.value
                                                }
                                            )
                                        }
                                    }

                                    @Composable
                                    override fun horizonProfile(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        RemoteHorizonPage(controller, onBack)
                                    }

                                    @Composable
                                    override fun phoneDebug(route: ObservatoryResolvedRoute, onBack: () -> Unit) {
                                        RemoteUnavailableRoute(
                                            title = stringResource(Res.string.observatory_tool_unavailable),
                                            onBack = onBack
                                        )
                                    }
                                }
                                WorkspacePopupHost {
                                    CompositionLocalProvider(LocalStarWorkspace provides inspection) {
                                        ObservatoryWorkspaceRouteHost(stack, navigation::closePage, bindings)
                                    }
                                    val stopRecording = if (session.canControl && session.camera.recording.active)
                                        actions.capture::stopRecording else null
                                    StarWorkspaceLayer(inspection, stopRecording) {
                                        if (stack.current == ObservatoryDestination.SEQUENCE ||
                                            stack.workspace == ObservatoryWorkspace.CAPTURE && stack.current == null) {
                                            RemoteSequenceStrip(session, actions) {
                                                inspection?.dismiss()
                                                if (stack.current != ObservatoryDestination.SEQUENCE) navigation.openSequence()
                                            }
                                        }
                                    }
                                }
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
                if (navigation.fullscreen == null && irisExpanded && state.iris.available) {
                    RemoteIrisOverlay(
                        state = state.iris,
                        canAsk = state.phase == RemoteConnectionPhase.CONNECTED,
                        onAsk = controller::askIris,
                        onCancel = controller::cancelIris,
                        onConfirmAction = controller::confirmIrisAction,
                        onCancelAction = controller::cancelIrisAction,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).zIndex(4f),
                        expanded = true,
                        onExpandedChange = { irisExpanded = it },
                        showTrigger = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun RemoteMainCameraPushToScreen(
    sourceOptions: @Composable () -> Unit,
    controller: RemoteWorkspaceController,
    navigation: RemoteWorkspaceNavigation,
    session: ObservatorySessionUi,
    actions: ObservatoryActions,
    route: ObservatoryResolvedRoute,
    onBack: () -> Unit
) {
    val target = navigation.pushTarget ?: session.targets.selected
    val plate = session.plateSolve
    val targetKey = target?.let { "${it.id}|${it.name}|${it.raHours}|${it.decDegrees}" }.orEmpty()
    val connectionEpoch = controller.state.collectRemote {
        it.connectedAtMs to (it.snapshot?.control?.epoch ?: 0L)
    }.value
    val scope = ObservatoryPushToScope(
        sessionKey = connectionEpoch.first,
        controlEpoch = connectionEpoch.second,
        pageId = route.page?.id,
        targetKey = targetKey
    )
    val tracker = remember(scope) { ObservatoryPushToRequestTracker(scope) }
    ObservatoryTrackPushToRequest(tracker = tracker, plate = plate, canControl = session.canControl)
    val hints = plate.hints
    var focalText by rememberSaveable(route.page?.id, hints.focalLengthMm) {
        mutableStateOf(hints.focalLengthMm?.let { formatDecimal(it, 2) }.orEmpty())
    }
    var pixelText by rememberSaveable(route.page?.id, hints.pixelSizeUm) {
        mutableStateOf(hints.pixelSizeUm?.let { formatDecimal(it, 3) }.orEmpty())
    }
    var radiusText by rememberSaveable(route.page?.id) { mutableStateOf("30") }
    var blindFallback by rememberSaveable(route.page?.id) { mutableStateOf(false) }
    val blocker = session.solveBlocker(ownRequestInProgress = tracker.pending)
    val blockerMessage = if (blocker != null) blocker.message() else null
    val failureText = tracker.failure.message(tracker.failureMessage)
    val result: ObservatoryPushToResultUi = when {
        tracker.failure != null || tracker.failureMessage != null -> ObservatoryPushToResultUi(
            state = ObservatoryPushToSolveState.FAILED,
            message = failureText,
            fresh = false
        )
        tracker.matches(plate.sequence, plate.status) -> plate.toPushToResultUi()
        tracker.pending -> ObservatoryPushToResultUi(state = ObservatoryPushToSolveState.SOLVING)
        else -> ObservatoryPushToResultUi()
    }
    val noPositionMessage = if (target != null && !target.hasPosition) {
        stringResource(Res.string.observatory_push_to_no_position)
    } else null
    val compareHint = if (target != null && target.hasPosition &&
        result.state == ObservatoryPushToSolveState.READY
    ) {
        stringResource(Res.string.observatory_push_to_compare_hint, target.name)
    } else null
    val changeTargetLabel = stringResource(Res.string.observatory_push_to_change_target)
    val notices = buildList {
        if (target != null && !target.hasPosition && noPositionMessage != null) {
            add(ObservatoryPushToNotice(
                message = noPositionMessage,
                actionLabel = changeTargetLabel,
                onAction = { navigation.openTargetLibrary() }
            ))
        }
        if (compareHint != null) add(ObservatoryPushToNotice(compareHint))
    }
    val settingsContent: @Composable () -> Unit = {
        sourceOptions()
        ObservatoryPushToTargetCard(target = target, onClick = null)
        ObservatorySolveOptionsCard(
            focalText = focalText,
            onFocalChange = { focalText = it },
            pixelText = pixelText,
            onPixelChange = { pixelText = it },
            radiusText = radiusText,
            onRadiusChange = { radiusText = it },
            blindFallback = blindFallback,
            onBlindChange = { blindFallback = it },
            enabled = blocker == null && !tracker.pending
        )
        Text(
            stringResource(Res.string.observatory_push_to_solve_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    val title = if (target != null && target.name.isNotBlank()) target.name
    else stringResource(Res.string.observatory_find_with_scope)
    ObservatoryMainCameraPushToScreen(
        title = title,
        result = result,
        blockers = if (blockerMessage != null) listOf(ObservatoryPushToNotice(blockerMessage)) else emptyList(),
        onBack = onBack,
        onSolve = {
            if (blocker == null && !tracker.pending) {
                val generation = tracker.begin()
                actions.requestCurrentFrameSolve(
                    state = session,
                    focalLengthMm = focalText.toDoubleOrNull()?.takeIf { it > 0.0 },
                    pixelSizeUm = pixelText.toDoubleOrNull()?.takeIf { it > 0.0 },
                    blindFallback = blindFallback,
                    searchRadiusDeg = radiusText.toDoubleOrNull()?.takeIf { it in 1.0..180.0 } ?: 30.0,
                    onStarted = { sequence -> tracker.dispatched(generation, sequence) },
                    onUnconfirmed = {
                        tracker.fail(generation, ObservatoryPushToFailure.UNCONFIRMED)
                    }
                )
            }
        },
        modifier = Modifier.fillMaxSize(),
        solving = tracker.pending,
        canSolve = blocker == null && !tracker.pending,
        onChangeTarget = { navigation.openTargetLibrary() },
        notices = notices,
        emptyHint = stringResource(Res.string.observatory_push_to_first),
        settingsContent = settingsContent
    )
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
    onOpenHorizonProfile: (() -> Unit)?,
    onOpenSolarReconstruction: () -> Unit
) {
    if (workspace == ObservatoryWorkspace.STAR_MAP) {
        ObservatoryStarMapScreen(
            state = state,
            actions = actions,
            modifier = Modifier.fillMaxSize().testTag("star-map-workspace"),
            horizonProfileJson = rememberRemoteHorizon(controller)?.pointsJson,
            optics = state.starMapConnectedOptics(
                stringResource(Res.string.connected_camera_sensor)
            )
        )
        return
    }
    key(workspace) {
        if (workspace == ObservatoryWorkspace.CAPTURE) {
            MainPreviewDemand(controller)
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
        } else if (workspace == ObservatoryWorkspace.MEDIA) {
            ObservatoryMediaScreen(state = state, actions = actions, modifier = Modifier.fillMaxSize())
        } else {
            ObservatoryScrollablePage {
                when (workspace) {
                    ObservatoryWorkspace.STAR_MAP -> Unit
                    ObservatoryWorkspace.CAPTURE -> Unit
                    ObservatoryWorkspace.MEDIA -> Unit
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
                            onOpenHorizonProfile = onOpenHorizonProfile,
                            horizonStatus = stringResource(Res.string.remote_horizon_view),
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
private fun RemoteUnavailableRoute(title: String, onBack: () -> Unit) {
    ObservatoryScrollablePage {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ObservatorySubpageHeader(title = title, onBack = onBack)
            Text(
                stringResource(Res.string.observatory_tool_unavailable),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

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
                    ObservatoryStatusChip(session.controlSummaryText(), tone = tone)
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

@Composable
private fun MainPreviewDemand(controller: RemoteWorkspaceController) {
    DisposableEffect(controller) {
        controller.setPreviewVisible(true)
        onDispose { controller.setPreviewVisible(false) }
    }
}

@Composable
private fun GuidePreviewDemand(controller: RemoteWorkspaceController) {
    DisposableEffect(controller) {
        controller.setGuidePreviewVisible(true)
        onDispose { controller.setGuidePreviewVisible(false) }
    }
}
