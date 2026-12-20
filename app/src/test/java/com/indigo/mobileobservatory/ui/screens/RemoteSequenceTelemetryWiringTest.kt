package com.indigo.mobileobservatory.ui.screens

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSequenceTelemetryWiringTest {
    private fun read(relative: String): String = File(relative).readText()

    @Test
    fun remoteSequenceParsesAndRendersHostAutofocusAndAltitudeCurve() {
        val models = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteModels.kt"
        )
        val protocol = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteProtocol.kt"
        )
        val session = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteObservatorySession.kt"
        )
        val actions = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteObservatoryActions.kt"
        )
        val uiModel = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/model/ObservatorySession.kt"
        )
        val screen = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatorySequenceScreen.kt"
        )
        val workspace = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SequenceWorkspace.kt"
        )
        val androidSession = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidObservatorySession.kt"
        )

        assertTrue(models.contains("val autofocus: RemoteAutofocusInfo? = null"))
        assertTrue(models.contains("val autofocus: List<AutofocusRun> = emptyList()"))
        assertTrue(models.contains("val altitudeCurve: List<Double> = emptyList()"))
        assertTrue(protocol.contains("autofocus = if (activeController) parseAutofocus(autofocusObject) else null"))
        assertTrue(protocol.contains("parseAutofocusRuns(sequence?.arr(\"autofocus\"))"))
        assertTrue(protocol.contains("parseAltitudeCurve(sequence?.arr(\"altitudeCurve\"))"))

        assertTrue(uiModel.contains("val autofocus: List<AutofocusRun> = emptyList()"))
        assertTrue(uiModel.contains("val autofocusProgress: ObservatoryAutofocusProgressUi? = null"))
        assertTrue(uiModel.contains("val altitudeCurve: List<Double> = emptyList()"))
        assertTrue(session.contains("autofocus = if (privateAccess) it.autofocus else emptyList()"))
        assertTrue(session.contains("autofocusProgress = autofocusProgress"))
        assertTrue(session.contains("altitudeCurve = if (privateAccess) it.altitudeCurve else emptyList()"))
        assertTrue(actions.contains("onRead(parseAltitudeCurve(result?.arr(\"altitude\")))"))

        assertTrue(screen.contains("remoteSequenceAltitudeRequest(state)"))
        assertTrue(screen.contains("actions.tasks.readSequenceAltitude"))
        assertTrue(screen.contains("remoteSequenceAltitudeMatches(liveState.value, request)"))
        assertTrue(screen.contains("autofocus = sequence.autofocus"))
        assertTrue(screen.contains("autofocusProgress = sequence.autofocusProgress"))
        assertTrue(screen.contains("altitudeCurve = altitudeCurve"))
        assertTrue(screen.contains("executionReady = remoteSequenceExecutionReady(sequence)"))

        assertTrue(workspace.contains("val autofocusProgress: ObservatoryAutofocusProgressUi? = null"))
        assertTrue(workspace.contains("activeAutofocusProgress"))
        assertTrue(workspace.contains("progress.samples.map { it.hfr }"))
        assertTrue(workspace.contains("autofocusProgressLine(progress)"))

        assertTrue(androidSession.contains("val sequenceGeneration by viewModel.sequenceRuntime.generation"))
        assertTrue(androidSession.contains("revision = sequenceGeneration"))
    }
}
