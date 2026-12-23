package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.iris.capability.IrisContractViolation
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryResourceIds
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryResourceModule
import com.indigo.mobileobservatory.iris.capability.IrisPayloadRules
import com.indigo.mobileobservatory.iris.capability.IrisValue
import com.indigo.mobileobservatory.ui.viewmodel.IrisPlateSolveSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class IrisLiveResourcesTest {
    @Test
    fun snapshotsMatchDeclaredResourceSchemas() {
        val values = mapOf(
            IrisObservatoryResourceIds.SKY_STATE to irisSkySnapshot(
                captureTarget = "M42",
                imageType = "LIGHT",
                cameraConnected = true,
                mountTrackingEnabled = true,
                mountTrackingRate = "SIDEREAL",
                precisionGotoPhase = "IDLE",
                precisionGotoActive = false,
            ),
            IrisObservatoryResourceIds.EQUIPMENT_STATE to irisEquipmentSnapshot(
                cameraStatus = "connected",
                guideCameraStatus = "connected",
                mountStatus = "connected",
                filterWheelConnected = true,
                filterWheelMoving = false,
                filterWheelPosition = 2,
                focuserConnected = true,
                focuserMoving = false,
                focuserPosition = 1_234,
                focuserTemperatureC = 12.5,
                coverConnected = true,
                coverState = "OPEN",
                calibratorState = "READY",
                calibratorBrightness = 80,
                rotatorConnected = true,
                rotatorMoving = false,
                rotatorAngleDeg = 45.0,
                rotatorPositionSteps = 4_500,
                powerBoxConnected = true,
                powerBoxDcOutputs = listOf(true, false, true, false),
                powerBoxUsbMaster = true,
                powerBoxUsbOutputs = listOf(true, true),
            ),
            IrisObservatoryResourceIds.ENVIRONMENT_STATE to irisEnvironmentSnapshot(
                coolerOn = true,
                sensorTemperatureC = -5.5,
                targetTemperatureC = -10.0,
                coolingPowerPercent = 65.0,
                ambientTemperatureC = 8.0,
                humidityPercent = 72.0,
                dewPointC = 3.5,
                heaterSupported = true,
                heaterLevel = 1,
                heaterMaxLevel = 5,
                fanSupported = true,
                fanLevel = 2,
                fanMaxLevel = 3,
            ),
            IrisObservatoryResourceIds.SOLAR_SCAN_STATE to irisSolarScanSnapshot(
                phase = "RECORDING",
                busy = true,
                hardwareActive = true,
                mountTesting = false,
                manualTrialPreparing = false,
                manualTrialRecording = false,
                trialMoving = true,
                completedLegs = 1,
                totalLegs = 2,
                currentLeg = 2,
                slitMode = "AUTO",
                sourceSelected = true,
                analysisAvailable = true,
                historyAvailable = true,
                lastReconstructionAvailable = false,
                progressPercent = 45.0,
            ),
            IrisObservatoryResourceIds.PLATE_SOLVE_STATE to irisPlateSolveSnapshot(
                IrisPlateSolveSnapshot(
                    success = true,
                    raDeg = 83.82,
                    decDeg = -5.39,
                    rotationDeg = 12.5,
                    fovWidthDeg = 1.3,
                    fovHeightDeg = 0.9,
                    pixelScaleArcsec = 1.25,
                    matchedStars = 48,
                    rmsResidualDeg = 0.02,
                    confidence = 0.93,
                )
            ),
        )
        for ((id, value) in values) {
            val descriptor = requireNotNull(IrisObservatoryResourceModule.descriptor(id))
            val violations = IrisPayloadRules.validate(descriptor.type, value)
            assertEquals("$id -> $violations", emptyList<IrisContractViolation>(), violations)
        }
    }

    @Test
    fun missingAndFailedPlateSolveDoNotExposeMeasurements() {
        val missing = irisPlateSolveSnapshot(null) as IrisValue.Record
        assertFalse((missing.fields.getValue("available") as IrisValue.Flag).value)
        val failed = irisPlateSolveSnapshot(
            IrisPlateSolveSnapshot(
                success = false,
                raDeg = 10.0,
                matchedStars = 3,
            )
        ) as IrisValue.Record
        assertFalse((failed.fields.getValue("success") as IrisValue.Flag).value)
        assertEquals(setOf("available", "success"), failed.fields.keys)
    }
}
