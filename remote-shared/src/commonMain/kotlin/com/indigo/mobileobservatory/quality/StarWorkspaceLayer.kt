package com.indigo.mobileobservatory.quality

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.*
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import org.jetbrains.compose.resources.stringResource

/** A sibling of the retained workspace, below the device bar and emergency stop. */
@Composable
fun StarWorkspaceLayer(
    workspace: StarWorkspace?,
    onStopRecording: (() -> Unit)? = null,
    controls: @Composable () -> Unit = {}
) {
    if (workspace == null) return
    val group = workspace.group
    val source = workspace.selected
    // Capture owns Live. Covering that page would block its recording and motion controls.
    if (source is InspectionSource.Live || group == null && source == null) return
    key(workspace) {
        // Only saved-image, history and review covers need their own task controls.
        Column(Modifier.fillMaxSize()) {
            controls()
            if (onStopRecording != null) {
                Surface(Modifier.fillMaxWidth()) {
                    InspectionAction(onClick = onStopRecording, modifier = Modifier.testTag("star-stop-recording")) {
                        Text(stringResource(Res.string.observatory_record_stop_recording),
                            color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                if (group != null) ReviewLayer(workspace, group)
                if (source != null) {
                    Surface(Modifier.fillMaxSize().testTag("star-inspection"), color = MaterialTheme.colorScheme.surface) {
                        InspectionScreen(workspace, source) {
                            workspace.selected = null
                            workspace.navigation = null
                        }
                    }
                }
            }
        }
    }
}

/** Inside capture-preview, underneath the existing camera and mount controls. */
@Composable
internal fun LiveStarInspection(workspace: StarWorkspace, fieldPadding: PaddingValues) {
    key(workspace) {
        Surface(Modifier.fillMaxSize().testTag("star-inspection"), color = MaterialTheme.colorScheme.surface) {
            InspectionScreen(workspace, InspectionSource.Live, fieldPadding, workspace::dismiss)
        }
    }
}

internal enum class FieldMode { MOSAIC, ORIGINAL, REGIONS }
internal data class CropPosition(val x: Int, val y: Int, val tile: Int? = null, val region: Int? = null)

/** A live refresh may change the ROI even though it never locks the previous stretch. */
internal fun StarFrame.canReuseView(previous: StarFrame?, position: CropPosition?): Boolean =
    previous != null && previous.width == width && previous.height == height &&
        previous.rotation == rotation && previous.flipH == flipH && previous.flipV == flipV &&
        previous.cropped == cropped && !stamp.isNullOrBlank() && previous.stamp == stamp &&
        (position == null || position.x in 0 until width && position.y in 0 until height)

internal fun ObservatoryImageZoomState.moveCrop(from: CropPosition?, to: CropPosition?) {
    // Adjacent tiles have the same sampling and viewport. Preserve 1:1 and manual transforms.
    if (from?.tile == null || to?.tile == null) resetZoom()
}

@Composable
private fun InspectionScreen(
    workspace: StarWorkspace,
    source: InspectionSource,
    liveFieldPadding: PaddingValues? = null,
    dismiss: () -> Unit
) {
    val transport = workspace.transport
    var refresh by remember { mutableIntStateOf(0) }
    var frame by remember { mutableStateOf<StarFrame?>(null) }
    var error by remember(source, refresh) { mutableStateOf<String?>(null) }
    var failure by remember(source, refresh) { mutableStateOf<ReviewNotice?>(null) }
    var loading by remember(source, refresh) { mutableStateOf(true) }
    var mismatch by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(FieldMode.MOSAIC) }
    var position by remember { mutableStateOf<CropPosition?>(null) }
    var selection by remember(source, refresh) { mutableStateOf<JsonObject?>(null) }
    var block by rememberSaveable { mutableIntStateOf(256) }
    var markers by remember { mutableStateOf(true) }
    var directions by remember { mutableStateOf(false) }
    // A new frame never inherits an expensive fitting request.
    var model by remember(source, refresh) { mutableStateOf<String?>(null) }
    // A region is a drill-down, not a new measurement choice. Keep the comparison axis
    // across adjacent frames, but never enable a precise fit just to restore the metric.
    var metric by rememberSaveable { mutableStateOf("hfr") }
    var measure by remember(source, refresh) { mutableStateOf(mode == FieldMode.REGIONS) }
    var attempt by remember(source, refresh) { mutableIntStateOf(0) }
    var showDetails by remember { mutableStateOf(false) }
    var zoom by remember { mutableStateOf(ObservatoryImageZoomState()) }
    var stepping by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val navigation = workspace.navigation?.takeIf { source is InspectionSource.Review }
    // A page refresh changes the comparison order. Defer it to the user's
    // return, never to disposal of a sibling during Activity destruction.
    val updated = remember(navigation) { mutableStateOf(false) }

    fun back() {
        when {
            showDetails -> showDetails = false
            zoom.resetZoomIfTransformed() -> Unit
            position != null -> { position = null; selection = null }
            else -> {
                if (updated.value) navigation?.refreshAfterInspection()
                dismiss()
            }
        }
    }
    ObservatoryPopupBackHandler { back() }
    DisposableEffect(transport) {
        onDispose { frame?.let { transport.close(it.key) } }
    }
    LaunchedEffect(source, refresh, workspace.visible, workspace.viewingGeneration) {
        if (!workspace.visible || !loading) return@LaunchedEffect
        val previous = frame
        val lock = previous?.takeIf { source is InspectionSource.Review || source is InspectionSource.Saved }
        try {
            val arguments = source.arguments()
            if (arguments == null) {
                error = "unavailable"
                return@LaunchedEffect
            }
            val next = transport.opening(review = false) { request ->
                val record = transport.read(buildMap {
                    put("action", "pin")
                    if (request != null) put("request", request)
                    putAll(arguments)
                    if (lock != null) put("lock", lock.key)
                })
                error = record.str("error")
                if (error == null) record.starFrame() else null
            }
            if (next != null) {
                mismatch = previous != null && !next.canReuseView(previous, position)
                if (mismatch || previous == null) {
                    position = null
                    zoom = ObservatoryImageZoomState(initialRotationDeg = next.rotation)
                }
                if (next.width < 3 || next.height < 3) mode = FieldMode.ORIGINAL
                if (!next.canMeasure && mode == FieldMode.REGIONS) mode = FieldMode.ORIGINAL
                measure = next.canMeasure && mode == FieldMode.REGIONS
                if (!measure) showDetails = false
                frame = next
            }
        } catch (cancel: CancellationException) {
            ensureActive()
            error = "unavailable"
        } catch (e: Exception) {
            failure = e.reviewFailure()
            error = "unavailable"
        } finally {
            if (isActive && workspace.visible) loading = false
        }
    }

    val active = frame?.takeUnless { loading || error != null }
    val current = active ?: frame
    // A very quick stop/start can coalesce into a single composition. Invalidate
    // the decoded surface even then, retaining only the selection and zoom.
    val epoch = workspace.viewingGeneration
    val move: (Int) -> Unit = { delta ->
        if (!loading && !stepping) {
            if (source is InspectionSource.Saved && current != null) {
                workspace.open(source.copy(member = (current.member + delta).coerceIn(0, current.count - 1)))
            } else if (source is InspectionSource.Review && navigation != null) {
                stepping = true
                scope.launch {
                    try {
                        val next = navigation.move(delta)
                        ensureActive()
                        if (next != null && workspace.selected == source && workspace.navigation === navigation) {
                            workspace.open(source.copy(id = next.id, name = next.name))
                        }
                    } finally {
                        stepping = false
                    }
                }
            }
        }
    }
    val label = when (source) {
        InspectionSource.Live -> stringResource(Res.string.star_inspect)
        is InspectionSource.Exposure -> source.label
        is InspectionSource.Saved -> active?.label ?: source.label
        is InspectionSource.Review -> source.name
    }
    val toolbar: @Composable (@Composable () -> Unit) -> Unit = { middle ->
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            ObservatoryBackButton(::back, Modifier.testTag("star-back"))
            Box(Modifier.weight(1f)) { middle() }
            if (source is InspectionSource.Live) {
                IconButton({ refresh++ }, enabled = !loading, modifier = Modifier.testTag("star-refresh")) {
                    Icon(Icons.Default.Refresh, stringResource(Res.string.star_refresh))
                }
            }
            if (navigation != null) {
                Text("${navigation.position}/${navigation.total}", Modifier.padding(start = 4.dp)
                    .testTag("star-review-position"), style = MaterialTheme.typography.labelMedium)
            }
            if (navigation != null || source is InspectionSource.Saved && (current?.count ?: 0) > 1) {
                val canPrevious = navigation?.canPrevious ?: ((current?.member ?: 0) > 0)
                val canNext = navigation?.canNext ?: (current != null && current.member + 1 < current.count)
                IconButton({ move(-1) }, enabled = !loading && !stepping && canPrevious,
                    modifier = Modifier.testTag("star-prev")) {
                    Icon(Icons.Default.ChevronLeft, stringResource(Res.string.star_prev))
                }
                IconButton({ move(1) }, enabled = !loading && !stepping && canNext,
                    modifier = Modifier.testTag("star-next")) {
                    Icon(Icons.Default.ChevronRight, stringResource(Res.string.star_next))
                }
            }
            if (active != null) Box {
                var expanded by remember { mutableStateOf(false) }
                val field = LocalFocusField.current
                var showField by remember(field?.key, active.key) { mutableStateOf(false) }
                if (field != null && showField) FocusFieldReportDialog(field, active) { showField = false }
                IconButton({ expanded = true }, Modifier.testTag("star-menu")) {
                    Icon(if (source is InspectionSource.Live) Icons.Default.Tune else Icons.Default.MoreVert,
                        stringResource(Res.string.star_more))
                }
                WorkspaceMenu(expanded, { expanded = false }) {
                    if (active.canMeasure) {
                        listOf(null to Res.string.star_model_fast, "gaussian" to Res.string.star_model_gaussian,
                            "moffat4" to Res.string.star_model_moffat).forEach { (choice, name) ->
                            DropdownMenuItem(text = { Text(stringResource(name)) }, onClick = {
                                expanded = false
                                if (model != choice) selection = null
                                model = choice
                                measure = true
                                attempt++
                                showDetails = true
                            }, trailingIcon = { if (model == choice) Icon(Icons.Default.Check, null) })
                        }
                        HorizontalDivider()
                    }
                    listOf(128, 256, 512).forEach { size ->
                        DropdownMenuItem(text = { Text(stringResource(Res.string.star_block_option, size)) },
                            trailingIcon = { if (size == block) Icon(Icons.Default.Check, null) },
                            onClick = { expanded = false; block = size; zoom.resetZoom() })
                    }
                    if (active.canMeasure) {
                        DropdownMenuItem(text = { Text(stringResource(Res.string.star_marks)) },
                            trailingIcon = { if (markers) Icon(Icons.Default.Check, null) },
                            onClick = { expanded = false; markers = !markers; if (markers) measure = true })
                        DropdownMenuItem(text = { Text(stringResource(Res.string.star_axis)) },
                            trailingIcon = { if (directions) Icon(Icons.Default.Check, null) },
                            onClick = { expanded = false; directions = !directions; if (directions) measure = true })
                    }
                    if (field != null) {
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text(stringResource(Res.string.focus_field_report)) },
                            modifier = Modifier.testTag("star-field-report"),
                            onClick = { expanded = false; showField = true })
                    }
                }
            }
        }
    }
    val live = liveFieldPadding != null
    Column(Modifier.fillMaxSize()) {
        // The title shares the top row with pause and camera tools. Keep Back,
        // Refresh and Options fixed while modes and scale slide between them.
        if (live) {
            LiveFrameTitle(active, label, mismatch)
        }
        if (!live || active == null || showDetails) toolbar {
            Text(if (stepping) stringResource(Res.string.star_preparing) else label,
                style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        navigation?.feedback?.let { feedback ->
            val message = when (feedback) {
                ReviewStepNotice.NO_PREVIOUS -> Res.string.star_review_no_previous
                ReviewStepNotice.NO_NEXT -> Res.string.star_review_no_next
                ReviewStepNotice.CONTINUE -> Res.string.star_review_keep_looking
                ReviewStepNotice.FAILED -> Res.string.star_review_step_failed
                ReviewStepNotice.CHANGED -> Res.string.star_review_changed
            }
            Text(stringResource(message), Modifier.padding(horizontal = 12.dp).testTag("star-review-feedback"),
                style = MaterialTheme.typography.bodySmall)
        }
        if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(stringResource(if (source is InspectionSource.Live) Res.string.star_pin_live
                else Res.string.star_preparing), Modifier.padding(liveFieldPadding ?: PaddingValues(0.dp)).padding(16.dp))
        } else if (active == null) {
            Column(Modifier.fillMaxWidth().padding(liveFieldPadding ?: PaddingValues(0.dp))
                .verticalScroll(rememberScrollState()).padding(16.dp)) {
                Text(stringResource(if (error == "no_stream") Res.string.star_no_stream
                    else failure.inspectionError(Res.string.star_no_image)))
                Button({ refresh++ }) { Text(stringResource(Res.string.star_retry)) }
                if (source is InspectionSource.Live) InspectionAction({ dismiss(); workspace.library() }) {
                    Text(stringResource(Res.string.star_library))
                }
            }
        } else {
            if (mismatch && !live) Text(stringResource(Res.string.star_mismatch), Modifier.padding(horizontal = 12.dp),
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            InspectionView(
                transport, active, mode, position, selection, block, markers, directions, model, zoom, showDetails,
                epoch = epoch, visible = workspace.visible,
                metric = if (model != null && metric == "hfr") "fwhm" else metric, onMetric = { metric = it },
                onMeasured = { updated.value = true },
                requested = measure, attempt = attempt, onMeasure = { measure = true; attempt++ },
                onCancel = { measure = false; model = null; selection = null; showDetails = false },
                onMode = {
                    mode = it
                    if (it == FieldMode.REGIONS) measure = true
                    position = null; selection = null; zoom.resetZoom()
                },
                onPosition = { point, star ->
                    zoom.moveCrop(position, point)
                    position = point
                    selection = star
                },
                onDetails = { showDetails = it }, onFast = { model = null; selection = null },
                onRefresh = { refresh++ }, onSmaller = { block = if (block == 512) 256 else 128 },
                onLibrary = if (live) ({ dismiss(); workspace.library() }) else null,
                liveToolbar = if (live) toolbar else null, liveFieldPadding = liveFieldPadding,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        }
    }
}

@Composable
private fun InspectionView(
    transport: StarTransport, frame: StarFrame, mode: FieldMode, position: CropPosition?, selection: JsonObject?,
    block: Int, markers: Boolean, directions: Boolean, model: String?, zoom: ObservatoryImageZoomState, details: Boolean,
    epoch: Int, visible: Boolean, metric: String, onMetric: (String) -> Unit,
    onMeasured: () -> Unit,
    requested: Boolean, attempt: Int, onMeasure: () -> Unit, onCancel: () -> Unit,
    onMode: (FieldMode) -> Unit, onPosition: (CropPosition?, JsonObject?) -> Unit, onDetails: (Boolean) -> Unit,
    onFast: () -> Unit, onRefresh: () -> Unit, onSmaller: () -> Unit, onLibrary: (() -> Unit)?,
    liveToolbar: (@Composable (@Composable () -> Unit) -> Unit)?, liveFieldPadding: PaddingValues?,
    modifier: Modifier
) {
    // Numerical results and the CSV result callback survive the document picker.
    // The image buffers and in-flight reads remain visibility-scoped.
    var report by remember(frame.key) { mutableStateOf<JsonObject?>(null) }
    val enabled = frame.canMeasure && requested
    var measuring by remember(frame.key, epoch, model, attempt, enabled) {
        mutableStateOf(enabled && !report.hasReusableMeasurement(model))
    }
    var measurementFailed by remember(frame.key, epoch, model, attempt) { mutableStateOf(false) }
    var layout by remember(frame.key, epoch, block, position) { mutableStateOf<FieldLayout?>(null) }
    var bitmap by remember(frame.key, epoch, block, position, mode) { mutableStateOf<ImageBitmap?>(null) }
    var regionError by remember(frame.key, epoch, block, position, mode) { mutableStateOf<ReviewNotice?>(null) }
    var firstShown by remember(frame.key, epoch) { mutableStateOf(false) }
    // One display surface, not a frame history. Returning from a tile or a star should
    // not re-read nine windows or make another round trip for the same overview.
    var backdrop by remember(frame.key, epoch, block, mode) { mutableStateOf<Pair<FieldLayout, ImageBitmap>?>(null) }
    LaunchedEffect(frame.key, epoch, block, position, mode, visible) {
        if (!visible) {
            bitmap = null
            backdrop = null
            return@LaunchedEffect
        }
        try {
            if (position == null) backdrop?.let { (baseLayout, pixels) ->
                layout = baseLayout
                bitmap = pixels
                return@LaunchedEffect
            }
            val request = frame.layout(block, position?.x, position?.y)
            val nextLayout = transport.read(request).fieldLayout()
            layout = nextLayout
            val operation = when {
                position != null -> "window"
                mode == FieldMode.MOSAIC -> "atlas"
                mode == FieldMode.ORIGINAL -> "overview"
                else -> return@LaunchedEffect
            }
            val pixels = requireNotNull(transport.image(request + ("action" to operation)))
            ensureActive()
            bitmap = pixels
            if (position == null) backdrop = nextLayout to pixels
        } catch (cancel: CancellationException) { ensureActive(); regionError = ReviewNotice.FAILED }
        catch (e: Exception) { regionError = e.reviewFailure() }
        finally { if (bitmap != null || regionError != null || mode == FieldMode.REGIONS && layout != null) firstShown = true }
    }
    // Show pixels first. Neither zoom nor changing the display mode requests another fit.
    LaunchedEffect(frame.key, epoch, model, attempt, enabled, visible) {
        if (enabled && visible) {
            val token = "$epoch-$attempt-${model ?: "fast"}"
            try {
                if (report.hasReusableMeasurement(model)) return@LaunchedEffect
                snapshotFlow { firstShown }.first { it }
                val result = transport.read(frame.args("measure") + ("request" to token) +
                    (model?.let { mapOf("model" to it) } ?: emptyMap()))
                if (result.bool("reviewUpdated") == true) onMeasured()
                report = result
            } catch (cancel: CancellationException) {
                transport.cancelMeasurement(frame.key, token)
                ensureActive()
                measurementFailed = true
            }
            catch (_: Exception) { measurementFailed = true }
            finally { measuring = false }
        }
    }
    val data = if (!enabled) null else report.measurementFor(model)
    val grid = layout
    val fieldPadding = liveFieldPadding ?: PaddingValues(0.dp)
    if (details) {
        val content: @Composable () -> Unit = {
            FieldReport(report, data, frame, model, measuring, measurementFailed, selection, onFast, onMeasure, onCancel)
        }
        if (liveToolbar == null) content() else Box(modifier.padding(fieldPadding)) { content() }
        return
    }
    var liveFit by remember(frame.key, epoch) { mutableFloatStateOf(0f) }
    val measurement: @Composable () -> Unit = {
        if (!enabled && frame.summary != null) {
            FieldSummary(frame.summary, null, false, false, null) {
                onMeasure()
                onDetails(true)
            }
        } else if (measuring || !enabled) Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (measuring) {
                Text(stringResource(Res.string.star_measuring), Modifier.weight(1f))
                InspectionAction(onCancel) { Text(stringResource(Res.string.star_stop)) }
            } else {
                if (liveToolbar == null) Text(stringResource(Res.string.star_visual), Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilledTonalButton(onMeasure, Modifier.testTag("star-measure")) {
                    Text(stringResource(Res.string.star_measure))
                }
            }
        } else FieldSummary(data, selection, false, measurementFailed, model) { onDetails(true) }
    }
    val modes: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (position != null) {
                InspectionAction({ onPosition(null, null) }) {
                    Icon(Icons.Default.ChevronLeft, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(when (mode) {
                        FieldMode.MOSAIC -> Res.string.star_grid
                        FieldMode.ORIGINAL -> Res.string.star_whole
                        FieldMode.REGIONS -> Res.string.star_field
                    }))
                }
                val tile = position.tile
                if (tile != null && grid != null && grid.tiles.size == 9) {
                    val index = grid.tiles[tile].display
                    fun adjacent(by: Int) {
                        val next = grid.tiles.single { it.display == (index + by + 9) % 9 }
                        onPosition(next.center(tile = true), null)
                    }
                    IconButton({ adjacent(-1) }, Modifier.testTag("star-tile-prev")) {
                        Icon(Icons.Default.ChevronLeft, stringResource(Res.string.star_prev))
                    }
                    Text(stringResource(Res.string.star_tile, index + 1))
                    IconButton({ adjacent(1) }, Modifier.testTag("star-tile-next")) {
                        Icon(Icons.Default.ChevronRight, stringResource(Res.string.star_next))
                    }
                } else Text(stringResource(Res.string.star_position, position.x, position.y))
            } else {
                listOf(FieldMode.MOSAIC to Res.string.star_grid, FieldMode.ORIGINAL to Res.string.star_whole,
                    FieldMode.REGIONS to Res.string.star_field).forEach { (option, label) ->
                    if (option == FieldMode.ORIGINAL || minOf(frame.width, frame.height) >= 3 &&
                        (option != FieldMode.REGIONS || frame.canMeasure)) {
                        FilterChip(mode == option, onClick = { onMode(option) }, label = {
                            Text(stringResource(label), style = if (liveToolbar != null && LocalDensity.current.fontScale > 1.4f)
                                MaterialTheme.typography.labelSmall else LocalTextStyle.current)
                        },
                            modifier = Modifier.testTag("star-mode-${option.name}"))
                    }
                }
                if (frame.cropped) Text(stringResource(Res.string.star_cropped), style = MaterialTheme.typography.labelSmall)
                if (mode == FieldMode.MOSAIC && grid != null)
                    Text("${grid.block} px", style = MaterialTheme.typography.labelMedium)
            }
            if (liveToolbar != null) {
                if (frame.canMeasure) Box(Modifier.width(IntrinsicSize.Max)) { measurement() }
                if (bitmap != null) FieldZoomTools(zoom, liveFit, mode == FieldMode.MOSAIC || position != null)
                if (!frame.canMeasure && onLibrary != null) {
                    InspectionAction(onLibrary) { Text(stringResource(Res.string.star_library)) }
                }
            }
        }
    }
    Column(modifier) {
        if (liveToolbar == null) modes() else liveToolbar(modes)
        Box(Modifier.fillMaxWidth().weight(1f).padding(fieldPadding)) {
            val image = bitmap
            when {
                regionError != null -> Row(Modifier.align(Alignment.Center).horizontalScroll(rememberScrollState())) {
                    Text(stringResource(regionError.inspectionError(Res.string.star_render_failed)))
                    if (regionError == ReviewNotice.FAILED && block > 128) InspectionAction(onSmaller) {
                        Text(stringResource(Res.string.star_block_option, if (block == 512) 256 else 128))
                    }
                    InspectionAction(onRefresh) { Text(stringResource(Res.string.star_reopen)) }
                }
                grid != null && mode == FieldMode.REGIONS && position == null ->
                    RegionMap(grid, data, model, directions, measuring, frame, metric, onMetric, onPosition)
                grid != null && image != null -> FieldImage(
                    frame, grid, mode, position, image, zoom, data, markers, directions, selection, onPosition,
                    toolbarFit = if (liveToolbar != null) ({ liveFit = it }) else null
                )
                else -> LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        if (liveToolbar == null && frame.canMeasure) measurement()
        else if (liveToolbar == null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(if (frame.previewOnly) Res.string.star_preview else Res.string.star_visual_hint),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 10.dp))
        }
    }
}

internal fun JsonObject?.measurementFor(model: String?): JsonObject? = when {
    this == null || model == null || interruptedMeasurement() -> this
    else -> obj("psf")?.takeIf { it.str("model") == model }
}

internal fun JsonObject.interruptedMeasurement() = str("status") in listOf("timeout", "cancelled")

internal fun JsonObject?.hasReusableMeasurement(model: String?) =
    measurementFor(model)?.interruptedMeasurement() == false

/** Wrap the two facts as units so large type never hides the preview-only status behind camera controls. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveFrameTitle(frame: StarFrame?, fallback: String, mismatch: Boolean) {
    val large = LocalDensity.current.fontScale > 1.4f
    Box(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 60.dp, end = 108.dp)
        .testTag("star-live-title"), contentAlignment = Alignment.CenterStart) {
        if (frame == null) return@Box
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text(frame.label.ifBlank { fallback }, maxLines = 1,
                style = if (large) MaterialTheme.typography.labelSmall else MaterialTheme.typography.titleSmall,
                modifier = Modifier.horizontalScroll(rememberScrollState()).testTag("star-frame-label"))
            if (mismatch || !frame.canMeasure) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val style = if (large) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall
                    if (mismatch) Text(stringResource(Res.string.star_mismatch),
                        color = MaterialTheme.colorScheme.error, style = style, maxLines = 1)
                    if (!frame.canMeasure) Text(
                        stringResource(if (frame.previewOnly) Res.string.star_preview else Res.string.star_visual_hint),
                        modifier = Modifier.testTag("star-frame-scope"), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = style, maxLines = 1)
                }
            }
        }
    }
}
