package com.indigo.mobileobservatory.iris.capability

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IrisObservatoryResourcesTest {
    @Test
    fun builtInResourcesHaveUniqueTypedSchemasAndMatchingBindings() {
        val resources = IrisObservatoryResourceModule.descriptors
        assertEquals(12, resources.size)
        assertEquals(resources.size, resources.map { it.id }.toSet().size)
        assertEquals(resources.map { it.id }.toSet(), IrisObservatoryResourceModule.bindingAliases.values.toSet())
        assertEquals(12, IrisObservatoryResourceModule.bindingAliases.size)
        val shared = setOf(IrisSurface.ANDROID_HOST, IrisSurface.ANDROID_REMOTE, IrisSurface.WEB_REMOTE)
        val draft = resources.single { it.id == IrisObservatoryResourceIds.CURRENT_DRAFT }
        assertEquals(setOf(IrisSurface.ANDROID_HOST), draft.surfaces)
        assertTrue(resources.filter { it.id != IrisObservatoryResourceIds.CURRENT_DRAFT }.all { it.surfaces == shared })
        assertTrue(resources.all { it.minimumAccess == IrisAccessLevel.CONTROL })
        val schema = Json.parseToJsonElement(IrisObservatoryResourceModule.definitionsJson()).jsonArray
        assertEquals(12, schema.size)

        val draftValue = IrisValue.Record(
            mapOf(
                "count" to IrisValue.Quantity(40.0, "count"),
                "exposure_seconds" to IrisValue.Quantity(30.0, "s"),
                "total_seconds" to IrisValue.Quantity(1200.0, "s"),
            )
        )
        assertEquals(emptyList(), IrisPayloadRules.validate(draft.type, draftValue))

        val capture = IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.CAPTURE_STATE)!!
        val captureValue = IrisValue.Record(
            mapOf(
                "cameraStatus" to IrisValue.Text("connected"),
                "connected" to IrisValue.Flag(true),
                "recording" to IrisValue.Flag(false),
                "finalizingRecording" to IrisValue.Flag(false),
                "virtualObservation" to IrisValue.Flag(false),
                "exposureMicroseconds" to IrisValue.Quantity(30_000.0, "us"),
                "gain" to IrisValue.Quantity(120.0, "gain"),
                "roiWidth" to IrisValue.Quantity(1920.0, "pixel"),
            )
        )
        assertEquals(emptyList(), IrisPayloadRules.validate(capture.type, captureValue))
        val invalidGain = IrisValue.Record(captureValue.fields + ("gain" to IrisValue.Quantity(120.0, "s")))
        assertTrue(IrisPayloadRules.validate(capture.type, invalidGain).isNotEmpty())

        val remote = IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.REMOTE_STATE)!!
        val remoteValue = IrisValue.Record(
            mapOf(
                "remoteAuthority" to IrisValue.Text("host"),
                "hostService" to IrisValue.Text("RUNNING"),
                "useHotspot" to IrisValue.Flag(false),
                "controlLinkAvailable" to IrisValue.Flag(true),
                "viewingLinkAvailable" to IrisValue.Flag(true),
                "clients" to IrisValue.Quantity(2.0, "count"),
                "publicBroadcast" to IrisValue.Text("LIVE"),
                "broadcastPortReady" to IrisValue.Flag(true),
                "clientConnection" to IrisValue.Text("STOPPED"),
                "clientConnecting" to IrisValue.Flag(false),
                "clientReconnecting" to IrisValue.Flag(false),
                "hostError" to IrisValue.Flag(false),
                "clientError" to IrisValue.Flag(false),
            )
        )
        assertEquals(emptyList(), IrisPayloadRules.validate(remote.type, remoteValue))
        val forbidden = IrisValue.Record(
            remoteValue.fields + mapOf(
                "watchCode" to IrisValue.Text("SECRET"),
                "broadcastViewers" to IrisValue.Quantity(5.0, "count"),
            )
        )
        assertTrue(IrisPayloadRules.validate(remote.type, forbidden).isNotEmpty())

        val sequence = IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.SEQUENCE_STATE)!!
        val sequenceValue = IrisValue.Record(
            mapOf(
                "enabled" to IrisValue.Flag(true),
                "phase" to IrisValue.Text("Running"),
                "framesDone" to IrisValue.Quantity(12.0, "count"),
                "locked" to IrisValue.Flag(true),
                "unconfirmedExposure" to IrisValue.Flag(false),
                "currentInstruction" to IrisValue.Text("Light"),
            )
        )
        assertEquals(emptyList(), IrisPayloadRules.validate(sequence.type, sequenceValue))
        val invalidPhase = IrisValue.Record(sequenceValue.fields + ("phase" to IrisValue.Text("Sleeping")))
        assertTrue(IrisPayloadRules.validate(sequence.type, invalidPhase).isNotEmpty())
        assertEquals(
            IrisObservatoryResourceIds.GUIDING_STATE,
            IrisObservatoryResourceModule.bindingAliases["current_guiding"],
        )
        assertEquals(
            IrisObservatoryResourceIds.STACKING_STATE,
            IrisObservatoryResourceModule.bindingAliases["current_stacking"],
        )
        assertEquals(
            IrisObservatoryResourceIds.MOUNT_STATE,
            IrisObservatoryResourceModule.bindingAliases["current_mount"],
        )

        val sky = IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.SKY_STATE)!!
        assertEquals(
            emptyList(),
            IrisPayloadRules.validate(
                sky.type,
                IrisValue.Record(
                    mapOf(
                        "imageType" to IrisValue.Text("LIGHT"),
                        "cameraConnected" to IrisValue.Flag(true),
                        "precisionGotoActive" to IrisValue.Flag(false),
                        "captureTarget" to IrisValue.Text("M42"),
                    )
                ),
            ),
        )

        val equipment = IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.EQUIPMENT_STATE)!!
        val equipmentValue = IrisValue.Record(
            mapOf(
                "cameraStatus" to IrisValue.Text("connected"),
                "guideCameraStatus" to IrisValue.Text("disconnected"),
                "mountStatus" to IrisValue.Text("connected"),
                "filterWheelConnected" to IrisValue.Flag(true),
                "filterWheelMoving" to IrisValue.Flag(false),
                "focuserConnected" to IrisValue.Flag(true),
                "focuserMoving" to IrisValue.Flag(false),
                "coverConnected" to IrisValue.Flag(false),
                "rotatorConnected" to IrisValue.Flag(false),
                "rotatorMoving" to IrisValue.Flag(false),
                "powerBoxConnected" to IrisValue.Flag(true),
                "powerBoxDcOutputs" to IrisValue.Sequence(
                    listOf(IrisValue.Flag(true), IrisValue.Flag(false))
                ),
            )
        )
        assertEquals(emptyList(), IrisPayloadRules.validate(equipment.type, equipmentValue))

        val environment = IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.ENVIRONMENT_STATE)!!
        val environmentValue = IrisValue.Record(
            mapOf(
                "coolerOn" to IrisValue.Flag(true),
                "sensorTemperatureC" to IrisValue.Quantity(10.0, "degC"),
                "targetTemperatureC" to IrisValue.Quantity(0.0, "degC"),
                "coolingPowerPercent" to IrisValue.Quantity(60.0, "%"),
                "heaterSupported" to IrisValue.Flag(true),
                "heaterLevel" to IrisValue.Quantity(2.0, "count"),
                "heaterMaxLevel" to IrisValue.Quantity(5.0, "count"),
                "fanSupported" to IrisValue.Flag(false),
                "fanLevel" to IrisValue.Quantity(0.0, "count"),
                "fanMaxLevel" to IrisValue.Quantity(0.0, "count"),
            )
        )
        assertEquals(emptyList(), IrisPayloadRules.validate(environment.type, environmentValue))
        assertTrue(
            IrisPayloadRules.validate(
                environment.type,
                IrisValue.Record(environmentValue.fields + ("sensorTemperatureC" to IrisValue.Quantity(10.0, "s"))),
            ).isNotEmpty()
        )

        val solar = IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.SOLAR_SCAN_STATE)!!
        val solarValue = IrisValue.Record(
            mapOf(
                "phase" to IrisValue.Text("RECORDING"),
                "busy" to IrisValue.Flag(true),
                "hardwareActive" to IrisValue.Flag(true),
                "mountTesting" to IrisValue.Flag(false),
                "manualTrialPreparing" to IrisValue.Flag(false),
                "manualTrialRecording" to IrisValue.Flag(false),
                "trialMoving" to IrisValue.Flag(true),
                "completedLegs" to IrisValue.Quantity(1.0, "count"),
                "totalLegs" to IrisValue.Quantity(2.0, "count"),
                "currentLeg" to IrisValue.Quantity(2.0, "count"),
                "slitMode" to IrisValue.Text("AUTO"),
                "sourceSelected" to IrisValue.Flag(true),
                "analysisAvailable" to IrisValue.Flag(true),
                "historyAvailable" to IrisValue.Flag(true),
                "lastReconstructionAvailable" to IrisValue.Flag(false),
            )
        )
        assertEquals(emptyList(), IrisPayloadRules.validate(solar.type, solarValue))

        val plate = IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.PLATE_SOLVE_STATE)!!
        assertEquals(
            emptyList(),
            IrisPayloadRules.validate(
                plate.type,
                IrisValue.Record(
                    mapOf(
                        "available" to IrisValue.Flag(true),
                        "success" to IrisValue.Flag(true),
                        "raDeg" to IrisValue.Quantity(83.8, "deg"),
                        "matchedStars" to IrisValue.Quantity(42.0, "count"),
                    )
                ),
            ),
        )
    }
}
