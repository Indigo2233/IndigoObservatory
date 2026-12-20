package com.indigo.mobileobservatory.remote

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemotePowerPolicyTest {
    @Test
    fun storageLowUsesAbsoluteAndFractionalThresholds() {
        val megabyte = 1024L * 1024L
        val gigabyte = 1024L * megabyte

        assertTrue(isRemoteStorageLow(128L * megabyte, 1024L * gigabyte))
        assertFalse(isRemoteStorageLow(256L * megabyte, 2L * gigabyte))
        assertTrue(isRemoteStorageLow(999L * megabyte, 10L * gigabyte))
        assertFalse(isRemoteStorageLow(1L * gigabyte, 10L * gigabyte))
        assertFalse(isRemoteStorageLow(512L * megabyte, 0L))
        assertFalse(isRemoteStorageLow(-1L, 10L * gigabyte))
    }

    @Test
    fun storageRootPrefersRecordingsThenCapturesThenInternalFiles() {
        val recordings = File("external-recordings")
        val captures = File("external-captures")
        val internal = File("internal-files")

        assertEquals(
            recordings.absolutePath,
            selectRemoteStorageRoot(recordings, captures, internal).absolutePath
        )
        assertEquals(
            captures.absolutePath,
            selectRemoteStorageRoot(null, captures, internal).absolutePath
        )
        assertEquals(
            internal.absolutePath,
            selectRemoteStorageRoot(null, null, internal).absolutePath
        )
    }

    @Test
    fun powerSnapshotJsonAddsBackgroundRestrictionAndStorageHealth() {
        val json = remotePowerSnapshotJson(RemotePowerSnapshot(
            batteryPercent = 42,
            externalPower = true,
            batteryOptimized = false,
            thermalStatus = 3,
            backgroundRestricted = true,
            storageLow = true
        ))
        assertEquals(
            setOf(
                "batteryPercent",
                "externalPower",
                "batteryOptimized",
                "thermalStatus",
                "imageFps",
                "backgroundRestricted",
                "storageLow"
            ),
            json.keys().asSequence().toSet()
        )
        assertEquals(42, json.getInt("batteryPercent"))
        assertTrue(json.getBoolean("externalPower"))
        assertFalse(json.getBoolean("batteryOptimized"))
        assertEquals(3, json.getInt("thermalStatus"))
        assertEquals(1.0, json.getDouble("imageFps"), 1e-9)
        assertTrue(json.getBoolean("backgroundRestricted"))
        assertTrue(json.getBoolean("storageLow"))
    }

    @Test
    fun publicProjectionKeepsOnlyApprovedPowerHealthFields() {
        val raw = JSONObject()
            .put("power", JSONObject()
                .put("batteryPercent", 55)
                .put("externalPower", false)
                .put("batteryOptimized", true)
                .put("thermalStatus", 4)
                .put("imageFps", 0.4)
                .put("backgroundRestricted", true)
                .put("storageLow", true)
                .put("privatePowerDetail", "hidden"))
            .toString()
        val context = RemoteRequestContext(
            sessionId = "tab",
            role = RemoteSessionRole.VIEW,
            clientKind = RemoteClientKind.WEB,
            control = RemoteControlState()
        )
        val projected = JSONObject(projectRemoteStatus(raw, context, activeController = false))
        val power = projected.getJSONObject("power")
        assertEquals(
            setOf(
                "batteryPercent",
                "externalPower",
                "thermalStatus",
                "imageFps",
                "backgroundRestricted",
                "storageLow"
            ),
            power.keys().asSequence().toSet()
        )
        assertTrue(power.getBoolean("backgroundRestricted"))
        assertTrue(power.getBoolean("storageLow"))
        assertFalse(power.has("privatePowerDetail"))
        assertFalse(power.has("batteryOptimized"))
    }
}
