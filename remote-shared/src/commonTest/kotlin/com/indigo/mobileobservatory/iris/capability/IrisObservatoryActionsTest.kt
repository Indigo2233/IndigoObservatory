package com.indigo.mobileobservatory.iris.capability

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IrisObservatoryActionsTest {
    @Test
    fun captureActionsDeclareTypedInputsResultsPermissionsAndImpacts() {
        val all = IrisObservatoryActionModule.descriptors
        assertEquals(
            listOf(
                IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE,
                IrisObservatoryActionIds.CAPTURE_SET_GAIN,
                IrisObservatoryActionIds.CAPTURE_SINGLE,
                IrisObservatoryActionIds.SEQUENCE_APPLY_DRAFT,
                IrisObservatoryActionIds.SEQUENCE_START,
                IrisObservatoryActionIds.SEQUENCE_PAUSE,
                IrisObservatoryActionIds.SEQUENCE_RESUME,
                IrisObservatoryActionIds.SEQUENCE_STOP,
                IrisObservatoryActionIds.GUIDE_START,
                IrisObservatoryActionIds.GUIDE_STOP,
                IrisObservatoryActionIds.STACK_START_LIVE,
                IrisObservatoryActionIds.STACK_PAUSE_LIVE,
                IrisObservatoryActionIds.STACK_RESET_LIVE,
            ),
            all.map { it.id },
        )
        val actions = all.filter { it.id.value.startsWith("capture.") }
        assertTrue(actions.all { it.version == IrisCapabilityVersion(1, 0) })
        assertTrue(actions.all { it.surfaces == setOf(IrisSurface.ANDROID_HOST) })
        assertTrue(actions.all { it.minimumAccess == IrisAccessLevel.CONTROL })
        assertTrue(actions.all { it.targetResourceId == IrisObservatoryResourceIds.CAPTURE_STATE })
        assertTrue(actions.all { it.confirmation == IrisConfirmationRequirement.USER_CONFIRMATION })
        assertTrue(actions.all { it.risk == IrisActionRisk.REVERSIBLE })
        assertTrue(actions.all { !it.canRunAsynchronously })
        val sequence = all.filter { it.id.value.startsWith("sequence.") }
        val shared = setOf(IrisSurface.ANDROID_HOST, IrisSurface.ANDROID_REMOTE, IrisSurface.WEB_REMOTE)
        assertTrue(sequence.all { it.surfaces == shared })
        assertTrue(sequence.all { it.targetResourceId == IrisObservatoryResourceIds.SEQUENCE_STATE })
        assertTrue(sequence.all { it.confirmation == IrisConfirmationRequirement.USER_CONFIRMATION })
        assertEquals(
            setOf(IrisObservatoryActionIds.SEQUENCE_START, IrisObservatoryActionIds.SEQUENCE_STOP),
            sequence.filter { it.canRunAsynchronously }.map { it.id }.toSet(),
        )
        val guide = all.filter { it.id.value.startsWith("guide.") }
        assertTrue(guide.all { it.targetResourceId == IrisObservatoryResourceIds.GUIDING_STATE })
        assertEquals(
            setOf(IrisObservatoryActionIds.GUIDE_START),
            guide.filter { it.canRunAsynchronously }.map { it.id }.toSet(),
        )
        val stack = all.filter { it.id.value.startsWith("stack.") }
        assertTrue(stack.all { it.targetResourceId == IrisObservatoryResourceIds.STACKING_STATE })
        assertEquals(
            IrisActionRisk.DESTRUCTIVE,
            stack.first { it.id == IrisObservatoryActionIds.STACK_RESET_LIVE }.risk,
        )

        val exposure = actions.first { it.id == IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE }
        assertEquals(listOf("capture.exposure"), exposure.impactKeys)
        assertEquals(
            emptyList(),
            IrisPayloadRules.validate(
                exposure.inputType,
                IrisValue.Record(mapOf("exposure_seconds" to IrisValue.Quantity(5.0, "s"))),
            ),
        )
        assertTrue(IrisPayloadRules.validate(
            exposure.inputType,
            IrisValue.Record(mapOf("exposure_seconds" to IrisValue.Quantity(5.0, "ms"))),
        ).isNotEmpty())
        assertEquals(
            emptyList(),
            IrisPayloadRules.validate(
                exposure.resultType,
                IrisValue.Record(
                    mapOf(
                        "exposureMicroseconds" to IrisValue.Quantity(5_000_000.0, "us"),
                        "cameraStatus" to IrisValue.Text("connected"),
                    )
                ),
            ),
        )

        val gain = actions.first { it.id == IrisObservatoryActionIds.CAPTURE_SET_GAIN }
        assertEquals(listOf("capture.gain"), gain.impactKeys)
        assertEquals(
            emptyList(),
            IrisPayloadRules.validate(
                gain.inputType,
                IrisValue.Record(mapOf("gain" to IrisValue.Quantity(160.0, "gain"))),
            ),
        )
        assertTrue(IrisPayloadRules.validate(
            gain.inputType,
            IrisValue.Record(mapOf("gain" to IrisValue.Quantity(160.0, "%"))),
        ).isNotEmpty())
        assertEquals(
            emptyList(),
            IrisPayloadRules.validate(
                gain.resultType,
                IrisValue.Record(
                    mapOf(
                        "gain" to IrisValue.Quantity(160.0, "gain"),
                        "cameraStatus" to IrisValue.Text("connected"),
                    )
                ),
            ),
        )

        val single = actions.first { it.id == IrisObservatoryActionIds.CAPTURE_SINGLE }
        assertEquals(listOf("capture.frame"), single.impactKeys)
        assertEquals(
            emptyList(),
            IrisPayloadRules.validate(
                single.inputType,
                IrisValue.Record(mapOf("count" to IrisValue.Quantity(1.0, "count"))),
            ),
        )
        assertTrue(IrisPayloadRules.validate(
            single.inputType,
            IrisValue.Record(mapOf("count" to IrisValue.Quantity(1.0, "gain"))),
        ).isNotEmpty())
        assertEquals(
            emptyList(),
            IrisPayloadRules.validate(
                single.resultType,
                IrisValue.Record(
                    mapOf(
                        "format" to IrisValue.Text("FITS"),
                        "cameraStatus" to IrisValue.Text("connected"),
                    )
                ),
            ),
        )
        assertTrue(IrisPayloadRules.validate(
            single.resultType,
            IrisValue.Record(
                mapOf(
                    "format" to IrisValue.Text("PNG"),
                    "cameraStatus" to IrisValue.Text("connected"),
                )
            ),
        ).isNotEmpty())
    }
}
