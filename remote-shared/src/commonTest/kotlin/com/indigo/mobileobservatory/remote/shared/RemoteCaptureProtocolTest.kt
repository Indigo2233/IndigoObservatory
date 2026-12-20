package com.indigo.mobileobservatory.remote.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteCaptureProtocolTest {
    private val raw = """
        {
          "role":"control",
          "control":{"isController":true,"held":true,"epoch":1},
          "protocol":{"version":2,"capabilities":["camera.roi","solar.scan","camera.virtualObservation"]},
          "host":{
            "virtualObservation":true,"virtualObservationBusy":true,
            "virtualObservationMessage":"private diagnostic",
            "virtualPoleEastDeg":0.8,"virtualPoleUpDeg":0.6,
            "virtualStarsVisible":false,"virtualFailedSolvesRemaining":2,
            "virtualDecBacklashMs":3000
          },
          "camera":{
            "state":"Connected","pixelFormat":"MONO16","supportsHostRoi":true,
            "solarRoiAvailable":true,"roi":{"x":0,"y":0,"width":64,"height":64}
          }
        }
    """.trimIndent()

    @Test
    fun activeControllerParsesHostVirtualAndSolarRoiAvailability() {
        val snapshot = parseStateResponse(raw)
        val host = snapshot.host
        assertTrue(host.virtualObservation)
        assertTrue(host.virtualObservationBusy)
        assertEquals("private diagnostic", host.virtualObservationMessage)
        assertEquals(0.8, host.virtualPoleEastDeg ?: 0.0, 1e-9)
        assertEquals(0.6, host.virtualPoleUpDeg ?: 0.0, 1e-9)
        assertFalse(host.virtualStarsVisible)
        assertEquals(2, host.virtualFailedSolvesRemaining)
        assertEquals(3000, host.virtualDecBacklashMs)
        assertTrue(snapshot.camera.solarRoiAvailable)
    }

    @Test
    fun viewerSnapshotNeverParsesDetailedVirtualStateOrSolarRoiAvailability() {
        val viewer = """
            {
              "role":"view",
              "control":{"isController":false,"held":true,"epoch":1},
              "host":{
                "virtualObservation":true,"virtualObservationBusy":true,
                "virtualObservationMessage":"private diagnostic",
                "virtualPoleEastDeg":0.8,"virtualPoleUpDeg":0.6,
                "virtualStarsVisible":false,"virtualFailedSolvesRemaining":2,
                "virtualDecBacklashMs":3000
              },
              "camera":{
                "state":"Connected","pixelFormat":"MONO16","supportsHostRoi":true,
                "solarRoiAvailable":true
              }
            }
        """.trimIndent()
        val snapshot = parseStateResponse(viewer)
        val host = snapshot.host
        assertTrue(host.virtualObservation)
        assertFalse(host.virtualObservationBusy)
        assertNull(host.virtualObservationMessage)
        assertNull(host.virtualPoleEastDeg)
        assertNull(host.virtualPoleUpDeg)
        assertTrue(host.virtualStarsVisible)
        assertEquals(0, host.virtualFailedSolvesRemaining)
        assertEquals(1800, host.virtualDecBacklashMs)
        assertFalse(snapshot.camera.solarRoiAvailable)
    }
}
