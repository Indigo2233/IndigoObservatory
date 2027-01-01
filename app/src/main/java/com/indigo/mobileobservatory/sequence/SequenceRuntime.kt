package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.catalog.SupportLevel
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal class SequenceRunInterrupted(message: String) : IllegalStateException(message)

enum class SequenceEditorMode { Simple, Advanced }

enum class SequenceTemplateKind(val wireName: String) {
    SEQUENCE("sequence"),
    SET("set"),
    TARGET("target");

    companion object {
        fun fromWire(value: String): SequenceTemplateKind? =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) }
    }
}

data class SequenceTemplateCatalog(
    val templates: List<String> = emptyList(),
    val setTemplates: List<String> = emptyList(),
    val savedTargets: List<String> = emptyList()
)

/**
 * Bridge to a remote Host-owned sequence. The Client edits its own draft and
 * submits it for execution; the Host remains the source of run state while the
 * session is attached.
 */
interface SequenceRemoteSession {
    val state: StateFlow<SequenceRunState>
    val plannedFrames: StateFlow<Int?>
    val requiresSkip: StateFlow<Boolean>
    fun start(
        draft: SimpleSequenceDraft,
        mode: SequenceEditorMode,
        documentJson: String?,
        confirmRestart: Boolean
    )
    fun pause()
    fun resume()
    fun stop()
    fun skip()
    fun skipToEnd()
    val templateCatalog: StateFlow<SequenceTemplateCatalog>
    fun saveTemplate(kind: SequenceTemplateKind, name: String, json: String)
    fun loadTemplate(kind: SequenceTemplateKind, name: String, onLoaded: (Result<String>) -> Unit)
    fun importSequence(name: String, json: String, onImported: (Result<String>) -> Unit = {}) {
        saveTemplate(SequenceTemplateKind.SEQUENCE, name, json)
        onImported(Result.success(name))
    }
    fun deleteTemplate(kind: SequenceTemplateKind, name: String, onResult: (Result<Unit>) -> Unit = {}) {
        onResult(Result.failure(UnsupportedOperationException("deleteTemplate")))
    }
    fun renameTemplate(
        kind: SequenceTemplateKind,
        name: String,
        newName: String,
        onResult: (Result<String>) -> Unit = {}
    ) {
        onResult(Result.failure(UnsupportedOperationException("renameTemplate")))
    }
}

private const val MAX_SEQUENCE_TEMPLATE_BYTES = 400_000L

internal enum class SequenceDraftOpen { Opened, NeedsConfirmation, Busy }

/** Serialize library-name allocation and writes from both the editor and assistant. */
internal object SavedSequences {
    private val changes = MutableStateFlow(0L)
    val revision = changes.asStateFlow()
    fun changed() = changes.update { it + 1 }

    fun directory(filesDir: File) = File(filesDir, "sequences")
}

data class SequenceMosaicPanel(
    val number: Int,
    val row: Int,
    val column: Int,
    val raHours: Double,
    val decDeg: Double,
    val enabled: Boolean = true
)

data class SequenceMosaicPlan(
    val name: String,
    val centerRaHours: Double,
    val centerDecDeg: Double,
    val positionAngleDeg: Double,
    val rows: Int,
    val columns: Int,
    val overlapPercent: Int,
    val traversal: String = "SNAKE",
    val startCorner: String = "TOP_LEFT",
    val panels: List<SequenceMosaicPanel>,
    val rotateWithRotator: Boolean = false
)

interface SequenceHardware {
    suspend fun awaitExposureReady() = Unit
    fun opticalSignature(): String? = null
    fun opticalTrainSignature(): String? = opticalSignature()

    suspend fun takeExposure(
        seconds: Double,
        gain: Int,
        offset: Int,
        destDir: File,
        binning: Int = 1,
        imageType: String = "LIGHT"
    ): SessionFrame
    suspend fun switchFilter(name: String, fallbackPosition: Int?) = switchFilter(name)
    suspend fun switchFilter(name: String)
    suspend fun cool(targetC: Double, durationMinutes: Double = 0.0)
    suspend fun warm(durationMinutes: Double = 0.0)
    suspend fun slew(raHours: Double, decDeg: Double)
    suspend fun center(raHours: Double, decDeg: Double)
    suspend fun center(raHours: Double, decDeg: Double, policy: SequenceCenterPolicy) {
        if (policy != SequenceCenterPolicy.LEGACY) throw DeviceUnavailable("sequence_center_unsupported")
        center(raHours, decDeg)
    }
    suspend fun plateSolve(): Pair<Double, Double>
    suspend fun syncMount(raHours: Double, decDeg: Double)
    suspend fun guide(enabled: Boolean, forceCalibration: Boolean = false)
    suspend fun dither(radiusPx: Double)
    suspend fun tracking(mode: Int)
    suspend fun goHome()
    suspend fun cover(open: Boolean)
    suspend fun dewHeater(on: Boolean)
    suspend fun usbLimit(value: Int)
    suspend fun flatLight(on: Boolean)
    suspend fun flatBrightness(value: Int)
    suspend fun moveFocuser(position: Int)
    suspend fun rotateTo(angleDeg: Double)
    fun isRotatorConnected(): Boolean
    suspend fun autofocus(destDir: File): AutofocusRun
    suspend fun waitUntil(epochMillis: Long)
    fun guidingLocked(): Boolean
    fun guidingActive(): Boolean = guidingLocked()
    fun raHours(): Double?
    fun decDeg(): Double?
    fun focuserPosition(): Int = 0
}

class SequenceRuntime(
    private val templatesDir: File,
    private val sessionsDir: File,
    private val scope: CoroutineScope,
    private val hardware: SequenceHardware,
    private val world: SequenceWorld = SequenceWorld.System,
    private val runLifetime: suspend (suspend () -> Unit) -> Unit = { it() }
) : SequenceDevicePort {
    @Volatile
    private var sessionDir: File? = null
    @Volatile
    private var recoveryCandidate: File? = null
    @Volatile
    private var recoveryCandidateScanned = false
    private val recoveryScanLock = Any()
    private var runRoot: NinaNode? = null
    private var exposureLedger: ExposureDispatchLedger? = null
    private val _remainingDraft = MutableStateFlow<SimpleSequenceDraft?>(null)
    val remainingDraft: StateFlow<SimpleSequenceDraft?> = _remainingDraft.asStateFlow()
    private val _unconfirmedExposure = MutableStateFlow(false)
    val unconfirmedExposure: StateFlow<Boolean> = _unconfirmedExposure.asStateFlow()
    private val manifestMutex = Mutex()
    private val opticalPathMutex = Mutex()
    private var runId = ""
    private var manifestRows = SequenceManifestRows()
    private val quickScan = SequenceQuickScan(scope)
    @Volatile private var qualityQueue: SequenceQualityQueue? = null
    private var delayedCheckpoint: Job? = null
    private var latestTarget: NinaNode? = null
    private val _archive = MutableStateFlow<SequenceFrameArchive?>(null)
    internal val archive = _archive.asStateFlow()

    internal fun localArchive(): SequenceFrameArchive? = _archive.value.takeIf { remote() == null }

    private fun publishFrames(rows: List<SessionFrame>) {
        _frames.value = rows
        val dir = sessionDir
        _archive.value = if (dir == null || rows.isEmpty()) null
        else SequenceFrameArchive(runId, dir, (_archive.value?.revision ?: 0) + 1, rows)
    }

    private fun detachFinishedHistory() {
        if (remote() == null && _state.value.phase in setOf(SequencePhase.Completed, SequencePhase.Stopped, SequencePhase.Failed)) {
            publishFrames(emptyList())
            _autofocus.value = emptyList()
            setLocalState(SequenceRunState(SequencePhase.Idle))
        }
    }

    private var runSettings = SequenceSettings()

    private val remoteSession = MutableStateFlow<SequenceRemoteSession?>(null)
    private val _state = MutableStateFlow(SequenceRunState(SequencePhase.Idle))
    private val _displayState = MutableStateFlow(SequenceRunState(SequencePhase.Idle))
    val state: StateFlow<SequenceRunState> = _displayState.asStateFlow()
    private var remoteStateJob: Job? = null
    private var remoteTemplateJob: Job? = null
    private val _remoteTemplateCatalog = MutableStateFlow<SequenceTemplateCatalog?>(null)
    val templateCatalog: StateFlow<SequenceTemplateCatalog?> = _remoteTemplateCatalog.asStateFlow()

    fun attachRemote(session: SequenceRemoteSession?) {
        remoteStateJob?.cancel()
        remoteStateJob = null
        remoteTemplateJob?.cancel()
        remoteTemplateJob = null
        remoteSession.value = session
        if (session == null) {
            _displayState.value = _state.value
            _remoteTemplateCatalog.value = null
        } else {
            _displayState.value = session.state.value
            remoteStateJob = scope.launch {
                session.state.collect { _displayState.value = it }
            }
            _remoteTemplateCatalog.value = session.templateCatalog.value
            remoteTemplateJob = scope.launch {
                session.templateCatalog.collect { _remoteTemplateCatalog.value = it }
            }
        }
    }

    private fun setLocalState(value: SequenceRunState) {
        _state.value = value
        if (remote() == null) _displayState.value = value
    }

    private fun remote(): SequenceRemoteSession? = remoteSession.value
    private val _mode = MutableStateFlow(SequenceEditorMode.Simple)
    val mode: StateFlow<SequenceEditorMode> = _mode.asStateFlow()
    private val _draft = MutableStateFlow(
        SimpleSequenceDraft(title = "Target", raHours = 0.0, decDegrees = 0.0, rows = listOf(
            SimpleExposureRow(filterName = null, exposureSeconds = 30.0, gain = -1, offset = -1, count = 1)
        ))
    )
    private val initialDraft = _draft.value
    private var lastOpenedDraft: SimpleSequenceDraft? = null
    private val _showSavedDraft = MutableStateFlow(false)
    internal val showSavedDraft = _showSavedDraft.asStateFlow()
    val draft: StateFlow<SimpleSequenceDraft> = _draft.asStateFlow()
    private val _document = MutableStateFlow<NinaNode?>(null)
    val document: StateFlow<NinaNode?> = _document.asStateFlow()
    private val _frames = MutableStateFlow<List<SessionFrame>>(emptyList())
    val frames: StateFlow<List<SessionFrame>> = _frames.asStateFlow()
    private val _autofocus = MutableStateFlow<List<AutofocusRun>>(emptyList())
    val autofocus: StateFlow<List<AutofocusRun>> = _autofocus.asStateFlow()
    private val _generation = MutableStateFlow(0)
    val generation: StateFlow<Int> = _generation.asStateFlow()
    private val history = SequenceHistory()
    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()
    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    val control = SequenceControl()
    private val engine = SequenceEngine(this, control, world) { next ->
        // Publish terminal state after the session manifest has been committed.
        if (next.phase == SequencePhase.Running || next.phase == SequencePhase.Paused) {
            setLocalState(if (next.phase == SequencePhase.Running && control.isPaused) {
                _state.value.copy(phase = SequencePhase.Paused, framesDone = next.framesDone, nodeStatus = next.nodeStatus)
            } else next)
        }
    }
    private var guidingWanted = false
    // Optical steps run under opticalPathMutex. Use the actual target container, including
    // the target inherited by trigger runners. null means no unambiguous target.
    private val pendingCenters = mutableSetOf<NinaNode?>()

    fun setMode(mode: SequenceEditorMode) {
        if (running()) return
        if (mode != _mode.value) detachFinishedHistory()
        if (mode == SequenceEditorMode.Advanced && _document.value == null) {
            _document.value = emptyAdvancedSequence(_draft.value.title)
            history.clear()
            publishHistory()
            _generation.value = _generation.value + 1
        }
        _mode.value = mode
    }

    fun importSimpleDraft() {
        if (running()) return
        publishLoadedDocument(_draft.value.toNinaSequence())
    }

    fun editSequence(block: (NinaNode) -> Boolean) {
        if (_locked.value) return
        val root = editableDocument()
        val before = root.toJson(indent = 0)
        if (block(root)) {
            root.syncMosaicPreparations()
            history.record(before)
            publishEditedDocument(root)
        }
    }

    fun undoEdit() {
        if (_locked.value) return
        val current = _document.value ?: return
        val previous = history.undo(current.toJson(indent = 0)) ?: return
        publishEditedDocument(parseNinaSequence(previous))
    }

    fun redoEdit() {
        if (_locked.value) return
        val current = _document.value ?: return
        val next = history.redo(current.toJson(indent = 0)) ?: return
        publishEditedDocument(parseNinaSequence(next))
    }

    fun setLocked(locked: Boolean) {
        if (running()) return
        _locked.value = locked
    }

    private fun publishHistory() {
        _canUndo.value = history.canUndo
        _canRedo.value = history.canRedo
    }

    fun updateDraft(draft: SimpleSequenceDraft) {
        if (running()) return
        if (draft != _draft.value) detachFinishedHistory()
        _draft.value = draft
    }

    /** Called on the editor's UI thread, after checking for an interrupted session. */
    internal fun openSavedDraft(draft: SimpleSequenceDraft, replace: Boolean = false): SequenceDraftOpen {
        if (running() || _locked.value || _state.value.phase == SequencePhase.Interrupted) return SequenceDraftOpen.Busy
        val current = _draft.value
        if (!replace && current != initialDraft && current != lastOpenedDraft && current != draft) {
            return SequenceDraftOpen.NeedsConfirmation
        }
        detachFinishedHistory()
        lastOpenedDraft = draft
        _draft.value = draft
        _mode.value = SequenceEditorMode.Simple
        _showSavedDraft.value = true
        return SequenceDraftOpen.Opened
    }

    internal fun savedDraftShown() { _showSavedDraft.value = false }

    // Active pages share one listing. Returning after the last page stopped rechecks
    // disk. Frame updates and document edits never trigger scans.
    internal val localTemplateCatalog: StateFlow<SequenceTemplateCatalog> by lazy {
        SavedSequences.revision.map {
            withContext(Dispatchers.IO) { readLocalCatalog() }
        }.stateIn(scope, SharingStarted.WhileSubscribed(), SequenceTemplateCatalog())
    }

    private class CatalogSnapshot(val revision: Long, val epoch: Long?, val catalog: SequenceTemplateCatalog)
    private val catalogLock = Any()
    private var lastCatalog: CatalogSnapshot? = null

    // The Host's HTTP worker needs a complete first response even with no UI subscribers.
    // Keep disk I/O independent of the runtime monitor used by sequence controls.
    internal fun templateCatalogForStatus(controlEpoch: Long): SequenceTemplateCatalog =
        remote()?.templateCatalog?.value ?: readLocalCatalog(controlEpoch)

    private fun readLocalCatalog(controlEpoch: Long? = null): SequenceTemplateCatalog = synchronized(catalogLock) {
        val revision = SavedSequences.revision.value
        val last = lastCatalog
        if (controlEpoch != null && last?.epoch == controlEpoch && last.revision == revision) {
            return@synchronized last.catalog
        }
        val catalog = SequenceTemplateCatalog(localTemplateNames(), localSetTemplateNames(), localSavedTargetNames())
        lastCatalog = CatalogSnapshot(revision, controlEpoch ?: last?.epoch, catalog)
        catalog
    }

    private fun libraryChanged() {
        _generation.value = _generation.value + 1
        SavedSequences.changed()
    }

    private fun localTemplateNames() = listSnippetNames(templatesDir, ".json")
    private fun localSetTemplateNames() = listSnippetNames(File(templatesDir, "templates"), ".template.json")
    private fun localSavedTargetNames() = listSnippetNames(File(templatesDir, "targets"), ".json")

    fun templateNames(): List<String> = remote()?.let {
        _remoteTemplateCatalog.value?.templates.orEmpty()
    } ?: localTemplateNames()

    fun setTemplateNames(): List<String> = remote()?.let {
        _remoteTemplateCatalog.value?.setTemplates.orEmpty()
    } ?: localSetTemplateNames()

    fun savedTargetNames(): List<String> = remote()?.let {
        _remoteTemplateCatalog.value?.savedTargets.orEmpty()
    } ?: localSavedTargetNames()

    fun save(name: String) {
        remote()?.let { session ->
            session.saveTemplate(SequenceTemplateKind.SEQUENCE, name, exportJson())
            return
        }
        templatesDir.mkdirs()
        val root = currentDocument()
        synchronized(SavedSequences) { File(templatesDir, "${sequenceFileStem(name)}.json").writeSequenceJson(root.toJson()) }
        libraryChanged()
    }

    fun exportJson(): String = currentDocument().toJson()

    fun suggestedFileName(): String {
        val root = currentDocument()
        val name = root.textField("Name") ?: _draft.value.title.ifBlank { "sequence" }
        return "${sequenceFileStem(name)}.json"
    }

    fun shareFile(): File {
        val shareDir = File(templatesDir, "shared").also { it.mkdirs() }
        val file = File(shareDir, suggestedFileName())
        file.writeSequenceJson(exportJson())
        return file
    }

    fun importJson(name: String?, json: String, onCompleted: ((Result<String>) -> Unit)? = null) {
        check(!running()) { "Sequence is running" }
        val root = parseNinaSequence(json)
        require(root.className == "SequenceRootContainer") { "Expected a NINA sequence root" }
        val stem = resolveImportTemplateStem(name, root)
        val serialized = root.toJson()
        remote()?.let { session ->
            session.importSequence(stem, serialized) { result ->
                result.onSuccess { publishLoadedDocument(root) }
                onCompleted?.invoke(result)
            }
            return
        }
        templatesDir.mkdirs()
        synchronized(SavedSequences) { File(templatesDir, "$stem.json").writeSequenceJson(serialized) }
        detachFinishedHistory()
        _document.value = root
        _mode.value = SequenceEditorMode.Advanced
        history.clear()
        publishHistory()
        libraryChanged()
        onCompleted?.invoke(Result.success(stem))
    }

    fun resolveImportTemplateStem(name: String?, json: String): String {
        val root = parseNinaSequence(json)
        require(root.className == "SequenceRootContainer") { "Expected a NINA sequence root" }
        return resolveImportTemplateStem(name, root)
    }

    private fun resolveImportTemplateStem(name: String?, root: NinaNode): String = sequenceFileStem(
        name
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.substringBeforeLast('.', missingDelimiterValue = name)
            ?.takeIf { it.isNotBlank() }
            ?: root.textField("Name")
            ?: "sequence"
    )

    fun deleteSequenceTemplate(name: String, onResult: (Result<Unit>) -> Unit = {}) {
        remote()?.let { session ->
            session.deleteTemplate(SequenceTemplateKind.SEQUENCE, name, onResult)
            return
        }
        val outcome = runCatching { deleteTemplateLibraryEntry(SequenceTemplateKind.SEQUENCE, name) }
        onResult(outcome)
    }

    fun renameSequenceTemplate(
        fromName: String,
        toName: String,
        onResult: (Result<String>) -> Unit = {}
    ) {
        remote()?.let { session ->
            session.renameTemplate(SequenceTemplateKind.SEQUENCE, fromName, toName, onResult)
            return
        }
        val outcome = runCatching {
            renameTemplateLibraryEntry(SequenceTemplateKind.SEQUENCE, fromName, toName)
        }
        onResult(outcome)
    }

    fun readSequenceTemplate(name: String, onLoaded: (Result<String>) -> Unit) {
        remote()?.let { session ->
            session.loadTemplate(SequenceTemplateKind.SEQUENCE, name, onLoaded)
            return
        }
        onLoaded(runCatching { readTemplateLibraryEntry(SequenceTemplateKind.SEQUENCE, name) })
    }

    /** Load a Client-supplied document for the next run without replacing a saved Host template. */
    fun importUnsavedDocument(json: String) {
        check(!running()) { "Sequence is running" }
        val root = parseNinaSequence(json)
        require(root.className == "SequenceRootContainer") { "Expected a NINA sequence root" }
        publishLoadedDocument(root)
    }

    fun saveSetTemplate(id: String): Boolean {
        val node = findSequenceNode(currentDocument(), id) ?: return false
        if (sequenceStructural(node)) return false
        val name = sequenceFileStem(node.textField("Name") ?: node.className)
        remote()?.let { session ->
            session.saveTemplate(SequenceTemplateKind.SET, name, node.toJson())
            return true
        }
        val dir = File(templatesDir, "templates")
        dir.mkdirs()
        File(dir, "$name.template.json").writeSequenceJson(node.toJson())
        libraryChanged()
        return true
    }

    fun saveTargetSnippet(id: String): Boolean {
        val node = findSequenceNode(currentDocument(), id) ?: return false
        if (node.className != "DeepSkyObjectContainer") return false
        val name = sequenceFileStem(dsoTargetName(node) ?: node.textField("Name") ?: "target")
        remote()?.let { session ->
            session.saveTemplate(SequenceTemplateKind.TARGET, name, node.toJson())
            return true
        }
        val dir = File(templatesDir, "targets")
        dir.mkdirs()
        File(dir, "$name.json").writeSequenceJson(node.toJson())
        libraryChanged()
        return true
    }

    fun deleteSnippet(kind: String, name: String): Boolean {
        if (remote() != null) return false
        val stem = sequenceFileStem(name)
        val file = if (kind == "target") {
            File(File(templatesDir, "targets"), "$stem.json")
        } else {
            File(File(templatesDir, "templates"), "$stem.template.json")
        }
        if (!file.exists()) return false
        val ok = file.delete()
        if (ok) libraryChanged()
        return ok
    }

    fun renameSnippet(kind: String, oldName: String, newName: String): Boolean {
        if (remote() != null) return false
        val oldStem = sequenceFileStem(oldName)
        val newStem = sequenceFileStem(newName)
        if (newStem.isBlank() || oldStem == newStem) return false
        val (dir, ext) = if (kind == "target") {
            File(templatesDir, "targets") to ".json"
        } else {
            File(templatesDir, "templates") to ".template.json"
        }
        val src = File(dir, "$oldStem$ext")
        val dst = File(dir, "$newStem$ext")
        if (!src.exists() || dst.exists()) return false
        val ok = src.renameTo(dst)
        if (ok) libraryChanged()
        return ok
    }

    fun listSequenceTargets(): List<Pair<String, String>> {
        if (_mode.value == SequenceEditorMode.Simple) {
            val d = _draft.value
            return if (d.targets.isNotEmpty()) {
                d.targets.mapIndexed { index, t -> "simple:$index" to t.name.ifBlank { "Target ${index + 1}" } }
            } else if ((d.title.isBlank() || d.title == "Target") && d.raHours == 0.0 && d.decDegrees == 0.0) {
                emptyList()
            } else {
                listOf("simple:primary" to d.title.ifBlank { "Target" })
            }
        }
        val root = currentDocument()
        val targetArea = root.collectionNodes("Items").firstOrNull { it.className == "TargetAreaContainer" }
            ?: return emptyList()
        return targetArea.collectionNodes("Items")
            .filter { it.className == "DeepSkyObjectContainer" && it.id != null }
            .map { node ->
                val id = requireNotNull(node.id)
                val label = dsoTargetName(node)?.takeIf(String::isNotBlank)
                    ?: node.textField("Name")?.takeIf(String::isNotBlank)
                    ?: id
                id to label
            }
    }

    fun replaceTarget(
        targetId: String,
        name: String,
        raHours: Double,
        decDeg: Double,
        positionAngleDeg: Double = 0.0
    ): Boolean {
        if (running()) return false
        if (targetId.startsWith("simple:")) {
            val d = _draft.value
            if (targetId == "simple:primary") {
                updateDraft(d.copy(
                    title = name,
                    raHours = raHours,
                    decDegrees = decDeg,
                    positionAngleDeg = positionAngleDeg
                ))
                return true
            }
            val idx = targetId.removePrefix("simple:").toIntOrNull() ?: return false
            if (idx !in d.targets.indices) return false
            updateDraft(d.copy(
                targets = d.targets.mapIndexed { i, t ->
                    if (i == idx) t.copy(
                        name = name,
                        raHours = raHours,
                        decDegrees = decDeg,
                        positionAngleDeg = positionAngleDeg
                    ) else t
                }
            ))
            return true
        }
        var updated = false
        editSequence { root ->
            updated = applyDsoSkyTarget(root, targetId, name, raHours, decDeg, positionAngleDeg)
            updated
        }
        return updated
    }

    fun insertSetTemplate(parentId: String, name: String): Boolean {
        remote()?.let { session ->
            session.loadTemplate(SequenceTemplateKind.SET, name) { result ->
                scope.launch {
                    result.onSuccess { json ->
                        editSequence { root -> insertSequenceSnippet(root, parentId, json) }
                    }
                }
            }
            return true
        }
        val file = File(File(templatesDir, "templates"), "$name.template.json")
        if (!file.isFile) return false
        var ok = false
        editSequence { root ->
            ok = insertSequenceSnippet(root, parentId, file.readText())
            ok
        }
        return ok
    }

    fun insertSavedTarget(parentId: String, name: String): Boolean {
        remote()?.let { session ->
            session.loadTemplate(SequenceTemplateKind.TARGET, name) { result ->
                scope.launch {
                    result.onSuccess { json ->
                        editSequence { root -> insertSequenceSnippet(root, parentId, json, "Items") }
                    }
                }
            }
            return true
        }
        val file = File(File(templatesDir, "targets"), "$name.json")
        if (!file.isFile) return false
        var ok = false
        editSequence { root ->
            ok = insertSequenceSnippet(root, parentId, file.readText(), "Items")
            ok
        }
        return ok
    }

    private fun listSnippetNames(dir: File, suffix: String): List<String> {
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles { file -> file.isFile && file.name.endsWith(suffix) }
            ?.map { file ->
                if (suffix == ".json") file.nameWithoutExtension else file.name.removeSuffix(suffix)
            }
            ?.sorted()
            ?: emptyList()
    }

    fun load(name: String) {
        if (running()) return
        remote()?.let { session ->
            session.loadTemplate(SequenceTemplateKind.SEQUENCE, name) { result ->
                scope.launch {
                    result.onSuccess { json ->
                        if (!running()) {
                            runCatching { publishLoadedDocument(parseNinaSequence(json)) }
                        }
                    }
                }
            }
            return
        }
        val root = parseNinaSequence(File(templatesDir, "$name.json").readText())
        publishLoadedDocument(root)
    }

    private fun publishLoadedDocument(root: NinaNode) {
        history.clear()
        publishEditedDocument(root)
    }

    private fun publishEditedDocument(root: NinaNode) {
        detachFinishedHistory()
        _document.value = root
        _mode.value = SequenceEditorMode.Advanced
        publishHistory()
        _generation.value = _generation.value + 1
    }

    /** Host-side storage used by the authenticated Client template library. */
    fun saveTemplateLibraryEntry(kind: SequenceTemplateKind, name: String, json: String): String {
        check(!running()) { "Sequence is running" }
        val node = parseNinaSequence(json)
        when (kind) {
            SequenceTemplateKind.SEQUENCE ->
                require(node.className == "SequenceRootContainer") { "Expected a NINA sequence root" }
            SequenceTemplateKind.SET ->
                require(!sequenceStructural(node)) { "Structural sequence nodes cannot be saved as templates" }
            SequenceTemplateKind.TARGET ->
                require(node.className == "DeepSkyObjectContainer") { "Expected a DeepSkyObjectContainer template" }
        }
        val stem = sequenceFileStem(name)
        val file = templateLibraryFile(kind, stem)
        file.parentFile?.mkdirs()
        synchronized(SavedSequences) { file.writeSequenceJson(node.toJson()) }
        libraryChanged()
        return stem
    }

    fun readTemplateLibraryEntry(kind: SequenceTemplateKind, name: String): String {
        val file = templateLibraryFile(kind, sequenceFileStem(name))
        check(file.isFile) { "Sequence template not found" }
        check(file.length() <= MAX_SEQUENCE_TEMPLATE_BYTES) { "Sequence template is too large" }
        return file.readText()
    }

    fun deleteTemplateLibraryEntry(kind: SequenceTemplateKind, name: String) {
        check(!running()) { "Sequence is running" }
        val file = templateLibraryFile(kind, sequenceFileStem(name))
        synchronized(SavedSequences) {
            check(file.isFile) { "Sequence template not found" }
            check(file.delete()) { "Could not delete sequence template" }
        }
        libraryChanged()
    }

    fun renameTemplateLibraryEntry(kind: SequenceTemplateKind, fromName: String, toName: String): String {
        check(!running()) { "Sequence is running" }
        val fromStem = sequenceFileStem(fromName)
        val toStem = sequenceFileStem(toName)
        require(toName.isNotBlank() && toStem.isNotBlank()) { "New template name is blank" }
        require(fromStem != toStem) { "Template name unchanged" }
        val source = templateLibraryFile(kind, fromStem)
        val target = templateLibraryFile(kind, toStem)
        synchronized(SavedSequences) {
            check(source.isFile) { "Sequence template not found" }
            require(!target.exists()) { "Sequence template already exists" }
            target.parentFile?.mkdirs()
            if (!source.renameTo(target)) {
                Files.move(source.toPath(), target.toPath())
            }
        }
        libraryChanged()
        return toStem
    }

    private fun templateLibraryFile(kind: SequenceTemplateKind, stem: String): File = when (kind) {
        SequenceTemplateKind.SEQUENCE -> File(templatesDir, "$stem.json")
        SequenceTemplateKind.SET -> File(File(templatesDir, "templates"), "$stem.template.json")
        SequenceTemplateKind.TARGET -> File(File(templatesDir, "targets"), "$stem.json")
    }

    @Synchronized
    fun start(settings: SequenceSettings = SequenceSettings(), confirmRestart: Boolean = false) {
        remote()?.let { remote ->
            val phase = remote.state.value.phase
            if (phase == SequencePhase.Running || phase == SequencePhase.Paused) return
            if (phase == SequencePhase.Interrupted && !confirmRestart) return
            remote.start(
                draft = _draft.value,
                mode = _mode.value,
                documentJson = if (_mode.value == SequenceEditorMode.Advanced) exportJson() else null,
                confirmRestart = confirmRestart
            )
            return
        }
        if (running() || (_state.value.phase == SequencePhase.Interrupted && !confirmRestart)) return
        val trackDispatch = _mode.value == SequenceEditorMode.Simple && _draft.value.effectiveTargets().size == 1
        _remainingDraft.value = null
        _unconfirmedExposure.value = false
        val root = currentDocument()
        runRoot = root
        runId = UUID.randomUUID().toString()
        latestTarget = null
        manifestRows = SequenceManifestRows()
        sessionDir = null
        recoveryCandidate = null
        recoveryCandidateScanned = true
        val wasLocked = _locked.value
        control.reset()
        publishFrames(emptyList())
        setLocalState(SequenceRunState(SequencePhase.Running))
        _autofocus.value = emptyList()
        guidingWanted = false
        pendingCenters.clear()
        runSettings = settings.copy(
            ditherPixels = if (_mode.value == SequenceEditorMode.Simple) {
                _draft.value.ditherPixels.coerceAtLeast(0.0)
            } else {
                settings.ditherPixels.coerceAtLeast(0.0)
            }
        )
        _locked.value = true
        scope.launch {
            try {
                sessionDir = withContext(Dispatchers.IO) {
                    Files.createDirectories(sessionsDir.toPath())
                    val prefix = sequenceFileStem(root.textField("Name") ?: "sequence")
                    Files.createTempDirectory(sessionsDir.toPath(), "$prefix-${System.currentTimeMillis()}-").toFile()
                }
                if (trackDispatch) exposureLedger = ExposureDispatchLedger(checkNotNull(sessionDir)).also { it.create() }
                writeSession(root, SequencePhase.Running)
                var result: SequenceRunState? = null
                runLifetime {
                    result = engine.runPrepared(root, runSettings).copy(framesDone = _frames.value.size)
                }
                val finished = checkNotNull(result) { "Sequence session ended before execution" }
                finishMeasurements(finished.phase == SequencePhase.Completed)
                writeSession(root, finished.phase, finished.message)
                setLocalState(finished)
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) { finishMeasurements(false) }
                // Leave the last committed checkpoint available for read-only recovery.
                setLocalState(_state.value.copy(phase = SequencePhase.Interrupted, framesDone = _frames.value.size))
                throw cancelled
            } catch (interrupted: SequenceRunInterrupted) {
                withContext(NonCancellable) { finishMeasurements(false) }
                val phase = if (control.isStopped) SequencePhase.Stopped else SequencePhase.Interrupted
                val interruptedState = _state.value.copy(phase = phase, framesDone = _frames.value.size, message = interrupted.message)
                try {
                    writeSession(root, phase, interrupted.message)
                } catch (storage: SequenceStorageFailure) {
                    interrupted.addSuppressed(storage)
                }
                if (phase == SequencePhase.Interrupted) {
                    val recovered = try {
                        withContext(Dispatchers.IO) { sessionDir?.let { readInterruptedManifest(File(it, "session.json")) } }
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        interrupted.addSuppressed(failure)
                        null
                    }
                    if (recovered != null) showInterruptedSession(recovered)
                    else setLocalState(interruptedState)
                } else setLocalState(interruptedState)
            } catch (failure: Exception) {
                withContext(NonCancellable) { finishMeasurements(false) }
                val failed = _state.value.copy(phase = SequencePhase.Failed, framesDone = _frames.value.size, message = failure.message)
                try {
                    writeSession(root, failed.phase, failed.message)
                } catch (storage: SequenceStorageFailure) {
                    failure.addSuppressed(storage)
                }
                setLocalState(failed)
            } finally {
                exposureLedger = null
                manifestRows = SequenceManifestRows()
                runRoot = null
                _locked.value = wasLocked
            }
        }
    }

    /** Restore the last interrupted run for inspection. Device actions require a new Start. */
    suspend fun restoreInterruptedSession(): Boolean {
        if (remote() != null) return false
        if (!canRestoreAutomatically()) return false
        val (directory, saved) = withContext(Dispatchers.IO) {
            val latest = latestSessionManifest() ?: return@withContext null
            val recovered = try {
                readInterruptedManifest(latest)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // A damaged manifest cannot authorize recovery. Keep the original
                // and its frames intact for explicit inspection or repair.
                null
            } ?: return@withContext null
            checkNotNull(latest.parentFile) to recovered
        } ?: return false
        // The directory is part of the restored state. An old scan must never redirect
        // new exposures or checkpoints if the user started a run while it was reading.
        return synchronized(this) {
            if (remote() != null || !canRestoreAutomatically()) return@synchronized false
            sessionDir = directory
            recoveryCandidate = directory
            recoveryCandidateScanned = true
            showInterruptedSession(saved)
            true
        }
    }

    private fun canRestoreAutomatically(): Boolean = _state.value.phase == SequencePhase.Idle &&
        _generation.value == 0 && _document.value == null && _draft.value === initialDraft

    private fun readInterruptedManifest(latest: File): InterruptedSession? {
        val json = JSONObject(latest.readText())
        if (json.optString("phase") !in setOf("Running", "Paused", "Interrupted")) return null
        val root = parseNinaSequence(json.getJSONObject("sequence").toString())
        val frames = recoverSessionFrames(checkNotNull(latest.parentFile), json.getJSONArray("frames"))
        val focus = json.getJSONArray("autofocus").objects().map {
            AutofocusRun(it.getLong("atMillis"), it.optDouble("temperatureC").takeIf(Double::isFinite),
                it.optionalString("filter"), it.getInt("position"), it.getDouble("hfr"),
                it.getJSONArray("curve").objects().map { p -> p.getInt("position") to p.getDouble("hfr") })
        }
        val remaining = ExposureDispatchLedger.recover(checkNotNull(latest.parentFile), root, frames, json.getJSONArray("frames").length())
        return InterruptedSession(root, frames, focus, remaining, json.optionalString("message"),
            json.optionalString("runId") ?: UUID.randomUUID().toString())
    }

    private fun showInterruptedSession(saved: InterruptedSession) {
        _document.value = saved.root
        _mode.value = SequenceEditorMode.Advanced
        runId = saved.runId
        publishFrames(saved.frames)
        _autofocus.value = saved.focus
        _remainingDraft.value = saved.remaining?.draft
        _unconfirmedExposure.value = saved.remaining?.unconfirmed == true
        _generation.value++
        setLocalState(SequenceRunState(SequencePhase.Interrupted, framesDone = saved.frames.count { it.available }, message = saved.message))
    }

    private data class InterruptedSession(
        val root: NinaNode, val frames: List<SessionFrame>, val focus: List<AutofocusRun>,
        val remaining: RemainingExposures?, val message: String?, val runId: String
    )

    /** Prepare a new imaging-only draft. This action never dispatches equipment commands. */
    fun prepareRemainingDraft(): Boolean {
        val remaining = _remainingDraft.value ?: return false
        if (_state.value.phase != SequencePhase.Interrupted) return false
        _draft.value = remaining
        _document.value = null
        _mode.value = SequenceEditorMode.Simple
        _remainingDraft.value = null
        _unconfirmedExposure.value = false
        history.clear()
        publishHistory()
        publishFrames(emptyList())
        _autofocus.value = emptyList()
        _generation.value++
        recoveryCandidate = null
        recoveryCandidateScanned = true
        setLocalState(SequenceRunState(SequencePhase.Idle))
        return true
    }

    fun stop() {
        remote()?.let { it.stop(); return }
        stopLocal()
    }

    fun stopLocal() {
        control.stop()
        quickScan.stop()
        qualityQueue?.stop()
    }
    fun skip() {
        remote()?.let { it.skip(); return }
        control.requestSkip()
    }
    fun skipToEnd() {
        remote()?.let { it.skipToEnd(); return }
        control.requestSkipToEnd()
    }
    fun skipLocal() = control.requestSkip()
    fun skipToEndLocal() = control.requestSkipToEnd()
    fun requiresSkip(): Boolean = remote()?.requiresSkip?.value ?: control.requiresSkip

    fun running(): Boolean {
        val phase = remote()?.state?.value?.phase ?: _state.value.phase
        return phase == SequencePhase.Running || phase == SequencePhase.Paused
    }

    /**
     * Directory containing frames and manifests that still belong to the
     * running or resumable sequence. Completed sessions remain ordinary media.
     */
    fun activeSessionDirectory(): File? {
        val phase = _state.value.phase
        if (phase == SequencePhase.Running ||
            phase == SequencePhase.Paused ||
            phase == SequencePhase.Interrupted
        ) return sessionDir
        if (phase != SequencePhase.Idle) return null
        if (!recoveryCandidateScanned) {
            synchronized(recoveryScanLock) {
                if (!recoveryCandidateScanned) {
                    recoveryCandidate = runCatching {
                        recoverableSequenceDirectory(sessionsDir)
                    }.getOrNull()
                    recoveryCandidateScanned = true
                }
            }
        }
        return recoveryCandidate
    }

    private fun latestSessionManifest() = latestSequenceManifest(sessionsDir)

    internal fun runRequiresEquipment(): Boolean {
        fun requiresEquipment(node: NinaNode): Boolean {
            if (sequenceNodeDisabled(node) || node.triggerRunnerDisabled()) return false
            val spec = SequenceCatalog.specByClass(node.className) ?: return false
            if (spec.level != SupportLevel.Execute) return false
            if (spec.device != null) return true
            for (field in listOf("Items", "Conditions", "Triggers")) {
                if (node.collectionNodes(field).any(::requiresEquipment)) return true
            }
            return node.triggerRunnerNodes().any(::requiresEquipment)
        }
        return runRoot?.let(::requiresEquipment) ?: false
    }

    fun observingTarget(): Pair<Double, Double> =
        validatedDsoCoordinates(targetContainer(null)) ?: (_draft.value.raHours to _draft.value.decDegrees)

    fun plannedFrameCount(): Int? {
        remote()?.plannedFrames?.value?.let { return it }
        runRoot?.let { return it.plannedFrames() }
        return when (_mode.value) {
            SequenceEditorMode.Simple -> _draft.value.plannedFrames()
            SequenceEditorMode.Advanced -> _document.value?.plannedFrames()
        }
    }

    fun pause() {
        remote()?.let { it.pause(); return }
        control.pause()
        publishPause()
    }

    internal fun pauseForMountStop() {
        control.pauseForMountStop()
        publishPause()
    }

    private fun publishPause() {
        if (_state.value.phase == SequencePhase.Running) {
            setLocalState(_state.value.copy(phase = SequencePhase.Paused))
        }
    }

    fun resume() {
        remote()?.let { it.resume(); return }
        control.resume()
        if (control.isPaused) return
        if (_state.value.phase == SequencePhase.Paused) {
            setLocalState(_state.value.copy(phase = SequencePhase.Running, message = null))
        }
    }

    override suspend fun execute(instruction: NinaNode, className: String) {
        // These instructions share the optical path and must not change it during a frame.
        if (className !in opticalInstructions) {
            awaitDispatch(instruction)
            executeHardware(instruction, className)
            return
        }
        withOpticalPath(instruction) { executeHardware(instruction, className) }
    }

    private suspend fun <T> withOpticalPath(instruction: NinaNode, operation: suspend () -> T): T {
        while (true) {
            control.checkpoint()
            opticalPathMutex.withLock {
                currentCoroutineContext().ensureActive()
                if (control.beginOpticalInstruction(instruction)) {
                    try {
                        return operation()
                    } finally {
                        control.endOpticalInstruction()
                    }
                }
            }
        }
    }

    private suspend fun awaitDispatch(instruction: NinaNode) {
        do {
            control.checkpoint()
        } while (!control.canDispatch(instruction))
        currentCoroutineContext().ensureActive()
    }

    private suspend fun executeHardware(instruction: NinaNode, className: String) {
        val policy = instruction.centerPolicy() ?: throw DeviceUnavailable("sequence_center_invalid")
        val trigger = currentCoroutineContext()[SequenceTriggerTarget]
        val dso = if (trigger != null) trigger.dso else targetContainer(instruction)
        val target = instructionCoordinates(instruction, dso)
        when (className) {
            "TakeExposure" -> {
                // Only a known, different target can proceed without a new successful center.
                if (pendingCenters.isNotEmpty() && (dso == null || null in pendingCenters || dso in pendingCenters)) {
                    throw DeviceUnavailable("sequence_center_failed")
                }
                val bin = (instruction.fields["Binning"] as? NinaValue.Obj)?.node
                val x = bin?.intField("X") ?: 1
                if (x < 1 || (bin?.intField("Y") ?: x) != x) throw DeviceUnavailable("Square binning required")
                val session = sessionDir
                val dir = session ?: sessionsDir
                if (guidingWanted && !hardware.guidingLocked()) throw GuideLost()
                hardware.awaitExposureReady()
                awaitDispatch(instruction)
                if (guidingWanted && !hardware.guidingLocked()) throw GuideLost()
                exposureLedger?.let { ledger ->
                    ledger.record(checkNotNull(instruction.id))
                    awaitDispatch(instruction)
                    if (guidingWanted && !hardware.guidingLocked()) throw GuideLost()
                }
                val type = instruction.textField("ImageType")?.ifBlank { null }?.uppercase() ?: "LIGHT"
                val commit = SavedSequenceExposure(if (session != null) quickScan else null)
                try {
                    withContext(commit) {
                        commit.saved = hardware.takeExposure(
                            seconds = expressionNumber(instruction, "ExposureTime") ?: 1.0,
                            gain = (expressionNumber(instruction, "Gain") ?: -1.0).toInt(),
                            offset = (expressionNumber(instruction, "Offset") ?: -1.0).toInt(),
                            destDir = dir, binning = x, imageType = type
                        )
                    }
                } catch (failure: Exception) {
                    // The dispatcher can fail to restore preview after successfully saving.
                    // Once committed, a retry would expose a second, unrelated frame.
                    if (commit.saved == null) {
                        commit.quick?.cancel()
                        throw failure
                    }
                    throwNonRetryable(failure)
                } finally {
                    commit.saved?.let { frame ->
                        // Standalone device commands have no session to index or persist. Release
                        // the optical path synchronously so a queued pause/skip targets the next command.
                        if (session == null) {
                            publishFrames(_frames.value + frame.copy(instructionId = instruction.id))
                            return@let
                        }
                        withContext(NonCancellable + Dispatchers.IO) {
                            try {
                                val row = frame.indexed(dir, instruction.id, dso?.let(::dsoTargetName),
                                    type, x, _autofocus.value.size, targetId = dso?.id, runId = runId,
                                    savedRevision = commit.savedRevision)
                                manifestMutex.withLock {
                                    latestTarget = dso
                                    // Let the scan overlap the mandatory checkpoint. Its result cannot
                                    // publish until we release this lock. A full queue needs no second
                                    // lock, frame-list copy or manifest write.
                                    val admitted = if (row.measurement == "pending" && runRoot != null &&
                                        !control.isStopped && !offerMeasurement(dir, row, commit)
                                    ) row.copy(measurement = "timeout") else row
                                    publishFrames(_frames.value + admitted)
                                    runRoot?.let { checkpoint(it, SequencePhase.Running) }
                                }
                            } catch (failure: Exception) {
                                throwNonRetryable(failure)
                            }
                        }
                    }
                }
            }
            "SwitchFilter" -> {
                val oldFilter = (instruction.fields["Filter"] as? NinaValue.Obj)?.node
                val name = instruction.textField("ComboBoxText")?.takeIf(String::isNotBlank) ?: oldFilter?.textField("_name")
                // A custom HFR runner may switch to a focus filter and then restore the
                // original. Only its own successful switch advances the expected slot.
                val slot = oldFilter?.intField("_position")
                val decision = trigger?.hfrDecision
                if (decision == null) {
                    hardware.switchFilter(name.orEmpty(), slot)
                } else {
                    val train = hardware.opticalTrainSignature() ?: throw SequenceInstructionSkipped()
                    val restore = decision.restoresFilter(name.orEmpty(), slot, world.hfrFilterKey())
                    verifyHfrDecision(trigger, afterFocus = true, restore = restore)
                    // A duplicated filter name must not return us to a different slot.
                    val exact = decision.originalSlot.takeIf { restore }
                    hardware.switchFilter(if (exact == null) name.orEmpty() else "", exact ?: slot)
                    if (train != hardware.opticalTrainSignature()) throw DeviceUnavailable("filter wheel")
                    decision.switchedFilter(world.hfrFilterKey() ?: throw DeviceUnavailable("filter wheel"), train)
                }
            }
            "CoolCamera" -> hardware.cool(
                targetC = expressionNumber(instruction, "Temperature") ?: 0.0,
                durationMinutes = expressionNumber(instruction, "Duration") ?: 0.0
            )
            "WarmCamera" -> hardware.warm(
                durationMinutes = expressionNumber(instruction, "Duration") ?: 0.0
            )
            "SlewScopeToRaDec" -> {
                val coordinates = target ?: throw DeviceUnavailable("target coordinates")
                hardware.slew(coordinates.first, coordinates.second)
            }
            "SlewScopeToAltAz" -> {
                val lat = world.observerLatitudeDeg() ?: throw DeviceUnavailable("site")
                val lon = world.observerLongitudeDeg() ?: throw DeviceUnavailable("site")
                val alt = expressionNumber(instruction, "Alt") ?: instruction.doubleField("Alt") ?: 45.0
                val az = expressionNumber(instruction, "Az") ?: instruction.doubleField("Az") ?: 0.0
                val equatorial = SequenceEphemeris.altAzToEquatorialHours(
                    alt,
                    az,
                    com.indigo.mobileobservatory.astro.ObserverSite(lat, lon),
                    java.time.Instant.ofEpochMilli(world.nowMillis())
                )
                hardware.slew(equatorial.first, equatorial.second)
            }
            "Center", "CenterAndRotate" -> {
                if (SequenceCenterPolicy.FIELD in instruction.fields) pendingCenters.add(dso)
                val coordinates = target ?: throw DeviceUnavailable("target coordinates")
                if (policy == SequenceCenterPolicy.LEGACY) {
                    hardware.center(coordinates.first, coordinates.second)
                } else {
                    // Remember the running guide even during a pulse without a fresh lock. A failed restore followed by a
                    // retry with guiding now off must not release an unguided exposure.
                    if (policy.auxiliary && hardware.guidingActive()) guidingWanted = true
                    hardware.center(coordinates.first, coordinates.second, policy)
                    if (policy.auxiliary && hardware.guidingActive()) guidingWanted = true
                }
                pendingCenters.remove(dso)
                pendingCenters.remove(null) // A successful center also resolves an unscoped setup failure.
                if (className == "CenterAndRotate") {
                    awaitDispatch(instruction)
                    rotateIfAvailable(instructionPositionAngle(instruction, dso))
                }
            }
            "SolveAndSync" -> {
                val solved = hardware.plateSolve()
                hardware.syncMount(solved.first, solved.second)
            }
            "SolveAndRotate" -> {
                hardware.plateSolve()
                rotateIfAvailable(instructionPositionAngle(instruction, dso))
            }
            "MoveRotatorMechanical" -> rotateIfAvailable(
                expressionNumber(instruction, "MechanicalAngle") ?: 0.0
            )
            "StartGuiding" -> {
                val forceCalibration = (instruction.fields["ForceCalibration"] as? NinaValue.Bool)?.value == true
                // A skipped or failed start is not permission to expose without a guide lock.
                guidingWanted = true
                if (forceCalibration || !hardware.guidingLocked()) hardware.guide(true, forceCalibration)
            }
            "StopGuiding" -> {
                hardware.guide(false)
                guidingWanted = false
            }
            "Dither" -> hardware.dither(runSettings.ditherPixels)
            "SetTracking" -> hardware.tracking(instruction.intField("TrackingMode") ?: 0)
            "FindHome" -> hardware.goHome()
            "OpenCover" -> hardware.cover(true)
            "CloseCover" -> hardware.cover(false)
            "DewHeater" -> hardware.dewHeater((instruction.fields["OnOff"] as? NinaValue.Bool)?.value == true)
            "SetUSBLimit" -> hardware.usbLimit(instruction.intField("USBLimit") ?: 0)
            "ToggleLight" -> hardware.flatLight((instruction.fields["OnOff"] as? NinaValue.Bool)?.value == true)
            "SetBrightness" -> hardware.flatBrightness(
                (expressionNumber(instruction, "Brightness") ?: 0.0).toInt()
            )
            "MoveFocuserAbsolute", "MoveFocuserRelative" -> {
                if (trigger?.hfrDecision != null) verifyHfrDecision(trigger, afterFocus = true)
                val destination = if (className == "MoveFocuserAbsolute") {
                    (expressionNumber(instruction, "Position") ?: 0.0).toInt()
                } else hardware.focuserPosition() + (expressionNumber(instruction, "RelativePosition") ?: 0.0).toInt()
                hardware.moveFocuser(destination)
            }
            "RunAutofocus" -> {
                // A parallel branch may have focused, changed filters or replaced the optical
                // path while the runner waited. Recheck under the lock, without polling quality again.
                if (trigger?.hfrDecision != null) verifyHfrDecision(trigger)
                val run = hardware.autofocus(File(sessionDir ?: sessionsDir, "autofocus"))
                manifestMutex.withLock {
                    _autofocus.value = _autofocus.value + run
                    trigger?.hfrDecision?.committedFocus(_autofocus.value.size)
                    runRoot?.let { checkpoint(it, SequencePhase.Running) }
                }
            }
            "WaitForTime" -> {
                val deadline = nextClockTimeMillis(
                    instruction,
                    world.nowMillis(),
                    world.observerLatitudeDeg(),
                    world.observerLongitudeDeg(),
                    target?.first
                ) ?: throw DeviceUnavailable("time provider")
                hardware.waitUntil(deadline)
            }
            "WaitForTimeSpan" -> {
                val seconds = (expressionNumber(instruction, "Time") ?: 60.0).coerceAtLeast(0.0)
                kotlinx.coroutines.delay((seconds * 1000.0).toLong())
            }
            "WaitForAltitude" -> waitForAltitude(altitudeOffset(instruction), target)
            "WaitUntilAboveHorizon" -> waitUntilAboveHorizon(instruction, target)
            "WaitForSunAltitude" -> waitUntilCompared(
                { world.sunAltitudeDeg() },
                altitudeOffset(instruction),
                altitudeComparator(instruction),
                "sun"
            )
            "WaitForMoonAltitude" -> waitUntilCompared(
                { world.moonAltitudeDeg() },
                altitudeOffset(instruction),
                altitudeComparator(instruction),
                "moon"
            )
            "Annotation" -> Unit
            else -> throw IllegalStateException(className)
        }
    }

    fun addTarget(
        name: String,
        raHours: Double,
        decDeg: Double,
        positionAngleDeg: Double = 0.0,
        destination: SequenceEditorMode = _mode.value
    ) {
        if (running()) return
        if (destination == SequenceEditorMode.Simple) {
            val current = _draft.value
            val hasPrimary = !((current.title.isBlank() || current.title == "Target") &&
                current.raHours == 0.0 && current.decDegrees == 0.0)
            val updated = if (current.targets.isEmpty() && !hasPrimary) {
                current.copy(
                    title = name,
                    raHours = raHours,
                    decDegrees = decDeg,
                    positionAngleDeg = positionAngleDeg,
                    targets = emptyList()
                )
            } else {
                val base = if (current.targets.isNotEmpty()) {
                    current.targets
                } else {
                    listOf(
                        SimpleSequenceTarget(
                            name = current.title.ifBlank { "Target 1" },
                            raHours = current.raHours,
                            decDegrees = current.decDegrees,
                            positionAngleDeg = current.positionAngleDeg
                        )
                    )
                }
                current.copy(
                    targets = base + SimpleSequenceTarget(
                        name = name,
                        raHours = raHours,
                        decDegrees = decDeg,
                        positionAngleDeg = positionAngleDeg
                    )
                )
            }
            updateDraft(updated)
            setMode(SequenceEditorMode.Simple)
            return
        }
        editSequence { root ->
            val area = root.childItems().firstOrNull { it.className == "TargetAreaContainer" }
                ?: return@editSequence false
            appendChild(area, deepSkyNode(name, raHours, decDeg, positionAngleDeg))
            true
        }
    }

    fun addMosaic(
        plan: SequenceMosaicPlan,
        destination: SequenceEditorMode = _mode.value
    ) {
        val panelTargets = plan.panels.map { panel ->
            SimpleSequenceTarget(
                name = "${plan.name} · P${panel.number}",
                raHours = panel.raHours,
                decDegrees = panel.decDeg,
                positionAngleDeg = plan.positionAngleDeg,
                enabled = panel.enabled,
                panelNumber = panel.number,
                panelRow = panel.row,
                panelColumn = panel.column,
                mosaicRows = plan.rows,
                mosaicColumns = plan.columns,
                overlapPercent = plan.overlapPercent,
                mosaicPlanName = plan.name,
                mosaicTraversal = plan.traversal,
                mosaicStartCorner = plan.startCorner,
                mosaicCenterRaHours = plan.centerRaHours,
                mosaicCenterDecDeg = plan.centerDecDeg
            )
        }
        val mosaicDraft = _draft.value.copy(
            title = plan.name,
            raHours = plan.centerRaHours,
            decDegrees = plan.centerDecDeg,
            positionAngleDeg = plan.positionAngleDeg,
            slewBefore = true,
            centerBefore = true,
            // The sky map reports a connected rotator, not a request to replace an
            // auxiliary path with a primary-only CenterAndRotate instruction.
            rotateBefore = plan.rotateWithRotator && !_draft.value.centerPolicy.auxiliary,
            targets = panelTargets
        )
        if (running()) return
        if (destination == SequenceEditorMode.Simple) {
            val previous = _draft.value.targets.filter { it.mosaicPlanName == plan.name }
            val updated = mosaicDraft.copy(targets = panelTargets.map { panel ->
                val old = previous.singleOrNull { candidate ->
                    if (candidate.panelRow != null && candidate.panelColumn != null) {
                        candidate.panelRow == panel.panelRow && candidate.panelColumn == panel.panelColumn
                    } else candidate.raHours == panel.raHours && candidate.decDegrees == panel.decDegrees
                } ?: return@map panel
                panel.copy(rows = old.rows, enabled = panel.enabled && old.enabled,
                    loopExposures = old.loopExposures, loopCount = old.loopCount)
            })
            updateDraft(updated)
            setMode(SequenceEditorMode.Simple)
            return
        }
        editSequence { root ->
            val area = root.childItems().firstOrNull { it.className == "TargetAreaContainer" }
                ?: return@editSequence false
            val areaId = area.id ?: return@editSequence false
            val items = area.fields["Items"] as? NinaValue.Collection ?: return@editSequence false
            if (panelTargets.isEmpty()) return@editSequence false
            val previous = area.childItems().filter {
                it.className == "DeepSkyObjectContainer" && it.textField("MosaicPlanName") == plan.name
            }.toSet()
            val targets = rebuildMosaicTargets(mosaicDraft, previous, areaId).iterator()
            // Preserve the positions of unrelated instructions between existing panels.
            val last = items.values.indexOfLast { it is NinaValue.Obj && it.node in previous }
            val values = buildList {
                items.values.forEachIndexed { index, entry ->
                    if (entry is NinaValue.Obj && entry.node in previous) {
                        if (targets.hasNext()) add(NinaValue.Obj(targets.next()))
                    } else add(entry)
                    if (index == last) while (targets.hasNext()) add(NinaValue.Obj(targets.next()))
                }
                while (targets.hasNext()) add(NinaValue.Obj(targets.next()))
            }
            area.fields["Items"] = items.copy(values = values)
            true
        }
    }

    private fun rebuildMosaicTargets(
        draft: SimpleSequenceDraft, previous: Set<NinaNode>, areaId: String
    ): List<NinaNode> {
        fun cell(node: NinaNode): Pair<Int, Int>? {
            val row = node.intField("MosaicRow") ?: return null
            val column = node.intField("MosaicColumn") ?: return null
            return row to column
        }
        // The planner renumbers panels on every traversal change. For old files without
        // grid metadata only an unambiguous match of the original coordinates is safe.
        val byCell = previous.groupBy(::cell)
        val legacy = byCell[null].orEmpty().groupBy { dsoRaHours(it) to dsoDecDegrees(it) }
        val used = mutableSetOf<NinaNode>()
        val needsReview = previous.any { it.usesCenterPolicy() } || legacy.isNotEmpty()
        val source = when {
            previous.isEmpty() -> draft
            else -> draft.copy(centerPolicy = SequenceCenterPolicy.LEGACY, rotateBefore = !needsReview && draft.rotateBefore)
        }
        val generated = source.toNinaSequence().childItems()
            .first { it.className == "TargetAreaContainer" }.childItems()
        val result = generated.map { fresh ->
            val matches = byCell[cell(fresh)] ?: legacy[dsoRaHours(fresh) to dsoDecDegrees(fresh)]
            val old = matches?.singleOrNull()?.takeIf { it !in used }
            if (old != null && updateMosaicGeometry(old, fresh)) {
                used += old
                old
            } else {
                // Keep the generated main-camera setup intact. Selecting an auxiliary
                // path later suppresses just the generated slew/stop, not user steps.
                if (needsReview || matches != null) {
                    fresh.childItems().single { it.className == "Center" || it.className == "CenterAndRotate" }
                        .fields[SequenceCenterPolicy.FIELD] = NinaValue.Null
                }
                copySequenceChild(fresh, areaId)
            }
        }
        // Never discard custom instructions from an ambiguous old plan. Retain them as
        // disabled, independent targets, outside the editable mosaic and panel toggles.
        val unresolved = previous.filter { old ->
            old !in used && (cell(old) == null || generated.any { cell(it) == cell(old) })
        }
        unresolved.forEach { old ->
            old.fields.remove("MosaicPlanName")
            old.fields.remove("MosaicPanelNumber")
            old.fields["Status"] = NinaValue.Num(SEQUENCE_STATUS_DISABLED.toDouble(), true)
        }
        return result + unresolved
    }

    private fun updateMosaicGeometry(panel: NinaNode, fresh: NinaNode): Boolean {
        val oldTarget = (panel.fields["Target"] as? NinaValue.Obj)?.node ?: return false
        val oldCoordinates = (oldTarget.fields["InputCoordinates"] as? NinaValue.Obj)?.node ?: return false
        val target = (fresh.fields.getValue("Target") as NinaValue.Obj).node
        val coordinates = (target.fields.getValue("InputCoordinates") as NinaValue.Obj).node
        val previousAngle = dsoPositionAngle(panel)
        val steps = panel.childItems()
        val generatedSlew = fresh.childItems().firstOrNull { it.className == "SlewScopeToRaDec" }
        for (step in steps) {
            if (step.className == "CenterAndRotate" && step.doubleField("PositionAngle") == previousAngle) {
                step.fields["PositionAngle"] = target.fields.getValue("PositionAngle")
            }
            if (step.className == "SlewScopeToRaDec" && generatedSlew != null &&
                (MOSAIC_PREPARATION in step.fields ||
                    (step.doubleField("RAHours") == dsoRaHours(panel) && step.doubleField("DecDegrees") == dsoDecDegrees(panel)))) {
                for (field in listOf("RAHours", "RAMinutes", "DecDegrees")) {
                    step.fields[field] = generatedSlew.fields.getValue(field)
                }
            }
        }
        oldTarget.fields["PositionAngle"] = target.fields.getValue("PositionAngle")
        oldTarget.fields["TargetName"] = target.fields.getValue("TargetName")
        oldCoordinates.fields.putAll(coordinates.fields)
        panel.fields["Name"] = fresh.fields.getValue("Name")
        fresh.fields.filterKeys { it.startsWith("Mosaic") }.forEach { (key, value) -> panel.fields[key] = value }
        if (sequenceNodeDisabled(fresh)) panel.fields["Status"] = fresh.fields.getValue("Status")
        return true
    }

    fun mosaicPlan(): SequenceMosaicPlan? {
        if (_mode.value == SequenceEditorMode.Simple) {
            val draft = _draft.value
            val panels = draft.targets.filter { it.panelNumber != null }
            val first = panels.firstOrNull() ?: return null
            return SequenceMosaicPlan(
                name = first.mosaicPlanName ?: draft.title,
                centerRaHours = first.mosaicCenterRaHours ?: draft.raHours,
                centerDecDeg = first.mosaicCenterDecDeg ?: draft.decDegrees,
                positionAngleDeg = first.positionAngleDeg,
                rows = first.mosaicRows ?: 1,
                columns = first.mosaicColumns ?: panels.size,
                overlapPercent = first.overlapPercent ?: 0,
                traversal = first.mosaicTraversal ?: "SNAKE",
                startCorner = first.mosaicStartCorner ?: "TOP_LEFT",
                panels = panels.map { panel ->
                    SequenceMosaicPanel(
                        number = panel.panelNumber ?: 1,
                        row = panel.panelRow ?: 1,
                        column = panel.panelColumn ?: 1,
                        raHours = panel.raHours,
                        decDeg = panel.decDegrees,
                        enabled = panel.enabled
                    )
                },
                rotateWithRotator = draft.rotateBefore
            )
        }
        val allTargets = _document.value
            ?.childItems()
            ?.firstOrNull { it.className == "TargetAreaContainer" }
            ?.childItems()
            ?.filter { it.textField("MosaicPlanName") != null }
            .orEmpty()
        val first = allTargets.firstOrNull() ?: return null
        val targets = allTargets.filter { it.textField("MosaicPlanName") == first.textField("MosaicPlanName") }
        return SequenceMosaicPlan(
            name = first.textField("MosaicPlanName") ?: dsoTargetName(first).orEmpty(),
            centerRaHours = first.doubleField("MosaicCenterRaHours") ?: dsoRaHours(first) ?: 0.0,
            centerDecDeg = first.doubleField("MosaicCenterDecDeg") ?: dsoDecDegrees(first) ?: 0.0,
            positionAngleDeg = dsoPositionAngle(first) ?: 0.0,
            rows = first.intField("MosaicRows") ?: 1,
            columns = first.intField("MosaicColumns") ?: targets.size,
            overlapPercent = first.intField("MosaicOverlapPercent") ?: 0,
            traversal = first.textField("MosaicTraversal") ?: "SNAKE",
            startCorner = first.textField("MosaicStartCorner") ?: "TOP_LEFT",
            panels = targets.map { target ->
                SequenceMosaicPanel(
                    number = target.intField("MosaicPanelNumber") ?: 1,
                    row = target.intField("MosaicRow") ?: 1,
                    column = target.intField("MosaicColumn") ?: 1,
                    raHours = dsoRaHours(target) ?: 0.0,
                    decDeg = dsoDecDegrees(target) ?: 0.0,
                    enabled = !sequenceNodeDisabled(target)
                )
            },
            rotateWithRotator = targets.any { target ->
                target.childItems().any { it.className == "CenterAndRotate" }
            }
        )
    }

    fun applySkyTarget(id: String, sky: SequenceSkyTarget) {
        editSequence {
            applyDsoSkyTarget(it, id, sky.name, sky.raHours, sky.decDeg, sky.positionAngleDeg)
        }
    }

    fun addSmartExposure(filterName: String, seconds: Double, count: Int, ditherEvery: Int) {
        if (running()) return
        val root = editableDocument()
        val target = root.childItems().getOrNull(1)?.childItems()?.lastOrNull {
            it.className == "DeepSkyObjectContainer"
        } ?: return
        val loop = sequentialLoop(filterName.ifBlank { "Smart" }, count, listOf(
            filterName.takeIf { it.isNotBlank() }?.let { switchNode(it) },
            exposureNode(seconds)
        ).filterNotNull())
        val trigger = triggerNode("Guider.DitherAfterExposures", linkedMapOf<String, NinaValue>().also { fields ->
            putExpression(fields, "AfterExposures", ditherEvery.toDouble())
        })
        trigger.fields["Parent"] = NinaValue.Ref(checkNotNull(loop.id))
        loop.fields["Triggers"] = singleCollection(
            loop.fields["Triggers"],
            "NINA.Sequencer.Trigger.ISequenceTrigger, NINA.Sequencer",
            trigger
        )
        appendChild(target, loop)
        publishEditedDocument(root)
    }

    fun addTrigger(className: String) {
        if (running()) return
        val root = editableDocument()
        val target = root.childItems().getOrNull(1)?.childItems()?.lastOrNull {
            it.className == "DeepSkyObjectContainer"
        } ?: root
        val trigger = triggerNode(className, LinkedHashMap<String, NinaValue>().also { fields ->
            if (className.substringAfterLast('.') == HFR_TRIGGER) {
                putExpression(fields, "Amount", 5.0)
                putExpression(fields, "SampleSize", 10.0)
                fields["TrendPerFilter"] = NinaValue.Bool(true)
            } else {
                putExpression(fields, "AfterExposures", 3.0)
                putExpression(fields, "Amount", 30.0)
            }
        })
        trigger.fields["Parent"] = NinaValue.Ref(target.id ?: return)
        val existing = target.fields["Triggers"] as? NinaValue.Collection
        target.fields["Triggers"] = NinaValue.Collection(
            type = existing?.type.orEmpty(),
            id = existing?.id,
            values = (existing?.values ?: emptyList()) + NinaValue.Obj(trigger)
        )
        publishEditedDocument(root)
    }

    override suspend fun measurePointing(trigger: NinaNode): Pair<Double, Double>? = try {
        withOpticalPath(trigger) { hardware.plateSolve() }
    } catch (unavailable: DeviceUnavailable) {
        throw unavailable
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun rotateIfAvailable(angleDeg: Double) {
        if (!hardware.isRotatorConnected()) return
        try {
            hardware.rotateTo(angleDeg)
        } catch (error: DeviceUnavailable) {
            if (hardware.isRotatorConnected()) throw error
        }
    }

    private fun instructionPositionAngle(instruction: NinaNode, dso: NinaNode?): Double {
        val inherited = (instruction.fields["Inherited"] as? NinaValue.Bool)?.value == true
        if (!inherited) {
            expressionNumber(instruction, "PositionAngle")?.let { return it }
            instruction.doubleField("PositionAngle")?.let { return it }
        }
        return dsoPositionAngle(dso ?: instruction) ?: expressionNumber(instruction, "PositionAngle") ?: 0.0
    }

    private suspend fun waitUntilCompared(
        sample: () -> Double?,
        offset: Double,
        comparator: Int,
        missing: String
    ) {
        val deadline = world.nowMillis() + 18 * 60 * 60_000L
        while (world.nowMillis() < deadline) {
            val value = sample() ?: throw DeviceUnavailable(missing)
            if (compareOrdered(value, offset, comparator)) return
            kotlinx.coroutines.delay(1_000)
        }
        throw IllegalStateException(missing)
    }

    private suspend fun waitForAltitude(offset: Double, target: Pair<Double, Double>?) {
        val deadline = world.nowMillis() + 12 * 60 * 60_000L
        while (world.nowMillis() < deadline) {
            currentCoroutineContext().ensureActive()
            val altitude = world.altitudeDeg(target)
            if (altitude == null) throw DeviceUnavailable("target altitude")
            if (altitude >= offset) return
            kotlinx.coroutines.delay(1_000)
        }
        throw IllegalStateException("altitude")
    }

    private suspend fun waitUntilAboveHorizon(instruction: NinaNode, target: Pair<Double, Double>?) {
        val condition = NinaNode(
            id = instruction.id,
            type = "NINA.Sequencer.Conditions.AboveHorizonCondition",
            fields = instruction.fields
        )
        val deadline = world.nowMillis() + 12 * 60 * 60_000L
        while (world.nowMillis() < deadline) {
            currentCoroutineContext().ensureActive()
            val altitude = world.altitudeDeg(target)
            val azimuth = world.resolveAzimuthDeg(target)
            val horizon = azimuth?.let { world.horizonAltitudeDeg(it) } ?: 0.0
            val decision = SequenceRustPolicy.limitAllows(
                condition = condition,
                signals = SequenceSignals(
                    nowMillis = world.nowMillis(),
                    altitudeDeg = altitude,
                    azimuthDeg = azimuth,
                    horizonAltitudeDeg = horizon
                ),
                startedAtMillis = 0L
            )
            if (decision.unavailable != null) throw DeviceUnavailable("target altitude")
            if (decision.allows) return
            kotlinx.coroutines.delay(1_000)
        }
        throw IllegalStateException("horizon")
    }

    // A failed edit must not switch modes or displace the previous run's history.
    private fun editableDocument(): NinaNode = _document.value ?: emptyAdvancedSequence(_draft.value.title)

    internal fun currentDocument(): NinaNode = when (_mode.value) {
        SequenceEditorMode.Simple -> _draft.value.toNinaSequence()
        SequenceEditorMode.Advanced -> _document.value ?: _draft.value.toNinaSequence()
    }

    private fun instructionCoordinates(node: NinaNode, dso: NinaNode?): Pair<Double, Double>? {
        val inherited = (node.fields["Inherited"] as? NinaValue.Bool)?.value == true
        val data = (node.fields["Data"] as? NinaValue.Obj)?.node
        val coordinates = (node.fields["Coordinates"] as? NinaValue.Obj)?.node
            ?: (data?.fields?.get("Coordinates") as? NinaValue.Obj)?.node
        val target = when {
            inherited -> validatedDsoCoordinates(dso)
            coordinates != null -> coordinateRaHours(coordinates)?.let { ra -> coordinateDecDegrees(coordinates)?.let { ra to it } }
            node.fields.containsKey("RAHours") || node.fields.containsKey("DecDegrees") ->
                node.doubleField("RAHours")?.let { ra -> node.doubleField("DecDegrees")?.let { ra to it } }
            else -> validatedDsoCoordinates(dso)
        }
        return target?.takeIf { (ra, dec) -> ra in 0.0..24.0 && dec in -90.0..90.0 }
    }

    private fun targetContainer(instruction: NinaNode?): NinaNode? {
        if (instruction != null && runRoot != null) engine.targetContainer(instruction)?.let { return it }
        val root = runRoot ?: _document.value ?: return null
        val targets = root.childItems().firstOrNull { it.className == "TargetAreaContainer" }
            ?.childItems()?.filter { it.className == "DeepSkyObjectContainer" && !sequenceNodeDisabled(it) }.orEmpty()
        val id = instruction?.id ?: if (instruction == null) _state.value.currentNodeId else null
        return id?.let { targets.firstOrNull { target -> findSequenceNode(target, it) != null } }
            ?: targets.singleOrNull()
    }

    override fun committedFocusSegment(): Int = _autofocus.value.size

    private fun verifyHfrDecision(trigger: SequenceTriggerTarget, afterFocus: Boolean = false, restore: Boolean = false) {
        val decision = checkNotNull(trigger.hfrDecision)
        val segment = if (afterFocus) decision.committedSegment ?: decision.frame.focusSegment
            else decision.frame.focusSegment
        val samePath = if (restore) decision.matchesTrain(hardware.opticalTrainSignature())
            else decision.precedingFrameId == _frames.value.lastOrNull()?.frameId &&
                decision.dispatchSignature != null && decision.dispatchSignature == hardware.opticalSignature()
        if (!samePath || segment != _autofocus.value.size || trigger.dso !== latestTarget ||
            decision.filterName != world.hfrFilterKey()
        ) throw SequenceInstructionSkipped()
    }

    override suspend fun hfrFrameBeforeLight(next: NinaNode, target: NinaNode?): SessionFrame? {
        val last = _frames.value.lastOrNull() ?: return null
        if (last.imageType != "LIGHT" || latestTarget !== target || last.acquisition?.bin == null ||
            last.focusSegment != _autofocus.value.size || last.opticalSignature == null ||
            last.opticalSignature != hardware.opticalSignature()) return null
        val expired = last.measurement == "pending" && withTimeoutOrNull(70L) {
            _frames.first { rows ->
                val latest = rows.lastOrNull()
                latest?.frameId != last.frameId || latest.measurement != "pending"
            }
        } == null
        // Read an immutable snapshot. Waiting on a checkpoint's disk I/O here would
        // extend the decision window and let a late measurement command the focuser.
        val row = _frames.value.lastOrNull() ?: return null
        if (row.frameId != last.frameId || row.decisionMissed || latestTarget !== target ||
            row.focusSegment != _autofocus.value.size || row.opticalSignature != hardware.opticalSignature()) return null
        if (!expired && row.measurement != "pending" && row.measurement != "timeout") return row
        val owner = runId
        // Queue before returning so subsequent checkpoints see the miss. If a measurement
        // won the mutex first, retain its statistics while marking it history-only.
        if (manifestMutex.tryLock()) {
            try {
                markMissedDecision(owner, row.frameId)
            } finally {
                manifestMutex.unlock()
            }
        } else {
            scope.launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                manifestMutex.withLock { markMissedDecision(owner, row.frameId) }
            }
        }
        return null
    }

    private fun markMissedDecision(owner: String, frameId: String) {
        val root = runRoot ?: return
        if (owner != runId) return
        val rows = _frames.value
        val index = rows.indexOfLast { it.frameId == frameId }
        if (index >= 0 && !rows[index].decisionMissed) {
            publishFrames(rows.toMutableList().apply { this[index] = rows[index].copy(decisionMissed = true) })
            scheduleCheckpoint(owner, root)
        }
    }

    private fun offerMeasurement(directory: File, row: SessionFrame, commit: SavedSequenceExposure): Boolean {
        val owner = runId
        val queue = qualityQueue ?: SequenceQualityQueue(scope, directory) { result ->
            mergeMeasurement(owner, result)
        }.also { qualityQueue = it }
        if (control.isStopped) queue.stop()
        return queue.offer(row, commit.quick).also { if (!it) commit.quick?.cancel() }
    }

    private suspend fun mergeMeasurement(owner: String, result: SessionFrame) = manifestMutex.withLock {
        val root = runRoot ?: return@withLock
        if (owner != runId || qualityQueue == null || control.isStopped) return@withLock
        val rows = _frames.value
        val index = rows.indexOfLast { it.frameId == result.frameId }
        if (index < 0) return@withLock
        val old = rows[index]
        if (old.measurement != "pending" || old.measurementVersion != result.measurementVersion ||
            old.acquisition?.revision != result.acquisition?.revision) return@withLock
        publishFrames(rows.toMutableList().apply { this[index] = result.copy(decisionMissed = old.decisionMissed) })
        scheduleCheckpoint(owner, root)
    }

    private fun scheduleCheckpoint(owner: String, root: NinaNode) {
        // Coalesce fast streams with the next mandatory checkpoint. Never delay an exposure
        // just to persist a statistic, or revive a run after its terminal checkpoint.
        delayedCheckpoint?.cancel()
        delayedCheckpoint = scope.launch(Dispatchers.IO) {
            delay(1500)
            manifestMutex.withLock {
                if (owner == runId && qualityQueue != null && runRoot === root && !control.isStopped) {
                    val state = _state.value
                    if (state.phase != SequencePhase.Running && state.phase != SequencePhase.Paused) return@withLock
                    try { checkpoint(root, state.phase, state.message, cancelDeferred = false) }
                    catch (_: SequenceStorageFailure) { /* next mandatory checkpoint retries or stops safely */ }
                }
            }
        }
    }

    private suspend fun finishMeasurements(drain: Boolean) {
        qualityQueue?.finish(drain && !control.isStopped)
        quickScan.stop()
        manifestMutex.withLock {
            qualityQueue = null
            delayedCheckpoint?.cancel()
            delayedCheckpoint = null
            if (_frames.value.any { it.measurement == "pending" }) {
                publishFrames(_frames.value.map { if (it.measurement == "pending") it.copy(measurement = "cancelled") else it })
            }
        }
    }

    private suspend fun writeSession(root: NinaNode, phase: SequencePhase, message: String? = null) =
        manifestMutex.withLock { checkpoint(root, phase, message) }

    private suspend fun checkpoint(root: NinaNode, phase: SequencePhase, message: String? = null, cancelDeferred: Boolean = true) {
        val dir = sessionDir ?: return
        if (cancelDeferred) {
            delayedCheckpoint?.cancel()
            delayedCheckpoint = null
        }
        val savedFrames = _frames.value
        val savedFocus = _autofocus.value
        try {
            withContext(Dispatchers.IO) {
                // Pause can arrive while an exposure, AF or delayed quality write is in flight.
                // Only a live checkpoint follows the pause flag. Terminal states always win.
                val activePhase = if (phase == SequencePhase.Running && control.isPaused) SequencePhase.Paused else phase
                writeManifest(dir, root, savedFrames, savedFocus, activePhase, message)
            }
        } catch (error: Exception) {
            throwNonRetryable(error)
        }
    }

    private fun writeManifest(dir: File, root: NinaNode, savedFrames: List<SessionFrame>,
                              savedFocus: List<AutofocusRun>, phase: SequencePhase, message: String?) {
        val focus = JSONArray()
        savedFocus.forEach { run ->
            val curve = JSONArray()
            run.curve.forEach { (position, hfr) ->
                curve.put(JSONObject().put("position", position).put("hfr", hfr))
            }
            focus.put(JSONObject()
                .put("atMillis", run.atMillis)
                .put("temperatureC", run.temperatureC ?: JSONObject.NULL)
                .put("filter", run.filter ?: JSONObject.NULL)
                .put("position", run.position)
                .put("hfr", run.hfr)
                .put("curve", curve))
        }
        val prefix = JSONObject()
            .put("runId", runId)
            .put("phase", phase.name)
            .put("message", message)
            .put("sequence", JSONObject(root.toJson()))
            .put("autofocus", focus)
            .toString().dropLast(1) + ",\"frames\":["
        manifestRows.write(File(dir, "session.json"), prefix, savedFrames)
    }

    private fun deepSkyNode(
        name: String,
        raHours: Double,
        decDeg: Double,
        positionAngleDeg: Double = 0.0
    ): NinaNode {
        val ra = splitSexagesimal(raHours.coerceIn(0.0, 24.0))
        val decAbs = splitSexagesimal(kotlin.math.abs(decDeg))
        val signedDegrees = if (decDeg < 0) -decAbs.first else decAbs.first
        val coordinates = fresh(
            "NINA.Astrometry.InputCoordinates, NINA.Astrometry",
            linkedMapOf(
                "RAHours" to NinaValue.Num(ra.first.toDouble(), true),
                "RAMinutes" to NinaValue.Num(ra.second.toDouble(), true),
                "RASeconds" to NinaValue.Num(ra.third, integral = ra.third % 1.0 == 0.0),
                "NegativeDec" to NinaValue.Bool(decDeg < 0),
                "DecDegrees" to NinaValue.Num(signedDegrees.toDouble(), true),
                "DecMinutes" to NinaValue.Num(decAbs.second.toDouble(), true),
                "DecSeconds" to NinaValue.Num(decAbs.third, integral = decAbs.third % 1.0 == 0.0)
            )
        )
        val input = fresh(
            "NINA.Astrometry.InputTarget, NINA.Astrometry",
            linkedMapOf(
                "TargetName" to NinaValue.Text(name),
                "PositionAngle" to NinaValue.Num(
                    positionAngleDeg,
                    integral = positionAngleDeg % 1.0 == 0.0
                ),
                "InputCoordinates" to NinaValue.Obj(coordinates)
            )
        )
        val target = fresh(
            "NINA.Sequencer.Container.DeepSkyObjectContainer, NINA.Sequencer",
            linkedMapOf(
                "Name" to NinaValue.Text(name),
                "IsExpanded" to NinaValue.Bool(true),
                "Target" to NinaValue.Obj(input)
            )
        )
        target.fields["Conditions"] = NinaValue.Collection(observableConditions(), nextId(), emptyList())
        target.fields["Triggers"] = NinaValue.Collection(observableTriggers(), nextId(), emptyList())
        target.fields["Items"] = NinaValue.Collection(observableItems(), nextId(), emptyList())
        return target
    }

    private fun sequentialLoop(name: String, count: Int, steps: List<NinaNode>): NinaNode {
        val loop = fresh("NINA.Sequencer.Container.SequentialContainer, NINA.Sequencer", linkedMapOf(
            "Name" to NinaValue.Text(name),
            "IsExpanded" to NinaValue.Bool(true)
        ))
        val condition = fresh("NINA.Sequencer.Conditions.LoopCondition, NINA.Sequencer", linkedMapOf(
            "CompletedIterations" to NinaValue.Num(0.0, true),
            "Iterations" to NinaValue.Num(count.toDouble(), true),
            "IterationsDefinition" to NinaValue.Text(count.toString())
        ))
        condition.fields["Parent"] = NinaValue.Ref(checkNotNull(loop.id))
        loop.fields["Conditions"] = singleCollection(
            null,
            "NINA.Sequencer.Conditions.ISequenceCondition, NINA.Sequencer",
            condition
        )
        loop.fields["Items"] = NinaValue.Collection(
            type = observableItems(),
            id = nextId(),
            values = steps.map { step ->
                step.fields["Parent"] = NinaValue.Ref(checkNotNull(loop.id))
                NinaValue.Obj(step)
            }
        )
        loop.fields["Triggers"] = NinaValue.Collection(observableTriggers(), nextId(), emptyList())
        return loop
    }

    private fun switchNode(filterName: String): NinaNode = fresh(
        "NINA.Sequencer.SequenceItem.FilterWheel.SwitchFilter, NINA.Sequencer",
        linkedMapOf("ComboBoxText" to NinaValue.Text(filterName))
    )

    private fun exposureNode(seconds: Double): NinaNode {
        val fields = LinkedHashMap<String, NinaValue>()
        putExpression(fields, "ExposureTime", seconds)
        putExpression(fields, "Gain", -1.0)
        putExpression(fields, "Offset", -1.0)
        fields["ImageType"] = NinaValue.Text("LIGHT")
        return fresh("NINA.Sequencer.SequenceItem.Imaging.TakeExposure, NINA.Sequencer", fields)
    }

    private fun triggerNode(className: String, fields: LinkedHashMap<String, NinaValue>): NinaNode =
        fresh("NINA.Sequencer.Trigger.$className, NINA.Sequencer", fields)

    private fun appendChild(parent: NinaNode, child: NinaNode) {
        val parentId = parent.id ?: return
        child.fields["Parent"] = NinaValue.Ref(parentId)
        val existing = parent.fields["Items"] as? NinaValue.Collection
        parent.fields["Items"] = NinaValue.Collection(
            type = existing?.type ?: observableItems(),
            id = existing?.id,
            values = (existing?.values ?: emptyList()) + NinaValue.Obj(child)
        )
    }

    private fun singleCollection(
        existing: NinaValue?,
        elementType: String,
        node: NinaNode
    ): NinaValue.Collection {
        val previous = existing as? NinaValue.Collection
        return NinaValue.Collection(
            type = previous?.type ?: "System.Collections.ObjectModel.ObservableCollection`1[[$elementType]], System.ObjectModel",
            id = previous?.id ?: nextId(),
            values = (previous?.values ?: emptyList()) + NinaValue.Obj(node)
        )
    }

    private fun fresh(type: String, fields: LinkedHashMap<String, NinaValue>): NinaNode {
        val merged = LinkedHashMap(fields)
        merged.putIfAbsent("ErrorBehavior", NinaValue.Num(0.0, true))
        merged.putIfAbsent("Attempts", NinaValue.Num(1.0, true))
        return NinaNode(type, nextId(), merged)
    }

    private fun nextId(): String = "s${System.nanoTime()}"

    private fun observableItems(): String =
        "System.Collections.ObjectModel.ObservableCollection`1[[NINA.Sequencer.SequenceItem.ISequenceItem, NINA.Sequencer]], System.ObjectModel"

    private fun observableTriggers(): String =
        "System.Collections.ObjectModel.ObservableCollection`1[[NINA.Sequencer.Trigger.ISequenceTrigger, NINA.Sequencer]], System.ObjectModel"

    private fun observableConditions(): String =
        "System.Collections.ObjectModel.ObservableCollection`1[[NINA.Sequencer.Conditions.ISequenceCondition, NINA.Sequencer]], System.ObjectModel"
}

private val opticalInstructions = setOf(
    "TakeExposure", "SwitchFilter", "RunAutofocus", "MoveFocuserAbsolute", "MoveFocuserRelative",
    "SlewScopeToRaDec", "SlewScopeToAltAz", "Center", "CenterAndRotate", "SolveAndSync",
    "SolveAndRotate", "MoveRotatorMechanical", "FindHome", "OpenCover", "CloseCover",
    "ToggleLight", "SetBrightness", "Dither", "SetTracking", "StartGuiding", "StopGuiding"
)

internal fun File.writeSequenceJson(json: String) = writeSequenceAtomic { it.writeText(json) }

internal fun File.writeSequenceAtomic(write: (File) -> Unit) {
    val temporary = Files.createTempFile(requireNotNull(parentFile).toPath(), ".sequence-", ".tmp")
    try {
        write(temporary.toFile())
        Files.move(temporary, toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temporary)
    }
}

/** Both native write errors and post-commit failures must bypass the instruction retry policy. */
private fun throwNonRetryable(failure: Exception): Nothing = when (failure) {
    is CancellationException, is SequenceStorageFailure -> throw failure
    else -> throw SequenceStorageFailure(failure)
}

internal fun writeSequenceFits(dir: File, stem: String, write: (File) -> Unit): File {
    try {
        Files.createDirectories(dir.toPath())
        val temporary = Files.createTempFile(dir.toPath(), "${sequenceFileStem(stem)}-", ".partial").toFile()
        try {
            write(temporary)
            val output = File(dir, "${temporary.nameWithoutExtension}.fits")
            // Unlike session.json a raw exposure must never replace an existing file.
            // ATOMIC_MOVE permits an implementation to overwrite the destination.
            Files.move(temporary.toPath(), output.toPath())
            return output
        } finally {
            Files.deleteIfExists(temporary.toPath())
        }
    } catch (failure: Exception) {
        // The FITS JNI bridge reports short writes and failed flushes as IllegalStateException.
        throwNonRetryable(failure)
    }
}

private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
private fun JSONObject.optionalString(key: String): String? = if (isNull(key)) null else getString(key)

private fun recoverSessionFrames(directory: File, manifest: JSONArray): List<SessionFrame> {
    val remaining = directory.list()?.toMutableSet() ?: throw IOException("Cannot read session directory $directory")
    val frames = manifest.objects().mapTo(mutableListOf()) { item ->
        val name = item.getString("name")
        item.sessionFrame(if (remaining.remove(name)) CompletedSequenceIndex.readableMember(directory, name) else null)
    }
    // Unlisted files are history only. Never infer an instruction ID or a retry.
    frames += CompletedSequenceIndex.readUnlistedFrames(directory, remaining.asSequence())
    return frames
}

internal fun latestSequenceManifest(sessionsDir: File): File? =
        sessionsDir.listFiles()?.asSequence()?.filter { it.isDirectory }
            ?.map { File(it, "session.json") }?.filter { it.isFile }
            // Oreo can report the same whole-second mtime for successive runs.
            // Break ties using the start time in <title>-<epochMillis>-<random>.
            ?.maxWithOrNull(compareBy<File> { it.lastModified() }.thenBy {
                it.parentFile?.name?.substringBeforeLast('-', "")
                    ?.substringAfterLast('-', "")?.toLongOrNull() ?: 0L
            })

// Use the same tie breaker and recovery rules before the sequence UI has ever opened.
internal fun recoverableSequenceDirectory(sessionsDir: File): File? {
    val manifest = latestSequenceManifest(sessionsDir) ?: return null
    // The writer puts phase before the sequence and frame array. Never load
    // thousands of rows just to protect a cold session during a media action.
    val phase = runCatching {
        manifest.bufferedReader().use { input ->
            val header = CharArray(4096)
            val count = input.read(header)
            if (count <= 0) return@use null
            val reader = org.json.JSONTokener(String(header, 0, count))
            if (reader.nextClean() != '{') return@use null
            do {
                val key = reader.nextValue()
                if (reader.nextClean() != ':') return@use null
                val value = reader.nextValue()
                if (key == "phase") return@use value as? String
            } while (reader.nextClean() == ',')
            null
        }
    }.getOrNull()
    return manifest.parentFile.takeIf { phase == null || phase in setOf("Running", "Paused", "Interrupted") }
}
