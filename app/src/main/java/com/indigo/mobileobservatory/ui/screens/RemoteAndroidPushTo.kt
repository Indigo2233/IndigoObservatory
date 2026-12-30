package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.*
import com.indigo.mobileobservatory.catalog.CatalogObject
import com.indigo.mobileobservatory.ui.model.ObservatoryPlateSolveUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun RemoteAndroidPushTo(
    vm: CameraViewModel,
    target: StarMapTarget?,
    onBack: () -> Unit,
    onTargetChanged: (CatalogObject) -> Unit,
    options: @Composable () -> Unit,
    navigation: CenteringNavigation
) {
    val remote by vm.remoteClient.state.collectAsStateWithPageLifecycle()
    val foreground = rememberPageForeground()
    val projection = remote.mount.auxiliary
    if (projection == null || vm.remoteClient.auxiliarySolveCamera() == null) {
        ObservatoryUnsupportedPushToScreen(title = target?.name.orEmpty(), onBack = onBack)
        return
    }
    val scope = rememberCoroutineScope()
    var choose by remember { mutableStateOf(false) }
    if (choose) PushToTargetPicker(onDismiss = { choose = false }) { choose = false; onTargetChanged(it) }
    val telemetry = remote.host.plateSolve
    val selected = target?.let { ObservatoryTargetUi(it.name, it.name, raHours = it.raHours,
        decDegrees = it.decDegrees, frame = it.frame) }
    HostAuxiliaryPushTo(
        scope = ObservatoryPushToScope(null, remote.controlEpoch, null, target.toString(), remote.hostAddress),
        projection = projection, target = selected,
        plate = ObservatoryPlateSolveUi(sequence = telemetry.sequence, status = telemetry.status,
            message = telemetry.message, auxiliaryCamera = telemetry.auxiliaryCamera, pushSample = telemetry.pushSample),
        trackingEnabled = remote.mount.trackingEnabled, canControl = remote.isController && foreground && !choose,
        onBack = onBack, onChangeTarget = { choose = true }, onGuide = navigation.guide,
        settingsContent = options, notice = LocalFieldGuideNotice.current, exposureUs = remote.guide.exposureUs,
        dispatch = { tracking, complete ->
            scope.launch {
                try {
                    val star = checkNotNull(target)
                    complete(vm.remoteClient.pushAuxiliary(projection.revision, star.raHours, star.decDegrees,
                        star.frame, star.solarBody, tracking))
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    complete(null)
                }
            }
        }
    ) { solving ->
        AuxiliaryPushCenterActions(vm, target, navigation, {}, {}, null, emptySet(),
            projection.primary?.eyepiece == true, solving)
    }
}
