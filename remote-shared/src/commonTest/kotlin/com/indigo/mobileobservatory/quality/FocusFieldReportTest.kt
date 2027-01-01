package com.indigo.mobileobservatory.quality

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FocusFieldReportTest {
    private fun region(index: Int) = """{
        "index":$index, "valid":true, "bestPosition":1010.25, "uncertainty":3.2,
        "minHfr":1.87, "scaleB":135.0, "model":"hyperbolic", "rSquared":0.99,
        "rejectedPositions":[950],
        "samples":[
          {"position":850,"hfr":3.01,"uncertainty":0.14,"stars":9},
          {"position":900,"hfr":2.52,"uncertainty":0.12,"stars":10},
          {"position":950,"hfr":4.92,"uncertainty":0.2,"stars":8},
          {"position":1000,"hfr":1.88,"uncertainty":0.13,"stars":11},
          {"position":1050,"hfr":1.96,"uncertainty":0.09,"stars":8},
          {"position":1100,"hfr":2.24,"uncertainty":0.15,"stars":12}],
        "omitted":[{"position":800,"reason":"insufficient_stars"}]
    }"""
    private val valid = listOf(0, 2, 4, 6, 8).joinToString(",") { region(it) }
    private val plane = """{
        "unit":"steps","diagonal":0,"diagonalSigma":1,"leftRight":18.4,"leftRightSigma":2.7,
        "topBottom":-11.2,"topBottomSigma":2.7,
        "cornerCenter":9.0,"cornerCenterSigma":4.2
    }"""

    private fun document(
        rows: String = valid,
        status: String = "valid",
        validated: Boolean = true,
        differences: String = plane,
        reason: String? = null
    ) = """{
        "version":1, "scanId":"new", "status":"$status", "fullField":true,"validated":$validated, "positions":7,
        "reason":${reason?.let { "\"$it\"" } ?: "null"}, "direction":"inward", "sampleCount":14,
        "regions":[$rows], "plane":$differences, "repeatability":{"status":"different","count":3}
    }"""

    @Test
    fun displaysSuppliedValuesWithoutInferringAnyDifferenceFromRegionalMinima() {
        val report = parseFocusFieldReport("new", document())
        assertEquals(7, report.positions)
        assertEquals(14, report.sampleCount)
        assertEquals("inward", report.direction)
        assertEquals(FocusReading(18.4, 2.7), report.leftRight)
        assertEquals(FocusReading(-11.2, 2.7), report.topBottom)
        assertEquals(FocusReading(9.0, 4.2), report.cornerCenter)
        val saddle = parseFocusFieldReport("new", document().replace("\"diagonal\":0", "\"diagonal\":24"))
        assertEquals(FocusReading(24.0, 1.0), saddle.diagonal)
        assertEquals("different", report.repeatStatus)
        assertEquals(3, report.repeatCount)
        val center = report.regions.getValue(4)
        assertEquals(FocusReading(1010.25, 3.2), center.best)
        assertEquals(135.0, center.curve.fit?.scale)
        assertEquals(1.87, center.curve.fit?.a)
        assertEquals(listOf(950), center.curve.fit?.rejectedPositions)
        assertEquals(11, center.curve.samples[3].stars)
        assertEquals(800 to "insufficient_stars", center.omitted.single())
    }

    @Test
    fun noCenterRetainsCornerComparisonsWithoutCenterOrRepeatClaim() {
        val missing = """{"index":4,"valid":false,"reason":"star_mismatch","bestPosition":999,"uncertainty":1}"""
        val partial = document(
            rows = valid.replace(region(4), missing), status = "partial",
            reason = "incomplete_regions"
        )
        val report = parseFocusFieldReport("new", partial)
        assertEquals("incomplete_regions", report.reason)
        assertEquals(FocusReading(18.4, 2.7), report.leftRight)
        assertNull(report.cornerCenter)
        assertNull(report.repeatStatus)
        val center = report.regions.getValue(4)
        assertNull(center.best)
        assertNull(center.curve.fit)
        assertEquals("star_mismatch", center.reason)
    }

    @Test
    fun failedScanCannotShowAPreviousPlaneOrClaimRepeatability() {
        val failure = document(validated = false, status = "partial", reason = "validation_failed")
        val report = parseFocusFieldReport("new", failure)
        assertNull(report.leftRight)
        assertNull(report.topBottom)
        assertNull(report.cornerCenter)
        assertNull(report.repeatStatus)
        assertEquals(6, report.regions.getValue(0).curve.samples.size)
        val unknownUnit = parseFocusFieldReport("new", document(differences = plane.replace("steps", "degrees")))
        assertNull(unknownUnit.leftRight)
        val missingError = parseFocusFieldReport("new", document(differences = plane.replace("2.7", "null")))
        assertNull(missingError.topBottom)
        val missingCorner = parseFocusFieldReport("new", document(rows = valid.removePrefix(region(0) + ",")))
        assertNull(missingCorner.leftRight)
        assertNull(missingCorner.repeatStatus)
    }

    @Test
    fun scanInterruptionsSuppressConclusionsAndSimulationNeverSuppliesRealMinima() {
        for (reason in listOf("setup_changed", "cancelled", "failed", "disconnected", "simulated")) {
            val report = parseFocusFieldReport("new", document(), reason)
            assertEquals(reason, report.reason)
            assertNull(report.leftRight)
            assertNull(report.repeatStatus)
            if (reason == "simulated") assertEquals(0, report.regions.size)
        }
        val raw = document().replaceFirst("{", """{"simulated":true,"interruption":"failed",""")
        val report = parseFocusFieldReport("new", raw)
        assertEquals("simulated", report.reason)
        assertEquals(0, report.regions.size)
        assertNull(report.leftRight)
    }

    @Test
    fun mismatchedLegacyOrAmbiguousScansAreRejected() {
        assertFailsWith<IllegalArgumentException> { parseFocusFieldReport("previous", document()) }
        assertFailsWith<IllegalArgumentException> { parseFocusFieldReport("new", """{"curve":[[43,1.2]]}""") }
        assertFailsWith<IllegalArgumentException> { parseFocusFieldReport("new", document(rows = region(3))) }
        assertFailsWith<IllegalArgumentException> {
            parseFocusFieldReport("new", document(rows = region(0) + "," + region(0)))
        }
    }

    @Test fun partialFramesAndOldEvidenceNeverClaimARepeatablePlane() {
        val old = document().replace("\"fullField\":true,", "")
        val unknown = parseFocusFieldReport("new", old)
        assertEquals("incomplete_field", unknown.reason)
        assertNull(unknown.leftRight)
        assertNull(unknown.repeatStatus)
        val local = parseFocusFieldReport("new", document().replace("\"fullField\":true", "\"fullField\":false"))
        assertNull(local.topBottom)
        assertNotNull(local.regions[4]?.best)
        assertNull(parseFocusFieldReport("new", document().replace("\"diagonalSigma\":1,", "")).repeatStatus)
    }
}
