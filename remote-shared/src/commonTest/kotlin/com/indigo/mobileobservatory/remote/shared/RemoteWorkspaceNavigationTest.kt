package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.navigation.ObservatoryDestination.*
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspace.*
import com.indigo.mobileobservatory.ui.screens.SolarTab
import kotlin.test.*

class RemoteWorkspaceNavigationTest {
    @Test fun mediaSolveFramingRestoresTheExactCaller() {
        val discarded = mutableListOf<Int>()
        val routes = RemoteWorkspaceNavigation(discardPage = { discarded.add(it) })
        val item = ObservatoryMediaItem("f-1", "M42.fit", "FIT")
        routes.select(MEDIA)
        routes.openMediaItem(item)
        routes.openPlateSolveFile(item.id, item.name)
        val source = routes.stack.pages
        routes.showFraming(ObservatoryExposureFrame(1.0, 0.0, 1.0, 1.0, 90.0))
        assertEquals(STAR_MAP, routes.stack.workspace)
        assertEquals(SOLVED_FRAMING, routes.stack.current)
        routes.closePage()
        assertEquals(MEDIA, routes.stack.workspace)
        assertEquals(source, routes.stack.pages)
        assertNull(routes.exposure)
        assertEquals(1, discarded.size)
        routes.closePage()
        assertEquals(item, routes.item)
        routes.closePage()
        assertNull(routes.item)
        assertNull(routes.stack.current)
        assertEquals(3, discarded.size)
    }

    @Test fun solarShortcutsReuseOnePageAndRejectLateTabEvents() {
        val routes = RemoteWorkspaceNavigation()
        routes.openSolarReconstruction()
        val page = routes.stack.pages.single()
        assertEquals(SolarTab.RECONSTRUCT.name, page.category)
        routes.select(TOOLS)
        routes.openSolarScan()
        assertEquals(CAPTURE, routes.stack.workspace)
        assertEquals(page.copy(category = SolarTab.HARDWARE.name), routes.stack.pages.single())
        routes.openGuide()
        routes.selectSolarTab(page.id, SolarTab.HISTORY)
        assertEquals(GUIDE, routes.stack.current)
        assertNull(routes.stack.pages.last().category)
        routes.closePage()
        routes.selectSolarTab(page.id, SolarTab.HISTORY)
        assertEquals(SolarTab.HISTORY.name, routes.stack.pages.single().category)
    }

    @Test fun toolsPostStackSkipsASuspendedMediaSourceAndWorkspaceSwitchingRestoresBoth() {
        val routes = RemoteWorkspaceNavigation()
        val item = ObservatoryMediaItem("f-2", "Jupiter.ser", "SER")
        routes.select(MEDIA)
        routes.openMediaItem(item)
        routes.openPostStackFile(item)
        assertEquals("PLANETARY", routes.stack.pages.last().argument)
        assertEquals(item, routes.item)
        val mediaPageId = routes.stack.pages.last().id
        routes.select(TOOLS)
        routes.openLiveStack()
        assertEquals("LIVE", routes.stack.pages.last().argument)
        assertNull(routes.item)
        routes.openPostStack()
        // Tools opens an independent, source-less local task in the Tools stack.
        assertEquals(TOOLS, routes.stack.workspace)
        assertEquals(STACK, routes.stack.current)
        assertEquals("PLANETARY", routes.stack.pages.last().argument)
        assertNull(routes.item)
        val toolsPageId = routes.stack.pages.last().id
        assertNotEquals(mediaPageId, toolsPageId)
        // Switching back to Media restores its own sourced task; the Tools task stays separate.
        routes.select(MEDIA)
        assertEquals(MEDIA, routes.stack.workspace)
        assertEquals(STACK, routes.stack.current)
        assertEquals(mediaPageId, routes.stack.pages.last().id)
        assertEquals(item, routes.item)
        routes.select(TOOLS)
        assertEquals(toolsPageId, routes.stack.pages.last().id)
        assertNull(routes.item)
        // Back in Media walks the original media path.
        routes.select(MEDIA)
        routes.closePage()
        assertEquals(PLAYER, routes.stack.current)
    }

    @Test fun reopeningToolsPostStackReusesTheLocalTaskWithoutDuplicating() {
        val routes = RemoteWorkspaceNavigation()
        routes.select(TOOLS)
        routes.openPostStack()
        val page = routes.stack.pages.single()
        assertNull(routes.item)
        routes.openPostStack()
        assertEquals(listOf(page), routes.stack.pages)
        assertEquals(STACK, routes.stack.current)
    }

    @Test fun mediaPostStackStaysInMediaAndDoesNotHijackASuspendedToolsTask() {
        val routes = RemoteWorkspaceNavigation()
        routes.select(TOOLS)
        routes.openPostStack()
        val toolsPage = routes.stack.pages.single()
        assertNull(routes.item)
        val item = ObservatoryMediaItem("f-4", "Jupiter.ser", "SER")
        routes.select(MEDIA)
        routes.openPostStackFile(item)
        assertEquals(MEDIA, routes.stack.workspace)
        assertEquals(STACK, routes.stack.current)
        assertEquals(item, routes.item)
        assertNotEquals(toolsPage.id, routes.stack.pages.last().id)
        routes.select(TOOLS)
        assertEquals(toolsPage.id, routes.stack.pages.last().id)
        assertNull(routes.item)
    }

    @Test fun mediaPostStackDoesNotHijackASourceLessPageInTheSameStack() {
        val routes = RemoteWorkspaceNavigation()
        routes.select(MEDIA)
        routes.openPostStack()
        val local = routes.stack.pages.single()
        assertNull(routes.item)
        val item = ObservatoryMediaItem("f-5", "Jupiter.ser", "SER")
        routes.openPostStackFile(item)
        assertEquals(MEDIA, routes.stack.workspace)
        assertEquals(STACK, routes.stack.current)
        assertEquals(item, routes.item)
        val page = routes.stack.pages.last()
        assertNotEquals(local.id, page.id)
        assertEquals(local, routes.stack.pages.first())
        routes.closePage()
        assertEquals(STACK, routes.stack.current)
        assertNull(routes.item)
        assertEquals(listOf(local), routes.stack.pages)
    }

    @Test fun mediaPostStackCreatesAnIndependentPageForAnotherFileAndKeepsTheFirstSource() {
        val discarded = mutableListOf<Int>()
        val routes = RemoteWorkspaceNavigation(discardPage = { discarded.add(it) })
        val first = ObservatoryMediaItem("f-6", "Jupiter.ser", "SER")
        val second = ObservatoryMediaItem("f-7", "Saturn.ser", "SER")
        routes.select(MEDIA)
        routes.openPostStackFile(first)
        val firstPage = routes.stack.pages.single()
        assertEquals(first, routes.item)
        routes.openPostStackFile(second)
        val secondPage = routes.stack.pages.last()
        assertEquals(second, routes.item)
        assertNotEquals(firstPage.id, secondPage.id)
        assertEquals(listOf(firstPage, secondPage), routes.stack.pages)
        assertTrue(discarded.isEmpty())
        routes.closePage()
        assertEquals(listOf(firstPage), routes.stack.pages)
        assertEquals(first, routes.item)
    }

    @Test fun mediaPostStackReusesOnlyItsOwnStableFilePageInTheSameStack() {
        val discarded = mutableListOf<Int>()
        val routes = RemoteWorkspaceNavigation(discardPage = { discarded.add(it) })
        val item = ObservatoryMediaItem("f-8", "Saturn.ser", "SER")
        routes.select(MEDIA)
        routes.openPostStackFile(item)
        val page = routes.stack.pages.single()
        routes.openTargetLibrary()
        val targets = routes.stack.pages.last()
        assertEquals(TARGETS, routes.stack.current)
        routes.openPostStackFile(ObservatoryMediaItem("f-8", "Saturn renamed.ser", "SER"))
        assertEquals(listOf(page), routes.stack.pages)
        assertEquals(STACK, routes.stack.current)
        assertEquals("Saturn renamed.ser", routes.item?.name)
        assertTrue(targets.id in discarded)
    }

    @Test fun deviceVisitAndSettingsKeepTheParentTask() {
        val routes = RemoteWorkspaceNavigation()
        routes.select(TOOLS)
        routes.openSequence()
        routes.openDevice("mount")
        assertEquals(EQUIPMENT, routes.stack.workspace)
        assertEquals("mount", routes.equipmentKey)
        routes.toggleSettings()
        routes.closePage()
        routes.closePage()
        assertEquals(TOOLS, routes.stack.workspace)
        assertEquals(SEQUENCE, routes.stack.current)
    }

    @Test fun targetLibraryReturnsToItsCallerWithoutDuplicatingThePage() {
        val routes = RemoteWorkspaceNavigation()
        routes.openTargetLibrary()
        assertEquals(CAPTURE, routes.stack.workspace)
        assertEquals(TARGETS, routes.stack.current)
        routes.openTargetLibrary()
        assertEquals(1, routes.stack.pages.size)
        routes.closePage()
        assertEquals(CAPTURE, routes.stack.workspace)
        assertNull(routes.stack.current)
        assertTrue(routes.stack.pages.isEmpty())

        val item = ObservatoryMediaItem("f-3", "M42.fit", "FIT")
        routes.select(MEDIA)
        routes.openMediaItem(item)
        routes.openTargetLibrary()
        assertEquals(TARGETS, routes.stack.current)
        assertNull(routes.item)
        routes.closePage()
        assertEquals(PLAYER, routes.stack.current)
        assertEquals(item, routes.item)
        routes.closePage()
        assertNull(routes.stack.current)
    }

    @Test fun targetLibraryOpenedFromStarMapReturnsToStarMap() {
        val routes = RemoteWorkspaceNavigation()
        routes.select(STAR_MAP)
        routes.openTargetLibrary()
        assertEquals(STAR_MAP, routes.stack.workspace)
        assertEquals(TARGETS, routes.stack.current)
        routes.closePage()
        assertEquals(STAR_MAP, routes.stack.workspace)
        assertNull(routes.stack.current)
    }

    @Test fun equipmentDeviceKeysMatchTheSharedEquipmentPage() {
        assertEquals("filter_wheel", remoteEquipmentDeviceKey("filter"))
        assertEquals("mount", remoteEquipmentDeviceKey("mount"))
        assertEquals("focuser", remoteEquipmentDeviceKey("focuser"))
    }
}
