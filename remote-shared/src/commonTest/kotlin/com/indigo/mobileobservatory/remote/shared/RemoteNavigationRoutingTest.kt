package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.navigation.ObservatoryDestination.*
import com.indigo.mobileobservatory.ui.navigation.ObservatoryRouteKind
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspace.*
import com.indigo.mobileobservatory.ui.navigation.resolveRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RemoteNavigationRoutingTest {
    @Test
    fun preparationFindWithScopeOpensPushToAndReturnsToPreparation() {
        val routes = RemoteWorkspaceNavigation()
        routes.select(STAR_MAP)
        routes.openPreparation()
        assertEquals(PREPARATION, routes.stack.current)
        assertEquals(ObservatoryRouteKind.PREPARATION, routes.stack.resolveRoute().kind)

        routes.openFindWithScope()
        assertEquals(PUSH_TO, routes.stack.current)
        assertEquals(STAR_MAP, routes.stack.workspace)
        assertEquals(ObservatoryRouteKind.PUSH_TO, routes.stack.resolveRoute().kind)

        routes.closePage()
        assertEquals(PREPARATION, routes.stack.current)
        assertEquals(STAR_MAP, routes.stack.workspace)
    }

    @Test
    fun equipmentEntriesRouteToTargetLibraryAndPointingCalibration() {
        val routes = RemoteWorkspaceNavigation()
        routes.select(EQUIPMENT)

        routes.openTargetLibrary()
        assertEquals(TARGETS, routes.stack.current)
        routes.closePage()
        assertEquals(EQUIPMENT, routes.stack.workspace)
        assertNull(routes.stack.current)

        routes.openPointingCalibration()
        assertEquals(POINTING_SETUP, routes.stack.current)
        assertEquals(
            ObservatoryRouteKind.POINTING_CALIBRATION,
            routes.stack.resolveRoute().kind
        )
        routes.closePage()
        assertEquals(EQUIPMENT, routes.stack.workspace)
        assertNull(routes.stack.current)
    }

    @Test
    fun sharedWorkspaceSelectAndSettingsToggleKeepCallerStack() {
        val routes = RemoteWorkspaceNavigation()
        routes.select(TOOLS)
        routes.openSequence()
        routes.openPreparation()
        assertEquals(PREPARATION, routes.stack.current)
        routes.toggleSettings()
        assertEquals(SETTINGS, routes.stack.current)
        routes.toggleSettings()
        assertEquals(PREPARATION, routes.stack.current)
        assertEquals(TOOLS, routes.stack.workspace)
    }
}
