package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.assistant.IrisStateScope
import com.indigo.mobileobservatory.assistant.irisLiveComputationResources
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryResourceIds
import com.indigo.mobileobservatory.iris.capability.IrisResourceId
import com.indigo.mobileobservatory.iris.capability.toStateText
import com.indigo.mobileobservatory.ui.navigation.ObservatoryDestination
import com.indigo.mobileobservatory.ui.navigation.ObservatoryNavigation
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspace
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.ui.viewmodel.SolarScanViewModel

/** Only called on request. Projects the same typed resources that `compute` can read. */
internal fun irisObservatoryContext(
    navigation: ObservatoryNavigation,
    viewModel: CameraViewModel,
    solarScanViewModel: SolarScanViewModel,
    scope: IrisStateScope? = null,
    activeHorizonName: String? = null,
): String {
    val isPage = scope == null || scope == IrisStateScope.PAGE
    val prefix = buildString {
        if (isPage) {
            append("workspace=").append(navigation.workspace.name)
            append(" page=").append(navigation.current?.name ?: "root")
        }
        if (viewModel.virtualObservation.value != null) append(" simulation=true")
        activeHorizonName?.takeIf(String::isNotBlank)?.let {
            append(" horizonProfile=").append(org.json.JSONObject.quote(it))
        }
    }.trim()
    val domain = if (isPage) currentDomain(navigation.workspace, navigation.current) else scope
    val resourceId = domain?.let(::stateResourceId)
    val snapshot = resourceId?.let { irisLiveComputationResources(viewModel)[it] }
    val state = (snapshot?.value as? com.indigo.mobileobservatory.iris.capability.IrisValue.Record)?.toStateText().orEmpty()
    return listOf(prefix, state).filter(String::isNotEmpty).joinToString(" ")
}

private fun currentDomain(workspace: ObservatoryWorkspace, page: ObservatoryDestination?): IrisStateScope? =
    when (page) {
        ObservatoryDestination.GUIDE -> IrisStateScope.GUIDING
        ObservatoryDestination.SEQUENCE -> IrisStateScope.SEQUENCE
        ObservatoryDestination.STACK -> IrisStateScope.STACKING
        ObservatoryDestination.SOLAR_SCAN -> IrisStateScope.SOLAR_SCAN
        ObservatoryDestination.PLATE_SOLVE -> IrisStateScope.PLATE_SOLVE
        null -> when (workspace) {
            ObservatoryWorkspace.CAPTURE -> IrisStateScope.CAPTURE
            ObservatoryWorkspace.EQUIPMENT -> IrisStateScope.EQUIPMENT
            ObservatoryWorkspace.STAR_MAP -> IrisStateScope.SKY
            else -> null
        }
        else -> null
    }

private fun stateResourceId(scope: IrisStateScope): IrisResourceId? = when (scope) {
    IrisStateScope.PAGE -> null
    IrisStateScope.SKY -> IrisObservatoryResourceIds.SKY_STATE
    IrisStateScope.EQUIPMENT -> IrisObservatoryResourceIds.EQUIPMENT_STATE
    IrisStateScope.CAPTURE -> IrisObservatoryResourceIds.CAPTURE_STATE
    IrisStateScope.MOUNT -> IrisObservatoryResourceIds.MOUNT_STATE
    IrisStateScope.REMOTE -> IrisObservatoryResourceIds.REMOTE_STATE
    IrisStateScope.GUIDING -> IrisObservatoryResourceIds.GUIDING_STATE
    IrisStateScope.SEQUENCE -> IrisObservatoryResourceIds.SEQUENCE_STATE
    IrisStateScope.STACKING -> IrisObservatoryResourceIds.STACKING_STATE
    IrisStateScope.SOLAR_SCAN -> IrisObservatoryResourceIds.SOLAR_SCAN_STATE
    IrisStateScope.PLATE_SOLVE -> IrisObservatoryResourceIds.PLATE_SOLVE_STATE
}
