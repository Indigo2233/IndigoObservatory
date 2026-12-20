package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatoryRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RemoteProtocolTest {
    @Test
    fun downloadTicketBindsToPairedOriginAndSelectedFile() {
        val base = "http://indigo.local"
        val path = "/api/v1/files/f-123?ticket=ABC_123-abc"
        assertEquals(base + path, validateDownloadTicketUrl(base, "f-123", path))
        assertEquals(base + path, validateDownloadTicketUrl(base, "f-123", base + path))
        listOf(
            "http://other.local$path", "$base.example.com$path", "//$path", "javascript:void(0)",
            path.replace("f-123", "f-456"), "$path&another=value", "$path#fragment",
            "/api/v1/files/f-123?ticket="
        ).forEach { url ->
            assertFailsWith<RemoteProtocolException> { validateDownloadTicketUrl(base, "f-123", url) }
        }
    }

    @Test
    fun parsesHostStateSnapshotFields() {
        val snapshot = parseStateResponse(SAMPLE_STATE)
        assertEquals(RemoteWorkspaceRole.CONTROL, snapshot.role)
        assertEquals(2, snapshot.protocolVersion)
        assertTrue(snapshot.supports("camera.gain"))
        assertTrue(snapshot.control.isController)
        assertEquals(3, snapshot.host.clients)
        assertTrue(snapshot.host.useHotspot)
        assertEquals("INDIGO-HOST", snapshot.host.hotspotSsid)
        assertEquals(78, snapshot.power.batteryPercent)
        assertTrue(snapshot.camera.connected)
        assertEquals("ZWO ASI585MC", snapshot.camera.name)
        assertEquals(1_000_000.0, snapshot.camera.exposureUs)
        assertEquals(1.0, snapshot.camera.exposureSeconds)
        assertEquals(120.5, snapshot.camera.gain)
        assertEquals("Gain", snapshot.camera.gainLabel)
        assertEquals(12.0, snapshot.camera.sensorTemperatureC)
        assertEquals(200, snapshot.camera.targetTempTenths)
        assertEquals(20.0, snapshot.camera.targetTemperatureC)
        assertTrue(snapshot.camera.coolerOn)
        assertTrue(snapshot.camera.coolingSupported)
        assertEquals("ZWO", snapshot.camera.supportedPixelFormats.first())
        assertEquals(1.0, snapshot.mount.raHours)
        assertEquals(-10.0, snapshot.mount.decDegrees)
        assertEquals("SIDEREAL", snapshot.mount.trackingRate)
        assertTrue(snapshot.focuser.connected)
        assertEquals(12_340, snapshot.focuser.position)
        assertTrue(snapshot.guide.running)
        assertEquals(0.53, snapshot.guide.totalRmsPx)
        assertEquals(1, snapshot.guide.starCount)
        assertEquals("running", snapshot.sequence.phase)
        assertEquals(2, snapshot.sequence.framesDone)
        assertEquals(5, snapshot.sequence.plannedFrames)
        assertEquals(5.0, snapshot.sequence.exposureSeconds)
        assertEquals(100, snapshot.sequence.gain)
        assertEquals(4, snapshot.sequence.count)
        assertEquals("stack", snapshot.frames.preferredKind)
        assertEquals(41L, snapshot.frames.preferredSequence)
        assertEquals("READY", snapshot.polarSolve.status)
        assertEquals(12, snapshot.polarSolve.matchedStars)
        assertEquals("SOLVING", snapshot.plateSolve.status)
        assertEquals("solar", snapshot.solarScan.phase.lowercase())
        assertTrue(snapshot.accessories.filterWheel.connected)
        assertEquals("CONTINUOUS", snapshot.camera.autoExposureMode)
        assertEquals("ONCE", snapshot.camera.awbMode)
        assertEquals("RGGB", snapshot.camera.cfa)
        assertEquals(3, snapshot.camera.usbBandwidth)
        assertEquals(0, snapshot.camera.usbBandwidthMin)
        assertEquals(10, snapshot.camera.usbBandwidthMax)
        assertTrue(snapshot.camera.supportsRoi)
        assertEquals(16, snapshot.camera.roiMinWidth)
        assertEquals(2, snapshot.camera.roiOffsetXStep)
        assertEquals("Stabilizing", snapshot.camera.rampStatus)
        assertEquals("MONO16", snapshot.guide.pixelFormat)
        assertEquals(listOf("MONO16", "MONO8"), snapshot.guide.supportedPixelFormats)
        assertEquals("LCG", snapshot.guide.readoutMode)
        assertEquals("LCG", snapshot.guide.supportedReadoutModes.single())
        assertEquals("Gain", snapshot.guide.gainCapability?.label)
        assertEquals(200.0, snapshot.guide.gainCapability?.max)
        assertEquals("ZWO-123", snapshot.camera.serialNumber)
        assertEquals("M42", snapshot.capture.targetName)
        assertEquals("DARK", snapshot.capture.calibration)
        assertEquals("TIME", snapshot.recording.limitType)
        assertEquals(30, snapshot.recording.limitValue)
        assertEquals(12, snapshot.guide.calibrationSteps)
        assertEquals(0.75, snapshot.guide.raAggressiveness)
        assertTrue(snapshot.guide.reverseRa)
        assertEquals("LOW_PASS", snapshot.guide.decAlgorithm)
        assertEquals(listOf("M42 深空"), snapshot.sequence.templates)
        assertEquals(2, snapshot.devices.mainCameras.size)
        assertEquals("ZWO-123", snapshot.devices.mainCameras.first().serialNumber)
        assertEquals(1, snapshot.devices.guideCameras.size)
        assertEquals("FILTER_WHEEL", snapshot.devices.accessories.first().type)
        assertEquals(2, snapshot.accessories.powerBox.dcOutputs.size)
        assertTrue(snapshot.accessories.powerBox.dcOutputs[0])
        assertFalse(snapshot.accessories.powerBox.dcOutputs[1])
        assertTrue(snapshot.accessories.powerBox.usbMasterSupported)
        assertEquals(true, snapshot.accessories.powerBox.usbMasterEnabled)
        assertEquals(1, snapshot.accessories.powerBox.dewHeaters.size)
        val heater = snapshot.accessories.powerBox.dewHeaters.single()
        assertEquals(3, heater.index)
        assertTrue(heater.enabled)
        assertEquals("MANUAL_PWM", heater.mode)
        assertEquals(35.0, heater.outputValue)
        assertEquals(listOf("AUTOMATIC", "MANUAL_PWM", "BINARY_SWITCH"), heater.supportedModes)
    }

    @Test
    fun rejectsFailedStateBody() {
        assertFailsWith<RemoteProtocolException> {
            parseStateResponse("""{"ok":false,"message":"session expired"}""")
        }
    }

    @Test
    fun parsesFilePageAndCommandResponses() {
        val page = parseFilePage(
            """{"ok":true,"total":2,"offset":0,"limit":100,"files":[{"id":"abc123","name":"M42.fit","relativePath":"captures/M42.fit","scope":"captures","kind":"FITS","size":1048576,"modifiedMs":1000}]}"""
        )
        assertEquals(2, page.total)
        assertEquals(1, page.files.size)
        assertEquals("M42.fit", page.files.single().name)
        val accepted = parseCommandResponse("""{"ok":true,"message":"command accepted","commandId":"cmd-1","result":{"sequence":4}}""")
        assertTrue(accepted.ok)
        assertEquals(4, accepted.result?.integer("sequence"))
        val rejected = parseCommandResponse("""{"ok":false,"message":"another control client currently owns the host"}""")
        assertFalse(rejected.ok)
        assertEquals("another control client currently owns the host", rejected.message)
    }

    @Test
    fun encodesCommandsMatchingHostWireContract() {
        val gain = RemoteCommands.setGain(120.0)
        assertEquals("gain.set", gain.str("type"))
        assertEquals(120.0, gain.dbl("value"))
        val goto = RemoteCommands.mountGoto("M42", 5.5, -5.25, "j2000")
        assertEquals("mount.goto", goto.str("type"))
        assertTrue(goto.bool("confirmed") == true)
        assertEquals("J2000", goto.str("frame"))
        val start = RemoteCommands.startManualMove("owner-token-1234", "north")
        assertEquals("mount.manual.start", start.str("type"))
        assertEquals("NORTH", start.str("direction"))
        assertEquals(1200, start.integer("durationMs"))
        val sequence = RemoteCommands.configureSequence("M42", 5.5, -5.25, 10.0, 100, 20)
        assertEquals("sequence.configure", sequence.str("type"))
        assertEquals(100, sequence.integer("gain"))
        val solve = RemoteCommands.captureAndSolveCurrentFrame(1_000_000.0, 120.0, 400.0, 2.9)
        assertEquals("camera.solveCurrent", solve.str("type"))
        assertNotNull(buildRemoteEnvelope(gain, "web-123-abc").str("commandId"))

        val rename = RemoteCommands.renameRemoteFile("f-0001", "M42-Ha")
        assertEquals("file.rename", rename.str("type"))
        assertEquals("f-0001", rename.str("fileId"))
        assertEquals("M42-Ha", rename.str("stem"))
        assertEquals("file.restore", RemoteCommands.restoreRemoteFile("t-0001").str("type"))
        assertEquals("file.trash.delete", RemoteCommands.deleteRemoteTrashFile("t-0001").str("type"))
        val solarHold = RemoteCommands.solarHoldManualMove("west", "solar-token-1234", manual = true)
        assertEquals("solar.manual.hold", solarHold.str("type"))
        assertEquals("WEST", solarHold.str("direction"))
        assertEquals("solar-token-1234", solarHold.str("token"))
        assertTrue(solarHold.bool("manual") == true)
        val solarRelease = RemoteCommands.solarReleaseManualMove("solar-token-1234")
        assertEquals("solar.manual.release", solarRelease.str("type"))
        val dewMode = RemoteCommands.setPowerBoxDewMode(3, "manual_pwm")
        assertEquals("powerBox.dew.mode.set", dewMode.str("type"))
        assertEquals(3, dewMode.integer("index"))
        assertEquals("MANUAL_PWM", dewMode.str("mode"))
        val rotator = RemoteCommands.moveRotatorTo(42.5)
        assertEquals("rotator.moveTo", rotator.str("type"))
        assertEquals(42.5, rotator.dbl("angleDegrees"))
        val connectMain = RemoteCommands.connectMainCamera("ZWO-123")
        assertEquals("camera.main.connect", connectMain.str("type"))
        assertEquals("ZWO-123", connectMain.str("serialNumber"))
        val switchMain = RemoteCommands.switchMainCamera("PO-456")
        assertEquals("camera.main.switch", switchMain.str("type"))
        val guideConnect = RemoteCommands.connectGuideCamera("GUIDE-1")
        assertEquals("guide.camera.connect", guideConnect.str("type"))
        val accessoryConnect = RemoteCommands.connectAccessory("filter", 101, "EFW")
        assertEquals("accessory.connect", accessoryConnect.str("type"))
        assertEquals("FILTER", accessoryConnect.str("destination"))
        assertEquals(101, accessoryConnect.integer("usbDeviceId"))
        val precision = RemoteCommands.startPrecisionGoto("M42", 5.5, -5.25, "J2000", 3.0)
        assertEquals("mount.precisionGoto.start", precision.str("type"))
        assertEquals(3.0, precision.dbl("toleranceArcmin"))
        val loadTemplate = RemoteCommands.loadSequenceTemplate("sequence", "M42 深空")
        assertEquals("sequence.template.load", loadTemplate.str("type"))
        assertEquals("sequence", loadTemplate.str("kind"))
        val guideAlgo = RemoteCommands.setGuideDecAlgorithm("low_pass")
        assertEquals("guide.decAlgorithm.set", guideAlgo.str("type"))
        assertEquals("LOW_PASS", guideAlgo.str("algorithm"))
        val cfa = RemoteCommands.setCameraCfa("rggb")
        assertEquals("camera.cfa.set", cfa.str("type"))
        assertEquals("RGGB", cfa.str("mode"))
        val recordFormat = RemoteCommands.setRecordFormat("ser")
        assertEquals("camera.recordFormat.set", recordFormat.str("type"))
        assertEquals("SER", recordFormat.str("format"))
        val target = RemoteCommands.setTargetName("M42")
        assertEquals("capture.target.set", target.str("type"))
        assertEquals("M42", target.str("name"))
        val calibration = RemoteCommands.setCalibrationType("DARK")
        assertEquals("capture.calibration.set", calibration.str("type"))
        assertEquals("DARK", calibration.str("calibration"))
        val recordLimit = RemoteCommands.setRecordLimit("TIME", 30)
        assertEquals("camera.recordLimit.set", recordLimit.str("type"))
        assertEquals("TIME", recordLimit.str("limitType"))
        assertEquals(30, recordLimit.integer("value"))
        val roi = RemoteCommands.setRoi(0, 0, 1920, 1080)
        assertEquals("camera.roi.set", roi.str("type"))
        assertEquals(1920, roi.integer("width"))
        assertEquals(1080, roi.integer("height"))
        val wheel = RemoteCommands.configureFilterWheel(3, true, listOf("L", "R", "G"))
        assertEquals("filterWheel.configure", wheel.str("type"))
        assertEquals(3, wheel.integer("count"))
        assertTrue(wheel.bool("bidirectional") == true)
        assertEquals("stack.continue", RemoteCommands.continueLiveStack().str("type"))
        assertEquals("stack.reset", RemoteCommands.resetLiveStack().str("type"))
    }

    @Test
    fun mapsSnapshotAndPermissionsIntoSharedBusinessSession() {
        val snapshot = parseStateResponse(SAMPLE_STATE)
        val state = RemoteUiState(
            phase = RemoteConnectionPhase.CONNECTED,
            role = RemoteWorkspaceRole.CONTROL,
            isController = true,
            snapshot = snapshot,
            mediaPreview = RemoteMediaPreview("f-1", "M42.jpg", "JPG"),
            files = RemoteFilesState(
                loaded = true,
                scope = "captures",
                total = 1,
                files = listOf(
                    RemoteFileEntry(
                        id = "f-1",
                        name = "M42.jpg",
                        relativePath = "captures/JPG/M42.jpg",
                        scope = "captures",
                        kind = "JPG",
                        size = 2048,
                        modifiedMs = 1000
                    )
                )
            )
        )
        val ui = state.toObservatorySessionUi()
        assertEquals(ObservatoryRole.CONTROL, ui.role)
        assertTrue(ui.canControl)
        assertEquals("Gain", ui.camera.gainCapability?.label)
        assertEquals(3, ui.camera.usbBandwidth)
        assertEquals(0..10, ui.camera.usbBandwidthRange)
        assertEquals(16, ui.camera.roi.minWidth)
        assertEquals("Stabilizing", ui.camera.rampStatus)
        assertTrue(ui.mount.connected)
        assertEquals("MONO16", ui.guide.pixelFormat)
        assertEquals(200f, ui.guide.gainCapability?.max)
        assertEquals("running", ui.sequence.phase)
        assertEquals("M42", ui.stack.target)
        assertEquals(9, ui.equipment.devices.size)
        assertTrue(ui.equipment.filterWheel.connected)
        assertEquals(2, ui.equipment.powerBox.dcOutputs.size)
        assertEquals(ObservatoryMediaCategory.PHOTOS, ui.media.category)
        assertEquals("M42.jpg", ui.media.items.single().name)
        assertTrue(ui.capabilities.filesRead)
        assertTrue(ui.capabilities.filesDownload)
        assertFalse(ui.capabilities.sequenceTargetAdd)
        assertEquals("M42", ui.targets.selected?.id)
        assertTrue(ui.targets.selected?.hasPosition == true)

        val formattedTarget = state.copy(
            snapshot = parseStateResponse(
                SAMPLE_STATE.replace("\"targetName\": \"M42\"", "\"targetName\": \"M 42 · Orion Nebula\"")
            )
        ).toObservatorySessionUi()
        assertEquals("M42", formattedTarget.targets.selected?.id)
        assertTrue(formattedTarget.targets.selected?.hasPosition == true)

        val solarTarget = state.copy(
            snapshot = parseStateResponse(
                SAMPLE_STATE.replace("\"targetName\": \"M42\"", "\"targetName\": \"Jupiter\"")
            )
        ).toObservatorySessionUi()
        assertEquals("Jupiter", solarTarget.targets.selected?.id)
        assertFalse(solarTarget.targets.selected?.hasPosition == true)

        val viewerState = state.copy(
            role = RemoteWorkspaceRole.VIEW,
            isController = false,
            snapshot = snapshot.copy(role = RemoteWorkspaceRole.VIEW)
        )
        val viewer = viewerState.toObservatorySessionUi()
        assertEquals(ObservatoryRole.VIEW, viewer.role)
        assertFalse(viewer.canControl)
        assertFalse(viewer.control.canClaim)
        assertFalse(viewer.capabilities.filesRead)
        assertFalse(viewer.capabilities.filesDownload)
        assertEquals("M42.jpg", ui.mediaPreview?.name)
        assertTrue(viewer.media.items.isEmpty())
        assertEquals(null, viewer.mediaPreview)
        val revoked = state.copy(snapshot = snapshot.copy(
            control = snapshot.control.copy(isController = false)
        )).toObservatorySessionUi()
        assertFalse(revoked.capabilities.filesDownload)
        assertTrue(revoked.media.items.isEmpty())
        assertEquals(null, revoked.mediaPreview)
    }

    @Test
    fun guideCanvasUsesSensorPixelsAndPrivateTelemetry() {
        val wire = SAMPLE_STATE.replace("\"stars\": [{", """
            "frameWidth":1920, "frameHeight":1080, "primaryStar":{"x":384,"y":270},
            "referenceStars":[{"x":384,"y":270},{"x":-1,"y":2}],
            "history":[[1,0.5,-1],[2,0.4,-0.9,100,20,0.1,-0.2],["bad"]],
            "stars":[{""")
        val data = requireNotNull(parseStateResponse(wire).guide.visuals)
        assertEquals(1920, data.width)
        assertEquals(1080, data.height)
        assertEquals(data.primary, data.references.single())
        assertEquals(2, data.history.size)
        assertEquals(0, data.history.first().raPulseMs)
        assertEquals(-0.2f, data.history.last().decCorrectionPx)
        assertEquals(null, parseStateResponse(wire.replace("\"isController\": true", "\"isController\": false")).guide.visuals)
        assertEquals(null, parseStateResponse(wire.replace("\"role\": \"control\"", "\"role\": \"view\"")).guide.visuals)
    }

    private companion object {
        val SAMPLE_STATE = """
        {
          "ok": true,
          "role": "control",
          "protocol": {"version": 2, "minimumClientVersion": 2, "capabilities": [
            "camera.gain", "camera.exposure", "frame.main", "camera.roi", "files.browse", "files.trash",
            "sequence.simple", "stack.control", "plate.solve", "polar.solve", "solar.scan",
            "mount.goto", "guide.control", "filterWheel.control", "cover.control", "rotator.control", "powerBox.control"
          ]},
          "client": {"id": "session-1", "kind": "android"},
          "control": {"held": true, "isController": true, "expiresAt": "2026-12-19T12:00:00Z"},
          "host": {
            "phase": "RUNNING", "clients": 3, "useHotspot": true, "hotspotSsid": "INDIGO-HOST",
            "addresses": ["192.168.43.1"], "message": null,
            "polarSolve": {"sequence": 2, "status": "READY", "message": null, "matchedStars": 12, "raDeg": 180.0, "decDeg": 30.0},
            "plateSolve": {"sequence": 3, "status": "SOLVING", "message": null, "matchedStars": 0, "hints": {"width": 3840, "height": 2160, "focalLengthMm": 400.0, "pixelSizeUm": 2.9}},
            "solarScan": {"phase": "SOLAR", "busy": false, "slitMode": "AUTO"}
          },
          "power": {"batteryPercent": 78, "externalPower": true, "thermalStatus": 2, "imageFps": 10.0},
          "camera": {
            "state": "Connected", "name": "ZWO ASI585MC", "serialNumber": "ZWO-123", "autoExposureMode": "CONTINUOUS", "awbMode": "ONCE", "cfa": "RGGB", "exposureUs": 1000000.0, "exposureUiMinUs": 100.0, "exposureUiMaxUs": 3600000000.0,
            "gain": 120.5, "gainLabel": "Gain", "gainCapability": {"label": "Gain", "min": 0, "max": 400, "step": 1, "writable": true},
            "offset": 30.0, "binning": 1, "pixelFormat": "BAYER_RG10", "supportedPixelFormats": ["ZWO", "MONO8"],
            "readoutMode": "NORMAL", "imagingWidth": 3840, "imagingHeight": 2160, "roi": {"x": 0, "y": 0, "width": 3840, "height": 2160},
            "usbBandwidth": 3, "usbBandwidthMin": 0, "usbBandwidthMax": 10,
            "supportsHostRoi": true, "roiMinWidth": 16, "roiMinHeight": 16,
            "roiWidthStep": 16, "roiHeightStep": 16, "roiOffsetXStep": 2, "roiOffsetYStep": 2,
            "previewPaused": false, "fps": 9.5, "autoStretch": true, "lp750Enabled": false, "coolerOn": true,
            "targetTempTenths": 200, "sensorTemperatureC": 12.0, "coolingPowerPct": 55.0,
            "rampStatus": "Stabilizing",
            "coolingInfo": {"hasTec": true, "targetMinTenths": -1000, "targetMaxTenths": 500}
          },
          "capture": {"targetName": "M42", "calibration": "DARK", "captureFormat": "FITS", "recordFormat": "MP4"},
          "recording": {"active": true, "format": "FITS", "limitType": "TIME", "limitValue": 30, "frameCount": 12, "durationMs": 60000, "bytes": 1048576},
          "mount": {
            "state": "Connected", "motion": "idle", "trackingEnabled": true, "trackingRate": "SIDEREAL", "slewRate": "RATE_MAX",
            "raHours": 1.0, "decDegrees": -10.0, "site": {"latitudeDeg": 31.2, "longitudeDeg": 121.5},
            "capabilities": {"goto": true, "home": true}
          },
          "focuser": {"connected": true, "position": 12340, "moving": false, "temperatureC": 15.0, "info": {"minPosition": 0, "maxPosition": 100000}},
          "guide": {"connected": true, "running": true, "locked": true, "status": "Guiding", "exposureUs": 250000.0, "gain": 60.0, "pixelFormat": "MONO16", "supportedPixelFormats": ["MONO16", "MONO8"], "readoutMode": "LCG", "supportedReadoutModes": ["LCG"], "gainCapability": {"label": "Gain", "min": 0, "max": 200, "step": 1, "writable": true}, "totalRmsPx": 0.53, "stars": [{"x": 100, "y": 100}], "calibrationSteps": 12, "calibrationDistancePx": 30.0, "calibrationPulseMs": 900, "raAggressiveness": 0.75, "decAggressiveness": 0.65, "minMovePx": 0.25, "decMinMovePx": 0.3, "reverseRa": true, "reverseDec": false, "decAlgorithm": "LOW_PASS"},
          "sequence": {"phase": "running", "framesDone": 2, "plannedFrames": 5, "title": "M42", "exposureSeconds": 5.0, "gain": 100, "count": 4, "rows": [{"exposureSeconds": 5.0, "gain": 100, "count": 4}], "templates": ["M42 深空"], "setTemplates": [], "savedTargets": ["M42"]},
          "stack": {"phase": "running", "target": "M42", "received": 12, "accepted": 10, "rejected": 1, "dropped": 1, "stars": 42, "rmsPixels": 0.7},
          "frames": {"main": 100, "stack": 41, "guide": 10, "preferred": "stack"},
          "solveCapture": {"sequence": 2, "status": "READY"},
          "devices": {
            "mainCameras": [{"index": 0, "name": "ZWO ASI585MC", "serialNumber": "ZWO-123", "brand": "ZWO"}, {"index": 1, "name": "Player One", "serialNumber": "PO-456", "brand": "PLAYER_ONE"}],
            "guideCameras": [{"index": 0, "name": "Guide Cam", "serialNumber": "GUIDE-1", "brand": "QHY"}],
            "accessories": [{"name": "EFW", "type": "FILTER_WHEEL", "usbDeviceId": 101, "serialRoles": null, "probing": false}]
          },
          "accessories": {
            "filterWheel": {"connected": true, "position": 2, "slotCount": 5, "slotNames": ["L", "R", "G", "B", "H"], "bidirectional": true},
            "cover": {"connected": true, "coverState": "OPEN", "calibratorState": "ON", "brightness": 120, "maxBrightness": 255},
            "rotator": {"connected": true, "angleDegrees": 42.5, "moving": false, "reversed": false, "hold": true, "supportsHold": true},
            "powerBox": {
              "connected": true,
              "capabilities": {
                "identity": "Gemini", "firmware": 1,
                "dcOutputs": [{"kind": "DC", "index": 0, "commandAddress": 1}, {"kind": "DC", "index": 1, "commandAddress": 2}],
                "usbMasterOutput": {"kind": "USB", "index": 0, "commandAddress": 3},
                "usbOutputs": [{"kind": "USB", "index": 0, "commandAddress": 4}],
                "dewHeaters": [{"index": 3, "commandAddress": 5, "supportedModes": ["AUTOMATIC", "MANUAL_PWM", "BINARY_SWITCH"], "supportsEnabledSwitch": true, "manualOutputMaximum": 100}]
              },
              "telemetry": {
                "dcOutputs": [true, false], "usbMasterEnabled": true, "usbOutputs": [true],
                "dewHeaters": [{"enabled": true, "mode": "MANUAL_PWM", "outputValue": 35.0}],
                "inputVoltageV": 12.1, "outputPowerW": 8.4, "ambientTemperatureC": 12.3
              }
            }
          }
        }
        """.trimIndent()
    }
}
