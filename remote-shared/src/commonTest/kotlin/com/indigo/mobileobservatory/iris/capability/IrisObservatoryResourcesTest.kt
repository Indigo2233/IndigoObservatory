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
        assertEquals(7, resources.size)
        assertEquals(resources.size, resources.map { it.id }.toSet().size)
        assertEquals(resources.map { it.id }.toSet(), IrisObservatoryResourceModule.bindingAliases.values.toSet())
        assertEquals(7, IrisObservatoryResourceModule.bindingAliases.size)
        assertTrue(resources.all { it.surfaces == setOf(IrisSurface.ANDROID_HOST) })
        assertTrue(resources.all { it.minimumAccess == IrisAccessLevel.CONTROL })
        val schema = Json.parseToJsonElement(IrisObservatoryResourceModule.definitionsJson()).jsonArray
        assertEquals(7, schema.size)

        val draft = IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.CURRENT_DRAFT)!!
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
    }
}
