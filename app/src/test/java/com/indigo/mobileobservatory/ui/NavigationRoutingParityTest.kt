package com.indigo.mobileobservatory.ui

import com.indigo.mobileobservatory.ui.navigation.ObservatoryDestination
import com.indigo.mobileobservatory.ui.navigation.ObservatoryNavigation
import com.indigo.mobileobservatory.ui.navigation.ObservatoryNavigationCommands
import com.indigo.mobileobservatory.ui.navigation.ObservatoryRouteKind
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspace
import com.indigo.mobileobservatory.ui.navigation.resolveRoute
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationRoutingParityTest {
    private class RecordingCommands : ObservatoryNavigationCommands() {
        val events = mutableListOf<String>()

        override fun openRoute(
            destination: ObservatoryDestination,
            argument: String?,
            category: String?
        ) {
            events += "open:${destination.name}|${argument.orEmpty()}|${category.orEmpty()}"
        }

        override fun selectWorkspaceRoute(workspace: ObservatoryWorkspace) {
            events += "select:${workspace.name}"
        }

        override fun visitWorkspaceRootRoute(workspace: ObservatoryWorkspace) {
            events += "root:${workspace.name}"
        }

        override fun closePageRoute() {
            events += "close"
        }
    }

    @Test
    fun sharedCommandsUseOneRouteDefinitionAcrossShells() {
        val commands = RecordingCommands()
        commands.openCapture()
        commands.openMedia()
        commands.openStarMap()
        commands.openEquipment()
        commands.openTools()
        commands.openPreparation()
        commands.openTargetLibrary()
        commands.openPointingCalibration()
        commands.openFindWithScope()
        commands.openPushTo()
        commands.openPlateSolve()
        commands.openPlateSolveFile("f-9", "M42.fit")
        commands.openPolarSolve()
        commands.openGuide()
        commands.openSequence()
        commands.openLiveStack()
        commands.openPostStack()
        commands.openSolarScan()
        commands.closePage()

        assertEquals(
            listOf(
                "root:CAPTURE",
                "root:MEDIA",
                "select:STAR_MAP",
                "select:EQUIPMENT",
                "select:TOOLS",
                "open:PREPARATION||",
                "open:TARGETS||",
                "open:POINTING_SETUP||",
                "open:PUSH_TO||",
                "open:PUSH_TO||",
                "open:PLATE_SOLVE||",
                "open:PLATE_SOLVE|f-9|remote-file:M42.fit",
                "open:POLAR_ALIGNMENT||",
                "open:GUIDE||",
                "open:SEQUENCE||",
                "open:STACK|LIVE|",
                "open:STACK|PLANETARY|",
                "open:SOLAR_SCAN||HARDWARE",
                "close"
            ),
            commands.events
        )
    }

    @Test
    fun routeResolutionAndWorkspaceReturnsAreShared() {
        val root = ObservatoryNavigation()
        assertEquals(ObservatoryRouteKind.WORKSPACE, root.resolveRoute().kind)
        assertEquals("workspace-CAPTURE", root.stateKey())

        val preparation = root.selectWorkspace(ObservatoryWorkspace.STAR_MAP)
            .open(ObservatoryDestination.PREPARATION)
        assertEquals(ObservatoryRouteKind.PREPARATION, preparation.resolveRoute().kind)
        assertEquals("page-${preparation.pages.last().id}", preparation.stateKey())

        val pushTo = preparation.open(ObservatoryDestination.PUSH_TO)
        assertEquals(ObservatoryRouteKind.PUSH_TO, pushTo.resolveRoute().kind)
        assertEquals(ObservatoryDestination.PREPARATION, pushTo.back().current)
        assertEquals(
            ObservatoryRouteKind.POINTING_CALIBRATION,
            preparation.open(ObservatoryDestination.AUXILIARY_CALIBRATION).resolveRoute().kind
        )

        val framing = root.open(ObservatoryDestination.PLATE_SOLVE)
            .viewSolvedFraming()
        val preview = framing.selectWorkspace(ObservatoryWorkspace.CAPTURE)
        assertEquals(ObservatoryWorkspace.CAPTURE, preview.workspace)
        assertNull(preview.current)
        assertTrue(preview.pages.isEmpty())

        val settings = root.open(ObservatoryDestination.PLATE_SOLVE).toggleSettings()
        assertEquals(ObservatoryDestination.SETTINGS, settings.current)
        assertEquals(ObservatoryDestination.PLATE_SOLVE, settings.toggleSettings().current)
    }

    @Test
    fun shellAndRemoteUseSharedRouteHostsAndConsistentEntryBindings() {
        val shell = read("src/main/java/com/indigo/mobileobservatory/ui/screens/ObservatoryShell.kt")
        val remoteApp = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceApp.kt"
        )
        val preparation = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryPreparationScreens.kt"
        )
        val routing = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/navigation/ObservatoryWorkspaceRouting.kt"
        )
        val equipment = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidEquipmentWorkspace.kt"
        )
        val settings = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/RemoteObservatorySettings.kt"
        )

        assertTrue(shell.contains("ObservatoryWorkspaceRouteHost("))
        assertTrue(remoteApp.contains("ObservatoryWorkspaceRouteHost("))
        assertTrue(shell.contains("ObservatoryWorkspaceBackHandler("))
        assertTrue(remoteApp.contains("ObservatoryWorkspaceBackHandler("))
        assertTrue(shell.contains("ObservatoryPreparationScreen("))
        assertFalse(shell.contains("private fun ObservingPreparationScreen("))

        assertTrue(preparation.contains("actions.navigation::openFindWithScope"))
        assertFalse(preparation.contains("actions.navigation::openStarMap"))
        assertTrue(routing.contains("fun ObservatoryNavigation.resolveRoute()"))
        assertTrue(routing.contains("fun ObservatoryWorkspaceRouteHost("))
        assertTrue(routing.contains("fun ObservatoryWorkspaceBackHandler("))

        assertTrue(equipment.contains("navigation: ObservatoryNavigationActions"))
        assertFalse(equipment.contains("override fun openTargetLibrary() = onOpenStarMap()"))
        assertFalse(equipment.contains("override fun openTools() = Unit"))
        assertFalse(equipment.contains("override fun openPlateSolve() = Unit"))

        assertTrue(settings.contains("viewModel.openSharedRemote(controlLink)"))
        assertFalse(settings.contains("remoteClient.connect(controlLink)"))
        assertTrue(settings.contains("AppSettingsNavigator.openApplicationDetails(context)"))
        assertTrue(settings.contains("ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"))
    }

    private fun read(relative: String): String {
        val candidates = listOf(File(relative), File("app/$relative"))
        val file = candidates.firstOrNull { it.isFile }
        assertTrue("missing $relative", file != null)
        return file!!.readText()
    }
}
