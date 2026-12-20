package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.indigo.mobileobservatory.sequence.SequenceRuntime
import com.indigo.mobileobservatory.sequence.SequenceSkyTarget
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.sequence.targetAltitudeCurve
import com.indigo.mobileobservatory.sequence.tonightWindow
import java.time.Instant

internal data class RuntimeAdvancedBinding(
    val ui: SequenceAdvancedUi?,
    val actions: SequenceAdvancedActions
)

/** Binds the Android runtime's observable tree to the shared advanced-editor host. */
@Composable
internal fun rememberRuntimeAdvancedBinding(
    runtime: SequenceRuntime,
    enabled: Boolean,
    hardware: SequenceHardwareSnapshot,
    latitudeDeg: Double?,
    longitudeDeg: Double?,
    onFileError: (Throwable) -> Unit = {}
): RuntimeAdvancedBinding {
    val document by runtime.document.collectAsStateWithPageLifecycle()
    val generation by runtime.generation.collectAsStateWithPageLifecycle()
    val canUndo by runtime.canUndo.collectAsStateWithPageLifecycle()
    val canRedo by runtime.canRedo.collectAsStateWithPageLifecycle()
    val locked by runtime.locked.collectAsStateWithPageLifecycle()
    val runState by runtime.state.collectAsStateWithPageLifecycle()
    val catalog by runtime.templateCatalog.collectAsStateWithPageLifecycle()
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
        addTarget = { sky ->
            if (canEditRuntime()) {
                runtime.addTarget(sky.name, sky.raHours, sky.decDeg, sky.positionAngleDeg)
            }
        },
        apply = {},
        discard = {},
        altitudeCurve = { raHours, decDegrees ->
            if (latitudeDeg != null && longitudeDeg != null) {
                val window = tonightWindow(Instant.now(), latitudeDeg, longitudeDeg)
                targetAltitudeCurve(raHours, decDegrees, latitudeDeg, longitudeDeg, window.first, window.second)
                    .map { it.altitudeDeg }
            } else emptyList()
        }
    )
    val ui = document?.let { root ->
        SequenceAdvancedUi(
            root = root,
            generation = generation,
            canUndo = canUndo,
            canRedo = canRedo,
            locked = locked,
            templateNames = catalog?.templates ?: runtime.templateNames(),
            setTemplateNames = catalog?.setTemplates ?: runtime.setTemplateNames(),
            savedTargetNames = catalog?.savedTargets ?: runtime.savedTargetNames(),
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
