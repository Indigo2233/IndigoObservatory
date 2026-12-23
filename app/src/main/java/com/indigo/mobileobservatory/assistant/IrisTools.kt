package com.indigo.mobileobservatory.assistant

import android.content.Context
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.astro.CoordinateTransform
import com.indigo.mobileobservatory.astro.EquatorialCoordinates
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.catalog.AssetDeepSkyCatalog
import com.indigo.mobileobservatory.catalog.CatalogObject
import com.indigo.mobileobservatory.catalog.DeepSkyCatalog
import com.indigo.mobileobservatory.catalog.VisibilityRanker
import com.indigo.mobileobservatory.domain.IrisComputeValueJson
import com.indigo.mobileobservatory.iris.capability.IrisAccessLevel
import com.indigo.mobileobservatory.iris.capability.IrisAuthority
import com.indigo.mobileobservatory.iris.capability.IrisCallContext
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityDispatcher
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityErrorCode
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityRuntime
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityVersion
import com.indigo.mobileobservatory.iris.capability.IrisEvidence
import com.indigo.mobileobservatory.iris.capability.IrisModuleBindings
import com.indigo.mobileobservatory.iris.capability.IrisModuleId
import com.indigo.mobileobservatory.iris.capability.IrisModuleRegistration
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryActionIds
import com.indigo.mobileobservatory.iris.capability.IrisOutcome
import com.indigo.mobileobservatory.iris.capability.IrisReadRequest
import com.indigo.mobileobservatory.iris.capability.IrisReadResult
import com.indigo.mobileobservatory.iris.capability.IrisResourceBinding
import com.indigo.mobileobservatory.iris.capability.IrisResourceDescriptor
import com.indigo.mobileobservatory.iris.capability.IrisResolvedComputationResource
import com.indigo.mobileobservatory.iris.capability.IrisResourceId
import com.indigo.mobileobservatory.iris.capability.IrisResourceRef
import com.indigo.mobileobservatory.iris.capability.IrisResourceValidity
import com.indigo.mobileobservatory.iris.capability.IrisResultBasis
import com.indigo.mobileobservatory.iris.capability.IrisSurface
import com.indigo.mobileobservatory.iris.capability.IrisTypeSpec
import com.indigo.mobileobservatory.iris.capability.IrisValue
import com.indigo.mobileobservatory.horizon.HorizonDomainBridge
import com.indigo.mobileobservatory.horizon.HorizonProfile
import com.indigo.mobileobservatory.horizon.HorizonProfileRepository
import com.indigo.mobileobservatory.pointing.PhoneSiteProvider
import com.indigo.mobileobservatory.sequence.SequenceFeature
import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.sequence.catalog.validateSequence
import com.indigo.mobileobservatory.sequence.toNinaSequence
import com.indigo.mobileobservatory.stacking.StackMode
import com.indigo.mobileobservatory.ui.navigation.ObservatoryDestination
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Clock
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** An offer shown in the conversation. Only a user's tap reaches the host navigator. */
internal sealed interface IrisAction {
    val label: String

    data class OpenFeature(
        val destination: ObservatoryDestination,
        override val label: String,
        val argument: String? = null
    ) : IrisAction

    data class OpenWorkspace(val workspace: ObservatoryWorkspace, override val label: String) : IrisAction
    data class OpenSettings(
        val section: com.indigo.mobileobservatory.ui.navigation.ObservatorySettingsSection,
        override val label: String,
        val reference: String? = null,
    ) : IrisAction
    data class PushTarget(val target: CatalogObject, override val label: String) : IrisAction
    data class Citation(val feed: IrisFeed, val utc: String) : IrisAction {
        override val label get() = "${feed.source} · $utc UTC"
    }
    data class ShowPosition(val position: IrisSkyPosition) : IrisAction {
        override val label get() = position.title
    }
}

internal data class IrisToolResult(
    val output: JSONObject,
    val actions: List<IrisAction> = emptyList(),
    val savedDraft: IrisDraft? = null
)

/** Presentation values for one pending device change. Confirmation proofs stay inside the tool runtime. */
internal data class IrisActionConfirmation(
    val actionId: String,
    val title: String,
    val current: String,
    val requested: String,
    val detail: String,
)

internal data class IrisDraft(
    val targetId: String,
    val count: Int,
    val exposureSeconds: Double,
    val raHours: Double,
    val decDeg: Double,
    val respectSiteHorizon: Boolean = false
) {
    init {
        require(targetId.isNotBlank() && targetId.length <= 128) { "Invalid catalog identifier." }
        require(count > 0) { "Frame count must be a positive whole number." }
        require(exposureSeconds > 0.0 && exposureSeconds <= 3600.0) { "Single exposure must be positive and at most 3600 seconds." }
        require(raHours >= 0 && raHours < 24 && decDeg in -90.0..90.0) { "Invalid catalog coordinates." }
    }

    val totalSeconds get() = count * exposureSeconds

    fun simpleDraft() = SimpleSequenceDraft(
        title = targetId, raHours = raHours, decDegrees = decDeg,
        rows = listOf(SimpleExposureRow(null, exposureSeconds, -1, -1, count)),
        respectSiteHorizon = respectSiteHorizon
    )

    fun sequence() = simpleDraft().toNinaSequence()

    fun summary(): JSONObject = JSONObject().put("target", targetId).put("count", count)
        .put("exposure_seconds", exposureSeconds).put("total_seconds", totalSeconds)
        .put("respect_site_horizon", respectSiteHorizon)
}

internal interface IrisDraftStore {
    fun migrateLegacyDraft()
    fun save(topicId: String, draft: IrisDraft)
}

internal enum class IrisStateScope { PAGE, EQUIPMENT, CAPTURE, MOUNT, REMOTE, GUIDING, SEQUENCE, STACKING, SOLAR_SCAN, PLATE_SOLVE }

/** Feature definitions are registered in shared capabilities; Android binds localization and routes here. */

internal class IrisTools internal constructor(
    private val catalog: DeepSkyCatalog,
    private val store: IrisDraftStore,
    private val site: () -> ObserverSite?,
    private val string: (Int) -> String,
    private val clock: Clock,
    private val sequencerEnabled: Boolean,
    private val activeHorizonProvider: () -> HorizonProfile? = { null },
    private val liveResources: (suspend () -> Map<IrisResourceId, IrisResolvedComputationResource>)? = null,
    private val captureActions: IrisCaptureActionController? = null,
    private val readState: (suspend (IrisStateScope) -> String)? = null,
) {
    constructor(
        context: Context,
        readState: (suspend (IrisStateScope) -> String)? = null,
        activeHorizonProvider: () -> HorizonProfile? = { HorizonProfileRepository.shared(context).activeProfile() },
        liveResources: (suspend () -> Map<IrisResourceId, IrisResolvedComputationResource>)? = null,
        captureActions: IrisCaptureActionController? = null,
        site: () -> ObserverSite? = { PhoneSiteProvider.savedSite(context)?.site }
    ) : this(
        AssetDeepSkyCatalog(context.applicationContext), IrisDraftLibrary(context.applicationContext), site,
        context::getString, Clock.systemDefaultZone(), SequenceFeature.ENABLED, activeHorizonProvider,
        liveResources, captureActions, readState
    )

    private companion object { val draftMutex = Mutex() }
    private val features get() = IrisAppFeatureCatalog.forBuild(sequencerEnabled)
    private val stateRuntime: IrisCapabilityRuntime? = readState?.let(::stateCapabilityRuntime)
    private val computationTool = IrisComputationTool(clock)

    private fun stateCapabilityRuntime(reader: suspend (IrisStateScope) -> String): IrisCapabilityRuntime {
        val resources = IrisStateScope.entries.map { scope ->
            IrisResourceDescriptor(
                id = irisStateResourceId(scope),
                version = IrisCapabilityVersion(1, 0),
                labelKey = "iris.state.${scope.name.lowercase()}.label",
                descriptionKey = "iris.state.${scope.name.lowercase()}.description",
                surfaces = setOf(IrisSurface.ANDROID_HOST),
                minimumAccess = IrisAccessLevel.HOST,
                sourceKey = "iris.observatory.context",
                type = IrisTypeSpec.Text(4_096),
            )
        }
        val bindings = IrisStateScope.entries.associate { scope ->
            val id = irisStateResourceId(scope)
            id to IrisResourceBinding(read = { _, _ ->
                val sampledAt = clock.millis().coerceAtLeast(0)
                val state = reader(scope).take(1_200)
                IrisOutcome.Success(
                    IrisReadResult(
                        resourceId = id,
                        revision = clock.millis().coerceAtLeast(0),
                        sampledAtEpochMs = sampledAt,
                        validity = IrisResourceValidity.VALID,
                        value = IrisValue.Text(state),
                        evidence = IrisEvidence(
                            source = "iris.observatory.context",
                            sourceVersion = IrisCapabilityVersion(1, 0),
                            basis = IrisResultBasis.MEASURED,
                            sampledAtEpochMs = sampledAt,
                            limitations = listOf("Text projection of live observatory state."),
                        ),
                    )
                )
            })
        }
        return IrisCapabilityDispatcher(
            modules = listOf(
                IrisModuleRegistration(
                    moduleId = IrisModuleId("iris.android.host-state"),
                    resources = resources,
                    bindings = IrisModuleBindings(resources = bindings),
                )
            ),
            nowMillis = clock::millis,
        )
    }

    // Text-only endpoints also need accurate labels. Group siblings to keep this context small.
    fun navigationContext(screen: String): String = buildString {
        append("UI ").append(string(R.string.iris_ui_language)).append(", workspace: ").append(screen).append(". Menus: ")
        val paths = features.map { it.labels(string) }.groupBy({ it.dropLast(1) }, { it.last() })
        paths.entries.joinTo(this, "; ") { (parents, entries) ->
            (parents + entries.joinToString(" / ")).joinToString(" → ")
        }
        if (sequencerEnabled) append(". Draft: ").append(string(R.string.iris_open_saved_sequence))
    }

    fun onlineSession() = IrisSkyLookup(clock, site)

    fun definitions(): List<IrisTool> {
        fun schema(vararg fields: Pair<String, JSONObject>, required: List<String> = emptyList()): JSONObject {
            val properties = JSONObject()
            fields.forEach { (key, value) -> properties.put(key, value) }
            return JSONObject().put("type", "object").put("properties", properties)
                .put("required", JSONArray(required)).put("additionalProperties", false)
        }
        fun field(type: String, description: String) = JSONObject().put("type", type).put("description", description)
        val stateTool = readState?.let {
            IrisTool("read_state", "Read the visible PAGE or one live app subsystem, even from another page. Use for equipment, settings or task progress.", schema(
                "scope" to field("string", "Subsystem").put("enum", JSONArray(IrisStateScope.entries.map { it.name })),
                required = listOf("scope")
            ))
        }
        val answerTools = listOfNotNull(stateTool,
            IrisTool("find_feature", "Read current app instructions and offer the real page for a registered feature. Use a feature ID from the enum.", schema(
                "feature" to field("string", "Registered application feature").put("enum", JSONArray(features.map { it.id.value })),
                required = listOf("feature")
            )),
            IrisTool("recommend_targets", "Suggest three visual deep-sky/stellar targets for manual push-to. Local catalog computes visibility using the saved site and active site horizon profile when available; never guess weather or visibility.", schema(
                "local_time" to field("string", "Optional phone local time: HH:mm today, or YYYY-MM-DDTHH:mm. Omit for now.")
            )),
            IrisTool("check_horizon_window", "Inspect the active site horizon obstruction summary (quadrant heights, clearest direction) and optionally compute a specific catalog target's unobstructed sky windows tonight.", schema(
                "target" to field("string", "Optional exact deep-sky catalog ID or alias, e.g. M42."),
                "local_time" to field("string", "Optional phone local start time: HH:mm today, or YYYY-MM-DDTHH:mm. Omit for now."),
                "duration_hours" to field("number", "Optional lookahead window in hours (1 to 24, default 12).").put("minimum", 1).put("maximum", 24)
            )),
            IrisTool("read_draft", "Read this conversation's latest sequence draft. An empty conversation has no draft.", schema()),
            IrisTool("write_draft", "Save or update this conversation's single-target light-frame sequence in the app's library. First supply target, count and exposure_seconds. On edits omit unchanged fields. Does not start capture.", schema(
                "target" to field("string", "Exact deep-sky catalog ID or recognized alias, e.g. M31."),
                "count" to field("integer", "Number of light frames.").put("minimum", 1),
                "exposure_seconds" to field("number", "Seconds per light frame.").put("exclusiveMinimum", 0.0).put("maximum", 3600),
                "respect_site_horizon" to field("boolean", "Stop target when below the active site horizon. Defaults to true when an active horizon profile is set.")
            ))
        ) + listOfNotNull(
            captureActions?.let {
                IrisTool("capture_set_exposure", "Ask to change the main camera exposure on this local device. Shows a confirmation with current and requested values before applying. Does not capture a frame. Requires a connected idle camera, manual exposure and no active recording, stack or sequence.", schema(
                    "exposure_seconds" to field("number", "Requested exposure in seconds within the camera range.").put("exclusiveMinimum", 0.0).put("maximum", 3600),
                    required = listOf("exposure_seconds")
                ))
            },
            captureActions?.let {
                IrisTool("capture_set_gain", "Ask to change the main camera gain or ISO on this local device. Shows a confirmation with current and requested values before applying. Requires a connected idle camera, manual exposure and no active recording, stack or sequence.", schema(
                    "gain" to field("number", "Requested native gain or ISO within the camera range and allowed steps."),
                    required = listOf("gain")
                ))
            },
            captureActions?.let {
                IrisTool("capture_single_frame", "Ask to capture one frame with the current local camera settings in the current FITS or JPG format. Shows a confirmation before saving. Requires a connected idle camera, manual exposure and no active recording, stack or sequence. Does not start a sequence.", schema())
            },
        )
        return answerTools + computationTool.definitions()
    }

    fun migrateLegacyDraft() = store.migrateLegacyDraft()

    suspend fun call(
        name: String, args: JSONObject, topicId: String, previousDraft: IrisDraft? = null,
        confirmCaptureAction: (suspend (IrisCaptureActionPreview) -> Boolean)? = null,
        onDraftSaved: (suspend (IrisDraft) -> Unit)? = null,
    ): IrisToolResult = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        try {
            when (name) {
                "read_state" -> {
                    args.allowOnly("scope")
                    val scope = IrisStateScope.entries.firstOrNull { it.name == args.opt("scope") }
                    val runtime = stateRuntime
                    if (runtime == null || scope == null) errorResult("State scope unavailable.")
                    else {
                        val sampledAt = clock.millis().coerceAtLeast(0)
                        val context = IrisCallContext(
                            surface = IrisSurface.ANDROID_HOST,
                            authority = IrisAuthority.HOST,
                            scopeKey = "android-host-tool",
                            sessionRevision = sampledAt,
                            requestId = "iris-read-${scope.name.lowercase()}",
                        )
                        when (val outcome = runtime.read(IrisReadRequest(IrisResourceRef(irisStateResourceId(scope))), context)) {
                            is IrisOutcome.Success -> {
                                val value = outcome.value.value
                                if (value is IrisValue.Text) IrisToolResult(JSONObject().put("state", value.value))
                                else errorResult("State scope unavailable.")
                            }
                            is IrisOutcome.Failure -> errorResult("State scope unavailable.")
                        }
                    }
                }
                "find_feature" -> {
                    args.allowOnly("feature")
                    feature(args.opt("feature") as? String)
                }
                "recommend_targets" -> {
                    args.allowOnly("local_time")
                    recommend(args.optionalString("local_time"))
                }
                "check_horizon_window" -> {
                    args.allowOnly("target", "local_time", "duration_hours")
                    checkHorizonWindow(args)
                }
                "read_draft" -> {
                    args.allowOnly()
                    IrisToolResult(JSONObject().put("draft", previousDraft?.summary() ?: JSONObject.NULL)
                        .withEditorInfo())
                }
                "write_draft" -> {
                    args.allowOnly("target", "count", "exposure_seconds", "respect_site_horizon")
                    draftMutex.withLock { writeDraft(args, topicId, previousDraft, onDraftSaved) }
                }
                "list_computations" -> {
                    args.allowOnly()
                    computationTool.registry()
                }
                "compute" -> {
                    args.allowOnly("plan", "parameters", "policy", "budget")
                    computationTool.execute(args, previousDraft, liveResources?.invoke().orEmpty())
                }
                "capture_set_exposure" -> {
                    args.allowOnly("exposure_seconds")
                    val seconds = (args.opt("exposure_seconds") as? Number)?.toDouble()
                        ?: throw IllegalArgumentException("exposure_seconds is required.")
                    require(seconds.isFinite() && seconds > 0.0) { "exposure_seconds must be positive." }
                    runCaptureAction(
                        IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE,
                        IrisValue.Record(mapOf("exposure_seconds" to IrisValue.Quantity(seconds, "s"))),
                        confirmCaptureAction,
                    )
                }
                "capture_set_gain" -> {
                    args.allowOnly("gain")
                    val gain = (args.opt("gain") as? Number)?.toDouble()
                        ?: throw IllegalArgumentException("gain is required.")
                    require(gain.isFinite()) { "gain must be finite." }
                    runCaptureAction(
                        IrisObservatoryActionIds.CAPTURE_SET_GAIN,
                        IrisValue.Record(mapOf("gain" to IrisValue.Quantity(gain, "gain"))),
                        confirmCaptureAction,
                    )
                }
                "capture_single_frame" -> {
                    args.allowOnly()
                    runCaptureAction(
                        IrisObservatoryActionIds.CAPTURE_SINGLE,
                        IrisValue.Record(mapOf("count" to IrisValue.Quantity(1.0, "count"))),
                        confirmCaptureAction,
                    )
                }
                else -> errorResult("Unknown tool.")
            }
        } catch (e: IllegalArgumentException) {
            errorResult(e.message ?: "Invalid arguments.")
        } catch (_: IOException) {
            errorResult("Could not read or save the assistant draft.")
        }
    }

    private suspend fun runCaptureAction(
        actionId: com.indigo.mobileobservatory.iris.capability.IrisActionId,
        parameters: IrisValue.Record,
        confirm: (suspend (IrisCaptureActionPreview) -> Boolean)?,
    ): IrisToolResult {
        val controller = captureActions
            ?: return IrisToolResult(JSONObject()
                .put("error", "iris.action.capture_unavailable")
                .put("error_code", IrisCapabilityErrorCode.UNAVAILABLE.name))
        if (confirm == null) {
            return IrisToolResult(JSONObject()
                .put("error", "iris.action.confirmation_unavailable")
                .put("error_code", IrisCapabilityErrorCode.UNAVAILABLE.name))
        }
        val runtime = IrisCaptureActionRuntime(controller, liveResources, clock::millis)
        return when (val outcome = runtime.execute(actionId, parameters, confirm)) {
            is IrisCaptureActionOutcome.Completed -> {
                val result = outcome.result
                val output = JSONObject()
                    .put("applied", true)
                    .put("action", actionId.value)
                    .put("value", IrisComputeValueJson.encode(result.value))
                    .put("basis", "measured")
                    .put("source", result.evidence.source)
                    .put("sampled_at_epoch_ms", result.evidence.sampledAtEpochMs)
                result.evidence.sourceVersion?.let { output.put("source_version", it.toString()) }
                if (result.evidence.inputRevisions.isNotEmpty()) {
                    output.put("input_revisions", JSONObject().apply {
                        result.evidence.inputRevisions.forEach { (id, revision) -> put(id.value, revision) }
                    })
                }
                if (result.evidence.limitations.isNotEmpty()) {
                    output.put("limitations", JSONArray(result.evidence.limitations))
                }
                IrisToolResult(output)
            }
            IrisCaptureActionOutcome.Cancelled -> IrisToolResult(JSONObject()
                .put("applied", false)
                .put("status", "cancelled")
                .put("message_key", "iris.action.cancelled"))
            is IrisCaptureActionOutcome.NeedsInput -> {
                val issue = outcome.issues.first()
                val output = JSONObject()
                    .put("error", issue.messageKey)
                    .put("error_code", IrisCapabilityErrorCode.INVALID_INPUT.name)
                    .put("field", issue.field)
                val state = controller.state()
                if (issue.field == "exposure_seconds") {
                    output.put("min_seconds", minOf(state.exposureMinMicroseconds, state.exposureMaxMicroseconds) / 1_000_000.0)
                    output.put("max_seconds", maxOf(state.exposureMinMicroseconds, state.exposureMaxMicroseconds) / 1_000_000.0)
                } else if (issue.field == "gain") {
                    state.gainCapability?.let { capability ->
                        output.put("min_gain", minOf(capability.min, capability.max).toDouble())
                        output.put("max_gain", maxOf(capability.min, capability.max).toDouble())
                        if (capability.isDiscrete) {
                            output.put("allowed_values", JSONArray(capability.allowedValues.map { it.toDouble() }))
                        }
                    }
                }
                IrisToolResult(output)
            }
            is IrisCaptureActionOutcome.Rejected -> IrisToolResult(JSONObject()
                .put("error", outcome.error.messageKey)
                .put("error_code", outcome.error.code.name)
                .apply { outcome.error.field?.let { put("field", it) } }
                .apply { if (outcome.error.retryable) put("retryable", true) })
        }
    }

    private fun JSONObject.withEditorInfo(): JSONObject = put("editor_available", sequencerEnabled).apply {
        if (sequencerEnabled) put("open_button", string(R.string.iris_open_saved_sequence))
    }

    private fun feature(id: String?): IrisToolResult {
        val item = features.firstOrNull { it.id.value == id } ?: return errorResult("Feature unavailable in this build.")
        val action = featureAction(item)
        return IrisToolResult(JSONObject().put("entry", action.label)
            .put("path", item.path(string)).put("guide", string(item.guide)), listOf(action))
    }

    private fun featureAction(item: IrisAppFeature): IrisAction = item.action(string)

    private fun navigationAction(id: com.indigo.mobileobservatory.iris.capability.IrisFeatureId): IrisAction =
        featureAction(IrisAppFeatureCatalog.find(id) ?: error("Missing registered application feature ${id.value}"))

    /** Rebuild a historical card only if this build still offers its native destination or target. */
    fun restoreAction(reference: String): IrisAction? = if (reference.startsWith("target:")) {
        catalog.findById(reference.removePrefix("target:"))?.let(::pushAction)
    } else if (reference.startsWith("source:")) {
        val feed = IrisFeed.entries.find { it.name == reference.substringAfter(':').substringBefore(':') }
        val utc = reference.substringAfter(':').substringAfter(':')
        if (feed != null && Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}""").matches(utc)) {
            IrisAction.Citation(feed, utc)
        } else null
    } else {
        features.asSequence().map(::featureAction).firstOrNull { it.topicReference() == reference }
    }

    private fun pushAction(target: CatalogObject) = IrisAction.PushTarget(target, string(R.string.push_to_title) + " · " + target.id)

    private fun parseRequestedInstant(localTime: String?): Instant? = try {
        when {
            localTime == null -> clock.instant()
            localTime.length == 5 -> LocalDate.now(clock).atTime(LocalTime.parse(localTime)).atZone(clock.zone).toInstant()
            else -> LocalDateTime.parse(localTime).atZone(clock.zone).toInstant()
        }
    } catch (_: DateTimeException) {
        null
    }

    private fun recommend(localTime: String?): IrisToolResult {
        val instant = parseRequestedInstant(localTime)
            ?: return errorResult("Expected local HH:mm or YYYY-MM-DDTHH:mm.")
        val location = site()
        val activeHorizon = activeHorizonProvider()?.takeIf { it.points.isNotEmpty() }
        val targets = catalog.suggest(location, instant, 3, horizonProfile = activeHorizon)
        val horizonById = if (location != null && activeHorizon != null && targets.isNotEmpty()) {
            HorizonDomainBridge.rankTargets(
                site = location,
                epochMillis = instant.toEpochMilli(),
                points = activeHorizon.points,
                targets = targets.map { Triple(it.id, it.raHours * 15.0, it.decDeg) },
                magnitudes = targets.associate { it.id to it.magnitude },
                minAltitudeDeg = VisibilityRanker.MIN_ALTITUDE_DEG,
                limit = targets.size,
                includeAll = true
            ).associateBy { it.id }
        } else {
            emptyMap()
        }
        val rows = JSONArray()
        val actions = targets.map { target ->
            val row = JSONObject().put("id", target.id).put("name", target.name).put("type", target.type)
            target.magnitude?.let { row.put("magnitude", it) }
            if (location != null) {
                val horizonInfo = horizonById[target.id]
                if (horizonInfo != null) {
                    row.put("altitude_degrees", horizonInfo.altitudeDeg.roundToInt())
                    row.put("azimuth_degrees", horizonInfo.azimuthDeg.roundToInt())
                    row.put("horizon_altitude_degrees", horizonInfo.horizonAltitudeDeg.roundToInt())
                    row.put("clearance_degrees", horizonInfo.clearanceDeg.roundToInt())
                    horizonInfo.nextWindowStartMillis?.let {
                        row.put("clear_window_start_utc", Instant.ofEpochMilli(it).toString())
                    }
                    horizonInfo.nextWindowEndMillis?.let {
                        row.put("clear_window_end_utc", Instant.ofEpochMilli(it).toString())
                    }
                    row.put("total_visible_minutes", horizonInfo.totalVisibleMinutes)
                } else {
                    val horizontal = CoordinateTransform.j2000ToTopocentric(
                        EquatorialCoordinates(target.raHours * 15.0, target.decDeg), instant, location, null
                    )
                    row.put("altitude_degrees", horizontal.altitudeDeg.roundToInt())
                }
            }
            rows.put(row)
            pushAction(target)
        }
        val basis = when {
            location == null -> "general_picks_no_location"
            activeHorizon != null -> "above_site_horizon_at_requested_time"
            else -> "above_15_degrees_at_requested_time"
        }
        val output = JSONObject()
            .put("basis", basis)
            .put("local_time", instant.atZone(clock.zone).toLocalDateTime().withNano(0).toString())
            .put("targets", rows)
        if (activeHorizon != null) {
            output.put("horizon_profile_name", activeHorizon.name)
        }
        return IrisToolResult(output, actions)
    }

    private fun checkHorizonWindow(args: JSONObject): IrisToolResult {
        val requestedTarget = args.optionalString("target")
        val instant = parseRequestedInstant(args.optionalString("local_time"))
            ?: return errorResult("Expected local HH:mm or YYYY-MM-DDTHH:mm.")
        val durationHours = args.optionalNumber("duration_hours") ?: 12.0
        require(durationHours in 1.0..24.0) { "Duration hours must be between 1 and 24." }
        val durationMinutes = (durationHours * 60.0).roundToLong()

        val profile = activeHorizonProvider()?.takeIf { it.points.isNotEmpty() }
            ?: return IrisToolResult(
                JSONObject()
                    .put("has_active_horizon", false)
                    .put("note", "No active site horizon profile is configured."),
                listOf(navigationAction(com.indigo.mobileobservatory.iris.capability.IrisApplicationFeatureIds.HORIZON_PROFILE))
            )

        val summary = HorizonDomainBridge.summarizeProfile(profile.points)
        val quadrants = listOf(
            "north" to summary.quadrants.northDeg,
            "east" to summary.quadrants.eastDeg,
            "south" to summary.quadrants.southDeg,
            "west" to summary.quadrants.westDeg
        )
        val clearestDirection = quadrants.minByOrNull { it.second }?.first ?: "north"
        val summaryJson = JSONObject()
            .put("min_altitude_degrees", summary.minAltitudeDeg)
            .put("max_altitude_degrees", summary.maxAltitudeDeg)
            .put("mean_altitude_degrees", summary.meanAltitudeDeg)
            .put("sky_clear_fraction", summary.skyClearFraction)
            .put("max_obstruction_azimuth_degrees", summary.maxObstructionAzimuthDeg)
            .put("clearest_direction", clearestDirection)
            .put(
                "quadrants",
                JSONObject()
                    .put("north_degrees", summary.quadrants.northDeg)
                    .put("east_degrees", summary.quadrants.eastDeg)
                    .put("south_degrees", summary.quadrants.southDeg)
                    .put("west_degrees", summary.quadrants.westDeg)
            )

        val output = JSONObject()
            .put("has_active_horizon", true)
            .put("horizon_profile_name", profile.name)
            .put("north_calibrated", profile.northCalibrated)
            .put("local_time", instant.atZone(clock.zone).toLocalDateTime().withNano(0).toString())
            .put("summary", summaryJson)

        if (requestedTarget == null) {
            return IrisToolResult(output, listOf(navigationAction(com.indigo.mobileobservatory.iris.capability.IrisApplicationFeatureIds.HORIZON_PROFILE)))
        }

        val target = catalog.findById(requestedTarget)
            ?: return errorResult("Unknown catalog target. Ask for a catalog ID.")
        val location = site()
            ?: return errorResult("No observing site is saved. Set a location first.")
        val visibility = HorizonDomainBridge.targetVisibility(
            raDeg = target.raHours * 15.0,
            decDeg = target.decDeg,
            site = location,
            startEpochMillis = instant.toEpochMilli(),
            points = profile.points,
            durationMinutes = durationMinutes,
            minAltitudeDeg = VisibilityRanker.MIN_ALTITUDE_DEG
        )
        val windowsArray = JSONArray()
        visibility.windows.forEach { window ->
            windowsArray.put(
                JSONObject()
                    .put("clear_window_start_utc", Instant.ofEpochMilli(window.startEpochMillis).toString())
                    .put("clear_window_end_utc", Instant.ofEpochMilli(window.endEpochMillis).toString())
                    .put("duration_minutes", window.durationMinutes)
                    .put("start_azimuth_degrees", window.startAzimuthDeg.roundToInt())
                    .put("end_azimuth_degrees", window.endAzimuthDeg.roundToInt())
                    .put("peak_altitude_degrees", window.peakAltitudeDeg.roundToInt())
            )
        }
        val targetJson = JSONObject()
            .put("id", target.id)
            .put("name", target.name)
            .put("altitude_degrees", visibility.currentAltitudeDeg.roundToInt())
            .put("azimuth_degrees", visibility.currentAzimuthDeg.roundToInt())
            .put("horizon_altitude_degrees", visibility.currentHorizonDeg.roundToInt())
            .put("clearance_degrees", visibility.currentClearanceDeg.roundToInt())
            .put("is_visible_now", visibility.isVisibleNow)
            .put("is_obstructed_now", visibility.isObstructedNow)
            .put("peak_altitude_degrees", visibility.peakAltitudeDeg.roundToInt())
            .put("peak_utc", Instant.ofEpochMilli(visibility.peakEpochMillis).toString())
            .put("peak_clearance_degrees", visibility.peakClearanceDeg.roundToInt())
            .put("total_visible_minutes", visibility.totalVisibleMinutes)
            .put("windows", windowsArray)
        output.put("target_visibility", targetJson)
        return IrisToolResult(output, listOf(pushAction(target)))
    }

    private suspend fun writeDraft(
        args: JSONObject, topicId: String, previous: IrisDraft?, onDraftSaved: (suspend (IrisDraft) -> Unit)?
    ): IrisToolResult {
        val requested = args.optionalString("target")
        val number = args.optionalNumber("count")
        val seconds = args.optionalNumber("exposure_seconds")
        val respectHorizonArg = args.optionalBoolean("respect_site_horizon")
        require(requested != null || number != null || seconds != null || respectHorizonArg != null) { "Specify a field to change." }
        val target = requested?.let { catalog.findById(it) ?: return errorResult("Unknown catalog target. Ask for a catalog ID.") }
        val id = target?.id ?: previous?.targetId ?: return errorResult("Specify a target.")
        if (number != null) require(number >= 1 && number <= Int.MAX_VALUE && number == number.toInt().toDouble()) {
            "Frame count must be a positive whole number."
        }
        val count = number?.toInt() ?: previous?.count ?: return errorResult("Specify the frame count.")
        val exposure = seconds ?: previous?.exposureSeconds ?: return errorResult("Specify the exposure time.")
        val hasActiveHorizon = activeHorizonProvider()?.points?.isNotEmpty() == true
        val respectSiteHorizon = respectHorizonArg ?: previous?.respectSiteHorizon ?: hasActiveHorizon
        val updated = IrisDraft(
            id,
            count,
            exposure,
            target?.raHours ?: checkNotNull(previous).raHours,
            target?.decDeg ?: checkNotNull(previous).decDeg,
            respectSiteHorizon = respectSiteHorizon
        )
        // This is an offline structure check. Actual equipment readiness belongs to the native sequencer.
        val issues = validateSequence(updated.sequence(), SequenceHardwareSnapshot(cameraConnected = true))
        if (issues.isNotEmpty()) return errorResult(issues.first().messageEn)
        currentCoroutineContext().ensureActive()
        store.save(topicId, updated)
        // Once the file is committed, a topic switch may cancel the API call but must not lose its receipt.
        if (onDraftSaved != null) withContext(NonCancellable + Dispatchers.Main.immediate) { onDraftSaved(updated) }
        return IrisToolResult(JSONObject().put("saved_draft", updated.summary()).put("started", false)
            .put("saved_to", "sequence_library").withEditorInfo(), savedDraft = updated)
    }

    private fun JSONObject.allowOnly(vararg keys: String) {
        require(this.keys().asSequence().all { it in keys }) { "Unexpected argument." }
    }

    private fun JSONObject.optionalString(key: String): String? {
        if (isNull(key)) return null
        val value = opt(key) as? String
        require(value != null && value.isNotBlank() && value.length <= 128) { "Expected a short text value for $key." }
        return value.trim()
    }

    private fun JSONObject.optionalNumber(key: String): Double? {
        if (isNull(key)) return null
        val value = (opt(key) as? Number)?.toDouble()
        require(value != null && value.isFinite()) { "Expected a finite number for $key." }
        return value
    }

    private fun JSONObject.optionalBoolean(key: String): Boolean? {
        if (isNull(key)) return null
        val value = opt(key) as? Boolean
        require(value != null) { "Expected a boolean for $key." }
        return value
    }

    private fun errorResult(message: String) = IrisToolResult(JSONObject().put("error", message))
}

private fun irisStateResourceId(scope: IrisStateScope): IrisResourceId =
    IrisResourceId("iris.state.${scope.name.lowercase()}")
