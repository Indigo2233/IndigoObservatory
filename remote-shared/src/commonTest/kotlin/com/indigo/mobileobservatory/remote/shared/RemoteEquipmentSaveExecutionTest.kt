package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentSettingsFailureKind
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentSettingsKind
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentSettingsSnapshot
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RemoteEquipmentSaveExecutionTest {
    private val original = "rotator:Wanderer serial-7"
    private val fields = mapOf(
        "scale" to "240",
        "reverse" to "1",
        "hold" to "1",
        "_title" to "Wanderer"
    )

    private fun rotator(
        deviceKey: String = original,
        connected: Boolean = true,
        scale: String = "100",
        reverse: String = "0",
        hold: String = "0",
        supportsHold: Boolean = true
    ) = ObservatoryEquipmentSettingsSnapshot(
        deviceKey = deviceKey,
        kind = ObservatoryEquipmentSettingsKind.ROTATOR,
        title = "Wanderer",
        connected = connected,
        values = mapOf("scale" to scale, "reverse" to reverse, "hold" to hold),
        rotatorSupportsHold = supportsHold
    )

    private fun runSync(block: suspend () -> Unit) {
        var failure: Throwable? = null
        var completed = false
        block.startCoroutine(object : Continuation<Unit> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<Unit>) {
                completed = true
                failure = result.exceptionOrNull()
            }
        })
        failure?.let { throw it }
        check(completed) { "equipment save test suspension did not complete" }
    }

    @Test
    fun changedOrDisconnectedDeviceBeforeFirstCommandSendsNothing() = runSync {
        var sent = 0
        val changed = executeRemoteEquipmentSave(
            expectedDeviceKey = original,
            kind = ObservatoryEquipmentSettingsKind.ROTATOR,
            fields = fields,
            readDevice = { rotator(deviceKey = "rotator:replacement serial-8") },
            send = { sent++; RemoteEquipmentCommandOutcome.Rejected("should not run") },
            isAuthorized = { true }
        )
        val disconnected = executeRemoteEquipmentSave(
            expectedDeviceKey = original,
            kind = ObservatoryEquipmentSettingsKind.ROTATOR,
            fields = fields,
            readDevice = { rotator(connected = false) },
            send = { sent++; RemoteEquipmentCommandOutcome.Rejected("should not run") },
            isAuthorized = { true }
        )

        assertEquals(0, sent)
        assertEquals(
            ObservatoryEquipmentSettingsFailureKind.DEVICE_CHANGED,
            assertIs<RemoteEquipmentSaveExecution.Failed>(changed).failure.kind
        )
        assertEquals(
            ObservatoryEquipmentSettingsFailureKind.DEVICE_CHANGED,
            assertIs<RemoteEquipmentSaveExecution.Failed>(disconnected).failure.kind
        )
    }

    @Test
    fun rotatorReadsOriginalDeviceBeforeEveryCommand() = runSync {
        var current = rotator()
        var reads = 0
        val types = mutableListOf<String>()
        val result = executeRemoteEquipmentSave(
            expectedDeviceKey = original,
            kind = ObservatoryEquipmentSettingsKind.ROTATOR,
            fields = fields,
            readDevice = { reads++; current },
            send = { command ->
                val type = (command["type"] as JsonPrimitive).contentOrNull.orEmpty()
                types += type
                current = when (type) {
                    "rotator.stepsPerDegree.set" -> current.copy(
                        values = current.values + ("scale" to "240")
                    )
                    "rotator.reversed.set" -> current.copy(
                        values = current.values + ("reverse" to "1")
                    )
                    "rotator.hold.set" -> current.copy(
                        values = current.values + ("hold" to "1")
                    )
                    else -> current
                }
                RemoteEquipmentCommandOutcome.Accepted(null)
            },
            isAuthorized = { true }
        )

        val applied = assertIs<RemoteEquipmentSaveExecution.Applied>(result)
        assertEquals(
            listOf("rotator.stepsPerDegree.set", "rotator.reversed.set", "rotator.hold.set"),
            types
        )
        // Initial identity check plus one fresh pre-check and one readback per step.
        assertEquals(7, reads)
        assertEquals("240", applied.values["scale"])
        assertEquals("1", applied.values["reverse"])
        assertEquals("1", applied.values["hold"])
    }

    @Test
    fun rotatorDeviceSwapAfterFirstStepStopsSecondCommandAndReportsPartial() = runSync {
        val reads = listOf(
            rotator(),
            rotator(),
            rotator(scale = "240"),
            rotator(deviceKey = "rotator:replacement serial-8")
        )
        var readIndex = 0
        val sent = mutableListOf<String>()
        val result = executeRemoteEquipmentSave(
            expectedDeviceKey = original,
            kind = ObservatoryEquipmentSettingsKind.ROTATOR,
            fields = fields,
            readDevice = { reads[readIndex++] },
            send = { command ->
                sent += (command["type"] as JsonPrimitive).contentOrNull.orEmpty()
                RemoteEquipmentCommandOutcome.Accepted(null)
            },
            isAuthorized = { true }
        )

        val failed = assertIs<RemoteEquipmentSaveExecution.Failed>(result)
        assertEquals(ObservatoryEquipmentSettingsFailureKind.PARTIAL, failed.failure.kind)
        assertEquals(listOf("scale"), failed.failure.appliedKeys)
        assertTrue(failed.failure.readback.isEmpty())
        assertEquals(listOf("rotator.stepsPerDegree.set"), sent)
    }

    @Test
    fun rotatorRejectedSecondCommandReportsConfirmedPartialAndReadback() = runSync {
        val reads = listOf(
            rotator(),
            rotator(),
            rotator(scale = "240"),
            rotator(scale = "240")
        )
        var readIndex = 0
        var sent = 0
        val result = executeRemoteEquipmentSave(
            expectedDeviceKey = original,
            kind = ObservatoryEquipmentSettingsKind.ROTATOR,
            fields = fields,
            readDevice = { reads[readIndex++] },
            send = {
                sent++
                if (sent == 1) {
                    RemoteEquipmentCommandOutcome.Accepted(null)
                } else {
                    RemoteEquipmentCommandOutcome.Rejected("another controller took over")
                }
            },
            isAuthorized = { true }
        )

        val failed = assertIs<RemoteEquipmentSaveExecution.Failed>(result)
        assertEquals(ObservatoryEquipmentSettingsFailureKind.PARTIAL, failed.failure.kind)
        assertEquals(listOf("scale"), failed.failure.appliedKeys)
        assertEquals("240", failed.failure.readback["scale"])
        assertEquals("0", failed.failure.readback["reverse"])
        assertEquals("0", failed.failure.readback["hold"])
        assertEquals(2, sent)
    }

    @Test
    fun rotatorReadbackMismatchIsUnconfirmedAndNeverReportsSuccess() = runSync {
        val reads = listOf(rotator(), rotator(), rotator(scale = "100"))
        var readIndex = 0
        val result = executeRemoteEquipmentSave(
            expectedDeviceKey = original,
            kind = ObservatoryEquipmentSettingsKind.ROTATOR,
            fields = fields,
            readDevice = { reads[readIndex++] },
            send = { RemoteEquipmentCommandOutcome.Accepted(null) },
            isAuthorized = { true }
        )

        val failed = assertIs<RemoteEquipmentSaveExecution.Failed>(result)
        assertEquals(ObservatoryEquipmentSettingsFailureKind.READBACK, failed.failure.kind)
        assertEquals("readback_mismatch", failed.failure.detail)
        assertEquals("100", failed.failure.readback["scale"])
    }

    @Test
    fun rotatorDeviceSwapAfterAcceptedCommandCannotBeReportedAsSuccess() = runSync {
        val reads = listOf(
            rotator(),
            rotator(),
            rotator(deviceKey = "rotator:replacement serial-8")
        )
        var readIndex = 0
        val result = executeRemoteEquipmentSave(
            expectedDeviceKey = original,
            kind = ObservatoryEquipmentSettingsKind.ROTATOR,
            fields = fields,
            readDevice = { reads[readIndex++] },
            send = { RemoteEquipmentCommandOutcome.Accepted(null) },
            isAuthorized = { true }
        )

        val failed = assertIs<RemoteEquipmentSaveExecution.Failed>(result)
        assertEquals(ObservatoryEquipmentSettingsFailureKind.READBACK, failed.failure.kind)
        assertEquals("device_changed", failed.failure.detail)
        assertTrue(failed.failure.readback.isEmpty())
    }

    @Test
    fun confirmedPartialReadbackMismatchOnLaterStepKeepsPriorStepsAndCurrentValues() = runSync {
        val reads = listOf(
            rotator(),
            rotator(),
            rotator(scale = "240"),
            rotator(scale = "240"),
            rotator(scale = "240", reverse = "1"),
            rotator(scale = "240", reverse = "1"),
            rotator(scale = "240", reverse = "1", hold = "0")
        )
        var readIndex = 0
        val result = executeRemoteEquipmentSave(
            expectedDeviceKey = original,
            kind = ObservatoryEquipmentSettingsKind.ROTATOR,
            fields = fields,
            readDevice = { reads[readIndex++] },
            send = { RemoteEquipmentCommandOutcome.Accepted(null) },
            isAuthorized = { true }
        )

        val failed = assertIs<RemoteEquipmentSaveExecution.Failed>(result)
        assertEquals(ObservatoryEquipmentSettingsFailureKind.PARTIAL, failed.failure.kind)
        assertEquals(listOf("scale", "reverse"), failed.failure.appliedKeys)
        assertEquals("240", failed.failure.readback["scale"])
        assertEquals("1", failed.failure.readback["reverse"])
        assertEquals("0", failed.failure.readback["hold"])
    }

    @Test
    fun commandBuildersKeepFixedOrderAndNormalizeNames() {
        val steps = remoteEquipmentSaveSteps(ObservatoryEquipmentSettingsKind.ROTATOR, fields, true)
        assertEquals(listOf(listOf("scale"), listOf("reverse"), listOf("hold")), steps.map { it.keys })
        assertEquals(
            mapOf("scale" to "240"),
            steps[0].expected
        )
        val filterSteps = remoteEquipmentSaveSteps(
            ObservatoryEquipmentSettingsKind.FILTER_WHEEL,
            mapOf(
                "count" to "2",
                "bidirectional" to "1",
                "name0" to "  L  ",
                "name1" to ""
            ),
            false
        )
        val expected = filterSteps.single().expected
        assertEquals("2", expected["count"])
        assertEquals("1", expected["bidirectional"])
        assertEquals("L", expected["name0"])
        assertEquals("2", expected["name1"])
    }
}
