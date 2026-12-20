package com.indigo.mobileobservatory.remote

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CaptureReadOnlyProjectionTest {
    @Test
    fun viewersNeverReceiveVirtualObservationDetailsOrSolarCaptureCapabilities() {
        val raw = """
            {
              "role":"control",
              "host":{
                "phase":"running","clients":1,"useHotspot":false,
                "virtualObservation":true,"virtualObservationBusy":true,
                "virtualObservationMessage":"private diagnostic",
                "virtualPoleEastDeg":0.8,"virtualPoleUpDeg":0.6,
                "virtualStarsVisible":false,"virtualFailedSolvesRemaining":2,
                "virtualDecBacklashMs":3000
              },
              "camera":{
                "state":"Connected","solarRoiAvailable":true,"supportsHostRoi":true
              }
            }
        """.trimIndent()
        for (role in RemoteSessionRole.entries) {
            val request = RemoteRequestContext("tab", role, RemoteClientKind.WEB, RemoteControlState())
            val projected = JSONObject(projectRemoteStatus(raw, request, activeController = false))
            val host = projected.getJSONObject("host")
            assertEquals(true, host.optBoolean("virtualObservation"))
            listOf(
                "virtualObservationBusy", "virtualObservationMessage",
                "virtualPoleEastDeg", "virtualPoleUpDeg",
                "virtualStarsVisible", "virtualFailedSolvesRemaining", "virtualDecBacklashMs"
            ).forEach { key -> assertFalse("viewer exposed $key", host.has(key)) }
            val camera = projected.getJSONObject("camera")
            assertFalse(camera.has("solarRoiAvailable"))
            assertFalse(camera.has("supportsHostRoi"))
        }
    }

    @Test
    fun activeControllerStillSeesFullVirtualObservationTelemetry() {
        val raw = """
            {"role":"control","host":{"virtualObservation":true,"virtualObservationBusy":false,
             "virtualObservationMessage":"ready","virtualPoleEastDeg":0.8,"virtualPoleUpDeg":0.6,
             "virtualStarsVisible":false,"virtualFailedSolvesRemaining":2,"virtualDecBacklashMs":3000}}
        """.trimIndent()
        val request = RemoteRequestContext(
            "tab", RemoteSessionRole.CONTROL, RemoteClientKind.WEB,
            RemoteControlState(held = true, isController = true)
        )
        val host = JSONObject(projectRemoteStatus(raw, request, activeController = true)).getJSONObject("host")
        assertEquals("ready", host.getString("virtualObservationMessage"))
        assertEquals(0.8, host.getDouble("virtualPoleEastDeg"), 1e-9)
        assertEquals(3000, host.getInt("virtualDecBacklashMs"))
    }
}
