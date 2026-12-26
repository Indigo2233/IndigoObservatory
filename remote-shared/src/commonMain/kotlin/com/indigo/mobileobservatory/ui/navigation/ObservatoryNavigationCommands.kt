package com.indigo.mobileobservatory.ui.navigation

import com.indigo.mobileobservatory.stacking.StackMode
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatoryNavigationActions
import com.indigo.mobileobservatory.ui.screens.SolarTab

/**
 * Public destination definitions for navigation actions shared by the local shell and
 * remote clients. Platforms bind only the destination, workspace and close callbacks.
 */
abstract class ObservatoryNavigationCommands : ObservatoryNavigationActions {
    protected abstract fun openRoute(destination: ObservatoryDestination, argument: String?, category: String?)
    protected abstract fun selectWorkspaceRoute(workspace: ObservatoryWorkspace)
    protected open fun visitWorkspaceRootRoute(workspace: ObservatoryWorkspace) =
        selectWorkspaceRoute(workspace)
    protected abstract fun closePageRoute()

    override fun openStarMap() = selectWorkspaceRoute(ObservatoryWorkspace.STAR_MAP)
    override fun openCapture() = visitWorkspaceRootRoute(ObservatoryWorkspace.CAPTURE)
    override fun openMedia() = visitWorkspaceRootRoute(ObservatoryWorkspace.MEDIA)
    override fun openEquipment() = selectWorkspaceRoute(ObservatoryWorkspace.EQUIPMENT)
    override fun openTools() = selectWorkspaceRoute(ObservatoryWorkspace.TOOLS)
    override fun openTargetLibrary() = openRoute(ObservatoryDestination.TARGETS, null, null)
    override fun openPreparation() = openRoute(ObservatoryDestination.PREPARATION, null, null)
    override fun openPointingCalibration() = openRoute(ObservatoryDestination.POINTING_SETUP, null, null)
    override fun openPushTo() = openRoute(ObservatoryDestination.PUSH_TO, null, null)
    override fun openPlateSolve() = openRoute(ObservatoryDestination.PLATE_SOLVE, null, null)
    override fun openPlateSolveCurrentFrame() =
        openRoute(ObservatoryDestination.PLATE_SOLVE, null, "current-frame")
    override fun openPlateSolveFile(fileId: String, name: String) =
        openRoute(ObservatoryDestination.PLATE_SOLVE, fileId, "remote-file:$name")
    override fun openPolarSolve() = openRoute(ObservatoryDestination.POLAR_ALIGNMENT, null, null)
    override fun openGuide() = openRoute(ObservatoryDestination.GUIDE, null, null)
    override fun openSequence() = openRoute(ObservatoryDestination.SEQUENCE, null, null)
    override fun openLiveStack() = openRoute(ObservatoryDestination.STACK, StackMode.LIVE.name, null)
    override fun openPostStack() = openRoute(ObservatoryDestination.STACK, StackMode.PLANETARY.name, null)
    override fun openSolarScan() = openRoute(ObservatoryDestination.SOLAR_SCAN, null, SolarTab.HARDWARE.name)
    override fun openMediaItem(item: ObservatoryMediaItem) =
        openRoute(ObservatoryDestination.PLAYER, item.id, null)
    override fun openMediaEditor(item: ObservatoryMediaItem) =
        openRoute(ObservatoryDestination.PLAYER, item.id, null)
    override fun openPostStackFile(item: ObservatoryMediaItem) =
        openRoute(ObservatoryDestination.STACK, StackMode.PLANETARY.name, null)
    override fun closePage() = closePageRoute()
}
