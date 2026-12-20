package com.indigo.mobileobservatory.ui.screens

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.indigo.mobileobservatory.horizon.HorizonProfileRepository
import com.indigo.mobileobservatory.sequence.SequenceRuntime
import com.indigo.mobileobservatory.sequence.SequenceSkyTarget
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.sequence.targetAltitudeCurve
import com.indigo.mobileobservatory.sequence.tonightWindow
import java.time.Instant

@Composable
fun SequenceAdvancedEditor(
    runtime: SequenceRuntime,
    enabled: Boolean,
    hardware: SequenceHardwareSnapshot = SequenceHardwareSnapshot(),
    latitudeDeg: Double? = null,
    longitudeDeg: Double? = null,
    chartColor: Color = MaterialTheme.colorScheme.primary,
    skyTarget: SequenceSkyTarget? = null,
    pointingRaHours: Double? = null,
    pointingDecDeg: Double? = null,
    modifier: Modifier = Modifier,
    fileAction: (() -> Unit) -> Unit = { it() }
) {
    val generation by runtime.generation.collectAsStateWithPageLifecycle()
    val document by runtime.document.collectAsStateWithPageLifecycle()
    val chinese = LocalConfiguration.current.locales[0].language.startsWith("zh")
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val canUndo by runtime.canUndo.collectAsStateWithPageLifecycle()
    val canRedo by runtime.canRedo.collectAsStateWithPageLifecycle()
    val locked by runtime.locked.collectAsStateWithPageLifecycle()
    val runState by runtime.state.collectAsStateWithPageLifecycle()
    val remoteCatalog by runtime.templateCatalog.collectAsStateWithPageLifecycle()
    val context = LocalContext.current
    val activeHorizon by remember(context) { HorizonProfileRepository.shared(context) }.activeProfile.collectAsState()
    val chartWindow = remember(latitudeDeg, longitudeDeg, generation) {
        if (latitudeDeg != null && longitudeDeg != null) {
            tonightWindow(Instant.now(), latitudeDeg, longitudeDeg)
        } else {
            null
        }
    }
    SharedSequenceAdvancedEditor(
        runtime = AdvancedEditorActions(
            onEdit = runtime::editSequence,
            undoEdit = runtime::undoEdit,
            redoEdit = runtime::redoEdit,
            setLocked = runtime::setLocked,
            load = runtime::load,
            save = runtime::save,
            saveSetTemplate = { runtime.saveSetTemplate(it) },
            saveTargetSnippet = { runtime.saveTargetSnippet(it) },
            insertSetTemplate = { parent, name -> runtime.insertSetTemplate(parent, name) },
            insertSavedTarget = { parent, name -> runtime.insertSavedTarget(parent, name) },
            addTarget = { sky -> runtime.addTarget(sky.name, sky.raHours, sky.decDeg, sky.positionAngleDeg) }
        ),
        enabled = enabled, root = document ?: return, generation = generation,
        chinese = chinese, landscape = landscape, canUndo = canUndo, canRedo = canRedo, locked = locked,
        runNodeId = runState.currentNodeId, nodeStatus = runState.nodeStatus,
        templateNames = remoteCatalog?.templates ?: runtime.templateNames(),
        setTemplateNames = remoteCatalog?.setTemplates ?: runtime.setTemplateNames(),
        savedTargetNames = remoteCatalog?.savedTargets ?: runtime.savedTargetNames(),
        hardware = hardware, chartColor = chartColor, skyTarget = skyTarget,
        altitudeCurve = { ra, dec ->
            if (latitudeDeg != null && longitudeDeg != null && chartWindow != null) {
                targetAltitudeCurve(ra, dec, latitudeDeg, longitudeDeg, chartWindow.first, chartWindow.second).map { it.altitudeDeg }
            } else emptyList()
        },
        horizonCurve = { ra, dec ->
            val profile = activeHorizon
            if (profile != null && latitudeDeg != null && longitudeDeg != null && chartWindow != null) {
                targetAltitudeCurve(
                    ra, dec, latitudeDeg, longitudeDeg, chartWindow.first, chartWindow.second,
                    horizonProfile = profile
                ).mapNotNull { it.horizonAltitudeDeg }
            } else emptyList()
        },
        pointingRaHours = pointingRaHours, pointingDecDeg = pointingDecDeg,
        modifier = modifier, fileAction = fileAction
    )
}
