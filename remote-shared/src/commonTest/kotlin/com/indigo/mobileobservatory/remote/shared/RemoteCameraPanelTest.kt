package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.camera.GainControlKind
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.ui.components.ControlPanelSection
import com.indigo.mobileobservatory.ui.components.RoiEditing
import com.indigo.mobileobservatory.ui.components.RoiEditingLimits
import com.indigo.mobileobservatory.ui.components.controlPanelSections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteCameraPanelTest {
    private val snapshot = parseStateResponse(
        """{
            "role":"control", "control":{"isController":true,"held":true,"epoch":12},
            "protocol":{"version":2,"capabilities":["camera.exposure","camera.roi","camera.binning"]},
            "camera":{
                "state":"Connected", "name":"Test", "serialNumber":"test-1",
                "width":2048, "height":1536, "detectedBitDepth":12, "bayer":true,
                "imagingWidth":1024, "imagingHeight":768, "binning":2, "binningUsesHardware":true,
                "roi":{"x":0,"y":0,"width":1024,"height":768}, "supportsHostRoi":true,
                "roiMinWidth":32, "roiMinHeight":16, "roiWidthStep":16, "roiHeightStep":8,
                "roiOffsetXStep":4, "roiOffsetYStep":2,
                "coolingInfo":{"hasTec":true,"canSetTarget":true,"targetMinTenths":-300,"targetMaxTenths":300},
                "pixelFormat":"BAYER_RG16", "supportedPixelFormats":["BAYER_RG8","BAYER_RG16"],
                "gainBusy":true, "gainCapability":{"kind":"ISO","min":100,"max":800,"allowedValues":[100,200,800],
                    "presets":[{"label":"Native","value":200}]},
                "longExposureProgress":"8s", "roiApplying":true,
                "offset":0.5,"offsetStep":0.1,"usbBandwidth":30,"usbBandwidthMin":1,"usbBandwidthMax":50
            },
            "frames":{"main":7,"histogram":{"bins":[3,6,8,1],"maxCount":8,"blackPoint":1,"whitePoint":3},
                "coolingHistory":[{"ts":56,"sensor":15,"power":22.5}]}
        }"""
    )
    private val state = RemoteUiState(phase = RemoteConnectionPhase.CONNECTED, snapshot = snapshot,
        role = RemoteWorkspaceRole.CONTROL, isController = true, connectedAtMs = 14L)

    @Test fun nativeParametersUseTheCameraReadbackAndOffsets() {
        val camera = state.toObservatorySessionUi(false).camera
        assertTrue(camera.connected && camera.supportsRoi && camera.supportsBinning)
        assertTrue(camera.roiApplying && camera.gainBusy && camera.bayer && camera.binningUsesHardware)
        assertEquals("8s", camera.longExposureProgress)
        assertEquals(0.1f, camera.offsetStep)
        assertEquals(12, camera.detectedBitDepth)
        assertEquals(2048, camera.sensorWidth)
        assertEquals(1024, camera.imagingWidth)
        assertTrue(camera.canSetTarget && camera.coolingSupported)
        assertEquals(-300, camera.targetTempMinTenths)
        assertEquals(1..50, camera.usbBandwidthRange)
        val capability = assertNotNull(camera.gainCapability)
        assertEquals(GainControlKind.ISO, capability.kind)
        assertEquals(listOf(100f, 200f, 800f), capability.allowedValues)
        assertEquals("Native", capability.presets.single().label)
        assertEquals(ControlPanelSection.entries.toList(), controlPanelSections(true, true))
    }

    @Test fun roiControlsRespectTheBinnedDeviceGridBeforeApply() {
        val camera = state.toObservatorySessionUi(false).camera
        val limits = with(camera.roi) {
            RoiEditingLimits(camera.imagingWidth, camera.imagingHeight, minWidth, minHeight,
                widthStep, heightStep, offsetXStep, offsetYStep)
        }
        val draft = RoiEditing.normalize(Roi(27, 57, 489, 481), limits)
        assertEquals(Roi(24, 56, 480, 480), draft)
        assertEquals(1024, camera.roi.width)
        val apply = RemoteCommands.setRoi(draft.x, draft.y, draft.width, draft.height)
        assertEquals("camera.roi.set", apply.str("type"))
        assertEquals(24, apply.integer("x"))
        assertEquals(480, apply.integer("height"))
        assertEquals(3, RemoteCommands.setBinning(3).integer("value"))
    }

    @Test fun changingOrHidingThePanelClearsPrivateChartsWithoutRemappingPages() {
        assertEquals(snapshot.frames, snapshot.frames.forPanel(RemoteCameraPanel.BOTH))
        val image = snapshot.frames.forPanel(RemoteCameraPanel.IMAGE)
        assertEquals(listOf(3,6,8,1), image.histogram?.bins)
        assertTrue(image.coolingHistory.isEmpty())
        val cooler = snapshot.frames.forPanel(RemoteCameraPanel.DEVICE)
        assertNull(cooler.histogram)
        assertEquals(22.5f, cooler.coolingHistory.single().powerPct)
        val hidden = snapshot.frames.forPanel(null)
        assertNull(hidden.histogram)
        assertTrue(hidden.coolingHistory.isEmpty())
        assertEquals(7L, hidden.main)
        assertEquals(state.workspaceInput(), state.copy(snapshot = snapshot.copy(frames = hidden)).workspaceInput())
    }

    @Test fun planetReadoutAndActionsStayWithTheActiveController() {
        val raw = """{
            "role":"control", "control":{"isController":true},
            "camera":{"state":"Connected"},
            "planetTracking":{"mode":"SOFTWARE","phase":"SOFTWARE","fraction":0.5,"detectionIntervalMs":500,
                "width":1024,"height":768,"outputWidth":256,"outputHeight":192,"outputBin":2,
                "target":{"x":412.5,"y":335.5},"crop":{"x":156,"y":144,"width":512,"height":384}}
        }"""
        val active = state.copy(snapshot = parseStateResponse(raw))
        val planet = assertNotNull(active.toObservatorySessionUi(false).camera.planet)
        assertEquals(Roi(156, 144, 512, 384), planet.crop)
        assertEquals(256, planet.outputWidth)
        assertEquals(500, planet.detectionIntervalMs)
        assertEquals(412.5, planet.targetX)
        assertFalse(planet.mountAvailable)
        assertNull(active.copy(isController = false).toObservatorySessionUi(false).camera.planet)
        assertNull(parseStateResponse(raw.replaceFirst("control", "view")).planet)
        val configure = RemoteCommands.configurePlanetTracking("SOFTWARE", .5, 500)
        assertEquals("planetTracking.configure", configure.str("type"))
        assertEquals("SOFTWARE", configure.str("mode"))
        assertEquals(.5, configure.dbl("fraction"))
        assertEquals(500, configure.integer("detectionIntervalMs"))
        assertEquals("planetTracking.arm", RemoteCommands.armPlanetTracking().str("type"))
    }

    @Test fun olderHostsAndViewersDoNotEnableWrites() {
        val old = state.copy(snapshot = snapshot.copy(capabilities = emptySet())).toObservatorySessionUi(false)
        assertFalse(old.camera.supportsBinning)
        assertFalse(old.camera.supportsRoi)
        assertFalse(state.copy(phase = RemoteConnectionPhase.RECONNECTING).toObservatorySessionUi(false).canControl)
        val viewer = state.copy(role = RemoteWorkspaceRole.VIEW, isController = false,
            snapshot = snapshot.copy(role = RemoteWorkspaceRole.VIEW))
        assertFalse(viewer.toObservatorySessionUi(false).canControl)
    }
}
