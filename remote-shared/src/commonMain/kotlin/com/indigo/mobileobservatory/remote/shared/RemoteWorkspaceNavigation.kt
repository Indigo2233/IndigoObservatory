package com.indigo.mobileobservatory.remote.shared

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import com.indigo.mobileobservatory.ui.navigation.ObservatoryDestination
import com.indigo.mobileobservatory.ui.navigation.ObservatoryDestination.*
import com.indigo.mobileobservatory.ui.navigation.ObservatoryNavigation
import com.indigo.mobileobservatory.ui.navigation.ObservatoryNavigationCommands
import com.indigo.mobileobservatory.ui.navigation.ObservatoryPage
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspace
import com.indigo.mobileobservatory.ui.screens.SolarTab
import com.indigo.mobileobservatory.stacking.StackMode

/** Session-only payloads. Never persist file IDs, image data or drafts across grants. */
internal class RemoteWorkspaceNavigation(
    private val discardPage: (Int) -> Unit = {},
    private val leavePage: () -> Unit = {}
) : ObservatoryNavigationCommands() {
    var stack by mutableStateOf(ObservatoryNavigation())
        private set
    var fullscreen by mutableStateOf<ImageBitmap?>(null)
    var exposure by mutableStateOf<ObservatoryExposureFrame?>(null)
        private set
    var equipmentKey by mutableStateOf<String?>(null)
    private val media = mutableMapOf<Int, ObservatoryMediaItem>()
    // The camera's saved name is asynchronous and carries neither arbitrary coordinates nor an
    // ephemeris identity. Preserve the actual selection for this page and this control grant.
    private val pushTargets = mutableStateMapOf<Int, ObservatoryTargetUi>()
    val pushTarget get() = stack.pages.lastOrNull()?.let { pushTargets[it.id] }

    override fun openPushToTarget(target: ObservatoryTargetUi, auxiliary: Boolean) {
        val destination = if (auxiliary) PUSH_TO_AUXILIARY else PUSH_TO
        if (stack.current != destination) navigate(stack.open(destination))
        selectPushTarget(target)
    }

    fun selectPushTarget(target: ObservatoryTargetUi) {
        if (stack.current == PUSH_TO || stack.current == PUSH_TO_AUXILIARY) {
            pushTargets[stack.pages.last().id] = target
        }
    }
    val item get() = stack.pages.lastOrNull()?.let { media[it.id] }

    private fun navigate(next: ObservatoryNavigation) {
        fullscreen = null
        if (next == stack) return
        leavePage()
        next.pageIdsRemovedFrom(stack).forEach {
            discardPage(it)
            media.remove(it)
            pushTargets.remove(it)
        }
        if (next.allPages.none { it.destination == SOLVED_FRAMING }) exposure = null
        stack = next
    }

    fun select(next: ObservatoryWorkspace) {
        navigate(stack.selectWorkspace(next))
    }

    override fun openRoute(destination: ObservatoryDestination, argument: String?, category: String?) {
        navigate(stack.open(destination, argument, category))
    }

    override fun selectWorkspaceRoute(workspace: ObservatoryWorkspace) = select(workspace)

    override fun visitWorkspaceRootRoute(workspace: ObservatoryWorkspace) {
        navigate(stack.visitRoot(workspace))
    }

    override fun closePageRoute() = closePage()

    fun toggleSettings() {
        navigate(stack.toggleSettings())
    }

    override fun openMountControls() = openDevice("mount")

    fun openDevice(key: String) {
        navigate(stack.visitRoot(ObservatoryWorkspace.EQUIPMENT))
        equipmentKey = key
    }

    override fun openPlateSolveFile(fileId: String, name: String) = navigate(stack.open(PLATE_SOLVE, fileId, name))
    override fun openPostStack() = openOffline(null)
    override fun openPostStackFile(item: ObservatoryMediaItem) = openOffline(item)

    private fun openOffline(source: ObservatoryMediaItem?) {
        navigate(if (source == null) openLocalPostStack() else openMediaPostStack(source))
    }

    /**
     * Tools carries no Host source. Reuse only a source-less task in the current stack so a
     * suspended media post-stack keeps its own source and file untouched.
     */
    private fun openLocalPostStack(): ObservatoryNavigation {
        val existing = stack.pages.indexOfLast {
            it.destination == STACK && it.argument == StackMode.PLANETARY.name && media[it.id] == null
        }
        if (existing >= 0) return stack.copy(pages = stack.pages.take(existing + 1))
        return stack.copy(
            pages = stack.pages + ObservatoryPage(stack.nextId, STACK, StackMode.PLANETARY.name),
            nextId = stack.nextId + 1
        )
    }

    /**
     * Media opens reuse only a page bound to the same stable file ID in the current stack.
     * Source-less Tools tasks and pages for other files stay untouched; a different file
     * always gets an independent page and its own saved state.
     */
    private fun openMediaPostStack(item: ObservatoryMediaItem): ObservatoryNavigation {
        val existing = stack.pages.indexOfLast {
            it.destination == STACK && it.argument == StackMode.PLANETARY.name &&
                media[it.id]?.id == item.id
        }
        if (existing >= 0) {
            media[stack.pages[existing].id] = item
            return stack.copy(pages = stack.pages.take(existing + 1))
        }
        val page = ObservatoryPage(stack.nextId, STACK, StackMode.PLANETARY.name)
        media[page.id] = item
        return stack.copy(pages = stack.pages + page, nextId = stack.nextId + 1)
    }
    fun openHorizonProfile() = navigate(stack.open(HORIZON_PROFILE))

    fun openSolarReconstruction() = navigate(stack.open(SOLAR_SCAN, category = SolarTab.RECONSTRUCT.name))
    fun selectSolarTab(id: Int, tab: SolarTab) {
        stack = stack.updateSolarTab(id, tab.name)
    }

    override fun openMediaItem(item: ObservatoryMediaItem) = openPlayer(item, null)
    override fun openMediaEditor(item: ObservatoryMediaItem) = openPlayer(item, "edit")

    private fun openPlayer(item: ObservatoryMediaItem, mode: String?) {
        val next = stack.open(PLAYER, item.id, mode)
        media[next.pages.last().id] = item
        navigate(next)
    }

    fun showFraming(frame: ObservatoryExposureFrame) {
        exposure = frame
        navigate(stack.viewSolvedFraming())
    }

    override fun closePage() {
        if (fullscreen != null) fullscreen = null else navigate(stack.back())
    }
}

/** Device status keys use "filter"; the equipment page identifies the wheel as "filter_wheel". */
internal fun remoteEquipmentDeviceKey(statusKey: String): String =
    when (statusKey) {
        "camera" -> "main_camera"
        "filter" -> "filter_wheel"
        else -> statusKey
    }
