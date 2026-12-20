package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class ObservatorySequenceAltitudeWiringTest {
    @Test
    fun sequenceTreeAltitudeReadIsGatedByControlCapabilityAndEnabledActions() {
        val screen = File(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatorySequenceScreen.kt"
        ).readText()
        assertTrue(screen.contains("canReadSequenceAltitude("))
        assertTrue(screen.contains("canControl = state.canControl"))
        assertTrue(screen.contains("sequenceCapability = state.capabilities.sequence"))
        assertTrue(screen.contains("state.mount.siteLatitudeDeg"))
        assertTrue(screen.contains("state.mount.siteLongitudeDeg"))

        val tree = File(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/sequence/SequenceTree.kt"
        ).readText()
        assertTrue(
            tree.contains(
                "enabled = actions.enabled && ra in 0.0..24.0 && dec in -90.0..90.0"
            )
        )
    }
}
