package com.indigo.mobileobservatory.iris.capability

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IrisObservatoryActionsTest {
    @Test
    fun captureActionsDeclareTypedInputsResultsPermissionsAndImpacts() {
        val actions = IrisObservatoryActionModule.descriptors
        assertEquals(
            listOf(
                IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE,
                IrisObservatoryActionIds.CAPTURE_SET_GAIN,
                IrisObservatoryActionIds.CAPTURE_SINGLE,
            ),
            actions.map { it.id },
        )
        assertTrue(actions.all { it.version == IrisCapabilityVersion(1, 0) })
        assertTrue(actions.all { it.surfaces == setOf(IrisSurface.ANDROID_HOST) })
        assertTrue(actions.all { it.minimumAccess == IrisAccessLevel.CONTROL })
        assertTrue(actions.all { it.targetResourceId == IrisObservatoryResourceIds.CAPTURE_STATE })
        assertTrue(actions.all { it.confirmation == IrisConfirmationRequirement.USER_CONFIRMATION })
        assertTrue(actions.all { it.risk == IrisActionRisk.REVERSIBLE })
        assertTrue(actions.all { !it.canRunAsynchronously })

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
