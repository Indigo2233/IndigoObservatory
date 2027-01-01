package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.indigo.mobileobservatory.horizon.HorizonProfile
import com.indigo.mobileobservatory.horizon.HorizonProfileRepository
import com.indigo.mobileobservatory.sequence.SequenceRuntime
import com.indigo.mobileobservatory.sequence.SequenceSkyTarget
import com.indigo.mobileobservatory.sequence.SequenceTemplateCatalog
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.sequence.targetAltitudeCurve
import com.indigo.mobileobservatory.sequence.tonightWindow
import java.time.Instant

internal data class SequenceAltitudeCurves(
    val altitude: List<Double> = emptyList(),
    val horizon: List<Double> = emptyList()
)

private class SequenceAltitudeCurveCache(
    private val latitudeDeg: Double?,
    private val longitudeDeg: Double?,
    private val horizonProfile: HorizonProfile?,
    private val window: Pair<Instant, Instant>?
) {
    private val values = mutableMapOf<Pair<Double, Double>, SequenceAltitudeCurves>()

    fun get(raHours: Double, decDegrees: Double): SequenceAltitudeCurves =
        values.getOrPut(raHours to decDegrees) {
            sequenceAltitudeCurves(
                raHours = raHours,
                decDegrees = decDegrees,
                latitudeDeg = latitudeDeg,
                longitudeDeg = longitudeDeg,
                horizonProfile = horizonProfile,
                window = window
            )
        }
}

internal fun sequenceAltitudeCurves(
    raHours: Double,
    decDegrees: Double,
    latitudeDeg: Double?,
    longitudeDeg: Double?,
    horizonProfile: HorizonProfile?,
    window: Pair<Instant, Instant>? = null
): SequenceAltitudeCurves {
    if (latitudeDeg == null || longitudeDeg == null) return SequenceAltitudeCurves()
    val (from, until) = window ?: tonightWindow(Instant.now(), latitudeDeg, longitudeDeg)
    val samples = targetAltitudeCurve(
        raHours = raHours,
        decDeg = decDegrees,
        latitudeDeg = latitudeDeg,
        longitudeDeg = longitudeDeg,
        from = from,
        until = until,
        horizonProfile = horizonProfile
    )
    val horizon = if (horizonProfile != null) {
        samples.mapNotNull { it.horizonAltitudeDeg }
            .takeIf { it.size == samples.size }
            .orEmpty()
    } else {
        emptyList()
    }
    return SequenceAltitudeCurves(
        altitude = samples.map { it.altitudeDeg },
        horizon = horizon
    )
}

internal data class RuntimeAdvancedBinding(
    val ui: SequenceAdvancedUi?,
    val actions: SequenceAdvancedActions
)

@Composable
internal fun rememberSequenceTemplateCatalog(runtime: SequenceRuntime): SequenceTemplateCatalog {
    val remote by runtime.templateCatalog.collectAsStateWithPageLifecycle()
    return remote ?: runtime.localTemplateCatalog.collectAsStateWithPageLifecycle().value
}

/** Binds the Android runtime's observable tree to the shared advanced-editor host. */
@Composable
internal fun rememberRuntimeAdvancedBinding(
    runtime: SequenceRuntime,
    enabled: Boolean,
    hardware: SequenceHardwareSnapshot,
    latitudeDeg: Double?,
    longitudeDeg: Double?,
    catalog: SequenceTemplateCatalog = rememberSequenceTemplateCatalog(runtime),
    onFileError: (Throwable) -> Unit = {}
): RuntimeAdvancedBinding {
    val document by runtime.document.collectAsStateWithPageLifecycle()
    val generation by runtime.generation.collectAsStateWithPageLifecycle()
    val canUndo by runtime.canUndo.collectAsStateWithPageLifecycle()
    val canRedo by runtime.canRedo.collectAsStateWithPageLifecycle()
    val locked by runtime.locked.collectAsStateWithPageLifecycle()
    val runState by runtime.state.collectAsStateWithPageLifecycle()
    val context = LocalContext.current
    val activeHorizon by remember(context) {
        HorizonProfileRepository.shared(context)
    }.activeProfile.collectAsStateWithPageLifecycle()
    val chartWindow = remember(latitudeDeg, longitudeDeg, generation) {
        if (latitudeDeg != null && longitudeDeg != null) {
            tonightWindow(Instant.now(), latitudeDeg, longitudeDeg)
        } else {
            null
        }
    }
    val altitudeCurveCache = remember(latitudeDeg, longitudeDeg, activeHorizon, chartWindow, generation) {
        SequenceAltitudeCurveCache(latitudeDeg, longitudeDeg, activeHorizon, chartWindow)
    }
    fun canEditRuntime(): Boolean = enabled && !runtime.running() && !runtime.locked.value
    val actions = SequenceAdvancedActions(
        edit = { block -> if (canEditRuntime()) runtime.editSequence(block) },
        undo = { if (canEditRuntime()) runtime.undoEdit() },
        redo = { if (canEditRuntime()) runtime.redoEdit() },
        setLocked = { if (enabled && !runtime.running()) runtime.setLocked(it) },
        load = { name ->
            if (canEditRuntime()) {
                runCatching { runtime.load(name) }.onFailure(onFileError)
            }
        },
        saveSequence = { name, done ->
            if (!canEditRuntime()) {
                done(false)
            } else {
                done(runCatching { runtime.save(name) }.onFailure(onFileError).isSuccess)
            }
        },
        saveSet = { id, _, done ->
            if (!canEditRuntime()) {
                done(false)
            } else {
                done(runCatching { runtime.saveSetTemplate(id) }.onFailure(onFileError).getOrDefault(false))
            }
        },
        saveTarget = { id, _, done ->
            if (!canEditRuntime()) {
                done(false)
            } else {
                done(runCatching { runtime.saveTargetSnippet(id) }.onFailure(onFileError).getOrDefault(false))
            }
        },
        insertSnippet = { kind, parentId, name, done ->
            if (!canEditRuntime()) {
                done(false)
            } else {
                val result = runCatching {
                    if (kind == "target") runtime.insertSavedTarget(parentId, name)
                    else runtime.insertSetTemplate(parentId, name)
                }.onFailure(onFileError).getOrDefault(false)
                done(result)
            }
        },
        renameSnippet = { kind, oldName, newName ->
            if (canEditRuntime()) {
                runCatching { runtime.renameSnippet(kind, oldName, newName) }.onFailure(onFileError)
            }
        },
        deleteSnippet = { kind, name ->
            if (canEditRuntime()) {
                runCatching { runtime.deleteSnippet(kind, name) }.onFailure(onFileError)
            }
        },
        addTarget = { sky ->
            if (canEditRuntime()) {
                runtime.addTarget(sky.name, sky.raHours, sky.decDeg, sky.positionAngleDeg)
            }
        },
        apply = {},
        discard = {},
        altitudeCurve = { raHours, decDegrees ->
            altitudeCurveCache.get(raHours, decDegrees).altitude
        },
        horizonCurve = { raHours, decDegrees ->
            altitudeCurveCache.get(raHours, decDegrees).horizon
        }
    )
    val ui = document?.let { root ->
        SequenceAdvancedUi(
            root = root,
            generation = generation,
            canUndo = canUndo,
            canRedo = canRedo,
            locked = locked,
            templateNames = catalog.templates,
            setTemplateNames = catalog.setTemplates,
            savedTargetNames = catalog.savedTargets,
            confirmOverwrite = false,
            templateActionLabel = "save",
            runNodeId = runState.currentNodeId,
            nodeStatus = runState.nodeStatus
        )
    }
    return RuntimeAdvancedBinding(ui = ui, actions = actions)
}

/** Used only for standalone/test entry points that have no enclosing session page. */
internal fun runtimeAdvancedGuard(
    ui: SequenceAdvancedUi,
    hardware: SequenceHardwareSnapshot
): SequenceActionGuard = SequenceActionGuard(
    sessionKey = "android-runtime",
    controlEpoch = 0L,
    canControl = true,
    phase = "idle",
    revision = null,
    mode = "advanced",
    draft = null,
    simpleDirty = false,
    simpleConflict = false,
    locked = ui.locked,
    applying = false,
    checkingRecovery = false,
    canStart = true,
    planTitle = "",
    overviewZh = "",
    overviewEn = "",
    advancedGeneration = ui.generation,
    advancedDirty = ui.dirty,
    advancedLocked = ui.locked,
    advancedConflict = false,
    hardware = hardware,
    executionReady = !ui.locked
)
