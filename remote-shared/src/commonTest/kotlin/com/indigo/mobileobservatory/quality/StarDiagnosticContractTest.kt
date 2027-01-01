package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.remote.shared.*
import kotlin.test.*
import kotlinx.serialization.json.JsonObject

class StarDiagnosticContractTest {
    @Test fun axisLabelMatchesClockwiseRotationThenDisplayMirrors() {
        val frame = StarFrame("k", 100, 80, true, false, false, 90, true, false, "star", 0, 1, null)
        assertEquals(60.0, frame.displayAxis(30.0))
        assertEquals(120.0, frame.copy(flipV = true).displayAxis(30.0))
        assertEquals(0.0, frame.displayAxis(90.0))
        assertEquals(150.0, frame.copy(rotation = 180).displayAxis(30.0))
    }

    @Test fun theSingleFrameCsvSeparatesMomentsAndFitsWithoutLeakingPrivatePaths() {
        val frame = StarFrame("private-key", 4000, 3000, true, true, false,
            90, false, true, """C:\private\=1+1.fits""", 35, 60, "camera-signature")
        val report = remoteJson.parseToJsonElement("""{
            "version":1,"method":"mono","status":"valid","perRegionLimit":8,"validStars":21,
            "direction":{"angleDeg":1.2},"regions":[{"index":3,"validStars":4,"hfr":1.25}],
            "stars":[{"region":3,"x":0.1,"y":1.2,"reason":null,"major":2.4,"minor":0.7},
                     {"region":3,"reason":"saturated","saturated":true}],
            "psf":{"model":"gaussian","status":"valid","perRegionLimit":32,
                   "stars":[{"fwhmMajor":5.4,"fwhmMinor":2.1,"status":"valid"}]}
        }""") as JsonObject
        val output = starCsv(frame, report, "gaussian")
        assertFalse("gaussian" in starCsv(frame, report, null))
        assertFalse("gaussian" in starCsv(frame, report, "moffat4"))
        assertFalse(listOf("camera-signature", "private", "C:").any { it in output })
        val lines = output.trimEnd().removePrefix("\uFEFF").split("\r\n")
        assertEquals(7, lines.size)
        val columns = lines.first().split(',')
        val rows = lines.drop(1).map { row ->
            val values = row.split(',')
            assertEquals(columns.size, values.size)
            columns.zip(values.map { it.trim('"') }).toMap()
        }
        assertTrue(rows.all { it["source"] == "'=1+1.fits" && it["member_index"] == "35" })
        assertEquals("1.2", rows[0]["angle_deg"])
        assertEquals("8", rows[0]["per_region_limit"])
        assertEquals("3", rows[1]["region"])
        assertEquals("2.4", rows[2]["moment_major_px"])
        assertEquals("", rows[2]["fwhm_major_px"])
        assertEquals("valid", rows[2]["status"])
        assertEquals("rejected", rows[3]["status"])
        assertEquals("saturated", rows[3]["reason"])
        assertEquals("32", rows.last()["per_region_limit"])
        assertEquals("5.4", rows.last()["fwhm_major_px"])
        assertEquals("gaussian", rows.last()["model"])
    }

    @Test fun aLocalEditorCachePathCanNeverBecomeARemoteFileId() {
        for (id in listOf("", "/data/user/0/frames/17.fit", "../host", "C:\\thumb.png", "content://media/42")) {
            assertFailsWith<IllegalArgumentException> { requireRemoteInspectionId(id) }
        }
        requireRemoteInspectionId("f-99b0df2c7c87d54cbffe41ca")
    }

    @Test fun aTimedOutFitCanBeRetriedWithoutDiscardingTheFastResult() {
        fun result(status: String) = remoteJson.parseToJsonElement(
            """{"status":"valid","psf":{"model":"gaussian","status":"$status"}}"""
        ) as kotlinx.serialization.json.JsonObject
        for (status in listOf("timeout", "cancelled")) {
            kotlin.test.assertTrue(result(status).hasReusableMeasurement(null))
            kotlin.test.assertFalse(result(status).hasReusableMeasurement("gaussian"))
        }
        kotlin.test.assertTrue(result("valid").hasReusableMeasurement("gaussian"))
        kotlin.test.assertFalse(result("valid").hasReusableMeasurement("moffat4"))
    }
}
