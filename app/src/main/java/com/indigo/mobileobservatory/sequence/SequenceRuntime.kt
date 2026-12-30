package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.catalog.SupportLevel
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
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
        _document.value = _draft.value.toNinaSequence()
        _mode.value = SequenceEditorMode.Advanced
        history.clear()
        publishHistory()
        _generation.value = _generation.value + 1
    }

    fun editSequence(block: (NinaNode) -> Boolean) {
        if (_locked.value) return
        val root = ensureDocument()
        val before = root.toJson(indent = 0)
        if (block(root)) {
            root.syncMosaicPreparations()
            history.record(before)
            publishHistory()
            _generation.value = _generation.value + 1
        }
    }

    fun undoEdit() {
        if (_locked.value) return
        val current = _document.value ?: return
        val previous = history.undo(current.toJson(indent = 0)) ?: return
        _document.value = parseNinaSequence(previous)
        publishHistory()
        _generation.value = _generation.value + 1
    }

    fun redoEdit() {
        if (_locked.value) return
        val current = _document.value ?: return
        val next = history.redo(current.toJson(indent = 0)) ?: return
        _document.value = parseNinaSequence(next)
        publishHistory()
        _generation.value = _generation.value + 1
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
        _draft.value = draft
    }

    /** Called on the editor's UI thread, after checking for an interrupted session. */
    internal fun openSavedDraft(draft: SimpleSequenceDraft, replace: Boolean = false): SequenceDraftOpen {
        if (running() || _locked.value || _state.value.phase == SequencePhase.Interrupted) return SequenceDraftOpen.Busy
        val current = _draft.value
        if (!replace && current != initialDraft && current != lastOpenedDraft && current != draft) {
            return SequenceDraftOpen.NeedsConfirmation
        }
        lastOpenedDraft = draft
        _draft.value = draft
        _mode.value = SequenceEditorMode.Simple
        _showSavedDraft.value = true
        return SequenceDraftOpen.Opened
    }

    internal fun savedDraftShown() { _showSavedDraft.value = false }

    private fun localTemplateNames(): List<String> {
        templatesDir.mkdirs()
        return templatesDir.listFiles { file -> file.isFile && file.extension == "json" }
            ?.map { it.nameWithoutExtension }
            ?.sorted()
            ?: emptyList()
    }

    fun templateNames(): List<String> = remote()?.let {
        _remoteTemplateCatalog.value?.templates.orEmpty()
    } ?: localTemplateNames()

    fun setTemplateNames(): List<String> = remote()?.let {
        _remoteTemplateCatalog.value?.setTemplates.orEmpty()
    } ?: listSnippetNames(File(templatesDir, "templates"), ".template.json")

    fun savedTargetNames(): List<String> = remote()?.let {
        _remoteTemplateCatalog.value?.savedTargets.orEmpty()
    } ?: listSnippetNames(File(templatesDir, "targets"), ".json")

    fun save(name: String) {
        remote()?.let { session ->
            session.saveTemplate(SequenceTemplateKind.SEQUENCE, name, exportJson())
            return
        }
        templatesDir.mkdirs()
        val root = currentDocument()
        synchronized(SavedSequences) { File(templatesDir, "${sequenceFileStem(name)}.json").writeSequenceJson(root.toJson()) }
        _generation.value = _generation.value + 1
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
        _document.value = root
        _mode.value = SequenceEditorMode.Advanced
        history.clear()
        publishHistory()
        _generation.value = _generation.value + 1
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
        _document.value = root
        _mode.value = SequenceEditorMode.Advanced
        history.clear()
        publishHistory()
        _generation.value = _generation.value + 1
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
        _generation.value = _generation.value + 1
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
        _generation.value = _generation.value + 1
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
        if (ok) _generation.value = _generation.value + 1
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
        if (ok) _generation.value = _generation.value + 1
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
                _draft.value = d.copy(
                    title = name,
                    raHours = raHours,
                    decDegrees = decDeg,
                    positionAngleDeg = positionAngleDeg
                )
                return true
            }
            val idx = targetId.removePrefix("simple:").toIntOrNull() ?: return false
            if (idx !in d.targets.indices) return false
            _draft.value = d.copy(
                targets = d.targets.mapIndexed { i, t ->
                    if (i == idx) t.copy(
                        name = name,
                        raHours = raHours,
                        decDegrees = decDeg,
                        positionAngleDeg = positionAngleDeg
                    ) else t
                }
            )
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
        _document.value = root
        _mode.value = SequenceEditorMode.Advanced
        history.clear()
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
        _generation.value = _generation.value + 1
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
        _generation.value = _generation.value + 1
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
        _generation.value = _generation.value + 1
        return toStem
    }

    private fun templateLibraryFile(kind: SequenceTemplateKind, stem: String): File = when (kind) {
        SequenceTemplateKind.SEQUENCE -> File(templatesDir, "$stem.json")
        SequenceTemplateKind.SET -> File(File(templatesDir, "templates"), "$stem.template.json")
        SequenceTemplateKind.TARGET -> File(File(templatesDir, "targets"), "$stem.json")
    }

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
        sessionDir = null
        recoveryCandidate = null
        recoveryCandidateScanned = true
        val wasLocked = _locked.value
        control.reset()
        setLocalState(SequenceRunState(SequencePhase.Running))
        _frames.value = emptyList()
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
                writeSession(root, finished.phase, finished.message)
                setLocalState(finished)
            } catch (cancelled: CancellationException) {
                // Leave the last committed checkpoint available for read-only recovery.
                setLocalState(_state.value.copy(phase = SequencePhase.Interrupted, framesDone = _frames.value.size))
                throw cancelled
            } catch (interrupted: SequenceRunInterrupted) {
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
                val failed = _state.value.copy(phase = SequencePhase.Failed, framesDone = _frames.value.size, message = failure.message)
                try {
                    writeSession(root, failed.phase, failed.message)
                } catch (storage: SequenceStorageFailure) {
                    failure.addSuppressed(storage)
                }
                setLocalState(failed)
            } finally {
                exposureLedger = null
                runRoot = null
                _locked.value = wasLocked
            }
        }
    }

    /** Restore the last interrupted run for inspection. Device actions require a new Start. */
    suspend fun restoreInterruptedSession(): Boolean {
        if (remote() != null) return false
        if (!canRestoreAutomatically()) return false
        val saved = withContext(Dispatchers.IO) {
            val latest = latestSessionManifest() ?: return@withContext null
            val recovered = readInterruptedManifest(latest) ?: return@withContext null
            sessionDir = latest.parentFile
            recoveryCandidate = latest.parentFile
            recoveryCandidateScanned = true
            recovered
        } ?: return false
        if (!canRestoreAutomatically()) return false
        showInterruptedSession(saved)
        return true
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
        return InterruptedSession(root, frames, focus, remaining, json.optionalString("message"))
    }

    private fun showInterruptedSession(saved: InterruptedSession) {
        _document.value = saved.root
        _mode.value = SequenceEditorMode.Advanced
        _frames.value = saved.frames
        _autofocus.value = saved.focus
        _remainingDraft.value = saved.remaining?.draft
        _unconfirmedExposure.value = saved.remaining?.unconfirmed == true
        _generation.value++
        setLocalState(SequenceRunState(SequencePhase.Interrupted, framesDone = saved.frames.size, message = saved.message))
    }

    private data class InterruptedSession(
        val root: NinaNode, val frames: List<SessionFrame>, val focus: List<AutofocusRun>,
        val remaining: RemainingExposures?, val message: String?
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
        _frames.value = emptyList()
        _autofocus.value = emptyList()
        _generation.value++
        recoveryCandidate = null
        recoveryCandidateScanned = true
        setLocalState(SequenceRunState(SequencePhase.Idle))
        return true
    }

    fun stop() {
        remote()?.let { it.stop(); return }
        control.stop()
    }
    fun stopLocal() = control.stop()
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
                        latestSessionManifest()?.let { manifest ->
                            val phaseName = JSONObject(manifest.readText()).optString("phase")
                            manifest.parentFile.takeIf {
                                phaseName in setOf("Running", "Paused", "Interrupted")
                            }
                        }
                    }.getOrNull()
                    recoveryCandidateScanned = true
                }
            }
        }
        return recoveryCandidate
    }

    private fun latestSessionManifest(): File? =
        sessionsDir.listFiles()?.asSequence()?.filter { it.isDirectory }
            ?.map { File(it, "session.json") }?.filter { it.isFile }
            // Oreo can report the same whole-second mtime for successive runs.
            // Break ties using the start time in <title>-<epochMillis>-<random>.
            ?.maxWithOrNull(compareBy<File> { it.lastModified() }.thenBy {
                it.parentFile?.name?.substringBeforeLast('-', "")
                    ?.substringAfterLast('-', "")?.toLongOrNull() ?: 0L
            })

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
                val dir = sessionDir ?: sessionsDir
                if (guidingWanted && !hardware.guidingLocked()) throw GuideLost()
                hardware.awaitExposureReady()
                awaitDispatch(instruction)
                if (guidingWanted && !hardware.guidingLocked()) throw GuideLost()
                exposureLedger?.let { ledger ->
                    ledger.record(checkNotNull(instruction.id))
                    awaitDispatch(instruction)
                    if (guidingWanted && !hardware.guidingLocked()) throw GuideLost()
                }
                val frame = hardware.takeExposure(
                    seconds = expressionNumber(instruction, "ExposureTime") ?: 1.0,
                    gain = (expressionNumber(instruction, "Gain") ?: -1.0).toInt(),
                    offset = (expressionNumber(instruction, "Offset") ?: -1.0).toInt(),
                    destDir = dir,
                    binning = x,
                    imageType = instruction.textField("ImageType")?.ifBlank { "LIGHT" } ?: "LIGHT"
                )
                withContext(NonCancellable) {
                    _frames.value = _frames.value + frame.copy(instructionId = instruction.id)
                    runRoot?.let { writeSession(it, SequencePhase.Running) }
                }
            }
            "SwitchFilter" -> {
                val oldFilter = (instruction.fields["Filter"] as? NinaValue.Obj)?.node
                val name = instruction.textField("ComboBoxText")?.takeIf(String::isNotBlank) ?: oldFilter?.textField("_name")
                hardware.switchFilter(name.orEmpty(), oldFilter?.intField("_position"))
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
            "MoveFocuserAbsolute" -> hardware.moveFocuser(
                (expressionNumber(instruction, "Position") ?: 0.0).toInt()
            )
            "MoveFocuserRelative" -> hardware.moveFocuser(
                hardware.focuserPosition() + (expressionNumber(instruction, "RelativePosition") ?: 0.0).toInt()
            )
            "RunAutofocus" -> {
                val run = hardware.autofocus(File(sessionDir ?: sessionsDir, "autofocus"))
                _autofocus.value = _autofocus.value + run
                runRoot?.let { writeSession(it, SequencePhase.Running) }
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
            if (current.targets.isEmpty() && !hasPrimary) {
                _draft.value = current.copy(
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
                _draft.value = current.copy(
                    targets = base + SimpleSequenceTarget(
                        name = name,
                        raHours = raHours,
                        decDegrees = decDeg,
                        positionAngleDeg = positionAngleDeg
                    )
                )
            }
            _mode.value = SequenceEditorMode.Simple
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
            _draft.value = mosaicDraft.copy(targets = panelTargets.map { panel ->
                val old = previous.singleOrNull { candidate ->
                    if (candidate.panelRow != null && candidate.panelColumn != null) {
                        candidate.panelRow == panel.panelRow && candidate.panelColumn == panel.panelColumn
                    } else candidate.raHours == panel.raHours && candidate.decDegrees == panel.decDegrees
                } ?: return@map panel
                panel.copy(rows = old.rows, enabled = panel.enabled && old.enabled,
                    loopExposures = old.loopExposures, loopCount = old.loopCount)
            })
            _mode.value = SequenceEditorMode.Simple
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
        val root = ensureDocument()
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
        _document.value = root
    }

    fun addTrigger(className: String) {
        if (running()) return
        val root = ensureDocument()
        val target = root.childItems().getOrNull(1)?.childItems()?.lastOrNull {
            it.className == "DeepSkyObjectContainer"
        } ?: root
        val trigger = triggerNode(className, LinkedHashMap<String, NinaValue>().also { fields ->
            putExpression(fields, "AfterExposures", 3.0)
            putExpression(fields, "Amount", 30.0)
        })
        trigger.fields["Parent"] = NinaValue.Ref(target.id ?: return)
        val existing = target.fields["Triggers"] as? NinaValue.Collection
        target.fields["Triggers"] = NinaValue.Collection(
            type = existing?.type.orEmpty(),
            id = existing?.id,
            values = (existing?.values ?: emptyList()) + NinaValue.Obj(trigger)
        )
        _document.value = root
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

    private fun ensureDocument(): NinaNode {
        val current = _document.value ?: emptyAdvancedSequence(_draft.value.title)
        _document.value = current
        _mode.value = SequenceEditorMode.Advanced
        return current
    }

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

    private suspend fun writeSession(root: NinaNode, phase: SequencePhase, message: String? = null) = manifestMutex.withLock {
        val dir = sessionDir ?: return@withLock
        val savedFrames = _frames.value
        val savedFocus = _autofocus.value
        try {
            withContext(Dispatchers.IO) {
                writeManifest(dir, root, savedFrames, savedFocus, phase, message)
            }
        } catch (error: IOException) {
            throw SequenceStorageFailure(error)
        }
    }

    private fun writeManifest(dir: File, root: NinaNode, savedFrames: List<SessionFrame>,
                              savedFocus: List<AutofocusRun>, phase: SequencePhase, message: String?) {
        val frames = JSONArray()
        savedFrames.forEach { frame ->
            frames.put(JSONObject()
                .put("name", frame.name)
                .put("filter", frame.filter ?: JSONObject.NULL)
                .put("exposureSeconds", frame.exposureSeconds)
                .put("hfr", frame.hfr ?: JSONObject.NULL)
                .put("starCount", frame.starCount ?: JSONObject.NULL)
                .put("instructionId", frame.instructionId))
        }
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
        File(dir, "session.json").writeSequenceJson(JSONObject()
            .put("phase", phase.name)
            .put("message", message)
            .put("sequence", JSONObject(root.toJson()))
            .put("frames", frames)
            .put("autofocus", focus)
            .toString(2))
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

internal fun File.writeSequenceJson(json: String) {
    val temporary = Files.createTempFile(requireNotNull(parentFile).toPath(), ".sequence-", ".tmp")
    try {
        temporary.toFile().writeText(json)
        Files.move(temporary, toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temporary)
    }
}

internal fun writeSequenceFits(dir: File, stem: String, write: (File) -> Unit): File {
    try {
        Files.createDirectories(dir.toPath())
        val temporary = Files.createTempFile(dir.toPath(), "${sequenceFileStem(stem)}-", ".partial").toFile()
        try {
            write(temporary)
            val output = File(dir, "${temporary.nameWithoutExtension}.fits")
            Files.move(temporary.toPath(), output.toPath())
            return output
        } finally {
            Files.deleteIfExists(temporary.toPath())
        }
    } catch (failure: IOException) {
        throw SequenceStorageFailure(failure)
    }
}

private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
private fun JSONObject.optionalString(key: String): String? = if (isNull(key)) null else getString(key)

private fun recoverSessionFrames(directory: File, manifest: JSONArray): List<SessionFrame> {
    val files = directory.listFiles { file -> file.isFile && file.extension == "fits" }
        ?: throw IOException("Cannot read session directory $directory")
    val byName = files.associateBy { it.name }.toMutableMap()
    val frames = manifest.objects().mapNotNullTo(mutableListOf()) {
        val name = it.getString("name")
        if (byName.remove(name) == null) return@mapNotNullTo null
        SessionFrame(name, it.optionalString("filter"), it.getDouble("exposureSeconds"),
            it.optDouble("hfr").takeIf(Double::isFinite), it.optInt("starCount", -1).takeIf { n -> n >= 0 },
            it.optionalString("instructionId"))
    }
    // A process can exit between renaming the completed FITS and replacing session.json.
    for (file in byName.values.sortedBy { it.lastModified() }) {
        val header = com.indigo.mobileobservatory.astrometry.FitsHeaderReader.read(file)
        val seconds = header["EXPOSURE"]?.toDoubleOrNull()?.takeIf(Double::isFinite) ?: continue
        frames += SessionFrame(file.name, header["FILTER"], seconds, hfr = null)
    }
    return frames
}
