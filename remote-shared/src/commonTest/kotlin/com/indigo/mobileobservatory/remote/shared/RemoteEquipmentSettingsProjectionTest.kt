package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentSettingsKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteEquipmentSettingsProjectionTest {
    private val rawState = Json.parseToJsonElement(
        """
        {
          "camera": {
            "nativeReadoutModeId": "mode-1",
            "nativeReadoutModes": [{"id": "mode-1", "displayName": "Mode 1"}],
            "supportsOverscan": true,
            "defaults": {
              "readoutMode": "NORMAL",
              "nativeReadoutModeId": "mode-0",
              "gain": 120.0,
              "offset": 30.0,
              "pixelFormat": "RAW16",
              "includeOverscan": true
            }
          },
          "focuser": {
            "info": {"name": "ZWO EAF"},
            "defaults": {
              "fineStep": 5,
              "coarseStep": 25,
              "maxStep": 6000,
              "direction": 1,
              "backlashSteps": 12,
              "backlashDirection": 1
            }
          },
          "accessories": {
            "cover": {
              "defaults": {
                "openAngle": 170,
                "closedAngle": 5,
                "workingAngle": 90,
                "brightness": 400
              }
            },
            "rotator": {
              "stepsPerDegree": 240,
              "supportsHold": true
            },
            "powerBox": {
              "capabilities": {
                "identity": "Gemini Power Box",
                "dcOutputs": [{"index": 0, "commandAddress": 1}],
                "usbMasterOutput": {"index": 0, "commandAddress": 2},
                "usbOutputs": [{"index": 2, "commandAddress": 3}],
                "dewHeaters": [{"index": 0, "commandAddress": 1}]
              },
              "interfaceNames": {
                "dc:1": "Camera",
                "usb-master:2": "Accessories",
                "usb:3": "Guide",
                "dew:1": "Dew guard"
              }
            }
          }
        }
        """.trimIndent()
    ).jsonObject

    @Test
    fun parsesActiveControllerEquipmentDefaultsAndCapabilities() {
        val projection = parseRemoteEquipmentSettingsProjection(rawState)

        assertEquals("mode-0", projection.camera?.defaults?.nativeReadoutModeId)
        assertEquals("mode-1", projection.camera?.currentNativeReadoutModeId)
        assertEquals(true, projection.camera?.supportsOverscan)
        assertEquals("ZWO EAF", projection.focuser?.name)
        assertEquals(25, projection.focuser?.defaults?.coarseStep)
        assertEquals(400, projection.cover?.defaults?.brightness)
        assertEquals(240, projection.rotator?.stepsPerDegree)
        assertEquals("Gemini Power Box", projection.powerBox?.identity)
        assertEquals(4, projection.powerBox?.targets?.size)
        assertEquals("Dew guard", projection.powerBox?.interfaceNames?.get("dew:1"))
    }

    @Test
    fun activeControllerReceivesEquipmentSettingsInsideRemoteSnapshot() {
        val snapshot = parseStateResponse(stateBody("control", isController = true))

        val equipment = assertNotNull(snapshot.equipmentSettings)
        assertEquals("ZWO EAF", equipment.focuser?.name)
        assertEquals("Gemini Power Box", equipment.powerBox?.identity)
        assertEquals(4, equipment.powerBox?.targets?.size)
    }

    @Test
    fun viewersAndIdleControlRolesNeverReceiveEquipmentSettings() {
        assertNull(parseStateResponse(stateBody("view", isController = true)).equipmentSettings)
        assertNull(parseStateResponse(stateBody("view", isController = false)).equipmentSettings)
        assertNull(parseStateResponse(stateBody("control", isController = false)).equipmentSettings)
    }

    @Test
    fun mapsRemoteDefaultsToTheSameSettingsKeysAsTheNativePage() {
        val projection = parseRemoteEquipmentSettingsProjection(rawState)
        val remote = RemoteSnapshot(
            camera = RemoteCameraInfo(
                state = "Connected",
                name = "ASI585MC",
                serialNumber = "SN-585",
                pixelFormat = "RAW8",
                supportedPixelFormats = listOf("RAW8", "RAW16"),
                readoutMode = "NORMAL",
                supportedReadoutModes = listOf("NORMAL", "HIGH"),
                gain = 10.0,
                offset = 5.0,
                offsetMin = 0.0,
                offsetMax = 100.0,
                offsetLabel = "Offset"
            ),
            focuser = RemoteFocuserInfo(connected = true, position = 100, moving = true),
            accessories = RemoteAccessoriesInfo(
                filterWheel = RemoteFilterWheelInfo(
                    connected = true,
                    name = "EFW",
                    slotCount = 2,
                    slotNames = listOf("L", "R"),
                    bidirectional = true
                ),
                cover = RemoteCoverInfo(connected = true, deviceInfo = "DLC", maxBrightness = 1000),
                rotator = RemoteRotatorInfo(
                    connected = true,
                    deviceInfo = "Wanderer",
                    reversed = true,
                    hold = true
                ),
                powerBox = RemotePowerBoxInfo(connected = true)
            )
        )

        val camera = remoteEquipmentSettingsSnapshot(remote, projection, "main_camera")
        assertEquals("camera:SN-585", camera?.deviceKey)
        assertEquals(ObservatoryEquipmentSettingsKind.CAMERA, camera?.kind)
        assertEquals("mode-0", camera?.values?.get("native"))
        assertEquals("RAW16", camera?.values?.get("format"))
        assertEquals("120.0", camera?.values?.get("gain"))
        assertEquals("1", camera?.values?.get("overscan"))

        val focuser = remoteEquipmentSettingsSnapshot(remote, projection, "focuser")
        assertEquals("ZWO EAF", focuser?.title)
        assertTrue(focuser?.busy == true)
        assertEquals("12", focuser?.values?.get("backlash"))

        val wheel = remoteEquipmentSettingsSnapshot(remote, projection, "filter_wheel")
        assertEquals("2", wheel?.values?.get("count"))
        assertEquals("1", wheel?.values?.get("bidirectional"))
        assertEquals("R", wheel?.values?.get("name1"))

        val power = remoteEquipmentSettingsSnapshot(remote, projection, "power_box")
        assertEquals("Gemini Power Box", power?.title)
        assertEquals("Guide", power?.values?.get("usb:3"))
        assertNull(remoteEquipmentSettingsSnapshot(remote, null, "power_box"))
    }

    private fun stateBody(role: String, isController: Boolean): String {
        val metadata: Map<String, JsonElement> = mapOf(
            "ok" to JsonPrimitive(true),
            "role" to JsonPrimitive(role),
            "protocol" to buildJsonObject {
                put("version", 2)
                put("minimumClientVersion", 1)
            },
            "control" to buildJsonObject {
                put("isController", isController)
            }
        )
        return JsonObject(rawState + metadata).toString()
    }
}
